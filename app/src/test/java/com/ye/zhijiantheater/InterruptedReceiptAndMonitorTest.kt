package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.model.RequestStatusResponse
import com.ye.zhijiantheater.data.model.SendReceipt
import com.ye.zhijiantheater.data.model.SendReceiptStatus
import com.ye.zhijiantheater.data.network.ChatStreamEvent
import com.ye.zhijiantheater.data.workspace.AppEdition
import com.ye.zhijiantheater.data.workspace.Workspace
import com.ye.zhijiantheater.ui.SendReceiptStateMachine
import com.ye.zhijiantheater.ui.StreamTurnSpec
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class InterruptedReceiptAndMonitorTest {
    private fun receipt(sessionId: String) =
        SendReceipt("turn", "p", sessionId, "bubble", "发言", SendReceiptStatus.NEEDS_VERIFICATION)

    @Test fun interruptedVerificationReleasesTheOrdinaryReceiptAndStopsPolling() = runTest {
        val h = Phase2SendOrchestratorTest.Harness(this)
        val receipt = receipt("local_s")
        h.receipts.storeReceipt(receipt)
        h.gateway.verify = { RequestStatusResponse(true, status = "interrupted", requestId = it) }
        assertNull(SendReceiptStateMachine.afterStatus("interrupted"))
        h.receipts.scheduleAutoVerify(receipt.requestId)
        advanceTimeBy(95_000)
        runCurrent()
        assertEquals(1, h.gateway.calls.count { it == "verify" })
        assertTrue(h.state.value.session.pendingReceipts.isEmpty())
        assertTrue(h.gateway.disk.getValue("p").isEmpty())
        assertFalse(h.gateway.calls.any { it.startsWith("stream:") })
    }

    @Test fun changingModelCannotResendAnInterruptedDraftOrScheduleAnotherPoll() = runTest {
        val h = Phase2SendOrchestratorTest.Harness(this)
        h.state.update { it.copy(connection = it.connection.copy(standaloneMode = true)) }
        h.receipts.storeReceipt(receipt("local_s"))
        h.gateway.verify = { RequestStatusResponse(true, status = "interrupted", requestId = it) }
        h.send.retryPendingSendWithModel("turn", "other")
        advanceTimeBy(95_000)
        runCurrent()
        assertEquals(1, h.gateway.calls.count { it == "verify" })
        assertFalse(h.gateway.calls.any { it.startsWith("stream:") || it.startsWith("bind:") })
        assertTrue(h.state.value.session.pendingReceipts.isEmpty())
    }

    @Test fun eachTurnOwnsItsMonitorDecisionAcrossWorkspaceSwitches() = runTest {
        for ((workspace, standalone, sessionId) in listOf(
            Triple(Workspace.Local("device"), false, "s"),
            Triple(Workspace.Mac("mac"), true, "s"),
            Triple(Workspace.Mac("mac"), false, "local_s"),
            Triple(Workspace.Mac("mac"), false, "s"),
        )) {
            val h = Phase2SendOrchestratorTest.Harness(this)
            h.state.update { it.copy(connection = it.connection.copy(workspace = workspace, standaloneMode = standalone)) }
            var started = -1
            h.gateway.source = flow {
                started = h.monitored
                h.state.update { it.copy(connection = it.connection.copy(workspace = Workspace.Local("switched"))) }
                emit(ChatStreamEvent.Done(sessionId, "", "answer", "正文", "model", 1, null, null, null))
            }
            h.send.executeStreamTurn(StreamTurnSpec(receipt(sessionId)))
            val expected = AppEdition.allowMacGateway && workspace is Workspace.Mac && !standalone && sessionId == "s"
            assertEquals(if (expected) 1 else 0, started)
            assertEquals(0, h.monitored)
        }
    }

    @Test fun persistedInterruptionReleasesTheReceiptAndItsOptimisticBubble() = runTest {
        val h = Phase2SendOrchestratorTest.Harness(this)
        h.state.update { state ->
            state.copy(connection = state.connection.copy(standaloneMode = true),
                session = state.session.copy(theater = h.theater.copy(activeSessionId = "local_s", activeSource = "local")))
        }
        h.gateway.source = flow {
            emit(ChatStreamEvent.Session("local_s", "", "preallocUser", "model"))
            emit(ChatStreamEvent.Error("直连生成中断", rolledBack = true, interruptedDraft = true))
        }
        h.start(false)
        runCurrent()
        assertTrue(h.state.value.session.pendingReceipts.isEmpty())
        assertTrue(h.gateway.disk.getValue("p").isEmpty())
        assertEquals(listOf("上一轮正文"), h.theater.messages.map { it.text })
        assertEquals("", h.draft.value)
        advanceTimeBy(95_000)
        assertFalse("verify" in h.gateway.calls)
    }

    @Test fun bothServiceEntryPointsCheckTheActualWorkspaceBeforeSubscribing() {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val source = root.resolve("com/ye/zhijiantheater/service/GenerationMonitorService.kt").readText()
        val start = source.substringAfter("override fun onStartCommand").substringBefore("override fun onTimeout")
        val loop = source.substringAfter("private fun startEventLoop").substringBefore("override fun onDestroy")
        assertTrue(start.indexOf("macWorkspaceOrStop(") in 0 until start.indexOf("tracker.onSessionStarted"))
        assertTrue(loop.indexOf("macWorkspaceOrStop(") in 0 until loop.indexOf("observeEvents()"))
        assertTrue(source.contains("AppEdition.allowMacGateway"))
        assertTrue(source.contains("app.workspaceHolder.current.value is Workspace.Mac"))
    }
}
