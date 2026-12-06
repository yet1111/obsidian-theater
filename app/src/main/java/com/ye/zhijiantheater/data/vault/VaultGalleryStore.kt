package com.ye.zhijiantheater.data.vault

import androidx.room.withTransaction
import com.ye.zhijiantheater.data.cardimport.AndroidCardImageSanitizer
import com.ye.zhijiantheater.data.cardimport.CardImageRole
import com.ye.zhijiantheater.data.cardimport.CardImageSanitizer
import com.ye.zhijiantheater.data.cardimport.CardImportLimits
import com.ye.zhijiantheater.data.local.OfflineDb
import com.ye.zhijiantheater.data.local.VaultAssetEntity
import com.ye.zhijiantheater.data.local.VaultGalleryDao
import com.ye.zhijiantheater.data.model.GalleryItem
import com.ye.zhijiantheater.data.prologue.prologueImagePath
import com.ye.zhijiantheater.util.TheaterLog
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class VaultImageTarget(
    val fileParam: String = "",
    val sceneId: String = "",
)

data class VaultMediaUpdateResult(
    val ok: Boolean,
    val fileParam: String = "",
    val downloadPath: String = "",
    val bgEnabled: Boolean = false,
    val error: String? = null,
)

data class VaultDeleteImagesResult(
    val ok: Boolean,
    val deletedCount: Int = 0,
    val deletedFileParams: Set<String> = emptySet(),
    val deletedSceneIds: Set<String> = emptySet(),
    val clearedBackdrop: Boolean = false,
    val clearedHeroineAvatar: Boolean = false,
    val clearedPlayerAvatar: Boolean = false,
    val error: String? = null,
)

data class VaultImportedImageResult(
    val ok: Boolean,
    val item: GalleryItem? = null,
    val error: String? = null,
)

class VaultGalleryStore internal constructor(
    private val dao: VaultGalleryDao,
    private val blobs: VaultBlobStore,
    private val mutationLock: VaultBlobMutationLock,
    private val invalidateIndex: () -> Unit,
    private val sanitizer: CardImageSanitizer = AndroidCardImageSanitizer,
    private val limits: CardImportLimits = GALLERY_IMPORT_LIMITS,
    private val runInTx: suspend (suspend () -> Any?) -> Any? = { block -> block() },
) {
    constructor(
        db: OfflineDb,
        blobs: VaultBlobStore,
        mutationLock: VaultBlobMutationLock,
        invalidateIndex: () -> Unit,
        sanitizer: CardImageSanitizer = AndroidCardImageSanitizer,
        limits: CardImportLimits = GALLERY_IMPORT_LIMITS,
    ) : this(
        dao = db.vaultGalleryDao(),
        blobs = blobs,
        mutationLock = mutationLock,
        invalidateIndex = invalidateIndex,
        sanitizer = sanitizer,
        limits = limits,
        runInTx = { block -> db.withTransaction { block() } },
    )

    @Suppress("UNCHECKED_CAST")
    private suspend fun <T> inTransaction(block: suspend () -> T): T = runInTx { block() } as T

    suspend fun importImage(
        projectId: String,
        ownerKey: String,
        openStream: () -> InputStream,
        rawLabel: String,
        stagingDir: File,
    ): VaultImportedImageResult = withContext(Dispatchers.IO) {
        Files.createDirectories(stagingDir.toPath())
        val tempDir = Files.createTempDirectory(stagingDir.toPath(), "gal-").toFile()
        try {
            val rawFile = tempDir.resolve("input")
            openStream().use { input ->
                rawFile.outputStream().use { output -> copyBounded(input, output, limits.imageBytes) }
            }
            val cleanFile = tempDir.resolve("sanitized.jpg")
            sanitizer.sanitize(rawFile, cleanFile, CardImageRole.COVER, limits)
            val digest = MessageDigest.getInstance("SHA-256")
            DigestInputStream(cleanFile.inputStream(), digest).use { copyBounded(it, null, limits.imageBytes) }
            val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
            val cleanLabel = sanitizeLabel(rawLabel).ifBlank { "自定义图片" }
            val fileParam = "img_${UUID.randomUUID().toString().replace("-", "").take(12)}.jpg"
            val assetKey = "gallery:$fileParam"
            val bytes = cleanFile.length()

            mutationLock.withBlobMutation {
                cleanFile.inputStream().use { blobs.writeVerifiedBlob(sha256, it, limits.imageBytes) }
                val inserted = try {
                    inTransaction {
                        val novel = dao.findOwnedNovel(projectId, ownerKey) ?: return@inTransaction null
                        val logicalId = novel.legacyProjectId.ifBlank { novel.bookId }
                        val path = prologueImagePath(logicalId, fileParam)
                        val entity = VaultAssetEntity(
                            bookId = novel.bookId,
                            assetKey = assetKey,
                            kind = "gallery",
                            fileParam = fileParam,
                            label = cleanLabel,
                            group = "我的图库",
                            mime = "image/jpeg",
                            sha256 = sha256,
                            sizeBytes = bytes,
                            downloadPath = path,
                            caption = cleanLabel,
                            localReady = true,
                        )
                        dao.upsertAsset(entity)
                        GalleryItem(fileParam, cleanLabel, "我的图库", bytes, path, path)
                    }
                } catch (err: Exception) {
                    withContext(NonCancellable) { pruneBlobsSafely() }
                    throw err
                }
                if (inserted == null) {
                    pruneBlobsSafely()
                    return@withBlobMutation VaultImportedImageResult(false, error = "未找到目标本地书目")
                }
                invalidateIndex()
                VaultImportedImageResult(true, item = inserted)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Exception) {
            VaultImportedImageResult(false, error = err.message ?: "导入图片失败")
        } finally {
            tempDir.deleteRecursively()
        }
    }

    suspend fun setBackdrop(projectId: String, ownerKey: String, fileOrSceneRef: String): VaultMediaUpdateResult =
        withContext(Dispatchers.IO) {
            inTransaction {
                val novel = dao.findOwnedNovel(projectId, ownerKey)
                    ?: return@inTransaction VaultMediaUpdateResult(false, error = "未找到目标本地书目")
                val target = resolveAsset(novel.bookId, fileOrSceneRef)
                    ?: return@inTransaction VaultMediaUpdateResult(false, error = "未找到目标图片")
                val prefs = parsePrefsObject(novel.prefsJson) + mapOf(
                    "bgEnabled" to JsonPrimitive(true),
                    "mobileBgImage" to JsonPrimitive(target.fileParam),
                    "bgImage" to JsonPrimitive(target.fileParam),
                )
                dao.updateNovelMedia(
                    bookId = novel.bookId,
                    coverBgAssetKey = target.assetKey,
                    bgEnabled = true,
                    heroineAvatarAssetKey = novel.heroineAvatarAssetKey,
                    playerAvatarAssetKey = novel.playerAvatarAssetKey,
                    prefsJson = JsonObject(prefs).toString(),
                    updatedAtMs = System.currentTimeMillis(),
                )
                invalidateIndex()
                VaultMediaUpdateResult(true, target.fileParam, target.downloadPath, bgEnabled = true)
            }
        }

    suspend fun setRoleAvatar(
        projectId: String,
        ownerKey: String,
        fileOrSceneRef: String,
        isHeroine: Boolean,
    ): VaultMediaUpdateResult = withContext(Dispatchers.IO) {
        inTransaction {
            val novel = dao.findOwnedNovel(projectId, ownerKey)
                ?: return@inTransaction VaultMediaUpdateResult(false, error = "未找到目标本地书目")
            val target = if (fileOrSceneRef.isBlank()) null else resolveAsset(novel.bookId, fileOrSceneRef)
                ?: return@inTransaction VaultMediaUpdateResult(false, error = "未找到目标图片")
            val prefKey = if (isHeroine) "heroineAvatar" else "playerAvatar"
            val prefs = parsePrefsObject(novel.prefsJson) + (prefKey to JsonPrimitive(target?.fileParam.orEmpty()))
            dao.updateNovelMedia(
                bookId = novel.bookId,
                coverBgAssetKey = novel.coverBgAssetKey,
                bgEnabled = novel.bgEnabled,
                heroineAvatarAssetKey = if (isHeroine) target?.assetKey.orEmpty() else novel.heroineAvatarAssetKey,
                playerAvatarAssetKey = if (isHeroine) novel.playerAvatarAssetKey else target?.assetKey.orEmpty(),
                prefsJson = JsonObject(prefs).toString(),
                updatedAtMs = System.currentTimeMillis(),
            )
            invalidateIndex()
            VaultMediaUpdateResult(true, target?.fileParam.orEmpty(), target?.downloadPath.orEmpty(), novel.bgEnabled)
        }
    }

    suspend fun renameImage(projectId: String, ownerKey: String, fileOrSceneRef: String, newLabel: String): Boolean =
        withContext(Dispatchers.IO) {
            val clean = sanitizeLabel(newLabel)
            if (clean.isBlank()) return@withContext false
            inTransaction {
                val novel = dao.findOwnedNovel(projectId, ownerKey) ?: return@inTransaction false
                val target = resolveAsset(novel.bookId, fileOrSceneRef) ?: return@inTransaction false
                dao.updateAssetLabel(novel.bookId, target.assetKey, clean, clean) > 0
            }
        }

    suspend fun deleteImages(
        projectId: String,
        ownerKey: String,
        targets: List<VaultImageTarget>,
    ): VaultDeleteImagesResult = withContext(Dispatchers.IO) {
        if (targets.isEmpty()) return@withContext VaultDeleteImagesResult(true)
        mutationLock.withBlobMutation {
            val result = inTransaction {
                val novel = dao.findOwnedNovel(projectId, ownerKey)
                    ?: return@inTransaction VaultDeleteImagesResult(false, error = "未找到目标本地书目")
                val assets = dao.listAssets(novel.bookId)
                val targetFiles = targets.mapNotNull { it.fileParam.takeIf(String::isNotBlank) }.toSet()
                val targetScenes = targets.mapNotNull { it.sceneId.takeIf(String::isNotBlank) }.toSet()
                val matched = assets.filter { asset ->
                    (asset.fileParam.isNotBlank() && asset.fileParam in targetFiles) ||
                        (asset.sceneId.isNotBlank() && (asset.sceneId in targetScenes || "scene:${asset.sceneId}" in targetFiles))
                }
                if (matched.isEmpty()) return@inTransaction VaultDeleteImagesResult(false, error = "未找到待删除图片")
                val keys = matched.map { it.assetKey }.distinct()
                val removedKeys = keys.toSet()
                val removedFiles = matched.mapNotNull { it.fileParam.takeIf(String::isNotBlank) }.toSet()
                val removedScenes = matched.mapNotNull { it.sceneId.takeIf(String::isNotBlank) }.toSet()
                val removedRefs = removedFiles + removedScenes.map { "scene:$it" }
                keys.chunked(DELETE_BATCH_SIZE).forEach { chunk -> dao.deleteAssets(novel.bookId, chunk) }

                val prefs = parsePrefsObject(novel.prefsJson).toMutableMap()
                val curMobileBg = prefs["mobileBgImage"]?.jsonPrimitive?.content.orEmpty()
                val curDesktopBg = prefs["bgImage"]?.jsonPrimitive?.content.orEmpty()
                val clearedCover = novel.coverBgAssetKey.isNotBlank() && novel.coverBgAssetKey in removedKeys
                val clearedMobileBg = curMobileBg.isNotBlank() && curMobileBg in removedRefs
                val clearedDesktopBg = curDesktopBg.isNotBlank() && curDesktopBg in removedRefs
                val clearedBg = clearedCover || clearedMobileBg || clearedDesktopBg
                val clearedHeroine = novel.heroineAvatarAssetKey.isNotBlank() && novel.heroineAvatarAssetKey in removedKeys
                val clearedPlayer = novel.playerAvatarAssetKey.isNotBlank() && novel.playerAvatarAssetKey in removedKeys
                if (clearedBg || clearedHeroine || clearedPlayer) {
                    if (clearedMobileBg || clearedCover) prefs["mobileBgImage"] = JsonPrimitive("")
                    if (clearedDesktopBg || clearedCover) prefs["bgImage"] = JsonPrimitive("")
                    val remainingMobile = prefs["mobileBgImage"]?.jsonPrimitive?.content.orEmpty()
                    val remainingDesktop = prefs["bgImage"]?.jsonPrimitive?.content.orEmpty()
                    val nextBgEnabled = if (clearedCover || (remainingMobile.isBlank() && remainingDesktop.isBlank())) {
                        prefs["bgEnabled"] = JsonPrimitive(false)
                        false
                    } else novel.bgEnabled
                    if (clearedHeroine) prefs["heroineAvatar"] = JsonPrimitive("")
                    if (clearedPlayer) prefs["playerAvatar"] = JsonPrimitive("")
                    dao.updateNovelMedia(
                        bookId = novel.bookId,
                        coverBgAssetKey = if (clearedCover) "" else novel.coverBgAssetKey,
                        bgEnabled = nextBgEnabled,
                        heroineAvatarAssetKey = if (clearedHeroine) "" else novel.heroineAvatarAssetKey,
                        playerAvatarAssetKey = if (clearedPlayer) "" else novel.playerAvatarAssetKey,
                        prefsJson = JsonObject(prefs).toString(),
                        updatedAtMs = System.currentTimeMillis(),
                    )
                }
                VaultDeleteImagesResult(
                    ok = true,
                    deletedCount = keys.size,
                    deletedFileParams = removedFiles,
                    deletedSceneIds = removedScenes,
                    clearedBackdrop = clearedCover || (clearedBg && !novel.bgEnabled),
                    clearedHeroineAvatar = clearedHeroine,
                    clearedPlayerAvatar = clearedPlayer,
                )
            }
            if (result.ok) {
                invalidateIndex()
                pruneBlobsSafely()
            }
            result
        }
    }

    private suspend fun pruneBlobsSafely() {
        try {
            blobs.pruneUnreferenced(dao.referencedHashes().toSet())
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Exception) {
            TheaterLog.w("VaultGalleryStore", "prune_unreferenced_failed", err)
        }
    }

    private suspend fun resolveAsset(bookId: String, fileOrSceneRef: String): VaultAssetEntity? {
        val clean = fileOrSceneRef.trim()
        if (clean.isBlank()) return null
        if (clean.startsWith("scene:")) {
            val sid = clean.removePrefix("scene:").trim()
            if (sid.isNotBlank()) {
                dao.findAssetBySceneId(bookId, sid)?.let { return it }
            }
            return dao.findAssetByFileParam(bookId, clean)
        }
        return dao.findAssetByFileParam(bookId, clean) ?: dao.findAssetBySceneId(bookId, clean)
    }

    private fun parsePrefsObject(raw: String): Map<String, kotlinx.serialization.json.JsonElement> = try {
        Json.parseToJsonElement(raw).jsonObject
    } catch (invalid: IllegalArgumentException) {
        emptyMap()
    }

    companion object {
        private const val DELETE_BATCH_SIZE = 900
        val GALLERY_IMPORT_LIMITS = CardImportLimits(coverEdge = 3200, imageBytes = 20L * 1024 * 1024)

        fun sanitizeLabel(raw: String): String =
            raw.replace(Regex("[\\u0000-\\u001F\\u007F]"), " ").trim().take(60)

        private fun copyBounded(input: InputStream, output: java.io.OutputStream?, maxBytes: Long) {
            val buf = ByteArray(16 * 1024)
            var total = 0L
            while (true) {
                val read = input.read(buf)
                if (read < 0) break
                total += read
                if (total > maxBytes) throw IOException("图片超过大小上限")
                output?.write(buf, 0, read)
            }
        }
    }
}
