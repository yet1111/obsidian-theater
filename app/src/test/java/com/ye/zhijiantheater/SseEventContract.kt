package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.network.ChatStreamEvent
import com.ye.zhijiantheater.data.network.SseLineParser
import com.ye.zhijiantheater.data.network.parseSseEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

abstract class SseEventContract {
    @Test fun sseFramesAccumulateMultilineDataUntilBlankLine() {
        val parser = SseLineParser()
        assertNull(parser.accept("event: session"))
        assertNull(parser.accept("data: {\"sessionId\":"))
        assertNull(parser.accept("data: \"s1\"}"))
        val frame = requireNotNull(parser.accept(""))
        assertEquals("session", frame.event)
        assertEquals("{\"sessionId\":\n\"s1\"}", frame.data)
        assertEquals("s1", (parseSseEvent(frame.event, frame.data) as ChatStreamEvent.Session).sessionId)
    }

    @Test fun sseHandlesCrlfAndIgnoresKeepaliveComments() {
        val parser = SseLineParser()
        parser.accept("event: delta\r")
        parser.accept(": keepalive\r")
        parser.accept("data: {\"text\":\"雪\"}\r")
        val frame = requireNotNull(parser.accept("\r"))
        assertEquals(ChatStreamEvent.Delta("雪"), parseSseEvent(frame.event, frame.data))
    }

    @Test fun sseEofFlushesExactlyOnceAndResetsEventName() {
        val parser = SseLineParser()
        parser.accept("event: delta")
        parser.accept("data: {\"text\":\"尾段\"}")
        assertEquals("delta", requireNotNull(parser.finish()).event)
        assertNull(parser.finish())
        parser.accept("data: later")
        assertEquals("message", requireNotNull(parser.finish()).event)
    }

    @Test fun sseBlankFrameClearsOrphanedEventField() {
        val parser = SseLineParser()
        parser.accept("event: stale")
        assertNull(parser.accept(""))
        parser.accept("data: next")
        assertEquals("message", requireNotNull(parser.accept("")).event)
    }

    @Test fun sseDataPreservesColonsAndOnlyRemovesOneLeadingSpace() {
        val parser = SseLineParser()
        parser.accept("id: ignored")
        parser.accept("retry: 5000")
        parser.accept("data:  https://example.test:8789")
        assertEquals(" https://example.test:8789", requireNotNull(parser.finish()).data)
    }

    @Test fun sseEmptyDataFieldStillCreatesAFrame() {
        val parser = SseLineParser()
        parser.accept("data:")
        val frame = requireNotNull(parser.finish())
        assertEquals("", frame.data)
        assertEquals("message", frame.event)
        assertNull(parseSseEvent(frame.event, frame.data))
    }

    @Test fun sseLastEventFieldWinsAndUnknownFieldsDoNotAlterData() {
        val parser = SseLineParser()
        parser.accept("event: old")
        parser.accept("event: delta")
        parser.accept("unknown: ignored")
        parser.accept("data: {\"text\":\"新\"}")
        assertEquals("delta", requireNotNull(parser.finish()).event)
    }

    @Test fun sseMalformedJsonAndWrongRootTypesAreSafelyIgnored() {
        for (raw in listOf("", "{bad", "[]", "null", "42", "\"text\"")) {
            assertNull(raw, parseSseEvent("session", raw))
        }
        assertNull(parseSseEvent("unknown", "{}"))
    }

    @Test fun sseSessionCarriesRequestIdentityAndDirectorNoteCount() {
        val event = parseSseEvent("session", """{"sessionId":"s1","cliConvId":"c1","userMsgId":"u1","model":"gemini-4-neon-medium","requestId":"req_12345678","directorNotesCount":12,"futureField":true}""") as ChatStreamEvent.Session
        assertEquals("s1", event.sessionId)
        assertEquals("c1", event.cliConvId)
        assertEquals("u1", event.userMsgId)
        assertEquals("gemini-4-neon-medium", event.model)
        assertEquals("req_12345678", event.requestId)
        assertEquals(12, event.directorNotesCount)
    }

    @Test fun sseLegacySessionDefaultsOptionalReceiptFields() {
        val event = parseSseEvent("session", "{}") as ChatStreamEvent.Session
        assertEquals("", event.requestId)
        assertEquals(0, event.directorNotesCount)
        assertEquals("", event.sessionId)
    }

    @Test fun sseEmptyDeltaIsIgnoredWhileWhitespaceDeltaIsPreserved() {
        assertNull(parseSseEvent("delta", "{}"))
        assertNull(parseSseEvent("delta", """{"text":""}"""))
        assertEquals(ChatStreamEvent.Delta(" \n"), parseSseEvent("delta", """{"text":" \n"}"""))
    }

    @Test fun sseDoneCarriesTerminalTextTimingAndTokenUsage() {
        val event = parseSseEvent("done", """{"sessionId":"s","cliConvId":"c","msgId":"a","text":"完结","model":"m","durationMs":2147483648,"usage":{"input_tokens":80,"output_tokens":30,"total_tokens":110}}""") as ChatStreamEvent.Done
        assertEquals("完结", event.text)
        assertEquals("a", event.msgId)
        assertEquals(2_147_483_648L, event.durationMs)
        assertEquals(80, event.usage?.input_tokens)
        assertEquals(30, event.usage?.output_tokens)
        assertEquals(110, event.usage?.total_tokens)
    }

    @Test fun sseDoneWithMissingUsageAndTimingStillTerminates() {
        val event = parseSseEvent("done", "{}") as ChatStreamEvent.Done
        assertNull(event.usage)
        assertEquals(0L, event.durationMs)
        assertNull(event.archiveUpdated)
        assertNull(event.archiveVersion)
    }

    @Test fun sseDoneCarriesArchiveVerificationFlags() {
        val saved = parseSseEvent("done", """{"sessionId":"s","text":"已存档 v18","archiveUpdated":true,"archiveVersion":18}""") as ChatStreamEvent.Done
        assertEquals(true, saved.archiveUpdated)
        assertEquals(18, saved.archiveVersion)

        val untouched = parseSseEvent("done", """{"sessionId":"s","text":"检测到时间线冲突","archiveUpdated":false,"archiveVersion":17}""") as ChatStreamEvent.Done
        assertEquals(false, untouched.archiveUpdated)
        assertEquals(17, untouched.archiveVersion)
    }

    @Test fun sseCancelledPreservesPartialTextAndSession() {
        assertEquals(ChatStreamEvent.Cancelled("s", "未完的句子"), parseSseEvent("cancelled", """{"sessionId":"s","partialText":"未完的句子"}"""))
    }

    @Test fun sseErrorUsesServerDetailOrReadableFallback() {
        assertEquals(ChatStreamEvent.Error("模型繁忙"), parseSseEvent("error", """{"error":"模型繁忙"}"""))
        assertEquals(ChatStreamEvent.Error("续写失败"), parseSseEvent("error", "{}"))
        assertEquals(ChatStreamEvent.Error("续写失败"), parseSseEvent("error", """{"error":" "}"""))
    }

    @Test fun sseStatusPreservesProgressFields() {
        assertEquals(ChatStreamEvent.Status("thinking", "构思中"), parseSseEvent("status", """{"stage":"thinking","label":"构思中"}"""))
    }
}
