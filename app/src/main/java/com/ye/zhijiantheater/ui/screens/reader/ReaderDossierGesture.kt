package com.ye.zhijiantheater.ui.screens.reader

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlin.math.abs

internal const val READER_DOSSIER_EDGE_DP = 36f
internal const val READER_DOSSIER_MAX_EXCLUSION_DP = 200f

/**
 * Android 10–15 规定单边 systemGestureExclusion 累计上限 200dp，超限会被系统强制截断。
 * 将排除区精准锚定在单手握持拇指活动的中下段 200dp 窗口，上方留给系统原生返回手势。
 */
internal object ReaderDossierGestureLogic {
    fun exclusionRect(widthPx: Float, heightPx: Float, density: Float): Rect {
        if (widthPx <= 0f || heightPx <= 0f || density <= 0f) return Rect.Zero
        val maxHeightPx = (READER_DOSSIER_MAX_EXCLUSION_DP * density).coerceAtMost(heightPx)
        val bottomInsetPx = (64f * density).coerceAtMost((heightPx - maxHeightPx).coerceAtLeast(0f))
        val targetCenterY = heightPx * 0.62f
        val bottom = (targetCenterY + maxHeightPx / 2f).coerceIn(maxHeightPx, heightPx - bottomInsetPx)
        val top = (bottom - maxHeightPx).coerceAtLeast(0f)
        val right = minOf(widthPx * 0.07f, 28f * density)
        return Rect(left = 0f, top = top, right = right, bottom = bottom)
    }

    fun isInActiveBand(yPx: Float, widthPx: Float, heightPx: Float, density: Float): Boolean {
        val rect = exclusionRect(widthPx, heightPx, density)
        return rect.height > 0f && yPx in rect.top..rect.bottom
    }
}

@Composable
internal fun Modifier.readerDossierGesture(enabled: Boolean, onOpen: () -> Unit): Modifier {
    val canOpen by rememberUpdatedState(enabled)
    val openDossier by rememberUpdatedState(onOpen)
    val density = LocalDensity.current.density
    return this
        .systemGestureExclusion { coordinates ->
            ReaderDossierGestureLogic.exclusionRect(
                widthPx = coordinates.size.width.toFloat(),
                heightPx = coordinates.size.height.toFloat(),
                density = density,
            )
        }
        .pointerInput(density) {
            val edgeGuardPx = READER_DOSSIER_EDGE_DP.dp.toPx()
            val triggerPx = 60.dp.toPx()
            val slop = viewConfiguration.touchSlop
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val inBand = ReaderDossierGestureLogic.isInActiveBand(
                    yPx = down.position.y,
                    widthPx = size.width.toFloat(),
                    heightPx = size.height.toFloat(),
                    density = density,
                )
                if (down.position.x > edgeGuardPx || !inBand || !canOpen) return@awaitEachGesture
                val pointerId = down.id
                val origin = down.position
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    if (event.changes.size > 1) break
                    val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                    if (!change.pressed || change.isConsumed) break
                    val dx = change.position.x - origin.x
                    val dy = change.position.y - origin.y
                    if (dx < -slop) break
                    if (abs(dy) > slop * 2f && abs(dy) > abs(dx)) break
                    if (dx > triggerPx && dx > abs(dy) * 1.6f) {
                        if (!canOpen) break
                        change.consume()
                        openDossier()
                        while (true) {
                            val tail = awaitPointerEvent(PointerEventPass.Main)
                            tail.changes.forEach { it.consume() }
                            if (tail.changes.none { it.pressed }) break
                        }
                        break
                    }
                }
            }
        }
}
