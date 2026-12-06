package com.ye.zhijiantheater

import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.ye.zhijiantheater.data.local.ConnectionPreferencesLogic
import com.ye.zhijiantheater.data.model.*
import com.ye.zhijiantheater.data.network.ChatStreamEvent
import com.ye.zhijiantheater.data.network.DuplicateChatRequestException
import com.ye.zhijiantheater.data.network.UnconfirmedSendIOException
import com.ye.zhijiantheater.service.MonitorSessionTracker
import com.ye.zhijiantheater.ui.*
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class Phase0RegressionTest {
    private fun receipt(text: String = "继续", id: String = "request_123") =
        SendReceipt(id, "project", "session", "local_$id", text, SendReceiptStatus.SENDING)

    @Test fun ordinaryAndArchiveTransportFailuresRequireVerificationUnlessProvenUnsent() {
        for (text in listOf("继续", "((存档))")) {
            val original = receipt(text)
            for (acked in listOf(false, true)) {
                val failed = SendReceiptStateMachine.afterException(original, acked,
                    UnconfirmedSendIOException("断流", IOException("socket closed")))
                assertEquals(SendReceiptStatus.NEEDS_VERIFICATION, failed.status)
                assertFalse(SendReceiptStateMachine.canRetry(failed.status))
                assertEquals(original.requestId, failed.requestId)
            }
            assertEquals(SendReceiptStatus.NEEDS_VERIFICATION,
                SendReceiptStateMachine.afterException(original, true, IOException("ACK 后断流")).status)
            assertEquals(SendReceiptStatus.FAILED_RETRYABLE,
                SendReceiptStateMachine.afterException(original, false, IOException("连接前失败")).status)
        }
    }

    @Test fun ordinaryAndArchiveDuplicateResponsesRetainReceiptAndServerSession() {
        for (text in listOf("继续", "((存档))")) {
            for (sessionId in listOf("", "server_session")) {
                val original = receipt(text)
                val pending = mutableMapOf(original.requestId to original)
                val duplicate = DuplicateChatRequestException("IN_PROGRESS", sessionId, original.requestId, "已受理")
                val updated = SendReceiptStateMachine.afterDuplicate(original, duplicate)
                pending[updated.requestId] = updated
                assertEquals(1, pending.size)
                assertEquals(sessionId.ifBlank { original.sessionId }, updated.sessionId)
                assertEquals(SendReceiptStatus.NEEDS_VERIFICATION, updated.status)
                assertEquals("已受理", updated.errorDetail)
                assertFalse(SendReceiptStateMachine.canRetry(updated.status))
            }
        }
    }

    @Test fun ordinaryAndArchiveErrorFramesRespectRollbackProof() {
        for (text in listOf("继续", "((存档))")) {
            for (rolledBack in listOf(false, true)) {
                val updated = SendReceiptStateMachine.afterError(receipt(text),
                    ChatStreamEvent.Error("错误帧", rolledBack = rolledBack))
                assertEquals(if (rolledBack) SendReceiptStatus.FAILED_RETRYABLE else SendReceiptStatus.NEEDS_VERIFICATION,
                    updated.status)
                assertEquals(rolledBack, SendReceiptStateMachine.canRetry(updated.status))
                assertEquals("错误帧", updated.errorDetail)
            }
        }
    }

    @Test fun processRebuildSettlesOnlyServerConfirmedTurnsWithoutReplayingEitherSendKind() {
        val pending = listOf(receipt("继续", "normal_req"), receipt("((存档))", "archive_req"))
            .map { SendReceiptStateMachine.afterException(it, false, UnconfirmedSendIOException("断流")) }
            // Simulate loading persisted receipts into fresh process state.
            .associate { it.requestId to it.copy() }.toMutableMap()
        for (status in listOf("running", "accepted_incomplete")) {
            assertTrue(SendReceiptStateMachine.accepted(status))
            assertEquals(SendReceiptStatus.NEEDS_VERIFICATION, SendReceiptStateMachine.afterStatus(status))
            assertFalse(SendReceiptStateMachine.canRetry(requireNotNull(SendReceiptStateMachine.afterStatus(status))))
        }
        val messages = pending.values.flatMap {
            listOf(TheaterMessage(id = "u_${it.requestId}", role = "user", text = it.text, requestId = it.requestId),
                TheaterMessage(id = "a_${it.requestId}", role = "assistant", text = "已完成"))
        }
        val settled = SendReceiptStateMachine.settledRequestIds(pending.values, "project", "session", messages)
        assertEquals(setOf("normal_req", "archive_req"), settled)
        assertTrue(SendReceiptStateMachine.settledRequestIds(pending.values, "other", "session", messages).isEmpty())
        assertTrue(SendReceiptStateMachine.settledRequestIds(pending.values, "project", "session", messages.take(1)).isEmpty())
        settled.forEach(pending::remove)
        assertTrue(pending.isEmpty())
    }

    @Test fun retryReservationSurvivesEverySuspendingReadAndStreamHandoff() = runTest {
        // Both entrances: notes/options and status/options/notes/model binding.
        for (steps in listOf(listOf("notes", "options"), listOf("status", "options", "notes", "bindModel"))) {
            val slot = StreamSlotLogic()
            val gates = steps.map { CompletableDeferred<Unit>() }
            assertTrue(slot.acquire("retry", false, null))
            var handedOff = false
            val retry = launch {
                try {
                    gates.forEach { it.await() }
                    handedOff = slot.owns("retry")
                } finally {
                    if (!handedOff) slot.release("retry")
                }
            }
            runCurrent()
            for (gate in gates) {
                assertEquals("retry", slot.requestId)
                // Ownership protects even a stale isStreaming snapshot.
                assertFalse(slot.acquire("retry", false, null))
                assertFalse(slot.acquire("new_send", false, null))
                gate.complete(Unit)
                runCurrent()
            }
            retry.join()
            assertTrue(handedOff)
            assertEquals("retry", slot.requestId)
            assertFalse(slot.release("unrelated"))
            assertTrue(slot.release("retry"))
        }
    }

    @Test fun failedOrCancelledOldReadersCannotReleaseNewStreamAndCancellationFreesOwnedSlot() = runTest {
        for (cancelled in listOf(false, true)) {
            val slot = StreamSlotLogic()
            val read = CompletableDeferred<Unit>()
            assertTrue(slot.acquire("old", false, null))
            val oldReader = launch {
                try { read.await() }
                catch (_: IOException) { /* caller surfaces local read failure */ }
                finally { slot.release("old") }
            }
            runCurrent()
            assertTrue(slot.release("old"))
            assertTrue(slot.acquire("new", false, null))
            if (cancelled) oldReader.cancelAndJoin()
            else { read.completeExceptionally(IOException("读取失败")); oldReader.join() }
            assertTrue(slot.owns("new"))
            assertTrue(slot.release("new"))

            assertTrue(slot.acquire("cancel_owned", false, null))
            val owner = launch {
                try { CompletableDeferred<Unit>().await() }
                finally { slot.release("cancel_owned") }
            }
            runCurrent()
            owner.cancelAndJoin()
            assertNull(slot.requestId)
            assertFalse(slot.acquire("busy", true, null))
            assertFalse(slot.acquire("swipe", false, "message"))
        }
    }

    @Test fun missedDoneIsReconciledButFreshSessionsSurviveEmptyConnected() {
        val tracker = MonitorSessionTracker()
        tracker.onSessionStarted("old", 0)
        assertTrue(tracker.reconcileConnected(emptySet(), MonitorSessionTracker.RECONCILE_GRACE_MS))
        assertTrue(tracker.isEmpty())

        tracker.onSessionStarted("starting", 20_000)
        assertFalse(tracker.reconcileConnected(emptySet(), 20_001))
        tracker.onSessionStarted("fresh", 31_000)
        assertFalse(tracker.reconcileConnected(emptySet(), 32_001, observedAtMs = 20_001))
        assertFalse(tracker.isEmpty())
        assertTrue(tracker.onSessionEnded("fresh", 32_002))
    }

    @Test fun emptyHeartbeatsStopLostTerminalWithoutKillingEstablishingStreams() {
        val tracker = MonitorSessionTracker()
        tracker.onSessionStarted("starting", 0)
        assertFalse(tracker.onHeartbeat(0, 1))
        assertFalse(tracker.onHeartbeat(0, 2))
        assertEquals(2, tracker.consecutiveEmptyHeartbeats)
        assertFalse(tracker.onHeartbeat(1, 3))
        assertEquals(0, tracker.consecutiveEmptyHeartbeats)
        assertFalse(tracker.onHeartbeat(0, 11_999))
        assertTrue(tracker.onHeartbeat(0, 12_000))
        assertTrue(tracker.isEmpty())
    }

    @Test fun monitorHardTimeoutUsesLastActualActivityAndIsNotExtendedByEmptyTraffic() {
        val tracker = MonitorSessionTracker()
        tracker.onSessionStarted("s", 100)
        val max = MonitorSessionTracker.MAX_MONITOR_IDLE_MS
        assertFalse(tracker.isTimedOut(100 + max - 1))
        assertTrue(tracker.isTimedOut(100 + max))
        tracker.onHeartbeat(1, 100 + max)
        assertFalse(tracker.isTimedOut(100 + max + 1))
        tracker.onHeartbeat(0, 100 + max + 2)
        assertTrue(tracker.isTimedOut(100 + 2 * max))
    }

    @Test fun newSessionSelectionIsAtomicAndBoundToNavigationAndProject() {
        val selected = SessionNavigationLogic.createdSession(7, 7, "p", "p", "new")
        assertEquals(SessionNavigationLogic.Selection("new", "app"), selected)
        assertNull(SessionNavigationLogic.createdSession(7, 8, "p", "p", "new"))
        assertNull(SessionNavigationLogic.createdSession(7, 7, "p", "other", "new"))
    }

    @Test fun pairingReplacesOrRemovesPersistedGatewayIdentity() {
        val key = stringPreferencesKey("gateway_id")
        val prefs = mutablePreferencesOf(key to "old_gateway")
        ConnectionPreferencesLogic.replaceGatewayIdentity(prefs, key, "  new_gateway  ")
        assertEquals("new_gateway", prefs[key])
        ConnectionPreferencesLogic.replaceGatewayIdentity(prefs, key, "   ")
        assertNull(prefs[key])
        assertFalse(prefs.asMap().containsKey(key))
    }

    @Test fun stateDefaultsAreDeterministicAndInstanceGettersReuseCollections() {
        assertEquals(12, TheaterUiState().reader.nightClockHour)
        assertEquals(12, TheaterUiState().reader.nightClockHour)
        val r = receipt()
        val state = TheaterUiState(session = SessionState(theater = TheaterResponse(project = ProjectMeta(id = "project"),
            activeSessionId = "session", highlights = listOf(HighlightItem(msgId = "a"), HighlightItem(msgId = ""))),
            pendingReceipts = mapOf(r.requestId to r)))
        assertEquals(setOf("a"), state.highlightedMsgIds)
        assertEquals(listOf(r), state.visibleSessionReceipts)
        assertSame(state.highlightedMsgIds, state.highlightedMsgIds)
        assertSame(state.visibleSessionReceipts, state.visibleSessionReceipts)
    }

    @Test fun derivedFlowsIgnoreUnrelatedFramesAndReactToRelevantSlices() = runTest {
        val r = receipt()
        val state = MutableStateFlow(TheaterUiState(session = SessionState(theater = TheaterResponse(project = ProjectMeta(id = "project"),
            activeSessionId = "session", highlights = listOf(HighlightItem(msgId = "a"))),
            pendingReceipts = mapOf(r.requestId to r))))
        val highlights = TheaterUiDerivedLogic.highlightedMsgIdsFlow(state, backgroundScope)
        val receipts = TheaterUiDerivedLogic.visibleSessionReceiptsFlow(state, backgroundScope)
        val highlightEmissions = mutableListOf<Set<String>>()
        val receiptEmissions = mutableListOf<List<SendReceipt>>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { highlights.collect { highlightEmissions += it } }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { receipts.collect { receiptEmissions += it } }
        runCurrent()
        val ids = highlights.value
        val visible = receipts.value
        repeat(3) {
            state.value = state.value.copy(reader = state.value.reader.copy(nightClockHour = it), connection = state.value.connection.copy(usbReachable = it % 2 == 0), isLoading = it % 2 == 0)
            runCurrent()
            assertSame(ids, highlights.value)
            assertSame(visible, receipts.value)
        }
        assertEquals(1, highlightEmissions.size)
        assertEquals(1, receiptEmissions.size)
        state.value = state.value.copy(session = state.value.session.copy(theater = requireNotNull(state.value.session.theater).copy(highlights = listOf(HighlightItem(msgId = "b")))))
        runCurrent()
        assertEquals(setOf("b"), highlights.value)
        assertSame(visible, receipts.value)
        state.value = state.value.copy(session = state.value.session.copy(theater = requireNotNull(state.value.session.theater).copy(activeSessionId = "other")))
        runCurrent()
        assertTrue(receipts.value.isEmpty())
        state.value = state.value.copy(session = state.value.session.copy(theater = requireNotNull(state.value.session.theater).copy(activeSessionId = "session"), pendingReceipts = mapOf(r.requestId to r.copy(status = SendReceiptStatus.NEEDS_VERIFICATION))))
        runCurrent()
        assertEquals(SendReceiptStatus.NEEDS_VERIFICATION, receipts.value.single().status)
    }
}
