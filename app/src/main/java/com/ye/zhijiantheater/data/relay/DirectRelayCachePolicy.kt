package com.ye.zhijiantheater.data.relay

import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.data.relay.DirectRelayOptionalField.ANTHROPIC_METADATA_USER
import com.ye.zhijiantheater.data.relay.DirectRelayOptionalField.OPENAI_CACHE_CONTROL
import com.ye.zhijiantheater.data.relay.DirectRelayOptionalField.PROMPT_CACHE_KEY
import com.ye.zhijiantheater.data.relay.DirectRelayOptionalField.SESSION_HEADERS
import com.ye.zhijiantheater.data.relay.DirectRelayOptionalField.STICKY_USER
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

enum class DirectRelayOptionalField(val wire: String, val label: String) {
    PROMPT_CACHE_KEY("prompt_cache_key", "prompt_cache_key"),
    STICKY_USER("user", "user"),
    OPENAI_CACHE_CONTROL("cache_control", "cache_control"),
    SESSION_HEADERS("session_headers", "session_headers"),
    ANTHROPIC_METADATA_USER("metadata.user_id", "metadata.user_id");

    companion object {
        fun fromWireOrNull(raw: String): DirectRelayOptionalField? =
            entries.find { it.wire.equals(raw.trim(), ignoreCase = true) }
    }
}

enum class RelayCacheHintPref(val wire: String, val label: String) {
    AUTO("auto", "自动"),
    ENABLED("enabled", "开启"),
    DISABLED("disabled", "关闭");

    companion object {
        fun fromWireOrDefault(raw: String?): RelayCacheHintPref =
            entries.find { it.wire.equals(raw?.trim().orEmpty(), ignoreCase = true) } ?: AUTO
    }
}

data class DirectRelayCacheContext(
    val stickyRoutingKey: String = "",
    val stickyUserKey: String = "",
    val explicitOptionalFields: Set<DirectRelayOptionalField>? = null,
    val ownerKey: String = "",
    val probeForceFields: Boolean = false,
    val promptVersion: Int = 0,
)

@Serializable
data class RelayChannelKey(
    val ownerKey: String,
    val profileId: String,
    val protocol: DirectRelayProtocol,
    val endpointUrl: String,
) {
    companion object {
        fun of(ownerKey: String, profile: RelayProfile): RelayChannelKey {
            val protocol = DirectRelayProtocol.fromWire(profile.protocol)
            val endpoint = requireNotNull(DirectRelayCachePolicy.normalizeChannelEndpoint(protocol, profile.baseUrl)) {
                "请先填写有效的接口地址"
            }
            return RelayChannelKey(ownerKey, profile.id, protocol, endpoint)
        }
    }
}

@Serializable
data class RelayCacheIdentity(val channel: RelayChannelKey, val modelId: String)

interface DirectRelayAttemptObserver {
    val previousTrace: PromptPrefixTrace? get() = null
    val logContext: Map<String, String> get() = emptyMap()
    fun onFingerprint(trace: PromptPrefixTrace, comparison: PromptPrefixComparison) {}
    fun onAccepted(hasCacheReadMetric: Boolean) {}
    fun onAttempt(activeFields: Set<DirectRelayOptionalField>, isRetry: Boolean) {}
    fun onDowngraded(statusCode: Int, strippedFields: Set<DirectRelayOptionalField>) {}
}

object DirectRelayCachePolicy {
    private val claudePattern = Regex("""(?:^|[/:_-])claude(?:[._:/-]|$)""", RegexOption.IGNORE_CASE)
    fun isClaudeModel(modelId: String): Boolean = claudePattern.containsMatchIn(modelId.trim())

    fun normalizeChannelEndpoint(protocol: DirectRelayProtocol, baseUrl: String): String? = try {
        val action = if (protocol == DirectRelayProtocol.GEMINI) "models" else "chat"
        buildEndpointUrl(protocol, baseUrl, action = action)
    } catch (invalid: IllegalArgumentException) {
        null
    }

    private val officialHosts = setOf("api.openai.com", "api.anthropic.com", "generativelanguage.googleapis.com")

    internal fun stickyFields(protocol: DirectRelayProtocol): Set<DirectRelayOptionalField> = when (protocol) {
        DirectRelayProtocol.OPENAI -> setOf(PROMPT_CACHE_KEY, STICKY_USER, SESSION_HEADERS)
        DirectRelayProtocol.GEMINI -> setOf(SESSION_HEADERS)
        DirectRelayProtocol.ANTHROPIC -> setOf(ANTHROPIC_METADATA_USER, SESSION_HEADERS)
    }

    fun knownHostDefaultFields(
        endpointUrl: String,
        modelId: String,
        protocol: DirectRelayProtocol = DirectRelayProtocol.OPENAI,
    ): Set<DirectRelayOptionalField> {
        val host = endpointUrl.toHttpUrlOrNull()?.host?.lowercase() ?: return emptySet()
        return stickyFields(protocol).toMutableSet().apply {
            if (host in officialHosts) remove(SESSION_HEADERS)
            if (protocol == DirectRelayProtocol.OPENAI && host == "openrouter.ai") {
                remove(PROMPT_CACHE_KEY)
                if (isClaudeModel(modelId)) add(OPENAI_CACHE_CONTROL)
            }
        }
    }

    fun resolveOptionalFields(
        protocol: DirectRelayProtocol,
        endpointUrl: String,
        modelId: String,
        cacheContext: DirectRelayCacheContext?,
        channelPref: ChannelHintPreference?,
        modelCaps: ChannelModelCapability?,
    ): Set<DirectRelayOptionalField> {
        if (cacheContext == null) return emptySet()
        val stickyPref = RelayCacheHintPref.fromWireOrDefault(channelPref?.stickyRoutingPref)
        val rejected = if (cacheContext.probeForceFields) emptySet() else modelCaps?.rejectedFieldSet().orEmpty()
        val fields = cacheContext.explicitOptionalFields ?: buildSet {
            val defaults = knownHostDefaultFields(endpointUrl, modelId, protocol)
            if (stickyPref == RelayCacheHintPref.ENABLED) addAll(stickyFields(protocol))
            if (stickyPref == RelayCacheHintPref.AUTO) addAll(defaults - OPENAI_CACHE_CONTROL)
            val ccPref = RelayCacheHintPref.fromWireOrDefault(channelPref?.cacheControlPref)
            if (ccPref == RelayCacheHintPref.ENABLED || ccPref == RelayCacheHintPref.AUTO &&
                (OPENAI_CACHE_CONTROL in defaults || OPENAI_CACHE_CONTROL in modelCaps?.verifiedFieldSet().orEmpty())
            ) add(OPENAI_CACHE_CONTROL)
        }
        val allowed = if (stickyPref == RelayCacheHintPref.DISABLED) fields - stickyFields(protocol) else fields
        return filterApplicableFields(allowed - rejected, modelId, cacheContext, protocol)
    }

    fun filterApplicableFields(
        fields: Set<DirectRelayOptionalField>,
        modelId: String,
        cacheContext: DirectRelayCacheContext,
        protocol: DirectRelayProtocol = DirectRelayProtocol.OPENAI,
    ): Set<DirectRelayOptionalField> = fields.filterTo(linkedSetOf()) {
        when (it) {
            PROMPT_CACHE_KEY -> protocol == DirectRelayProtocol.OPENAI && cacheContext.stickyRoutingKey.isNotBlank()
            STICKY_USER -> protocol == DirectRelayProtocol.OPENAI && cacheContext.stickyUserKey.isNotBlank()
            OPENAI_CACHE_CONTROL -> protocol == DirectRelayProtocol.OPENAI && isClaudeModel(modelId)
            ANTHROPIC_METADATA_USER -> protocol == DirectRelayProtocol.ANTHROPIC && cacheContext.stickyUserKey.isNotBlank()
            SESSION_HEADERS -> isSafeSessionKey(cacheContext.stickyRoutingKey)
        }
    }

    fun detectRejectedOptionalFields(
        statusCode: Int,
        rawErrorBody: String,
        sentFields: Set<DirectRelayOptionalField>,
        json: Json = Json,
        cacheControlMessageIndices: Set<Int> = emptySet(),
    ): Set<DirectRelayOptionalField> =
        RelayFieldRejectionLogic.detect(statusCode, rawErrorBody, RelayWireFields(sentFields, cacheControlMessageIndices), json)
}
