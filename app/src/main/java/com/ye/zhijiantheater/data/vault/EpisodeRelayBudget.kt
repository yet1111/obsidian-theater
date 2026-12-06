package com.ye.zhijiantheater.data.vault

import com.ye.zhijiantheater.data.relay.*
import kotlinx.serialization.json.*

internal object EpisodeRelayBudget {
    const val OUTPUT_LIMIT = 1024

    fun verify(request: DirectRelayRequest) {
        require(request.attempts == RelayAttempts.SINGLE && request.reasoningEffortOverride == "off")
        val wire = buildRequestBody(request)
        fun JsonObject.limit(field: String) = getValue(field).jsonPrimitive.int in 1..OUTPUT_LIMIT
        val capped = when (DirectRelayProtocol.fromWire(request.profile.protocol)) {
            DirectRelayProtocol.OPENAI -> wire.limit("max_tokens") && wire.getValue("reasoning_effort").jsonPrimitive.content == "none"
            DirectRelayProtocol.ANTHROPIC -> wire.limit("max_tokens") &&
                wire.getValue("thinking").jsonObject.getValue("type").jsonPrimitive.content == "disabled"
            DirectRelayProtocol.GEMINI -> {
                val config = wire.getValue("generationConfig").jsonObject
                val thinking = config.getValue("thinkingConfig").jsonObject
                config.limit("maxOutputTokens") && thinking["thinkingBudget"]?.jsonPrimitive?.intOrNull == 0
            }
        }
        require(capped) { "当前协议无法在摘要预算内关闭思考" }
    }
}
