package com.ye.zhijiantheater.data

import com.ye.zhijiantheater.data.workspace.*
import com.ye.zhijiantheater.data.persona.MacPlayerPersonaOverlay
import com.ye.zhijiantheater.data.vault.VaultDeleteImagesResult
import com.ye.zhijiantheater.data.vault.VaultImageTarget
import com.ye.zhijiantheater.data.vault.VaultImportedImageResult
import com.ye.zhijiantheater.data.vault.VaultReadModelMapper
import com.ye.zhijiantheater.data.vault.VaultRepository
import java.io.File
import java.io.InputStream
import com.ye.zhijiantheater.data.local.AppPreferences
import com.ye.zhijiantheater.data.local.OfflineDb
import com.ye.zhijiantheater.data.network.ChatStreamEvent
import com.ye.zhijiantheater.data.network.GatewayClient
import com.ye.zhijiantheater.data.network.GatewayIdentityLogic
import com.ye.zhijiantheater.data.network.GatewayHttpException
import com.ye.zhijiantheater.data.network.PairingCoordinator
import com.ye.zhijiantheater.data.network.VerifiedPairing
import com.ye.zhijiantheater.data.model.*
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.builtins.nullable
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonPrimitive

class GatewaySwitchedException(message: String = "网关已切换") : Exception(message)

enum class RepoSource { Gateway, ResponseCache, Vault }

data class RepoResult<T>(
    val data: T,
    val source: RepoSource = RepoSource.Gateway,
    val offlineError: String? = null,
) {
    val fromCache get() = source != RepoSource.Gateway
}

class TheaterRepository(
    val gateway: GatewayClient,
    private val offlineDb: OfflineDb,
    val prefs: AppPreferences,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    val vault: VaultRepository? = null,
    val workspaceHolder: WorkspaceHolder = WorkspaceHolder(Workspace.Mac("")),
) {
    private val cache = TheaterCacheStore(
        offlineDb.cacheDao(), offlineDb.localStateDao(), gateway.json, ioDispatcher,
        isLegacySealRequired = { prefs.current().legacySealRequired },
        clearLegacySealRequired = prefs::clearLegacySealRequired,
    )
    private val pairing = PairingCoordinator(gateway::probePairing, gateway::bootstrapWithCredentials) { verified, isCurrent ->
        gateway.commitPairing(verified, false, isCurrent)
    }
    var lastMdnsUrl: String? = null
        set(value) { field = value; gateway.lastMdnsUrl = value }

    private val isLocalWorkspace get() = workspaceHolder.current.value is Workspace.Local
    private val localVault get() = requireNotNull(vault) { "无法打开本机金库" }
    private suspend fun gatewayId(): String = if (isLocalWorkspace) workspaceHolder.ownerKey() else macGatewayId()
    private suspend fun macGatewayId() = gateway.pinnedGatewayId.value.ifBlank { prefs.current().gatewayId }.trim()
    internal suspend fun claimLegacyNamespace() = cache.claimLegacyNamespace(macGatewayId())

    private suspend fun ensureSameGateway(expected: String) {
        if (gatewayId() != expected) throw GatewaySwitchedException()
    }

    private fun stateKey(kind: String, vararg ids: String): String = TheaterCacheLogic.stateKey(kind, *ids)

    private suspend fun <T> readState(key: String, serializer: KSerializer<T>, fallback: T): T =
        cache.readState(key, serializer, fallback, gatewayId())

    private suspend fun <T> writeState(key: String, serializer: KSerializer<T>, value: T) =
        cache.writeState(key, serializer, value, gatewayId())

    suspend fun getNovelModel(projectId: String): String = readState(stateKey("novel_model", projectId), String.serializer(), "")
    suspend fun saveNovelModel(projectId: String, modelId: String) =
        writeState(stateKey("novel_model", projectId), String.serializer(), modelId)
    suspend fun getLastExitTime(projectId: String): Long =
        readState(stateKey("last_exit", projectId), Long.serializer(), 0L)

    suspend fun saveLastExitTime(projectId: String, tsMs: Long) =
        writeState(stateKey("last_exit", projectId), Long.serializer(), tsMs)

    suspend fun getVolumeColophons(projectId: String): List<VolumeColophonCard> =
        ColophonBuilder.newestFirst(readState(stateKey("colophons", projectId),
            ListSerializer(VolumeColophonCard.serializer()), emptyList()))

    suspend fun saveVolumeColophons(projectId: String, cards: List<VolumeColophonCard>) =
        writeState(stateKey("colophons", projectId), ListSerializer(VolumeColophonCard.serializer()),
            ColophonBuilder.newestFirst(cards))

    suspend fun getCustomActionPhrases(): List<String> =
        CustomActionPhrases.withDefaults(cache.readState(stateKey("action_phrases"), ListSerializer(String.serializer()), emptyList()))

    suspend fun saveCustomActionPhrases(phrases: List<String>) =
        cache.writeState(stateKey("action_phrases"), ListSerializer(String.serializer()), CustomActionPhrases.normalize(phrases))
    suspend fun getActiveStreamCursor(sessionId: String): ActiveStreamCursor? =
        readState(stateKey("stream_cursor", sessionId), ActiveStreamCursor.serializer().nullable, null)
    suspend fun saveActiveStreamCursor(cursor: ActiveStreamCursor) =
        writeState(stateKey("stream_cursor", cursor.sessionId), ActiveStreamCursor.serializer(), cursor)
    suspend fun clearActiveStreamCursor(sessionId: String) = cache.deleteState(stateKey("stream_cursor", sessionId), gatewayId())

    suspend fun getDraft(projectId: String): String = readState(stateKey("draft", projectId), String.serializer(), "")
    suspend fun saveDraft(projectId: String, text: String) = writeState(stateKey("draft", projectId), String.serializer(), text)
    suspend fun getReadingAnchor(projectId: String, sessionId: String): ReadingAnchor? =
        readState(stateKey("anchor", projectId, sessionId), ReadingAnchor.serializer().nullable, null)
    suspend fun saveReadingAnchor(projectId: String, sessionId: String, anchor: ReadingAnchor) {
        if (sessionId.startsWith("local_") && vault?.savePhoneReadingAnchor(projectId, sessionId, anchor) == true) return
        writeState(stateKey("anchor", projectId, sessionId), ReadingAnchor.serializer(), anchor)
    }
    suspend fun getLocalTypography(projectId: String): LocalTypographyStyle =
        readState(stateKey("typography", projectId), LocalTypographyStyle.serializer(), LocalTypographyStyle())
    suspend fun saveLocalTypography(projectId: String, style: LocalTypographyStyle) =
        writeState(stateKey("typography", projectId), LocalTypographyStyle.serializer(), style)
    suspend fun getOneShotNote(projectId: String): String = readState(stateKey("note", projectId), String.serializer(), "")
    suspend fun saveOneShotNote(projectId: String, text: String) = writeState(stateKey("note", projectId), String.serializer(), text)
    suspend fun getMemoryPins(projectId: String): List<MemoryPinItem> =
        readState(stateKey("pins", projectId), ListSerializer(MemoryPinItem.serializer()), emptyList())
    suspend fun saveMemoryPins(projectId: String, pins: List<MemoryPinItem>) =
        writeState(stateKey("pins", projectId), ListSerializer(MemoryPinItem.serializer()), pins)
    suspend fun getLocalLoreEntries(projectId: String): List<LocalLoreEntry> =
        readState(stateKey("lore_entries", projectId), ListSerializer(LocalLoreEntry.serializer()), emptyList())
    suspend fun saveLocalLoreEntries(projectId: String, entries: List<LocalLoreEntry>) =
        writeState(stateKey("lore_entries", projectId), ListSerializer(LocalLoreEntry.serializer()), entries)
    suspend fun getPendingReceipts(projectId: String): List<SendReceipt> =
        readState(stateKey("receipts", projectId), ListSerializer(StoredReceipt.serializer()), emptyList())
            .map { it.toReceipt() }
    suspend fun savePendingReceipts(projectId: String, list: List<SendReceipt>) =
        writeState(stateKey("receipts", projectId), ListSerializer(StoredReceipt.serializer()), list.map { StoredReceipt.from(it) })
    suspend fun getSendDirectorNotes(projectId: String, requestId: String): List<String> =
        readState(stateKey("send_notes", projectId, requestId), ListSerializer(String.serializer()), emptyList())
    suspend fun saveSendDirectorNotes(projectId: String, requestId: String, notes: List<String>) =
        writeState(stateKey("send_notes", projectId, requestId), ListSerializer(String.serializer()), notes)
    suspend fun getSendOptions(projectId: String, requestId: String): StreamSendOptions =
        readState(stateKey("send_options", projectId, requestId), StreamSendOptions.serializer(), StreamSendOptions())
    suspend fun saveSendOptions(projectId: String, requestId: String, options: StreamSendOptions) =
        writeState(stateKey("send_options", projectId, requestId), StreamSendOptions.serializer(), options)
    suspend fun deleteSendOptions(projectId: String, requestId: String) = cache.deleteState(stateKey("send_options", projectId, requestId), gatewayId())

    suspend fun deleteSendDirectorNotes(projectId: String, requestId: String) =
        cache.deleteState(stateKey("send_notes", projectId, requestId), gatewayId())

    internal suspend fun pairAndConnect(
        url: String, accessKey: String, keyFromSavedConfig: Boolean,
        switchGateway: suspend (BootstrapResponse, () -> Boolean, suspend () -> Unit) -> Unit, isCurrent: () -> Boolean,
    ): VerifiedPairing? {
        val savedId = macGatewayId()
        if (keyFromSavedConfig) GatewayIdentityLogic.requireCurrentSavedKey(prefs.current(), savedId, accessKey)
        val verified = pairing.pair(url, accessKey, savedId, keyFromSavedConfig, aroundCommit = { candidate, save ->
            val previous = macGatewayId()
            cache.claimLegacyNamespace(previous)
            val old = prefs.current()
            if (isLocalWorkspace || previous != candidate.gatewayId.trim()) switchGateway(candidate.bootstrap, isCurrent) {
                if (!isCurrent()) throw CancellationException("配对请求已过期")
                cache.commitVerifiedPairing(previous, old, candidate) { sealRequired ->
                    gateway.commitPairing(candidate, sealRequired, isCurrent)
                }
                workspaceHolder.set(Workspace.Mac(candidate.gatewayId))
            } else {
                save()
                workspaceHolder.set(Workspace.Mac(candidate.gatewayId))
            }
        }, isCurrent = isCurrent) ?: return null
        cache.write("bootstrap", BootstrapResponse.serializer(), verified.bootstrap, verified.gatewayId)
        return verified
    }

    suspend fun readCachedBootstrap(): BootstrapResponse? = if (isLocalWorkspace) localVault.readOfflineBootstrap(workspaceHolder.current.value) else
        cache.read("bootstrap", BootstrapResponse.serializer(), gatewayId())?.takeIf { it.ok } ?: vault?.readOfflineBootstrap(gatewayId())

    suspend fun loadBootstrap(
        refreshModels: Boolean = false,
        mdnsUrl: String? = null,
    ): RepoResult<BootstrapResponse> {
        if (isLocalWorkspace) return RepoResult(localVault.readOfflineBootstrap(workspaceHolder.current.value)
            ?: BootstrapResponse(ok = true), RepoSource.Vault)
        if (mdnsUrl != null) lastMdnsUrl = mdnsUrl
        gateway.migrateLegacyIdentity()
        return cachedResult("bootstrap", BootstrapResponse.serializer(), { it.ok },
            afterWrite = { cache.pruneStaleCache(gatewayId()) }, afterCache = { vault?.readOfflineBootstrap(it) }) {
            gateway.resolveConnection(lastMdnsUrl)
            gateway.bootstrap(refreshModels)
        }
    }

    suspend fun loadTheater(
        projectId: String,
        sessionId: String? = null,
        source: String? = null,
        limit: Int = 80,
    ): RepoResult<TheaterResponse> {
        if (isLocalWorkspace) return RepoResult(requireNotNull(localVault.readStandaloneTheater(projectId, sessionId, source, limit))
            { "本机找不到这一章" }, RepoSource.Vault)
        val gw = gatewayId()
        val response = try {
            gateway.theater(projectId, sessionId, source, limit).also {
                if (!it.ok) throw GatewayHttpException(it.error ?: "载入剧场失败")
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Exception) {
            if (!TheaterCacheLogic.isOfflineFailure(error)) throw error
            ensureSameGateway(gw)
            val offline = coroutineScope {
                val cached = async { cache.readTheater(projectId, sessionId, source, gw) }
                val stored = vault?.readOfflineTheater(projectId, sessionId, source, limit)
                VaultReadModelMapper.pickFresherOfflineTheater(cached.await(), stored, limit)
            }
            ensureSameGateway(gw)
            return offline?.copy(offlineError = error.message) ?: throw error
        }
        ensureSameGateway(gw)
        cache.writeTheater(response, gw)
        return RepoResult(MacPlayerPersonaOverlay.applyToTheater(vault, gw, projectId, response))
    }

    suspend fun loadLoreEntryDetail(projectId: String, entryId: String): RepoResult<LoreEntryDetailResponse> =
        if (isLocalWorkspace) RepoResult(requireNotNull(localVault.readOfflineLoreEntry(projectId, entryId)) { "本机没有这条设定" }, RepoSource.Vault) else
        cachedResult(
            stateKey("lore", projectId, entryId),
            LoreEntryDetailResponse.serializer(),
            { it.ok && it.projectId == projectId && it.id == entryId },
            beforeCache = { vault?.readOfflineLoreEntry(projectId, entryId) },
        ) { gateway.getLoreEntry(projectId, entryId) }

    suspend fun loadQuota(force: Boolean = false): RepoResult<QuotaResponse> {
        val result = cachedResult("quota", QuotaResponse.serializer(), { it.ok }) { gateway.quota(force) }
        return if (result.fromCache) result.copy(data = result.data.copy(stale = true)) else result
    }

    private suspend fun <T> cachedResult(
        key: String,
        serializer: KSerializer<T>,
        valid: (T) -> Boolean,
        afterWrite: suspend () -> Unit = {},
        beforeCache: suspend () -> T? = { null },
        afterCache: suspend (String) -> T? = { null },
        load: suspend () -> T,
    ): RepoResult<T> {
        val gw = gatewayId()
        return cache.load(key, serializer, valid, gw, beforeFallback = { ensureSameGateway(gw) }, afterWrite = afterWrite,
            beforeCache = beforeCache, afterCache = { afterCache(gw) }) {
            load().also { ensureSameGateway(gw) }
        }
    }

    private suspend fun <T> cachedResponse(
        key: String,
        serializer: KSerializer<T>,
        valid: (T) -> Boolean,
        load: suspend () -> T,
    ): T = cachedResult(key, serializer, valid, load = load).data

    suspend fun loadRelays(): RelayListResponse = cachedResponse("relays", RelayListResponse.serializer(), { it.ok }) { gateway.relays() }
    suspend fun loadUsageLedger(projectId: String = "", sessionId: String = ""): UsageLedgerResponse =
        if (isLocalWorkspace) localVault.readLocalUsageLedger(projectId, sessionId) else cachedResponse(stateKey("ledger", projectId, sessionId), UsageLedgerResponse.serializer(), { it.ok }) {
            gateway.usageLedger(projectId, sessionId)
        }
    suspend fun usageLedger(projectId: String = "", sessionId: String = "") = loadUsageLedger(projectId, sessionId)
    suspend fun ccsChannels() = gateway.ccsChannels()
    suspend fun importCcsChannels(ccsRefs: List<String>) = gateway.importCcsChannels(ccsRefs)
    suspend fun deepTestRelay(id: String, modelOverride: String? = null) = gateway.deepTestRelay(id, modelOverride)
    suspend fun selectSwipeVariant(sessionId: String, msgId: String, variantId: String) =
        gateway.selectSwipeVariant(sessionId, msgId, variantId)
    fun resumeStream(taskId: String = "", sessionId: String = "", requestId: String = "", afterSeq: Int = 0) =
        gateway.resumeStream(taskId, sessionId, requestId, afterSeq)

    suspend fun upsertRelay(
        id: String?, name: String, protocol: String, baseUrl: String, apiKey: String?,
        defaultModel: String, models: List<String>, reasoningEffort: String,
        temperature: Double?, maxTokens: Int?, enabled: Boolean, systemPromptMode: String = "system",
    ): RelayUpsertResponse = if (isLocalWorkspace) {
        val saved = localVault.upsertLocalRelay(
            id, name, protocol, baseUrl, apiKey, defaultModel, models, reasoningEffort,
            temperature, maxTokens, enabled, systemPromptMode,
        )
        RelayUpsertResponse(true, saved, localVault.listLocalRelays())
    } else gateway.upsertRelay(
        id, name, protocol, baseUrl, apiKey, defaultModel, models, reasoningEffort,
        temperature, maxTokens, enabled, systemPromptMode,
    )

    private suspend fun localRelayResponse(profile: RelayProfile?) =
        RelayUpsertResponse(profile != null, profile, localVault.listLocalRelays())

    suspend fun patchRelayEffort(id: String, reasoningEffort: String): RelayUpsertResponse =
        if (isLocalWorkspace) localRelayResponse(localVault.patchLocalRelay(id, reasoningEffort = reasoningEffort))
        else gateway.patchRelayEffort(id, reasoningEffort)

    suspend fun patchRelayProtocol(id: String, protocol: String): RelayUpsertResponse =
        if (isLocalWorkspace) localRelayResponse(localVault.patchLocalRelay(id, protocol = protocol))
        else gateway.patchRelayProtocol(id, protocol)

    suspend fun patchRelaySystemPromptMode(id: String, systemPromptMode: String): RelayUpsertResponse =
        if (isLocalWorkspace) localRelayResponse(localVault.patchLocalRelay(id, systemPromptMode = systemPromptMode))
        else gateway.patchRelaySystemPromptMode(id, systemPromptMode)

    suspend fun deleteRelay(id: String): RelayListResponse = if (isLocalWorkspace) {
        localVault.deleteLocalRelay(id)
        RelayListResponse(true, localVault.listLocalRelays())
    } else gateway.deleteRelay(id)

    suspend fun testRelay(
        id: String?,
        protocol: String,
        baseUrl: String,
        apiKey: String?,
    ): RelayTestResponse = if (isLocalWorkspace) {
        val result = if (!id.isNullOrBlank() && apiKey.isNullOrBlank()) {
            val stored = localVault.listLocalRelays().firstOrNull { it.id == id }
            require(stored?.baseUrl == baseUrl && stored.protocol == protocol) { "测试新的接口设置时请重新输入密钥" }
            localVault.testLocalRelay(id)
        } else localVault.testAdhocRelay(protocol, baseUrl, apiKey.orEmpty())
        val note = when {
            !result.ok || result.filteredOutCount <= 0 -> ""
            result.models.isEmpty() ->
                "测速 ${result.latencyMs}ms · 已过滤 ${result.filteredOutCount} 个非对话/不可用模型，请在下方手填模型 ID"
            else ->
                "测速 ${result.latencyMs}ms · 已拉取 ${result.models.size} 个可用模型（已过滤 ${result.filteredOutCount} 个不可用模型）"
        }
        RelayTestResponse(result.ok, result.latencyMs, result.models, result.models.size, note = note, error = result.errorMessage)
    } else gateway.testRelay(id, protocol, baseUrl, apiKey)

    suspend fun createSession(
        projectId: String,
        title: String? = null,
        model: String? = null,
        recapText: String? = null,
    ): CreateSessionResponse = gateway.createSession(projectId, title, model, recapText)

    suspend fun updateSession(
        sessionId: String,
        source: String,
        title: String? = null,
        archived: Boolean? = null,
        model: String? = null,
    ): GenericOkResponse = gateway.updateSession(sessionId, source, title, archived, model)

    fun streamChat(
        projectId: String,
        sessionId: String?,
        message: String,
        model: String?,
        requestId: String? = null,
        directorNotes: List<String> = emptyList(),
        mode: String = "normal",
        targetMsgId: String? = null,
        targetUserMsgId: String? = null,
    ): Flow<ChatStreamEvent> = MacPlayerPersonaOverlay.streamWithPersona(vault, ::macGatewayId, projectId) { persona ->
        gateway.streamChat(projectId, sessionId, message, model, requestId, directorNotes, mode, targetMsgId, targetUserMsgId, persona)
    }

    suspend fun getRequestStatus(sessionId: String, requestId: String): RequestStatusResponse =
        gateway.getRequestStatus(sessionId, requestId)

    suspend fun cancelChat(sessionId: String): GenericOkResponse = gateway.cancelChat(sessionId)

    suspend fun updateTheaterPref(projectId: String, change: TheaterPrefChange): GenericOkResponse =
        if (isLocalWorkspace) localVault.updateLocalTheaterPref(projectId, change) else gateway.updatePrefs(projectId, change.toWirePatch())

    suspend fun updateRoleAvatar(projectId: String, filename: String, isHeroine: Boolean): GenericOkResponse {
        if (isLocalWorkspace) {
            val res = localVault.setLocalRoleAvatar(projectId, filename, isHeroine)
            return GenericOkResponse(res.ok, res.error)
        }
        val key = if (isHeroine) "heroineAvatar" else "playerAvatar"
        return gateway.updatePrefs(projectId, mapOf(key to JsonPrimitive(filename)))
    }

    suspend fun updateHighlight(projectId: String, item: HighlightItem, add: Boolean): GenericOkResponse {
        if (isLocalWorkspace) return localVault.updateLocalHighlight(projectId, item, add)
        val patch = if (add) mapOf("addHighlight" to gateway.json.encodeToJsonElement(HighlightItem.serializer(), item))
            else mapOf("removeHighlightId" to JsonPrimitive(item.id))
        return gateway.updatePrefs(projectId, patch)
    }

    suspend fun suggest(
        projectId: String,
        sessionId: String,
        mode: String = "options",
        format: String = "first",
        modelTier: String = "fast",
        draftHint: String = "",
        avoidTexts: List<String> = emptyList(),
        model: String = "",
    ): SuggestResponse = gateway.suggest(projectId, sessionId, mode, format, modelTier, draftHint, avoidTexts, model)

    suspend fun rehearse(
        projectId: String,
        sessionId: String,
        draftAction: String,
        modelTier: String = "fast",
        model: String = "",
    ): RehearseResponse = gateway.rehearse(projectId, sessionId, draftAction, modelTier, model)

    suspend fun generateScene(
        projectId: String,
        sessionId: String,
        msgId: String = "",
        regenerateOfSceneId: String = "",
        style: String = "cinematic",
        framing: String = "duo",
        aspect: String = "landscape",
        customNote: String = "",
    ): SceneGenerateResponse = if (isLocalWorkspace) {
        localVault.generateLocalScene(projectId, sessionId, msgId, regenerateOfSceneId, style, framing, aspect, customNote)
    } else {
        gateway.generateScene(projectId, sessionId, msgId, regenerateOfSceneId, style, framing, aspect, customNote)
    }

    suspend fun deleteScene(projectId: String, sceneId: String): GenericOkResponse {
        if (isLocalWorkspace) {
            val res = localVault.deleteLocalGalleryImages(projectId, listOf(VaultImageTarget(sceneId = sceneId)))
            return GenericOkResponse(res.ok, res.error)
        }
        return gateway.deleteScene(projectId, sceneId)
    }

    suspend fun saveImageRelay(
        baseUrl: String,
        apiKey: String,
        model: String,
        protocol: String = "openai_images",
    ): ImageRelaySaveResponse = if (isLocalWorkspace) {
        localVault.saveLocalImageRelay(protocol, baseUrl, apiKey, model)
    } else {
        gateway.saveImageRelay(baseUrl, apiKey, model)
    }

    suspend fun deleteGallery(projectId: String, filename: String): GenericOkResponse {
        if (isLocalWorkspace) {
            val res = localVault.deleteLocalGalleryImages(projectId, listOf(VaultImageTarget(fileParam = filename)))
            return GenericOkResponse(res.ok, res.error)
        }
        return gateway.deleteGallery(projectId, filename)
    }

    suspend fun importLocalGalleryImage(
        projectId: String,
        openStream: () -> InputStream,
        label: String,
        stagingDir: File,
    ): VaultImportedImageResult = localVault.importLocalGalleryImage(projectId, openStream, label, stagingDir)

    suspend fun deleteLocalGalleryImages(projectId: String, targets: List<VaultImageTarget>): VaultDeleteImagesResult =
        localVault.deleteLocalGalleryImages(projectId, targets)

    suspend fun importRemoteSceneImage(projectId: String, imageBase64: String, caption: String): SceneGenerateResponse =
        gateway.importSceneImage(projectId, imageBase64, caption)

    suspend fun renameImage(projectId: String, fileParam: String?, sceneId: String?, newLabel: String): GenericOkResponse {
        if (isLocalWorkspace) {
            val target = sceneId?.takeIf(String::isNotBlank)?.let { "scene:$it" } ?: fileParam.orEmpty()
            return localVault.renameLocalGalleryImage(projectId, target, newLabel)
        }
        return if (!sceneId.isNullOrBlank()) {
            val res = gateway.renameScene(projectId, sceneId, newLabel)
            GenericOkResponse(res.ok, res.error)
        } else {
            gateway.renameGalleryLabel(projectId, fileParam.orEmpty(), newLabel)
        }
    }

    suspend fun readMacClipboard(): ClipboardResponse = gateway.readMacClipboard()

    suspend fun setCaffeinate(minutes: Int): CaffeinateStatus = gateway.setCaffeinate(minutes)
}


// The frozen UI receipt deliberately has no serialization annotation; persist via this private DTO.
@Serializable
private data class StoredReceipt(
    val requestId: String,
    val projectId: String,
    val sessionId: String,
    val localMsgId: String,
    val text: String,
    val status: String,
    val errorDetail: String = "",
    val attachedOneShotNote: String = "",
) {
    fun toReceipt(): SendReceipt = SendReceipt(requestId, projectId, sessionId, localMsgId, text,
        runCatching { SendReceiptStatus.valueOf(status) }.getOrDefault(SendReceiptStatus.NEEDS_VERIFICATION),
        errorDetail, attachedOneShotNote)
    companion object {
        fun from(r: SendReceipt) = StoredReceipt(r.requestId, r.projectId, r.sessionId, r.localMsgId,
            r.text, r.status.name, r.errorDetail, r.attachedOneShotNote)
    }
}

@Serializable
data class StreamSendOptions(
    val mode: String = "normal",
    val targetMsgId: String? = null,
    val targetUserMsgId: String? = null,
    val model: String = "",
)

/** Shared by Room persistence and the controller; deliberately independent of Android. */
object CustomActionPhrases {
    val defaults: List<String> = listOf("轻叹了口气", "垂眼看她", "伸手接过", "停顿片刻")

    fun sanitize(phrase: String): String {
        var text = phrase.trim()
        while (text.length >= 2 &&
            ((text.startsWith('(') && text.endsWith(')')) || (text.startsWith('（') && text.endsWith('）')))) {
            text = text.substring(1, text.lastIndex).trim()
        }
        val clipped = text.take(24)
        return (if (clipped.lastOrNull()?.isHighSurrogate() == true) clipped.dropLast(1) else clipped).trim()
    }

    fun normalize(phrases: List<String>): List<String> =
        phrases.asSequence().map(::sanitize).filter(String::isNotBlank).distinct().take(12).toList()

    fun withDefaults(phrases: List<String>): List<String> = normalize(phrases).ifEmpty { defaults }
}

/** Builds a local keepsake from the sealed session, never from a later active session. */
object ColophonBuilder {
    fun newestFirst(cards: List<VolumeColophonCard>): List<VolumeColophonCard> =
        cards.sortedByDescending { it.createdAt }.take(40)

    fun lastStoryTurn(theater: TheaterResponse): String {
        val saveAck = Regex("(已更新存档|存档已更新|存档完成|已写入.*archive|已同步存档|已落盘)")
        return theater.messages.asReversed().firstOrNull {
            val text = it.text.trim()
            it.role == "assistant" && !it.isOoc && it.kind != "save" && text.isNotBlank() &&
                !text.startsWith("((") && !text.startsWith("（（") &&
                !(text.length < 220 && saveAck.containsMatchIn(text))
        }?.text?.trim().orEmpty()
    }

    fun highlightQuote(theater: TheaterResponse): String {
        val bookmark = theater.highlights.filter {
            it.sessionId == theater.activeSessionId && it.text.isNotBlank()
        }.maxByOrNull { it.savedAt }
        if (bookmark != null) return bookmark.text.trim()
        val story = lastStoryTurn(theater)
        val quoted = Regex("[“「『\"]([^”」』\"]+)[”」』\"]").findAll(story)
            .map { it.groupValues[1].trim() }.filter(String::isNotBlank).toList()
        return (quoted.filter { it.length in 8..160 }.maxByOrNull { it.length }
            ?: quoted.maxByOrNull { it.length }
            ?: story.split(Regex("(?<=[。！？!?])")).lastOrNull { it.isNotBlank() }.orEmpty()).take(260)
    }

    fun build(
        theater: TheaterResponse,
        recap: String,
        archiveVersion: Int?,
        nowMs: Long = System.currentTimeMillis(),
        suffix: String = java.util.UUID.randomUUID().toString(),
    ): VolumeColophonCard = VolumeColophonCard(
        id = "col_${nowMs}_$suffix",
        projectId = theater.project.id,
        sessionId = theater.activeSessionId,
        novelTitle = theater.project.title.ifBlank { theater.project.name },
        heroineName = theater.heroineName,
        volumeTitle = theater.sessions.firstOrNull { it.id == theater.activeSessionId }?.title.orEmpty()
            .ifBlank { theater.project.suggestedChapterTitle }.ifBlank { "未命名卷" },
        storyDate = theater.moment?.storyDate.orEmpty().ifBlank { theater.project.storyDate },
        stageLabel = theater.moment?.stageLabel.orEmpty().ifBlank { theater.moment?.stageShort.orEmpty() }
            .ifBlank { theater.project.stageLabel },
        archiveVersion = archiveVersion,
        turns = theater.health?.turns ?: theater.messages.count { it.role == "assistant" && !it.isOoc },
        highlightQuote = highlightQuote(theater),
        summary = theater.moment?.stopPoint.orEmpty(),
        closingExcerpt = recap.takeLast(320),
        coverImageUrl = theater.scenes.lastOrNull()?.fullUrl ?: theater.bgImageUrl,
        createdAt = nowMs,
    )
}
