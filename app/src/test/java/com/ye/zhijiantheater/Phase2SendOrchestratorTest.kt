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
class Phase2SendOrchestratorTest {
    private fun done(text: String = "已经存档", updated: Boolean? = true) =
        ChatStreamEvent.Done("s", "", "answer", text, "model", 1, null, updated, 7)
    private fun session(id: String = "s") = ChatStreamEvent.Session(id, "", "user", "model", directorNotesCount = 1)

    internal class Harness(testScope: TestScope, private val dispatchEffects: Boolean = true) {
        private val scope = CoroutineScope(testScope.backgroundScope.coroutineContext + StandardTestDispatcher(testScope.testScheduler))
        val gateway = FakeSendGateway()
        val state = MutableStateFlow(TheaterUiState(route = AppRoute.THEATER,
            session = SessionState(theater = TheaterResponse(ok = true, project = ProjectMeta(id = "p"),
                activeSessionId = "s", activeSource = "app", canSend = true,
                messages = listOf(TheaterMessage(id = "story", role = "assistant", text = "上一轮正文")))),
            director = DirectorState(oneShotDirectorNote = "慢一些", pinnedLoreCardIds = setOf("lore"))))
        val draft = MutableStateFlow("我的草稿")
        val statuses = mutableListOf<String>()
        val effects = mutableListOf<TheaterEffect>()
        val toasts = mutableListOf<String>()
        val loaded = mutableListOf<String?>()
        var noteVersion = 0L
        var haptics = 0
        var monitored = 0
        var quotaRefreshes = 0
        var ledgerRefreshes = 0
        val host: TheaterCoordinatorHost = DefaultTheaterCoordinatorHost(scope, state, draft, object : TheaterCoordinatorActions {
            override fun emitEffect(effect: TheaterEffect) {
                effects += effect
                if (dispatchEffects) dispatchTheaterEffect(effect, state, {})
            }
            override fun showToast(msg: String) { toasts += msg }
            override fun triggerLightHaptic() { haptics++ }
            override fun isAppForeground() = true
            override fun startMonitor(heroineName: String, sessionId: String) { monitored++ }
            override fun stopMonitor(sessionId: String) { monitored-- }
            override suspend fun loadTheaterInternal(
                projectId: String, sessionId: String?, source: String?, silent: Boolean, overrideLimit: Int?,
            ): Boolean {
                loaded += sessionId
                state.update {
                    val next = requireNotNull(it.session.theater).copy(
                        activeSessionId = sessionId.orEmpty(), activeSource = source.orEmpty(),
                    )
                    it.copy(session = it.session.copy(theater = next))
                }
                return true
            }
            override fun refreshTheater(silent: Boolean) { gateway.calls += "refresh" }
            override fun refreshQuota(force: Boolean) { quotaRefreshes++ }
            override fun refreshUsageLedger() { ledgerRefreshes++ }
            override fun recomputeSearch(latest: Boolean) = Unit
            override fun persistVisibleProject() = Unit
            override fun effectiveModel() = "model"
            override suspend fun bindModel(projectId: String, sessionId: String, modelId: String) { gateway.calls += "bind:$modelId" }
            override suspend fun consumeOneShot(receipt: SendReceipt): SendReceipt {
                val latest = state.value.session.pendingReceipts[receipt.requestId] ?: return receipt
                if (latest.attachedOneShotNote.isNotBlank() && state.value.director.oneShotDirectorNote == latest.attachedOneShotNote &&
                    receipts.receiptNoteVersions[receipt.requestId] == noteVersion) {
                    state.update { it.copy(director = it.director.copy(oneShotDirectorNote = "")) }
                    noteVersion++
                }
                val result = latest.copy(attachedOneShotNote = "")
                state.update {
                    it.copy(session = it.session.copy(pendingReceipts = it.session.pendingReceipts + (receipt.requestId to result)))
                }
                gateway.savePendingReceipts(receipt.projectId, state.value.session.pendingReceipts.values.toList())
                return result
            }
            override fun noteVersionFor(projectId: String) = noteVersion
            override fun removeLightboxItems(cur: TheaterUiState, predicate: (LightboxItem) -> Boolean) = cur
            override fun showLightbox(imageUrl: String, title: String, sceneId: String?, galleryFile: String?) = Unit
            override fun updateComposerText(text: String) {
                host.draftVersion++
                draft.value = text
            }
        })
        val streaming = StreamingCoordinator({}, {}, { null }, { _, _, _, _ -> emptyFlow() }, {},
            onActivityChanged = { meta -> state.update { it.copy(session = it.session.copy(activeStream = meta)) } })
        val receipts: ReceiptSyncCoordinator = ReceiptSyncCoordinator(host, gateway, streaming)
        val send = SendOrchestrator(host, gateway, streaming, receipts)
        init {
            host.activeProjectId = "p"
            host.loadedLocalProject = "p"
            host.desiredSessionId = "s"
            host.desiredSource = "app"
            scope.launch(start = CoroutineStart.UNDISPATCHED) { streaming.liveState.collect { statuses += it.status } }
        }
        fun start(archive: Boolean) {
            if (archive) send.saveArchiveAndStartNewSession() else send.sendMessage(null)
        }
        val theater get() = requireNotNull(state.value.session.theater)

        fun receipt() = state.value.session.pendingReceipts.values.single()
        fun assertReleased() {
            assertNull(send.currentStreamRequestId)
            assertFalse(state.value.session.isStreaming)
            assertFalse(streaming.liveState.value.active)
        }
    }

    @Test fun normalSuccessConsumesNotesAndDraftAndMergesAnswer() = runTest {
        val h = Harness(this)
        h.gateway.source = flowOf(session(), ChatStreamEvent.Delta("回答"), done("回答"))
        h.send.sendMessage(null)
        runCurrent()
        assertEquals("", h.draft.value)
        assertEquals("", h.state.value.director.oneShotDirectorNote)
        assertTrue(h.state.value.session.pendingReceipts.isEmpty())
        assertTrue(h.gateway.disk["p"].orEmpty().isEmpty())
        assertEquals("回答", h.theater.messages.last().text)
        assertTrue(h.gateway.calls.indexOf("options") < h.gateway.calls.indexOfFirst { it.startsWith("stream:") })
        assertEquals(1, h.quotaRefreshes)
        assertEquals(1, h.ledgerRefreshes)
        h.assertReleased()
    }

    @Test fun archiveUsesSamePersistenceAndOrderedThreeStepPipelineWithoutTouchingDraft() = runTest {
        val h = Harness(this)
        h.gateway.source = flow {
            emit(session())
            emit(ChatStreamEvent.Status("saving", "写入磁盘"))
            delay(1)
            emit(done())
        }
        h.gateway.onArchive = { delay(1) }
        h.gateway.create = {
            delay(1)
            CreateSessionResponse(ok = true, session = UnifiedSession(id = "new", source = "app"))
        }
        h.send.saveArchiveAndStartNewSession()
        runCurrent()
        assertEquals("1/3 写入磁盘", h.streaming.liveState.value.status)
        advanceTimeBy(1)
        runCurrent()
        assertEquals("2/3 正在开启空白新局…", h.streaming.liveState.value.status)
        advanceTimeBy(1)
        runCurrent()
        assertEquals("3/3 正在归档旧章节…", h.streaming.liveState.value.status)
        assertTrue(h.streaming.liveState.value.active)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf("colophon", "create:上一轮正文", "archive:s:true"), h.gateway.calls.filter {
            it == "colophon" || it.startsWith("archive:") || it.startsWith("create:")
        })
        assertEquals(1, h.gateway.cards.size)
        val steps = h.statuses.filter { it.startsWith("1/3") || it.startsWith("2/3") || it.startsWith("3/3") }.map { it.take(3) }.distinct()
        assertEquals(listOf("1/3", "2/3", "3/3"), steps)
        assertEquals("我的草稿", h.draft.value)
        assertEquals("慢一些", h.state.value.director.oneShotDirectorNote)
        assertEquals("new", h.host.desiredSessionId)
        assertEquals("app", h.host.desiredSource)
        assertTrue("options" in h.gateway.calls)
        assertFalse(h.gateway.calls.any { it.startsWith("stream:") && !it.contains("((存档))") })
        assertTrue(h.gateway.disk["p"].orEmpty().isEmpty())
        h.assertReleased()
    }

    @Test fun archiveRequiresNonemptyBodyAndSuccessfulDiskConfirmation() = runTest {
        for (terminal in listOf(done(updated = false), done(text = ""))) {
            val h = Harness(this)
            h.gateway.source = flowOf(session(), terminal)
            h.start(true)
            runCurrent()
            assertTrue(h.gateway.cards.isEmpty())
            assertFalse(h.gateway.calls.any { it.startsWith("archive:") || it.startsWith("create:") })
            assertEquals("s", h.host.desiredSessionId)
            assertEquals("我的草稿", h.draft.value)
            h.assertReleased()
        }
    }

    @Test fun duplicateBothEntrypointsRetainReceiptAndVerifyWithoutResending() = runTest {
        for (archive in listOf(false, true)) {
            val h = Harness(this)
            h.gateway.source = flow { throw DuplicateChatRequestException("IN_PROGRESS", "s", "", "已受理") }
            h.start(archive)
            runCurrent()
            assertEquals(SendReceiptStatus.NEEDS_VERIFICATION, h.receipt().status)
            assertTrue("verify" in h.gateway.calls)
            assertFalse("deleteOptions" in h.gateway.calls)
            assertEquals(1, h.gateway.calls.count { it.startsWith("stream:") })
            assertTrue(h.gateway.disk["p"].orEmpty().isNotEmpty())
            h.assertReleased()
        }
    }

    @Test fun unconfirmedTransportBothEntrypointsVerifyInsteadOfMarkingRetryable() = runTest {
        for (archive in listOf(false, true)) {
            val h = Harness(this)
            h.gateway.source = flow { throw UnconfirmedSendIOException("已发请求头") }
            h.start(archive)
            runCurrent()
            assertEquals(SendReceiptStatus.NEEDS_VERIFICATION, h.receipt().status)
            assertTrue("verify" in h.gateway.calls)
            assertFalse("deleteNotes" in h.gateway.calls)
            h.assertReleased()
        }
    }

    @Test fun prematureEofEvenWithoutSessionFrameNeedsVerification() = runTest {
        for (archive in listOf(false, true)) {
            val h = Harness(this)
            h.gateway.source = emptyFlow()
            h.start(archive)
            runCurrent()
            assertEquals(SendReceiptStatus.NEEDS_VERIFICATION, h.receipt().status)
            assertTrue("verify" in h.gateway.calls)
            h.assertReleased()
        }
    }

    @Test fun oversizedFrameBeforeSessionAcknowledgementStillRequiresVerification() = runTest {
        val h = Harness(this)
        h.gateway.source = flow { throw SseFrameLimitException("too large") }
        h.start(false)
        runCurrent()
        assertEquals(SendReceiptStatus.NEEDS_VERIFICATION, h.receipt().status)
        assertEquals(1, h.gateway.calls.count { it.startsWith("stream:") })
        assertEquals(1, h.gateway.calls.count { it == "verify" })
        h.assertReleased()
    }

    @Test fun provenPreConnectionFailureRestoresNormalDraftAndPinsButPreservesArchiveDraft() = runTest {
        for (archive in listOf(false, true)) {
            val h = Harness(this)
            val before = h.theater.messages
            h.gateway.source = flow { throw IOException("连接未建立") }
            h.start(archive)
            runCurrent()
            assertEquals(SendReceiptStatus.FAILED_RETRYABLE, h.receipt().status)
            assertEquals("我的草稿", h.draft.value)
            assertEquals(setOf("lore"), h.state.value.director.pinnedLoreCardIds)
            assertEquals(before, h.theater.messages)
            assertFalse("verify" in h.gateway.calls)
            h.assertReleased()
        }
    }

    @Test fun errorFrameRollbackPolicyIsIdenticalForNormalAndArchive() = runTest {
        for (archive in listOf(false, true)) for (rollback in listOf(false, true)) {
            val h = Harness(this)
            h.gateway.source = flowOf(session(), ChatStreamEvent.Error("失败", rolledBack = rollback))
            h.start(archive)
            runCurrent()
            assertEquals(if (rollback) SendReceiptStatus.FAILED_RETRYABLE else SendReceiptStatus.NEEDS_VERIFICATION, h.receipt().status)
            assertEquals(!rollback, "verify" in h.gateway.calls)
            if (rollback || archive) assertEquals("我的草稿", h.draft.value)
            if (rollback) assertEquals(listOf("story"), h.theater.messages.map { it.id })
            h.assertReleased()
        }
    }

    @Test fun reservationRejectsSendAndArchiveUntilFirstTransactionReleasesIt() = runTest {
        val h = Harness(this)
        val gate = CompletableDeferred<Unit>()
        h.gateway.source = flow {
            emit(session())
            gate.await()
            emit(done())
        }
        h.start(false)
        runCurrent()
        val owner = h.send.currentStreamRequestId
        assertNotNull(owner)
        h.send.sendMessage("第二条")
        h.start(true)
        val rejected = h.send.executeStreamTurn(StreamTurnSpec(SendReceipt("second", "p", "s", "local", "第二条", SendReceiptStatus.SENDING)))
        assertEquals(StreamTurnOutcome.Rejected, rejected)
        h.send.resetStream("wrong-owner")
        assertEquals(owner, h.send.currentStreamRequestId)
        assertEquals(1, h.gateway.calls.count { it.startsWith("stream:") })
        gate.complete(Unit)
        runCurrent()
        h.assertReleased()
        h.gateway.source = flowOf(session(), done())
        h.send.sendMessage("第二条")
        runCurrent()
        assertEquals(2, h.gateway.calls.count { it.startsWith("stream:") })
        h.assertReleased()
    }

    @Test fun createdSessionSelectionIsAtomicAndNavigationGuarded() = runTest {
        for (navigate in listOf(false, true)) for (readOnly in listOf(false, true)) {
            val h = Harness(this)
            h.state.update { it.copy(session = it.session.copy(theater = requireNotNull(it.session.theater).copy(
                activeSessionId = if (readOnly) "desktop" else "",
                activeSource = if (readOnly) "desktop" else "app",
                canSend = !readOnly,
            ))) }
            val gate = CompletableDeferred<Unit>()
            h.gateway.create = {
                gate.await()
                CreateSessionResponse(ok = true, session = UnifiedSession(id = "new", source = "app"))
            }
            h.gateway.source = flowOf(session("new"), done())
            h.start(false)
            runCurrent()
            assertTrue(h.receipt().sessionId.isBlank())
            if (navigate) {
                h.host.navigationId++
                h.host.desiredSessionId = "elsewhere"
                h.host.desiredSource = "desktop"
            }
            gate.complete(Unit)
            runCurrent()
            assertEquals(if (navigate) "elsewhere" else "new", h.host.desiredSessionId)
            assertEquals(if (navigate) "desktop" else "app", h.host.desiredSource)
            assertEquals(!navigate, "new" in h.loaded)
            if (navigate) assertEquals("我的草稿", h.draft.value)
            h.assertReleased()
        }
    }

    @Test fun cancellationPersistsVerificationInNonCancellableAndReleasesOwner() = runTest {
        for (archive in listOf(false, true)) {
            val h = Harness(this)
            h.gateway.source = flow {
                emit(session())
                awaitCancellation()
            }
            h.start(archive)
            runCurrent()
            requireNotNull(h.send.streamJob).cancelAndJoin()
            assertEquals(SendReceiptStatus.NEEDS_VERIFICATION, h.receipt().status)
            assertEquals(SendReceiptStatus.NEEDS_VERIFICATION, h.gateway.disk.getValue("p").single().status)
            h.assertReleased()
        }
    }

    @Test fun editsMadeWhileSendingSurviveRollbackAndNoteConsumption() = runTest {
        val h = Harness(this)
        val gate = CompletableDeferred<Unit>()
        h.gateway.source = flow {
            gate.await()
            emit(session())
            emit(ChatStreamEvent.Error("回滚", rolledBack = true))
        }
        h.start(false)
        runCurrent()
        h.host.updateComposerText("用户新写的草稿")
        h.noteVersion++
        h.state.update { it.copy(director = it.director.copy(oneShotDirectorNote = "新便笺")) }
        gate.complete(Unit)
        runCurrent()
        assertEquals("用户新写的草稿", h.draft.value)
        assertEquals("新便笺", h.state.value.director.oneShotDirectorNote)
        h.assertReleased()
    }

    @Test fun cancelledArchiveNeverRunsPostPipeline() = runTest {
        val h = Harness(this)
        h.gateway.source = flowOf(session(), ChatStreamEvent.Cancelled("s", "部分"))
        h.start(true)
        runCurrent()
        assertTrue(h.gateway.cards.isEmpty())
        assertFalse(h.gateway.calls.any { it.startsWith("archive:") || it.startsWith("create:") })
        assertEquals("我的草稿", h.draft.value)
        h.assertReleased()
    }

    @Test fun snapshotAcknowledgementAlsoConsumesNoteAndGuardsDisconnect() = runTest {
        val h = Harness(this)
        h.gateway.source = flow {
            emit(ChatStreamEvent.Snapshot("", "s", "", "model", "部分", "", 1))
            throw IOException("断流")
        }
        h.start(false)
        runCurrent()
        assertEquals(SendReceiptStatus.NEEDS_VERIFICATION, h.receipt().status)
        assertEquals("", h.state.value.director.oneShotDirectorNote)
        h.assertReleased()
    }
    @Test fun directKernelReportsCompletionAndRunsHookBeforeReleasingSlot() = runTest {
        val h = Harness(this)
        h.gateway.source = flowOf(session(), done())
        var hookRan = false
        val receipt = SendReceipt("direct", "p", "s", "local", "输入", SendReceiptStatus.SENDING)
        val outcome = h.send.executeStreamTurn(StreamTurnSpec(receipt)) { completed ->
            hookRan = true
            assertEquals("direct", h.send.currentStreamRequestId)
            assertEquals("已经存档", completed.doneText)
            assertFalse(completed.cancelled)
            assertTrue(h.state.value.session.pendingReceipts.isEmpty())
        }
        assertTrue(hookRan)
        assertTrue(outcome is StreamTurnOutcome.Completed)
        assertEquals("我的草稿", h.draft.value)
        h.assertReleased()
    }

    @Test fun unauthorizedAndMismatchedReceiptsNeverPermitBlindDuplicateSend() = runTest {
        for (archive in listOf(false, true)) for (mismatch in listOf(false, true)) {
            val h = Harness(this)
            h.gateway.source = flow {
                if (mismatch) emit(session().copy(requestId = "other-request"))
                else throw GatewayAuthException("失效密钥")
            }
            h.start(archive)
            runCurrent()
            if (mismatch) {
                assertEquals(SendReceiptStatus.NEEDS_VERIFICATION, h.receipt().status)
                assertTrue("verify" in h.gateway.calls)
            } else {
                assertEquals(AppRoute.PAIRING, h.state.value.route)
                assertEquals(SendReceiptStatus.FAILED_RETRYABLE, h.receipt().status)
            }
            h.assertReleased()
        }
    }

    @Test fun swipeAndEditLastUseSharedKernelAndRetainUnsentDraft() = runTest {
        val h = Harness(this)
        h.gateway.source = flowOf(session(), done("改写"))
        h.send.swipeRegenerateLastTurn()
        runCurrent()
        assertEquals("我的草稿", h.draft.value)
        assertEquals(1, h.theater.messages.size)
        assertEquals("改写", h.theater.messages.single().text)
        val user = TheaterMessage(id = "user", role = "user", text = "原发言")
        h.state.update { it.copy(session = it.session.copy(theater = requireNotNull(it.session.theater).copy(
            messages = listOf(user, TheaterMessage(id = "answer", role = "assistant", text = "旧回答")))))}
        h.send.startEditLastUserMessage(user)
        assertEquals("原发言", h.draft.value)
        h.host.updateComposerText("新发言")
        h.gateway.source = flowOf(session(), done("新回答"))
        h.send.sendMessage(null)
        runCurrent()
        assertEquals(listOf("新发言", "新回答"), h.theater.messages.map { it.text })
        assertTrue(h.gateway.calls.any { it.endsWith(":swipe") })
        assertTrue(h.gateway.calls.any { it.endsWith(":edit_last") })
        assertNull(h.state.value.session.editingLastUserMsgId)
        h.assertReleased()
    }

    @Test fun acceptedIncompleteAndUnknownStatusesBlockModelRetryAndKeepReceipt() = runTest {
        for (status in listOf("accepted_incomplete", "queued", "future_status")) {
            val h = Harness(this)
            val receipt = SendReceipt("retry", "p", "s", "local", "原消息",
                SendReceiptStatus.FAILED_RETRYABLE, attachedOneShotNote = "慢一些")
            h.receipts.recordReceiptMeta(receipt)
            h.receipts.storeReceipt(receipt)
            h.gateway.verify = { RequestStatusResponse(ok = true, requestId = it, status = status) }
            h.send.retryPendingSendWithModel("retry", "replacement")
            runCurrent()
            assertEquals(SendReceiptStatus.NEEDS_VERIFICATION, h.receipt().status)
            assertEquals(SendReceiptStatus.NEEDS_VERIFICATION, h.gateway.disk.getValue("p").single().status)
            assertFalse(h.gateway.calls.any { it.startsWith("stream:") || it.startsWith("bind:") })
            assertTrue(h.toasts.contains("该条消息已受理或状态未明，请稍后核验，已阻止重复发送"))
            if (status == "accepted_incomplete") {
                assertEquals("", h.receipt().attachedOneShotNote)
                assertEquals("", h.state.value.director.oneShotDirectorNote)
                assertEquals("已受理，回复尚未完整落盘", h.receipt().errorDetail)
            } else assertEquals("慢一些", h.state.value.director.oneShotDirectorNote)
            h.assertReleased()
        }
    }

    @Test fun onlyExplicitUnacceptedStatusesAllowModelRetry() = runTest {
        for (status in listOf("unknown", "not_found", "failed", "rolled_back")) {
            val h = Harness(this)
            h.receipts.storeReceipt(SendReceipt("retry", "p", "s", "local", "原消息", SendReceiptStatus.NEEDS_VERIFICATION))
            h.gateway.verify = { RequestStatusResponse(ok = true, requestId = it, status = status) }
            h.gateway.source = flow {
                assertEquals("replacement", h.gateway.options["retry"]?.model)
                emit(session())
                emit(done())
            }
            h.send.retryPendingSendWithModel("retry", "replacement")
            runCurrent()
            assertEquals(1, h.gateway.calls.count { it == "bind:replacement" })
            assertEquals(1, h.gateway.calls.count { it.startsWith("stream:") })
            assertTrue(h.state.value.session.pendingReceipts.isEmpty())
            h.assertReleased()
        }
    }

    @Test fun openingRetryRecoversFromNonModelsSheetAndPreservesExistingModelsTab() = runTest {
        val h = Harness(this)
        h.receipts.storeReceipt(SendReceipt("retry", "p", "s", "local", "原消息", SendReceiptStatus.NEEDS_VERIFICATION))
        for (sheet in listOf(SheetState.None, SheetState.Suggest, SheetState.Models(ModelsTab.RELAY))) {
            h.state.update { it.copy(reader = it.reader.copy(sheet = sheet)) }
            h.send.openRetryWithChannel("retry")
            val models = h.state.value.reader.sheet as SheetState.Models
            assertEquals("retry", models.retryRequestId)
            assertEquals(if (sheet is SheetState.Models) ModelsTab.RELAY else ModelsTab.OFFICIAL, models.initialTab)
        }
        h.state.update { it.copy(reader = it.reader.copy(sheet = SheetState.None),
            relay = it.relay.copy(relays = listOf(RelayProfile(id = "relay")))) }
        h.send.openRetryWithChannel("retry")
        assertEquals(SheetState.Models(ModelsTab.RELAY, "retry"), h.state.value.reader.sheet)
    }

    @Test fun cancelledArchiveRefreshesTheaterAndNeverStartsNewSession() = runTest {
        val h = Harness(this)
        h.gateway.source = flowOf(session(), ChatStreamEvent.Cancelled("s", "部分存档"))
        h.start(true)
        runCurrent()
        assertEquals(listOf("s"), h.loaded)
        assertFalse(h.gateway.calls.any { it.startsWith("archive:") || it.startsWith("create:") })
        assertTrue(h.state.value.session.pendingReceipts.isEmpty())
        h.assertReleased()
    }

    @Test fun cancellingCoroutineClearsGeneratingAndSchedulesAutomaticVerification() = runTest {
        for (archive in listOf(false, true)) {
            val h = Harness(this)
            h.gateway.source = flow {
                emit(session())
                h.state.update {
                    val next = requireNotNull(it.session.theater).copy(isGenerating = true, activeTaskId = "task")
                    it.copy(session = it.session.copy(theater = next))
                }
                awaitCancellation()
            }
            h.start(archive)
            runCurrent()
            assertTrue(h.theater.isGenerating)
            requireNotNull(h.send.streamJob).cancelAndJoin()
            assertFalse(h.theater.isGenerating)
            assertEquals("", h.theater.activeTaskId)
            assertEquals(SendReceiptStatus.NEEDS_VERIFICATION, h.receipt().status)
            advanceTimeBy(2500)
            runCurrent()
            assertEquals(1, h.gateway.calls.count { it == "verify" })
            h.assertReleased()
        }
    }

    @Test fun cancelledAutoVerifierCannotRemoveItsReplacement() = runTest {
        val h = Harness(this)
        h.receipts.storeReceipt(SendReceipt("retry", "p", "s", "local", "原消息", SendReceiptStatus.NEEDS_VERIFICATION))
        h.receipts.scheduleAutoVerify("retry")
        runCurrent()
        h.receipts.clearAllAutoVerifyJobs()
        h.receipts.scheduleAutoVerify("retry")
        runCurrent() // The cancelled predecessor now executes its finally block.
        h.receipts.scheduleAutoVerify("retry") // Must see the replacement and avoid another job.
        advanceTimeBy(2500)
        runCurrent()
        assertEquals(1, h.gateway.calls.count { it == "verify" })
        h.receipts.clearAllAutoVerifyJobs()
    }

}
