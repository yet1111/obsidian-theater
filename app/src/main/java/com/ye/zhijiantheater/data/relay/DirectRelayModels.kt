package com.ye.zhijiantheater.data.relay

import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.data.model.TokenUsage

enum class DirectRelayProtocol(val wire: String) {
    OPENAI("openai"), ANTHROPIC("anthropic"), GEMINI("gemini");

    companion object {
        fun fromWireOrNull(raw: String): DirectRelayProtocol? =
            entries.find { it.wire.equals(raw.trim(), ignoreCase = true) }

        fun fromWire(raw: String): DirectRelayProtocol =
            requireNotNull(fromWireOrNull(raw)) { "不支持的中转协议" }
    }
}

enum class DirectSystemPromptMode(val wire: String) {
    SYSTEM("system"), USER_TURN("user_turn");

    companion object {
        fun fromWireOrDefault(raw: String?): DirectSystemPromptMode =
            entries.find { it.wire.equals(raw?.trim().orEmpty(), ignoreCase = true) } ?: SYSTEM
    }
}

class ResolvedRelayCredential(val profile: RelayProfile, val apiKey: String) {
    override fun toString(): String = "ResolvedRelayCredential(apiKey=[REDACTED])"
}

data class DirectRelayTurn(val role: String, val content: String)

enum class RelayAttempts { COMPATIBLE, SINGLE }

data class DirectRelayRequest(
    val profile: RelayProfile,
    val modelId: String,
    val systemPrompt: String,
    val turns: List<DirectRelayTurn>,
    val reasoningEffortOverride: String? = null,
    val maxTokensOverride: Int? = null,
    val timeoutMs: Long = 600_000,
    val systemPromptModeOverride: String? = null,
    val cacheContext: DirectRelayCacheContext? = null,
    val attempts: RelayAttempts = RelayAttempts.COMPATIBLE,
)

sealed interface DirectRelayEvent {
    data object Thinking : DirectRelayEvent
    data class Delta(val text: String) : DirectRelayEvent
    data class Interrupted(
        val reason: String,
        val category: DirectRelayFailureCategory = DirectRelayFailureCategory.STREAM_EOF,
        val httpStatus: Int = -1,
    ) : DirectRelayEvent
    data class Done(val usage: TokenUsage?, val finishReason: String?) : DirectRelayEvent
}

data class DirectRelayCompletionResult(val text: String, val usage: TokenUsage?, val finishReason: String?)
