package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.model.*
import com.ye.zhijiantheater.ui.*
import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.savecore.SaveCore
import com.ye.zhijiantheater.data.vault.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.Assert.*
import org.junit.Test

class StandaloneTheaterFlowTest {
    @Test fun localChaptersSupportTurnEditing() {
        val user = TheaterMessage(id = "user", role = "user", text = "原句")
        val answer = TheaterMessage(id = "answer", role = "assistant", text = "正文")
        val theater = TheaterResponse(activeSessionId = "local_book", activeSource = "local",
            canSend = true, messages = listOf(user, answer))
        assertEquals(answer, TurnEditEligibility.lastAssistant(theater))
        assertTrue(TurnEditEligibility.canEditLastUser(theater, user))
    }

    @get:Rule val folder = TemporaryFolder()
    private val json = Json { ignoreUnknownKeys = true }
    private val model = "relay:fixture:story"

    @Test fun routerKeepsMacTrafficAndLocalSessionActionsOnTheirOwners() = runTest {
        var standalone = false
        fun endpoint(name: String) = object : SendGatewayPort by FakeSendGateway() {
            override suspend fun cancelChat(sessionId: String) = GenericOkResponse(true, name)
            override suspend fun selectSwipeVariant(sessionId: String, msgId: String, variantId: String) =
                SwipeSelectResponse(ok = true, text = name)
            override suspend fun getRequestStatus(sessionId: String, requestId: String) =
                RequestStatusResponse(ok = true, status = name)
        }
        val router = RoutingSendGateway(endpoint("online"), endpoint("standalone")) { standalone }
        assertEquals("online", router.getRequestStatus("mac", "r").status)
        assertEquals("standalone", router.getRequestStatus("local_book", "r").status)
        assertEquals("online", router.cancelChat("mac").error)
        assertEquals("standalone", router.cancelChat("local_book").error)
        assertEquals("standalone", router.selectSwipeVariant("local_book", "a", "v").text)
        standalone = true
        assertEquals("standalone", router.getRequestStatus("mac", "r").status)
        assertEquals("standalone", router.cancelChat("mac").error)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun switchingModeStopsPreviouslyQueuedMacVerification() = runTest {
        val harness = Phase2SendOrchestratorTest.Harness(this)
        val receipt = SendReceipt("r", "p", "mac", "m", "待确认", SendReceiptStatus.NEEDS_VERIFICATION)
        harness.receipts.storeReceipt(receipt)
        harness.receipts.scheduleAutoVerify("r")
        harness.state.update { it.copy(connection = it.connection.copy(standaloneMode = true)) }
        testScheduler.advanceTimeBy(3000)
        testScheduler.runCurrent()
        harness.receipts.verifyAllNeedsVerification()
        harness.receipts.resumeVisibleTask()
        testScheduler.runCurrent()
        assertFalse("verify" in harness.gateway.calls)
        assertEquals(receipt, harness.receipt())
    }

    @Test fun interruptedLocalReceiptsSettleAndCanRetry() = runTest {
        val h = Phase2SendOrchestratorTest.Harness(this)
        val sid = "local_book"
        h.state.update { it.copy(connection = it.connection.copy(standaloneMode = true),
            session = it.session.copy(theater = h.theater.copy(activeSessionId = sid, activeSource = "local"))) }
        val receipt = SendReceipt("missing", "p", sid, "m", "待确认", SendReceiptStatus.NEEDS_VERIFICATION)
        h.gateway.verify = { RequestStatusResponse(ok = true, status = if (it == "saved") "completed" else "failed") }
        h.receipts.storeReceipt(receipt.copy(requestId = "saved", text = "已落盘"))
        h.receipts.storeReceipt(receipt)
        h.send.sendMessage("待确认")
        assertTrue(TheaterEffect.ShowToast("该条消息结果待确认，正在核验本地状态以防重复推进…") in h.effects)
        h.receipts.verifyAllNeedsVerification()
        testScheduler.runCurrent()
        assertEquals(SendReceiptStatus.FAILED_RETRYABLE, h.receipt().status)
        assertEquals("missing", h.receipt().requestId)
        h.send.retryPendingSend("missing")
        testScheduler.runCurrent()
        assertTrue("stream:待确认:normal" in h.gateway.calls)
    }

    @Test fun runningLocalModelRetryLeavesReceiptForPolling() = runTest {
        val h = Phase2SendOrchestratorTest.Harness(this)
        h.state.update { it.copy(connection = it.connection.copy(standaloneMode = true)) }
        h.gateway.verify = { RequestStatusResponse(ok = true, status = "running") }
        val receipt = SendReceipt("r", "p", "local_s", "m", "续写", SendReceiptStatus.FAILED_RETRYABLE)
        h.receipts.storeReceipt(receipt)
        h.send.retryPendingSendWithModel("r", model)
        testScheduler.runCurrent()
        assertEquals(SendReceiptStatus.NEEDS_VERIFICATION, h.receipt().status)
        assertFalse(h.effects.filterIsInstance<TheaterEffect.ShowToast>().any { it.toString().contains("Mac") })
        h.assertReleased()
    }

    @Test fun unassignedReceiptCanRetryInStandaloneMode() {
        val receipt = SendReceipt("r", "p", "", "m", "开局", SendReceiptStatus.FAILED_RETRYABLE)
        assertTrue(receipt.belongsToMode(true))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun coldStartChecksLocalReceipt() = runTest {
        val h = Phase2SendOrchestratorTest.Harness(this)
        val dao = ChapterDao()
        val vault = buildVault(dao)
        val sid = requireNotNull(vault.createLocalSession("p", "本机", model, "").session).id
        vault.streamLocalTurn("p", sid, "已落盘", model, "saved").toList()
        h.state.update { it.copy(connection = it.connection.copy(standaloneMode = true),
            session = it.session.copy(theater = h.theater.copy(activeSource = "local", activeSessionId = sid))) }
        withContext(Dispatchers.Default.limitedParallelism(1)) {
            val uiScope = this
            val host = object : TheaterCoordinatorHost by h.host {
                override val scope = uiScope
                override fun effectiveModel() = model
            }
            val gateway = StandaloneSendGateway(h.gateway, vault) { "p" }
            val receipts = ReceiptSyncCoordinator(host, gateway, h.streaming)
            val send = SendOrchestrator(host, gateway, h.streaming, receipts)
            val saved = SendReceipt("saved", "p", sid, "m", "已落盘", SendReceiptStatus.NEEDS_VERIFICATION)
            receipts.storeReceipt(saved)
            receipts.storeReceipt(saved.copy(requestId = "missing", text = "待重试"))
            receipts.verifyAllNeedsVerification()
            withTimeout(5000) {
                host.state.first { state ->
                    val pending = state.session.pendingReceipts
                    "saved" !in pending && pending["missing"]?.status == SendReceiptStatus.FAILED_RETRYABLE
                }
            }
            send.retryPendingSend("missing")
            requireNotNull(send.streamJob).join()
            assertTrue(host.state.value.session.pendingReceipts.isEmpty())
            assertEquals(listOf("saved", "missing"), dao.nodes.filter { it.role == "assistant" }.map { it.requestId })
        }
    }

    @Test fun busyReconnectAndChapterOwnershipDuringSeal() = runTest {
        val localState = TheaterUiState(route = AppRoute.THEATER, connection = ConnectionState(standaloneMode = true))
        fun reconnect(state: TheaterUiState, slot: Boolean) =
            TheaterLoadLogic.applyBootstrap(state, BootstrapResponse(), offline = false, streamSlotBusy = slot)
        assertEquals(localState, reconnect(localState, true))
        for (route in listOf(AppRoute.THEATER, null)) {
            val pairing = localState.copy(route = AppRoute.PAIRING, pairingReturnRoute = route,
                isLoading = true, errorMessage = "旧错误", connection = localState.connection.copy(pendingPairUrl = "mac", pendingPairKey = "draft"))
            assertEquals(localState.copy(route = route ?: AppRoute.BOOKSHELF, pairingReturnRoute = null,
                isLoading = false, errorMessage = null), reconnect(pairing, true))
        }
        assertTrue(reconnect(localState.copy(session = SessionState(activeStream = ActiveStreamMeta(true))), false).connection.standaloneMode)
        assertTrue(reconnect(localState.copy(session = SessionState(swipeBusyMsgId = "a")), false).connection.standaloneMode)
        assertFalse(reconnect(localState, false).connection.standaloneMode)
        val h = Phase2SendOrchestratorTest.Harness(this)
        val local = FakeSendGateway()
        val router = RoutingSendGateway(h.gateway, local) { false }
        router.streamChat("p", "local_book", "本地剧情", null)
        val original = h.theater.copy(activeSource = "local")
        h.host.createNextSession(router, original, h.host.navigationId, "", model, "旧章", true)
        assertTrue("create:旧章" in local.calls)
        assertTrue("archive:s:true" in local.calls)
        assertTrue("stream:本地剧情:normal" in local.calls)
        assertTrue(h.gateway.calls.isEmpty())
    }

    @Test fun localSealWithNoNewTurnsCreatesSuccessor() = runTest {
        val h = Phase2SendOrchestratorTest.Harness(this)
        val sid = "local_current"
        h.state.update { it.copy(connection = it.connection.copy(standaloneMode = true),
            session = it.session.copy(theater = h.theater.copy(activeSource = "local", activeSessionId = sid))) }
        h.gateway.source = flowOf(com.ye.zhijiantheater.data.network.ChatStreamEvent.Done(sid, "", "", "没有新的剧情轮次",
            model, 0, null, archiveUpdated = false))
        h.send.saveArchiveAndStartNewSession()
        testScheduler.runCurrent()
        assertTrue(h.gateway.calls.any { it.startsWith("create:") })
        assertTrue("archive:$sid:true" in h.gateway.calls)
    }

    @Test fun metadataDuringGenerationSurvivesAtomicHeadAdvance() = runBlocking {
        val dao = ChapterDao()
        val entered = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val vault = buildVault(dao, beforeReply = {
            entered.complete(Unit)
            runBlocking { withTimeout(5000) { resume.await() } }
        })
        val sid = requireNotNull(vault.createLocalSession("p", "旧章节名", model, "").session).id
        val stream = async { vault.streamLocalTurn("p", sid, "剧情", model, "story").toList() }
        try {
            withTimeout(5000) { entered.await() }
            assertEquals("running", vault.localRequestStatus("p", sid, "story").status)
            assertTrue(vault.updateLocalSession("p", sid, "新章节名", true, "新模型").ok)
            assertEquals("", dao.rows.getValue(sid).headMsgId)
        } finally { resume.complete(Unit) }
        assertTrue(stream.await().last() is com.ye.zhijiantheater.data.network.ChatStreamEvent.Done)
        val row = dao.rows.getValue(sid)
        assertEquals("新章节名", row.title)
        assertTrue(row.archived)
        assertEquals("新模型", row.model)
        assertEquals(dao.nodes.last().msgId, row.headMsgId)
        assertEquals(2, row.messageCount)
        assertEquals(1, row.turns)
    }

    @Test fun navigationAndModeBoundaries() {
        assertEquals("local", SessionNavigationLogic.createdSession(1, 1, "p", "p", "s", "local")?.source)
        assertEquals("app", SessionNavigationLogic.createdSession(1, 1, "p", "p", "s", "")?.source)
        assertNull(SessionNavigationLogic.createdSession(1, 2, "p", "p", "s", "local"))
        val state = TheaterUiState(connection = ConnectionState(isOfflineCache = true,
            vaultSummary = VaultLocalSummary(encryptedCredentialCount = 1)),
            session = SessionState(theater = TheaterResponse(canSend = false)))
        assertTrue(state.isOfflineReadOnly && state.connection.canEnterStandalone)
        val local = state.copy(connection = state.connection.copy(standaloneMode = true))
        assertFalse(local.isOfflineReadOnly)
        assertFalse(local.afterGatewaySwitch().connection.standaloneMode)
        val profile = RelayProfile(id = "fixture", enabled = true, models = listOf("story", "second"))
        assertEquals(model, standaloneModel("official", listOf(profile)))
        assertEquals(model, standaloneModel("relay:fixture:removed", listOf(profile)))
        assertEquals("relay:fixture:second", standaloneModel("relay:fixture:second", listOf(profile)))
        assertNull(standaloneModel(model, listOf(profile.copy(enabled = false))))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun syncedChapterToImmutableTurnsAndSealedSuccessor() = runTest {
        val harness = Phase2SendOrchestratorTest.Harness(this)
        val dao = ChapterDao()
        val vault = buildVault(dao)
        // Real IO and timeout clocks, with serialized UI actions as in viewModelScope.
        withContext(Dispatchers.Default.limitedParallelism(1)) {
            val uiScope = this
            val host = object : TheaterCoordinatorHost by harness.host {
                override val scope = uiScope
                override fun effectiveModel() = model
                override suspend fun loadTheaterInternal(projectId: String, sessionId: String?, source: String?,
                    silent: Boolean, overrideLimit: Int?): Boolean {
                    val view = requireNotNull(vault.readStandaloneTheater(projectId, sessionId, source, 80))
                    state.update { it.copy(session = it.session.copy(theater = view)) }
                    return true
                }
                override fun refreshTheater(silent: Boolean) {
                    scope.launch { loadTheaterInternal("p", desiredSessionId, desiredSource, silent) }
                }
            }
            host.state.update { it.copy(connection = it.connection.copy(standaloneMode = true, isOfflineCache = true)) }
            host.loadTheaterInternal("p", "synced", "app", false)
            assertFalse(harness.theater.canSend)
            val local = StandaloneSendGateway(harness.gateway, vault) { "p" }
            assertFalse(local.updateSession("synced", "app", archived = true).ok)
            val online = FakeSendGateway()
            val router = RoutingSendGateway(online, local) { host.state.value.connection.standaloneMode }
            val receipts = ReceiptSyncCoordinator(host, router, harness.streaming)
            val send = SendOrchestrator(host, router, harness.streaming, receipts)
            val live = mutableListOf<String>()
            val watcher = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                harness.streaming.liveState.collect { if (it.active) live += it.text }
            }
            try {
                send.sendMessage("推开门")
                requireNotNull(send.streamJob).join()
                val sid = harness.theater.activeSessionId
                assertTrue(sid.startsWith("local_"))
                assertEquals("local", host.desiredSource)
                assertEquals(listOf("推开门", "第一幕"), harness.theater.messages.map { it.text })
                assertTrue("第一" in live)
                val original = dao.nodes.toList()
                send.swipeRegenerateLastTurn()
                requireNotNull(send.streamJob).join()
                val rewritten = harness.theater.messages.last()
                assertEquals(2, rewritten.variants.size)
                assertEquals(original, dao.nodes.take(original.size))
                val beforeSelect = dao.nodes.toList()
                send.selectMessageVariant(rewritten, original.last().msgId)
                host.state.first { it.session.swipeBusyMsgId == null && it.session.theater?.messages?.last()?.id == original.last().msgId }
                assertEquals(beforeSelect, dao.nodes)
                assertEquals(original.last().msgId, dao.rows.getValue(sid).headMsgId)
                send.startEditLastUserMessage(harness.theater.messages.first())
                assertEquals("推开门", harness.draft.value)
                host.updateComposerText("轻轻敲门")
                send.sendMessage()
                requireNotNull(send.streamJob).join()
                assertEquals("轻轻敲门", harness.theater.messages.first().text)
                assertEquals(3, harness.theater.messages.last().variants.size)
                assertEquals(beforeSelect, dao.nodes.take(beforeSelect.size))
                send.sendQuickSave()
                requireNotNull(send.streamJob).join()
                assertEquals(2, dao.book.version)
                val firstSave = dao.currentArchiveSnapshot("p")
                assertEquals("completed", local.getRequestStatus(sid, firstSave.opId).status)
                send.sendMessage("走进房间")
                requireNotNull(send.streamJob).join()
                send.saveArchiveAndStartNewSession()
                requireNotNull(send.streamJob).join()
                val head = dao.currentArchiveSnapshot("p")
                assertEquals(firstSave.rev, head.parentRev)
                assertEquals(SaveCore.canonicalRev(json.decodeFromString<Map<String, String>>(head.filesJson)), head.rev)
                assertEquals(3, dao.book.version)
                assertTrue(dao.rows.getValue(sid).archived)
                assertFalse(dao.rows.getValue("synced").archived)
                assertTrue(harness.theater.activeSessionId.startsWith("local_") && harness.theater.activeSessionId != sid)
                assertEquals("local", harness.theater.activeSource)
                assertTrue(harness.theater.messages.isEmpty())
                assertEquals(1, harness.gateway.cards.size)
                assertTrue(online.calls.isEmpty())
                assertEquals(0, harness.quotaRefreshes + harness.ledgerRefreshes)
                assertTrue(host.state.value.session.pendingReceipts.isEmpty())
            } finally { watcher.cancel() }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun vaultToggleChecksExportAndKeepsLocalSelectionOnExit() = runTest {
        val harness = Phase2SendOrchestratorTest.Harness(this)
        val dao = ChapterDao()
        val vault = buildVault(dao)
        val localId = requireNotNull(vault.createLocalSession("p", "本机", model, "").session).id
        withContext(Dispatchers.Default.limitedParallelism(1)) {
            val uiScope = this
            val host = object : TheaterCoordinatorHost by harness.host {
                override val scope = uiScope
            }
            val selected = mutableListOf<String>()
            val bindings = mutableMapOf<String, String>()
            var slotBusy = false
            val toggle = VaultCoordinator(vault, host, { selected.add(it) }, { pid, id -> bindings[pid] = id }, { slotBusy })
            host.desiredSource = "local"
            host.desiredSessionId = localId
            host.state.update { it.copy(connection = it.connection.copy(isOfflineCache = true),
                session = it.session.copy(theater = harness.theater.copy(activeSessionId = localId, activeSource = "local", canSend = false))) }
            toggle.setStandaloneMode(true)
            coroutineContext.job.children.toList().joinAll()
            assertTrue(host.state.value.connection.standaloneMode)
            assertEquals(listOf(model), selected)
            assertEquals(model, bindings["p"])
            assertEquals("fixture", host.state.value.relay.relays.single().id)
            assertEquals(1, host.state.value.connection.vaultSummary.encryptedCredentialCount)
            assertEquals(localId, harness.loaded.single())
            host.state.update { it.copy(session = it.session.copy(swipeBusyMsgId = "busy")) }
            toggle.setStandaloneMode(false)
            assertEquals("请先等待或停止当前生成", harness.toasts.last())
            host.state.update { it.copy(session = it.session.copy(swipeBusyMsgId = null)) }
            slotBusy = true
            toggle.setStandaloneMode(false)
            assertTrue(host.state.value.connection.standaloneMode)
            slotBusy = false
            toggle.setStandaloneMode(false)
            assertEquals(localId, host.desiredSessionId)
            assertTrue(host.state.value.isOfflineReadOnly)
            assertTrue("refresh" in harness.gateway.calls)
            val empty = VaultCoordinator(buildVault(ChapterDao(), export = false), host, {}, { _, _ -> })
            empty.setStandaloneMode(true)
            coroutineContext.job.children.toList().joinAll()
            assertFalse(host.state.value.connection.standaloneMode)
            assertFalse(host.state.value.connection.canEnterStandalone)
            assertTrue(harness.toasts.last().contains("暂无可用中转配置"))
        }
    }

    private suspend fun buildVault(dao: ChapterDao, export: Boolean = true, beforeReply: () -> Unit = {}) =
        standaloneTestVault(folder, dao, export = export, beforeReply = beforeReply)
}
