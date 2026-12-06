package com.ye.zhijiantheater.ui

import com.ye.zhijiantheater.data.TheaterCacheStore
import com.ye.zhijiantheater.data.vault.HomeTreasuryRepository
import com.ye.zhijiantheater.data.vault.SavedBookCardDetail
import com.ye.zhijiantheater.data.vault.SavedQuote
import com.ye.zhijiantheater.data.vault.VaultBlobStore
import com.ye.zhijiantheater.data.model.NovelSummary
import com.ye.zhijiantheater.data.model.VolumeColophonCard
import com.ye.zhijiantheater.ui.screens.home.HomeShelfLogic
import com.ye.zhijiantheater.ui.screens.home.ShelfSortMode
import android.net.Uri
import android.provider.OpenableColumns
import coil.imageLoader
import com.ye.zhijiantheater.ZhijianApp
import com.ye.zhijiantheater.data.backup.BackupInspectSummary
import com.ye.zhijiantheater.data.backup.BackupKdfProfile
import com.ye.zhijiantheater.data.cardimport.CardImportDestination
import com.ye.zhijiantheater.data.cardimport.CardImportPreview
import com.ye.zhijiantheater.data.cardimport.MacCardImportLogic
import com.ye.zhijiantheater.data.relay.CustomUsageRate
import com.ye.zhijiantheater.data.relay.LocalUsagePricingConfig
import com.ye.zhijiantheater.data.workspace.AppEdition
import com.ye.zhijiantheater.data.workspace.Workspace
import com.ye.zhijiantheater.util.GallerySaver
import com.ye.zhijiantheater.util.KeepsakeRenderer
import com.ye.zhijiantheater.util.TheaterLog
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

class StudyVaultController internal constructor(
    private val app: ZhijianApp,
    private val scope: CoroutineScope,
    private val state: StateFlow<TheaterUiState>,
    private val open: (SheetState) -> Unit,
    private val enterLocal: suspend () -> Unit,
    private val reload: (String?, String?) -> Unit,
    private val toast: (String) -> Unit,
    private val isBusy: () -> Boolean = { state.value.session.isStreaming },
) {
    private val importer get() = app.vaultRepository.characterCardImporter
    private val backup get() = app.vaultRepository.backupManager
    private val resolver get() = app.contentResolver
    private val card = MutableStateFlow<Async<CardImportPreview>>(Async.Idle)
    val preview = card.asStateFlow()
    private val maintaining = AtomicBoolean(false)
    private val exportingQuote = AtomicBoolean(false)
    private val _exportingHomeQuote = MutableStateFlow(false)
    internal val exportingHomeQuote = _exportingHomeQuote.asStateFlow()
    @Volatile private var committingCard = false
    private var operation: Job? = null
    private var retained: CardImportPreview? = null
    val isMaintaining: Boolean get() = maintaining.get()
    var showMacSection = false
        private set

    init {
        scope.launch {
            state.map { it.reader.sheet == SheetState.CardImportPreview && it.route == AppRoute.BOOKSHELF }
                .distinctUntilChanged().collect { shown ->
                    if (!shown && !committingCard && card.value != Async.Idle) closePreview()
                }
        }
    }

    fun openSettings(mac: Boolean) {
        showMacSection = mac
        open(SheetState.StudySettings)
    }

    fun inspectCard(uri: Uri) {
        if (committingCard || maintaining.get()) return
        closePreview()
        open(SheetState.CardImportPreview)
        card.value = Async.Loading()
        operation = scope.launch {
            try {
                val hint = resolveDisplayName(uri)
                val result = importer.inspect({ input(uri) }, hint, app.cacheDir.resolve("card-preview"))
                retained = result
                card.value = Async.Success(result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                card.value = Async.Error(error.message ?: "无法读取角色卡")
            }
        }
    }

    fun commitCard(greeting: Int, read: Boolean) {
        val current = retained ?: return
        if (operation?.isActive == true || committingCard || !maintaining.compareAndSet(false, true)) return
        committingCard = true
        retained = null
        card.value = Async.Loading(current)
        operation = scope.launch {
            try {
                withContext(NonCancellable) {
                    current.use { preview ->
                        val conn = state.value.connection
                        val dest = MacCardImportLogic.resolveDestination(
                            AppEdition.allowMacGateway, conn.isLocalWorkspace, conn.transportMode,
                        )
                        if (dest == CardImportDestination.MAC_ONLINE) {
                            val payload = withContext(Dispatchers.IO) {
                                MacCardImportLogic.buildImportPayload(preview, greeting)
                            }
                            val res = app.gatewayClient.importCharacterCard(payload)
                            if (!res.ok || res.projectId.isBlank()) {
                                error(res.error ?: "导入到 Mac 书架失败")
                            }
                            val title = res.title.ifBlank { preview.card.bookTitle.ifBlank { preview.card.name } }
                            open(SheetState.None)
                            reload(res.projectId.takeIf { read }, res.sessionId.takeIf { read && it.isNotBlank() })
                            toast("已将「$title」收入 Mac 书架")
                        } else {
                            enterLocal()
                            val workspace = app.workspaceHolder.current.value as? Workspace.Local
                                ?: error("请切入本机书架后重试")
                            val book = importer.commit(preview, workspace.ownerKey, greeting)
                            open(SheetState.None)
                            reload(book.bookId.takeIf { read }, null)
                            val msg = if (dest == CardImportDestination.LOCAL_OFFLINE_FALLBACK) {
                                "Mac 离线，已先将「${book.title}」收入本机书架（可在书架一键切回 Mac）"
                            } else {
                                "已将「${book.title}」收入本机书架"
                            }
                            toast(msg)
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                card.value = Async.Error(error.message ?: "角色卡入架失败，请重新选择")
            } finally {
                committingCard = false
                maintaining.set(false)
            }
        }
    }

    fun closePreview() {
        if (committingCard) return
        operation?.cancel()
        operation = null
        retained?.close()
        retained = null
        card.value = Async.Idle
    }

    private fun resolveDisplayName(uri: Uri): String {
        val queried = try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        } catch (ignored: Exception) { null }
        return queried?.takeIf(String::isNotBlank) ?: uri.lastPathSegment.orEmpty()
    }

    private fun input(uri: Uri) = requireNotNull(resolver.openInputStream(uri)) { "无法读取所选文件" }
    private suspend fun localWorkspace() = Workspace.Local(app.prefs.ensureLocalWorkspaceId())

    suspend fun export(uri: Uri, password: String, profile: BackupKdfProfile): BackupInspectSummary {
        check(!isBusy()) { "请等待当前生成结束" }
        check(maintaining.compareAndSet(false, true)) { "当前已有维护任务进行中" }
        return try {
            withContext(Dispatchers.IO) {
                val source = app.workspaceHolder.current.value.takeIf { it.ownerKey.isNotBlank() } ?: localWorkspace()
                val exportDir = app.cacheDir.resolve("vault-backup-export")
                Files.createDirectories(exportDir.toPath())
                val staged = File.createTempFile("bundle-", ".zjvault", exportDir)
                try {
                    val summary = staged.outputStream().buffered().use { out ->
                        backup.exportBackup(source, out, password.toByteArray(), profile)
                    }
                    // Only open and truncate the user-chosen SAF destination after full encryption succeeds.
                    requireNotNull(resolver.openOutputStream(uri, "wt")) { "无法写入备份文件" }.use { dest ->
                        staged.inputStream().buffered().use { src -> src.copyTo(dest) }
                        dest.flush()
                    }
                    summary
                } finally {
                    staged.delete()
                }
            }
        } finally {
            maintaining.set(false)
        }
    }

    suspend fun inspect(uri: Uri, password: String) = withContext(Dispatchers.IO) {
        input(uri).use { backup.inspectBackup(it, password.toByteArray()) }
    }

    suspend fun restore(uri: Uri, password: String, expected: BackupInspectSummary): BackupInspectSummary {
        check(!isBusy()) { "请等待当前生成结束" }
        check(maintaining.compareAndSet(false, true)) { "当前已有维护任务进行中" }
        return try {
            restoreVerified(uri, password, expected)
        } finally {
            maintaining.set(false)
        }
    }

    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    private suspend fun restoreVerified(uri: Uri, password: String, expected: BackupInspectSummary): BackupInspectSummary {
        val result = withContext(Dispatchers.IO) {
            val local = localWorkspace()
            input(uri).use {
                backup.restoreBackup(local, it, password.toByteArray(), expected) {
                    check(!isBusy() && state.value.route == AppRoute.BOOKSHELF) {
                        "书架已离开或正在生成，请重新确认恢复"
                    }
                }
            }
        }
        // DB replacement has already committed; post-commit cache eviction and UI refresh must never fail restore.
        withContext(NonCancellable) {
            try {
                app.imageLoader.memoryCache?.clear()
                withContext(Dispatchers.IO) { app.imageLoader.diskCache?.clear() }
            } catch (err: Exception) {
                TheaterLog.w("Backup", "image_cache_clear_failed", err)
            }
            if (state.value.route == AppRoute.BOOKSHELF) {
                try {
                    if (!state.value.connection.isLocalWorkspace) enterLocal() else reload(null, null)
                } catch (err: Exception) {
                    TheaterLog.w("Backup", "post_restore_refresh_failed", err)
                    reload(null, null)
                }
            }
        }
        return result
    }

    private val homeRepository by lazy {
        val db = app.offlineDb
        val json = app.gatewayClient.json
        val cache = TheaterCacheStore(db.cacheDao(), db.localStateDao(), json, Dispatchers.IO,
            { app.prefs.current().legacySealRequired }, app.prefs::clearLegacySealRequired)
        HomeTreasuryRepository(db, json, cache)
    }

    fun togglePinBook(workspace: Workspace, bookId: String) = preference {
        app.prefs.togglePinBook(HomeShelfLogic.pinKey(workspace.ownerKey, bookId))
    }

    fun setShelfViewGrid(grid: Boolean) = preference { app.prefs.setShelfViewGrid(grid) }
    fun setShelfSortId(mode: ShelfSortMode) = preference { app.prefs.setShelfSortId(mode.id) }

    internal suspend fun loadReadingTimes(workspace: Workspace, books: List<NovelSummary>) =
        withContext(Dispatchers.IO) { homeRepository.readingTimes(workspace, books) }

    internal suspend fun storageBytes(): Long = withContext(Dispatchers.IO) {
        listOf(app.filesDir, app.cacheDir, app.getDatabasePath("offline").parentFile)
            .filterNotNull().sumOf { dir -> dir.walkTopDown().filter { it.isFile }.sumOf { it.length() } }
    }

    internal suspend fun loadGlobalTreasury(workspace: Workspace, books: List<NovelSummary>) =
        withContext(Dispatchers.IO) { homeRepository.load(workspace, books) }

    internal suspend fun deleteHomeColophon(workspace: Workspace, card: VolumeColophonCard) {
        check(app.workspaceHolder.current.value == workspace) { "工作区已切换" }
        withContext(Dispatchers.IO) { homeRepository.deleteColophon(workspace, card) }
    }

    internal fun exportHomeQuote(saved: SavedQuote) {
        if (!exportingQuote.compareAndSet(false, true)) return
        _exportingHomeQuote.value = true
        scope.launch {
            try {
                val hl = saved.quote
                val rawPath = saved.coverPath
                val remoteUrl = rawPath.takeIf { it.isNotBlank() && !state.value.connection.isLocalWorkspace }
                    ?.let { runCatching { app.gatewayClient.resolveImageUrl(it) }.getOrNull() }
                val localBlob = rawPath.takeIf(String::isNotBlank)?.let { app.vaultRepository.resolveLocalBlobForImagePath(it) }
                val speaker = hl.speaker.ifBlank { saved.heroineName.ifBlank { saved.title } }
                withContext(Dispatchers.IO) {
                    val bitmap = KeepsakeRenderer.renderQuotePostcard(app.gatewayClient.httpClient, saved.title, saved.heroineName,
                        hl.time, speaker, hl.text, remoteUrl, localBlob)
                    try {
                        GallerySaver.saveBitmapToAlbum(app, bitmap, "quote_${hl.id}_${System.currentTimeMillis()}").getOrThrow()
                    } finally {
                        bitmap.recycle()
                    }
                }
                toast("已保存高清书摘明信片至相册/指尖剧场")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                TheaterLog.w("Treasury", "home_quote_export_failed", error)
                toast(error.message ?: "书摘图保存失败")
            } finally {
                _exportingHomeQuote.value = false
                exportingQuote.set(false)
            }
        }
    }

    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    fun deleteLocalBook(workspace: Workspace, id: String) {
        if (workspace !is Workspace.Local || app.workspaceHolder.current.value != workspace) {
            toast("请在对应工作区管理书目")
            return
        }
        if (isBusy() || !maintaining.compareAndSet(false, true)) {
            toast("请等待当前任务完成")
            return
        }
        scope.launch {
            try {
                val message = withContext(NonCancellable + Dispatchers.IO) {
                    app.blobMutationLock.withBlobMutation {
                        check(app.workspaceHolder.current.value == workspace && !isBusy()) { "工作区或生成状态已变化" }
                        homeRepository.deleteBook(workspace, id)
                        app.vaultRepository.invalidateImageIndex()
                        try {
                            VaultBlobStore(app).pruneUnreferenced(app.offlineDb.vaultDao().referencedSha256s())
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            TheaterLog.w("Shelf", "blob_cleanup_failed", error)
                        }
                    }
                    try {
                        app.imageLoader.diskCache?.clear()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        TheaterLog.w("Shelf", "image_disk_cache_clear_failed", error)
                    }
                    try {
                        app.prefs.forgetShelfBook(HomeShelfLogic.pinKey(workspace.ownerKey, id), id)
                        "已从本机书架删除"
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        "书目已删除，阅读偏好清理失败"
                    }
                }
                try {
                    app.imageLoader.memoryCache?.clear()
                } catch (error: Exception) {
                    TheaterLog.w("Shelf", "image_memory_cache_clear_failed", error)
                }
                toast(message)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                toast(error.message ?: "删除失败")
            } finally {
                maintaining.set(false)
                if (state.value.route == AppRoute.BOOKSHELF && app.workspaceHolder.current.value == workspace) {
                    reload(null, null)
                }
            }
        }
    }

    internal suspend fun loadBookCardDetail(workspace: Workspace, projectId: String): SavedBookCardDetail? =
        withContext(Dispatchers.IO) { homeRepository.loadBookCardDetail(workspace, projectId) }

    fun renameLocalBook(
        workspace: Workspace,
        id: String,
        rawTitle: String,
        onRenamed: (String) -> Unit = {},
    ) {
        if (workspace !is Workspace.Local || app.workspaceHolder.current.value != workspace) {
            toast("请在对应本机书架修改书名")
            return
        }
        scope.launch {
            try {
                val updated = withContext(Dispatchers.IO) { homeRepository.renameBook(workspace, id, rawTitle) }
                onRenamed(updated)
                if (app.workspaceHolder.current.value == workspace) reload(null, null)
                toast("已更名为《$updated》")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                toast(error.message ?: "修改书名失败")
            }
        }
    }

    suspend fun readLocalUsagePricing(): LocalUsagePricingConfig = app.vaultRepository.readLocalUsagePricing()

    fun saveLocalUsageRate(
        modelKey: String?,
        rate: CustomUsageRate?,
        onSaved: (LocalUsagePricingConfig) -> Unit,
    ) {
        scope.launch {
            try {
                val updated = app.vaultRepository.saveLocalUsageRate(modelKey, rate)
                onSaved(updated)
                toast(if (rate == null) "已恢复默认参考费率" else "已保存实际费率")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                toast(error.message ?: "保存费率失败")
            }
        }
    }

    fun keepTopBar(enabled: Boolean) = preference { app.prefs.setKeepTopBarVisible(enabled) }
    fun eyecare(enabled: Boolean) = preference { app.prefs.setEyecare(enabled) }

    fun setMemoryModelOverride(model: String, displayLabel: String) {
        scope.launch {
            try {
                app.prefs.setMemoryModelOverride(model)
                toast(if (model.isBlank()) "后台记忆已设为跟随主力模型" else "后台记忆模型已切换：$displayLabel")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                toast("保存后台记忆模型失败")
            }
        }
    }

    private fun preference(write: suspend () -> Unit) {
        scope.launch {
            try { write() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { toast("保存阅读偏好失败") }
        }
    }
}
