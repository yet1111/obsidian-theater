package com.ye.zhijiantheater.data.relay

import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import java.net.URLEncoder

private val profilePattern = Regex("[a-zA-Z0-9._-]{1,64}")
private val modelPattern = Regex("[a-zA-Z0-9._:@/+=-]{1,120}")
private val versionSuffix = Regex("/v\\d+(?:alpha|beta)?$", RegexOption.IGNORE_CASE)
private val geminiLevels = Regex("\\bgemini-(?:[3-9]|\\d{2,})\\b", RegexOption.IGNORE_CASE)
private val providerKey = Regex("""(?i)\b(?:Bearer\s+[^\s",;}]+|(?:sk-|AIza)[A-Za-z0-9._-]{4,})""")
internal const val USER_TURN_SYSTEM_HEADER =
    "[系统指令与长期设定（最高优先级，请严格遵守，勿在回复中复述或提及本提示）]\n\n"
internal const val USER_TURN_SYSTEM_ACK = "明白，我已完整读取并严格遵守上述全部指令与设定。"

internal fun isDirectRelayModelId(id: String) = modelPattern.matches(id)

fun parseRelayModelId(raw: String): Pair<String, String>? {
    val parts = raw.trim().split(':', limit = 3)
    if (parts.size != 3 || parts[0] != "relay") return null
    return (parts[1] to parts[2]).takeIf { profilePattern.matches(it.first) && isDirectRelayModelId(it.second) }
}

fun normalizeBaseUrl(raw: String): String? {
    val value = raw.trim()
    if (value.length !in 1..500 || raw.any { it == '\r' || it == '\n' || it == '\u0000' }) return null
    val uri = try {
        URI(value)
    } catch (err: URISyntaxException) {
        return null
    }
    if (uri.rawAuthority.isNullOrEmpty() || '@' in uri.rawAuthority ||
        uri.rawQuery != null || uri.rawFragment != null) return null
    return value.toHttpUrlOrNull()?.toString()?.trimEnd('/')
}

fun buildEndpointUrl(
    protocol: DirectRelayProtocol,
    baseUrl: String,
    action: String = "chat",
    modelId: String = "",
): String {
    val url = requireNotNull(normalizeBaseUrl(baseUrl)) { "无效的中转站接口地址" }.toHttpUrl()
    require(action == "chat" || action == "models") { "不支持的中转操作" }
    val origin = url.newBuilder().encodedPath("/").build().toString().dropLast(1)
    val basePath = url.encodedPath.trimEnd('/')
    val path = when (protocol) {
        DirectRelayProtocol.OPENAI -> basePath.replace(Regex("/chat/completions$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("/models$", RegexOption.IGNORE_CASE), "")
        DirectRelayProtocol.ANTHROPIC -> basePath.replace(Regex("/messages$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("/models$", RegexOption.IGNORE_CASE), "")
        DirectRelayProtocol.GEMINI -> basePath.replace(Regex("/models(?:/.*)?$", RegexOption.IGNORE_CASE), "")
    }
    val prefix = when {
        versionSuffix.containsMatchIn(path) -> path
        protocol == DirectRelayProtocol.OPENAI && path.endsWith("/openai", ignoreCase = true) -> path
        protocol == DirectRelayProtocol.GEMINI -> "$path/v1beta"
        else -> "$path/v1"
    }
    val endpoint = when {
        action == "models" -> "/models"
        protocol == DirectRelayProtocol.OPENAI -> "/chat/completions"
        protocol == DirectRelayProtocol.ANTHROPIC -> "/messages"
        else -> {
            val clean = modelId.replace(Regex("^models/", RegexOption.IGNORE_CASE), "")
            require(isDirectRelayModelId(clean)) { "无效的中转模型 ID" }
            val encoded = URLEncoder.encode(clean, "UTF-8")
            "/models/${encoded}:streamGenerateContent?alt=sse"
        }
    }
    return origin + prefix + endpoint
}

fun redactSecret(text: String, apiKey: String): String {
    val key = apiKey.trim()
    val clean = if (key.isEmpty()) text else text.replace(key, "[REDACTED]")
    return providerKey.replace(clean, "[REDACTED]")
}

internal fun requireSafeRelayTarget(modelId: String, baseUrl: String, apiKey: String) {
    val key = apiKey.trim()
    if (listOf(modelId, baseUrl).any { (key.isNotEmpty() && key in it) || redactSecret(it, key) != it }) {
        throw DirectRelayFailureException(
            DirectRelayFailureCategory.INVALID_CONFIG, -1, "模型 ID 或接口地址含敏感凭据，请检查中转配置",
        )
    }
}

private class AuthHeaders(values: Map<String, String>) : Map<String, String> by values {
    override fun toString(): String = "AuthHeaders([REDACTED])"
}

internal val sessionHeaderNames = listOf("X-Session-Id", "session_id", "conversation_id")
private val sessionKeyPattern = Regex("[A-Za-z0-9._-]{1,128}")
internal fun isSafeSessionKey(key: String): Boolean = sessionKeyPattern.matches(key)

internal fun buildSessionHeaders(context: DirectRelayCacheContext?, fields: Set<DirectRelayOptionalField>): Map<String, String> {
    val key = context?.stickyRoutingKey ?: return emptyMap()
    if (DirectRelayOptionalField.SESSION_HEADERS !in fields || !isSafeSessionKey(key)) return emptyMap()
    return sessionHeaderNames.associateWith { key }
}

fun buildAuthHeaders(protocol: DirectRelayProtocol, apiKey: String): Map<String, String> {
    require(apiKey.isNotBlank() && apiKey.all { it.code in 32..126 }) { "无效的中转站密钥" }
    return AuthHeaders(buildMap {
        put("Content-Type", "application/json")
        put("Accept", "text/event-stream, application/json")
        put("Accept-Encoding", "identity")
        when (protocol) {
            DirectRelayProtocol.OPENAI -> put("Authorization", "Bearer $apiKey")
            DirectRelayProtocol.GEMINI -> put("x-goog-api-key", apiKey)
            DirectRelayProtocol.ANTHROPIC -> {
                put("x-api-key", apiKey)
                put("anthropic-version", "2023-06-01")
            }
        }
    })
}

private enum class Effort(val anthropicBudget: Int, val geminiBudget: Int, val geminiLevel: String) {
    AUTO(0, 0, ""), OFF(0, 0, "MINIMAL"), LOW(2048, 2048, "LOW"),
    MEDIUM(6144, 8192, "MEDIUM"), HIGH(12288, 16384, "HIGH"), XHIGH(24576, 24576, "HIGH")
}

fun buildRequestBody(
    request: DirectRelayRequest,
    activeOptionalFields: Set<DirectRelayOptionalField> = emptySet(),
): JsonObject {
    require(isDirectRelayModelId(request.modelId)) { "无效的中转模型 ID" }
    val rawEffort = request.reasoningEffortOverride ?: request.profile.reasoningEffort
    val effort = Effort.entries.find { it.name.equals(rawEffort.trim(), ignoreCase = true) } ?: Effort.AUTO
    val maxTokens = request.maxTokensOverride ?: request.profile.maxTokens
    val systemMode = DirectSystemPromptMode.fromWireOrDefault(
        request.systemPromptModeOverride ?: request.profile.systemPromptMode,
    )
    return when (DirectRelayProtocol.fromWire(request.profile.protocol)) {
        DirectRelayProtocol.OPENAI -> openAiBody(request, effort, maxTokens, systemMode, activeOptionalFields)
        DirectRelayProtocol.ANTHROPIC -> anthropicBody(request, effort, maxTokens ?: 4096, systemMode, activeOptionalFields)
        DirectRelayProtocol.GEMINI -> geminiBody(request, effort, maxTokens, systemMode)
    }
}

private fun message(role: String, content: JsonElement) = buildJsonObject {
    put("role", role)
    put("content", content)
}

private fun useUserTurnSystem(systemPrompt: String, mode: DirectSystemPromptMode): Boolean =
    mode == DirectSystemPromptMode.USER_TURN && systemPrompt.trim().isNotEmpty()

private fun openAiBody(
    request: DirectRelayRequest,
    effort: Effort,
    maxTokens: Int?,
    systemMode: DirectSystemPromptMode,
    activeOptionalFields: Set<DirectRelayOptionalField>,
) = buildJsonObject {
    val cacheCtx = request.cacheContext
    val useCacheControl = DirectRelayOptionalField.OPENAI_CACHE_CONTROL in activeOptionalFields &&
        DirectRelayCachePolicy.isClaudeModel(request.modelId)
    val promptCacheKey = cacheCtx?.stickyRoutingKey?.takeIf {
        it.isNotBlank() && DirectRelayOptionalField.PROMPT_CACHE_KEY in activeOptionalFields
    }
    val stickyUser = cacheCtx?.stickyUserKey?.takeIf {
        it.isNotBlank() && DirectRelayOptionalField.STICKY_USER in activeOptionalFields
    }
    put("model", request.modelId)
    put("stream", true)
    putJsonObject("stream_options") { put("include_usage", true) }
    val cleanSystem = request.systemPrompt.trim()
    putJsonArray("messages") {
        if (useUserTurnSystem(cleanSystem, systemMode)) {
            val bootText = "$USER_TURN_SYSTEM_HEADER$cleanSystem"
            add(message("user", if (useCacheControl) cachedText(bootText) else JsonPrimitive(bootText)))
            add(message("assistant", JsonPrimitive(USER_TURN_SYSTEM_ACK)))
        } else {
            val sysContent = if (useCacheControl && request.systemPrompt.isNotEmpty()) {
                cachedText(request.systemPrompt)
            } else {
                JsonPrimitive(request.systemPrompt)
            }
            add(message("system", sysContent))
        }
        request.turns.forEachIndexed { index, turn ->
            val cached = useCacheControl && request.turns.size >= 3 && index == request.turns.size - 2
            add(message(turn.role, if (cached) cachedText(turn.content) else JsonPrimitive(turn.content)))
        }
    }
    maxTokens?.let { put("max_tokens", it) }
    request.profile.temperature?.let { put("temperature", it) }
    if (effort != Effort.AUTO) put("reasoning_effort", if (effort == Effort.OFF) "none" else effort.name.lowercase())
    promptCacheKey?.let { put("prompt_cache_key", it) }
    stickyUser?.let { put("user", it) }
}

private fun cachedText(text: String) = buildJsonArray {
    addJsonObject {
        put("type", "text")
        put("text", text)
        putJsonObject("cache_control") { put("type", "ephemeral") }
    }
}

private fun anthropicBody(
    request: DirectRelayRequest,
    effort: Effort,
    maxTokens: Int,
    systemMode: DirectSystemPromptMode,
    activeOptionalFields: Set<DirectRelayOptionalField>,
) = buildJsonObject {
    put("model", request.modelId)
    put("stream", true)
    val userKey = request.cacheContext?.stickyUserKey
    if (DirectRelayOptionalField.ANTHROPIC_METADATA_USER in activeOptionalFields && !userKey.isNullOrBlank()) {
        putJsonObject("metadata") { put("user_id", userKey) }
    }
    val cleanSystem = request.systemPrompt.trim()
    val asUserTurn = useUserTurnSystem(cleanSystem, systemMode)
    if (!asUserTurn) put("system", cachedText(request.systemPrompt))
    putJsonArray("messages") {
        if (asUserTurn) {
            add(message("user", cachedText("$USER_TURN_SYSTEM_HEADER$cleanSystem")))
            add(message("assistant", JsonPrimitive(USER_TURN_SYSTEM_ACK)))
        }
        request.turns.forEachIndexed { index, turn ->
            val cached = request.turns.size >= 3 && index == request.turns.size - 2
            add(message(turn.role, if (cached) cachedText(turn.content) else JsonPrimitive(turn.content)))
        }
    }
    if (effort.anthropicBudget > 0) {
        put("max_tokens", maxOf(maxTokens, effort.anthropicBudget + 4096))
        putJsonObject("thinking") {
            put("type", "enabled")
            put("budget_tokens", effort.anthropicBudget)
        }
    } else {
        put("max_tokens", maxTokens)
        request.profile.temperature?.let { put("temperature", it) }
        if (effort == Effort.OFF) putJsonObject("thinking") { put("type", "disabled") }
    }
}

private fun parts(text: String) = buildJsonArray { addJsonObject { put("text", text) } }

private fun geminiBody(
    request: DirectRelayRequest,
    effort: Effort,
    maxTokens: Int?,
    systemMode: DirectSystemPromptMode,
) = buildJsonObject {
    val cleanSystem = request.systemPrompt.trim()
    val asUserTurn = useUserTurnSystem(cleanSystem, systemMode)
    if (!asUserTurn) putJsonObject("systemInstruction") { put("parts", parts(request.systemPrompt)) }
    putJsonArray("contents") {
        if (asUserTurn) {
            addJsonObject {
                put("role", "user")
                put("parts", parts("$USER_TURN_SYSTEM_HEADER$cleanSystem"))
            }
            addJsonObject {
                put("role", "model")
                put("parts", parts(USER_TURN_SYSTEM_ACK))
            }
        }
        request.turns.forEach { turn ->
            addJsonObject {
                put("role", if (turn.role == "assistant") "model" else "user")
                put("parts", parts(turn.content))
            }
        }
    }
    val config = buildJsonObject {
        request.profile.temperature?.let { put("temperature", it) }
        maxTokens?.let {
            val budget = if (geminiLevels.containsMatchIn(request.modelId)) 4096 else effort.geminiBudget
            put("maxOutputTokens", if (effort.geminiBudget > 0) maxOf(it, budget + 4096) else it)
        }
        if (effort != Effort.AUTO) putJsonObject("thinkingConfig") {
            if (geminiLevels.containsMatchIn(request.modelId)) put("thinkingLevel", effort.geminiLevel)
            else put("thinkingBudget", effort.geminiBudget)
            if (effort != Effort.OFF) put("includeThoughts", true)
        }
    }
    if (config.isNotEmpty()) put("generationConfig", config)
}

class ThinkTagFilter(private val onDelta: (String) -> Unit, private val onThinking: () -> Unit) {
    private var inside = false
    private var pending = ""

    fun push(chunk: String) {
        if (chunk.isEmpty()) return
        val text = pending + chunk
        pending = ""
        var offset = 0
        while (offset < text.length) {
            val tag = if (inside) "</think>" else "<think>"
            val index = text.indexOf(tag, offset)
            if (index < 0) {
                val keep = (minOf(tag.length - 1, text.length - offset) downTo 1)
                    .firstOrNull { text.regionMatches(text.length - it, tag, 0, it) } ?: 0
                pending = text.takeLast(keep)
                if (inside) onThinking()
                else if (offset < text.length - keep) onDelta(text.substring(offset, text.length - keep))
                return
            }
            if (!inside && index > offset) onDelta(text.substring(offset, index))
            inside = !inside
            if (inside) onThinking()
            offset = index + tag.length
        }
    }

    fun flush() {
        if (!inside && pending.isNotEmpty()) onDelta(pending)
        pending = ""
    }
}
