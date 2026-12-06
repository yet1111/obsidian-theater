package com.ye.zhijiantheater.ui

import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import com.ye.zhijiantheater.ZhijianApp
import com.ye.zhijiantheater.data.TheaterRepository
import com.ye.zhijiantheater.data.cardimport.AndroidCardImageSanitizer
import com.ye.zhijiantheater.data.cardimport.CardImageRole
import com.ye.zhijiantheater.data.model.LightboxItem
import com.ye.zhijiantheater.data.model.TheaterPrefChange
import com.ye.zhijiantheater.data.vault.VaultGalleryStore
import com.ye.zhijiantheater.data.vault.VaultImageTarget
import com.ye.zhijiantheater.data.workspace.Workspace
import com.ye.zhijiantheater.util.GallerySaver
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class GalleryManageController internal constructor(
    private val app: ZhijianApp,
    private val repo: TheaterRepository,
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<TheaterUiState>,
    private val prefsMutex: Mutex,
    private val showToast: (String) -> Unit,
    private val removeLightboxItems: (TheaterUiState, (LightboxItem) -> Boolean) -> TheaterUiState,
    private val launchScoped: (suspend CoroutineScope.() -> Unit) -> Unit = { block -> scope.launch(block = block) },
) {
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private fun isSameWorkspace(origin: Workspace): Boolean = state.value.connection.workspace == origin

    private fun canMutateCurrent(): Boolean {
        if (state.value.isOfflineReadOnly) {
            showToast("离线只读模式暂不支持修改图库")
            return false
        }
        return true
    }

    fun importFromUri(projectId: String, uri: Uri, customLabel: String = "", onImported: (() -> Unit)? = null) {
        if (projectId.isBlank() || _busy.value || !canMutateCurrent()) return
        val origin = state.value.connection.workspace
        _busy.value = true
        launchScoped {
            try {
                val label = withContext(Dispatchers.IO) {
                    VaultGalleryStore.sanitizeLabel(customLabel).ifBlank { resolveDefaultLabel(uri) }
                }
                if (origin is Workspace.Local) {
                    val staging = app.cacheDir.resolve("gallery-import")
                    val res = prefsMutex.withLock {
                        if (!isSameWorkspace(origin)) return@withLock null
                        repo.importLocalGalleryImage(projectId, { openUriStream(uri) }, label, staging)
                    } ?: return@launchScoped
                    if (!res.ok || res.item == null) {
                        showToast(res.error ?: "导入图片失败")
                        return@launchScoped
                    }
                    val item = res.item
                    if (isSameWorkspace(origin)) {
                        state.update { cur ->
                            val th = cur.session.theater
                            if (cur.connection.workspace != origin || th?.project?.id != projectId) cur else {
                                val merged = listOf(item) + th.gallery.filterNot { it.filename == item.filename }
                                cur.copy(session = cur.session.copy(theater = th.copy(gallery = merged)))
                            }
                        }
                        refreshBooksSilently(origin)
                        showToast("已导入「${item.label}」至角色画廊")
                        onImported?.invoke()
                    }
                } else {
                    val encoded = withContext(Dispatchers.IO) { encodeSanitizedJpegBase64(uri) }
                    val res = prefsMutex.withLock {
                        if (!isSameWorkspace(origin)) return@withLock null
                        repo.importRemoteSceneImage(projectId, encoded, label)
                    } ?: return@launchScoped
                    if (!res.ok || res.scene == null) {
                        showToast(res.error ?: "上传图片失败")
                        return@launchScoped
                    }
                    val scene = res.scene
                    if (isSameWorkspace(origin)) {
                        state.update { cur ->
                            val th = cur.session.theater
                            if (cur.connection.workspace != origin || th?.project?.id != projectId) cur else {
                                val merged = listOf(scene) + th.scenes.filterNot { it.id == scene.id }
                                cur.copy(session = cur.session.copy(theater = th.copy(scenes = merged)))
                            }
                        }
                        refreshRemoteSnapshotIfNeeded(origin, projectId)
                        refreshBooksSilently(origin)
                        showToast("已导入「${scene.caption}」至剧照册")
                        onImported?.invoke()
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                showToast(err.message ?: "导入图片失败")
            } finally {
                _busy.value = false
            }
        }
    }

    fun setBackdrop(projectId: String, fileParam: String?, sceneId: String?, onDone: (() -> Unit)? = null) {
        val ref = resolveImageRef(fileParam, sceneId)
        if (projectId.isBlank() || ref.isBlank() || !canMutateCurrent()) return
        val origin = state.value.connection.workspace
        val imgUrl = TheaterImagePaths.imagePath(projectId, ref)
        launchScoped {
            prefsMutex.withLock {
                if (!isSameWorkspace(origin)) return@withLock
                try {
                    val res = repo.updateTheaterPref(projectId, TheaterPrefChange.BackdropImage(ref))
                    if (!res.ok) {
                        showToast(res.error ?: "设置剧场底图失败")
                        return@withLock
                    }
                    if (!isSameWorkspace(origin)) return@withLock
                    state.update { cur ->
                        if (cur.connection.workspace != origin) return@update cur
                        val th = cur.session.theater
                        val nextTheater = if (th?.project?.id == projectId) {
                            val nextPrefs = th.prefs.copy(bgEnabled = true, mobileBgImage = ref)
                            th.copy(prefs = nextPrefs, bgEnabled = true, bgImageFile = ref, bgImageUrl = imgUrl)
                        } else th
                        val nextNovels = cur.connection.novels.map {
                            if (it.id == projectId) it.copy(coverBgUrl = imgUrl) else it
                        }
                        cur.copy(
                            connection = cur.connection.copy(novels = nextNovels),
                            session = cur.session.copy(theater = nextTheater),
                        )
                    }
                    showToast("已设为剧场底图并开启电影底图")
                    refreshRemoteSnapshotIfNeeded(origin, projectId)
                    onDone?.invoke()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Exception) {
                    showToast("设置底图失败：${err.message}")
                }
            }
        }
    }

    fun setRoleAvatar(
        projectId: String,
        fileParam: String?,
        sceneId: String?,
        isHeroine: Boolean,
        onDone: (() -> Unit)? = null,
    ) {
        val ref = resolveImageRef(fileParam, sceneId)
        if (projectId.isBlank() || ref.isBlank() || !canMutateCurrent()) return
        val origin = state.value.connection.workspace
        val thumbUrl = TheaterImagePaths.imagePath(projectId, ref, thumb = true)
        launchScoped {
            prefsMutex.withLock {
                if (!isSameWorkspace(origin)) return@withLock
                try {
                    val res = repo.updateRoleAvatar(projectId, ref, isHeroine)
                    if (!res.ok) {
                        showToast(res.error ?: "头像保存失败")
                        return@withLock
                    }
                    if (!isSameWorkspace(origin)) return@withLock
                    state.update { cur ->
                        if (cur.connection.workspace != origin) return@update cur
                        val th = cur.session.theater
                        val nextTheater = if (th?.project?.id == projectId) {
                            if (isHeroine) th.copy(heroineAvatarFile = ref, heroineAvatarUrl = thumbUrl)
                            else th.copy(playerAvatarFile = ref, playerAvatarUrl = thumbUrl)
                        } else th
                        val nextNovels = if (isHeroine) {
                            cur.connection.novels.map { if (it.id == projectId) it.copy(heroineAvatarUrl = thumbUrl) else it }
                        } else cur.connection.novels
                        cur.copy(
                            connection = cur.connection.copy(novels = nextNovels),
                            session = cur.session.copy(theater = nextTheater),
                        )
                    }
                    showToast(if (isHeroine) "已设为女主头像" else "已设为我的头像")
                    refreshRemoteSnapshotIfNeeded(origin, projectId)
                    onDone?.invoke()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Exception) {
                    showToast("头像保存失败：${err.message}")
                }
            }
        }
    }

    fun renameImage(
        projectId: String,
        fileParam: String?,
        sceneId: String?,
        newLabel: String,
        onDone: (() -> Unit)? = null,
    ) {
        val clean = VaultGalleryStore.sanitizeLabel(newLabel)
        if (projectId.isBlank() || clean.isBlank()) {
            showToast("名称不能为空")
            return
        }
        if (!canMutateCurrent()) return
        val origin = state.value.connection.workspace
        launchScoped {
            prefsMutex.withLock {
                if (!isSameWorkspace(origin)) return@withLock
                try {
                    val res = repo.renameImage(projectId, fileParam, sceneId, clean)
                    if (!res.ok) {
                        showToast(res.error ?: "修改名称失败")
                        return@withLock
                    }
                    if (!isSameWorkspace(origin)) return@withLock
                    state.update { cur ->
                        if (cur.connection.workspace != origin) return@update cur
                        val th = cur.session.theater
                        val sameProject = th != null && th.project.id == projectId
                        val nextTheater = if (sameProject) {
                            th.copy(
                                scenes = if (!sceneId.isNullOrBlank()) {
                                    th.scenes.map { if (it.id == sceneId) it.copy(caption = clean) else it }
                                } else th.scenes,
                                gallery = if (!fileParam.isNullOrBlank()) {
                                    th.gallery.map { if (it.filename == fileParam) it.copy(label = clean) else it }
                                } else th.gallery,
                            )
                        } else th
                        val nextLightbox = if (sameProject) {
                            cur.reader.lightboxItems.map { item ->
                                val hitScene = !sceneId.isNullOrBlank() && item.sceneId == sceneId
                                val hitFile = !fileParam.isNullOrBlank() && item.galleryFile == fileParam
                                if (hitScene || hitFile) item.copy(title = clean) else item
                            }
                        } else cur.reader.lightboxItems
                        cur.copy(
                            session = cur.session.copy(theater = nextTheater),
                            reader = cur.reader.copy(lightboxItems = nextLightbox),
                        )
                    }
                    showToast("已更新图片名称")
                    refreshRemoteSnapshotIfNeeded(origin, projectId)
                    onDone?.invoke()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Exception) {
                    showToast("修改名称失败：${err.message}")
                }
            }
        }
    }

    fun deleteImages(
        projectId: String,
        targets: List<VaultImageTarget>,
        onDone: ((deletedRefs: Set<String>) -> Unit)? = null,
    ) {
        if (projectId.isBlank() || targets.isEmpty() || _busy.value || !canMutateCurrent()) return
        val origin = state.value.connection.workspace
        _busy.value = true
        launchScoped {
            val removedFiles = mutableSetOf<String>()
            val removedScenes = mutableSetOf<String>()
            var deletedCount = 0
            var hadFailure = false
            try {
                prefsMutex.withLock {
                    if (!isSameWorkspace(origin)) return@withLock
                    if (origin is Workspace.Local) {
                        val res = repo.deleteLocalGalleryImages(projectId, targets)
                        if (!res.ok) {
                            showToast(res.error ?: "删除图片失败")
                            hadFailure = true
                            return@withLock
                        }
                        deletedCount = res.deletedCount
                        removedFiles += res.deletedFileParams
                        removedScenes += res.deletedSceneIds
                    } else {
                        for (target in targets) {
                            if (!isSameWorkspace(origin)) break
                            val res = try {
                                when {
                                    target.sceneId.isNotBlank() -> repo.deleteScene(projectId, target.sceneId)
                                    target.fileParam.isNotBlank() -> repo.deleteGallery(projectId, target.fileParam)
                                    else -> continue
                                }
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (err: Exception) {
                                hadFailure = true
                                continue
                            }
                            if (res.ok) {
                                deletedCount++
                                if (target.sceneId.isNotBlank()) removedScenes += target.sceneId
                                else if (target.fileParam.isNotBlank()) removedFiles += target.fileParam
                            } else {
                                hadFailure = true
                            }
                        }
                    }
                }
            } catch (ce: CancellationException) {
                applyDeletedState(origin, projectId, removedFiles, removedScenes)
                throw ce
            } finally {
                if (removedFiles.isNotEmpty() || removedScenes.isNotEmpty()) {
                    applyDeletedState(origin, projectId, removedFiles, removedScenes)
                    refreshRemoteSnapshotIfNeeded(origin, projectId)
                    refreshBooksSilently(origin)
                }
                _busy.value = false
            }
            val removedRefs = removedFiles + removedScenes.map { "scene:$it" }
            when {
                deletedCount == 0 && hadFailure -> showToast("删除图片失败，请重试")
                deletedCount > 0 && hadFailure -> showToast("已删除 $deletedCount 张，部分失败可重试")
                deletedCount > 1 -> showToast("已删除 $deletedCount 张图片")
                deletedCount == 1 -> showToast("已删除图片")
            }
            if (removedRefs.isNotEmpty()) onDone?.invoke(removedRefs)
        }
    }

    private fun applyDeletedState(
        origin: Workspace,
        projectId: String,
        removedFiles: Set<String>,
        removedScenes: Set<String>,
    ) {
        if (!isSameWorkspace(origin)) return
        val removedRefs = removedFiles + removedScenes.map { "scene:$it" }
        state.update { cur ->
            if (cur.connection.workspace != origin) return@update cur
            val sameProj = cur.session.theater?.project?.id == projectId
            val cleaned = if (sameProj) {
                removeLightboxItems(cur) { item ->
                    (item.sceneId != null && item.sceneId in removedScenes) ||
                        (item.galleryFile != null && item.galleryFile in removedFiles)
                }
            } else cur
            val th = cleaned.session.theater
            val nextTheater = if (sameProj && th != null) {
                val clearBg = th.bgImageFile in removedRefs
                val clearHeroine = th.heroineAvatarFile in removedRefs
                val clearPlayer = th.playerAvatarFile in removedRefs
                th.copy(
                    gallery = th.gallery.filterNot { it.filename in removedFiles },
                    scenes = th.scenes.filterNot { it.id in removedScenes },
                    bgEnabled = if (clearBg) false else th.bgEnabled,
                    bgImageFile = if (clearBg) "" else th.bgImageFile,
                    bgImageUrl = if (clearBg) "" else th.bgImageUrl,
                    heroineAvatarFile = if (clearHeroine) "" else th.heroineAvatarFile,
                    heroineAvatarUrl = if (clearHeroine) "" else th.heroineAvatarUrl,
                    playerAvatarFile = if (clearPlayer) "" else th.playerAvatarFile,
                    playerAvatarUrl = if (clearPlayer) "" else th.playerAvatarUrl,
                    prefs = if (clearBg) th.prefs.copy(bgEnabled = false, mobileBgImage = "") else th.prefs,
                )
            } else th
            cleaned.copy(session = cleaned.session.copy(theater = nextTheater))
        }
    }

    fun saveImageToSystemAlbum(path: String, title: String) {
        if (path.isBlank()) return
        val origin = state.value.connection.workspace
        scope.launch {
            state.update { it.copy(reader = it.reader.copy(savingImage = true)) }
            val result = try {
                val safeName = title.ifBlank { "zhijian_still" }
                if (origin is Workspace.Local) {
                    val file = requireNotNull(repo.vault?.resolveLocalBlobForImagePath(path)) { "本机找不到这张图片" }
                    GallerySaver.saveLocalImageToAlbum(app, file, safeName)
                } else {
                    val url = app.gatewayClient.resolveImageUrl(path)
                    GallerySaver.saveImageToAlbum(app, app.gatewayClient.httpClient, url, safeName)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                Result.failure(err)
            } finally {
                state.update { it.copy(reader = it.reader.copy(savingImage = false)) }
            }
            result.onSuccess { fileName ->
                showToast("已保存到系统相册 · Pictures/指尖剧场/$fileName")
            }.onFailure { err ->
                showToast("保存失败：${err.message}")
            }
        }
    }

    private suspend fun refreshBooksSilently(origin: Workspace) {
        if (!isSameWorkspace(origin)) return
        try {
            val loaded = repo.loadBootstrap()
            if (!isSameWorkspace(origin) || !loaded.data.ok) return
            state.update { cur ->
                if (cur.connection.workspace != origin) cur
                else cur.copy(connection = cur.connection.copy(novels = loaded.data.novels))
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (ignored: Exception) {
            // Silent metadata refresh: never interrupt reading route
        }
    }

    private suspend fun refreshRemoteSnapshotIfNeeded(origin: Workspace, projectId: String) {
        if (origin is Workspace.Local || !isSameWorkspace(origin)) return
        try {
            repo.loadTheater(projectId)
        } catch (ce: CancellationException) {
            throw ce
        } catch (ignored: Exception) {
            // Non-fatal: bookshelf/theater snapshot refreshes on next open
        }
    }

    private fun openUriStream(uri: Uri) =
        app.contentResolver.openInputStream(uri) ?: throw IOException("无法读取所选图片")

    private fun resolveDefaultLabel(uri: Uri): String {
        val raw = app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }.orEmpty()
        val stem = raw.substringBeforeLast('.').trim()
        return VaultGalleryStore.sanitizeLabel(stem).ifBlank { "自定义图片" }
    }

    private fun encodeSanitizedJpegBase64(uri: Uri): String {
        val limits = VaultGalleryStore.GALLERY_IMPORT_LIMITS
        val staging = app.cacheDir.resolve("gallery-upload")
        Files.createDirectories(staging.toPath())
        val temp = Files.createTempDirectory(staging.toPath(), "up-").toFile()
        try {
            val raw = temp.resolve("raw")
            openUriStream(uri).use { input ->
                raw.outputStream().use { out ->
                    val buf = ByteArray(16 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > limits.imageBytes) throw IOException("图片体积超过上限")
                        out.write(buf, 0, n)
                    }
                }
            }
            val clean = temp.resolve("clean.jpg")
            AndroidCardImageSanitizer.sanitize(raw, clean, CardImageRole.COVER, limits)
            val bytes = clean.readBytes()
            if (bytes.size > 4 * 1024 * 1024) throw IOException("压缩后图片仍大于 4MB，请换一张更小的图片")
            return Base64.encodeToString(bytes, Base64.NO_WRAP)
        } finally {
            temp.deleteRecursively()
        }
    }

    companion object {
        fun resolveImageRef(fileParam: String?, sceneId: String?): String =
            sceneId?.takeIf(String::isNotBlank)?.let { "scene:$it" } ?: fileParam?.trim().orEmpty()
    }
}
