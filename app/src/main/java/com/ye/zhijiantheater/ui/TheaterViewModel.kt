package com.ye.zhijiantheater.ui

import com.ye.zhijiantheater.data.GatewayWorkScope
import com.ye.zhijiantheater.data.GatewayWorkOwner
import com.ye.zhijiantheater.data.relay.RelayCacheHintPref
import com.ye.zhijiantheater.ui.components.TypographyStylePreset
import com.ye.zhijiantheater.ui.components.relay.RelayCacheDiagnosticsController
import com.ye.zhijiantheater.ui.components.relay.RelaySystemModeController
import com.ye.zhijiantheater.ui.screens.reader.ReaderBottomModeLogic
import com.ye.zhijiantheater.ui.screens.reader.RewriteUndoSnapshot
import com.ye.zhijiantheater.ui.theme.TheaterAtmosphere
import com.ye.zhijiantheater.data.workspace.AppEdition
import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ye.zhijiantheater.ZhijianApp
import com.ye.zhijiantheater.data.network.TransportMode
import com.ye.zhijiantheater.data.network.GatewayIdentityLogic
import com.ye.zhijiantheater.service.GenerationMonitorService
import com.ye.zhijiantheater.data.model.*
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.withLock
import java.util.Calendar
import java.util.concurrent.atomic.AtomicLong

class TheaterViewModel(application: Application) :
    AndroidViewModel(application), TheaterController, TheaterCoordinatorActions,
    RelaySystemModeController, RelayCacheDiagnosticsController {
    private val app = application as ZhijianApp
    private val repo = app.repository
    private val gateway = app.gatewayClient
    private val prefs = app.prefs
    private val mdns = app.mdnsDiscovery
    private val _state = MutableStateFlow(TheaterUiState())
    val state: StateFlow<TheaterUiState> = _state.asStateFlow()
    private val _effects = MutableSharedFlow<TheaterEffect>(extraBufferCapacity = 32)
    override val effects = _effects.asSharedFlow()
    override fun emitEffect(effect: TheaterEffect) {
        _effects.tryEmit(effect)
        dispatchTheaterEffect(effect, _state, ::openModelsSheet)
    }
    private val _composerText = MutableStateFlow("")
    override val composerTextFlow: StateFlow<String> = _composerText.asStateFlow()
    private val _rewriteUndo = MutableStateFlow<RewriteUndoSnapshot?>(null)
    internal val rewriteUndoFlow: StateFlow<RewriteUndoSnapshot?> = _rewriteUndo.asStateFlow()
    internal fun clearRewriteUndo() { _rewriteUndo.value = null }
    internal fun activeStreamRequestId(): String? = sendOrchestrator.currentStreamRequestId
    override val highlightedMsgIdsFlow = TheaterUiDerivedLogic.highlightedMsgIdsFlow(state, viewModelScope)
    override val visibleSessionReceiptsFlow = TheaterUiDerivedLogic.visibleSessionReceiptsFlow(state, viewModelScope)
    private val gatewayWork = GatewayWorkScope(viewModelScope)
    private val host: TheaterCoordinatorHost = DefaultTheaterCoordinatorHost(gatewayWork, _state, _composerText, this)
    override val composerSyncFlow: StateFlow<ComposerSyncSignal> = host.composerSync.asStateFlow()
    private val loadSeq = AtomicLong(0)
    private var toastJob: Job? = null
    private val pendingReturnExitMs = mutableMapOf<String, Long>()
    private val draftJobs = mutableMapOf<String, Job>()
    private val streamingCoordinator = StreamingCoordinator(repo) { meta ->
        _state.update { it.copy(session = it.session.copy(activeStream = meta)) }
    }
    override val streamingLiveState: StateFlow<StreamingLiveState> = streamingCoordinator.liveState
    private val sendGateway: SendGatewayPort = RoutingSendGateway(RepositorySendGateway(repo),
        StandaloneSendGateway(repo, app.vaultRepository) { host.activeProjectId }) { _state.value.connection.standaloneMode }
    private val receiptCoordinator: ReceiptSyncCoordinator = ReceiptSyncCoordinator(host, sendGateway,
        streamingCoordinator, repo::getActiveStreamCursor)
    private val sendOrchestrator: SendOrchestrator = SendOrchestrator(host, sendGateway, streamingCoordinator,
        receiptCoordinator, { archiveOld, recap -> createNewBlankSession(null, archiveOld, recap) })
    private val sessionActions: SessionActionsCoordinator =
        SessionActionsCoordinator(host, sendGateway, sendOrchestrator::extractLastStoryTurn)
    private val mediaCoordinator: TheaterMediaPrefsCoordinator = TheaterMediaPrefsCoordinator(host, repo, app)
    private val directorCoordinator: DirectorLoreCoordinator = DirectorLoreCoordinator(host, repo, receiptCoordinator,
        mediaCoordinator::verifyMessageContext)
    val gallery: GalleryManageController = GalleryManageController(
        app, repo, viewModelScope, _state, host.prefsMutex, ::showToast, mediaCoordinator::removeLightboxItems,
    ) { block -> gatewayWork.launch { block() } }
    val imageRelay: LocalImageRelayController = LocalImageRelayController(
        repo, viewModelScope, _state, ::showToast,
    ) { block -> gatewayWork.launch { block() } }
    private val relayCacheDiagnostics = RelayCacheDiagnosticsCoordinator(app.vaultRepository, gatewayWork, _state, ::showToast)
    private val channelCoordinator: ChannelCoordinator = ChannelCoordinator(repo, gatewayWork, _state, ::showToast,
        ::selectModel, ::applyModelInternal, relayCacheDiagnostics)
    private val streamSlotBusy = { sendOrchestrator.currentStreamRequestId != null }
    private val vaultCoordinator = VaultCoordinator(app.vaultRepository, host, prefs, repo::saveNovelModel, streamSlotBusy, app) { loadBookshelf() }
    private val connectionCoordinator: ConnectionCoordinator = ConnectionCoordinator(host, repo, loadSeq, viewModelScope,
        app.gatewayWork::switch, streamSlotBusy, vaultCoordinator::onGatewayConnected) { projectId, sessionId -> openNovel(projectId, sessionId) }
    private val theaterLoadCoordinator = TheaterLoadCoordinator(host, repo, receiptCoordinator, loadSeq, pendingReturnExitMs, vaultCoordinator::onGatewayConnected)
    override fun exportDivergedArchive(bookId: String) = vaultCoordinator.exportDivergedArchive(bookId)
    override fun adoptMacArchiveHead(bookId: String) = vaultCoordinator.adoptMacArchiveHead(bookId)
    override fun setStandaloneMode(enabled: Boolean) = vaultCoordinator.setStandaloneMode(enabled)
    override fun syncLocalVault() = vaultCoordinator.syncLocalVault()
    override fun exportRelayKeysToVault() = vaultCoordinator.exportRelayKeysToVault()
    internal val localWorkspaceCoordinator = LocalWorkspaceCoordinator(app, host, this, streamingCoordinator,
        receiptCoordinator.control, connectionCoordinator, { vaultCoordinator.refreshSummary() },
        ::openNotification, relayCacheDiagnostics::leaveWorkspace)
    private val gatewayOwner = GatewayWorkOwner(gatewayWork, mediaCoordinator::finishPendingWrites,
        ::saveBeforeGatewaySwitch, ::resetAfterGatewaySwitch) {
        vaultCoordinator.refreshSummary()
        if (_state.value.route == AppRoute.SPLASH && localWorkspaceCoordinator.initializationJob?.isActive == false) {
            localWorkspaceCoordinator.initializationJob = null
            initialize()
        }
    }
    init {
        app.gatewayWork.register(gatewayOwner)
        relayCacheDiagnostics.observeChanges(viewModelScope)
        _state.update { it.copy(reader = it.reader.copy(nightClockHour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY))) }
        observeTheaterConnection(viewModelScope, host, app, mediaCoordinator)
    }
    private suspend fun saveBeforeGatewaySwitch() {
        val pid = host.loadedLocalProject.takeIf { it.isNotBlank() && it == host.activeProjectId } ?: return
        host.localWrite {
            host.saveDirtyDraft(pid, repo::saveDraft)
            repo.saveLocalTypography(pid, _state.value.reader.localTypography)
            directorCoordinator.persistNotesForProject(pid, directorCoordinator.noteVersionFor(pid), _state.value)
        }
    }

    private fun resetAfterGatewaySwitch(bootstrap: BootstrapResponse) {
        if (AppEdition.allowMacGateway) mdns.start()
        GenerationMonitorService.cancelCompletionNotification(app)
        host.clearNavigationPointers()
        host.loadedLocalProject = ""
        host.syncComposerText("")
        host.markDraftClean()
        receiptCoordinator.clearAllAutoVerifyJobs()
        receiptCoordinator.receiptLorePins.clear()
        receiptCoordinator.receiptNoteVersions.clear()
        directorCoordinator.clearGatewayNotes()
        mediaCoordinator.clearGatewayPreferences()
        imageRelay.clearTest()
        relayCacheDiagnostics.reset()
        streamingCoordinator.reset()
        pendingReturnExitMs.clear()
        draftJobs.clear()
        _state.update { connectionCoordinator.applyBootstrap(it.afterGatewaySwitch(), bootstrap, offline = false).let { next ->
            next.copy(connection = next.connection.copy(workspace = app.workspaceHolder.current.value))
        } }
    }

    private val foreground = TheaterForegroundCoordinator(app, host, receiptCoordinator, { loadBookshelf() },
        vaultCoordinator::onGatewayConnected)
    override fun onAppBackgrounded() = foreground.background()
    override fun onAppResumed() = foreground.resume()
    override fun initialize(pendingProjectId: String?, pendingSessionId: String?) =
        localWorkspaceCoordinator.initialize(pendingProjectId, pendingSessionId)
    override fun openByokWizard() = localWorkspaceCoordinator.openByokWizard()
    override fun enterLocalWorkspace() = localWorkspaceCoordinator.enterLocalWorkspace()
    override fun selectPrologueChoice(choiceId: String) = localWorkspaceCoordinator.selectPrologueChoice(choiceId)
    override fun resetPrologueBook() = localWorkspaceCoordinator.resetPrologueBook()
    override fun clearByokTestState() = localWorkspaceCoordinator.clearByokTestState()
    override fun testByokConnection(protocol: String, baseUrl: String, apiKey: String) =
        localWorkspaceCoordinator.testByokConnection(protocol, baseUrl, apiKey)
    override fun saveByokProvider(name: String, protocol: String, baseUrl: String, apiKey: String, defaultModel: String,
        models: List<String>, reasoningEffort: String, temperature: Double?, maxTokens: Int?, onSaved: () -> Unit) =
        localWorkspaceCoordinator.saveByokProvider(name, protocol, baseUrl, apiKey, defaultModel, models, reasoningEffort, temperature, maxTokens, onSaved)
    fun openNotification(projectId: String, sessionId: String?, gatewayId: String? = null) {
        gatewayWork.launch {
            localWorkspaceCoordinator.initializationJob?.join()
            if (!GatewayIdentityLogic.acceptsNotification(gatewayId, gateway.pinnedGatewayId.value)) {
                showToast("该通知已失效或来自另一台 Mac，已忽略")
                return@launch
            }
            if (_state.value.connection.config.accessKey.isNotBlank()) openNovel(projectId, sessionId)
        }
    }

    override fun probeUsbQuick() {
        if (!AppEdition.allowMacGateway || _state.value.connection.isLocalWorkspace) return
        gatewayWork.launch {
            val ok = gateway.ping("http://127.0.0.1:8788", quick = true).isSuccess
            _state.update { it.copy(connection = it.connection.copy(usbReachable = ok)) }
        }
    }
    override fun handlePairDeepLink(url: String?, key: String?) = connectionCoordinator.prefillPairing(url, key)

    override fun pairAndConnect(url: String, accessKey: String, keyFromSavedConfig: Boolean) =
        connectionCoordinator.pairAndConnect(url, accessKey, keyFromSavedConfig)

    override fun loadBookshelf(refreshModels: Boolean, autoOpenProjectId: String?, autoOpenSessionId: String?) =
        connectionCoordinator.loadBookshelf(refreshModels, autoOpenProjectId, autoOpenSessionId)

    override fun openNovel(projectId: String, sessionId: String?, source: String?) {
        if (studyVault.isMaintaining) return showToast("正在整理书架数据，请稍候")
        if (host.activeProjectId.isNotBlank() && host.activeProjectId != projectId) foreground.saveVisibleExitTime()
        pendingReturnExitMs.clear()
        persistVisibleProject()
        val nav = ++host.navigationId
        host.activeProjectId = projectId
        host.desiredSessionId = sessionId?.ifBlank { null }
        host.desiredSource = source?.ifBlank { null }
        host.loadedLocalProject = ""
        updateComposerText("")
        host.longPressProjectId = ""
        host.longPressSessionId = ""
        loadSeq.incrementAndGet()
        directorCoordinator.onProjectLocalLoaded()
        _state.update { it.copy(session = it.session.copy(prologueStatus = null)).openingProject() }
        gatewayWork.launch {
            try {
                prefs.setLastProjectId(projectId)
                val savedModel = repo.getNovelModel(projectId)
                host.prefsMutex.withLock {
                    if (nav == host.navigationId && NovelModelResolver.isValid(savedModel, _state.value.connection.models,
                        _state.value.relay.relays)) {
                        prefs.setSelectedModel(savedModel)
                        if (nav == host.navigationId) {
                            _state.update { state ->
                                val config = state.connection.config.copy(selectedModel = savedModel)
                                state.copy(connection = state.connection.copy(config = config))
                            }
                        }
                    }
                }
                host.loadProjectLocal(repo, projectId, nav, directorCoordinator)?.let { pendingReturnExitMs[projectId] = it }
                if (nav == host.navigationId) {
                    loadTheaterInternal(projectId, sessionId, source, silent = false)
                    receiptCoordinator.verifyAllNeedsVerification(projectId)
                }
            } catch (ce: CancellationException) { throw ce }
            catch (t: Exception) { if (nav == host.navigationId) _state.update { it.copy(isLoading = false, errorMessage = t.message) } }
        }
    }
    override fun continueLastReading() { _state.value.lastReadNovel?.let { openNovel(it.id) } }
    override fun refreshRelays() {
        if (_state.value.connection.isLocalWorkspace || _state.value.route != AppRoute.PAIRING) {
            channelCoordinator.refreshRelays()
            return
        }
        gatewayWork.launch {
            if (gateway.ping(gateway.activeBaseUrl.value, quick = true).isSuccess) {
                channelCoordinator.refreshRelays()
            } else {
                _state.update { it.copy(relay = it.relay.copy(actionError = "网关身份不匹配或离线，请先核对配对信息")) }
            }
        }
    }
    override fun saveRelayProfile(
        id: String?, name: String, protocol: String, baseUrl: String, apiKey: String?,
        defaultModel: String, models: List<String>, reasoningEffort: String, temperature: Double?, maxTokens: Int?,
        enabled: Boolean, systemPromptMode: String, onSaved: () -> Unit,
    ) = channelCoordinator.saveRelayProfile(
        id, name, protocol, baseUrl, apiKey, defaultModel, models, reasoningEffort,
        temperature, maxTokens, enabled, systemPromptMode, onSaved,
    )
    override fun updateRelayEffort(profile: RelayProfile, effort: String) = channelCoordinator.updateRelayEffort(profile, effort)
    override fun updateRelayProtocol(profile: RelayProfile, protocol: String) = channelCoordinator.updateRelayProtocol(profile, protocol)
    override fun updateRelaySystemPromptMode(profile: RelayProfile, mode: String) =
        channelCoordinator.updateRelaySystemPromptMode(profile, mode)
    override fun loadRelayCacheSnapshot(profile: RelayProfile, modelId: String?) =
        relayCacheDiagnostics.loadSnapshot(profile, modelId)
    override fun probeRelayCache(profile: RelayProfile, modelId: String?) =
        relayCacheDiagnostics.probe(profile, modelId)
    override fun updateRelayCacheHintPref(
        profile: RelayProfile,
        modelId: String?,
        stickyRoutingPref: RelayCacheHintPref?,
        cacheControlPref: RelayCacheHintPref?,
    ) = relayCacheDiagnostics.updatePreference(profile, modelId, stickyRoutingPref, cacheControlPref)
    override fun deleteRelayProfile(id: String) = channelCoordinator.deleteRelayProfile(id)
    override fun testRelayProfile(id: String?, protocol: String, baseUrl: String, apiKey: String?) =
        channelCoordinator.testRelayProfile(id, protocol, baseUrl, apiKey)
    override fun clearRelayTestState() = channelCoordinator.clearRelayTestState()
    override fun selectRelayModel(profile: RelayProfile, upstreamModelId: String) =
        channelCoordinator.selectRelayModel(profile, upstreamModelId)
    override fun refreshCcsChannels() = channelCoordinator.refreshCcsChannels()
    override fun importCcsChannels(ccsRefs: List<String>) = channelCoordinator.importCcsChannels(ccsRefs)
    override fun deepTestRelayProfile(profile: RelayProfile, modelOverride: String?) =
        channelCoordinator.deepTestRelayProfile(profile, modelOverride)
    override fun refreshUsageLedger() = channelCoordinator.refreshUsageLedger()
    override fun refreshTheater(silent: Boolean) = host.refreshVisibleTheater(silent)
    override suspend fun loadTheaterInternal(
        projectId: String,
        sessionId: String?,
        source: String?,
        silent: Boolean,
        overrideLimit: Int?,
    ): Boolean {
        val loaded = theaterLoadCoordinator.load(projectId, sessionId, source, silent, overrideLimit)
        if (loaded) interruptedDraft.refresh(projectId, state.value.session.theater?.activeSessionId.orEmpty())
        return loaded
    }

    override fun goBackToBookshelf() {
        foreground.saveVisibleExitTime()
        pendingReturnExitMs.clear()
        persistVisibleProject()
        host.navigationId++
        host.clearNavigationPointers()
        loadSeq.incrementAndGet()
        _state.update(TheaterLoadLogic::backToBookshelf)
        loadBookshelf(refreshModels = false)
    }
    override fun openPairingScreen() {
        persistVisibleProject()
        host.navigationId++
        loadSeq.incrementAndGet()
        _state.update(PairingScreenLogic::open)
        probeUsbQuick()
    }
    override fun closePairingScreen() {
        val cur = _state.value
        if (cur.route != AppRoute.PAIRING) return
        val target = cur.pairingReturnRoute ?: return
        host.navigationId++
        loadSeq.incrementAndGet()
        if (target == AppRoute.THEATER && cur.session.theater != null) {
            val th = cur.session.theater
            host.activeProjectId = th.project.id
            host.desiredSessionId = th.activeSessionId.ifBlank { host.desiredSessionId }
            host.desiredSource = th.activeSource.ifBlank { host.desiredSource }
            _state.update { PairingScreenLogic.close(it, AppRoute.THEATER) }
        } else {
            host.clearNavigationPointers()
            _state.update { PairingScreenLogic.close(it, AppRoute.BOOKSHELF) }
            if (cur.connection.novels.isEmpty()) { loadBookshelf(refreshModels = false) }
        }
    }
    override fun resolveImageUrl(pathOrUrl: String): String = if (_state.value.connection.isLocalWorkspace) pathOrUrl else gateway.resolveImageUrl(pathOrUrl)
    override fun onUserTypingComposer(text: String) = host.updateDraft(repo::saveDraft, draftJobs, text)
    override fun updateComposerText(text: String) { onUserTypingComposer(text)
    host.syncComposerText(text) }
    override fun appendQuoteToComposer(snippet: String) {
        val current = _composerText.value
        updateComposerText(if (current.isBlank()) "「$snippet」\n" else "$current\n「$snippet」")
    }
    override fun toggleActionDock() = mediaCoordinator.toggleActionDock()
    override fun closeActionDock() = mediaCoordinator.closeActionDock()
    override fun dismissWaterlineHint() = mediaCoordinator.dismissWaterlineHint()
    override fun dismissReturnRecap() = mediaCoordinator.dismissReturnRecap()
    val interruptedDraft = InterruptedDraftController(app.vaultRepository, host, streamingCoordinator, receiptCoordinator.control).also {
        it.observeStreamCompletion()
    }
    private suspend fun ensureLocalForVault() {
        if (!state.value.connection.isLocalWorkspace) {
            check(!state.value.session.busyForModeSwitch(streamSlotBusy())) { "请等待当前回合结束" }
            enterLocalWorkspace()
            localWorkspaceCoordinator.initializationJob?.join()
        }
    }
    val studyVault = StudyVaultController(app, viewModelScope, state, ::openSheet, ::ensureLocalForVault,
        { book, sid -> loadBookshelf(autoOpenProjectId = book, autoOpenSessionId = sid) }, ::showToast,
        isBusy = { state.value.session.busyForModeSwitch(streamSlotBusy()) })
    val playerPersonas: PlayerPersonaController = buildPlayerPersonaController(app, viewModelScope, state, ::openSheet) {
        refreshTheater(silent = true)
    }
    val cardForge = CardForgeController.create(app, viewModelScope, state, ::openSheet, ::ensureLocalForVault,
        { book -> loadBookshelf(autoOpenProjectId = book) }, ::showToast, imageRelay::refresh)
    val storyBranch: LocalStoryBranchController = buildLocalStoryBranchController(app, viewModelScope, state,
        streamSlotBusy, { refreshTheater(silent = true) }, { p, s -> openNovel(p, s) }, ::showToast)
    internal val episodeMemory: EpisodeMemoryController? = buildEpisodeMemoryController(app, state, streamSlotBusy, ::showToast)
    val sheetStack = SheetStackController(_state) { page ->
        if (page == SheetState.ByokWizard) localWorkspaceCoordinator.closeByokWizard()
        if (page is SheetState.BookDossier) closeLoreEntryDetail()
    }
    override fun openTreasurySheet(initialTab: TreasuryTab) = openSheet(SheetState.Treasury(initialTab))
    override fun openSheet(sheet: SheetState) {
        if (sheet is SheetState.Models) return openModelsSheet(sheet.initialTab == ModelsTab.RELAY)
        if (_state.value.reader.sheet is SheetState.BookDossier) closeLoreEntryDetail()
        _state.update { it.copy(reader = SheetStackLogic.open(it.reader, sheet)) }
        if (sheet == SheetState.StudySettings) {
            vaultCoordinator.refreshSummary()
            refreshRelays()
            refreshUsageLedger()
            refreshQuota(false)
        }
    }
    override fun openModelsSheet(relayTab: Boolean) = channelCoordinator.openModelsSheet(relayTab, ::closeLoreEntryDetail)
    override fun closeSheet() {
        if (_state.value.reader.sheet == SheetState.ByokWizard) localWorkspaceCoordinator.closeByokWizard()
        if (_state.value.reader.sheet is SheetState.BookDossier) closeLoreEntryDetail()
        _state.update { it.copy(reader = it.reader.let(SheetStackLogic::dismiss)) }
    }
    override fun togglePeekMode(enable: Boolean?) = mediaCoordinator.togglePeekMode(enable)
    override fun toggleDisguise(enable: Boolean?) = mediaCoordinator.toggleDisguise(enable)
    override fun setLongPressedMessage(msg: TheaterMessage?) = mediaCoordinator.setLongPressedMessage(msg)
    override fun insertDirectorNote() {
        val curText = _composerText.value
        updateComposerText(if (curText.trim().startsWith("((")) curText else "(($curText))")
        _state.update { it.copy(reader = it.reader.copy(showActionDock = false)) }
        persistVisibleProject()
    }
    override fun effectiveModel(): String {
        val st = _state.value
        if (st.connection.standaloneMode) return standaloneModel(st.connection.config.selectedModel, st.relay.relays).orEmpty()
        return NovelModelResolver.resolve("", st.connection.config.selectedModel, st.session.theater?.activeModel.orEmpty(),
            st.connection.models, st.relay.relays)
    }
    override fun switchSession(session: UnifiedSession) {
        val pid = _state.value.session.theater?.project?.id ?: return
        host.navigationId++
        host.desiredSessionId = session.id
        host.desiredSource = session.source
        host.longPressProjectId = ""
        host.longPressSessionId = ""
        gatewayWork.launch {
            _state.update {
                it.copy(
                    reader = SheetStackLogic.dismiss(it.reader).copy(longPressedMessage = null, textSelectorMessage = null),
                    session = it.session.copy(editingLastUserMsgId = null, swipeBusyMsgId = null, loadedMessageLimit = 80),
                    relay = it.relay.copy(usageLedgerState = Async.Idle),
                )
            }
            loadTheaterInternal(pid, session.id, session.source, silent = false)
        }
    }
    override fun openNewSessionDialog() {
        _state.update {
            it.copy(
                session = it.session.copy(showNewSessionDialog = true),
                reader = it.reader.copy(showActionDock = false, sheetBackStack = emptyList(), sheet = SheetState.None),
            )
        }
    }
    override fun dismissNewSessionDialog() { _state.update { it.copy(session = it.session.copy(showNewSessionDialog = false)) } }
    override fun createNewBlankSession(title: String?, archiveOld: Boolean, recapOverride: String?) =
        vaultCoordinator.withWritableTheater { sessionActions.create(title, archiveOld, recapOverride) }

    override fun renameSession(session: UnifiedSession, newTitle: String) = vaultCoordinator.withWritableTheater { sessionActions.rename(session, newTitle) }

    override fun toggleArchiveSession(session: UnifiedSession) = vaultCoordinator.withWritableTheater { sessionActions.toggleArchive(session) }

    override suspend fun bindModel(projectId: String, sessionId: String,
        modelId: String) = channelCoordinator.bindModel(host, prefs, projectId, sessionId, modelId)
    private fun applyModelInternal(model: ModelOption) = channelCoordinator.applyModelInternal(host, prefs, model)
    override fun selectModel(model: ModelOption) = channelCoordinator.selectModelForRetry(model, ::retryPendingSendWithModel)
    override fun showToast(msg: String) { toastJob = host.showTimedToast(msg, toastJob) }
    override fun triggerLightHaptic() = mediaCoordinator.triggerLightHaptic()
    private suspend fun localWrite(block: suspend () -> Unit) { host.localWrite(block) }
    override fun persistVisibleProject() {
        val pid = host.activeProjectId.takeIf { it.isNotBlank() && it == host.loadedLocalProject } ?: return
        val snapshot = _state.value
        val draftSnapshot = host.dirtyDraftSnapshot()
        val noteVersion = directorCoordinator.noteVersionFor(pid)
        draftJobs.remove(pid)?.cancel()
        directorCoordinator.cancelNoteJob(pid)
        directorCoordinator.persistVisibleSnapshot(pid, snapshot, draftSnapshot, noteVersion)
    }
    override fun loadOlderMessages() {
        val st = _state.value
        val th = st.session.theater ?: return
        val maxLimit = if (st.isOfflineReadOnly || st.connection.standaloneMode) th.totalMessages else 500
        if (st.isLoadingOlder || st.isLoading || st.isRefreshing || st.session.isStreaming || !th.hasMore ||
            st.session.loadedMessageLimit >= maxLimit) return
        val nextLimit = (st.session.loadedMessageLimit + 80).coerceAtMost(maxLimit)
        _state.update { it.copy(isLoadingOlder = true) }
        gatewayWork.launch {
            val ok = loadTheaterInternal(th.project.id, th.activeSessionId, th.activeSource, silent = true, overrideLimit = nextLimit)
            if (!ok) { _state.update { it.copy(isLoadingOlder = false) } }
        }
    }
    override fun toggleFocusMode(enable: Boolean?) = mediaCoordinator.toggleFocusMode(enable)
    override fun openTextSelector(msg: TheaterMessage)= mediaCoordinator.openTextSelector(msg)
    override fun closeTextSelector() = mediaCoordinator.closeTextSelector()
    override fun onCleared() {
        studyVault.closePreview()
        playerPersonas.clear()
        cardForge.clear()
        app.gatewayWork.unregister(gatewayOwner)
        receiptCoordinator.clearAllAutoVerifyJobs()
        mdns.stop()
        super.onCleared()
    }
    override fun addCustomActionPhrase(phrase: String) = mediaCoordinator.addCustomActionPhrase(phrase)
    override fun removeCustomActionPhrase(phrase: String) = mediaCoordinator.removeCustomActionPhrase(phrase)
    override fun deleteVolumeColophon(colophonId: String) = mediaCoordinator.deleteVolumeColophon(colophonId)
    override fun exportQuotePostcardToAlbum(highlight: HighlightItem, sceneImageUrl: String?) =
        mediaCoordinator.exportQuotePostcardToAlbum(highlight, sceneImageUrl)
    override fun exportColophonToAlbum(colophon: VolumeColophonCard) = mediaCoordinator.exportColophonToAlbum(colophon)
    override fun setAtmosphere(atmosphere: TheaterAtmosphere) = mediaCoordinator.setAtmosphere(atmosphere)
    override fun toggleStoryTimeTint(enabled: Boolean) = mediaCoordinator.toggleStoryTimeTint(enabled)
    override fun toggleTypingToolbar(enabled: Boolean) = mediaCoordinator.toggleTypingToolbar(enabled)
    override fun toggleActionMotion(enabled: Boolean) = mediaCoordinator.toggleActionMotion(enabled)
    override fun openLightbox(imageUrl: String, title: String, sceneId: String?, galleryFile: String?) =
        mediaCoordinator.openLightbox(imageUrl, title, sceneId, galleryFile)
    override fun openLightboxList(items: List<LightboxItem>, initialIndex: Int) = mediaCoordinator.openLightboxList(items, initialIndex)
    override fun onLightboxPageChanged(index: Int) = mediaCoordinator.onLightboxPageChanged(index)
    override fun closeLightbox() = mediaCoordinator.closeLightbox()

    override fun applyTheaterPref(change: TheaterPrefChange) = mediaCoordinator.applyTheaterPref(change)
    override fun setBackdropImage(filename: String) = mediaCoordinator.setBackdropImage(filename)
    override fun setRoleAvatar(filename: String, isHeroine: Boolean) = mediaCoordinator.setRoleAvatar(filename, isHeroine)
    override fun saveLightboxToAlbum(targetItem: LightboxItem?) = mediaCoordinator.saveLightboxToAlbum(targetItem)
    override fun fillFromMacClipboard() = mediaCoordinator.fillFromMacClipboard()
    override fun toggleMacCaffeinate() = mediaCoordinator.toggleMacCaffeinate()
    override fun cycleEyecare() = mediaCoordinator.cycleEyecare()
    override fun toggleWakeLock() = mediaCoordinator.toggleWakeLock()
    override fun toggleVibrateDone() = mediaCoordinator.toggleVibrateDone()
    override fun saveReadingAnchor(firstVisibleIndex: Int, firstVisibleOffset: Int, anchorMsgId: String) =
        mediaCoordinator.saveReadingAnchor(firstVisibleIndex, firstVisibleOffset, anchorMsgId)
    override fun openSearch() = mediaCoordinator.openSearch()
    override fun closeSearch() = mediaCoordinator.closeSearch()
    override fun updateSearchQuery(query: String) = mediaCoordinator.updateSearchQuery(query)
    override fun nextSearchMatch() = mediaCoordinator.nextSearchMatch()
    override fun prevSearchMatch() = mediaCoordinator.prevSearchMatch()
    override fun jumpToMessage(msgId: String) = mediaCoordinator.jumpToMessage(msgId)
    override fun consumeJumpTarget() = mediaCoordinator.consumeJumpTarget()
    override fun reuseMessageToComposer(msg: TheaterMessage) = mediaCoordinator.reuseMessageToComposer(msg)
    override fun toggleHighlight(msg: TheaterMessage) = mediaCoordinator.toggleHighlight(msg)
    override fun removeHighlight(highlightId: String) = mediaCoordinator.removeHighlight(highlightId)
    override fun updateLocalTypography(lineHeightMultiplier: Float?, paragraphSpacingDp: Float?) =
        mediaCoordinator.updateLocalTypography(lineHeightMultiplier, paragraphSpacingDp)
    override fun updateLocalTypographyStyle(transform: (LocalTypographyStyle) -> LocalTypographyStyle) =
        mediaCoordinator.updateLocalTypographyStyle(transform)
    override fun applyTypographyPreset(preset: TypographyStylePreset) = mediaCoordinator.applyTypographyPreset(preset)
    override fun resetLocalTypography() = mediaCoordinator.resetLocalTypography()
    override fun exportCurrentSessionManuscript(format: String, shareAfter: Boolean) =
        mediaCoordinator.exportCurrentSessionManuscript(format, shareAfter)
    override fun triggerAiDirectContinue() = directorCoordinator.triggerAiDirectContinue()
    override fun openSuggestSheet(refresh: Boolean) = directorCoordinator.openSuggestSheet(refresh)
    override fun openRehearseSheet() = directorCoordinator.openRehearseSheet()
    override fun runRehearse(draft: String) = directorCoordinator.runRehearse(draft)
    override fun openSceneStudio(targetMsgId: String) = directorCoordinator.openSceneStudio(targetMsgId)
    override fun updateSceneCustomNote(note: String) = directorCoordinator.updateSceneCustomNote(note)
    override fun generateScene(regenerateOfSceneId: String) = directorCoordinator.generateScene(regenerateOfSceneId)
    override fun saveImageRelay(baseUrl: String, apiKey: String, model: String, onSaved: () -> Unit) =
        directorCoordinator.saveImageRelay(baseUrl, apiKey, model, onSaved)
    override fun deleteScene(sceneId: String) = directorCoordinator.deleteScene(sceneId)
    override fun deleteGalleryFile(filename: String) = directorCoordinator.deleteGalleryFile(filename)
    override fun openLorebook() = directorCoordinator.openLorebook()
    override fun updateLoreSearchQuery(query: String) = directorCoordinator.updateLoreSearchQuery(query)
    override fun setLoreFilter(filter: String) = directorCoordinator.setLoreFilter(filter)
    override fun openLoreEntryDetail(card: LoreCardItem) = directorCoordinator.openLoreEntryDetail(card)
    override fun closeLoreEntryDetail() = directorCoordinator.closeLoreEntryDetail()
    override fun togglePinNativeLoreForNextTurn(card: LoreCardItem) = directorCoordinator.togglePinNativeLoreForNextTurn(card)
    override fun addLocalLoreEntry(title: String, keywordsRaw: String, content: String, alwaysActive: Boolean) =
        directorCoordinator.addLocalLoreEntry(title, keywordsRaw, content, alwaysActive)
    override fun updateLocalLoreEntry(id: String, title: String, keywordsRaw: String, content: String, alwaysActive: Boolean) =
        directorCoordinator.updateLocalLoreEntry(id, title, keywordsRaw, content, alwaysActive)
    override fun toggleLocalLoreEntry(id: String) = directorCoordinator.toggleLocalLoreEntry(id)
    override fun deleteLocalLoreEntry(id: String) = directorCoordinator.deleteLocalLoreEntry(id)
    override fun updateOneShotDirectorNote(text: String) = directorCoordinator.updateOneShotDirectorNote(text)
    override fun addMemoryPin(text: String) = directorCoordinator.addMemoryPin(text)
    override fun toggleMemoryPin(pinId: String) = directorCoordinator.toggleMemoryPin(pinId)
    override fun deleteMemoryPin(pinId: String) = directorCoordinator.deleteMemoryPin(pinId)
    override fun pinTextAsMemory(text: String) = directorCoordinator.pinTextAsMemory(text)
    override fun clearAllDirectorNotes() = directorCoordinator.clearAllDirectorNotes()
    override fun verifyPendingSend(requestId: String) = receiptCoordinator.verifyPendingSend(requestId)
    override fun dismissPendingSend(requestId: String) = receiptCoordinator.dismissPendingSend(requestId)
    override fun sendMessage(overrideText: String?) = vaultCoordinator.withWritableTheater(freeText = !(overrideText ?: _composerText.value).isBlank()) { sendOrchestrator.sendMessage(overrideText) }
    override fun retryPendingSend(requestId: String) = vaultCoordinator.withWritableTheater { sendOrchestrator.retryPendingSend(requestId) }
    override fun cancelStreaming() = sendOrchestrator.cancelStreaming()
    override fun sendQuickSave() = vaultCoordinator.withWritableTheater { sendOrchestrator.sendQuickSave() }
    override fun rewriteLastTurn() = runSwipeRewrite(null)
    override fun swipeRegenerateLastTurn(modelOverride: String?) = runSwipeRewrite(modelOverride)
    private fun runSwipeRewrite(modelOverride: String?) = vaultCoordinator.withWritableTheater {
        val beforeReq = sendOrchestrator.currentStreamRequestId
        val theater = _state.value.session.theater
        val target = theater?.let(TurnEditEligibility::lastAssistant)
        sendOrchestrator.swipeRegenerateLastTurn(modelOverride)
        val acceptedReq = sendOrchestrator.currentStreamRequestId
        if (theater != null && target != null && acceptedReq != null && acceptedReq != beforeReq) {
            val expires = SystemClock.uptimeMillis() + ReaderBottomModeLogic.REWRITE_UNDO_DURATION_MS
            _rewriteUndo.value = RewriteUndoSnapshot(target.id, target.activeVariantId, target.text, expires,
                acceptedReq, theater.project.id, theater.activeSessionId)
        }
    }
    override fun selectMessageVariant(msg: TheaterMessage, variantId: String) = vaultCoordinator.withWritableTheater { sendOrchestrator.selectMessageVariant(msg, variantId) }
    override fun startEditLastUserMessage(msg: TheaterMessage) = vaultCoordinator.withWritableTheater { sendOrchestrator.startEditLastUserMessage(msg) }
    override fun cancelEditLastUserMessage() = sendOrchestrator.cancelEditLastUserMessage()
    override fun openRetryWithChannel(requestId: String) = sendOrchestrator.openRetryWithChannel(requestId)
    override fun cancelRetryWithChannel() = sendOrchestrator.cancelRetryWithChannel()
    override fun retryPendingSendWithModel(requestId: String, modelId: String) =
        vaultCoordinator.withWritableTheater { sendOrchestrator.retryPendingSendWithModel(requestId, modelId) }
    override fun saveArchiveAndStartNewSession(archiveOld: Boolean) = vaultCoordinator.withWritableTheater { sendOrchestrator.saveArchiveAndStartNewSession(archiveOld) }
    override fun refreshQuota(force: Boolean) = channelCoordinator.refreshQuota(force)
    override fun isAppForeground() = ZhijianApp.isAppForeground.get()
    override fun startMonitor(heroineName: String, sessionId: String) = GenerationMonitorService.start(app, heroineName, sessionId)
    override fun stopMonitor(sessionId: String) = GenerationMonitorService.stop(app, sessionId)
    override fun recomputeSearch(latest: Boolean) = mediaCoordinator.recomputeSearch(latest)
    override suspend fun consumeOneShot(receipt: SendReceipt) = directorCoordinator.consumeOneShot(receipt)
    override fun noteVersionFor(projectId: String) = directorCoordinator.noteVersionFor(projectId)
    override fun removeLightboxItems(cur: TheaterUiState, predicate: (LightboxItem) -> Boolean) =
        mediaCoordinator.removeLightboxItems(cur, predicate)
    override fun showLightbox(imageUrl: String, title: String, sceneId: String?, galleryFile: String?) =
        openLightbox(imageUrl, title, sceneId, galleryFile)
}
