package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.model.HighlightItem
import com.ye.zhijiantheater.data.model.ProjectMeta
import com.ye.zhijiantheater.data.model.SendReceipt
import com.ye.zhijiantheater.data.model.SendReceiptStatus
import com.ye.zhijiantheater.data.model.StreamingLiveState
import com.ye.zhijiantheater.data.model.TheaterResponse
import com.ye.zhijiantheater.data.network.ChatStreamEvent
import com.ye.zhijiantheater.data.network.SseFrameLimitException
import com.ye.zhijiantheater.ui.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class Phase2StateSliceTest {
    @Test fun frameLimitFailureNeverRetriesOrResolvesConnection() = runTest {
        var posts = 0
        var resumes = 0
        var resolutions = 0
        val failure = SseFrameLimitException("too large")
        val stream = StreamingCoordinator({}, {}, { null }, { _, _, _, _ ->
            resumes++; flow { throw failure }
        }, { resolutions++ })
        val startedAt = testScheduler.currentTime
        try {
            stream.collect("p", "s", "r", flow {
                posts++
                emit(ChatStreamEvent.Session("s", "", "", "m", taskId = "task"))
                throw failure
            }) {}
            fail("Expected limit failure")
        } catch (actual: SseFrameLimitException) { assertSame(failure, actual) }
        assertEquals(1, posts)
        assertEquals(0, resumes)
        assertEquals(0, resolutions)
        assertEquals(startedAt, testScheduler.currentTime)
        assertFalse(stream.liveState.value.active)
    }

    @Test fun repeatedExternalTextAlwaysPublishesANewerComposerVersion() = runTest {
        val sync = MutableStateFlow(ComposerSyncSignal())
        val applied = mutableListOf<ComposerSyncSignal>()
        var fieldText = "draft"
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            var lastAppliedVersion = sync.value.version
            sync.collect { signal ->
                if (signal.version > lastAppliedVersion) {
                    lastAppliedVersion = signal.version
                    fieldText = signal.text
                    applied += signal
                }
            }
        }
        sync.syncComposerText("")
        assertEquals("", fieldText)
        fieldText = "typed again"
        sync.syncComposerText("")
        assertEquals("", fieldText)
        sync.syncComposerText("same")
        fieldText = "" // User deletes and retypes without publishing an external signal.
        fieldText = "same"
        sync.syncComposerText("")
        assertEquals("", fieldText)
        assertEquals(listOf(1L, 2L, 3L, 4L), applied.map { it.version })
        assertEquals(listOf("", "", "same", ""), applied.map { it.text })
    }

    private fun coordinator(resume: Flow<ChatStreamEvent> = emptyFlow(), onActivityChanged: (ActiveStreamMeta) -> Unit = {}) = StreamingCoordinator(
        saveCursor = {}, clearSavedCursor = {}, readCursor = { null },
        resumeStream = { _, _, _, _ -> resume }, resolveConnection = {}, onActivityChanged = onActivityChanged,
    )

    private fun done() = ChatStreamEvent.Done("s", "", "m", "结尾", "model", 1L, null)

    @Test fun asyncVariantsExposeLoadingDataAndError() {
        val idle: Async<String> = Async.Idle
        assertFalse(idle.isLoading)
        assertNull(idle.dataOrNull)
        assertNull(idle.errorOrNull)
        val loading: Async<String> = Async.Loading("旧值")
        assertTrue(loading.isLoading)
        assertEquals("旧值", loading.dataOrNull)
        assertNull(loading.errorOrNull)
        val success: Async<String> = Async.Success("新值")
        assertFalse(success.isLoading)
        assertEquals("新值", success.dataOrNull)
        assertNull(success.errorOrNull)
        val error: Async<String> = Async.Error("失败", "缓存")
        assertFalse(error.isLoading)
        assertEquals("缓存", error.dataOrNull)
        assertEquals("失败", error.errorOrNull)
        assertNull(Async.Loading<String>().dataOrNull)
        assertNull(Async.Error<String>("失败").dataOrNull)
    }

    @Test fun asyncTransitionsKeepOrDiscardPreviousDataForEveryVariant() {
        val variants: List<Async<String>> = listOf(Async.Idle, Async.Loading("loading"),
            Async.Success("success"), Async.Error("old error", "error"))
        for (state in variants) {
            val loading = state.toLoading()
            assertTrue(loading.isLoading)
            assertEquals(state.dataOrNull, loading.dataOrNull)
            assertNull(loading.errorOrNull)
            assertNull(state.toLoading(keepPrevious = false).dataOrNull)
            val error = state.toError("new error")
            assertFalse(error.isLoading)
            assertEquals("new error", error.errorOrNull)
            assertEquals(state.dataOrNull, error.dataOrNull)
            assertNull(state.toError("discard", keepPrevious = false).dataOrNull)
            val retry = error.toLoading()
            assertTrue(retry.isLoading)
            assertEquals(state.dataOrNull, retry.dataOrNull)
            val recovered: Async<String> = Async.Success("recovered")
            assertEquals("recovered", recovered.dataOrNull)
            assertNull(recovered.errorOrNull)
        }
    }

    @Test fun sheetParametersTravelWithTheirSheetAndDisappearOnClose() {
        assertEquals(ModelsTab.OFFICIAL, SheetState.Models().initialTab)
        assertNull(SheetState.Models().retryRequestId)
        assertEquals("", SheetState.SceneStudio().targetMsgId)
        assertEquals(TreasuryTab.HIGHLIGHTS, SheetState.Treasury().initialTab)
        val models = SheetState.Models(ModelsTab.RELAY, "retry")
        assertEquals(ModelsTab.RELAY, models.initialTab)
        assertEquals("retry", models.retryRequestId)
        assertEquals("message", SheetState.SceneStudio("message").targetMsgId)
        assertEquals(TreasuryTab.COLOPHONS, SheetState.Treasury(TreasuryTab.COLOPHONS).initialTab)
        val open = TheaterUiState(reader = ReaderState(sheet = models))
        val closed = open.copy(reader = open.reader.copy(sheet = SheetState.None))
        assertSame(SheetState.None, closed.reader.sheet)
        val reopened = closed.copy(reader = closed.reader.copy(sheet = SheetState.Models()))
        assertNull((reopened.reader.sheet as SheetState.Models).retryRequestId)
        for (sheet in listOf(SheetState.SceneStudio("message"), SheetState.Treasury(TreasuryTab.SCENES))) {
            assertSame(SheetState.None, ReaderState(sheet = sheet).copy(sheet = SheetState.None).sheet)
        }
    }

    @Test fun errorsPreferActionThenTestAndGenerationThenImageRelay() {
        val relay = RelayState(actionError = "action", testState = Async.Error("test"))
        assertEquals("action", relay.effectiveError)
        assertEquals("test", relay.copy(actionError = null).effectiveError)
        assertNull(RelayState().effectiveError)
        val director = DirectorState(sceneState = Async.Error("scene"), imageRelayState = Async.Error("image"))
        assertEquals("scene", director.sceneError)
        assertEquals("image", director.copy(sceneState = Async.Idle).sceneError)
        assertNull(DirectorState().sceneError)
    }

    @Test fun globalStateAndItsSlicesPhysicallyExcludeHighFrequencyFields() {
        val forbidden = setOf("streamingText", "streamingStatus", "composerText", "activeSheet",
            "modelsSheetInitialTab", "treasuryInitialTab", "retryChannelRequestId", "sceneTargetMsgId")
        for (type in listOf(TheaterUiState::class.java, ConnectionState::class.java, RelayState::class.java,
            SessionState::class.java, ReaderState::class.java, DirectorState::class.java)) {
            assertTrue(type.name, type.declaredFields.none { it.name in forbidden })
            assertTrue(type.name, type.methods.none { method -> forbidden.any { method.name == "get" + it.replaceFirstChar { ch -> ch.uppercaseChar() } } })
        }
        val rootFields = TheaterUiState::class.java.declaredFields.map { it.name }.toSet()
        assertTrue(rootFields.containsAll(setOf("connection", "relay", "session", "reader", "director")))
    }

    @Test fun highFrequencyDraftAndLiveUpdatesDoNotEmitGlobalOrDerivedState() = runTest {
        val receipt = SendReceipt("r", "p", "s", "local", "草稿", SendReceiptStatus.SENDING)
        val root = MutableStateFlow(TheaterUiState(session = SessionState(
            theater = TheaterResponse(project = ProjectMeta(id = "p"), activeSessionId = "s",
                highlights = listOf(HighlightItem(msgId = "m"))), pendingReceipts = mapOf("r" to receipt))))
        val composerTextFlow = MutableStateFlow("")
        val stream = coordinator(onActivityChanged = { meta ->
            root.update { it.copy(session = it.session.copy(activeStream = meta)) }
        })
        val highlights = TheaterUiDerivedLogic.highlightedMsgIdsFlow(root, backgroundScope)
        val receipts = TheaterUiDerivedLogic.visibleSessionReceiptsFlow(root, backgroundScope)
        val rootEmissions = mutableListOf<TheaterUiState>()
        val highlightEmissions = mutableListOf<Set<String>>()
        val receiptEmissions = mutableListOf<List<SendReceipt>>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { root.collect { rootEmissions += it } }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { highlights.collect { highlightEmissions += it } }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { receipts.collect { receiptEmissions += it } }
        runCurrent()
        stream.prepare("p", "s", "构思")
        val original = root.value
        val originalIds = highlights.value
        val originalReceipts = receipts.value
        stream.collect("p", "s", "r", flow {
            repeat(500) {
                composerTextFlow.value = "中文草稿 $it"
                stream.updateStatus("进度 $it")
                emit(ChatStreamEvent.Delta("字"))
                runCurrent()
                assertSame(original, root.value)
            }
            emit(done())
        }) {}
        assertEquals("中文草稿 499", composerTextFlow.value)
        assertEquals("结尾", stream.liveState.value.text)
        assertEquals(original.copy(session = original.session.copy(activeStream = ActiveStreamMeta(false, "p", "s"))), root.value)
        assertSame(originalIds, highlights.value)
        assertSame(originalReceipts, receipts.value)
        assertEquals(3, rootEmissions.size)
        assertEquals(1, highlightEmissions.size)
        assertEquals(1, receiptEmissions.size)
    }

    @Test fun prepareStartsFreshAndUpdateStatusDoesNotChangeActive() = runTest {
        val stream = coordinator()
        stream.updateStatus("未开始")
        assertFalse(stream.liveState.value.active)
        stream.prepare("p", "s", "构思")
        assertEquals(StreamingLiveState(active = true, projectId = "p", sessionId = "s", status = "构思"), stream.liveState.value)
        stream.collect("p", "s", "r", flowOf(ChatStreamEvent.Delta("旧正文"), done())) {}
        stream.prepare("new", "new-session")
        assertEquals("", stream.liveState.value.text)
        assertEquals("", stream.liveState.value.status)
        stream.updateStatus("继续")
        assertTrue(stream.liveState.value.active)
        stream.reset()
        assertEquals(StreamingLiveState(), stream.liveState.value)
        stream.updateStatus("完成")
        assertFalse(stream.liveState.value.active)
    }

    @Test fun initialStatusIsVisibleBeforeFirstEventAndDoneNormallyDeactivates() = runTest {
        val stream = coordinator()
        for (status in listOf("正在构思…", "1/3 正在存档…")) {
            stream.collect("p", "s", "r", flow {
                assertTrue(stream.liveState.value.active)
                assertEquals(status, stream.liveState.value.status)
                emit(done())
            }, initialStatus = status) {}
            assertFalse(stream.liveState.value.active)
        }
    }

    @Test fun retainedResumeBufferAndStatusWinOverInitialStatus() = runTest {
        lateinit var stream: StreamingCoordinator
        stream = coordinator(flow {
            assertEquals("已有正文", stream.liveState.value.text)
            assertEquals("保留进度", stream.liveState.value.status)
            emit(done())
        })
        try {
            stream.collect("p", "s", "r", flow {
                emit(ChatStreamEvent.Session("s", "", "", "model", taskId = "task"))
                emit(ChatStreamEvent.Delta("已有正文"))
                emit(ChatStreamEvent.Status("stage", "保留进度"))
                throw IllegalStateException("断开")
            }) {}
            fail("Expected failure")
        } catch (_: IllegalStateException) { }
        stream.collect("p", "s", "r", emptyFlow(), taskId = "task", initialStatus = "不覆盖") {}
    }

    @Test fun archiveRemainsActiveAcrossDoneAndLaterProgressUntilReset() = runTest {
        val stream = coordinator()
        stream.collect("p", "s", "r", flowOf(done()), initialStatus = "1/3 正在存档…",
            keepActiveOnComplete = true) { assertTrue(stream.liveState.value.active) }
        for (status in listOf("2/3 正在归档旧章节…", "3/3 正在开启空白新局…")) {
            stream.updateStatus(status)
            assertTrue(stream.liveState.value.active)
            assertEquals(status, stream.liveState.value.status)
        }
        stream.reset()
        assertEquals(StreamingLiveState(), stream.liveState.value)
    }

    @Test fun errorCancelledAndThrownFailureDeactivateEvenWhenKeepingActive() = runTest {
        val stream = coordinator()
        for (event in listOf(ChatStreamEvent.Error("失败"), ChatStreamEvent.Cancelled("s", "部分"))) {
            stream.collect("p", "s", "r", flowOf(event), keepActiveOnComplete = true) {}
            assertFalse(stream.liveState.value.active)
        }
        for (failure in listOf(IllegalStateException("失败"), CancellationException("取消"))) {
            try {
                stream.collect("p", "s", "r", flow { throw failure }, keepActiveOnComplete = true) {}
                fail("Expected failure")
            } catch (actual: Exception) { assertSame(failure, actual) }
            assertFalse(stream.liveState.value.active)
        }
        try {
            stream.collect("p", "s", "r", flowOf(done()), keepActiveOnComplete = true) { error("回调失败") }
            fail("Expected callback failure")
        } catch (_: IllegalStateException) { }
        assertFalse(stream.liveState.value.active)
    }

    @Test fun cancellingSuspendedCollectionDeactivates() = runTest {
        val stream = coordinator()
        val started = CompletableDeferred<Unit>()
        val job = launch {
            stream.collect("p", "s", "r", flow {
                started.complete(Unit)
                CompletableDeferred<Unit>().await()
            }, keepActiveOnComplete = true) {}
        }
        started.await()
        assertTrue(stream.liveState.value.active)
        job.cancelAndJoin()
        assertFalse(stream.liveState.value.active)
    }
}
