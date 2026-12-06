package com.ye.zhijiantheater.data.relay

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

enum class PromptConfigChange { ENDPOINT, PROTOCOL, MODEL, VERSION, LAYOUT }

@Serializable
data class PromptBlockDigest(
    val index: Int,
    val role: String,
    val charLength: Int,
    val hmac12: String,
)

@Serializable
data class PromptPrefixTrace(
    val protocol: String,
    val modelTag: String,
    val endpointTag: String,
    val layoutMode: String,
    val promptVersion: Int,
    val systemHmac: String,
    val prefixHmac: String,
    val blocks: List<PromptBlockDigest>,
    val updatedAtMs: Long = 0L,
    val headMsgId: String = "",
)

enum class PrefixDivergenceState(val wire: String) {
    BASELINE("baseline"),
    APPEND_ONLY("append_only"),
    CONFIG_CHANGED("config_changed"),
    PREFIX_SHORTENED("prefix_shortened"),
    PREFIX_DIVERGED("prefix_diverged"),
}

data class PromptPrefixComparison(
    val state: PrefixDivergenceState,
    val prevBlockCount: Int,
    val currBlockCount: Int,
    val sharedPrefixBlocks: Int,
    val firstDivergedIndex: Int,
    val divergedRole: String,
    val systemHmac: String,
    val prefixHmac: String,
    val tailHmac: String,
    val windowHmacs: String,
    val configChanges: Set<PromptConfigChange> = emptySet(),
)

object PromptPrefixFingerprintLogic {
    private const val HMAC_ALGO = "HmacSHA256"

    fun hmacHex(secretKey: ByteArray, message: String): String {
        val mac = Mac.getInstance(HMAC_ALGO)
        mac.init(SecretKeySpec(secretKey, HMAC_ALGO))
        val digest = mac.doFinal(message.toByteArray(Charsets.UTF_8))
        return buildString(digest.size * 2) {
            for (b in digest) {
                append("0123456789abcdef"[(b.toInt() and 255) ushr 4])
                append("0123456789abcdef"[b.toInt() and 15])
            }
        }
    }

    fun deriveStickyCacheContext(
        secretKey: ByteArray,
        ownerKey: String,
        bookId: String,
        sessionId: String,
        promptVersion: Int,
        layoutMode: String,
    ): DirectRelayCacheContext {
        val scope = "$ownerKey\u0000$bookId\u0000$sessionId\u0000$promptVersion\u0000$layoutMode"
        val pk = "zj_pk_" + hmacHex(secretKey, "sticky-pk\u0000$scope").take(24)
        val user = "zj_u_" + hmacHex(secretKey, "sticky-user\u0000$scope").take(24)
        return DirectRelayCacheContext(pk, user, ownerKey = ownerKey, promptVersion = promptVersion)
    }

    internal fun tag(secret: ByteArray, domain: String, value: String): String =
        hmacHex(secret, "$domain\u0000$value").take(16)

    fun buildTrace(
        secretKey: ByteArray,
        request: DirectRelayRequest,
        body: JsonObject,
        promptVersion: Int,
        nowMs: Long = 0L,
    ): PromptPrefixTrace {
        val protocol = DirectRelayProtocol.fromWire(request.profile.protocol)
        val layout = DirectSystemPromptMode.fromWireOrDefault(request.systemPromptModeOverride ?: request.profile.systemPromptMode)
        val messages = (body["messages"] ?: body["contents"]) as JsonArray
        val system = body["system"] ?: body["systemInstruction"]
        val blocks = buildList {
            fun digest(role: String, content: JsonElement) {
                val wire = content.toString()
                val hmac = hmacHex(secretKey, "block\u0000$role\u0000$wire").take(12)
                val label = role.takeIf { it in setOf("system", "systemInstruction", "user", "assistant", "model") } ?: "other"
                add(PromptBlockDigest(size, label, wire.length, hmac))
            }
            if (system != null) digest(if ("system" in body) "system" else "systemInstruction", system)
            for (element in messages) {
                val message = element as JsonObject
                val role = (message.getValue("role") as JsonPrimitive).content
                digest(role, message["content"] ?: message.getValue("parts"))
            }
        }
        val systemCount = blocks.size - request.turns.size
        val systemHmac = hmacHex(secretKey, "system\u0000" + blocks.take(systemCount).joinToString("|") { it.hmac12 }).take(12)
        val prefixHmac = hmacHex(secretKey, "prefix\u0000" + blocks.joinToString("|") { it.hmac12 }).take(12)
        val endpoint = requireNotNull(DirectRelayCachePolicy.normalizeChannelEndpoint(protocol, request.profile.baseUrl))
        return PromptPrefixTrace(
            protocol.wire, tag(secretKey, "model", request.modelId), tag(secretKey, "endpoint", endpoint), layout.wire,
            promptVersion, systemHmac, prefixHmac, blocks, nowMs,
        )
    }

    fun compare(previous: PromptPrefixTrace?, current: PromptPrefixTrace): PromptPrefixComparison {
        val old = previous?.blocks.orEmpty()
        val blocks = current.blocks
        val shared = old.zip(blocks).takeWhile { (a, b) -> a.hmac12 == b.hmac12 && a.role == b.role }.size
        val index = if (shared < old.size) shared else -1
        val changes = buildSet {
            if (previous != null) {
                if (previous.endpointTag != current.endpointTag) add(PromptConfigChange.ENDPOINT)
                if (previous.protocol != current.protocol) add(PromptConfigChange.PROTOCOL)
                if (previous.modelTag != current.modelTag) add(PromptConfigChange.MODEL)
                if (previous.promptVersion != current.promptVersion) add(PromptConfigChange.VERSION)
                if (previous.layoutMode != current.layoutMode) add(PromptConfigChange.LAYOUT)
            }
        }
        val state = when {
            previous == null -> PrefixDivergenceState.BASELINE
            index in blocks.indices -> PrefixDivergenceState.PREFIX_DIVERGED
            index >= 0 -> PrefixDivergenceState.PREFIX_SHORTENED
            changes.isNotEmpty() -> PrefixDivergenceState.CONFIG_CHANGED
            else -> PrefixDivergenceState.APPEND_ONLY
        }
        return PromptPrefixComparison(
            state, old.size, blocks.size, shared, index, blocks.getOrNull(index)?.role ?: old.getOrNull(index)?.role ?: "none",
            current.systemHmac, current.prefixHmac, blocks.lastOrNull()?.hmac12 ?: "none", formatWindowHmacs(blocks, index), changes,
        )
    }

    private fun formatWindowHmacs(blocks: List<PromptBlockDigest>, divergedIndex: Int): String {
        if (blocks.isEmpty()) return "none"
        val indices = linkedSetOf<Int>()
        indices += 0
        if (blocks.size > 1) indices += 1
        if (divergedIndex in blocks.indices) {
            if (divergedIndex - 1 >= 0) indices += divergedIndex - 1
            indices += divergedIndex
            if (divergedIndex + 1 < blocks.size) indices += divergedIndex + 1
        }
        if (blocks.size >= 2) indices += blocks.size - 2
        indices += blocks.lastIndex
        return indices.sorted().take(8).joinToString(",") { idx ->
            val b = blocks[idx]
            "$idx:${b.hmac12.take(8)}"
        }
    }
}
