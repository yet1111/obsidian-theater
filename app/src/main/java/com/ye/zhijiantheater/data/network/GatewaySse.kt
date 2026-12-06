package com.ye.zhijiantheater.data.network

import com.ye.zhijiantheater.util.TheaterLog
import com.ye.zhijiantheater.data.model.CaffeinateStatus
import com.ye.zhijiantheater.data.model.MessageVariant
import com.ye.zhijiantheater.data.model.TokenUsage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.*
import okio.BufferedSource
import java.io.IOException

sealed interface ChatStreamEvent {
    data class Session(
        val sessionId: String,
        val cliConvId: String,
        val userMsgId: String,
        val model: String,
        val requestId: String = "",
        val directorNotesCount: Int = 0,
        val taskId: String = "",
        val seq: Int = 0,
        val mode: String = "normal",
        val targetMsgId: String = "",
    ) : ChatStreamEvent

    data class Status(val stage: String, val label: String, val seq: Int = 0) : ChatStreamEvent
    data class Delta(val text: String, val seq: Int = 0) : ChatStreamEvent
    data class Snapshot(val taskId: String, val sessionId: String, val requestId: String,
        val model: String, val text: String, val statusLabel: String, val seq: Int, val mode: String = "") : ChatStreamEvent
    data class Done(
        val sessionId: String,
        val cliConvId: String,
        val msgId: String,
        val text: String,
        val model: String,
        val durationMs: Long,
        val usage: TokenUsage?,
        val archiveUpdated: Boolean? = null,
        val archiveVersion: Int? = null,
        val seq: Int = 0,
        val mode: String = "normal",
        val activeVariantId: String = "",
        val variantCount: Int = 1,
        val variants: List<MessageVariant> = emptyList(),
    ) : ChatStreamEvent

    data class Cancelled(val sessionId: String, val partialText: String, val seq: Int = 0) : ChatStreamEvent
    data class Error(val message: String, val seq: Int = 0, val rolledBack: Boolean = false,
        val interruptedDraft: Boolean = false) : ChatStreamEvent
}

sealed interface GatewayBusEvent {
    data class Connected(val rev: String, val activeStreams: List<String>) : GatewayBusEvent
    data class ChatStarted(
        val projectId: String,
        val projectName: String,
        val heroineName: String,
        val sessionId: String,
    ) : GatewayBusEvent

    data class ChatDone(
        val projectId: String,
        val projectName: String,
        val heroineName: String,
        val sessionId: String,
        val msgId: String,
        val preview: String,
        val durationMs: Long,
    ) : GatewayBusEvent

    data class ChatCancelled(
        val projectId: String,
        val sessionId: String,
    ) : GatewayBusEvent

    data class ChatError(
        val projectId: String,
        val sessionId: String,
        val error: String,
    ) : GatewayBusEvent

    data class MacStatus(val caffeinate: CaffeinateStatus) : GatewayBusEvent
    data class Heartbeat(val activeCount: Int) : GatewayBusEvent
}

class StreamJobNotFoundException(message: String) : IOException(message)

class SseFrameLimitException(message: String) : IOException(message)

class GatewayAuthException(message: String) : IOException(message)

class DuplicateChatRequestException(
    val code: String,
    val sessionId: String,
    val requestId: String,
    message: String,
) : IOException(message)

/** Indicates transport failed AFTER request headers began transmitting; caller must verify rather than blindly replay. */
class UnconfirmedSendIOException(
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

internal open class GatewayHttpException(message: String) : IOException(message)

internal class SavedKeyGatewayMismatchException(message: String = "检测到该地址对应另一台 Mac，请重新输入新密钥或扫码") : GatewayHttpException(message)

internal data class SseFrame(val event: String, val data: String, val id: String = "")

/** Incremental framing shared by every SSE endpoint. Limits include UTF-8 field bytes. */
internal class SseLineParser(
    private val maxDataLines: Int = 2048,
    internal val maxFrameBytes: Int = 4 * 1024 * 1024,
) {
    private var eventName = ""
    private var eventId = ""
    private val dataLines = mutableListOf<String>()
    private var frameBytes = 0L

    init {
        require(maxDataLines > 0 && maxFrameBytes > 0)
    }

    fun accept(line: String): SseFrame? {
        val clean = line.removeSuffix("\r")
        if (clean.isEmpty()) return finish()
        if (clean.startsWith(":")) return null
        val field = clean.substringBefore(':')
        val value = clean.substringAfter(':', "").removePrefix(" ")
        if (field != "event" && field != "data" && field != "id") return null
        if (field == "id" && value.contains('\u0000')) return null
        val nextBytes = frameBytes + clean.toByteArray(Charsets.UTF_8).size.toLong() + 1L
        if ((field == "data" && dataLines.size >= maxDataLines) || nextBytes > maxFrameBytes) {
            failLimit()
        }
        frameBytes = nextBytes
        when (field) {
            "event" -> eventName = value
            "data" -> dataLines += value
            "id" -> eventId = value
        }
        return null
    }

    internal fun failLimit(): Nothing {
        reset()
        throw SseFrameLimitException("SSE 事件帧超出安全上限")
    }

    private fun reset() {
        eventName = ""
        eventId = ""
        dataLines.clear()
        frameBytes = 0L
    }

    fun finish(): SseFrame? {
        val frame = if (dataLines.isEmpty()) null
            else SseFrame(eventName.ifEmpty { "message" }, dataLines.joinToString("\n"), eventId)
        reset()
        return frame
    }
}

/** Keep the original decoder signature usable by existing JVM callers. */
internal fun parseSseEvent(event: String, data: String,
    json: Json = Json { ignoreUnknownKeys = true }): ChatStreamEvent? = parseSseEvent(event, data, json, "")

/** A pure, Android-independent decoder shared by the live stream and unit tests. */
internal fun parseSseEvent(
    event: String,
    data: String,
    json: Json = Json { ignoreUnknownKeys = true },
    id: String,
): ChatStreamEvent? {
    val obj = try {
        json.parseToJsonElement(data).jsonObject
    } catch (ce: CancellationException) {
        throw ce
    } catch (err: Exception) {
        logFrameFailure(event, err)
        return if (event == "error" && data.isNotBlank()) ChatStreamEvent.Error(data.trim().take(300), id.toIntOrNull() ?: 0) else null
    }
    return try {
        decodeChatEvent(event, obj, json, id)
    } catch (ce: CancellationException) {
        throw ce
    } catch (err: Exception) {
        logFrameFailure(event, err)
        null
    }
}

private fun decodeChatEvent(event: String, obj: JsonObject, json: Json, id: String): ChatStreamEvent? {
    fun text(key: String): String = obj[key]?.jsonPrimitive?.contentOrNull.orEmpty()
    val seq = obj["seq"]?.jsonPrimitive?.intOrNull?.takeIf { it > 0 } ?: id.toIntOrNull() ?: 0
    return when (event) {
        "session" -> ChatStreamEvent.Session(text("sessionId"), text("cliConvId"), text("userMsgId"), text("model"),
            text("requestId"), obj["directorNotesCount"]?.jsonPrimitive?.intOrNull ?: 0,
            text("taskId"), seq, text("mode"), text("targetMsgId"))
        "status" -> ChatStreamEvent.Status(text("stage"), text("label"), seq)
        "delta" -> text("text").takeIf { it.isNotEmpty() }?.let { ChatStreamEvent.Delta(it, seq) }
        "snapshot" -> ChatStreamEvent.Snapshot(text("taskId"), text("sessionId"), text("requestId"),
            text("model"), text("text"), text("statusLabel").ifBlank { text("label") }, seq, text("mode"))
        "done" -> decodeDone(obj, json, seq)
        "cancelled" -> ChatStreamEvent.Cancelled(text("sessionId"), text("partialText"), seq)
        "error" -> ChatStreamEvent.Error(text("error").ifBlank { "续写失败" }, seq, obj["rolledBack"]?.jsonPrimitive?.booleanOrNull ?: false)
        else -> null
    }
}

private fun decodeDone(obj: JsonObject, json: Json, seq: Int): ChatStreamEvent.Done {
    var optionalError: Exception? = null
    fun <T> optionalField(key: String, serializer: KSerializer<T>): T? = try {
        obj[key]?.takeUnless { it == JsonNull }?.let { json.decodeFromJsonElement(serializer, it) }
    } catch (ce: CancellationException) {
        throw ce
    } catch (err: Exception) {
        optionalError = err
        null
    }
    fun text(key: String): String = obj[key]?.jsonPrimitive?.contentOrNull.orEmpty()
    return ChatStreamEvent.Done(text("sessionId"), text("cliConvId"), text("msgId"), text("text"), text("model"),
        obj["durationMs"]?.jsonPrimitive?.longOrNull ?: 0L,
        optionalField("usage", TokenUsage.serializer()),
        obj["archiveUpdated"]?.jsonPrimitive?.booleanOrNull,
        obj["archiveVersion"]?.jsonPrimitive?.intOrNull, seq,
        text("mode").ifBlank { "normal" }, text("activeVariantId"),
        obj["variantCount"]?.jsonPrimitive?.intOrNull ?: 1,
        optionalField("variants", ListSerializer(MessageVariant.serializer())).orEmpty()).also {
        optionalError?.let { logFrameFailure("done", it) }
    }
}

/** Malformed payloads are ignored; defaults match the gateway notification bus. */
internal fun parseBusEvent(
    event: String,
    data: String,
    json: Json = Json { ignoreUnknownKeys = true },
): GatewayBusEvent? = try {
    val obj = json.parseToJsonElement(data).jsonObject
    fun text(key: String): String = obj[key]?.jsonPrimitive?.contentOrNull.orEmpty()
    when (event) {
        "connected" -> GatewayBusEvent.Connected(text("rev"),
            obj["activeStreams"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty())
        "chat_started" -> GatewayBusEvent.ChatStarted(
            text("projectId"), text("projectName"), text("heroineName"), text("sessionId"))
        "chat_done" -> GatewayBusEvent.ChatDone(
            text("projectId"), text("projectName"), text("heroineName"), text("sessionId"),
            text("msgId"), text("preview"), obj["durationMs"]?.jsonPrimitive?.longOrNull ?: 0L)
        "chat_cancelled" -> GatewayBusEvent.ChatCancelled(text("projectId"), text("sessionId"))
        "chat_error" -> GatewayBusEvent.ChatError(text("projectId"), text("sessionId"),
            obj["error"]?.jsonPrimitive?.contentOrNull ?: "续写失败")
        "mac_status" -> obj["caffeinate"]?.jsonObject?.let {
            GatewayBusEvent.MacStatus(json.decodeFromJsonElement(CaffeinateStatus.serializer(), it))
        }
        "heartbeat" -> GatewayBusEvent.Heartbeat(obj["activeCount"]?.jsonPrimitive?.intOrNull ?: 0)
        else -> null
    }
} catch (ce: CancellationException) {
    throw ce
} catch (err: Exception) {
    logFrameFailure(event, err)
    null
}

private fun logFrameFailure(event: String, err: Exception) {
    val name = when (event) {
        "session", "status", "delta", "snapshot", "done", "cancelled", "error", "connected",
        "chat_started", "chat_done", "chat_cancelled", "chat_error", "mac_status", "heartbeat" -> event
        else -> "other"
    }
    TheaterLog.w("Sse", "frame_parse_failed", err, mapOf("event" to name))
}

/** Returns true only when the consumer stops at a terminal frame; flushes normal EOF once. */
internal suspend fun BufferedSource.readSseFrames(
    parser: SseLineParser = SseLineParser(),
    onFrame: suspend (SseFrame) -> Boolean,
): Boolean {
    while (currentCoroutineContext().isActive) {
        val scanLimit = parser.maxFrameBytes.toLong() + 2L
        val lfIdx = indexOf('\n'.code.toByte(), 0L, scanLimit)
        if (lfIdx == -1L && request(scanLimit)) parser.failLimit()
        val line = readUtf8Line() ?: run {
            val terminal = parser.finish()?.let { onFrame(it) } ?: false
            if (!terminal) TheaterLog.i("SSE", "clean_eof")
            return terminal
        }
        val frame = parser.accept(line)
        if (frame != null && onFrame(frame)) return true
    }
    return false
}
