package com.ye.zhijiantheater.data.relay

import com.ye.zhijiantheater.data.model.TokenUsage
import com.ye.zhijiantheater.data.network.SseLineParser
import com.ye.zhijiantheater.data.network.readSseFrames
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*
import okio.BufferedSource
import java.io.IOException

internal const val MAX_OUTPUT_CHARS = 300_000
internal const val MAX_HTTP_JSON_BYTES = 4 * 1024 * 1024
internal const val MAX_SSE_EVENT_LINES = 2048
internal const val MAX_SSE_EVENT_BYTES = 1024 * 1024

internal fun BufferedSource.readRelayJson(): String {
    if (request(MAX_HTTP_JSON_BYTES + 1L)) {
        throw DirectRelayFailureException(DirectRelayFailureCategory.STREAM_EOF, -1, "中转站响应体积过大")
    }
    return readUtf8()
}

private fun JsonObject.obj(name: String) = get(name) as? JsonObject
private fun JsonObject.objects(name: String) = (get(name) as? JsonArray).orEmpty().asSequence().filterIsInstance<JsonObject>()
private fun JsonObject.string(name: String) = (get(name) as? JsonPrimitive)?.takeIf { it.isString }?.content
private fun JsonObject.optCount(name: String) = (get(name) as? JsonPrimitive)?.intOrNull?.coerceAtLeast(0)
private fun sumTokens(vararg values: Int) = values.sumOf { it.toLong() }.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

/** One decoder per HTTP response. Usage-only frames may follow the choice carrying finish_reason. */
internal class DirectRelayParser(
    private val protocol: DirectRelayProtocol,
    private val json: Json,
    private val apiKey: String,
    private val emit: suspend (DirectRelayEvent) -> Unit,
) {
    private var outputChars = 0
    private var thinkingSent = false
    private var usage = TokenUsage()
    private var openAiPromptRaw = 0
    private var openAiOaiCached = 0
    private var openAiAntCached: Int? = null
    private var openAiAntCreation: Int? = null
    private var openAiExplicitMiss: Int? = null
    private var openAiAntInclusive = false
    private var openAiCompletionRaw = 0
    private var openAiReasoningRaw = 0
    private var openAiTotalRaw = 0
    private var antInput = 0
    private var antCreation = 0
    private var antCached = 0
    private var geminiPromptTotal = 0
    private var geminiCached = 0
    private var hasCacheReadMetric = false
    private var protocolTerminated = false
    private var finishReason: String? = null
    private val pending = mutableListOf<DirectRelayEvent>()
    private val filter = ThinkTagFilter(::prose, ::thinking)

    suspend fun read(source: BufferedSource, isJson: Boolean, onAccepted: ((Boolean) -> Unit)? = null) {
        if (isJson) {
            val raw = source.readRelayJson().trim()
            if (raw.isEmpty()) {
                throw DirectRelayFailureException(DirectRelayFailureCategory.EMPTY_BODY, -1, "中转站返回空响应")
            }
            val payload = parseObject(raw)
                ?: throw DirectRelayFailureException(DirectRelayFailureCategory.JSON_PARSE, -1, "解析中转站 JSON 失败")
            decode(payload, full = true)
        } else {
            source.readSseFrames(SseLineParser(MAX_SSE_EVENT_LINES, MAX_SSE_EVENT_BYTES)) { frame ->
                val text = frame.data.trim()
                if (protocol == DirectRelayProtocol.OPENAI && frame.event != "error" && text == "[DONE]") {
                    protocolTerminated = true
                    return@readSseFrames true
                }
                val looksJson = text.startsWith('{') || (text.startsWith('[') && text != "[DONE]")
                val payload = if (text.isNotEmpty()) parseObject(text) else null
                if (looksJson && payload == null) {
                    throw DirectRelayFailureException(DirectRelayFailureCategory.JSON_PARSE, -1, "解析中转站 JSON 失败")
                }
                if (frame.event == "error") fail(payload?.get("error") ?: payload ?: JsonPrimitive(text))
                if (text.isEmpty() || payload == null) return@readSseFrames false
                val terminal = decode(payload, full = false)
                if (protocol == DirectRelayProtocol.ANTHROPIC && frame.event == "message_stop") {
                    protocolTerminated = true
                    drain()
                    return@readSseFrames true
                }
                drain()
                terminal
            }
        }
        filter.flush()
        drain()
        if (isJson || protocolTerminated) {
            currentCoroutineContext().ensureActive()
            onAccepted?.invoke(hasCacheReadMetric)
            emit(DirectRelayEvent.Done(finalUsage(), finishReason))
        } else emit(DirectRelayEvent.Interrupted("中转连接提前结束"))
    }

    private fun parseObject(raw: String): JsonObject? = try {
        json.parseToJsonElement(raw) as? JsonObject
    } catch (err: SerializationException) {
        null
    }

    private fun fail(error: JsonElement): Nothing {
        throw DirectRelayErrorLogic.fromProviderStreamError(error)
    }

    private fun decode(payload: JsonObject, full: Boolean): Boolean {
        payload["error"]?.takeUnless { it == JsonNull }?.let(::fail)
        when (protocol) {
            DirectRelayProtocol.OPENAI -> openAi(payload, full)
            DirectRelayProtocol.GEMINI -> gemini(payload)
            DirectRelayProtocol.ANTHROPIC -> if (anthropic(payload, full)) return true
        }
        return outputChars >= MAX_OUTPUT_CHARS && protocolTerminated
    }

    private fun prose(piece: String) {
        val slice = piece.take(MAX_OUTPUT_CHARS - outputChars)
        if (slice.isNotEmpty()) {
            outputChars += slice.length
            if (outputChars == MAX_OUTPUT_CHARS) {
                finishReason = "length"
                protocolTerminated = true
            }
            pending += DirectRelayEvent.Delta(slice)
        }
    }

    private fun thinking() {
        if (!thinkingSent && outputChars == 0) {
            thinkingSent = true
            pending += DirectRelayEvent.Thinking
        }
    }

    private suspend fun drain() {
        for (event in pending) emit(event)
        pending.clear()
    }

    private fun finish(reason: String?) {
        if (reason.isNullOrBlank()) return
        protocolTerminated = true
        if (outputChars == MAX_OUTPUT_CHARS) return
        finishReason = when (reason.lowercase()) {
            "stop", "end_turn", "stop_sequence" -> "stop"
            "length", "max_tokens" -> "length"
            else -> reason.lowercase()
        }
    }

    private fun openAi(root: JsonObject, full: Boolean) {
        val choice = root.objects("choices").firstOrNull()
        val msg = choice?.obj(if (full) "message" else "delta")
        if (!msg?.string("reasoning_content").isNullOrEmpty()) thinking()
        msg?.string("content")?.let(filter::push)
        finish(choice?.string("finish_reason"))
        val u = root.obj("usage") ?: return
        val oaiCached = listOfNotNull(
            u.obj("prompt_tokens_details")?.optCount("cached_tokens"),
            u.obj("input_tokens_details")?.optCount("cached_tokens"),
            u.optCount("prompt_cache_hit_tokens"),
            u.optCount("cached_tokens"),
        ).maxOrNull()
        val antCachedField = u.optCount("cache_read_input_tokens")
        if (oaiCached != null || antCachedField != null) hasCacheReadMetric = true
        val antCreationField = u.optCount("cache_creation_input_tokens")
        val promptRaw = u.optCount("prompt_tokens") ?: u.optCount("input_tokens")
        val completionRaw = u.optCount("completion_tokens") ?: u.optCount("output_tokens")
        val totalRaw = u.optCount("total_tokens")
        openAiPromptRaw = maxOf(openAiPromptRaw, promptRaw ?: 0)
        openAiOaiCached = maxOf(openAiOaiCached, oaiCached ?: 0)
        antCachedField?.let { openAiAntCached = maxOf(openAiAntCached ?: 0, it) }
        antCreationField?.let { openAiAntCreation = maxOf(openAiAntCreation ?: 0, it) }
        u.optCount("prompt_cache_miss_tokens")?.let { openAiExplicitMiss = maxOf(openAiExplicitMiss ?: 0, it) }
        if ((antCachedField != null || antCreationField != null) && promptRaw != null && completionRaw != null && totalRaw != null &&
            promptRaw.toLong() + completionRaw == totalRaw.toLong() &&
            promptRaw.toLong() >= (openAiAntCached ?: 0).toLong() + (openAiAntCreation ?: 0)
        ) {
            openAiAntInclusive = true
        }
        val reasoning = listOfNotNull(
            u.obj("completion_tokens_details")?.optCount("reasoning_tokens"),
            u.obj("output_tokens_details")?.optCount("reasoning_tokens"),
            u.optCount("reasoning_tokens"),
        ).maxOrNull() ?: 0
        openAiCompletionRaw = maxOf(openAiCompletionRaw, completionRaw ?: 0)
        openAiReasoningRaw = maxOf(openAiReasoningRaw, reasoning)
        openAiTotalRaw = maxOf(openAiTotalRaw, totalRaw ?: 0)
    }

    private fun normalizedOpenAiUsage(): TokenUsage {
        val antRead = openAiAntCached ?: 0
        val uncached = openAiExplicitMiss ?: when {
            openAiAntInclusive -> (openAiPromptRaw - antRead).coerceAtLeast(0)
            openAiAntCached != null || openAiAntCreation != null -> sumTokens(openAiPromptRaw, openAiAntCreation ?: 0)
            else -> (openAiPromptRaw - openAiOaiCached).coerceAtLeast(0)
        }
        return TokenUsage(
            input_tokens = uncached, cache_read_tokens = maxOf(openAiOaiCached, antRead),
            output_tokens = openAiCompletionRaw, thinking_tokens = openAiReasoningRaw, total_tokens = openAiTotalRaw,
        )
    }

    private fun anthropic(root: JsonObject, full: Boolean): Boolean {
        if (full) {
            root.objects("content").forEach(::anthropicBlock)
            root.obj("usage")?.let(::anthropicUsage)
            finish(root.string("stop_reason"))
            return true
        }
        when (root.string("type")) {
            "message_start" -> root.obj("message")?.obj("usage")?.let(::anthropicUsage)
            "content_block_start" -> root.obj("content_block")?.let(::anthropicBlock)
            "content_block_delta" -> root.obj("delta")?.let(::anthropicBlock)
            "message_delta" -> {
                finish(root.obj("delta")?.string("stop_reason"))
                root.obj("usage")?.let(::anthropicUsage)
            }
            "message_stop" -> {
                protocolTerminated = true
                return true
            }
        }
        return false
    }

    private fun anthropicBlock(block: JsonObject) {
        when (block.string("type")) {
            "text", "text_delta" -> block.string("text")?.let(filter::push)
            "thinking", "thinking_delta" -> thinking()
        }
    }

    private fun anthropicUsage(u: JsonObject) {
        u.optCount("input_tokens")?.let { antInput = maxOf(antInput, it) }
        u.optCount("cache_creation_input_tokens")?.let { antCreation = maxOf(antCreation, it) }
        u.optCount("cache_read_input_tokens")?.let {
            hasCacheReadMetric = true
            antCached = maxOf(antCached, it)
        }
        usage = usage.copy(
            input_tokens = sumTokens(antInput, antCreation),
            cache_read_tokens = antCached,
            output_tokens = maxOf(usage.output_tokens, u.optCount("output_tokens") ?: 0),
            thinking_tokens = maxOf(usage.thinking_tokens, u.optCount("thinking_tokens") ?: 0),
        )
    }

    private fun gemini(root: JsonObject) {
        val candidate = root.objects("candidates").firstOrNull()
        candidate?.obj("content")?.objects("parts")?.forEach { part ->
            if ((part["thought"] as? JsonPrimitive)?.booleanOrNull == true) thinking()
            else part.string("text")?.let(filter::push)
        }
        finish(candidate?.string("finishReason"))
        val u = root.obj("usageMetadata") ?: return
        u.optCount("cachedContentTokenCount")?.let {
            hasCacheReadMetric = true
            geminiCached = maxOf(geminiCached, it)
        }
        u.optCount("promptTokenCount")?.let { geminiPromptTotal = maxOf(geminiPromptTotal, it) }
        usage = TokenUsage(
            input_tokens = (geminiPromptTotal - geminiCached).coerceAtLeast(0),
            cache_read_tokens = geminiCached,
            output_tokens = maxOf(usage.output_tokens, u.optCount("candidatesTokenCount") ?: 0),
            thinking_tokens = maxOf(usage.thinking_tokens, u.optCount("thoughtsTokenCount") ?: 0),
            total_tokens = maxOf(usage.total_tokens, u.optCount("totalTokenCount") ?: 0),
        )
    }

    private fun finalUsage(): TokenUsage? {
        val normalized = if (protocol == DirectRelayProtocol.OPENAI) normalizedOpenAiUsage() else usage
        val extra = if (protocol == DirectRelayProtocol.OPENAI) 0 else normalized.thinking_tokens
        val computedTotal = sumTokens(normalized.input_tokens, normalized.output_tokens, normalized.cache_read_tokens, extra)
        val total = maxOf(normalized.total_tokens, computedTotal)
        return normalized.copy(total_tokens = total).takeIf { total > 0 }
    }
}
