package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.model.CaffeinateStatus
import com.ye.zhijiantheater.data.model.StreamingLiveState
import com.ye.zhijiantheater.data.network.*
import com.ye.zhijiantheater.ui.StreamCursorReducer
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class Phase2NetworkSseTest {
    @Test fun newlineFreeUnboundedSourceFailsBeforeReadingTheWholeLine() = runBlocking {
        val parser = SseLineParser(maxFrameBytes = 32)
        parser.accept("event: stale")
        parser.accept("id: 99")
        var reads = 0
        val source = object : Source {
            override fun read(sink: Buffer, byteCount: Long): Long {
                check(++reads <= 2) { "Reader waited for newline or EOF" }
                sink.writeUtf8("x".repeat(34))
                return 34L
            }
            override fun timeout(): Timeout = Timeout.NONE
            override fun close() = Unit
        }.buffer()
        try {
            source.readSseFrames(parser) { fail("Unexpected frame"); false }
            fail("Expected frame limit")
        } catch (failure: SseFrameLimitException) {
            assertEquals("SSE 事件帧超出安全上限", failure.message)
        }
        assertEquals(1, reads)
        assertNull(parser.finish())
        parser.accept("data: next")
        assertEquals(SseFrame("message", "next"), parser.finish())
    }

    @Test fun shortNewlineFreeTailStillFinishesNormally() = runBlocking {
        val frames = mutableListOf<SseFrame>()
        Buffer().writeUtf8("data: ok").readSseFrames(SseLineParser(maxFrameBytes = 16)) {
            frames += it; false
        }
        assertEquals(listOf(SseFrame("message", "ok")), frames)
    }

    @Test fun malformedOptionalDoneFieldsNeverDiscardTerminalTextOrArchiveFlags() {
        val malformedUsage = parseSseEvent("done",
            """{"text":"正文","archiveUpdated":true,"usage":{"input_tokens":"bad"},"variants":[{"id":"valid"}]}""") as ChatStreamEvent.Done
        assertEquals("正文", malformedUsage.text)
        assertEquals(true, malformedUsage.archiveUpdated)
        assertNull(malformedUsage.usage)
        assertEquals("valid", malformedUsage.variants.single().id)
        for (variants in listOf("""[{"id":123}]""", """[{"id":[]}]""")) {
            val done = parseSseEvent("done",
                """{"text":"正文","archiveUpdated":false,"usage":{"input_tokens":12},"variants":$variants}""") as ChatStreamEvent.Done
            assertEquals("正文", done.text)
            assertEquals(false, done.archiveUpdated)
            assertEquals(12, done.usage?.input_tokens)
        }
        val both = parseSseEvent("done",
            """{"text":"正文","archiveUpdated":true,"usage":{"input_tokens":"bad"},"variants":[{"id":[]}]}""") as ChatStreamEvent.Done
        assertEquals("正文", both.text)
        assertEquals(true, both.archiveUpdated)
        assertNull(both.usage)
        assertTrue(both.variants.isEmpty())
    }

    @Test fun nonJsonErrorFallsBackToTrimmedBoundedTextAndFrameId() {
        for (text in listOf("  server unavailable  ", "<html>bad gateway</html>", "x".repeat(400))) {
            assertEquals(ChatStreamEvent.Error(text.trim().take(300), 9, false),
                parseSseEvent("error", text, id = "9"))
        }
        assertEquals(ChatStreamEvent.Error("bad", 0, false), parseSseEvent("error", "bad", id = "invalid"))
        for (text in listOf("", " \r\n ")) assertNull(parseSseEvent("error", text))
    }

    @Test fun omittedSessionModePreservesResumeModeAndExplicitModeStillWins() {
        val missing = parseSseEvent("session", "{}") as ChatStreamEvent.Session
        for (mode in listOf("swipe", "edit_last")) {
            val state = StreamingLiveState(mode = mode, targetMsgId = "target")
            val resumed = StreamCursorReducer.reduce(state, missing)
            assertEquals(mode, resumed.mode)
            assertEquals("target", resumed.targetMsgId)
            val explicit = requireNotNull(parseSseEvent("session", """{"mode":"normal"}"""))
            assertEquals("normal", StreamCursorReducer.reduce(state, explicit).mode)
        }
        assertEquals("normal", StreamCursorReducer.reduce(StreamingLiveState(mode = ""), missing).mode)
    }

    @Test fun connectedPreservesRevisionAndActiveStreams() {
        assertEquals(GatewayBusEvent.Connected("r1", listOf("a", "b")),
            parseBusEvent("connected", """{"rev":"r1","activeStreams":["a",null,"b"],"future":true}"""))
    }

    @Test fun chatStartedPreservesIdentityFields() {
        assertEquals(GatewayBusEvent.ChatStarted("p", "剧场", "女主", "s"),
            parseBusEvent("chat_started",
                """{"projectId":"p","projectName":"剧场","heroineName":"女主","sessionId":"s"}"""))
    }

    @Test fun chatDonePreservesPreviewAndLongDuration() {
        assertEquals(GatewayBusEvent.ChatDone("p", "剧场", "女主", "s", "m", "结尾", 2147483648L),
            parseBusEvent("chat_done",
                """{"projectId":"p","projectName":"剧场","heroineName":"女主","sessionId":"s","msgId":"m","preview":"结尾","durationMs":2147483648}"""))
    }

    @Test fun chatCancelledPreservesIdentity() {
        assertEquals(GatewayBusEvent.ChatCancelled("p", "s"),
            parseBusEvent("chat_cancelled", """{"projectId":"p","sessionId":"s"}"""))
    }

    @Test fun chatErrorPreservesServerMessageIncludingBlank() {
        assertEquals(GatewayBusEvent.ChatError("p", "s", "失败"),
            parseBusEvent("chat_error", """{"projectId":"p","sessionId":"s","error":"失败"}"""))
        assertEquals(GatewayBusEvent.ChatError("", "", ""),
            parseBusEvent("chat_error", """{"error":""}"""))
        assertEquals(GatewayBusEvent.ChatError("", "", " "),
            parseBusEvent("chat_error", """{"error":" "}"""))
        assertEquals(GatewayBusEvent.ChatError("", "", "续写失败"),
            parseBusEvent("chat_error", """{"error":null}"""))
    }

    @Test fun macStatusDecodesCaffeinate() {
        assertEquals(GatewayBusEvent.MacStatus(CaffeinateStatus(true, 120)),
            parseBusEvent("mac_status", """{"caffeinate":{"active":true,"remainingSec":120,"future":true}}"""))
    }

    @Test fun heartbeatPreservesActiveCount() {
        assertEquals(GatewayBusEvent.Heartbeat(3), parseBusEvent("heartbeat", """{"activeCount":3}"""))
    }

    @Test fun busDefaultsMatchLegacyDispatch() {
        val defaults = mapOf(
            "connected" to GatewayBusEvent.Connected("", emptyList()),
            "chat_started" to GatewayBusEvent.ChatStarted("", "", "", ""),
            "chat_done" to GatewayBusEvent.ChatDone("", "", "", "", "", "", 0L),
            "chat_cancelled" to GatewayBusEvent.ChatCancelled("", ""),
            "chat_error" to GatewayBusEvent.ChatError("", "", "续写失败"),
            "heartbeat" to GatewayBusEvent.Heartbeat(0),
        )
        for ((name, expected) in defaults) assertEquals(name, expected, parseBusEvent(name, "{}"))
        assertNull(parseBusEvent("mac_status", "{}"))
        assertEquals(GatewayBusEvent.MacStatus(CaffeinateStatus()), parseBusEvent("mac_status", """{"caffeinate":{}}"""))
        assertEquals(GatewayBusEvent.Connected("", emptyList()),
            parseBusEvent("connected", """{"rev":null}"""))
        assertNull(parseBusEvent("connected", """{"activeStreams":null}"""))
        assertEquals(GatewayBusEvent.Heartbeat(0), parseBusEvent("heartbeat", """{"activeCount":"bad"}"""))
        assertEquals(GatewayBusEvent.ChatDone("", "", "", "", "", "", 0L),
            parseBusEvent("chat_done", """{"durationMs":"bad"}"""))
    }

    @Test fun malformedBlankUnknownAndWrongTypesAreIgnored() {
        val events = listOf("connected", "chat_started", "chat_done", "chat_cancelled", "chat_error", "mac_status", "heartbeat")
        for (name in events) {
            for (raw in listOf("", " \r\n", "{bad", "[]", "null", "42", "\"text\"")) {
                assertNull(name + ": " + raw, parseBusEvent(name, raw))
            }
        }
        assertNull(parseBusEvent("unknown", "{}"))
        assertNull(parseBusEvent("connected", """{"activeStreams":{}}"""))
        assertNull(parseBusEvent("chat_started", """{"projectId":[]}"""))
        assertNull(parseBusEvent("mac_status", """{"caffeinate":null}"""))
        assertNull(parseBusEvent("mac_status", """{"caffeinate":[]}"""))
        assertNull(parseBusEvent("mac_status", """{"caffeinate":{"active":{}}}"""))
        assertNull(parseBusEvent("heartbeat", """{"activeCount":{}}"""))
    }

    @Test fun busAcceptsExplicitJsonConfiguration() {
        val json = Json { ignoreUnknownKeys = true; isLenient = true }
        assertEquals(GatewayBusEvent.Heartbeat(2), parseBusEvent("heartbeat", "{activeCount:2}", json))
    }

    @Test fun dataLineLimitResetsEveryPartOfTheFrame() {
        val parser = SseLineParser(maxDataLines = 2)
        parser.accept("event: stale")
        parser.accept("id: 99")
        parser.accept("data: first")
        parser.accept("data: second")
        expectOverflow { parser.accept("data: third") }
        assertNull(parser.finish())
        parser.accept("data: next")
        assertEquals(SseFrame("message", "next"), parser.finish())
        repeat(2) { parser.accept("data:") }
        assertEquals(SseFrame("message", "\n"), parser.finish())
    }

    @Test fun byteLimitIncludesMetadataAndClearsItOnOverflow() {
        val parser = SseLineParser(maxFrameBytes = 24)
        parser.accept("event: old")
        parser.accept("id: 7")
        expectOverflow { parser.accept("data: 雪") }
        assertNull(parser.finish())
        parser.accept("data: ok")
        assertEquals(SseFrame("message", "ok"), parser.finish())
        parser.accept("data: ok")
        assertEquals(SseFrame("message", "ok"), parser.finish())
    }

    @Test fun byteLimitCountsUtf8AndAllowsExactBoundary() {
        val parser = SseLineParser(maxFrameBytes = 10)
        parser.accept("data: 雪") // Six ASCII bytes, three UTF-8 bytes, one line separator.
        assertEquals(SseFrame("message", "雪"), parser.finish())
        expectOverflow { parser.accept("data: 雪雪") }
        parser.accept("data: a")
        assertEquals(SseFrame("message", "a"), parser.accept(""))
    }

    @Test fun repeatedMetadataCannotBypassTheByteLimit() {
        val parser = SseLineParser(maxFrameBytes = 20)
        parser.accept("event: old")
        expectOverflow { parser.accept("event: new") }
        parser.accept("data: ok")
        assertEquals(SseFrame("message", "ok"), parser.finish())
    }

    @Test fun readerHandlesCrlfMultilineCommentsAndEofTail() = runBlocking {
        val source = Buffer().writeUtf8(
            ": keepalive\r\nevent: delta\r\nid: 9\r\ndata: {\"text\":\r\n" +
                ": keepalive\r\ndata: \"雪\"}\r\n\r\nevent: done\r\ndata: {}")
        val frames = mutableListOf<SseFrame>()
        assertFalse(source.readSseFrames {
            yield() // The callback may suspend.
            frames += it
            false
        })
        assertEquals(listOf(SseFrame("delta", "{\"text\":\n\"雪\"}", "9"), SseFrame("done", "{}")), frames)
        assertEquals(ChatStreamEvent.Delta("雪", 9),
            parseSseEvent(frames[0].event, frames[0].data, id = frames[0].id))
    }

    @Test fun readerStopsAtTerminalWithoutConsumingSubsequentBuffer() = runBlocking {
        val remaining = "event: delta\ndata: {\"text\":\"late\"}\n\n"
        val source = Buffer().writeUtf8("event: done\ndata: {}\n\n" + remaining)
        var callbacks = 0
        assertTrue(source.readSseFrames {
            callbacks++
            parseSseEvent(it.event, it.data) is ChatStreamEvent.Done
        })
        assertEquals(1, callbacks)
        assertEquals(remaining, source.readUtf8())
    }

    @Test fun eofTerminalReturnsTrueAndFlushesOnlyOnce() = runBlocking {
        val source = Buffer().writeUtf8("event: cancelled\ndata: {}")
        val parser = SseLineParser()
        var callbacks = 0
        assertTrue(source.readSseFrames(parser) {
            callbacks++
            parseSseEvent(it.event, it.data) is ChatStreamEvent.Cancelled
        })
        assertFalse(source.readSseFrames(parser) { callbacks++; false })
        assertEquals(1, callbacks)
        assertNull(parser.finish())
    }

    @Test fun emptyOrCommentOnlyStreamsDoNotDispatch() = runBlocking {
        for (wire in listOf("", ": keepalive\r\n\r\n", "event: orphan\r\nid: 3")) {
            assertFalse(Buffer().writeUtf8(wire).readSseFrames {
                fail("Unexpected frame")
                false
            })
        }
    }

    @Test fun readerPropagatesIoFailureWithoutFlushingPartialFrame() = runBlocking {
        val failure = IOException("read failed")
        val parser = SseLineParser()
        parser.accept("data: partial")
        val source = object : Source {
            override fun read(sink: Buffer, byteCount: Long): Long = throw failure
            override fun timeout(): Timeout = Timeout.NONE
            override fun close() = Unit
        }.buffer()
        try {
            source.readSseFrames(parser) { fail("Unexpected flush"); false }
            fail("Expected IOException")
        } catch (actual: IOException) {
            assertSame(failure, actual)
        }
    }

    @Test fun chatAndBusDecodersShareIdenticalFramingForCrlfMultilineAndTail() = runBlocking {
        // Exercise the same reader/decoder combinations used by streamChat and observeEvents.
        val wire = ": keepalive\r\nevent: delta\r\nid: 4\r\ndata: {\"text\":\r\n" +
            "data: \"雪\"}\r\n\r\nevent: heartbeat\r\ndata: {\"activeCount\":\r\ndata: 2}"
        val chatFrames = mutableListOf<SseFrame>()
        val busFrames = mutableListOf<SseFrame>()
        val chatEvents = mutableListOf<ChatStreamEvent>()
        val busEvents = mutableListOf<GatewayBusEvent>()
        assertFalse(Buffer().writeUtf8(wire).readSseFrames {
            chatFrames += it
            parseSseEvent(it.event, it.data, id = it.id)?.let(chatEvents::add)
            false
        })
        assertFalse(Buffer().writeUtf8(wire).readSseFrames {
            busFrames += it
            parseBusEvent(it.event, it.data)?.let(busEvents::add)
            false
        })
        assertEquals(listOf(SseFrame("delta", "{\"text\":\n\"雪\"}", "4"),
            SseFrame("heartbeat", "{\"activeCount\":\n2}")), chatFrames)
        assertEquals(chatFrames, busFrames)
        assertEquals(listOf(ChatStreamEvent.Delta("雪", 4)), chatEvents)
        assertEquals(listOf(GatewayBusEvent.Heartbeat(2)), busEvents)
    }

    @Test fun cancelledReaderDoesNotReadOrFlushBufferedData() = runBlocking {
        launch {
            val parser = SseLineParser()
            parser.accept("data: pending")
            val source = Buffer().writeUtf8("data: untouched\n\n")
            currentCoroutineContext().cancel()
            assertFalse(source.readSseFrames(parser) { fail("Unexpected dispatch"); false })
            assertEquals("data: untouched\n\n", source.readUtf8())
            assertEquals(SseFrame("message", "pending"), parser.finish())
        }.join()
    }

    @Test fun requestAttemptStartsUnsentAndCanRecordHeaders() {
        val attempt = RequestAttempt()
        assertFalse(attempt.headersStarted.get())
        attempt.headersStarted.set(true)
        assertTrue(attempt.headersStarted.get())
    }

    private fun expectOverflow(block: () -> Unit) {
        try {
            block()
            fail("Expected frame limit IOException")
        } catch (actual: IOException) {
            assertEquals("SSE 事件帧超出安全上限", actual.message)
        }
    }
}
