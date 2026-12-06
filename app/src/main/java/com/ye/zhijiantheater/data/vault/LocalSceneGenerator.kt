package com.ye.zhijiantheater.data.vault

import com.ye.zhijiantheater.data.persona.PlayerIdentityResolver
import androidx.room.withTransaction
import com.ye.zhijiantheater.data.cardimport.AndroidCardImageSanitizer
import com.ye.zhijiantheater.data.cardimport.CardImageRole
import com.ye.zhijiantheater.data.cardimport.CardImageSanitizer
import com.ye.zhijiantheater.data.cardimport.CardImportLimits
import com.ye.zhijiantheater.data.local.OfflineDb
import com.ye.zhijiantheater.data.local.VaultAssetEntity
import com.ye.zhijiantheater.data.local.VaultGalleryDao
import com.ye.zhijiantheater.data.local.VaultNovelEntity
import com.ye.zhijiantheater.data.model.SceneGenerateResponse
import com.ye.zhijiantheater.data.model.SceneItem
import com.ye.zhijiantheater.data.model.StoryMoment
import com.ye.zhijiantheater.data.model.TheaterMessage
import com.ye.zhijiantheater.data.model.TheaterPrefs
import com.ye.zhijiantheater.data.prologue.prologueImagePath
import com.ye.zhijiantheater.data.relay.DirectImageClient
import com.ye.zhijiantheater.data.relay.DirectImageLogic
import com.ye.zhijiantheater.data.relay.DirectImageRequest
import com.ye.zhijiantheater.data.relay.DirectImageResult
import com.ye.zhijiantheater.data.relay.LocalImageRefPayload
import com.ye.zhijiantheater.data.relay.SceneMetaCodec
import com.ye.zhijiantheater.data.relay.ScenePromptLogic
import com.ye.zhijiantheater.data.relay.SceneReferenceSpec
import com.ye.zhijiantheater.util.TheaterLog
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

data class LocalSceneGenerateParams(
    val projectId: String,
    val ownerKey: String,
    val sessionId: String = "",
    val msgId: String = "",
    val regenerateOfSceneId: String = "",
    val style: String = "cinematic",
    val framing: String = "duo",
    val aspect: String = "landscape",
    val customNote: String = "",
)

class LocalSceneGenerator internal constructor(
    private val dao: VaultGalleryDao,
    private val blobs: VaultBlobStore,
    private val relayStore: VaultImageRelayStore,
    private val mutationLock: VaultBlobMutationLock,
    private val json: Json,
    private val refStagingDir: File,
    private val invalidateIndex: () -> Unit,
    private val caller: suspend (DirectImageRequest) -> DirectImageResult,
    private val sanitizer: CardImageSanitizer = AndroidCardImageSanitizer,
    private val runInTx: suspend (suspend () -> Any?) -> Any? = { block -> block() },
    private val clock: () -> Long = System::currentTimeMillis,
    private val effectiveIdentityResolver: PlayerIdentityResolver = { _, _ -> null },
    private val randomTag: () -> String = { UUID.randomUUID().toString().replace("-", "").take(6) },
) {
    constructor(
        db: OfflineDb,
        blobs: VaultBlobStore,
        relayStore: VaultImageRelayStore,
        mutationLock: VaultBlobMutationLock,
        json: Json,
        refStagingDir: File,
        invalidateIndex: () -> Unit,
        client: DirectImageClient,
        effectiveIdentityResolver: PlayerIdentityResolver = { _, _ -> null },
    ) : this(
        dao = db.vaultGalleryDao(),
        blobs = blobs,
        relayStore = relayStore,
        mutationLock = mutationLock,
        json = json,
        refStagingDir = refStagingDir,
        invalidateIndex = invalidateIndex,
        caller = client::generateImage,
        effectiveIdentityResolver = effectiveIdentityResolver,
        runInTx = { block -> db.withTransaction { block() } },
    )

    private val genLock = Mutex()

    @Suppress("UNCHECKED_CAST")
    private suspend fun <T> inTransaction(block: suspend () -> T): T = runInTx { block() } as T

    suspend fun generate(params: LocalSceneGenerateParams): SceneGenerateResponse {
        if (params.projectId.isBlank() || params.ownerKey.isBlank()) {
            return SceneGenerateResponse(ok = false, error = "无效小说项目 ID")
        }
        if (!genLock.tryLock()) {
            return SceneGenerateResponse(ok = false, error = "上一张剧照正在绘制中，请稍候片刻再试")
        }
        try {
            return withContext(Dispatchers.IO) { runGeneration(params) }
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Exception) {
            return SceneGenerateResponse(ok = false, error = err.message ?: "生成剧照失败，请稍后重试")
        } finally {
            genLock.unlock()
        }
    }

    private suspend fun runGeneration(params: LocalSceneGenerateParams): SceneGenerateResponse {
        val relay = try {
            relayStore.resolve(params.ownerKey)
        } catch (err: VaultCryptoException) {
            return SceneGenerateResponse(ok = false, error = "本机生图密钥无法解密，请重新保存生图接口配置")
        } catch (err: IOException) {
            return SceneGenerateResponse(ok = false, error = "生图配置文件已损坏，请重新填写并保存配置")
        }
        if (relay == null) {
            return SceneGenerateResponse(ok = false, error = "尚未配置生图接口，请先填写接口地址与 API Key")
        }
        val novel = dao.findOwnedNovel(params.projectId, params.ownerKey)
            ?: return SceneGenerateResponse(ok = false, error = "未找到目标本地书目")
        val assets = dao.listAssets(novel.bookId)
        val sessions = dao.listSessions(novel.bookId)
        val existingScenePairs = assets.filter { it.kind == "scene" }.map { asset ->
            val meta = SceneMetaCodec.decode(asset.group)
            SceneItem(
                id = asset.sceneId,
                msgId = asset.msgId,
                style = meta.style,
                framing = meta.framing,
                aspect = meta.aspect,
                caption = asset.caption,
                thumbUrl = asset.downloadPath,
                fullUrl = asset.downloadPath,
                createdAt = meta.createdAt,
            ) to meta.sessionId
        }
        val existingScenes = existingScenePairs.map { it.first }
        val regenId = params.regenerateOfSceneId.trim()
        val regenSourceSessionId = if (regenId.isNotEmpty()) {
            existingScenePairs.find { it.first.id == regenId }?.second.orEmpty()
        } else ""
        val preferredSessionId = regenSourceSessionId.ifBlank { params.sessionId.trim() }
        val activeSession = if (preferredSessionId.isNotEmpty()) {
            sessions.find { it.sessionId == preferredSessionId } ?: return SceneGenerateResponse(
                ok = false,
                error = "目标会话已不存在，已取消绘制以避免画错幕",
            )
        } else {
            VaultReadModelMapper.activeSession(sessions, null, null)
        }
        val messages = loadSessionMessages(novel.bookId, activeSession?.sessionId, activeSession?.source, activeSession?.headMsgId)
        val moment = decodeJson(novel.momentJson, null as StoryMoment?)
        val resolved = ScenePromptLogic.resolveTargetMessage(
            messages = messages,
            scenes = existingScenes,
            moment = moment,
            requestedMsgId = params.msgId,
            regenerateOfSceneId = regenId,
        )
        if (!resolved.error.isNullOrBlank()) {
            return SceneGenerateResponse(ok = false, error = resolved.error)
        }
        val cleanNote = params.customNote.replace(Regex("\\s+"), " ").trim().take(240)
        if (resolved.targetText.isBlank() && cleanNote.isBlank()) {
            return SceneGenerateResponse(ok = false, error = "当前暂无可供绘制的剧情正文，请先开始剧情或填写补充描述")
        }

        val cleanStyle = ScenePromptLogic.normalizeStyle(params.style)
        val cleanFraming = ScenePromptLogic.normalizeFraming(params.framing)
        val cleanAspect = ScenePromptLogic.normalizeAspect(params.aspect)
        val identity = effectiveIdentityResolver(params.ownerKey, novel)
        val portrait = identity?.takeIf { it.personaId != null && it.avatarFileParam.isEmpty() }?.avatarSha256
        val refs = mutationLock.withBlobMutation { prepareReferenceImages(novel, assets, cleanFraming, portrait) }
        val refSpecs = refs.map { SceneReferenceSpec(it.role, it.filename) }
        val title = novel.title.ifBlank { novel.name }
        val variation = regenId.isNotEmpty()

        val promptWithRefs = ScenePromptLogic.buildPrompt(
            heroineName = novel.heroineName,
            playerName = identity?.playerName ?: novel.playerName,
            projectTitle = title,
            moment = moment,
            targetText = resolved.targetText,
            prevText = resolved.prevText,
            style = cleanStyle,
            framing = cleanFraming,
            aspect = cleanAspect,
            customNote = cleanNote,
            refs = refSpecs,
            variation = variation,
        )
        val promptWithoutRefs = if (refs.isEmpty()) promptWithRefs else ScenePromptLogic.buildPrompt(
            heroineName = novel.heroineName,
            playerName = identity?.playerName ?: novel.playerName,
            projectTitle = title,
            moment = moment,
            targetText = resolved.targetText,
            prevText = resolved.prevText,
            style = cleanStyle,
            framing = cleanFraming,
            aspect = cleanAspect,
            customNote = cleanNote,
            refs = emptyList(),
            variation = variation,
        )

        val generated = caller(
            DirectImageRequest(
                protocol = relay.protocol,
                baseUrl = relay.baseUrl,
                apiKey = relay.apiKey,
                model = relay.model,
                promptWithRefs = promptWithRefs,
                promptWithoutRefs = promptWithoutRefs,
                aspect = cleanAspect,
                refs = refs,
            ),
        )
        if (DirectImageLogic.validateImagePayload(generated.bytes) == null) {
            return SceneGenerateResponse(ok = false, error = "生成的图片数据不完整或损坏，已拒绝入库")
        }
        val caption = ScenePromptLogic.buildCaption(resolved.targetText, cleanNote, cleanFraming, cleanStyle)
        val persisted = persistGeneratedScene(
            params = params,
            sourceSessionId = activeSession?.sessionId.orEmpty(),
            effectiveMsgId = resolved.effectiveMsgId,
            style = cleanStyle,
            framing = cleanFraming,
            aspect = cleanAspect,
            caption = caption,
            generated = generated,
        ) ?: return SceneGenerateResponse(ok = false, error = "目标本地书目已移除，剧照未落盘")
        return SceneGenerateResponse(ok = true, scene = persisted.first, evictedSceneIds = persisted.second)
    }

    private suspend fun persistGeneratedScene(
        params: LocalSceneGenerateParams,
        sourceSessionId: String,
        effectiveMsgId: String,
        style: String,
        framing: String,
        aspect: String,
        caption: String,
        generated: DirectImageResult,
    ): Pair<SceneItem, List<String>>? {
        val nowMs = clock()
        val sceneId = "sc_${nowMs.toString(36)}_${randomTag()}"
        val fileParam = "scene:$sceneId"
        val sha256 = sha256Hex(generated.bytes)
        val encodedMeta = SceneMetaCodec.encode(style, framing, aspect, nowMs, sourceSessionId)
        return mutationLock.withBlobMutation {
            ByteArrayInputStream(generated.bytes).use {
                blobs.writeVerifiedBlob(sha256, it, DirectImageLogic.MAX_IMAGE_BYTES.toLong())
            }
            val result = try {
                inTransaction {
                    val novel = dao.findOwnedNovel(params.projectId, params.ownerKey) ?: return@inTransaction null
                    val logicalId = novel.legacyProjectId.ifBlank { novel.bookId }
                    val path = prologueImagePath(logicalId, fileParam)
                    val entity = VaultAssetEntity(
                        bookId = novel.bookId,
                        assetKey = fileParam,
                        kind = "scene",
                        fileParam = fileParam,
                        label = caption,
                        group = encodedMeta,
                        mime = generated.mime,
                        sha256 = sha256,
                        sizeBytes = generated.bytes.size.toLong(),
                        downloadPath = path,
                        sceneId = sceneId,
                        msgId = effectiveMsgId,
                        caption = caption,
                        localReady = true,
                    )
                    dao.upsertAsset(entity)
                    val evictedIds = evictExcessScenes(novel, fileParam)
                    SceneItem(
                        id = sceneId,
                        msgId = effectiveMsgId,
                        style = style,
                        framing = framing,
                        aspect = aspect,
                        caption = caption,
                        thumbUrl = path,
                        fullUrl = path,
                        createdAt = nowMs,
                    ) to evictedIds
                }
            } catch (err: Exception) {
                withContext(NonCancellable) { pruneBlobsSafely() }
                throw err
            }
            if (result == null) {
                pruneBlobsSafely()
                return@withBlobMutation null
            }
            invalidateIndex()
            pruneBlobsSafely()
            result
        }
    }

    private suspend fun evictExcessScenes(novel: VaultNovelEntity, keepAssetKey: String): List<String> {
        val scenes = dao.listAssets(novel.bookId).filter { it.kind == "scene" }
        if (scenes.size <= MAX_SCENES_PER_PROJECT) return emptyList()
        val prefs = decodeJson(novel.prefsJson, TheaterPrefs())
        val pinnedKeys = buildSet {
            add(keepAssetKey)
            if (novel.coverBgAssetKey.isNotBlank()) add(novel.coverBgAssetKey)
            if (novel.heroineAvatarAssetKey.isNotBlank()) add(novel.heroineAvatarAssetKey)
            if (novel.playerAvatarAssetKey.isNotBlank()) add(novel.playerAvatarAssetKey)
            if (prefs.mobileBgImage.startsWith("scene:")) add(prefs.mobileBgImage)
        }
        val candidates = scenes.filterNot { it.assetKey == keepAssetKey }
            .sortedWith(compareBy<VaultAssetEntity> { SceneMetaCodec.decode(it.group).createdAt }.thenBy { it.assetKey })
        val excess = scenes.size - MAX_SCENES_PER_PROJECT
        val unpinned = candidates.filterNot { it.assetKey in pinnedKeys }
        val pinned = candidates.filter { it.assetKey in pinnedKeys }
        val victims = (unpinned + pinned).take(excess)
        if (victims.isNotEmpty()) dao.deleteAssets(novel.bookId, victims.map { it.assetKey })
        return victims.mapNotNull { it.sceneId.takeIf(String::isNotBlank) }
    }

    private suspend fun loadSessionMessages(
        bookId: String,
        sessionId: String?,
        source: String?,
        headMsgId: String?,
    ): List<TheaterMessage> {
        if (sessionId.isNullOrBlank()) return emptyList()
        val raw = dao.listMessages(bookId, sessionId)
        val chain = if (source == "local") {
            StandaloneSessionTreeLogic.resolveActiveChain(raw, headMsgId.orEmpty())
        } else {
            raw.filterNot { it.tombstone }.sortedBy { it.orderIndex }
        }
        return chain.map { it.toTheaterMessage(json) }
    }

    private fun prepareReferenceImages(
        novel: VaultNovelEntity,
        assets: List<VaultAssetEntity>,
        framing: String,
        portrait: String?,
    ): List<LocalImageRefPayload> {
        if (framing == "scenery") return emptyList()
        val byKey = assets.associateBy { it.assetKey }
        val chosen = mutableListOf<Pair<String, String>>()
        val heroine = byKey[novel.heroineAvatarAssetKey] ?: assets.firstOrNull { it.kind == "avatar" }
        if (heroine != null) chosen += "heroine" to heroine.sha256
        if (framing == "duo") {
            val player = portrait?.takeIf { it.isNotEmpty() && blobs.hasBlob(it) } ?: byKey[novel.playerAvatarAssetKey]?.sha256
            if (player != null && chosen.none { it.second == player }) chosen += "player" to player
        }
        if (chosen.isEmpty()) return emptyList()
        Files.createDirectories(refStagingDir.toPath())
        val tempDir = Files.createTempDirectory(refStagingDir.toPath(), "ref-").toFile()
        return try {
            chosen.mapIndexedNotNull { idx, (role, hash) ->
                val blobFile = try {
                    blobs.resolveBlobFile(hash)
                } catch (err: VaultBlobIntegrityException) {
                    null
                } ?: return@mapIndexedNotNull null
                val outFile = tempDir.resolve("ref_$idx.jpg")
                try {
                    sanitizer.sanitize(blobFile, outFile, CardImageRole.COVER, REF_LIMITS)
                    val bytes = outFile.readBytes()
                    if (bytes.isEmpty() || bytes.size > REF_LIMITS.imageBytes) return@mapIndexedNotNull null
                    val det = DirectImageLogic.detectImageType(bytes)
                        ?: return@mapIndexedNotNull null
                    LocalImageRefPayload(role, "${role}_ref${det.ext}", det.mime, bytes)
                } catch (err: Exception) {
                    TheaterLog.w("LocalSceneGenerator", "prepare_ref_skipped", err)
                    null
                }
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private suspend fun pruneBlobsSafely() {
        try {
            blobs.pruneUnreferenced(dao.referencedHashes().toSet())
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Exception) {
            TheaterLog.w("LocalSceneGenerator", "prune_unreferenced_failed", err)
        }
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private inline fun <reified T> decodeJson(raw: String?, fallback: T): T = try {
        raw?.let { json.decodeFromString<T>(it) } ?: fallback
    } catch (invalid: IllegalArgumentException) {
        fallback
    }

    companion object {
        private const val MAX_SCENES_PER_PROJECT = 60
        private val REF_LIMITS = CardImportLimits(coverEdge = 1536, imageBytes = 12L * 1024 * 1024)
    }
}
