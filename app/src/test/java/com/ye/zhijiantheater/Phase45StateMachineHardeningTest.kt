package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.model.*
import com.ye.zhijiantheater.data.network.*
import com.ye.zhijiantheater.ui.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class Phase45StateMachineHardeningTest {
    private fun done() = ChatStreamEvent.Done("s", "", "answer", "终稿", "model", 1, null, true, 7)

    private fun ack() = ChatStreamEvent.Session("s", "", "user", "model", taskId = "task", seq = 1)

    private fun receipt() = SendReceipt("req", "p", "s", "local", "输入", SendReceiptStatus.NEEDS_VERIFICATION)

    @Test fun terminalUsesVisibleIdentityAfterLeavingAndReturning() = runTest {
        for (route in listOf(AppRoute.THEATER, AppRoute.PAIRING)) {
            for (terminal in listOf(done(), ChatStreamEvent.Cancelled("s", "终稿"))) {
                val h = Phase2SendOrchestratorTest.Harness(this)
                h.gateway.source = flow {
                    emit(ack())
                    h.host.navigationId++
                    h.state.update { it.copy(route = AppRoute.BOOKSHELF) }
                    h.state.update { it.copy(route = route) }
                    emit(terminal)
                }
                h.start(false)
                runCurrent()
                val visible = route == AppRoute.THEATER
                assertEquals(visible, h.state.value.session.theater?.messages?.any { it.text == "终稿" })
                assertEquals(if (visible) listOf("s") else emptyList<String>(), h.loaded)
                h.assertReleased()
            }
        }
    }

    @Test fun terminalDiskFailureRetainsReceiptAndVisibleAnswerForReconciliation() = runTest {
        for (step in listOf("notes", "options", "receipts")) {
            val h = Phase2SendOrchestratorTest.Harness(this)
            var failingWrite = step
            val gateway = object : SendGatewayPort by h.gateway {
                override suspend fun deleteSendDirectorNotes(projectId: String, requestId: String) {
                    if (failingWrite == "notes") throw IOException(step)
                    h.gateway.deleteSendDirectorNotes(projectId, requestId)
                }

                override suspend fun deleteSendOptions(projectId: String, requestId: String) {
                    if (failingWrite == "options") throw IOException(step)
                    h.gateway.deleteSendOptions(projectId, requestId)
                }

                override suspend fun savePendingReceipts(projectId: String, list: List<SendReceipt>) {
                    if (failingWrite == "receipts" && list.isEmpty()) throw IOException(step)
                    h.gateway.savePendingReceipts(projectId, list)
                }
            }
            val receipts = ReceiptSyncCoordinator(h.host, gateway, h.streaming)
            val send = SendOrchestrator(h.host, gateway, h.streaming, receipts)
            h.gateway.source = flow {
                emit(ack())
                h.state.update {
                    it.copy(session = it.session.copy(theater = h.theater.copy(isGenerating = true, activeTaskId = "task")))
                }
                emit(done())
            }
            send.sendMessage()
            runCurrent()
            assertEquals("终稿", h.state.value.session.theater?.messages?.last()?.text)
            assertEquals(SendReceiptStatus.NEEDS_VERIFICATION, h.receipt().status)
            assertTrue(h.gateway.disk["p"].orEmpty().any { it.requestId == h.receipt().requestId })
            assertTrue(receipts.receiptNoteVersions.containsKey(h.receipt().requestId))
            assertTrue(h.toasts.any { "本地" in it })
            assertFalse(h.toasts.any { "开新局未完成" in it })
            assertFalse(h.state.value.session.isStreaming)
            assertFalse(h.theater.isGenerating)
            assertEquals("", h.theater.activeTaskId)

            failingWrite = ""
            h.gateway.verify = { RequestStatusResponse(ok = true, requestId = it, status = "completed") }
            advanceTimeBy(2_500)
            runCurrent()
            assertTrue(h.state.value.session.pendingReceipts.isEmpty())
            assertTrue(receipts.receiptNoteVersions.isEmpty())
            assertTrue(receipts.receiptLorePins.isEmpty())
            assertTrue(h.gateway.disk["p"].orEmpty().isEmpty())
            assertEquals(1, h.gateway.calls.count { it.startsWith("stream:") })
        }
    }

    @Test fun doneRendersAndFinishesGenerationBeforeConsumingNote() = runTest {
        for (seal in listOf(false, true)) {
            val h = Phase2SendOrchestratorTest.Harness(this)
            val host = object : TheaterCoordinatorHost by h.host {
                override suspend fun consumeOneShot(receipt: SendReceipt): SendReceipt {
                    assertFalse(h.theater.isGenerating)
                    assertEquals("", h.theater.activeTaskId)
                    assertEquals(!seal, h.theater.messages.any { it.text == "终稿" })
                    throw IOException("便笺写入失败")
                }
            }
            val sync = ReceiptSyncCoordinator(host, h.gateway, h.streaming)
            val send = SendOrchestrator(host, h.gateway, h.streaming, sync)
            h.gateway.source = flow {
                h.state.update {
                    it.copy(session = it.session.copy(theater = h.theater.copy(isGenerating = true, activeTaskId = "task")))
                }
                emit(done())
            }
            if (seal) send.saveArchiveAndStartNewSession() else send.sendMessage()
            runCurrent()
            assertEquals(SendReceiptStatus.NEEDS_VERIFICATION, h.receipt().status)
            assertEquals(seal, h.toasts.any { "存完档再开新局未完成" in it })
            assertFalse(h.gateway.calls.any { it.startsWith("create:") })
        }
    }

    @Test fun variantAndEditLocksAreReleasedByMessageIdentity() = runTest {
        val h = Phase2SendOrchestratorTest.Harness(this)
        val user = TheaterMessage(id = "u", role = "user", text = "原句")
        val answer = TheaterMessage(id = "a", variants = listOf(MessageVariant(id = "v")))
        h.state.update {
            val theater = requireNotNull(it.session.theater).copy(messages = listOf(user, answer))
            it.copy(session = it.session.copy(theater = theater))
        }
        h.send.selectMessageVariant(answer, "v")
        h.host.navigationId++
        runCurrent()
        assertNull(h.state.value.session.swipeBusyMsgId)

        for (event in listOf(ack(), ChatStreamEvent.Snapshot("task", "s", "", "model", "", "", 1))) {
            h.send.startEditLastUserMessage(user)
            h.gateway.source = flow {
                h.host.navigationId++
                emit(event)
                assertNull(h.state.value.session.editingLastUserMsgId)
                emit(done())
            }
            h.start(false)
            runCurrent()
            h.assertReleased()
        }

        val session = h.state.value.session.copy(swipeBusyMsgId = "a", editingLastUserMsgId = "u")
        val opening = h.state.value.copy(session = session).openingProject()
        assertNull(opening.session.swipeBusyMsgId)
        assertNull(opening.session.editingLastUserMsgId)
    }

    @Test fun failedCreationKeepsOldChapterAndRefreshesIt() = runTest {
        val h = Phase2SendOrchestratorTest.Harness(this)
        h.gateway.create = { throw IOException("创建失败") }
        h.gateway.source = flowOf(done())
        h.start(true)
        runCurrent()
        assertFalse(h.gateway.calls.any { it.startsWith("archive:") })
        assertEquals(listOf("s"), h.loaded)
        assertEquals("s", h.host.desiredSessionId)
        assertTrue(h.toasts.any { "存完档再开新局未完成" in it })
    }

    @Test fun blankSessionSwitchRequiresOriginalNavigationProjectAndChapter() = runTest {
        for (change in listOf("none", "navigation", "project", "chapter")) {
            val h = Phase2SendOrchestratorTest.Harness(this)
            val actions = SessionActionsCoordinator(h.host, h.gateway) { "摘要" }
            h.state.update { it.copy(session = it.session.copy(loadedMessageLimit = 160)) }
            h.gateway.create = {
                when (change) {
                    "navigation" -> h.host.navigationId++
                    "project" -> h.host.activeProjectId = "other"
                    "chapter" -> h.state.update {
                        it.copy(session = it.session.copy(theater = h.theater.copy(activeSessionId = "other")))
                    }
                }
                CreateSessionResponse(ok = true, session = UnifiedSession(id = "new", source = "app"))
            }
            h.gateway.onArchive = { throw IOException("归档失败") }
            actions.create(null, true, null)
            runCurrent()
            assertEquals(listOf("create:摘要", "archive:s:true"), h.gateway.calls)
            assertTrue(h.toasts.any { "旧章节可手动归档" in it })
            assertEquals(if (change == "none") 80 else 160, h.state.value.session.loadedMessageLimit)
            assertEquals(if (change == "none") listOf("new") else emptyList<String>(), h.loaded)
            assertEquals(if (change == "none") "new" else "s", h.host.desiredSessionId)
            assertEquals("我的草稿", h.draft.value)
        }
    }

    @Test fun blankCreationFailureRefreshesOnlyVisiblePredecessor() = runTest {
        for (visible in listOf(false, true)) {
            val h = Phase2SendOrchestratorTest.Harness(this)
            val actions = SessionActionsCoordinator(h.host, h.gateway) { "" }
            h.gateway.create = {
                if (!visible) h.state.update { it.copy(route = AppRoute.BOOKSHELF) }
                CreateSessionResponse(ok = false, error = "建局失败")
            }
            actions.create(null, true, null)
            runCurrent()
            assertEquals(listOf("create:"), h.gateway.calls)
            assertEquals(if (visible) listOf("s") else emptyList<String>(), h.loaded)
            assertTrue("建局失败" in h.toasts)
        }
    }

    @Test fun blankSessionReceiptBelongsOnlyToItsOwnProject() = runTest {
        val h = Phase2SendOrchestratorTest.Harness(this)
        val first = receipt().copy(sessionId = "", status = SendReceiptStatus.FAILED_RETRYABLE)
        h.receipts.storeReceipt(first)
        h.receipts.storeReceipt(first.copy(requestId = "other", projectId = "other"))
        h.receipts.storeReceipt(first.copy(requestId = "chapter", sessionId = "another"))
        assertEquals(listOf(first), h.state.value.visibleSessionReceipts)
        assertEquals(listOf(first), TheaterUiDerivedLogic.visibleSessionReceiptsFlow(h.state, backgroundScope).value)
    }

    @Test fun closeFailureAfterDoneDoesNotResume() = runTest {
        var resumes = 0
        val stream = StreamingCoordinator({}, {}, { null }, { _, _, _, _ ->
            resumes++
            flowOf(done())
        }, {})
        val source = flow {
            emit(ack())
            emit(done())
            throw IOException("socket close")
        }
        var completions = 0
        stream.collect("p", "s", "req", source) { if (it is ChatStreamEvent.Done) completions++ }
        assertEquals(1, completions)
        assertEquals(0, resumes)
    }

    @Test fun snapshotsResetBackoffButCannotRenewTotalBudget() = runTest {
        var resumes = 0
        val stream = StreamingCoordinator({}, {}, { null }, { _, _, _, after ->
            flow {
                resumes++
                emit(ChatStreamEvent.Snapshot("task", "s", "req", "model", "续写", "", after + 1))
                if (resumes < 12) throw IOException("断流")
                emit(done())
            }
        }, {})
        try {
            stream.collect("p", "s", "req", flowOf(ack())) {}
            fail("Expected retry budget exhaustion")
        } catch (_: IOException) {
            assertEquals(8, resumes)
        }
    }

    @Test fun automaticVerificationIsSilentAndPollingYieldsToLiveStream() = runTest {
        val h = Phase2SendOrchestratorTest.Harness(this)
        val r = receipt()
        h.receipts.storeReceipt(r)
        h.gateway.verify = { RequestStatusResponse(ok = true, requestId = it, status = "accepted_incomplete") }
        h.receipts.verifyAllNeedsVerification("p")
        runCurrent()
        assertTrue(h.toasts.isEmpty())
        assertTrue(h.receipts.control.reserveStream(r.requestId, "p", "s"))
        advanceTimeBy(95_000)
        runCurrent()
        assertEquals(1, h.gateway.calls.count { it == "verify" })
        assertFalse("已暂停" in h.receipt().errorDetail)
    }

    @Test fun verificationResumesIfTheAttachedStreamIsInterruptedAfterPollerExit() = runTest {
        val h = Phase2SendOrchestratorTest.Harness(this)
        val r = receipt()
        val stream = StreamingCoordinator({}, {}, { null }, { _, _, _, _ ->
            flow { awaitCancellation() }
        }, {}, onActivityChanged = { active ->
            h.state.update { it.copy(session = it.session.copy(activeStream = active)) }
        })
        val sync = ReceiptSyncCoordinator(h.host, h.gateway, stream)
        sync.storeReceipt(r)
        sync.scheduleAutoVerify(r.requestId)
        assertTrue(sync.attachTask("p", "s", "task", r.requestId))
        advanceTimeBy(5_000)
        runCurrent()
        assertFalse("verify" in h.gateway.calls)
        h.gateway.verify = { RequestStatusResponse(ok = true, requestId = it, status = "completed") }
        requireNotNull(sync.control.streamJob).cancelAndJoin()
        advanceTimeBy(2_500)
        runCurrent()
        assertEquals(1, h.gateway.calls.count { it == "verify" })
        assertTrue(h.state.value.session.pendingReceipts.isEmpty())
    }

    @Test fun expiredCursorRefreshesWithoutResumeError() = runTest {
        val h = Phase2SendOrchestratorTest.Harness(this)
        val stream = StreamingCoordinator({}, {}, { null }, { _, _, _, _ ->
            flow { throw StreamJobNotFoundException("过期") }
        }, {})
        val sync = ReceiptSyncCoordinator(h.host, h.gateway, stream)
        assertTrue(sync.attachTask("p", "s", "task"))
        runCurrent()
        assertTrue("refresh" in h.gateway.calls)
        assertTrue(h.toasts.isEmpty())
    }

    @Test fun missingEditedMessageIsRejectedBeforeRecordingMetadata() = runTest {
        val h = Phase2SendOrchestratorTest.Harness(this)
        h.state.update { it.copy(session = it.session.copy(editingLastUserMsgId = "missing")) }
        h.start(false)
        runCurrent()
        assertNull(h.state.value.session.editingLastUserMsgId)
        assertTrue(h.toasts.any { "编辑" in it })
        assertTrue(h.receipts.receiptNoteVersions.isEmpty())
        assertTrue(h.receipts.receiptLorePins.isEmpty())
        assertTrue(h.gateway.calls.isEmpty())
    }

    @Test fun concurrentReadersShareCachedValuesAndTimeParsingKeepsPriority() = runTest {
        val h = Phase2SendOrchestratorTest.Harness(this)
        val state = h.state.value
        val results = List(16) {
            async(Dispatchers.Default) { Triple(state.contextWaterline, state.highlightedMsgIds, state.visibleSessionReceipts) }
        }.awaitAll()
        for (result in results) {
            assertSame(state.contextWaterline, result.first)
            assertSame(state.highlightedMsgIds, result.second)
            assertSame(state.visibleSessionReceipts, result.third)
        }
        assertEquals(StoryTimePeriod.MORNING, M2ExperienceLogic.detectStoryTimePeriod("8点", "夜色"))
    }

    @Test fun duplicateStoreFailureStillSchedulesVerificationWithoutCrashing() = runTest {
        val h = Phase2SendOrchestratorTest.Harness(this)
        h.gateway.source = flow { throw DuplicateChatRequestException("IN_PROGRESS", "s", "", "已受理") }
        h.gateway.verify = { RequestStatusResponse(ok = true, requestId = it, status = "completed") }
        var saveCalls = 0
        h.gateway.onSaveReceipts = {
            saveCalls++
            if (saveCalls >= 2) throw IOException("磁盘满")
        }
        h.send.sendMessage(null)
        runCurrent()
        assertTrue("verify" in h.gateway.calls)
        h.receipts.clearAllAutoVerifyJobs()
    }

    @Test fun editLastClearsEditingStateWhenStreamDropsBeforeAck() = runTest {
        val h = Phase2SendOrchestratorTest.Harness(this)
        h.state.update { cur ->
            val th = requireNotNull(cur.session.theater)
            val msgs = listOf(TheaterMessage(id = "u1", role = "user", text = "原发言")) + th.messages
            cur.copy(session = cur.session.copy(theater = th.copy(messages = msgs), editingLastUserMsgId = "u1"))
        }
        h.gateway.source = flow { throw UnconfirmedSendIOException("头已发") }
        h.send.sendMessage(null)
        runCurrent()
        assertNull(h.state.value.session.editingLastUserMsgId)
        assertEquals(SendReceiptStatus.NEEDS_VERIFICATION, h.receipt().status)
        h.receipts.clearAllAutoVerifyJobs()
    }

    @Test fun retryWithModelReschedulesAutoVerifyWhenStatusProbeFails() = runTest {
        val h = Phase2SendOrchestratorTest.Harness(this)
        val r = receipt()
        h.receipts.storeReceipt(r)
        var probes = 0
        h.gateway.verify = {
            probes++
            if (probes == 1) throw IOException("瞬断")
            RequestStatusResponse(ok = true, requestId = it, status = "completed")
        }
        h.send.retryPendingSendWithModel(r.requestId, "model-b")
        runCurrent()
        assertEquals(1, probes)
        advanceTimeBy(2_500)
        runCurrent()
        assertEquals(2, probes)
        assertTrue(h.state.value.session.pendingReceipts.isEmpty())
        h.receipts.clearAllAutoVerifyJobs()
    }
}
