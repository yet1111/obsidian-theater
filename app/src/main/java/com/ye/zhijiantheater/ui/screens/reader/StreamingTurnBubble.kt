package com.ye.zhijiantheater.ui.screens.reader

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ye.zhijiantheater.data.model.StreamingLiveState
import com.ye.zhijiantheater.ui.components.PortraitAvatar
import com.ye.zhijiantheater.ui.components.StreamingProseBlock
import com.ye.zhijiantheater.ui.designsystem.glass.liquidCrystalBubbleSurface
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.TheaterFonts
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive

internal class StreamRevealHolder {
    private var identity: Pair<String, String>? = null
    private var progress = RevealProgress()

    fun forTask(sessionId: String, taskId: String): RevealProgress {
        val next = sessionId to taskId
        if (next != identity) {
            identity = next
            progress = RevealProgress()
        }
        return progress
    }
}

internal class RevealProgress {
    var revealed = 0f
    var displayed by mutableIntStateOf(0)
}

@Composable
private fun revealLength(live: StreamingLiveState, holder: StreamRevealHolder): Int {
    val progress = remember(holder, live.sessionId, live.taskId) { holder.forTask(live.sessionId, live.taskId) }
    val latestText by rememberUpdatedState(live.text)
    // A same-length replacement can change whether the last UTF-16 unit is displayable.
    LaunchedEffect(progress, live.text.lastOrNull()?.isHighSurrogate() == true) {
        var prevNanos = 0L
        while (isActive) {
            val current = latestText
            if (revealCaughtUp(current, progress.revealed, progress.displayed)) {
                progress.revealed = current.length.toFloat()
                val currentLen = current.length
                snapshotFlow { latestText.length }.first { it != currentLen }
                prevNanos = 0L
                continue
            }
            withFrameNanos { frameNanos ->
                val dt = if (prevNanos == 0L) {
                    1f / 120f
                } else {
                    ((frameNanos - prevNanos) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
                }
                prevNanos = frameNanos
                val text = latestText
                progress.revealed = advanceReveal(progress.revealed, text.length, dt)
                val nextChars = safeRevealEnd(text, progress.revealed.toInt())
                if (nextChars != progress.displayed) progress.displayed = nextChars
            }
        }
    }

    return safeRevealEnd(live.text, progress.displayed)
}

@Composable
internal fun StreamingHeroineBubble(
    streamingFlow: StateFlow<StreamingLiveState>,
    state: ReaderStreamState,
    reveal: StreamRevealHolder,
) {
    val live by streamingFlow.collectAsStateWithLifecycle()
    if (!live.active || live.projectId != state.projectId || live.sessionId != state.sessionId) return
    val displayedChars = revealLength(live, reveal)
    val heroineName = state.heroineName
    val avatarUrl = state.avatarUrl
    val style = state.style.prose
    val hasBg = style.hasBg
    val isBookMode = style.isBookMode
    val statusLabel = when {
        live.isResuming -> "正在无缝续接上文…"
        else -> live.status.ifBlank {
            when (live.mode) {
                "swipe" -> "正在另写一版…"
                "edit_last" -> "正在按改写重新演绎…"
                else -> ""
            }
        }
    }

    val palette = LocalTheaterPalette.current
    val shape = RoundedCornerShape(
        topStart = 8.dp, topEnd = 22.dp, bottomEnd = 22.dp, bottomStart = 22.dp,
    )
    val outsideShadow = if (hasBg) palette.textShadow else null
    val pulse = rememberInfiniteTransition(label = "streamPulse")
    val dotAlphaState = pulse.animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
        label = "dotAlpha",
    )

    Column(modifier = Modifier.fillMaxWidth()) {
        val body: @Composable () -> Unit = {
            if (displayedChars == 0) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        color = palette.accent,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = statusLabel.ifBlank { "${heroineName.ifBlank { "她" }}正在入戏构思…" },
                        color = palette.inkSecondary,
                        fontSize = 14.sp,
                    )
                }
            } else {
                StreamingProseBlock(
                    rawText = live.text,
                    style = style.copy(
                        bubbleNarrationBar = !isBookMode,
                        editorialDialogueRail = !isBookMode && style.dialogueAccent,
                    ),
                    taskId = live.taskId,
                    replaceVersion = live.replaceVersion,
                    revealLength = displayedChars,
                    isResuming = live.isResuming,
                )
            }
        }
        if (isBookMode) {
            BookPageEntry(hasBg) {
                BookEntryRule()
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
                    Text(
                        text = heroineName.ifBlank { "她" },
                        color = palette.muted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.width(7.dp))
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .graphicsLayer { alpha = dotAlphaState.value }
                            .clip(CircleShape)
                            .background(palette.accent)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = statusLabel.ifBlank { "正在执笔续写…" },
                        color = palette.accent,
                        fontSize = 11.sp,
                    )
                }
                body()
            }
        } else {
            val bubbleShape = RoundedCornerShape(24.dp)
            Box(
                Modifier
                    .fillMaxWidth()
                    .liquidCrystalBubbleSurface(
                        shape = bubbleShape,
                        fill = palette.heroBubbleFill,
                        hasBg = hasBg,
                        borderColor = if (hasBg) palette.heroBubbleBorder else palette.hairline.copy(alpha = 0.55f),
                        borderWidth = if (hasBg) 0.7.dp else 0.5.dp,
                    )
                    .padding(horizontal = 18.dp, vertical = 16.dp),
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 9.dp)) {
                        PortraitAvatar(
                            imageUrl = avatarUrl,
                            contentDescription = heroineName,
                            size = 28.dp,
                            accentRim = false,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = heroineName.ifBlank { "她" },
                            color = palette.ink,
                            fontFamily = TheaterFonts.serif,
                            fontSize = 13.5.sp,
                            letterSpacing = 0.4.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.weight(1f))
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .graphicsLayer { alpha = dotAlphaState.value }
                                .clip(CircleShape)
                                .background(palette.accent),
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = statusLabel.ifBlank { "正在续写…" },
                            color = palette.muted.copy(alpha = 0.72f),
                            fontSize = 11.sp,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp)
                            .height(0.5.dp)
                            .background(palette.hairline.copy(alpha = 0.6f)),
                    )
                    body()
                }
            }
        }
    }
}
