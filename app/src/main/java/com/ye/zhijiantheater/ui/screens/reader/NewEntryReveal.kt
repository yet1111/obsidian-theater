package com.ye.zhijiantheater.ui.screens.reader

import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.ye.zhijiantheater.ui.components.LocalProseEntryMotion

@Composable
internal fun NewEntryReveal(animate: Boolean, key: String, content: @Composable () -> Unit) {
    if (!animate) {
        content()
        return
    }
    var animation by remember(key) { mutableStateOf<Animatable<Float, AnimationVector1D>?>(Animatable(0f)) }
    val progress = animation
    val modifier = if (progress != null) {
        LaunchedEffect(progress) {
            progress.animateTo(1f, tween(EntryRevealMillis))
            animation = null
        }
        Modifier.graphicsLayer {
            alpha = progress.value
            translationY = 10.dp.toPx() * (1f - progress.value)
        }
    } else Modifier
    // 段内「起手一划」比外层入场长，开关按 key 记住首帧取值，不随 animation 置空反转
    val proseMotion = remember(key) { animate }
    CompositionLocalProvider(LocalProseEntryMotion provides proseMotion) {
        Box(modifier) { content() }
    }
}
