package com.ye.zhijiantheater.ui.screens.reader

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.BiasAbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.model.TheaterMessage
import com.ye.zhijiantheater.ui.designsystem.glass.glassPanelSurface
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

@Composable
internal fun VariantSwipeableContainer(
    msg: TheaterMessage,
    eligible: Boolean,
    busy: Boolean,
    onSelectVariant: (String) -> Unit,
    onRegenerate: () -> Unit,
    content: @Composable () -> Unit,
) {
    val caps = remember(msg, eligible, busy) { VariantSwipeLogic.resolveCapabilities(msg, eligible, busy) }
    val enabled by rememberUpdatedState(eligible && !busy)
    val select by rememberUpdatedState(onSelectVariant)
    val regenerate by rememberUpdatedState(onRegenerate)
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val offset = remember { Animatable(0f) }
    var drag by remember { mutableStateOf(VariantSwipeState()) }
    var touchHeightBias by remember { mutableFloatStateOf(0f) }
    var leftInWindowPx by remember { mutableFloatStateOf(0f) }

    val gesture = if (!enabled) Modifier else Modifier.onGloballyPositioned { coords ->
        if (coords.isAttached) leftInWindowPx = coords.positionInWindow().x
    }.pointerInput(msg.id, caps, haptics) {
        val switchPx = VariantSwipeLogic.SWITCH_THRESHOLD_DP.dp.toPx()
        val regenPx = VariantSwipeLogic.REGEN_THRESHOLD_DP.dp.toPx()
        val limitPx = 48.dp.toPx()
        val dossierEdgePx = READER_DOSSIER_EDGE_DP.dp.toPx()
        awaitEachGesture {
            // A clickable descendant can consume down. Only movement establishes ownership.
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Main)
            val touchLike = down.type == PointerType.Touch || down.type == PointerType.Stylus
            if (!touchLike || currentEvent.changes.size != 1) return@awaitEachGesture
            if (leftInWindowPx + down.position.x <= dossierEdgePx) return@awaitEachGesture
            var locked = false
            try {
                while (enabled) {
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!locked) {
                        if (event.changes.size != 1 || change.isConsumed || !enabled) break
                        if (!change.pressed) break
                        val delta = change.position - down.position
                        when (VariantSwipeLogic.decideDrag(delta.x, delta.y, viewConfiguration.touchSlop, event.changes.size, caps)) {
                            VariantDragDecision.YIELD -> break
                            VariantDragDecision.WAIT -> {
                                // The LazyColumn or drawer can take this move later in Main.
                                if (awaitPointerEvent(PointerEventPass.Final).changes.any { it.isConsumed }) break
                                continue
                            }
                            VariantDragDecision.LOCK -> {
                                locked = true
                                touchHeightBias = (2f * down.position.y / size.height.coerceAtLeast(1) - 1f).coerceIn(-0.72f, 0.72f)
                            }
                        }
                    }

                    // Once locked, own all pointer events until release so dragging back to cancel never leaks taps.
                    event.changes.forEach { it.consume() }
                    if (event.changes.size > 1) break
                    val delta = change.position - down.position
                    val next = VariantSwipeLogic.computeState(delta.x, caps, switchPx, regenPx, limitPx)
                    if (VariantSwipeLogic.shouldTriggerHaptic(drag.armedAction, next.armedAction)) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    drag = next
                    if (!change.pressed) {
                        if (enabled) when (next.armedAction) {
                            VariantSwipeDirection.PREV -> caps.prevVariantId?.let(select)
                            VariantSwipeDirection.NEXT -> caps.nextVariantId?.let(select)
                            VariantSwipeDirection.REGENERATE -> regenerate()
                            VariantSwipeDirection.NONE -> Unit
                        }
                        break
                    }
                    scope.launch(start = CoroutineStart.UNDISPATCHED) { offset.snapTo(next.dampedOffsetPx) }
                }
            } finally {
                if (locked) {
                    drag = VariantSwipeState()
                    scope.launch(start = CoroutineStart.UNDISPATCHED) {
                        offset.animateTo(0f, spring(dampingRatio = 0.78f, stiffness = 480f))
                    }
                }
            }
        }
    }

    Box(gesture) {
        Box(Modifier.graphicsLayer { translationX = offset.value }) { content() }
        if (enabled && drag.hintDirection != VariantSwipeDirection.NONE) {
            val edge = if (drag.hintDirection == VariantSwipeDirection.PREV) -1f else 1f
            VariantSwipeEdgePill(drag, caps, Modifier.align(BiasAbsoluteAlignment(edge, touchHeightBias)))
        }
    }
}

@Composable
internal fun VariantSwipeEdgePill(
    state: VariantSwipeState,
    caps: VariantSwipeCapabilities,
    modifier: Modifier = Modifier,
) {
    val armed = state.armedAction != VariantSwipeDirection.NONE
    val label = when (state.hintDirection) {
        VariantSwipeDirection.PREV -> "‹ 上一版 ${caps.activeIndex}/${caps.total}"
        VariantSwipeDirection.NEXT -> "下一版 ${caps.activeIndex + 2}/${caps.total} ›"
        VariantSwipeDirection.REGENERATE -> if (armed) "↻ 松手重写" else "↻ 左滑重写"
        VariantSwipeDirection.NONE -> return
    }
    val palette = LocalTheaterPalette.current
    Text(
        text = label,
        color = when {
            state.armedAction == VariantSwipeDirection.REGENERATE -> palette.warn
            armed -> palette.dialogue
            else -> palette.inkSecondary
        },
        fontSize = 12.sp,
        fontStyle = FontStyle.Normal,
        maxLines = 1,
        modifier = modifier
            .padding(horizontal = 6.dp)
            .graphicsLayer {
                alpha = 0.45f + 0.55f * state.progress
                val s = 0.90f + 0.10f * state.progress
                scaleX = s
                scaleY = s
            }
            .glassPanelSurface(shape = CircleShape, borderColor = if (armed) palette.cardBorderActive else palette.hairline)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    )
}
