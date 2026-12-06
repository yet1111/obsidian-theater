package com.ye.zhijiantheater.ui.screens.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import com.ye.zhijiantheater.ui.theme.TheaterFonts
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ye.zhijiantheater.data.model.StreamingLiveState
import com.ye.zhijiantheater.data.model.FontFamilyPreset
import com.ye.zhijiantheater.ui.components.resolveEffectiveFontSizeSp
import com.ye.zhijiantheater.data.model.LayoutMode
import com.ye.zhijiantheater.ui.DirectorNoteComposer
import com.ye.zhijiantheater.ui.SendReceiptStateMachine
import com.ye.zhijiantheater.ui.TheaterUiState
import com.ye.zhijiantheater.ui.components.rememberProseStyle
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Composable
internal fun readerTimelineState(
    state: TheaterUiState,
    vm: com.ye.zhijiantheater.ui.TheaterViewModel,
    hasBg: Boolean,
    heroineAvatarThumb: String,
    playerAvatarThumb: String,
): ReaderTimelineState? {
    val theater = state.session.theater
    val prefs = theater?.prefs
    val localTypography = state.reader.localTypography
    val fontSizeSp = resolveEffectiveFontSizeSp(prefs?.fontSize, localTypography)
    val fontFamily = if (FontFamilyPreset.fromId(prefs?.fontFamily) == FontFamilyPreset.Serif) {
        TheaterFonts.serif
    } else {
        TheaterFonts.sans
    }
    val isBookMode = LayoutMode.fromId(prefs?.layoutMode) == LayoutMode.Book
    val lineHeightMult = state.reader.localTypography.lineHeightMultiplier
    val paraSpacingDp = state.reader.localTypography.paragraphSpacingDp
    val highlightQuery = if (state.reader.isSearchActive) state.reader.searchQuery.trim() else ""

    val showOoc = prefs?.showOoc == true
    val visibleMessages = remember(theater?.messages, showOoc) {
        theater?.messages?.filter { showOoc || !it.isOoc }.orEmpty()
    }
    val projectId = theater?.project?.id
    val sessionId = theater?.activeSessionId
    val draftState by vm.interruptedDraft.draft.collectAsStateWithLifecycle()
    val draft = draftState.dataOrNull?.takeIf {
        it.ownerKey == state.connection.workspace.ownerKey && it.sessionId == sessionId &&
            vm.interruptedDraft.matches(projectId, sessionId)
    }
    val streamSlot by key(projectId, sessionId) {
        val select = remember(projectId, sessionId) {
            { live: StreamingLiveState ->
                if (live.active && live.projectId == projectId && live.sessionId == sessionId) live.replaceTarget() else null
            }
        }
        val flow = vm.streamingLiveState
        remember(flow, select) { flow.map(select).distinctUntilChanged() }
            .collectAsStateWithLifecycle(initialValue = currentStreamSlot(flow, select))
    }
    val highlightedIds by vm.highlightedMsgIdsFlow.collectAsStateWithLifecycle()
    val visibleSessionReceipts by vm.visibleSessionReceiptsFlow.collectAsStateWithLifecycle()
    val receiptsByMsgId = remember(visibleSessionReceipts) {
        visibleSessionReceipts.associateBy { it.localMsgId }
    }
    val orphanReceipts = remember(visibleSessionReceipts, visibleMessages) {
        SendReceiptStateMachine.filterOrphanReceipts(visibleSessionReceipts, visibleMessages)
    }

    // Swipe / edit-last targets: only the final story turn of a phone-writable session is eligible.
    val lastStoryAsstMsgId = remember(theater?.messages) {
        theater?.messages?.lastOrNull {
            it.role == "assistant" && !it.isOoc && it.saveSummary.isBlank() && it.kind != "save" && !DirectorNoteComposer.isOoc(it.text)
        }?.id
    }
    val style = ReaderStyle(
        rememberProseStyle(fontSizeSp, fontFamily, prefs?.dialogueAccent != false, hasBg,
            lineHeightMult, paraSpacingDp, isBookMode, localTypography),
        highlightQuery,
    )
    val streaming = streamSlot != null
    val activeReplaceTargetId = streamSlot.orEmpty()
    val items = remember(theater, visibleMessages, orphanReceipts, streaming, activeReplaceTargetId, draft) {
        theater?.let { buildTimelineItems(it, visibleMessages, orphanReceipts, streaming, activeReplaceTargetId, draft) }.orEmpty()
    }
    return theater?.let {
        ReaderTimelineState(
            isOfflineCache = state.connection.isOfflineCache,
            standaloneMode = state.connection.standaloneMode, canEnterStandalone = state.connection.canEnterStandalone,
            theater = it, style = style, heroineAvatarUrl = heroineAvatarThumb, playerAvatarUrl = playerAvatarThumb,
            items = items, highlightedIds = highlightedIds, receiptsByMsgId = receiptsByMsgId,
            pendingReceipts = state.session.pendingReceipts, isSearchActive = state.reader.isSearchActive,
            searchMatchId = state.reader.searchMatchMsgIds.getOrNull(state.reader.searchMatchCursor),
            isFocusMode = state.reader.isFocusMode, isLoadingOlder = state.isLoadingOlder, isStreamingVisibleHere = streaming,
            swipeBusyMsgId = state.session.swipeBusyMsgId,
            lastStoryAsstMsgId = lastStoryAsstMsgId.takeUnless {
                state.session.prologueStatus?.handedOff == false || state.session.isStreaming
            },
        )
    }
}
