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
class Phase4SyncHardeningTest {
    private fun session(id: String = "s", taskId: String = "tsk_1", seq: Int = 1) =
        ChatStreamEvent.Session(id, "", "user", "model", requestId = "", directorNotesCount = 1, taskId = taskId, seq = seq)

    private fun done(text: String = "已经存档", updated: Boolean? = true, seq: Int = 10) =
        ChatStreamEvent.Done("s", "", "answer", text, "model", 1, null, updated, 7, seq = seq)

    // -------------------------------------------------------------------------
    // P1-1: 回执防卡死
    // -------------------------------------------------------------------------

    @Test fun p1_1_afterStatusMapsRolledBackAndFailedToRetryableWithoutConsumingNotes() {
        for (status in listOf("rolled_back", "failed")) {
            assertEquals(status, SendReceiptStatus.FAILED_RETRYABLE, SendReceiptStateMachine.afterStatus(status))
            assertFalse(status, SendReceiptStateMachine.accepted(status))
            assertTrue(status, SendReceiptStateMachine.canRetry(requireNotNull(SendReceiptStateMachine.afterStatus(status))))
        }
        for (status in listOf("unknown", "not_found", "running", "accepted_incomplete")) {
            assertEquals(status, SendReceiptStatus.NEEDS_VERIFICATION, SendReceiptStateMachine.afterStatus(status))
        }
        assertNull(SendReceiptStateMachine.afterStatus("completed"))
    }

    @Test fun p1_1_verifyPendingSendImmediatelyDowngradesRolledBackAndFailedToRetryable() = runTest {
        for (serverStatus in listOf("rolled_back", "failed")) {
            val h = Phase2SendOrchestratorTest.Harness(this)
            val receipt = SendReceipt("req_$serverStatus", "p", "s", "local", "原句",
                SendReceiptStatus.NEEDS_VERIFICATION, attachedOneShotNote = "慢一些")
            h.receipts.recordReceiptMeta(receipt)
            h.receipts.storeReceipt(receipt)
            h.gateway.verify = { RequestStatusResponse(ok = true, requestId = it, status = serverStatus) }

            h.receipts.verifyPendingSend(receipt.requestId)
            runCurrent()

            assertEquals(serverStatus, SendReceiptStatus.FAILED_RETRYABLE, h.receipt().status)
            assertEquals("慢一些", h.state.value.director.oneShotDirectorNote)
            assertEquals("慢一些", h.receipt().attachedOneShotNote)
        }
    }

    @Test fun p1_1_nonRolledBackErrorDuplicateAndUnconfirmedExceptionAllScheduleAutoVerify() = runTest {
        val sources = listOf<Pair<String, Flow<ChatStreamEvent>>>(
            "non_rolled_back_error" to flowOf(session(), ChatStreamEvent.Error("写盘失败", rolledBack = false)),
            "duplicate" to flow { throw DuplicateChatRequestException("IN_PROGRESS", "s", "", "已受理") },
            "unconfirmed_io" to flow { throw UnconfirmedSendIOException("已发请求头") },
        )
        for ((label, sourceFlow) in sources) {
            val h = Phase2SendOrchestratorTest.Harness(this)
            var calls = 0
            // First immediate verify fails (offline); auto-verify at +2500ms must still fire and settle!
            h.gateway.verify = { reqId ->
                calls++
                if (calls == 1) throw IOException("仍在断网")
                RequestStatusResponse(ok = true, requestId = reqId, status = "completed")
            }
            h.gateway.source = sourceFlow
            h.send.sendMessage(null)
            runCurrent()
            assertEquals("$label initial verify", 1, calls)
            assertEquals("$label still pending after offline verify", SendReceiptStatus.NEEDS_VERIFICATION, h.receipt().status)

            advanceTimeBy(2_500)
            runCurrent()
            assertEquals("$label auto-verify must fire", 2, calls)
            assertTrue("$label should settle after auto-verify completed", h.state.value.session.pendingReceipts.isEmpty())
            h.receipts.clearAllAutoVerifyJobs()
        }
    }

    @Test fun p1_1_notFound12ConsecutiveDowngradesEvenAfterEarlyTimeoutWhileAcceptedIncompleteNeverDowngrades() = runTest {
        // Case A: First poll times out (IOException), followed by 12 consecutive not_found -> must still downgrade on 12th!
        run {
            val h = Phase2SendOrchestratorTest.Harness(this)
            val r = SendReceipt("req_nf", "p", "s", "local", "测试", SendReceiptStatus.NEEDS_VERIFICATION)
            h.receipts.storeReceipt(r)
            var polls = 0
            h.gateway.verify = { reqId ->
                polls++
                if (polls == 1) throw IOException("首轮瞬时超时")
                RequestStatusResponse(ok = true, requestId = reqId, status = "not_found")
            }
            h.receipts.scheduleAutoVerify(r.requestId)
            advanceTimeBy(12L * 2_500L) // 1 IOException + 11 not_found -> still NEEDS_VERIFICATION
            runCurrent()
            assertEquals(12, polls)
            assertEquals(SendReceiptStatus.NEEDS_VERIFICATION, h.receipt().status)

            advanceTimeBy(2_500L) // 12th consecutive not_found -> downgrades & stops polling
            runCurrent()
            assertEquals(13, polls)
            assertEquals(SendReceiptStatus.FAILED_RETRYABLE, h.receipt().status)
            advanceTimeBy(10L * 2_500L)
            runCurrent()
            assertEquals("Must stop polling after downgrade", 13, polls)
        }

        // Case B: 36 polls returning accepted_incomplete or throwing IOException MUST stay NEEDS_VERIFICATION and surface pause hint
        for (mode in listOf("accepted_incomplete", "io_error")) {
            val h = Phase2SendOrchestratorTest.Harness(this)
            val r = SendReceipt("req_$mode", "p", "s", "local", "测试", SendReceiptStatus.NEEDS_VERIFICATION)
            h.receipts.storeReceipt(r)
            h.gateway.verify = { reqId ->
                if (mode == "io_error") throw IOException("offline")
                RequestStatusResponse(ok = true, requestId = reqId, status = mode)
            }
            h.receipts.scheduleAutoVerify(r.requestId)
            advanceTimeBy(36L * 2_500L)
            runCurrent()
            assertEquals(mode, SendReceiptStatus.NEEDS_VERIFICATION, h.receipt().status)
            assertTrue(mode, h.receipt().errorDetail.contains("自动核验已暂停"))
            h.receipts.clearAllAutoVerifyJobs()
        }
    }

    // -------------------------------------------------------------------------
    // P1-2: 流内重试计数清零与 5 档退避
    // -------------------------------------------------------------------------

    @Test fun p1_2_consecutiveRetryBackoffUsesFiveStepsAndStopsOnSixthFailure() = runTest {
        val retryTimestamps = mutableListOf<Long>()
        val coordinator = StreamingCoordinator(
            saveCursor = {},
            clearSavedCursor = {},
            readCursor = { null },
            resumeStream = { _, _, _, _ ->
                flow {
                    retryTimestamps += currentTime
                    throw IOException("still offline")
                }
            },
            resolveConnection = {},
        )
        var caught: IOException? = null
        try {
            coordinator.collect(
                projectId = "p",
                sessionId = "s",
                requestId = "req",
                source = flow {
                    emit(session(taskId = "tsk_backoff", seq = 1))
                    throw IOException("drop 0")
                },
            ) {}
        } catch (e: IOException) {
            caught = e
        }
        assertNotNull("6th consecutive failure must propagate", caught)
        assertEquals(
            "Backoff schedule must be 600, 1500, 3000, 6000, 10000ms (cumulative timestamps)",
            listOf(600L, 2_100L, 5_100L, 11_100L, 21_100L),
            retryTimestamps,
        )
    }

    @Test fun p1_2_acceptedEventResetsConsecutiveRetryCounterWhileStaleEventDoesNot() = runTest {
        // Part A: 6 drops separated by accepted deltas must succeed without exhausting retry limit.
        run {
            var resumeCall = 0
            val coordinator = StreamingCoordinator(
                saveCursor = {},
                clearSavedCursor = {},
                readCursor = { null },
                resumeStream = { _, _, _, afterSeq ->
                    flow {
                        resumeCall++
                        val nextSeq = afterSeq + 1
                        emit(ChatStreamEvent.Delta("段$resumeCall", seq = nextSeq))
                        if (resumeCall < 6) throw IOException("transient drop $resumeCall")
                        emit(done("全篇", seq = nextSeq + 1))
                    }
                },
                resolveConnection = {},
            )
            var gotDone = false
            coordinator.collect(
                projectId = "p",
                sessionId = "s",
                requestId = "req",
                source = flow {
                    emit(session(taskId = "tsk_long", seq = 1))
                    throw IOException("drop 0")
                },
            ) { ev -> if (ev is ChatStreamEvent.Done) gotDone = true }
            assertTrue("Stream with 6 recovered drops must complete", gotDone)
            assertEquals(6, resumeCall)
            // Every retry happened at 600ms because counter reset on each accepted delta: 6 * 600 = 3600ms
            assertEquals(3_600L, currentTime)
        }

        // Part B: Stale/duplicate events rejected by StreamCursorReducer.accepts must NOT reset consecutive retry count.
        run {
            var resumeCalls = 0
            val coordinator = StreamingCoordinator(
                saveCursor = {},
                clearSavedCursor = {},
                readCursor = { null },
                resumeStream = { _, _, _, _ ->
                    flow {
                        resumeCalls++
                        // Duplicate seq=2 (<= lastSeq=2), must be rejected and NOT reset counter!
                        emit(ChatStreamEvent.Delta("重复", seq = 2))
                        throw IOException("drop after stale")
                    }
                },
                resolveConnection = {},
            )
            var caught: IOException? = null
            try {
                coordinator.collect(
                    projectId = "p",
                    sessionId = "s",
                    requestId = "req",
                    source = flow {
                        emit(session(taskId = "tsk_stale", seq = 1))
                        emit(ChatStreamEvent.Delta("首字", seq = 2))
                        throw IOException("drop 0")
                    },
                ) {}
            } catch (e: IOException) {
                caught = e
            }
            assertNotNull(caught)
            assertEquals(5, resumeCalls)
        }
    }

    // -------------------------------------------------------------------------
    // P1-3: 客户端 archiveUpdated != true 即中止封卷
    // -------------------------------------------------------------------------

    @Test fun p1_3_sealAbortsWhenArchiveUpdatedIsNullOrFalse() = runTest {
        for (updated in listOf<Boolean?>(null, false)) {
            val h = Phase2SendOrchestratorTest.Harness(this)
            h.gateway.source = flowOf(session(), done("已为你存档", updated = updated))
            h.send.saveArchiveAndStartNewSession(archiveOld = true)
            runCurrent()
            assertTrue("archiveUpdated=$updated must not write colophon", h.gateway.cards.isEmpty())
            assertFalse("archiveUpdated=$updated must not archive or create session",
                h.gateway.calls.any { it.startsWith("archive:") || it.startsWith("create:") })
            assertEquals("s", h.host.desiredSessionId)
            h.assertReleased()
        }
    }

    // -------------------------------------------------------------------------
    // P2-4: storeReceipt / removeReceipt 在 localWrite 内更新状态防回执复活
    // -------------------------------------------------------------------------

    @Test fun p2_4_removeReceiptSerializedWithLocalWriteNeverResurrectsDeletedReceipt() = runTest {
        val h = Phase2SendOrchestratorTest.Harness(this)
        val r = SendReceipt("req_race", "p", "s", "local", "防复活", SendReceiptStatus.NEEDS_VERIFICATION)
        h.receipts.storeReceipt(r)
        assertEquals(1, requireNotNull(h.gateway.disk["p"]).size)

        val loaderEntered = CompletableDeferred<Unit>()
        val allowLoaderFinish = CompletableDeferred<Unit>()
        val loaderJob = launch {
            // Simulate loadProjectLocal reading stale disk receipts inside localMutex, then merging into state.
            h.host.localWrite {
                val diskSnapshot = h.gateway.disk["p"].orEmpty()
                loaderEntered.complete(Unit)
                allowLoaderFinish.await()
                val merged = diskSnapshot.associate { diskItem ->
                    val live = h.state.value.session.pendingReceipts[diskItem.requestId]
                    diskItem.requestId to (live ?: diskItem)
                }
                h.state.update { it.copy(session = it.session.copy(pendingReceipts = it.session.pendingReceipts + merged)) }
            }
        }
        loaderEntered.await()

        val removeJob = launch { h.receipts.removeReceipt(r) }
        runCurrent()
        // While localWrite is held by loader, removeReceipt must NOT have mutated state prematurely.
        assertTrue("removeReceipt must wait for localWrite before mutating state",
            h.state.value.session.pendingReceipts.containsKey(r.requestId))

        allowLoaderFinish.complete(Unit)
        loaderJob.join()
        removeJob.join()

        assertFalse("Deleted receipt must not resurrect in memory", h.state.value.session.pendingReceipts.containsKey(r.requestId))
        assertTrue("Deleted receipt must not resurrect on disk", h.gateway.disk["p"].orEmpty().isEmpty())
    }

    // -------------------------------------------------------------------------
    // P2-6: 续接 Snapshot 保留 mode
    // -------------------------------------------------------------------------

    @Test fun p2_6_snapshotParsesAndRestoresModeInStreamCursorReducer() {
        val parsed = parseSseEvent(
            "snapshot",
            """{"taskId":"tsk_sw","sessionId":"s","requestId":"req_1","model":"m","text":"重写草稿","statusLabel":"思考中","mode":"swipe","seq":7}""",
        ) as ChatStreamEvent.Snapshot
        val reduced = StreamCursorReducer.reduce(StreamingLiveState(projectId = "p", sessionId = "s", mode = "normal"), parsed)
        assertEquals("swipe", reduced.mode)
        assertEquals("重写草稿", reduced.text)
        assertEquals(7, reduced.lastSeq)

        val editParsed = parseSseEvent(
            "snapshot",
            """{"taskId":"tsk_ed","sessionId":"s","requestId":"req_2","model":"m","text":"改写草稿","statusLabel":"","mode":"edit_last","seq":9}""",
        ) as ChatStreamEvent.Snapshot
        val reducedEdit = StreamCursorReducer.reduce(StreamingLiveState(projectId = "p", sessionId = "s", mode = "normal"), editParsed)
        assertEquals("edit_last", reducedEdit.mode)

        // Legacy snapshot omitting mode preserves existing non-blank mode
        val legacy = parseSseEvent(
            "snapshot",
            """{"taskId":"tsk_sw","sessionId":"s","requestId":"req_1","model":"m","text":"旧版快照","statusLabel":"","seq":8}""",
        ) as ChatStreamEvent.Snapshot
        assertEquals("swipe", StreamCursorReducer.reduce(reduced, legacy).mode)
    }

    // -------------------------------------------------------------------------
    // P2-7: 同会话续接 retainBuffer 生效，不闪空且沿用 lastSeq
    // -------------------------------------------------------------------------

    @Test fun p2_7_sameSessionAttachTaskRetainsBufferAndLastSeqWithoutFlashingEmpty() = runTest {
        val seenResumeSeqs = mutableListOf<Int>()
        val h = Phase2SendOrchestratorTest.Harness(this)
        val observedActiveTexts = mutableListOf<String>()
        val resumeStreaming = StreamingCoordinator(
            saveCursor = {},
            clearSavedCursor = {},
            readCursor = { null },
            resumeStream = { _, _, _, afterSeq ->
                seenResumeSeqs += afterSeq
                flow {
                    emit(ChatStreamEvent.Delta("，月色如水", seq = afterSeq + 1))
                    emit(done("夜风微凉，月色如水", seq = afterSeq + 2))
                }
            },
            resolveConnection = {},
            onActivityChanged = { meta -> h.state.update { it.copy(session = it.session.copy(activeStream = meta)) } },
        )
        val receipts = ReceiptSyncCoordinator(h.host, h.gateway, resumeStreaming)
        val send = SendOrchestrator(h.host, h.gateway, resumeStreaming, receipts)

        // Step 1: Initial stream delivers taskId + text + seq=2, then coroutine cancels without terminal event.
        val failingGate = CompletableDeferred<Unit>()
        h.gateway.source = flow {
            emit(session(taskId = "tsk_keep", seq = 1))
            emit(ChatStreamEvent.Delta("夜风微凉", seq = 2))
            failingGate.await()
        }
        send.sendMessage("继续")
        runCurrent()
        assertEquals("夜风微凉", resumeStreaming.liveState.value.text)
        assertEquals(2, resumeStreaming.liveState.value.lastSeq)
        assertEquals("tsk_keep", resumeStreaming.liveState.value.taskId)

        // Cancel coroutine (non-terminal exit) -> slot released, buffer must remain for same-session resume
        requireNotNull(send.streamJob).cancelAndJoin()
        receipts.clearAllAutoVerifyJobs()

        // Observe every active emission during attachTask to guarantee ZERO flash-empty frames!
        val watchJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            resumeStreaming.liveState.collect { live ->
                if (live.active) observedActiveTexts += live.text
            }
        }
        assertTrue(receipts.attachTask("p", "s", "tsk_keep", "req_keep"))
        runCurrent()
        watchJob.cancel()

        assertEquals("Resume must request from preserved lastSeq=2", listOf(2), seenResumeSeqs)
        assertTrue("Observed active states must be non-empty", observedActiveTexts.isNotEmpty())
        assertTrue("Active text must never flash empty on same-session resume, got=$observedActiveTexts",
            observedActiveTexts.none { it.isBlank() })
        assertEquals("夜风微凉，月色如水", requireNotNull(h.state.value.session.theater).messages.last().text)
    }

    @Test fun p1_1_unknown12ConsecutivePollsDowngradesToRetryable() = runTest {
        val h = Phase2SendOrchestratorTest.Harness(this)
        val r = SendReceipt("req_unknown", "p", "s", "local", "测试", SendReceiptStatus.NEEDS_VERIFICATION,
            attachedOneShotNote = "慢一些")
        h.receipts.storeReceipt(r)
        var polls = 0
        h.gateway.verify = {
            polls++
            RequestStatusResponse(ok = true, requestId = it, status = "unknown")
        }
        h.receipts.scheduleAutoVerify(r.requestId)
        runCurrent()
        advanceTimeBy(11L * 2_500L)
        runCurrent()
        assertEquals(11, polls)
        assertEquals(SendReceiptStatus.NEEDS_VERIFICATION, h.receipt().status)
        advanceTimeBy(2_500L)
        runCurrent()
        assertEquals(12, polls)
        assertEquals(SendReceiptStatus.FAILED_RETRYABLE, h.receipt().status)
        assertEquals("多次核验未查到服务端记录，可重新发送", h.receipt().errorDetail)
        assertEquals("慢一些", h.receipt().attachedOneShotNote)
        assertEquals("慢一些", h.state.value.director.oneShotDirectorNote)
    }

    @Test fun p2_7_crossSessionAttachTaskDoesNotReuseBufferOrSequence() = runTest {
        val h = Phase2SendOrchestratorTest.Harness(this)
        val seenResumeSeqs = mutableListOf<Int>()
        val activeTexts = mutableListOf<String>()
        val streaming = StreamingCoordinator({}, {}, { null }, { task, sid, _, afterSeq ->
            assertEquals("tsk_other", task)
            assertEquals("s2", sid)
            seenResumeSeqs += afterSeq
            flow { emit(ChatStreamEvent.Delta("新会话正文", seq = 1)); awaitCancellation() }
        }, {}, onActivityChanged = { meta ->
            h.state.update { it.copy(session = it.session.copy(activeStream = meta)) }
        })
        val receipts = ReceiptSyncCoordinator(h.host, h.gateway, streaming)
        val firstStream = launch {
            streaming.collect("p", "s", "req_old", flow {
                emit(session(taskId = "tsk_old"))
                emit(ChatStreamEvent.Delta("旧会话正文", seq = 9))
                awaitCancellation()
            }) {}
        }
        runCurrent()
        firstStream.cancelAndJoin()
        streaming.deactivatePreservingBuffer()
        assertEquals("旧会话正文", streaming.liveState.value.text)
        assertEquals(9, streaming.liveState.value.lastSeq)
        val watcher = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            streaming.liveState.collect { if (it.active) activeTexts += it.text }
        }
        assertTrue(receipts.attachTask("p", "s2", "tsk_other", "req_other"))
        runCurrent()
        assertEquals(listOf(0), seenResumeSeqs)
        assertTrue(activeTexts.isNotEmpty())
        assertTrue(activeTexts.none { it.contains("旧会话正文") })
        assertEquals("新会话正文", streaming.liveState.value.text)
        assertEquals("s2", streaming.liveState.value.sessionId)
        requireNotNull(receipts.control.streamJob).cancelAndJoin()
        watcher.cancel()
    }

    @Test fun p2_4_verifyReturningAfterReceiptSettledDoesNotResurrectReceipt() = runTest {
        val h = Phase2SendOrchestratorTest.Harness(this)
        val r = SendReceipt("req_settled", "p", "s", "local", "已结算", SendReceiptStatus.NEEDS_VERIFICATION)
        h.receipts.storeReceipt(r)
        val verifyStarted = CompletableDeferred<Unit>()
        val allowVerifyReturn = CompletableDeferred<Unit>()
        h.gateway.verify = { reqId ->
            verifyStarted.complete(Unit)
            allowVerifyReturn.await()
            RequestStatusResponse(ok = true, requestId = reqId, status = "unknown")
        }
        h.receipts.verifyPendingSend(r.requestId)
        runCurrent()
        verifyStarted.await()

        // Receipt is settled and removed while getRequestStatus is still in flight
        h.receipts.removeReceipt(r)
        assertTrue(h.state.value.session.pendingReceipts.isEmpty())

        allowVerifyReturn.complete(Unit)
        runCurrent()
        assertTrue("In-flight verify must not resurrect settled receipt", h.state.value.session.pendingReceipts.isEmpty())
        assertTrue("Disk receipts must stay empty", h.gateway.disk["p"].orEmpty().isEmpty())
    }

    @Test fun p1_2_cleanEofOnResumeFlowStillTriggersRetryWhen() = runTest {
        var resumeCalls = 0
        val coordinator = StreamingCoordinator(
            saveCursor = {},
            clearSavedCursor = {},
            readCursor = { null },
            resumeStream = { _, _, _, afterSeq ->
                resumeCalls++
                if (resumeCalls == 1) emptyFlow() // Clean EOF without throwing
                else flowOf(ChatStreamEvent.Delta("续接成功", seq = afterSeq + 1), done("正文续接成功", seq = afterSeq + 2))
            },
            resolveConnection = {},
        )
        var completed = false
        coordinator.collect(
            projectId = "p",
            sessionId = "s",
            requestId = "req_eof",
            source = flowOf(session(taskId = "tsk_eof", seq = 1), ChatStreamEvent.Delta("正文", seq = 2)),
        ) { if (it is ChatStreamEvent.Done) completed = true }
        assertTrue("Clean EOF on source and first resume must retry and complete", completed)
        assertEquals(2, resumeCalls)
    }

    @Test fun p2_4_removeReceiptClearsMatchingCursorAndInactiveBuffer() = runTest {
        val h = Phase2SendOrchestratorTest.Harness(this)
        var savedCursor: ActiveStreamCursor? = null
        val streaming = StreamingCoordinator(
            saveCursor = { savedCursor = it },
            clearSavedCursor = { if (savedCursor?.sessionId == it) savedCursor = null },
            readCursor = { savedCursor?.takeIf { c -> c.sessionId == it } },
            resumeStream = { _, _, _, _ -> emptyFlow() },
            resolveConnection = {},
            onActivityChanged = { meta -> h.state.update { it.copy(session = it.session.copy(activeStream = meta)) } },
        )
        val receipts = ReceiptSyncCoordinator(h.host, h.gateway, streaming)
        val send = SendOrchestrator(h.host, h.gateway, streaming, receipts)
        val gate = CompletableDeferred<Unit>()
        h.gateway.source = flow {
            emit(session(taskId = "tsk_settled", seq = 1))
            emit(ChatStreamEvent.Delta("半截草稿", seq = 2))
            gate.await()
        }
        send.sendMessage("测试")
        runCurrent()
        val req = h.receipt()
        requireNotNull(send.streamJob).cancelAndJoin()
        receipts.clearAllAutoVerifyJobs()
        assertNotNull("Cursor should be persisted after non-terminal cancel", savedCursor)
        assertEquals("半截草稿", streaming.liveState.value.text)

        // Out-of-band settlement removes receipt -> must also clear matching saved cursor & inactive buffer!
        receipts.removeReceipt(req)
        assertNull("Settled receipt must clear saved cursor", savedCursor)
        assertEquals("", streaming.liveState.value.taskId)
        assertEquals("", streaming.liveState.value.text)
    }

    @Test fun p2_4_retryWithModelDoesNotResurrectSettledReceiptAndBlankTaskNeverWildcards() = runTest {
        val h = Phase2SendOrchestratorTest.Harness(this)
        val streaming = StreamingCoordinator({}, {}, { null }, { _, _, _, _ -> emptyFlow() }, {},
            onActivityChanged = { meta -> h.state.update { it.copy(session = it.session.copy(activeStream = meta)) } })
        val receipts = ReceiptSyncCoordinator(h.host, h.gateway, streaming)
        val send = SendOrchestrator(h.host, h.gateway, streaming, receipts)

        // Pre-populate inactive buffer from an older task in the same session
        val oldJob = launch {
            streaming.collect("p", "s", "req_old", flow {
                emit(session(taskId = "tsk_old", seq = 1))
                emit(ChatStreamEvent.Delta("旧任务残影", seq = 2))
                awaitCancellation()
            }) {}
        }
        runCurrent()
        oldJob.cancelAndJoin()
        streaming.deactivatePreservingBuffer()

        val r = SendReceipt("req_model_retry", "p", "s", "local", "原句", SendReceiptStatus.NEEDS_VERIFICATION)
        receipts.storeReceipt(r)
        val verifyStarted = CompletableDeferred<Unit>()
        val allowReturn = CompletableDeferred<Unit>()
        h.gateway.verify = { reqId ->
            verifyStarted.complete(Unit)
            allowReturn.await()
            RequestStatusResponse(ok = true, requestId = reqId, status = "accepted_incomplete")
        }
        send.retryPendingSendWithModel(r.requestId, "new_model")
        runCurrent()
        verifyStarted.await()
        // Blank taskId must NOT wildcard old task buffer as active text during status check!
        assertEquals("", streaming.liveState.value.text)

        // Receipt settled while getRequestStatus in flight -> must NOT resurrect on return!
        receipts.removeReceipt(r)
        allowReturn.complete(Unit)
        runCurrent()
        assertTrue(h.state.value.session.pendingReceipts.isEmpty())
    }
}
