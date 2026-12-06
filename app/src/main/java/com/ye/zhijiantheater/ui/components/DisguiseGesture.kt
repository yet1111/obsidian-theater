package com.ye.zhijiantheater.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.unit.dp
import com.ye.zhijiantheater.ui.FingerTravel
import com.ye.zhijiantheater.ui.TwoFingerDisguiseLogic

internal val LocalDisguiseGesture = compositionLocalOf<(() -> Unit)?> { null }
internal val LocalDisguiseActive = compositionLocalOf { false }

@Composable
internal fun Modifier.twoFingerSwipeDownDisguise(): Modifier {
    val trigger = LocalDisguiseGesture.current ?: return this
    return twoFingerSwipeDownDisguise(true, trigger)
}

@Composable
internal fun Modifier.twoFingerSwipeDownDisguise(enabled: Boolean, onTrigger: () -> Unit): Modifier {
    val trigger by rememberUpdatedState(onTrigger)
    if (!enabled) return this
    return pointerInput(Unit) {
        val threshold = 72.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(false, PointerEventPass.Initial)
            var event = awaitPointerEvent(PointerEventPass.Initial)
            while (event.changes.size == 1 && event.changes.first().pressed) {
                if (event.changes.first().uptimeMillis - down.uptimeMillis > 300) return@awaitEachGesture
                event = awaitPointerEvent(PointerEventPass.Initial)
            }
            if (event.changes.size != 2 || event.changes.any { !it.pressed }) return@awaitEachGesture
            val origins = event.changes.associate { it.id to it.position }
            val start = event.changes.first().uptimeMillis
            val span = (event.changes[0].position - event.changes[1].position).getDistance()
            while (true) {
                event = awaitPointerEvent(PointerEventPass.Initial)
                val pair = event.changes
                if (pair.size != 2 || pair.any { !it.pressed || it.id !in origins }) break
                val elapsed = pair.first().uptimeMillis - start
                if (elapsed > 300) break
                val travel = pair.map {
                    val delta = it.position - origins.getValue(it.id)
                    FingerTravel(delta.x, delta.y)
                }
                val spanChange = (pair[0].position - pair[1].position).getDistance() - span
                if (TwoFingerDisguiseLogic.triggers(true, travel, spanChange, threshold, elapsed)) {
                    pair.forEach { it.consume() }
                    trigger()
                    break
                }
            }
        }
    }
}
