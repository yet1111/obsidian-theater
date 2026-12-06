package com.ye.zhijiantheater.ui

import com.ye.zhijiantheater.ZhijianApp
import com.ye.zhijiantheater.data.local.ConnectionConfig
import com.ye.zhijiantheater.data.model.TheaterMessage
import com.ye.zhijiantheater.data.network.ChatStreamEvent
import com.ye.zhijiantheater.data.prologue.PrologueCatalog
import com.ye.zhijiantheater.data.relay.*
import com.ye.zhijiantheater.data.workspace.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.withLock

internal class LocalWorkspaceCoordinator(private val app: ZhijianApp, private val host: TheaterCoordinatorHost,
    private val controller: TheaterController, private val streaming: StreamingCoordinator,
    private val control: StreamTurnControl, private val connection: ConnectionCoordinator,
    private val refreshVaultSummary: () -> Unit, private val openNotification: (String, String?) -> Unit,
    private val leaveRelayWorkspace: () -> Unit) {
    private val vault get() = app.vaultRepository
    private val prefs get() = app.prefs
    private val state get() = host.state
    var initializationJob: Job? = null
    private var testJob: Job? = null
    private val byokSession = ByokWizardSessionTracker()

    fun initialize(pendingProjectId: String?, pendingSessionId: String?) {
        if (initializationJob != null) {
            if (!pendingProjectId.isNullOrBlank()) host.scope.launch {
                initializationJob?.join()
                if (state.value.connection.isLocalWorkspace) controller.openNovel(pendingProjectId, pendingSessionId)
                else openNotification(pendingProjectId, pendingSessionId)
            }
            return
        }
        val nav = host.navigationId
        initializationJob = launchStartup {
            val cfg = prefs.current()
            val id = prefs.ensureLocalWorkspaceId()
            val decision = WorkspaceRoutingLogic.resolveStartupWorkspace(AppEdition.allowMacGateway, cfg.accessKey,
                cfg.gatewayId, id, cfg.activeWorkspaceMode)
            if (nav != host.navigationId) return@launchStartup
            when (val workspace = decision.workspace) {
                is Workspace.Local -> startLocal(workspace, cfg, pendingProjectId, pendingSessionId)
                is Workspace.Mac -> {
                    app.workspaceHolder.set(workspace)
                    app.mdnsDiscovery.start()
                    app.gatewayClient.syncCredentialsFromPrefs()
                    refreshVaultSummary()
                    if (nav != host.navigationId) return@launchStartup
                    state.update { it.copy(connection = it.connection.copy(config = cfg, workspace = workspace)) }
                    controller.probeUsbQuick()
                    if (decision.enterPairing) state.update { it.copy(route = AppRoute.PAIRING, isLoading = false) }
                    else controller.loadBookshelf(autoOpenProjectId = pendingProjectId, autoOpenSessionId = pendingSessionId)
                }
            }
        }
    }

    private fun launchStartup(block: suspend () -> Unit) = host.scope.launch {
        try { block() }
        catch (ce: CancellationException) { throw ce }
        catch (error: Exception) {
            state.update { it.copy(route = AppRoute.BOOKSHELF, isLoading = false, errorMessage = error.message ?: "书架载入失败") }
        }
    }

    fun enterLocalWorkspace() {
        if (state.value.connection.isLocalWorkspace || state.value.isLoading || state.value.session.isStreaming) return
        leaveRelayWorkspace()
        host.navigationId++
        initializationJob = launchStartup {
            state.update { it.copy(isLoading = true) }
            prefs.setActiveWorkspaceMode("local")
            app.mdnsDiscovery.stop()
            startLocal(Workspace.Local(prefs.ensureLocalWorkspaceId()), prefs.current(), null, null, autoOpen = false)
        }
    }

    fun enterMacWorkspace() {
        if (!AppEdition.allowMacGateway || !state.value.connection.isLocalWorkspace) return
        if (state.value.isLoading || state.value.session.isStreaming) return
        leaveRelayWorkspace()
        host.navigationId++
        val nav = host.navigationId
        initializationJob = launchStartup {
            val cfg = prefs.current()
            if (cfg.accessKey.isBlank()) {
                controller.openPairingScreen()
                return@launchStartup
            }
            state.update { it.copy(isLoading = true, errorMessage = null) }
            prefs.setActiveWorkspaceMode("mac")
            val workspace = Workspace.Mac(cfg.gatewayId)
            app.workspaceHolder.set(workspace)
            app.mdnsDiscovery.start()
            app.gatewayClient.syncCredentialsFromPrefs()
            refreshVaultSummary()
            if (nav != host.navigationId) return@launchStartup
            state.update { cur ->
                cur.copy(
                    connection = cur.connection.copy(
                        config = cfg.copy(activeWorkspaceMode = "mac"),
                        workspace = workspace,
                        novels = emptyList(),
                        models = emptyList(),
                        standaloneMode = false,
                        isOfflineCache = false,
                    ),
                    reader = if (cur.reader.sheet == SheetState.StudySettings) {
                        cur.reader.copy(sheet = SheetState.None)
                    } else cur.reader,
                    relay = RelayState(),
                    errorMessage = null,
                )
            }
            controller.probeUsbQuick()
            controller.loadBookshelf(refreshModels = true)
            host.showToast("已切回 Mac 工作区")
        }
    }

    private suspend fun startLocal(workspace: Workspace.Local, cfg: ConnectionConfig, pending: String?,
        session: String?, autoOpen: Boolean = true) {
        app.workspaceHolder.set(workspace)
        state.update { cur -> cur.copy(
            connection = cur.connection.copy(workspace = workspace, config = cfg, standaloneMode = true, isOfflineCache = false),
            relay = if (cur.connection.workspace == workspace) cur.relay else RelayState(),
            errorMessage = null,
        ) }
        val nav = host.navigationId
        vault.ensureProloguesSeeded()
        if (!connection.loadLocalShelf(nav)) return
        val project = PrologueCatalog.startupProject(cfg.prologueSeededVersion, pending)
        if (cfg.prologueSeededVersion < PrologueCatalog.CURRENT_SEED_VERSION)
            prefs.setPrologueSeededVersion(PrologueCatalog.CURRENT_SEED_VERSION)
        if (autoOpen && project != null && nav == host.navigationId) controller.openNovel(project, session.takeIf { pending == project })
    }

    fun selectPrologueChoice(choiceId: String) {
        val prologue = state.value.session.prologueStatus ?: return
        val choice = prologue.choices.firstOrNull { it.id == choiceId } ?: return
        if (prologue.handedOff) return
        val pid = prologue.bookId
        val sid = prologue.sessionId
        val request = UUID.randomUUID().toString()
        if (!host.isSessionVisible(pid, sid) || !control.reserveStream(request, pid, sid)) return
        val previewId = "u_$request"
        appendOptimisticChoiceMessage(pid, sid, previewId, request, choice.playerText)
        control.streamJob = host.scope.launch {
            var settled = false
            try {
                streaming.collect(pid, sid, request, vault.playPrologueChoice(pid, sid, choiceId, request),
                    keepActiveOnComplete = true) { event ->
                    if (event is ChatStreamEvent.Done && host.isSessionVisible(pid, sid)) {
                        settled = true
                        host.loadTheaterInternal(pid, sid, "local", silent = true)
                        if (state.value.connection.config.vibrateDone) host.emitEffect(TheaterEffect.TriggerLightHaptic)
                    }
                }
            } catch (ce: CancellationException) { throw ce }
            catch (error: Exception) { host.showToast(error.message ?: "序章回放失败") }
            finally {
                if (!settled) removeOptimisticChoiceMessage(pid, sid, previewId)
                control.resetStream(request)
            }
        }
    }

    private fun appendOptimisticChoiceMessage(pid: String, sid: String, previewId: String, request: String, text: String) {
        if (text.isBlank()) return
        val now = System.currentTimeMillis()
        val bubble = TheaterMessage(
            id = previewId,
            role = "user",
            text = text,
            time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(now)),
            tsMs = now,
            model = "prologue",
            requestId = request,
        )
        state.update { current ->
            val th = current.session.theater?.takeIf { it.project.id == pid && it.activeSessionId == sid }
                ?: return@update current
            val next = th.messages.filterNot { it.id == previewId || it.requestId == request } + bubble
            current.copy(session = current.session.copy(theater = th.copy(messages = next)))
        }
    }

    private fun removeOptimisticChoiceMessage(pid: String, sid: String, previewId: String) {
        state.update { current ->
            val th = current.session.theater?.takeIf { it.project.id == pid && it.activeSessionId == sid }
                ?: return@update current
            val next = th.messages.filterNot { it.id == previewId }
            if (next.size == th.messages.size) current
            else current.copy(session = current.session.copy(theater = th.copy(messages = next)))
        }
    }

    fun resetPrologueBook() {
        val prologue = state.value.session.prologueStatus ?: return
        val id = UUID.randomUUID().toString()
        if (!control.reserveStream(id, prologue.bookId, prologue.sessionId)) return
        host.scope.launch {
            try {
                if (vault.resetPrologueSession(prologue.bookId) && host.isSessionVisible(prologue.bookId, prologue.sessionId)) {
                    host.loadTheaterInternal(prologue.bookId, prologue.sessionId, "local", silent = true)
                    host.showToast("已回到序章开篇，可重新体验其他分支")
                }
            } catch (ce: CancellationException) { throw ce }
            catch (error: Exception) { host.showToast(error.message ?: "重读失败") }
            finally { control.resetStream(id) }
        }
    }

    fun openByokWizard() {
        byokSession.beginSession()
        clearByokTestState()
        host.emitEffect(TheaterEffect.OpenByokWizard)
    }

    fun closeByokWizard() {
        byokSession.endSession()
        clearByokTestState()
    }

    fun clearByokTestState() {
        testJob?.cancel()
        state.update { it.copy(relay = it.relay.copy(byokTestState = Async.Idle, actionError = null)) }
    }

    private fun validatedUrl(baseUrl: String, apiKey: String): String {
        when (val detection = ByokProviderCatalog.detectFromKey(apiKey)) {
            KeyDetectionResult.Empty -> error("请填写 API Key")
            is KeyDetectionResult.Invalid -> error(detection.reason)
            else -> Unit
        }
        return ByokProviderCatalog.validateBaseUrl(baseUrl, AppEdition.requireHttpsRelay).getOrThrow()
    }

    fun testByokConnection(protocol: String, baseUrl: String, apiKey: String) {
        clearByokTestState()
        state.update { it.copy(relay = it.relay.copy(byokTestState = Async.Loading())) }
        testJob = host.scope.launch {
            try {
                val result = vault.testAdhocRelay(protocol, validatedUrl(baseUrl, apiKey), apiKey.trim())
                ensureActive()
                state.update { it.copy(relay = it.relay.copy(byokTestState = Async.Success(result))) }
            } catch (ce: CancellationException) { throw ce }
            catch (error: Exception) {
                state.update { it.copy(relay = it.relay.copy(byokTestState = Async.Error(error.message ?: "请检查接口设置"))) }
            }
        }
    }

    fun saveByokProvider(name: String, protocol: String, baseUrl: String, apiKey: String, defaultModel: String,
        models: List<String>, reasoningEffort: String, temperature: Double?, maxTokens: Int?, onSaved: () -> Unit) {
        if (state.value.relay.busy || !state.value.connection.isLocalWorkspace) return
        val fromCardForge = SheetStackLogic.isLaunchedFromCardForge(state.value.reader)
        val submission = byokSession.captureSubmission()
        val pid = host.activeProjectId
        val sid = state.value.session.theater?.takeIf { host.isSessionVisible(pid, it.activeSessionId) }?.activeSessionId.orEmpty()
        state.update { it.copy(relay = it.relay.copy(busy = true, actionError = null)) }
        host.scope.launch {
            try {
                require(isDirectRelayModelId(defaultModel.trim())) { "请填写厂商提供的完整模型 ID" }
                val saved = vault.upsertLocalRelay(
                    submission.providerId, name, protocol, validatedUrl(baseUrl, apiKey), apiKey.trim(),
                    defaultModel.trim(), (models + defaultModel.trim()).distinct(), reasoningEffort, temperature, maxTokens, true,
                )
                byokSession.recordSavedIfCurrent(submission.token, saved.id)
                val profiles = vault.listLocalRelays()
                applySavedByokProvider(
                    state = state,
                    fromCardForge = fromCardForge,
                    wizardStillForeground = state.value.reader.sheet == SheetState.ByokWizard && byokSession.isCurrent(submission.token),
                    saved = saved,
                    profiles = profiles,
                    bindGlobalModel = { modelId ->
                        host.prefsMutex.withLock { host.bindModel(pid, sid, modelId) }
                        if (sid.isNotBlank() && host.isSessionVisible(pid, sid)) {
                            host.loadTheaterInternal(pid, sid, "local", silent = true)
                        }
                    },
                    closeByokWizard = ::closeByokWizard,
                    closeSheet = controller::closeSheet,
                    showToast = host::showToast,
                    onSaved = onSaved,
                )
            } catch (ce: CancellationException) { throw ce }
            catch (error: Exception) { state.update { it.copy(relay = it.relay.copy(actionError = error.message ?: "保存失败")) } }
            finally { state.update { it.copy(relay = it.relay.copy(busy = false)) } }
        }
    }
}

internal data class ByokWizardSubmission(val token: Long, val providerId: String?)

internal class ByokWizardSessionTracker {
    private val lock = Any()
    private var token: Long = 0L
    private var savedProviderId: String? = null

    fun beginSession(): Long = synchronized(lock) {
        token++
        savedProviderId = null
        token
    }

    fun endSession() = synchronized(lock) {
        token++
        savedProviderId = null
    }

    fun captureSubmission(): ByokWizardSubmission = synchronized(lock) {
        ByokWizardSubmission(token = token, providerId = savedProviderId)
    }

    fun recordSavedIfCurrent(submissionToken: Long, providerId: String): Boolean = synchronized(lock) {
        if (submissionToken != token) {
            false
        } else {
            savedProviderId = providerId
            true
        }
    }

    fun isCurrent(submissionToken: Long): Boolean = synchronized(lock) {
        submissionToken == token
    }
}

internal suspend fun applySavedByokProvider(
    state: kotlinx.coroutines.flow.MutableStateFlow<TheaterUiState>,
    fromCardForge: Boolean,
    wizardStillForeground: Boolean,
    saved: com.ye.zhijiantheater.data.model.RelayProfile,
    profiles: List<com.ye.zhijiantheater.data.model.RelayProfile>,
    bindGlobalModel: suspend (String) -> Unit,
    closeByokWizard: () -> Unit,
    closeSheet: () -> Unit,
    showToast: (String) -> Unit,
    onSaved: () -> Unit,
) {
    state.update { it.copy(relay = it.relay.copy(relays = profiles)) }
    if (fromCardForge) {
        if (wizardStillForeground && state.value.reader.sheet == SheetState.ByokWizard) {
            closeByokWizard()
            state.update { it.copy(reader = SheetStackLogic.afterByokSaved(it.reader)) }
        }
        showToast("已接通「${saved.name} · ${saved.defaultModel}」，可在工坊顶部切换使用")
    } else {
        bindGlobalModel("relay:${saved.id}:${saved.defaultModel}")
        if (wizardStillForeground && state.value.reader.sheet == SheetState.ByokWizard) {
            closeSheet()
        }
        showToast("已接通「${saved.name} · ${saved.defaultModel}」，现在可以自由续写这一页")
    }
    onSaved()
}
