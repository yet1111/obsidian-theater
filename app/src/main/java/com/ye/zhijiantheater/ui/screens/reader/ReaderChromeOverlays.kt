package com.ye.zhijiantheater.ui.screens.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.model.ReturnRecapSnapshot
import com.ye.zhijiantheater.ui.TheaterController
import com.ye.zhijiantheater.ui.TheaterUiState
import com.ye.zhijiantheater.ui.components.BackdropVeilLogic
import com.ye.zhijiantheater.ui.components.CinemaBackdropLayer
import com.ye.zhijiantheater.ui.components.FloatingTheaterTopBar
import com.ye.zhijiantheater.ui.components.composer.FloatingScrollBottomButton
import com.ye.zhijiantheater.ui.components.overlays.ReturnRecapGlassCard
import com.ye.zhijiantheater.ui.components.overlays.VaultSyncNoticeCard
import com.ye.zhijiantheater.ui.components.overlays.WaterlineSealChip
import com.ye.zhijiantheater.ui.components.overlays.vaultSyncActions
import com.ye.zhijiantheater.ui.components.rememberProseMotionEnabled
import com.ye.zhijiantheater.ui.components.topbar.TheaterTopBarState
import com.ye.zhijiantheater.ui.designsystem.glass.glassPanelSurface
import com.ye.zhijiantheater.ui.designsystem.glass.pressScale
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import kotlinx.coroutines.launch

@Composable
internal fun ReaderPeekModeExit(visible: Boolean, close: () -> Unit) {
    if (!visible) return
    val palette = LocalTheaterPalette.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() },
                onClick = close,
            ),
    ) {
        Text(
            text = "点击任意处 · 退出纯享赏图",
            color = palette.ink,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            fontStyle = FontStyle.Normal,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 28.dp)
                .pressScale(onClick = close, pressedScale = 0.94f)
                .glassPanelSurface(
                    shape = CircleShape,
                    fill = palette.bgAlpha(0.70f),
                    borderColor = palette.cardBorder,
                    glintInset = 18.dp,
                )
                .padding(horizontal = 20.dp, vertical = 10.dp),
        )
    }
}

@Composable
internal fun ReaderTopBar(
    state: TheaterUiState,
    heroineAvatarThumb: String,
    playerAvatarThumb: String,
    hasBg: Boolean,
    visible: Boolean,
    onAction: (TheaterAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val theater = state.session.theater
    val waterline = state.contextWaterline
    val turns = theater?.health?.turns ?: remember(theater?.messages, theater?.hasMore) {
        theater?.takeUnless { it.hasMore }?.messages?.count { it.role == "assistant" && !it.isOoc }
    }
    val duration = if (rememberProseMotionEnabled()) 220 else 0
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(tween(duration)) + slideInVertically(tween(duration)) { -it },
        exit = fadeOut(tween(duration)) + slideOutVertically(tween(duration)) { -it },
    ) {
        FloatingTheaterTopBar(
            state = TheaterTopBarState(
                bookTitle = theater?.project?.let { it.title.ifBlank { it.name } }.orEmpty(),
                turns = turns,
                heroineName = theater?.heroineName?.ifBlank { theater.project.name }.orEmpty(),
                heroineAvatarUrl = heroineAvatarThumb,
                playerAvatarUrl = playerAvatarThumb,
                stageShort = theater?.let { it.moment?.stageShort.orEmpty().ifBlank { it.project.stageLabel } }.orEmpty(),
                storyDate = theater?.project?.storyDate.orEmpty(),
                hasBg = hasBg,
                healthLevel = theater?.health?.advice?.level,
                isSearchActive = state.reader.isSearchActive,
                searchQuery = state.reader.searchQuery,
                searchMatchCount = state.reader.searchMatchMsgIds.size,
                searchMatchCursor = state.reader.searchMatchCursor,
                totalLoreCount = state.totalLoreCount,
                waterlineRatio = waterline.ratio,
                waterlineLevel = waterline.level,
            ),
            onAction = { onAction(TheaterAction.TopBar(it)) },
        )
    }
}

@Composable
internal fun BoxScope.ReaderNavigation(
    data: ReaderTimelineState,
    scroll: ReaderScrollController,
    showActionDock: Boolean,
    bottomClearance: Dp = 14.dp,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val hasHistory = remember(data.items) { data.items.count { it is TimelineItem.Message } > 2 }
    val streaming = data.isStreamingVisibleHere
    val density = LocalDensity.current
    val idleThresholdPx = with(density) { 140.dp.roundToPx() }
    val streamingThresholdPx = with(density) { 48.dp.roundToPx() }
    val showButton by remember(scroll, streaming, idleThresholdPx, streamingThresholdPx) {
        derivedStateOf {
            ReaderScrollLogic.shouldShowScrollBottomButton(
                canScrollForward = scroll.listState.canScrollForward,
                distanceFromBottomPx = scroll.distanceFromBottomPx(),
                idleThresholdPx = idleThresholdPx,
                streamingDetached = streaming && scroll.mode == FollowMode.Detached,
                streamingThresholdPx = streamingThresholdPx,
            )
        }
    }
    AnimatedVisibility(
        visible = !showActionDock && (hasHistory || streaming) && showButton,
        enter = fadeIn(tween(180)),
        exit = ExitTransition.None,
        modifier = modifier
            .align(Alignment.BottomEnd)
            .padding(end = 16.dp, bottom = bottomClearance),
    ) {
        FloatingScrollBottomButton(
            hasStreamingUpdate = data.isStreamingVisibleHere,
            onClick = {
                scope.launch {
                    scroll.position(data.items.lastIndex, 0, data.isStreamingVisibleHere, animate = true)
                }
            },
        )
    }
}

@Composable
internal fun ReaderFloatingNoticesOverlay(
    state: TheaterUiState,
    vm: TheaterController,
    bottomMode: ReaderBottomMode,
    suppressRecap: Boolean,
    topOffset: Dp,
    modifier: Modifier = Modifier,
) {
    val theater = state.session.theater ?: return
    val activeRecap = state.session.returnRecap?.takeIf { it.projectId == theater.project.id }
    val lastShownRecap = remember(theater.project.id) { mutableStateOf<ReturnRecapSnapshot?>(null) }
    LaunchedEffect(activeRecap) {
        if (activeRecap != null) lastShownRecap.value = activeRecap
    }
    val recapForDisplay = activeRecap ?: lastShownRecap.value
    val waterline = state.contextWaterline
    val hasRecap = ReaderBottomModeLogic.shouldShowReturnRecap(
        hasRecap = activeRecap != null,
        isSearchActive = state.reader.isSearchActive,
        isImeVisible = suppressRecap,
        bottomMode = bottomMode,
    )
    val hasWaterline = ReaderBottomModeLogic.shouldShowWaterlineBanner(
        showWaterline = state.showWaterlineSealBanner,
        isSearchActive = state.reader.isSearchActive,
        isImeVisible = suppressRecap,
    )

    Column(
        modifier = modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = topOffset, bottom = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (!state.connection.isLocalWorkspace) VaultSyncNoticeCard(state.connection, vm.vaultSyncActions(), theater.project.id)
        AnimatedVisibility(
            visible = hasRecap,
            enter = fadeIn(tween(180)) + slideInVertically(tween(180)) { -it / 2 },
            exit = fadeOut(tween(120)) + slideOutVertically(tween(120)) { -it / 2 },
        ) {
            recapForDisplay?.let { recap ->
                ReturnRecapGlassCard(
                    recap = recap,
                    heroineName = theater.heroineName,
                    onDismiss = { vm.dismissReturnRecap() },
                    modifier = Modifier.fillMaxWidth().widthIn(max = 520.dp),
                )
            }
        }
        AnimatedVisibility(
            visible = hasWaterline,
            enter = fadeIn(tween(180)) + slideInVertically(tween(180)) { -it / 2 },
            exit = fadeOut(tween(120)) + slideOutVertically(tween(120)) { -it / 2 },
        ) {
            WaterlineSealChip(
                hint = waterline.promptHint,
                onSealVolume = vm::openNewSessionDialog,
                onDismiss = vm::dismissWaterlineHint,
                modifier = Modifier.widthIn(max = 460.dp),
            )
        }
    }
}

@Composable
internal fun ReaderStageBackdrop(
    state: TheaterUiState,
    resolvedBgUrl: String,
    hasBg: Boolean,
    previewOpacity: Float?,
    onLuminanceMeasured: (Float) -> Unit,
) {
    val prefs = state.session.theater?.prefs
    CinemaBackdropLayer(
        resolvedBgUrl,
        hasBg,
        previewOpacity ?: prefs?.bgOpacity ?: BackdropVeilLogic.DEFAULT_OPACITY,
        prefs?.bgFit ?: "cover",
        prefs?.bgFocusX ?: 50,
        state.reader.isPeekMode,
        state.isNightDimEffective,
        onLuminanceMeasured = onLuminanceMeasured,
    )
}
