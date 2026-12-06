package com.ye.zhijiantheater.ui.components.overlays

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import com.ye.zhijiantheater.ui.theme.TheaterFonts
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.model.ReturnRecapSnapshot
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sign
import com.ye.zhijiantheater.ui.designsystem.glass.*
import com.ye.zhijiantheater.data.model.LocalLoreEntry
import com.ye.zhijiantheater.data.model.LoreCardItem
import com.ye.zhijiantheater.data.model.TheaterResponse


@Composable
fun WaterlineSealChip(
    hint: String,
    onSealVolume: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalTheaterPalette.current
    val pulse = rememberInfiniteTransition(label = "sealPulse")
    val dotAlpha = pulse.animateFloat(
        initialValue = 0.4f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1100), RepeatMode.Reverse),
        label = "sealDotAlpha",
    )

    Row(
        modifier = modifier
            .shadow(
                elevation = 12.dp,
                shape = CircleShape,
                ambientColor = palette.scrim(0.45f),
                spotColor = palette.scrim(0.60f),
            )
            .glassPanelSurface(
                shape = CircleShape,
                fill = palette.surface.copy(alpha = 0.8f),
                borderColor = palette.accent.copy(alpha = 0.42f),
                topGlint = palette.topGlint,
                glintInset = 16.dp,
            )
            .pointerInput(Unit) { detectTapGestures(onTap = {}) }
            .padding(start = 12.dp, end = 3.dp, top = 3.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .graphicsLayer { alpha = dotAlpha.value }
                .clip(CircleShape)
                .background(palette.hot)
        )
        Spacer(Modifier.width(7.dp))
        Text(
            text = hint.ifBlank { "本卷渐满 · 适时封卷续写更稳" },
            color = palette.inkSecondary,
            fontSize = 11.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Spacer(Modifier.width(8.dp))
        Row(
            modifier = Modifier
                .height(26.dp)
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(palette.dialogue, palette.accent)))
                .clickable(role = Role.Button, onClickLabel = "封卷续写", onClick = onSealVolume)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Inventory2, contentDescription = null, tint = palette.inkOnAccent, modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(4.dp))
            Text("封卷续写", color = palette.inkOnAccent, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
        GlassIconCircleButton(icon = Icons.Rounded.Close, contentDescription = "暂不提醒", onClick = onDismiss, size = 28.dp)
    }
}

@Composable
fun ReturnRecapGlassCard(
    recap: ReturnRecapSnapshot,
    heroineName: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalTheaterPalette.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val latestDismiss by rememberUpdatedState(onDismiss)
    val dismissThresholdPx = with(density) { 84.dp.toPx() }

    var dragX by remember { mutableFloatStateOf(0f) }
    var dragY by remember { mutableFloatStateOf(0f) }
    var cardWidth by remember { mutableIntStateOf(1) }
    var cardHeight by remember { mutableIntStateOf(1) }
    var leaving by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .onSizeChanged {
                cardWidth = it.width.coerceAtLeast(1)
                cardHeight = it.height.coerceAtLeast(1)
            }
            .graphicsLayer {
                translationX = dragX
                translationY = dragY
                val progress = max(abs(dragX) / cardWidth, (-dragY / cardHeight).coerceAtLeast(0f))
                alpha = (1f - progress * 0.85f).coerceIn(0f, 1f)
            }
            .pointerInput(recap.projectId) {
                detectDragGestures(
                    onDragEnd = {
                        if (leaving) return@detectDragGestures
                        val horizontal = abs(dragX) > dismissThresholdPx && abs(dragX) >= -dragY
                        val upward = -dragY > dismissThresholdPx * 0.6f
                        if (horizontal || upward) {
                            leaving = true
                            scope.launch {
                                if (horizontal) {
                                    animate(dragX, sign(dragX) * cardWidth * 1.15f, animationSpec = tween(170)) { v, _ -> dragX = v }
                                } else {
                                    animate(dragY, -cardHeight * 1.6f, animationSpec = tween(170)) { v, _ -> dragY = v }
                                }
                                latestDismiss()
                            }
                        } else {
                            scope.launch {
                                launch { animate(dragX, 0f, animationSpec = spring(dampingRatio = 0.75f)) { v, _ -> dragX = v } }
                                animate(dragY, 0f, animationSpec = spring(dampingRatio = 0.75f)) { v, _ -> dragY = v }
                            }
                        }
                    },
                    onDragCancel = {
                        if (!leaving) {
                            scope.launch {
                                launch { animate(dragX, 0f, animationSpec = spring()) { v, _ -> dragX = v } }
                                animate(dragY, 0f, animationSpec = spring()) { v, _ -> dragY = v }
                            }
                        }
                    },
                ) { change, amount ->
                    if (leaving) return@detectDragGestures
                    change.consume()
                    dragX += amount.x
                    // Upward swipe dismisses; downward only rubber-bands slightly.
                    dragY = (dragY + amount.y).coerceAtMost(18f)
                }
            }
            .shadow(
                elevation = 16.dp,
                shape = RoundedCornerShape(20.dp),
                ambientColor = palette.scrim(0.45f),
                spotColor = palette.scrim(0.60f),
            )
            .glassPanelSurface(
                shape = RoundedCornerShape(20.dp),
                fill = palette.bgAlpha(0.78f),
                borderColor = palette.cardBorderActive.copy(alpha = 0.42f),
                topGlint = palette.topGlint,
            )
            .padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.History, contentDescription = null, tint = palette.dialogue, modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(5.dp))
            Text(
                text = buildString {
                    append("阔别 ${recap.awayHours} 小时")
                    if (recap.timeAndStage.isNotBlank()) append(" · ${recap.timeAndStage}")
                },
                color = palette.dialogue.copy(alpha = 0.92f),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = 0.3.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            GlassIconCircleButton(icon = Icons.Rounded.Close, contentDescription = "收起回顾", onClick = onDismiss, size = 28.dp)
        }
        Column(modifier = Modifier.padding(end = 10.dp)) {
            if (recap.stopPointLine.isNotBlank()) {
                Text(
                    text = recap.stopPointLine,
                    color = palette.ink,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (recap.lastLine.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = buildAnnotatedString {
                        if (heroineName.isNotBlank()) {
                            withStyle(SpanStyle(color = palette.dialogue, fontWeight = FontWeight.Medium)) {
                                append(heroineName)
                                append("　")
                            }
                        }
                        append(recap.lastLine)
                    },
                    color = palette.narration.copy(alpha = 0.9f),
                    fontSize = 12.5.sp,
                    lineHeight = 19.sp,
                    fontFamily = TheaterFonts.serif,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
