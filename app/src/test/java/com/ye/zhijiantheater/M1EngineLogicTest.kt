package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.StreamSendOptions
import com.ye.zhijiantheater.data.model.*
import com.ye.zhijiantheater.data.network.ChatStreamEvent
import com.ye.zhijiantheater.data.network.SseLineParser
import com.ye.zhijiantheater.data.network.parseSseEvent
import com.ye.zhijiantheater.ui.NovelModelResolver
import com.ye.zhijiantheater.ui.StreamCursorReducer
import com.ye.zhijiantheater.ui.StreamMessageReducer
import com.ye.zhijiantheater.ui.TurnEditEligibility
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class M1EngineLogicTest {
    private val official = listOf(ModelOption("official-a"), ModelOption("official-b"))
    private val relay = RelayProfile(id = "r1", enabled = true, defaultModel = "upstream")
    private fun session(seq: Int = 1) = ChatStreamEvent.Session("s", "c", "u", "m", "req", taskId = "job", seq = seq)
    private fun snapshot(seq: Int, text: String) = ChatStreamEvent.Snapshot("job", "s", "req", "m", text, "思考中", seq)
    private fun theater(vararg messages: TheaterMessage) = TheaterResponse(activeSource = "app", activeSessionId = "s", messages = messages.toList())

    @Test fun sseFrameIdFallsBackWhenJsonSeqIsMissing() {
        val parser = SseLineParser()
        parser.accept("id: 41\r")
        parser.accept("event: delta")
        parser.accept("data: {\"text\":\"你好\"}")
        val frame = requireNotNull(parser.accept(""))
        assertEquals("41", frame.id)
        assertEquals(ChatStreamEvent.Delta("你好", 41), parseSseEvent(frame.event, frame.data, id = frame.id))
    }

    @Test fun jsonSeqOverridesFrameIdAndInvalidIdsStayLegacyCompatible() {
        assertEquals(ChatStreamEvent.Delta("a", 9), parseSseEvent("delta", """{"text":"a","seq":9}""", id = "8"))
        assertEquals(ChatStreamEvent.Delta("a"), parseSseEvent("delta", """{"text":"a"}""", id = "not-a-number"))
        assertEquals(ChatStreamEvent.Delta("a", 8), parseSseEvent("delta", """{"text":"a","seq":0}""", id = "8"))
    }

    @Test fun frameIdDoesNotLeakToNextFrameAndNullIdsAreIgnored() {
        val parser = SseLineParser()
        parser.accept("id: 3")
        parser.accept("id: bad\u0000id")
        parser.accept("data: {}")
        assertEquals("3", requireNotNull(parser.finish()).id)
        parser.accept("data: {}")
        assertEquals("", requireNotNull(parser.finish()).id)
    }

    @Test fun snapshotParsesTaskTextIdentityAndStatus() {
        val event = parseSseEvent("snapshot", """{"taskId":"job","sessionId":"s","requestId":"req","model":"m","text":"完整缓冲","statusLabel":"思考中","seq":12}""")
        assertEquals(snapshot(12, "完整缓冲"), event)
    }

    @Test fun sessionParsesSwipeTargetAndTaskIdentity() {
        val event = parseSseEvent("session", """{"taskId":"job","sessionId":"s","requestId":"req","seq":2,"mode":"swipe","targetMsgId":"a"}""") as ChatStreamEvent.Session
        assertEquals("job", event.taskId)
        assertEquals("req", event.requestId)
        assertEquals("swipe", event.mode)
        assertEquals("a", event.targetMsgId)
        assertEquals(2, event.seq)
    }

    @Test fun doneParsesVariantsUsageAndEditedPrompt() {
        val event = parseSseEvent("done", """{"seq":19,"mode":"edit_last","activeVariantId":"v2","variantCount":2,"variants":[{"id":"v1","text":"旧正文","model":"old"},{"id":"v2","text":"新正文","model":"new","userText":"改过的发言","usage":{"input_tokens":42}}]}""") as ChatStreamEvent.Done
        assertEquals(19, event.seq)
        assertEquals("edit_last", event.mode)
        assertEquals("v2", event.activeVariantId)
        assertEquals(2, event.variantCount)
        assertEquals(listOf("v1", "v2"), event.variants.map { it.id })
        assertEquals("改过的发言", event.variants.last().userText)
        assertEquals(42, event.variants.last().usage?.input_tokens)
    }

    @Test fun errorParsesRollbackAndAllTerminalFramesCarrySeq() {
        assertEquals(ChatStreamEvent.Error("已回滚", 5, true), parseSseEvent("error", """{"error":"已回滚","rolledBack":true,"seq":5}"""))
        assertEquals(ChatStreamEvent.Cancelled("s", "未完", 6), parseSseEvent("cancelled", """{"sessionId":"s","partialText":"未完","seq":6}"""))
        assertEquals(ChatStreamEvent.Status("thinking", "思考", 4), parseSseEvent("status", """{"stage":"thinking","label":"思考","seq":4}"""))
        assertFalse((parseSseEvent("error", "{}") as ChatStreamEvent.Error).rolledBack)
    }

    @Test fun malformedAndUnknownFramesAreIgnored() {
        for (data in listOf("{broken", "null", "[]", "42")) assertNull(parseSseEvent("snapshot", data))
        assertNull(parseSseEvent("future-event", "{}"))
    }

    @Test fun sessionInitializesCursorAndEveryDeltaPublishesImmediately() {
        val initial = StreamingLiveState(projectId = "p")
        val started = StreamCursorReducer.reduce(initial, session())
        assertEquals("job", started.taskId)
        assertEquals("s", started.sessionId)
        assertTrue(started.active)
        val first = StreamCursorReducer.reduce(started, ChatStreamEvent.Delta("你", 2))
        val second = StreamCursorReducer.reduce(first, ChatStreamEvent.Delta("好", 3))
        assertEquals("你", first.text)
        assertEquals("你好", second.text)
        assertEquals(3, second.lastSeq)
    }

    @Test fun duplicateAndOlderDeltasAndStatusesCannotRegressCursor() {
        val state = StreamingLiveState(active = true, lastSeq = 8, text = "原文", status = "新状态")
        for (event in listOf(ChatStreamEvent.Delta("重复", 8), ChatStreamEvent.Delta("旧", 7),
            ChatStreamEvent.Status("", "旧状态", 7), session(6), ChatStreamEvent.Error("旧错误", 8))) {
            assertSame(state, StreamCursorReducer.reduce(state, event))
        }
    }

    @Test fun sameSeqSnapshotReplacesRatherThanAppendsAndOlderSnapshotsAreIgnored() {
        val state = StreamingLiveState(active = true, taskId = "job", lastSeq = 8, text = "旧缓冲")
        val replaced = StreamCursorReducer.reduce(state, snapshot(8, "权威缓冲"))
        assertEquals("权威缓冲", replaced.text)
        assertEquals("思考中", replaced.status)
        assertSame(replaced, StreamCursorReducer.reduce(replaced, snapshot(7, "过期")))
        val advanced = StreamCursorReducer.reduce(replaced, snapshot(10, "新快照"))
        assertEquals(10, advanced.lastSeq)
        assertEquals("新快照尾", StreamCursorReducer.reduce(advanced, ChatStreamEvent.Delta("尾", 11)).text)
    }

    @Test fun legacyUnsequencedDeltasRemainSupportedWithoutLoweringCursor() {
        val state = StreamingLiveState(lastSeq = 9, text = "a")
        val next = StreamCursorReducer.reduce(state, ChatStreamEvent.Delta("b"))
        assertEquals("ab", next.text)
        assertEquals(9, next.lastSeq)
    }

    @Test fun terminalFramesStopActivityAndPreservePartialText() {
        val state = StreamingLiveState(active = true, lastSeq = 2, text = "缓存", isResuming = true)
        val done = StreamCursorReducer.reduce(state, ChatStreamEvent.Done("s", "", "a", "正文", "m", 0, null, seq = 3))
        assertFalse(done.active)
        assertFalse(done.isResuming)
        assertEquals("正文", done.text)
        assertEquals("缓存", StreamCursorReducer.reduce(state, ChatStreamEvent.Cancelled("s", "", 3)).text)
        val error = StreamCursorReducer.reduce(state, ChatStreamEvent.Error("错误", 3, true))
        assertFalse(error.active)
        assertEquals("错误", error.status)
    }

    @Test fun swipeMetadataSurvivesSnapshotAndDeltas() {
        val start = StreamCursorReducer.reduce(StreamingLiveState(), session().copy(mode = "swipe", targetMsgId = "a"))
        val resumed = StreamCursorReducer.reduce(start, snapshot(2, "版本二"))
        assertEquals("swipe", resumed.mode)
        assertEquals("a", resumed.targetMsgId)
        assertEquals("job", resumed.taskId)
    }

    @Test fun novelBindingTakesPriorityOverSessionAndGlobalModel() {
        assertEquals("official-b", NovelModelResolver.resolve("official-b", "official-a", "official-a", official, listOf(relay)))
        assertEquals("relay:r1:provider:model", NovelModelResolver.resolve("relay:r1:provider:model", "official-a", "official-b", official, listOf(relay)))
    }

    @Test fun deletedRelayFallsBackToSessionThenGlobalThenAvailable() {
        assertEquals("official-b", NovelModelResolver.resolve("relay:deleted:m", "official-b", "official-a", official, listOf(relay)))
        assertEquals("official-a", NovelModelResolver.resolve("relay:deleted:m", "unknown", "official-a", official, listOf(relay)))
        assertEquals("official-a", NovelModelResolver.resolve("unknown", "unknown", "unknown", official, emptyList()))
    }

    @Test fun disabledRelayAndMalformedRelayIdsAreRejected() {
        assertEquals("official-b", NovelModelResolver.resolve("relay:r1:m", "official-b", "official-a", official, listOf(relay.copy(enabled = false))))
        for (model in listOf("relay:r1", "relay:r1:", "relay::m", "", "missing"))
            assertFalse(model, NovelModelResolver.isValid(model, official, listOf(relay)))
    }

    @Test fun emptyModelCatalogueStillHasSafeFallback() {
        assertEquals(if (BuildConfig.ALLOW_MAC_GATEWAY) "gemini-4-neon-medium" else "", NovelModelResolver.resolve("bad", "bad", "bad", emptyList(), emptyList()))
        assertEquals("relay:r1:upstream", NovelModelResolver.resolve("", "", "", emptyList(), listOf(relay)))
    }

    @Test fun lastAssistantSkipsOocAndDesktopIsIneligible() {
        val story = TheaterMessage("a", "assistant", "剧情")
        val th = theater(story, TheaterMessage("ooc", "assistant", "提示", isOoc = true),
            TheaterMessage("legacy-ooc", "assistant", "((存档成功))"))
        assertEquals(story, TurnEditEligibility.lastAssistant(th))
        assertNull(TurnEditEligibility.lastAssistant(th.copy(activeSource = "desktop")))
        assertNull(TurnEditEligibility.lastAssistant(th.copy(activeSessionId = "")))
        assertNull(TurnEditEligibility.lastAssistant(theater(TheaterMessage("u", "user", "发言"))))
    }

    @Test fun editEligibilityOnlyAcceptsLastStoryUserInAppSession() {
        val first = TheaterMessage("u1", "user", "第一句")
        val last = TheaterMessage("u2", "user", "第二句")
        val th = theater(first, TheaterMessage("a", "assistant", "剧情"), last,
            TheaterMessage("ooc", "user", "((存档))"))
        assertTrue(TurnEditEligibility.canEditLastUser(th, last))
        assertFalse(TurnEditEligibility.canEditLastUser(th, first))
        assertFalse(TurnEditEligibility.canEditLastUser(th, th.messages.last()))
        assertFalse(TurnEditEligibility.canEditLastUser(th.copy(activeSource = "desktop"), last))
        assertFalse(TurnEditEligibility.canEditLastUser(null, last))
        assertFalse(TurnEditEligibility.canEditLastUser(th, last.copy(id = "stale")))
    }

    @Test fun cursorAndRetryOptionsRoundTripIncludingModeAndTargets() {
        val cursor = ActiveStreamCursor("p", "s", "task", "req", 123, "edit_last", "u1", 999)
        assertEquals(cursor, Json.decodeFromString(ActiveStreamCursor.serializer(), Json.encodeToString(ActiveStreamCursor.serializer(), cursor)))
        val options = StreamSendOptions("edit_last", targetUserMsgId = "u1", model = "relay:r1:m")
        assertEquals(options, Json.decodeFromString(StreamSendOptions.serializer(), Json.encodeToString(StreamSendOptions.serializer(), options)))
    }
    @Test fun swipeDoneUpdatesExistingMessageAndVariantsWithoutAddingATurn() {
        val original = theater(TheaterMessage("u", "user", "发言"), TheaterMessage("a", text = "旧正文", turnId = "turn"))
        val variants = listOf(MessageVariant("v2", "新正文", "new-model"))
        val done = ChatStreamEvent.Done("s", "", "a", "新正文", "new-model", 0, null,
            mode = "swipe", activeVariantId = "v2", variantCount = 2, variants = variants)
        val next = StreamMessageReducer.apply(original, done, done.text, "fallback", "swipe", "a", "req")
        assertEquals(2, next.messages.size)
        assertEquals(original.messages.first(), next.messages.first())
        assertEquals("a", next.messages.last().id)
        assertEquals("turn", next.messages.last().turnId)
        assertEquals("新正文", next.messages.last().text)
        assertEquals("new-model", next.messages.last().model)
        assertEquals(variants, next.messages.last().variants)
        assertEquals("v2", next.messages.last().activeVariantId)
    }

    @Test fun resumedSwipeUsesServerModeEvenWithoutLocalCursor() {
        val original = theater(TheaterMessage("u", "user", "发言"), TheaterMessage("a", text = "旧正文"))
        val done = ChatStreamEvent.Done("s", "", "a", "重写", "m", 0, null, mode = "swipe")
        val next = StreamMessageReducer.apply(original, done, done.text, "m", "normal", "", "req")
        assertEquals(2, next.messages.size)
        assertEquals("重写", next.messages.last().text)
    }

    @Test fun editDoneUpdatesPairedUserAndAssistantAtomically() {
        val original = theater(TheaterMessage("u", "user", "旧发言"), TheaterMessage("a", text = "旧回答"))
        val done = ChatStreamEvent.Done("s", "", "a", "新回答", "m", 0, null, mode = "edit_last",
            activeVariantId = "v2", variants = listOf(MessageVariant("v2", userText = "新发言")))
        val next = StreamMessageReducer.apply(original, done, done.text, "m", "edit_last", "u", "req")
        assertEquals(listOf("新发言", "新回答"), next.messages.map { it.text })
        assertEquals(listOf("u", "a"), next.messages.map { it.id })
    }

    @Test fun replayedNormalDoneDoesNotDuplicateExistingAssistant() {
        val original = theater(TheaterMessage("u", "user", "发言"), TheaterMessage("a", text = "正文"))
        val done = ChatStreamEvent.Done("s", "", "a", "正文", "m", 0, null)
        val next = StreamMessageReducer.apply(original, done, done.text, "m", "normal", "", "req")
        assertEquals(2, next.messages.size)
        assertFalse(next.isGenerating)
        assertEquals("", next.activeTaskId)
    }

}
