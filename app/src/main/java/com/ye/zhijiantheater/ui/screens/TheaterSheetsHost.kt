package com.ye.zhijiantheater.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ye.zhijiantheater.data.model.TheaterResponse
import com.ye.zhijiantheater.ui.AppRoute
import com.ye.zhijiantheater.ui.Async
import com.ye.zhijiantheater.ui.DirectorState
import com.ye.zhijiantheater.ui.ReaderState
import com.ye.zhijiantheater.ui.SheetState
import com.ye.zhijiantheater.ui.TheaterController
import com.ye.zhijiantheater.ui.TheaterUiState
import com.ye.zhijiantheater.ui.TheaterViewModel
import com.ye.zhijiantheater.ui.isOfflineReadOnly
import com.ye.zhijiantheater.ui.components.overlays.vaultSyncActions
import com.ye.zhijiantheater.ui.components.relay.dispatchTo
import com.ye.zhijiantheater.ui.designsystem.glass.GlassSectionHeader
import com.ye.zhijiantheater.ui.designsystem.glass.GlassToggleRow
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterOpticalSheet
import com.ye.zhijiantheater.ui.screens.cardforge.CardForgeHostDeps
import com.ye.zhijiantheater.ui.screens.cardforge.CardForgeSheet
import com.ye.zhijiantheater.ui.screens.dossier.CoreMemoryDossierDeps
import com.ye.zhijiantheater.ui.screens.dossier.CoreMemoryDossierHost
import com.ye.zhijiantheater.ui.screens.dossier.EpisodeMemoryTabContent
import com.ye.zhijiantheater.ui.screens.dossier.EpisodeMemoryTabDeps
import com.ye.zhijiantheater.ui.screens.sheets.formatDossierHealthLine
import com.ye.zhijiantheater.ui.screens.lorebook.*
import com.ye.zhijiantheater.ui.screens.persona.PlayerPersonaHostDeps
import com.ye.zhijiantheater.ui.screens.persona.PlayerPersonaSheet
import com.ye.zhijiantheater.ui.screens.sheets.*
import com.ye.zhijiantheater.ui.screens.treasury.*
import com.ye.zhijiantheater.ui.theme.TheaterAtmosphere
import com.ye.zhijiantheater.util.TheaterLog
import com.ye.zhijiantheater.util.TheaterLogExporter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun TheaterSheetsHost(state: TheaterUiState, vm: TheaterViewModel) {
    val theater = state.session.theater.takeIf { state.route == AppRoute.THEATER }
    TheaterSheetSurface(state.reader, vm::closeSheet, vm.sheetStack::back) { shownSheet ->
        when (shownSheet) {
            SheetState.ByokWizard -> ByokWizardSheet(state.relay,
                ByokWizardActions(vm::clearByokTestState, vm::testByokConnection) { draft, key, models ->
                    vm.saveByokProvider(draft.preset?.displayName.orEmpty(), draft.protocol, draft.baseUrl, key,
                        draft.model, models, draft.effort, draft.temperature.toDoubleOrNull(), draft.maxTokens.toIntOrNull())
                })
            SheetState.Typography -> TypographySheetContent(
                state = TypographySheetState(
                    atmosphere = TheaterAtmosphere.fromId(state.connection.config.atmosphereId),
                    backdropUrl = theater?.bgImageUrl?.let(vm::resolveImageUrl).orEmpty(),
                    prefs = theater?.prefs, typography = state.reader.localTypography,
                    storyTimeTintEnabled = state.connection.config.storyTimeTintEnabled, storyTimePeriod = state.storyTimePeriod,
                    showTypingToolbar = state.connection.config.showTypingToolbar,
                    actionMotionEnabled = state.connection.config.actionMotionEnabled,
                ),
                actions = vm.typographyActions(),
                globalPreferences = {
                    val config = state.connection.config
                    GlassSectionHeader("全局偏好（与书架设置同步）")
                    GlassToggleRow("暖色护眼", "", config.eyecareLevel > 0, vm.studyVault::eyecare)
                    GlassToggleRow("阅读常亮", "", config.wakeLock, { vm.toggleWakeLock() })
                    GlassToggleRow("常驻顶栏", "", config.keepTopBarVisible, vm.studyVault::keepTopBar)
                },
            )
            SheetState.BookMenu -> BookMenuSheet(state.connection, BookMenuActions(
                vm::openSheet, {
                    vm.closeSheet()
                    vm.openSearch()
                }, { vm.toggleDisguise(true) },
                vm::fillFromMacClipboard, vm::toggleMacCaffeinate, vm::openNewSessionDialog,
                { vm.exportCurrentSessionManuscript("md", false) },
                { vm.playerPersonas.openLibrary(theater?.project?.id) },
            ))
            is SheetState.PlayerPersonas -> PlayerPersonaSheet(
                PlayerPersonaHostDeps(
                    scopeKey = state.connection.workspace.ownerKey,
                    selectedModel = state.connection.config.selectedModel,
                    relays = state.relay.relays,
                    controller = vm.playerPersonas,
                    imageRelay = vm.imageRelay,
                    onOpenByokWizard = vm::openByokWizard,
                    onToast = vm::showToast,
                ),
            )
            is SheetState.BookDossier -> if (theater != null) {
                val memoryController = vm.episodeMemory.takeIf {
                    state.connection.isLocalWorkspace && theater.activeSessionId.isNotBlank()
                }
                val activeModel = state.connection.config.selectedModel.ifBlank { theater.activeModel }
                BookDossierSheet(
                    theater = theater,
                    initial = shownSheet.initialTab,
                    seal = vm::openNewSessionDialog,
                    onSwitchPersona = { vm.playerPersonas.openLibrary(theater.project.id) },
                    memory = memoryController?.let { controller ->
                        {
                            EpisodeMemoryTabContent(
                                EpisodeMemoryTabDeps(
                                    projectId = theater.project.id,
                                    sessionId = theater.activeSessionId,
                                    activeModel = activeModel,
                                    controller = controller,
                                ),
                            )
                        }
                    },
                    core = memoryController?.core?.let { coreController ->
                        { tab ->
                            CoreMemoryDossierHost(
                                tab = tab,
                                deps = CoreMemoryDossierDeps(
                                    theater = theater,
                                    controller = coreController,
                                    seal = vm::openNewSessionDialog,
                                    onSwitchPersona = { vm.playerPersonas.openLibrary(theater.project.id) },
                                    healthLine = formatDossierHealthLine(theater),
                                ),
                            )
                        }
                    },
                ) {
                    LorebookSheetContent(lorebookSheetState(state.director, theater, state.activeCustomLoreCount), vm.lorebookActions())
                }
            }
            SheetState.CardImportPreview -> CardImportPreviewSheet(
                controller = vm.studyVault,
                destination = com.ye.zhijiantheater.data.cardimport.MacCardImportLogic.resolveDestination(
                    com.ye.zhijiantheater.data.workspace.AppEdition.allowMacGateway,
                    state.connection.isLocalWorkspace,
                    state.connection.transportMode,
                ),
            )
            SheetState.CardForge -> CardForgeSheet(
                CardForgeHostDeps(
                    scopeKey = state.connection.workspace.ownerKey,
                    selectedModel = state.connection.config.selectedModel,
                    relays = state.relay.relays,
                    controller = vm.cardForge,
                    playerPersonas = vm.playerPersonas,
                    imageRelay = vm.imageRelay,
                    onOpenByokWizard = vm::openByokWizard,
                    onToast = vm::showToast,
                ),
            )
            SheetState.BackupRestore -> BackupRestoreSheet(vm.studyVault, vm.sheetStack::back)
            SheetState.Sessions -> SessionsSheetContent(
                state = SessionsSheetState(
                    theater = theater, exportingManuscript = state.session.exportingManuscript,
                ),
                actions = SessionsSheetAction(
                    openNewSessionDialog = vm::openNewSessionDialog,
                    exportCurrentSessionManuscript = vm::exportCurrentSessionManuscript, switchSession = vm::switchSession,
                    toggleArchiveSession = vm::toggleArchiveSession, renameSession = vm::renameSession,
                ),
            )
            is SheetState.Models -> ModelsSheetContent(
                state = ModelsSheetState(
                    selectedModelId = state.connection.config.selectedModel, models = state.connection.models,
                    quota = state.connection.quotaState, relay = state.relay, isLocalWorkspace = state.connection.isLocalWorkspace,
                    activeModel = theater?.activeModel.orEmpty(), sheet = shownSheet,
                ),
                actions = ModelsSheetAction(
                    openByokWizard = vm::openByokWizard, cancelRetryWithChannel = vm::cancelRetryWithChannel,
                    refreshUsageLedger = vm::refreshUsageLedger,
                    refreshQuota = { vm.refreshQuota(force = true) },
                    selectModel = vm::selectModel,
                    relayAction = { it.dispatchTo(vm) },
                ),
            )
            SheetState.StudySettings -> StudySettingsSheet(state.connection, state.relay, vm.studyActions(
                diagnosticExportAction(state.connection.config.gatewayId, vm::showToast)), vm.studyVault)
            SheetState.Suggest -> SuggestSheetContent(
                state = SuggestSheetState(
                    activeModel = state.connection.config.selectedModel.ifBlank { theater?.activeModel.orEmpty() },
                    relays = state.relay.relays, suggestions = state.director.suggestState,
                ),
                actions = SuggestSheetAction(
                    openSuggestSheet = { vm.openSuggestSheet(refresh = true) },
                    updateComposerText = vm::updateComposerText, closeSheet = vm::closeSheet,
                    sendMessage = vm::sendMessage,
                ),
            )
            SheetState.Rehearse -> {
                val composerDraft by vm.composerTextFlow.collectAsStateWithLifecycle()
                RehearseSheetContent(
                    state = RehearseSheetState(
                        activeModel = state.connection.config.selectedModel.ifBlank { theater?.activeModel.orEmpty() },
                        relays = state.relay.relays, rehearsal = state.director.rehearseState,
                        initialDraft = composerDraft,
                    ),
                    actions = RehearseSheetAction(
                        runRehearse = vm::runRehearse, closeSheet = vm::closeSheet,
                        sendMessage = vm::sendMessage,
                    ),
                )
            }
            is SheetState.SceneStudio -> SceneStudioSheetHost(state, theater, shownSheet, vm)
            SheetState.DirectorNotes -> DirectorNotesSheetContent(
                state = DirectorNotesSheetState(
                    oneShotDirectorNote = state.director.oneShotDirectorNote, memoryPins = state.director.memoryPins,
                    activeDirectorNoteCount = state.activeDirectorNoteCount,
                ),
                actions = DirectorNotesAction(
                    clearAllDirectorNotes = vm::clearAllDirectorNotes, updateOneShotDirectorNote = vm::updateOneShotDirectorNote,
                    addMemoryPin = vm::addMemoryPin, toggleMemoryPin = vm::toggleMemoryPin,
                    deleteMemoryPin = vm::deleteMemoryPin,
                ),
            )
            is SheetState.Treasury -> TreasurySheetContent(
                state = TreasurySheetState(
                    theater = theater, renderingKeepsake = state.reader.renderingKeepsake,
                    volumeColophons = state.session.volumeColophons, sheet = shownSheet,
                    isLocalWorkspace = state.connection.isLocalWorkspace,
                    isReadOnly = state.isOfflineReadOnly,
                ),
                actions = vm.treasuryActions(),
            )
            SheetState.None -> Unit
        }
    }
    if (state.route == AppRoute.THEATER) ReaderDialogs(state.reader, state.session,
        state.connection.standaloneMode, state.connection.isLocalWorkspace, vm, vm.gallery, vm.storyBranch, state.isOfflineReadOnly)
}

@Composable
private fun SceneStudioSheetHost(
    state: TheaterUiState,
    theater: TheaterResponse?,
    sheet: SheetState.SceneStudio,
    vm: TheaterViewModel,
) {
    val isLocal = state.connection.isLocalWorkspace
    val imgTest by vm.imageRelay.testState.collectAsStateWithLifecycle()
    val imgSaving by vm.imageRelay.saving.collectAsStateWithLifecycle()
    LaunchedEffect(sheet, state.connection.workspace) {
        if (isLocal) vm.imageRelay.refresh()
    }
    SceneStudioSheetContent(
        state = SceneStudioState(
            projectId = theater?.project?.id.orEmpty(),
            prefs = theater?.prefs,
            imageRelay = theater?.imageRelay,
            imageRelayState = if (imgSaving) Async.Loading() else state.director.imageRelayState,
            sceneState = state.director.sceneState,
            sceneError = state.director.sceneError,
            sceneCustomNote = state.director.sceneCustomNote,
            isLocalWorkspace = isLocal,
            testState = imgTest,
            textRelays = state.relay.relays,
        ),
        actions = SceneStudioAction(
            saveImageRelay = { draft, saved ->
                if (isLocal) vm.imageRelay.save(draft, saved)
                else vm.saveImageRelay(draft.baseUrl, draft.apiKey, draft.model, saved)
            },
            testImageRelay = if (isLocal) vm.imageRelay::test else null,
            clearImageRelay = if (isLocal) ({ vm.imageRelay.clear() }) else null,
            clearImageRelayTest = vm.imageRelay::clearTest,
            applyTheaterPref = vm::applyTheaterPref,
            updateSceneCustomNote = vm::updateSceneCustomNote,
            generateScene = { vm.generateScene() },
        ),
    )
}

private fun lorebookSheetState(
    director: DirectorState,
    theater: TheaterResponse?,
    activeCustomLoreCount: Int,
) = LorebookSheetState(
    projectId = theater?.project?.id.orEmpty(),
    novelTitle = theater?.project?.let { it.title.ifBlank { it.name } }.orEmpty(),
    localLoreEntries = director.localLoreEntries, pinnedLoreCardIds = director.pinnedLoreCardIds,
    searchQuery = director.loreSearchQuery, filter = director.loreFilter,
    selectedCardId = director.selectedLoreCardId, detail = director.loreDetailState,
    activeCustomLoreCount = activeCustomLoreCount, lore = theater?.lore,
)

private fun TheaterController.lorebookActions() = LorebookAction(
    closeLoreEntryDetail = ::closeLoreEntryDetail, openLoreEntryDetail = ::openLoreEntryDetail,
    togglePinNativeLoreForNextTurn = ::togglePinNativeLoreForNextTurn, showToast = ::showToast,
    updateLoreSearchQuery = ::updateLoreSearchQuery, setLoreFilter = ::setLoreFilter,
    toggleLocalLoreEntry = ::toggleLocalLoreEntry,
    addLocalLoreEntry = { addLocalLoreEntry(it.title, it.keywords, it.content, it.alwaysActive) },
    updateLocalLoreEntry = { id, draft -> updateLocalLoreEntry(id, draft.title, draft.keywords, draft.content, draft.alwaysActive) },
    deleteLocalLoreEntry = ::deleteLocalLoreEntry,
)

private fun TheaterViewModel.treasuryActions() = TreasuryAction(
    closeSheet = ::closeSheet, jumpToMessage = ::jumpToMessage,
    showToast = ::showToast, removeHighlight = ::removeHighlight,
    openSceneStudio = { openSceneStudio() },
    resolveImageUrl = ::resolveImageUrl, openLightboxList = ::openLightboxList,
    exportColophonToAlbum = ::exportColophonToAlbum, exportQuotePostcardToAlbum = ::exportQuotePostcardToAlbum,
    deleteVolumeColophon = ::deleteVolumeColophon,
    gallery = gallery,
    regenerateScene = { sceneId ->
        closeSheet()
        generateScene(sceneId)
    },
)

private fun TheaterController.typographyActions() = TypographySheetAction(
    change = ::applyTheaterPref,
    setAtmosphere = ::setAtmosphere,
    updateLocalTypographyStyle = ::updateLocalTypographyStyle,
    applyTypographyPreset = ::applyTypographyPreset,
    updateLocalTypography = ::updateLocalTypography,
    resetLocalTypography = ::resetLocalTypography,
    togglePeekMode = ::togglePeekMode,
    toggleStoryTimeTint = ::toggleStoryTimeTint,
    toggleTypingToolbar = ::toggleTypingToolbar,
    toggleActionMotion = ::toggleActionMotion,
)

@Composable
internal fun diagnosticExportAction(gatewayId: String, showToast: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var exporting by remember { mutableStateOf(false) }
    return {
        if (!exporting) {
            exporting = true
            scope.launch {
                try {
                    val document = TheaterLogExporter.exportToDocuments(context, gatewayId)
                    showToast("诊断日志已保存至 Documents/指尖剧场")
                    TheaterLogExporter.shareDiagnosticLog(context, document)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Exception) {
                    TheaterLog.w("MacTools", "diagnostic_export_or_share_failed", err)
                    showToast("诊断日志导出或分享失败")
                } finally {
                    exporting = false
                }
            }
        }
    }
}

internal fun TheaterViewModel.studyActions(diagnostic: () -> Unit) = StudySettingsActions(
    openSheet = ::openSheet, exportLog = diagnostic, disguise = { toggleDisguise(true) },
    wake = ::toggleWakeLock, vibrate = ::toggleVibrateDone, pairing = ::openPairingScreen,
    enterLocal = ::enterLocalWorkspace, enterMac = localWorkspaceCoordinator::enterMacWorkspace,
    sync = vaultSyncActions(), keys = ::exportRelayKeysToVault,
    standalone = ::setStandaloneMode, caffeinate = ::toggleMacCaffeinate,
    refresh = {
        loadBookshelf(refreshModels = true)
        refreshQuota(true)
    },
    quota = { refreshQuota(true) }, byok = ::openByokWizard,
)

@Composable
private fun TheaterSheetSurface(
    reader: ReaderState,
    onDismiss: () -> Unit,
    onBack: () -> Unit,
    content: @Composable (SheetState) -> Unit,
) {
    val sheet = reader.sheet
    if (sheet != SheetState.None) {
        TheaterOpticalSheet(
            onDismiss = onDismiss,
            onBack = onBack.takeIf { reader.sheetBackStack.isNotEmpty() },
        ) {
            content(sheet)
        }
    }
}
