package com.ye.zhijiantheater.data.network

import kotlinx.coroutines.CancellationException
import android.net.Uri
import com.ye.zhijiantheater.data.local.AppPreferences
import com.ye.zhijiantheater.data.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.ConnectException
import java.net.UnknownHostException
import java.net.SocketTimeoutException

@Serializable
private data class ModelsEnvelope(
    val ok: Boolean = false,
    val models: List<ModelOption> = emptyList(),
)
@Serializable
private data class CaffeinateEnvelope(
    val ok: Boolean = false,
    val error: String? = null,
    val caffeinate: CaffeinateStatus = CaffeinateStatus(),
)
class GatewayClient(private val prefs: AppPreferences) {
    private val transport = GatewayTransport(prefs)
    val json: Json get() = transport.json
    var lastMdnsUrl: String?
        get() = transport.lastMdnsUrl
        set(value) { transport.lastMdnsUrl = value }
    internal fun isPinnedImageOrigin(url: String, gatewayId: String) = transport.isPinnedImageOrigin(url, gatewayId)
    val pinnedGatewayId: StateFlow<String> get() = transport.pinnedGatewayId
    val activeBaseUrl: StateFlow<String> get() = transport.activeBaseUrl
    val transportMode: StateFlow<TransportMode> get() = transport.transportMode
    val httpClient: OkHttpClient get() = transport.httpClient
    fun canonicalOriginOf(baseUrl: String): String? = transport.canonicalOriginOf(baseUrl)
    suspend fun syncCredentialsFromPrefs() = transport.syncCredentialsFromPrefs()
    suspend fun updateRuntimeCredentials(baseUrl: String, lanUrl: String, accessKey: String) =
        transport.updateRuntimeCredentials(baseUrl, lanUrl, accessKey)
    suspend fun migrateLegacyIdentity() = transport.migrateLegacyIdentity()
    internal suspend fun probePairing(baseUrl: String) = transport.probePairing(baseUrl)
    internal suspend fun bootstrapWithCredentials(baseUrl: String, accessKey: String) =
        transport.bootstrapWithCredentials(baseUrl, accessKey)
    internal suspend fun commitPairing(pairing: VerifiedPairing, legacySealRequired: Boolean = false, isCurrent: () -> Boolean) =
        transport.commitPairing(pairing, legacySealRequired, isCurrent)
    fun resolveImageUrl(pathOrUrl: String): String = transport.resolveImageUrl(pathOrUrl)
    suspend fun ping(baseUrl: String, quick: Boolean = true): Result<PingResponse> = transport.ping(baseUrl, quick)
    suspend fun resolveConnection(mdnsUrl: String? = null): String = transport.resolveConnection(mdnsUrl)
    suspend fun bootstrap(refreshModels: Boolean = false): BootstrapResponse {
        val qs = if (refreshModels) "?refreshModels=1" else ""
        return transport.getJson("/__app_api/bootstrap$qs")
    }
    suspend fun models(force: Boolean = false): List<ModelOption> {
        val qs = if (force) "?force=1" else ""
        return transport.getJson<ModelsEnvelope>("/__app_api/models$qs").models
    }
    suspend fun quota(force: Boolean = false): QuotaResponse {
        val qs = if (force) "?force=1" else ""
        return transport.getJson("/__app_api/quota$qs")
    }
    suspend fun relays(): RelayListResponse = transport.getJson("/__app_api/relays")
    suspend fun ccsChannels(): CcsChannelsResponse = transport.getJson("/__app_api/ccs/channels")
    suspend fun importCcsChannels(ccsRefs: List<String>): CcsImportResponse = transport.postJson(
        "/__app_api/ccs/import", buildJsonObject { put("ccsRefs", JsonArray(ccsRefs.map(::JsonPrimitive))) },
        allowStructuredError = true,
    )
    suspend fun deepTestRelay(id: String, modelOverride: String? = null): RelayDeepTestResponse = transport.postJson(
        "/__app_api/relays/deep-test", buildJsonObject {
            put("id", JsonPrimitive(id))
            if (!modelOverride.isNullOrBlank()) put("model", JsonPrimitive(modelOverride))
        }, longTimeout = true, allowStructuredError = true,
    )
    suspend fun usageLedger(projectId: String = "", sessionId: String = ""): UsageLedgerResponse {
        val query = HttpUrl.Builder().scheme("http").host("localhost")
            .addQueryParameter("project", projectId).addQueryParameter("sessionId", sessionId).build().encodedQuery
        return transport.getJson("/__app_api/usage/ledger?$query")
    }
    suspend fun selectSwipeVariant(sessionId: String, msgId: String, variantId: String): SwipeSelectResponse = transport.postJson(
        "/__app_api/chat/swipe/select", buildJsonObject {
            put("sessionId", JsonPrimitive(sessionId)); put("msgId", JsonPrimitive(msgId)); put("variantId", JsonPrimitive(variantId))
        }, allowStructuredError = true,
    )
    suspend fun upsertRelay(
        id: String?,
        name: String,
        protocol: String,
        baseUrl: String,
        apiKey: String?,
        defaultModel: String,
        models: List<String>,
        reasoningEffort: String,
        temperature: Double?,
        maxTokens: Int?,
        enabled: Boolean,
        systemPromptMode: String = "system",
    ): RelayUpsertResponse = transport.postJson(
        "/__app_api/relays/upsert",
        buildJsonObject {
            if (!id.isNullOrBlank()) put("id", JsonPrimitive(id))
            put("name", JsonPrimitive(name))
            put("protocol", JsonPrimitive(protocol))
            put("baseUrl", JsonPrimitive(baseUrl))
            if (!apiKey.isNullOrBlank()) put("apiKey", JsonPrimitive(apiKey))
            put("defaultModel", JsonPrimitive(defaultModel))
            put("models", JsonArray(models.map { JsonPrimitive(it) }))
            put("reasoningEffort", JsonPrimitive(reasoningEffort))
            put("systemPromptMode", JsonPrimitive(systemPromptMode))
            if (temperature != null) put("temperature", JsonPrimitive(temperature)) else put("temperature", JsonPrimitive(""))
            if (maxTokens != null) put("maxTokens", JsonPrimitive(maxTokens)) else put("maxTokens", JsonPrimitive(""))
            put("enabled", JsonPrimitive(enabled))
        },
        allowStructuredError = true,
    )
    suspend fun patchRelayEffort(id: String, reasoningEffort: String): RelayUpsertResponse = transport.postJson(
        "/__app_api/relays/upsert",
        buildJsonObject {
            put("id", JsonPrimitive(id))
            put("reasoningEffort", JsonPrimitive(reasoningEffort))
        },
        allowStructuredError = true,
    )
    suspend fun patchRelayProtocol(id: String, protocol: String): RelayUpsertResponse = transport.postJson(
        "/__app_api/relays/upsert",
        buildJsonObject {
            put("id", JsonPrimitive(id))
            put("protocol", JsonPrimitive(protocol))
        },
        allowStructuredError = true,
    )
    suspend fun patchRelaySystemPromptMode(id: String, systemPromptMode: String): RelayUpsertResponse = transport.postJson(
        "/__app_api/relays/upsert",
        buildJsonObject {
            put("id", JsonPrimitive(id))
            put("systemPromptMode", JsonPrimitive(systemPromptMode))
        },
        allowStructuredError = true,
    )
    suspend fun deleteRelay(id: String): RelayListResponse = transport.postJson(
        "/__app_api/relays/delete",
        buildJsonObject { put("id", JsonPrimitive(id)) },
        allowStructuredError = true,
    )
    suspend fun testRelay(
        id: String?,
        protocol: String,
        baseUrl: String,
        apiKey: String?,
    ): RelayTestResponse = transport.postJson(
        "/__app_api/relays/test",
        buildJsonObject {
            if (!id.isNullOrBlank()) put("id", JsonPrimitive(id))
            put("protocol", JsonPrimitive(protocol))
            put("baseUrl", JsonPrimitive(baseUrl))
            if (!apiKey.isNullOrBlank()) put("apiKey", JsonPrimitive(apiKey))
        },
        longTimeout = true,
        allowStructuredError = true,
    )
    suspend fun theater(
        projectId: String,
        sessionId: String? = null,
        source: String? = null,
        limit: Int = 80,
    ): TheaterResponse {
        val params = buildList {
            if (projectId.isNotBlank()) add("project=${Uri.encode(projectId)}")
            if (!sessionId.isNullOrBlank()) add("sessionId=${Uri.encode(sessionId)}")
            if (!source.isNullOrBlank()) add("source=${Uri.encode(source)}")
            add("limit=${limit.coerceIn(80, 500)}")
        }.joinToString("&")
        return transport.getJson("/__app_api/theater?$params")
    }
    suspend fun getLoreEntry(projectId: String, entryId: String): LoreEntryDetailResponse =
        transport.getJson("/__app_api/lore/entry?project=${Uri.encode(projectId)}&entry=${Uri.encode(entryId)}")
    suspend fun getRequestStatus(sessionId: String, requestId: String): RequestStatusResponse =
        transport.getJson("/__app_api/chat/request-status?sessionId=${Uri.encode(sessionId)}&requestId=${Uri.encode(requestId)}")
    suspend fun createSession(
        projectId: String,
        title: String? = null,
        model: String? = null,
        recapText: String? = null,
    ): CreateSessionResponse = transport.postJson(
        "/__app_api/sessions/create",
        buildJsonObject {
            put("project", JsonPrimitive(projectId))
            if (!title.isNullOrBlank()) put("title", JsonPrimitive(title))
            if (!model.isNullOrBlank()) put("model", JsonPrimitive(model))
            if (!recapText.isNullOrBlank()) put("recapText", JsonPrimitive(recapText))
        },
    )
    suspend fun updateSession(
        sessionId: String,
        source: String,
        title: String? = null,
        archived: Boolean? = null,
        model: String? = null,
    ): GenericOkResponse = transport.postJson(
        "/__app_api/sessions/update",
        buildJsonObject {
            put("sessionId", JsonPrimitive(sessionId))
            put("source", JsonPrimitive(source))
            if (title != null) put("title", JsonPrimitive(title))
            if (archived != null) put("archived", JsonPrimitive(archived))
            if (model != null) put("model", JsonPrimitive(model))
        },
        idempotent = true,
    )
    suspend fun cancelChat(sessionId: String): GenericOkResponse = transport.postJson(
        "/__app_api/chat/cancel",
        buildJsonObject { put("sessionId", JsonPrimitive(sessionId)) },
        idempotent = true,
    )
    suspend fun updatePrefs(projectId: String, patch: Map<String, JsonElement>): GenericOkResponse = transport.postJson(
        "/__app_api/prefs",
        buildJsonObject {
            put("project", JsonPrimitive(projectId))
            put("patch", JsonObject(patch))
        },
        idempotent = true,
    )
    suspend fun suggest(
        projectId: String,
        sessionId: String,
        mode: String = "options",
        format: String = "first",
        modelTier: String = "fast",
        draftHint: String = "",
        avoidTexts: List<String> = emptyList(),
        model: String = "",
    ): SuggestResponse = transport.postJson(
        "/__app_api/suggest",
        buildJsonObject {
            put("project", JsonPrimitive(projectId))
            if (sessionId.isNotBlank()) put("sessionId", JsonPrimitive(sessionId))
            put("mode", JsonPrimitive(mode))
            put("format", JsonPrimitive(format))
            put("modelTier", JsonPrimitive(modelTier))
            if (model.isNotBlank()) put("model", JsonPrimitive(model))
            if (draftHint.isNotBlank()) put("draftHint", JsonPrimitive(draftHint))
            if (avoidTexts.isNotEmpty()) {
                put("avoidTexts", kotlinx.serialization.json.JsonArray(avoidTexts.map { JsonPrimitive(it) }))
            }
        },
        longTimeout = true,
        allowStructuredError = true,
    )
    suspend fun rehearse(
        projectId: String,
        sessionId: String,
        draftAction: String,
        modelTier: String = "fast",
        model: String = "",
    ): RehearseResponse = transport.postJson(
        "/__app_api/rehearse",
        buildJsonObject {
            put("project", JsonPrimitive(projectId))
            if (sessionId.isNotBlank()) put("sessionId", JsonPrimitive(sessionId))
            put("draftAction", JsonPrimitive(draftAction))
            put("modelTier", JsonPrimitive(modelTier))
            if (model.isNotBlank()) put("model", JsonPrimitive(model))
        },
        longTimeout = true,
        allowStructuredError = true,
    )
    suspend fun generateScene(
        projectId: String,
        sessionId: String,
        msgId: String = "",
        regenerateOfSceneId: String = "",
        style: String = "cinematic",
        framing: String = "duo",
        aspect: String = "landscape",
        customNote: String = "",
    ): SceneGenerateResponse = transport.postJson(
        "/__app_api/scene/generate",
        buildJsonObject {
            put("project", JsonPrimitive(projectId))
            if (sessionId.isNotBlank()) put("sessionId", JsonPrimitive(sessionId))
            if (msgId.isNotBlank()) put("msgId", JsonPrimitive(msgId))
            if (regenerateOfSceneId.isNotBlank()) put("regenerateOfSceneId", JsonPrimitive(regenerateOfSceneId))
            put("style", JsonPrimitive(style))
            put("framing", JsonPrimitive(framing))
            put("aspect", JsonPrimitive(aspect))
            if (customNote.isNotBlank()) put("customNote", JsonPrimitive(customNote))
        },
        longTimeout = true,
        allowStructuredError = true,
    )
    suspend fun deleteScene(projectId: String, sceneId: String): GenericOkResponse = transport.postJson(
        "/__app_api/scene/delete",
        buildJsonObject {
            put("project", JsonPrimitive(projectId))
            put("sceneId", JsonPrimitive(sceneId))
        },
    )
    suspend fun importCharacterCard(payload: JsonObject): MacCardImportResponse = transport.postJson(
        "/__app_api/novels/import-card",
        payload,
        longTimeout = true,
        allowStructuredError = true,
    )
    suspend fun importSceneImage(projectId: String, imageBase64: String, caption: String): SceneGenerateResponse = transport.postJson(
        "/__app_api/scene/import",
        buildJsonObject {
            put("project", JsonPrimitive(projectId))
            put("imageBase64", JsonPrimitive(imageBase64))
            if (caption.isNotBlank()) put("caption", JsonPrimitive(caption))
        },
        longTimeout = true,
        allowStructuredError = true,
    )
    suspend fun renameScene(projectId: String, sceneId: String, caption: String): SceneGenerateResponse = transport.postJson(
        "/__app_api/scene/rename",
        buildJsonObject {
            put("project", JsonPrimitive(projectId))
            put("sceneId", JsonPrimitive(sceneId))
            put("caption", JsonPrimitive(caption))
        },
        allowStructuredError = true,
    )
    suspend fun renameGalleryLabel(projectId: String, filename: String, label: String): GenericOkResponse =
        updatePrefs(
            projectId,
            mapOf(
                "setImageLabel" to buildJsonObject {
                    put("filename", JsonPrimitive(filename))
                    put("label", JsonPrimitive(label))
                },
            ),
        )
    suspend fun saveImageRelay(
        baseUrl: String,
        apiKey: String,
        model: String,
    ): ImageRelaySaveResponse = transport.postJson(
        "/__app_api/scene/relay",
        buildJsonObject {
            put("baseUrl", JsonPrimitive(baseUrl.trim()))
            if (apiKey.isNotBlank()) put("apiKey", JsonPrimitive(apiKey.trim()))
            put("model", JsonPrimitive(model.trim().ifBlank { "gpt-image-2.6-exact" }))
        },
        allowStructuredError = true,
    )
    suspend fun deleteGallery(projectId: String, filename: String): GenericOkResponse = transport.postJson(
        "/__app_api/gallery/delete",
        buildJsonObject {
            put("project", JsonPrimitive(projectId))
            put("filename", JsonPrimitive(filename))
        },
    )
    suspend fun readMacClipboard(): ClipboardResponse = transport.getJson("/__app_api/clipboard")
    suspend fun setCaffeinate(minutes: Int): CaffeinateStatus {
        val env = transport.postJson<CaffeinateEnvelope>(
            "/__app_api/caffeinate",
            buildJsonObject { put("minutes", JsonPrimitive(minutes)) },
        )
        if (!env.ok) throw IOException(env.error ?: "设置 Mac 防休眠失败")
        return env.caffeinate
    }

    /**
     * Cancellable token-by-token SSE stream over POST `/__app_api/chat/stream`.
     * Detects premature EOF without a terminal event so UI never hangs in streaming state.
     */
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
        playerPersona: JsonObject? = null,
    ): Flow<ChatStreamEvent> = flow {
        require(requestId == null || Regex("^[a-zA-Z0-9_-]{8,64}$").matches(requestId)) { "无效的请求 ID" }
        require(directorNotes.size <= 12) { "导演便笺最多 12 条" }
        val base = activeBaseUrl.value.trimEnd('/')
        val bodyObj = buildJsonObject {
            put("project", JsonPrimitive(projectId))
            put("mode", JsonPrimitive(mode))
            if (!targetMsgId.isNullOrBlank()) put("targetMsgId", JsonPrimitive(targetMsgId))
            if (!targetUserMsgId.isNullOrBlank()) put("targetUserMsgId", JsonPrimitive(targetUserMsgId))
            if (!sessionId.isNullOrBlank()) put("sessionId", JsonPrimitive(sessionId))
            put("message", JsonPrimitive(message))
            if (!model.isNullOrBlank()) put("model", JsonPrimitive(model))
            if (requestId != null) put("requestId", JsonPrimitive(requestId))
            if (directorNotes.isNotEmpty()) put("directorNotes", JsonArray(directorNotes.map { JsonPrimitive(it) }))
            if (playerPersona != null) put("playerPersona", playerPersona)
        }
        val attempt = RequestAttempt()
        val req = Request.Builder()
            .url("$base/__app_api/chat/stream")
            .header("Accept", "text/event-stream")
            .tag(RequestAttempt::class.java, attempt)
            .post(json.encodeToString(JsonObject.serializer(), bodyObj).toRequestBody(transport.mediaTypeJson))
            .build()
        var sawTerminal = false
        try {
            transport.executeSse(req) { resp ->
                if (resp.code == 401 || resp.code == 403) {
                    throw GatewayAuthException("网关密钥无效，请重新配对")
                }
                if (!resp.isSuccessful) {
                    val raw = runCatching { resp.peekBody(64L * 1024L).string() }.getOrDefault("")
                    val duplicate = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
                    if (resp.code == 409 && duplicate != null && duplicate["duplicate"]?.jsonPrimitive?.booleanOrNull == true) {
                        throw DuplicateChatRequestException(
                            code = duplicate["code"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            sessionId = duplicate["sessionId"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            requestId = duplicate["requestId"]?.jsonPrimitive?.contentOrNull ?: requestId.orEmpty(),
                            message = transport.extractError(raw) ?: "该请求已被受理",
                        )
                    }
                    if (resp.code == 408 || resp.code >= 500) {
                        throw UnconfirmedSendIOException(transport.extractError(raw)
                            ?: "服务端响应异常（HTTP ${resp.code}），正在核验状态…")
                    }
                    throw GatewayHttpException(transport.extractError(raw) ?: "发送失败（HTTP ${resp.code}）")
                }
                val source = resp.body?.source() ?: throw UnconfirmedSendIOException("响应流为空")
                sawTerminal = source.readSseFrames { frame ->
                    val event = parseSseEvent(frame.event, frame.data, json, frame.id)
                        ?: return@readSseFrames false
                    emit(event)
                    event is ChatStreamEvent.Done || event is ChatStreamEvent.Cancelled || event is ChatStreamEvent.Error
                }
            }
            if (!sawTerminal && currentCoroutineContext().isActive) {
                throw UnconfirmedSendIOException("流式连接意外断开，正在核验服务端状态…")
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (io: IOException) {
            currentCoroutineContext().ensureActive()
            if (io !is GatewayAuthException && io !is GatewayHttpException &&
                io !is DuplicateChatRequestException && io !is UnconfirmedSendIOException && io !is SseFrameLimitException &&
                (attempt.headersStarted.get() ||
                    (io !is ConnectException && io !is UnknownHostException && io !is SocketTimeoutException))
            ) {
                throw UnconfirmedSendIOException(io.message ?: "连接中断，请核验发送结果", io)
            }
            throw io
        }
    }.flowOn(Dispatchers.IO)

    fun resumeStream(taskId: String = "", sessionId: String = "", requestId: String = "", afterSeq: Int = 0): Flow<ChatStreamEvent> = flow {
        val url = "${activeBaseUrl.value.trimEnd('/')}/__app_api/chat/resume".toHttpUrl().newBuilder()
            .addQueryParameter("taskId", taskId).addQueryParameter("sessionId", sessionId)
            .addQueryParameter("requestId", requestId).addQueryParameter("afterSeq", afterSeq.coerceAtLeast(0).toString()).build()
        val req = Request.Builder().url(url).header("Accept", "text/event-stream").get().build()
        val terminal = transport.executeSse(req) { response ->
            if (response.code == 404) throw StreamJobNotFoundException("服务端生成任务已过期或不存在")
            if (response.code == 401 || response.code == 403) throw GatewayAuthException("网关密钥无效，请重新配对")
            if (!response.isSuccessful) throw GatewayHttpException("续接失败（HTTP ${response.code}）")
            val source = response.body?.source() ?: throw IOException("续接响应为空")
            source.readSseFrames { frame ->
                val event = parseSseEvent(frame.event, frame.data, json, frame.id)
                    ?: return@readSseFrames false
                emit(event)
                event is ChatStreamEvent.Done || event is ChatStreamEvent.Cancelled || event is ChatStreamEvent.Error
            }
        }
        if (!terminal) {
            currentCoroutineContext().ensureActive()
            throw IOException("续接流提前结束")
        }
    }.flowOn(Dispatchers.IO)

    /**
     * Cancellable global SSE notification bus (`GET /__app_api/events`).
     */
    fun observeEvents(): Flow<GatewayBusEvent> = flow {
        val base = activeBaseUrl.value.trimEnd('/')
        val req = Request.Builder()
            .url("$base/__app_api/events")
            .header("Accept", "text/event-stream")
            .get()
            .build()
        transport.executeSse(req) { resp ->
            if (!resp.isSuccessful) throw IOException("事件总线连接失败（HTTP ${resp.code}）")
            val source = resp.body?.source() ?: throw IOException("事件流为空")
            source.readSseFrames { frame ->
                parseBusEvent(frame.event, frame.data, json)?.let { emit(it) }
                false
            }
        }
    }.flowOn(Dispatchers.IO)
}
