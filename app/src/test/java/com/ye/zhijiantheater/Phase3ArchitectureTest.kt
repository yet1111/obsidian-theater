package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.model.*
import com.ye.zhijiantheater.data.network.ChatStreamEvent
import com.ye.zhijiantheater.ui.*
import com.ye.zhijiantheater.ui.components.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class Phase3ArchitectureTest {
    private fun done() = ChatStreamEvent.Done("s", "", "answer", "完成", "model", 1L, null, true, 7)
    private fun receipt(id: String = "r") = SendReceipt(id, "p", "s", "local_$id", "原消息", SendReceiptStatus.SENDING)
    private fun emptyResume(task: String, session: String, request: String, seq: Int): Flow<ChatStreamEvent> = emptyFlow()
    private fun coordinator(onActivity: (ActiveStreamMeta) -> Unit) = StreamingCoordinator(
        {}, {}, { null }, ::emptyResume, {}, onActivity,
    )

    @Test fun waterlineIsCachedOutsideDataClassIdentityAndRecomputedForCopiedHealth() {
        val health = SessionHealth(hasStory = true, turns = 12, totalContextTokens = 100)
        val original = SessionState(theater = TheaterResponse(health = health))
        val equalBeforeRead = original.copy()
        val hashBeforeRead = original.hashCode()
        val waterline = original.contextWaterline
        assertSame(waterline, original.contextWaterline)
        assertEquals(hashBeforeRead, original.hashCode())
        assertEquals(equalBeforeRead, original)
        assertNotSame(waterline, equalBeforeRead.contextWaterline)
        assertEquals(waterline, equalBeforeRead.contextWaterline)
        val changed = original.copy(theater = requireNotNull(original.theater).copy(health = health.copy(turns = 45)))
        assertEquals("hot", changed.contextWaterline.level)
        assertNotEquals(waterline, changed.contextWaterline)
        assertSame(changed.contextWaterline, changed.contextWaterline)
        val empty = SessionState()
        assertSame(empty.contextWaterline, empty.contextWaterline)
        assertEquals(M2ExperienceLogic.computeWaterline(null), empty.contextWaterline)
    }

    @Test fun reservePrepareAndSessionChangesPublishOnlyDistinctActivityMetadata() = runTest {
        val events = mutableListOf<ActiveStreamMeta>()
        var session = SessionState()
        val stream = coordinator { events += it; session = session.copy(activeStream = it) }
        stream.reserve()
        assertEquals(ActiveStreamMeta(true), session.activeStream)
        stream.reserve()
        stream.prepare("p", "s")
        stream.prepare("p", "s", "构思中")
        stream.updateSessionId("new")
        stream.updateSessionId("new")
        val stableSession = session
        stream.collect("p", "new", "r", flow {
            repeat(500) {
                stream.updateStatus("状态 $it")
                emit(ChatStreamEvent.Status("stage", "状态 $it"))
                emit(ChatStreamEvent.Delta("字"))
                assertSame(stableSession, session)
                assertEquals(3, events.size)
            }
            emit(done())
        }) { event ->
            assertEquals(stream.liveState.value.active, session.isStreaming)
            if (event is ChatStreamEvent.Done) assertFalse(session.isStreaming)
        }
        assertEquals(listOf(ActiveStreamMeta(true), ActiveStreamMeta(true, "p", "s"),
            ActiveStreamMeta(true, "p", "new"), ActiveStreamMeta(false, "p", "new")), events)
        assertEquals("p", session.streamingProjectId)
        assertEquals("new", session.streamingSessionId)
        stream.reset()
        stream.reset()
        assertEquals(ActiveStreamMeta(), events.last())
        assertEquals(5, events.size)
    }

    @Test fun sessionAndSnapshotIdentityChangesReachTheSameSource() = runTest {
        var session = SessionState()
        val stream = coordinator { session = session.copy(activeStream = it) }
        stream.collect("p", "", "r", flowOf(
            ChatStreamEvent.Session("accepted", "", "user", "model"),
            ChatStreamEvent.Snapshot("task", "snapshot", "r", "model", "正文", "", 1),
            done(),
        )) {
            assertEquals(stream.liveState.value.sessionId, session.streamingSessionId)
            assertEquals(stream.liveState.value.active, session.isStreaming)
        }
        assertEquals("snapshot", session.streamingSessionId)
    }

    @Test fun keptCompletionStaysActiveUntilResetWithoutExtraStatusCallbacks() = runTest {
        val events = mutableListOf<ActiveStreamMeta>()
        val stream = coordinator { events += it }
        stream.reserve("p", "s")
        stream.collect("p", "s", "r", flowOf(done()), keepActiveOnComplete = true) {
            assertTrue(stream.liveState.value.active)
            assertTrue(events.last().active)
        }
        stream.updateStatus("2/3 归档")
        stream.updateStatus("3/3 开新局")
        assertTrue(stream.liveState.value.active)
        assertEquals(listOf(ActiveStreamMeta(true, "p", "s")), events)
        stream.reset()
        assertEquals(listOf(ActiveStreamMeta(true, "p", "s"), ActiveStreamMeta()), events)
    }

    @Test fun cancellationErrorAndThrownFailureDeactivateBothStates() = runTest {
        var session = SessionState()
        val stream = coordinator { session = session.copy(activeStream = it) }
        for (event in listOf(ChatStreamEvent.Cancelled("s", "部分"), ChatStreamEvent.Error("失败"))) {
            stream.collect("p", "s", "r", flowOf(event), keepActiveOnComplete = true) {
                assertFalse(stream.liveState.value.active)
                assertFalse(session.isStreaming)
            }
        }
        try {
            stream.collect("p", "s", "r", flow { throw CancellationException("cancel") }) {}
            fail("Expected cancellation")
        } catch (_: CancellationException) { }
        assertFalse(stream.liveState.value.active)
        assertFalse(session.isStreaming)
    }

    @Test fun orchestratorKeepsBothStatesActiveAndSlotLockedThroughArchiveCleanup() = runTest {
        val h = Phase2SendOrchestratorTest.Harness(this)
        h.gateway.source = flowOf(done())
        val reachedCleanup = CompletableDeferred<Unit>()
        val releaseCleanup = CompletableDeferred<Unit>()
        val job = launch {
            h.send.executeStreamTurn(StreamTurnSpec(receipt(), keepActiveOnDone = true)) {
                reachedCleanup.complete(Unit)
                releaseCleanup.await()
            }
        }
        runCurrent()
        assertTrue(reachedCleanup.isCompleted)
        assertTrue(h.streaming.liveState.value.active)
        assertTrue(h.state.value.session.isStreaming)
        assertEquals("r", h.send.currentStreamRequestId)
        assertFalse(h.receipts.control.reserveStream("competing"))
        releaseCleanup.complete(Unit)
        job.join()
        h.assertReleased()
    }

    @Test fun ordinaryCompletionDeactivatesBothStatesBeforeCleanupButHoldsSlot() = runTest {
        val h = Phase2SendOrchestratorTest.Harness(this)
        h.gateway.source = flowOf(done())
        h.send.executeStreamTurn(StreamTurnSpec(receipt())) {
            assertFalse(h.streaming.liveState.value.active)
            assertFalse(h.state.value.session.isStreaming)
            assertEquals("r", h.send.currentStreamRequestId)
            assertFalse(h.receipts.control.reserveStream("competing"))
        }
        h.assertReleased()
    }

    @Test fun retryPanelEffectsCarryRequestAndClearOrCloseRetryState() = runTest {
        val h = Phase2SendOrchestratorTest.Harness(this)
        h.receipts.storeReceipt(receipt())
        h.state.update { it.copy(relay = it.relay.copy(relays = listOf(RelayProfile(id = "relay")))) }
        h.send.openRetryWithChannel("r")
        assertEquals(SheetState.Models(ModelsTab.RELAY, "r"), h.state.value.reader.sheet)
        h.send.cancelRetryWithChannel()
        assertEquals(SheetState.Models(ModelsTab.RELAY), h.state.value.reader.sheet)
        h.send.retryPendingSendWithModel("r", "replacement")
        assertSame(SheetState.None, h.state.value.reader.sheet)
        assertEquals(listOf(TheaterEffect.OpenModelsSheet(true, "r"), TheaterEffect.ClearModelsRetrySheet,
            TheaterEffect.CloseModelsSheet), h.effects.take(3))
        runCurrent()
        h.assertReleased()
    }

    @Test fun sendEmitsOrderedCompletionEffectsWithoutWritingReader() = runTest {
        val h = Phase2SendOrchestratorTest.Harness(this, dispatchEffects = false)
        val reader = ReaderState(showActionDock = true, sheet = SheetState.Treasury(), sheetBackStack = listOf(SheetState.BookMenu))
        h.state.update { it.copy(reader = reader) }
        h.gateway.source = flowOf(done())
        h.send.executeStreamTurn(StreamTurnSpec(receipt()))
        assertEquals(listOf(TheaterEffect.CloseActionDock, TheaterEffect.TriggerLightHaptic,
            TheaterEffect.ShowToast("已同步写入存档（v7）")), h.effects)
        assertSame(reader, h.state.value.reader)
        h.send.openRetryWithChannel("missing")
        assertEquals(3, h.effects.size)
        h.receipts.storeReceipt(receipt("retry"))
        h.send.openRetryWithChannel("retry")
        h.send.cancelRetryWithChannel()
        h.send.saveArchiveAndStartNewSession()
        runCurrent()
        assertTrue(h.effects.contains(TheaterEffect.OpenModelsSheet(false, "retry")))
        assertTrue(h.effects.contains(TheaterEffect.ClearModelsRetrySheet))
        assertTrue(h.effects.contains(TheaterEffect.CloseOverlaysForSeal))
        assertSame(reader, h.state.value.reader)
        assertTrue(h.toasts.isEmpty())
        assertEquals(0, h.haptics)
        h.assertReleased()
    }

    @Test fun sealClosesTransientOverlaysAndCompletesWithHapticAndToast() = runTest {
        val h = Phase2SendOrchestratorTest.Harness(this)
        h.state.update {
            it.copy(
                reader = ReaderState(showActionDock = true, sheet = SheetState.Treasury(), sheetBackStack = listOf(SheetState.BookMenu)),
                session = it.session.copy(showNewSessionDialog = true),
            )
        }
        h.gateway.source = flow { delay(1); emit(done()) }
        h.send.saveArchiveAndStartNewSession()
        runCurrent()
        assertEquals(listOf(TheaterEffect.CloseActionDock, TheaterEffect.CloseOverlaysForSeal), h.effects)
        assertFalse(h.state.value.reader.showActionDock)
        assertTrue(h.state.value.reader.sheetBackStack.isEmpty())
        assertSame(SheetState.None, h.state.value.reader.sheet)
        assertFalse(h.state.value.session.showNewSessionDialog)
        advanceTimeBy(1); runCurrent()
        assertEquals(TheaterEffect.TriggerLightHaptic, h.effects[h.effects.lastIndex - 1])
        assertTrue((h.effects.last() as TheaterEffect.ShowToast).message.startsWith("已封卷存档（v7）"))
        h.assertReleased()
    }

    @Test fun markdownRecognizesAllBlocksAndNormalizesLineEndings() {
        val (blocks, truncated) = parseMarkdownBlocks("# 一\r\n## 二\r### 三\n> 引用\n- 列表\n* 二项\n• 三项\n---\n***\n正文\n换行\n\n尾段")
        assertFalse(truncated)
        assertEquals(listOf(MarkdownBlock.Heading(1, "一"), MarkdownBlock.Heading(2, "二"),
            MarkdownBlock.Heading(3, "三"), MarkdownBlock.Quote("引用"), MarkdownBlock.Bullet("列表"),
            MarkdownBlock.Bullet("二项"), MarkdownBlock.Bullet("三项"), MarkdownBlock.Divider,
            MarkdownBlock.Divider, MarkdownBlock.Paragraph("正文\n换行"), MarkdownBlock.Paragraph("尾段")), blocks)
        assertEquals(emptyList<MarkdownBlock>() to false, parseMarkdownBlocks(" \r\n\n"))
    }

    @Test fun markdownLimitAlsoCoversParagraphFlushBeforeStructuralBlock() {
        val prefix = List(259) { "# 标题 $it" }.joinToString("\n")
        val exact = parseMarkdownBlocks("$prefix\n最后正文\n\n")
        assertEquals(260, exact.first.size)
        assertFalse(exact.second)
        val overflow = parseMarkdownBlocks("$prefix\n最后正文\n> 被截断")
        assertEquals(260, overflow.first.size)
        assertTrue(overflow.second)
        assertEquals(MarkdownBlock.Paragraph("最后正文"), overflow.first.last())
        val many = parseMarkdownBlocks(List(300) { "- 项 $it" }.joinToString("\n"))
        assertEquals(260, many.first.size)
        assertTrue(many.second)
    }

    @Test fun imagePathsEncodeEveryQueryValueAndOnlyAddThumbnailWhenRequested() {
        assertEquals("/__app_api/image?project=p&file=cover.png", TheaterImagePaths.imagePath("p", "cover.png"))
        assertEquals("/__app_api/image?project=p%20%2B%26%3D&file=%E5%9B%BE%20%2B%2F%3F%23%25.png&thumb=1",
            TheaterImagePaths.imagePath("p +&=", "图 +/?#%.png", thumb = true))
        assertEquals("/__app_api/image?project=&file=", TheaterImagePaths.imagePath("", ""))
        assertEquals(if (BuildConfig.ALLOW_MAC_GATEWAY) "gemini-4-neon-medium" else "", ModelDefaults.FALLBACK_MODEL_ID)
        assertEquals(if (BuildConfig.ALLOW_MAC_GATEWAY) "Gemini 4 Neon (Medium)" else "未配置模型", ModelDefaults.FALLBACK_MODEL_LABEL)
        assertEquals(if (BuildConfig.ALLOW_MAC_GATEWAY) "Gemini 4 Neon" else "接入模型", ModelDefaults.FALLBACK_SHORT_LABEL)
    }

    @Test fun sendDuringPostDoneRefreshSlotWindowEmitsBusyToastInsteadOfSilentDrop() = runTest {
        val h = Phase2SendOrchestratorTest.Harness(this)
        assertTrue(h.send.reserveStream("req_busy_slot"))
        h.streaming.reset()
        assertFalse(h.state.value.session.isStreaming)
        assertEquals("req_busy_slot", h.send.currentStreamRequestId)
        h.send.sendMessage("连发一句")
        assertTrue(h.effects.contains(TheaterEffect.ShowToast("当前正在处理上一轮，请稍候")))
        assertTrue(h.gateway.calls.none { it.startsWith("stream:") })
        h.send.resetStream("req_busy_slot")
        h.assertReleased()
    }
}
