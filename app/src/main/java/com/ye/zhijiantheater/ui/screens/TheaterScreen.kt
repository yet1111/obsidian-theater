package com.ye.zhijiantheater.ui.screens

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ye.zhijiantheater.data.model.StreamingLiveState
import com.ye.zhijiantheater.ui.SheetState
import com.ye.zhijiantheater.ui.TheaterUiState
import com.ye.zhijiantheater.ui.TheaterViewModel
import com.ye.zhijiantheater.ui.components.BackdropVeilLogic
import com.ye.zhijiantheater.ui.components.CinemaBackdropLayer
import com.ye.zhijiantheater.ui.components.ProvideProseActionMotion
import com.ye.zhijiantheater.ui.components.rememberProseMotionEnabled
import com.ye.zhijiantheater.ui.screens.reader.*
import com.ye.zhijiantheater.ui.designsystem.glass.LocalBackdropHazeState
import com.ye.zhijiantheater.ui.designsystem.glass.LocalHazeState
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

@Composable
fun TheaterScreen(state: TheaterUiState, vm: TheaterViewModel) {
    val theater = state.session.theater
    val slotState = remember(theater?.project?.id) { mutableStateOf(ReaderBottomModeLogic.resetForBookChange()) }
    ProvideProseActionMotion(state.connection.config.actionMotionEnabled) {
        key(theater?.project?.id, theater?.activeSessionId) {
            ReaderSession(state, vm, slotState)
        }
    }
}

@Composable
private fun ReaderSession(state: TheaterUiState, vm: TheaterViewModel, slotState: MutableState<ReaderBottomSlotState>) {
    var slot by slotState
    val theater = state.session.theater
    val prefs = theater?.prefs
    val hasBg = (theater?.bgEnabled == true || prefs?.bgEnabled == true) && !theater?.bgImageUrl.isNullOrBlank()
    val resolvedBgUrl = remember(theater?.bgImageUrl, state.connection.activeBaseUrl) {
        theater?.bgImageUrl?.let(vm::resolveImageUrl).orEmpty()
    }
    val previewOpacity = remember { mutableStateOf<Float?>(null) }
    val heroineAvatarThumb = remember(theater?.heroineAvatarUrl, state.connection.activeBaseUrl) {
        theater?.heroineAvatarUrl?.let(vm::resolveImageUrl).orEmpty()
    }
    val playerAvatarThumb = remember(theater?.playerAvatarUrl, state.connection.activeBaseUrl) {
        theater?.playerAvatarUrl?.let(vm::resolveImageUrl).orEmpty()
    }
    val sessionKey = theater?.let { "${it.project.id}:${it.activeSessionId}" }.orEmpty()
    val scroll = rememberReaderScrollController(sessionKey)
    val reveal = remember { StreamRevealHolder() }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val textToolbar = LocalTextToolbar.current
    val dismissInputs: () -> Unit = {
        textToolbar.hide()
        focus.clearFocus()
        keyboard?.hide()
        if (state.reader.showActionDock) vm.closeActionDock()
    }
    LaunchedEffect(scroll.listState.isScrollInProgress) {
        if (scroll.listState.isScrollInProgress && textToolbar.status == TextToolbarStatus.Shown) textToolbar.hide()
    }
    val data = readerTimelineState(state, vm, hasBg, heroineAvatarThumb, playerAvatarThumb)
    val overlayOpen = state.reader.sheet != SheetState.None || state.session.showNewSessionDialog ||
        state.reader.longPressedMessage != null || state.reader.textSelectorMessage != null || state.reader.lightboxItems.isNotEmpty() ||
        state.reader.isPeekMode || state.reader.isDisguised || state.reader.isSearchActive
    BackHandler(enabled = !overlayOpen && !state.reader.showActionDock && slot.mode != ReaderBottomMode.IMMERSIVE) {
        val back = ReaderBottomModeLogic.onBackPressed(slot)
        if (back is ReaderBackOutcome.UpdateSlot) {
            if (slot.mode == ReaderBottomMode.COMPOSE) dismissInputs()
            slot = back.next
        }
    }
    val pendingUndo by vm.rewriteUndoFlow.collectAsStateWithLifecycle()
    LaunchedEffect(pendingUndo, theater?.project?.id, theater?.activeSessionId) {
        val scoped = pendingUndo?.takeIf {
            theater != null && (it.bookId.isBlank() || it.bookId == theater.project.id) &&
                (it.sessionId.isBlank() || it.sessionId == theater.activeSessionId)
        }
        slot = slot.copy(rewriteUndo = scoped)
    }
    DisposableEffect(sessionKey) {
        onDispose {
            vm.clearRewriteUndo()
            slot = ReaderBottomModeLogic.expireOrClearRewriteUndo(slot)
        }
    }
    LaunchedEffect(slot.rewriteUndo) {
        val pending = slot.rewriteUndo ?: return@LaunchedEffect
        delay((pending.expiresAtMs - SystemClock.uptimeMillis()).coerceAtLeast(0))
        if (slot.rewriteUndo == pending) {
            vm.clearRewriteUndo()
            slot = ReaderBottomModeLogic.expireOrClearRewriteUndo(slot)
        }
    }
    val scope = rememberCoroutineScope()
    val undo: () -> Unit = {
        val pending = ReaderBottomModeLogic.activeRewriteUndo(slot, SystemClock.uptimeMillis())
        vm.clearRewriteUndo()
        slot = ReaderBottomModeLogic.expireOrClearRewriteUndo(slot)
        if (pending != null && theater != null) scope.launch {
            restoreReaderRewrite(vm, theater.project.id, theater.activeSessionId, pending)
        }
    }
    val onAction: (TheaterAction) -> Unit = { action ->
        dispatchTheaterAction(action, vm, theater, dismissInputs)
    }
    ReaderSessionEffects(data, state.reader, sessionKey, scroll, vm.streamingLiveState, onAction)
    val duration = if (rememberProseMotionEnabled()) 220 else 0
    val topVisible = slot.topBarVisible || state.reader.isSearchActive || state.connection.config.keepTopBarVisible
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val stageData = ReaderStageState(
        state = state,
        data = data,
        hasBg = hasBg,
        resolvedBgUrl = resolvedBgUrl,
        heroineAvatarThumb = heroineAvatarThumb,
        playerAvatarThumb = playerAvatarThumb,
        topVisible = topVisible,
        overlayOpen = overlayOpen,
        statusBarTop = statusBarTop,
        sessionKey = sessionKey,
        duration = duration,
    )
    ReaderStageShell(
        stage = stageData,
        vm = vm,
        scroll = scroll,
        reveal = reveal,
        slotState = slotState,
        previewOpacity = previewOpacity,
        onAction = onAction,
        callbacks = ReaderDockCallbacks(undo, dismissInputs),
    )
}

private data class ReaderStageState(
    val state: TheaterUiState,
    val data: ReaderTimelineState?,
    val hasBg: Boolean,
    val resolvedBgUrl: String,
    val heroineAvatarThumb: String,
    val playerAvatarThumb: String,
    val topVisible: Boolean,
    val overlayOpen: Boolean,
    val statusBarTop: Dp,
    val sessionKey: String,
    val duration: Int,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReaderStageShell(
    stage: ReaderStageState,
    vm: TheaterViewModel,
    scroll: ReaderScrollController,
    reveal: StreamRevealHolder,
    slotState: MutableState<ReaderBottomSlotState>,
    previewOpacity: MutableState<Float?>,
    onAction: (TheaterAction) -> Unit,
    callbacks: ReaderDockCallbacks,
) {
    val state = stage.state
    val data = stage.data
    val theater = state.session.theater
    var slot by slotState
    val palette = LocalTheaterPalette.current
    val imeVisible = WindowInsets.isImeVisible
    val density = LocalDensity.current
    val imeInsets = WindowInsets.ime
    val navInsets = WindowInsets.navigationBars
    val initialCapsulePx = with(density) { 64.dp.roundToPx() }
    val settledImeState = remember(stage.sessionKey) { mutableIntStateOf(0) }
    val settledImePx by settledImeState
    val capsuleHeightState = remember(stage.sessionKey) { mutableIntStateOf(initialCapsulePx) }
    val capsuleHeightPx by capsuleHeightState
    var stageHeightPx by remember(stage.sessionKey) { mutableIntStateOf(0) }
    var topBarHeightPx by remember(stage.sessionKey) { mutableIntStateOf(0) }
    val imeTracker = remember(stage.sessionKey) { ImeMotionTracker() }
    val latestOverlayOpen by rememberUpdatedState(stage.overlayOpen)

    val navBottomPx = navInsets.getBottom(density)
    val baseBottomPx = capsuleHeightPx + navBottomPx
    val totalBottomPx = baseBottomPx + settledImePx
    val listBottomPadding = with(density) { totalBottomPx.coerceAtLeast(0).toDp() } + 24.dp
    val navBottomClearance = with(density) { baseBottomPx.coerceAtLeast(0).toDp() } + 14.dp
    val effectiveTopBarPx = if (stage.topVisible) topBarHeightPx else 0
    val measuredTopDp = if (effectiveTopBarPx > 0) with(density) { effectiveTopBarPx.toDp() } else stage.statusBarTop + 56.dp
    val topEdge = ReaderEdgeFadeLogic.topEdge(stage.topVisible, stage.statusBarTop, measuredTopDp)
    val viewportTopPadding = (topEdge.listPadding - stage.statusBarTop).coerceAtLeast(8.dp)
    val viewportMask = Modifier
        .fillMaxSize()
        .padding(top = stage.statusBarTop)
        .clipToBounds()
        .readerViewportEdgeFade(topEdge, palette.bg, stage.hasBg, clippedTopOffset = stage.statusBarTop)
    val resolvedNoticeTopOffset = if (stage.topVisible) measuredTopDp + 6.dp else stage.statusBarTop + 8.dp
    val maxDockLiftPx = if (stageHeightPx > 0) {
        (stageHeightPx - capsuleHeightPx - effectiveTopBarPx).coerceAtLeast(0)
    } else Int.MAX_VALUE

    ReaderImeSyncEffect(
        scroll = scroll,
        overlayOpen = latestOverlayOpen,
        settledImeState = settledImeState,
        tracker = imeTracker,
        currentBaseBottomPx = { capsuleHeightPx + navInsets.getBottom(density) },
    )

    val hazeState = remember(stage.sessionKey) { HazeState() }
    val backdropHazeState = remember(stage.sessionKey) { HazeState() }
    var backdropLuminance by remember(stage.resolvedBgUrl) { mutableFloatStateOf(0f) }
    val stagePalette = rememberAdaptiveStagePalette(
        state.connection.config.atmosphereId, stage.hasBg, state.isNightDimEffective, state.storyTimePeriod, backdropLuminance,
    )
    val paperAlpha = BackdropVeilLogic.bookPaperAlpha(
        opacity = previewOpacity.value ?: theater?.prefs?.bgOpacity ?: BackdropVeilLogic.DEFAULT_OPACITY,
        nightDim = state.isNightDimEffective,
        backdropLuminance = backdropLuminance,
    )

    CompositionLocalProvider(
        LocalTheaterPalette provides stagePalette,
        LocalBookPaperAlpha provides paperAlpha,
        LocalHazeState provides hazeState,
        LocalBackdropHazeState provides backdropHazeState,
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .clipToBounds()
                .onSizeChanged { stageHeightPx = it.height },
        ) {
            Box(Modifier.fillMaxSize().hazeSource(hazeState)) {
                Box(Modifier.fillMaxSize().hazeSource(backdropHazeState)) {
                    ReaderStageBackdrop(stage.state, stage.resolvedBgUrl, stage.hasBg, previewOpacity.value) {
                        backdropLuminance = it
                    }
                }
                if (!state.reader.isPeekMode) {
                    Box(viewportMask) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    val nav = navInsets.getBottom(density)
                                    val lift = ReaderImeLiftLogic.netImeLiftPx(imeInsets.getBottom(density), nav)
                                    if (lift > settledImePx && !imeTracker.wasAboveSettled) {
                                        imeTracker.wasAboveSettled = true
                                        imeTracker.effectiveGapPx = Snapshot.withoutReadObservation {
                                            scroll.gapBelowContentPx()
                                        }
                                    } else if (lift <= settledImePx && settledImePx == 0) {
                                        imeTracker.wasAboveSettled = false
                                    }
                                    val preRetract = if (settledImePx > 0 && lift < settledImePx) {
                                        Snapshot.withoutReadObservation {
                                            scroll.preRetractAvailablePx((settledImePx - lift).toFloat())
                                        }
                                    } else 0f
                                    translationY = ReaderImeLiftLogic.contentTranslationYPx(
                                        imeLiftPx = lift,
                                        settledImePx = settledImePx,
                                        effectiveGapPx = imeTracker.effectiveGapPx,
                                        pendingCommitLiftPx = scroll.pendingCommitLiftPx,
                                        preRetractAvailablePx = preRetract,
                                        overlayOpen = latestOverlayOpen,
                                        dragging = scroll.dragging,
                                    )
                                },
                        ) {
                            if (data != null) {
                                val label: (String) -> String = { id -> resolveModelPillLabel(id, state, id) }
                                val actions = ReaderUiActions(vm::resolveImageUrl, label, onAction) { center ->
                                    val composerBusy = imeVisible || state.reader.showActionDock ||
                                        slot.mode == ReaderBottomMode.COMPOSE
                                    if (composerBusy) {
                                        callbacks.dismissInputs()
                                        slot = ReaderBottomModeLogic.closeToImmersive(slot)
                                    } else if (center) {
                                        slot = ReaderBottomModeLogic.onCenterTap(
                                            slot, data.isStreamingVisibleHere, stage.overlayOpen,
                                        )
                                    }
                                }
                                ReaderViewport(
                                    data = data,
                                    scroll = scroll,
                                    reveal = reveal,
                                    streaming = vm.streamingLiveState,
                                    topPadding = viewportTopPadding,
                                    bottomPadding = listBottomPadding,
                                    actions = actions,
                                )
                            } else if (state.isLoading) {
                                CircularProgressIndicator(
                                    Modifier.align(Alignment.Center),
                                    color = palette.accent,
                                    strokeWidth = 2.5.dp,
                                )
                            }
                        }
                    }
                }
            }
            ReaderPeekModeExit(state.reader.isPeekMode) { vm.togglePeekMode(false) }
            AnimatedVisibility(
                !state.reader.isPeekMode,
                enter = fadeIn(tween(stage.duration)),
                exit = fadeOut(tween(stage.duration)),
            ) {
                Box(Modifier.fillMaxSize()) {
                    ReaderTopBar(
                        state, stage.heroineAvatarThumb, stage.playerAvatarThumb,
                        stage.hasBg, stage.topVisible, onAction,
                        modifier = Modifier.align(Alignment.TopCenter).onSizeChanged {
                            if (it.height > 0 && it.height != topBarHeightPx) topBarHeightPx = it.height
                        },
                    )
                    ReaderStageOverlays(
                        stage = stage,
                        vm = vm,
                        scroll = scroll,
                        slotState = slotState,
                        previewOpacity = previewOpacity,
                        callbacks = callbacks,
                        imeTracker = imeTracker,
                        layout = StageOverlayLayout(
                            settledImePx = settledImePx,
                            maxDockLiftPx = maxDockLiftPx,
                            navBottomClearance = navBottomClearance,
                            noticeTopOffset = resolvedNoticeTopOffset,
                            capsuleHeightState = capsuleHeightState,
                        ),
                    )
                }
            }
        }
    }
}

private data class StageOverlayLayout(
    val settledImePx: Int,
    val maxDockLiftPx: Int,
    val navBottomClearance: Dp,
    val noticeTopOffset: Dp,
    val capsuleHeightState: MutableIntState,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BoxScope.ReaderStageOverlays(
    stage: ReaderStageState,
    vm: TheaterViewModel,
    scroll: ReaderScrollController,
    slotState: MutableState<ReaderBottomSlotState>,
    previewOpacity: MutableState<Float?>,
    callbacks: ReaderDockCallbacks,
    imeTracker: ImeMotionTracker,
    layout: StageOverlayLayout,
) {
    val state = stage.state
    val data = stage.data
    val slot by slotState
    val imeVisible = WindowInsets.isImeVisible
    val density = LocalDensity.current
    val imeInsets = WindowInsets.ime
    val navInsets = WindowInsets.navigationBars
    val latestOverlayOpen by rememberUpdatedState(stage.overlayOpen)
    var capsuleHeightPx by layout.capsuleHeightState

    if (data != null) {
        ReaderNavigation(
            data = data,
            scroll = scroll,
            showActionDock = state.reader.showActionDock,
            bottomClearance = layout.navBottomClearance,
            modifier = Modifier.offset {
                val nav = navInsets.getBottom(density)
                val lift = ReaderImeLiftLogic.netImeLiftPx(imeInsets.getBottom(density), nav)
                IntOffset(0, ReaderImeLiftLogic.dockOffsetYPx(lift, layout.maxDockLiftPx))
            },
        )
        ReaderDockContent(
            state = state,
            vm = vm,
            data = data,
            scroll = scroll,
            slotState = slotState,
            previewOpacity = previewOpacity,
            callbacks = callbacks,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .onSizeChanged { size ->
                    val navNow = navInsets.getBottom(density)
                    val baseCapsule = (size.height - navNow).coerceAtLeast(0)
                    val rawDelta = baseCapsule - capsuleHeightPx
                    if (rawDelta != 0) {
                        val gapNow = Snapshot.withoutReadObservation { scroll.gapBelowContentPx() }
                        val shouldFollow = scroll.mode == FollowMode.Attached ||
                            state.reader.showActionDock || imeVisible
                        val dockScroll = ReaderImeLiftLogic.dockHeightScrollDeltaPx(
                            previousDockPx = capsuleHeightPx,
                            currentDockPx = baseCapsule,
                            gapBelowContentPx = gapNow,
                            overlayOpen = latestOverlayOpen,
                            dragging = scroll.dragging,
                            shouldFollowUpward = shouldFollow,
                        )
                        if (imeTracker.wasAboveSettled && layout.settledImePx == 0 && rawDelta > 0) {
                            imeTracker.effectiveGapPx = (imeTracker.effectiveGapPx - rawDelta).coerceAtLeast(0f)
                        }
                        val expectedPad = baseCapsule + navNow + layout.settledImePx
                        scroll.enqueueDockScrollDelta(dockScroll, expectedPad)
                        capsuleHeightPx = baseCapsule
                    }
                }
                .offset {
                    val nav = navInsets.getBottom(density)
                    val lift = ReaderImeLiftLogic.netImeLiftPx(imeInsets.getBottom(density), nav)
                    IntOffset(0, ReaderImeLiftLogic.dockOffsetYPx(lift, layout.maxDockLiftPx))
                },
        )
    }
    val suppressRecap = imeVisible || state.reader.showActionDock || state.session.editingLastUserMsgId != null
    ReaderFloatingNoticesOverlay(
        state = state,
        vm = vm,
        bottomMode = slot.mode,
        suppressRecap = suppressRecap,
        topOffset = layout.noticeTopOffset,
        modifier = Modifier.align(Alignment.TopCenter),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReaderImeSyncEffect(
    scroll: ReaderScrollController,
    overlayOpen: Boolean,
    settledImeState: MutableIntState,
    tracker: ImeMotionTracker,
    currentBaseBottomPx: () -> Int,
) {
    val density = LocalDensity.current
    val imeInsets = WindowInsets.ime
    val imeTargetInsets = WindowInsets.imeAnimationTarget
    val navInsets = WindowInsets.navigationBars
    val latestOverlayOpen by rememberUpdatedState(overlayOpen)
    val latestBaseBottomPx by rememberUpdatedState(currentBaseBottomPx)

    LaunchedEffect(scroll, imeInsets, imeTargetInsets, navInsets, density) {
        snapshotFlow {
            val nav = navInsets.getBottom(density)
            val now = imeInsets.getBottom(density)
            val target = imeTargetInsets.getBottom(density)
            Triple(nav, now, target)
        }.collect { (nav, now, target) ->
            val lift = ReaderImeLiftLogic.netImeLiftPx(now, nav)
            val targetLift = ReaderImeLiftLogic.netImeLiftPx(target, nav)
            val animating = ReaderImeLiftLogic.isImeAnimating(now, target)
            scroll.imeAnimating = animating
            val previousSettled = settledImeState.intValue
            val nextSettled = ReaderImeLiftLogic.nextSettledImePx(previousSettled, lift, targetLift, animating)
            if (nextSettled != previousSettled) {
                if (nextSettled > previousSettled && !latestOverlayOpen && !scroll.dragging) {
                    val gap = if (tracker.wasAboveSettled) tracker.effectiveGapPx else scroll.gapBelowContentPx()
                    val commitPx = ReaderImeLiftLogic.contentLiftAmountPx(nextSettled, previousSettled, gap)
                    val expectedAfterPad = latestBaseBottomPx() + nextSettled
                    scroll.stageImeCommitLift(commitPx, expectedAfterPad)
                    tracker.wasAboveSettled = false
                    tracker.effectiveGapPx = 0f
                } else if (nextSettled < previousSettled && !latestOverlayOpen) {
                    val gapAfterRetract = scroll.retractForImeClose(previousSettled, nextSettled)
                    tracker.effectiveGapPx = gapAfterRetract
                    tracker.wasAboveSettled = lift > nextSettled
                } else {
                    tracker.wasAboveSettled = false
                    tracker.effectiveGapPx = 0f
                }
                settledImeState.intValue = nextSettled
            } else if (!animating && lift == 0) {
                tracker.wasAboveSettled = false
                tracker.effectiveGapPx = 0f
            }
        }
    }
}

private class ImeMotionTracker(
    var wasAboveSettled: Boolean = false,
    var effectiveGapPx: Float = 0f,
)

private data class ReaderUiActions(
    val resolveUrl: (String) -> String,
    val variantLabel: (String) -> String,
    val dispatch: (TheaterAction) -> Unit,
    val onBodyTap: (Boolean) -> Unit,
)

@Composable
private fun ReaderViewport(
    data: ReaderTimelineState,
    scroll: ReaderScrollController,
    reveal: StreamRevealHolder,
    streaming: StateFlow<StreamingLiveState>,
    topPadding: Dp,
    bottomPadding: Dp,
    actions: ReaderUiActions,
) {
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    val touch = remember { ReaderTouch() }
    val edge = with(LocalDensity.current) { 24.dp.toPx() }
    LaunchedEffect(scroll) { scroll.drainViewportCompensation() }
    LaunchedEffect(scroll) { scroll.drainImeCommits() }
    val tap: () -> Unit = {
        val point = touch.point
        touch.point = null
        val center = point != null && ReaderBottomModeLogic.isInCenterTapZone(
            point.x, point.y, viewport.width.toFloat(), viewport.height.toFloat(), edge,
        )
        actions.onBodyTap(center)
    }
    ReaderTimelineList(
        data, scroll, streaming, reveal, actions.resolveUrl, actions.variantLabel,
        { if (it == TheaterAction.DismissInputs) tap() else actions.dispatch(it) },
        topPadding = topPadding,
        bottomPadding = bottomPadding,
        modifier = Modifier.fillMaxSize().nestedScroll(scroll.detachConnection)
            .onSizeChanged { viewport = it }
            .pointerInput(touch) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    touch.point = if (currentEvent.changes.size == 1) down.position else null
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val single = event.changes.singleOrNull()
                        touch.point = if (touch.point != null && single?.id == down.id) single.position else null
                    } while (event.changes.any { it.pressed })
                }
            }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = tap),
    )
}

private class ReaderTouch(var point: Offset? = null)
