package com.ye.zhijiantheater.ui.screens.reader

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.ye.zhijiantheater.ui.*
import com.ye.zhijiantheater.ui.components.FloatingTheaterComposerDock
import com.ye.zhijiantheater.ui.components.RelayModelFormatLogic
import com.ye.zhijiantheater.ui.components.composer.ComposerAction
import com.ye.zhijiantheater.ui.components.composer.ComposerDockState
import com.ye.zhijiantheater.ui.components.formatCompactModelLabel
import com.ye.zhijiantheater.ui.theme.TheaterAtmosphere

internal fun resolveModelPillLabel(modelId: String, state: TheaterUiState, fallback: String): String =
    if (RelayModelFormatLogic.isRelayModelId(modelId)) {
        RelayModelFormatLogic.formatPillLabel(modelId, state.relay.relays, state.connection.isLocalWorkspace)
    } else {
        val raw = state.connection.models.firstOrNull { it.id == modelId }?.label ?: modelId.ifBlank { fallback }
        formatCompactModelLabel(raw)
    }

internal data class ReaderDockCallbacks(
    val onUndo: () -> Unit,
    val dismissInputs: () -> Unit,
)

@Composable
internal fun ReaderDockContent(
    state: TheaterUiState,
    vm: TheaterViewModel,
    data: ReaderTimelineState,
    scroll: ReaderScrollController,
    slotState: MutableState<ReaderBottomSlotState>,
    previewOpacity: MutableState<Float?>,
    callbacks: ReaderDockCallbacks,
    modifier: Modifier = Modifier,
) {
    var slot by slotState
    var autoFocusTick by remember { mutableIntStateOf(0) }
    val prologue = state.session.prologueStatus
    LaunchedEffect(state.session.editingLastUserMsgId) {
        if (state.session.editingLastUserMsgId != null) {
            slot = ReaderBottomModeLogic.openCompose(slot)
            autoFocusTick++
        }
    }
    val openComposeWithFocus: () -> Unit = {
        when {
            state.isOfflineReadOnly -> vm.showToast("当前为离线只读，连接后可续写")
            prologue?.handedOff == false && !prologue.hasUsableModel -> vm.openByokWizard()
            else -> {
                slot = ReaderBottomModeLogic.openCompose(slot)
                autoFocusTick++
            }
        }
    }
    val collapse: () -> Unit = {
        callbacks.dismissInputs()
        slot = ReaderBottomModeLogic.closeToImmersive(slot)
    }
    val openSettingsFromAny: () -> Unit = {
        callbacks.dismissInputs()
        slot = slot.copy(mode = ReaderBottomMode.SETTINGS, settingsTab = null)
    }
    val handleComposerAction: (ComposerAction) -> Unit = { action ->
        if (action == ComposerAction.Send) scroll.attachForUserSend()
        dispatchTheaterAction(TheaterAction.Composer(action), vm, data.theater, callbacks.dismissInputs)
        if (action == ComposerAction.Send && vm.streamingLiveState.value.active) {
            vm.clearRewriteUndo()
            slot = ReaderBottomModeLogic.expireOrClearRewriteUndo(slot)
            collapse()
        }
    }
    ReaderBottomSlot(
        slot = slot,
        undo = callbacks.onUndo,
        primaryDock = {
            if (state.isOfflineReadOnly) {
                ReaderReadOnlyCapsule(
                    hint = "离线只读 · 可调排版或翻阅",
                    hasBg = data.style.prose.hasBg,
                    onTapBody = { vm.showToast("当前为离线只读，连接后可续写") },
                    onOpenSettings = openSettingsFromAny,
                )
            } else {
                PrologueDockSection(
                    prologue,
                    state.session.isStreaming,
                    vm::selectPrologueChoice,
                    vm::openByokWizard,
                    vm::resetPrologueBook,
                    vm::goBackToBookshelf,
                    openComposeWithFocus,
                ) {
                    val model = state.connection.config.selectedModel.ifBlank { data.theater.activeModel }
                    val label = if (state.connection.isLocalWorkspace && state.relay.relays.none { it.enabled }) "接入模型"
                        else resolveModelPillLabel(model, state, ModelDefaults.FALLBACK_SHORT_LABEL)
                    FloatingTheaterComposerDock(
                        state = ComposerDockState(
                            isLocalWorkspace = state.connection.isLocalWorkspace,
                            isStreaming = state.session.isStreaming,
                            suggestLoading = state.director.suggestState.isLoading,
                            showActionDock = state.reader.showActionDock,
                            hasBg = data.style.prose.hasBg,
                            activeModelLabel = label,
                            activeDirectorNoteCount = state.activeDirectorNoteCount,
                            totalLoreCount = state.totalLoreCount,
                            customActionPhrases = state.reader.customActionPhrases,
                            showTypingToolbar = state.connection.config.showTypingToolbar,
                            editing = state.session.editingLastUserMsgId != null,
                            autoFocusTick = autoFocusTick,
                        ),
                        composerTextFlow = vm.composerTextFlow,
                        composerSyncFlow = vm.composerSyncFlow,
                        onAction = handleComposerAction,
                        onCollapse = collapse,
                        onCancelEdit = vm::cancelEditLastUserMessage,
                        onOpenSettings = openSettingsFromAny,
                    )
                }
            }
        },
        settings = {
            Column {
                slot.settingsTab?.let { tab ->
                    ReaderSettingsSubpanel(tab, ReaderSettingsState(
                        data.theater, state.reader.localTypography, TheaterAtmosphere.fromId(state.connection.config.atmosphereId),
                        state.connection.config.eyecareLevel > 0, state.totalLoreCount, state.session.exportingManuscript,
                    ), ReaderSettingsActions(
                        vm::openSheet, vm::switchSession, vm::openNewSessionDialog, { vm.exportCurrentSessionManuscript("md", false) },
                        vm::applyTheaterPref, { size -> vm.updateLocalTypographyStyle { it.copy(fontSizeOverrideSp = size) } },
                        { vm.updateLocalTypography(it, null) }, vm::setAtmosphere, vm.studyVault::eyecare, { vm.togglePeekMode(true) },
                    ), previewOpacity, Modifier.weight(1f, fill = false))
                }
                ReaderProgressRow(data, scroll)
                ReaderSettingsNav(slot.settingsTab, { slot = ReaderBottomModeLogic.toggleSettingsTab(slot, it) }, openComposeWithFocus)
            }
        },
        modifier = modifier,
        hasBg = data.style.prose.hasBg,
    )
}
