package com.ye.zhijiantheater.ui.screens.reader

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.ui.components.PortraitAvatar
import com.ye.zhijiantheater.ui.components.TheaterProseBlock
import com.ye.zhijiantheater.ui.components.applySearchHighlight
import com.ye.zhijiantheater.ui.designsystem.glass.liquidCrystalBubbleSurface
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PlayerMessageBubble(
    state: ReaderMessageState,
    onAction: (TheaterAction) -> Unit,
) {
    val msg = state.msg
    val style = state.style
    val hasBg = style.prose.hasBg
    val playerName = state.name
    val avatarUrl = state.avatarUrl
    val isHighlighted = state.isHighlighted
    val isSearchTarget = state.isSearchTarget
    val receipt = state.receipt
    val onClickAvatar: () -> Unit = { onAction(TheaterAction.OpenPlayerPortrait) }
    val onClickBubble: () -> Unit = { onAction(TheaterAction.DismissInputs) }
    val onLongPress: () -> Unit = { onAction(TheaterAction.LongPress(msg)) }
    val onRetryReceipt: (String) -> Unit = { onAction(TheaterAction.RetryReceipt(it)) }
    val onVerifyReceipt: (String) -> Unit = { onAction(TheaterAction.VerifyReceipt(it)) }
    val onRetryWithChannel: (String) -> Unit = { onAction(TheaterAction.RetryWithChannel(it)) }

    val palette = LocalTheaterPalette.current
    val shape = RoundedCornerShape(topStart = 20.dp, topEnd = 6.dp, bottomEnd = 20.dp, bottomStart = 20.dp)
    val bubbleInk = if (msg.isOoc) palette.inkSecondary else palette.playerBubbleInk
    val bubbleMuted = if (msg.isOoc) palette.muted else palette.playerBubbleMuted
    val borderColor = when {
        isSearchTarget -> palette.accent.copy(alpha = 0.85f)
        msg.isOoc -> palette.hairline
        else -> palette.playerBubbleBorder
    }
    val borderWidth = when {
        isSearchTarget -> 1.2.dp
        msg.isOoc || hasBg || palette.isDark -> 0.7.dp
        else -> 0.dp
    }
    val playerProsePalette = remember(palette) {
        palette.copy(
            isDark = palette.isDark,
            ink = palette.playerBubbleInk,
            dialogue = palette.playerBubbleInk,
            narration = palette.playerBubbleNarration,
            thought = palette.playerBubbleMuted,
            inkSecondary = palette.playerBubbleMuted,
            muted = palette.playerBubbleMuted,
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.Top,
    ) {
        Column(
            horizontalAlignment = Alignment.End,
            modifier = Modifier.weight(1f, fill = false).widthIn(min = 84.dp, max = 296.dp),
        ) {
            Box(
                modifier = Modifier
                    .liquidCrystalBubbleSurface(
                        shape = shape,
                        fill = if (msg.isOoc) palette.surface.copy(alpha = 0.86f) else palette.playerBubbleFill,
                        hasBg = hasBg && !msg.isOoc,
                        borderWidth = borderWidth,
                        borderColor = borderColor,
                        highlightBorder = isSearchTarget,
                    )
                    .combinedClickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onClickBubble,
                        onLongClick = onLongPress,
                    )
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = if (msg.isOoc) "场外指令" else playerName.ifBlank { "我" },
                            color = bubbleInk.copy(alpha = 0.80f),
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        if (msg.time.isNotBlank()) {
                            Spacer(Modifier.width(6.dp))
                            Text(text = msg.time, color = bubbleMuted.copy(alpha = 0.65f), fontSize = 10.5.sp)
                        }
                        if (isHighlighted) {
                            Spacer(Modifier.width(5.dp))
                            Icon(
                                imageVector = Icons.Rounded.Star,
                                contentDescription = "已收藏高光",
                                tint = bubbleInk,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                    }
                    if (msg.isOoc) {
                        PlayerProse(state, onAction)
                    } else {
                        CompositionLocalProvider(LocalTheaterPalette provides playerProsePalette) {
                            PlayerProse(state, onAction)
                        }
                    }
                }
            }
            if (receipt != null) {
                SendReceiptFooter(receipt, hasBg, onRetryReceipt, onVerifyReceipt, onRetryWithChannel)
            }
        }
        Spacer(Modifier.width(8.dp))
        PortraitAvatar(
            imageUrl = avatarUrl,
            contentDescription = playerName.ifBlank { "我" },
            size = 36.dp,
            accentRim = false,
            onClick = if (avatarUrl.isNotBlank()) onClickAvatar else null,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun BookPlayerEntry(
    state: ReaderMessageState,
    onAction: (TheaterAction) -> Unit,
) {
    val msg = state.msg
    val style = state.style
    val hasBg = style.prose.hasBg
    val playerName = state.name
    val isHighlighted = state.isHighlighted
    val isSearchTarget = state.isSearchTarget
    val receipt = state.receipt
    val onClickBubble: () -> Unit = { onAction(TheaterAction.DismissInputs) }
    val onLongPress: () -> Unit = { onAction(TheaterAction.LongPress(msg)) }
    val onRetryReceipt: (String) -> Unit = { onAction(TheaterAction.RetryReceipt(it)) }
    val onVerifyReceipt: (String) -> Unit = { onAction(TheaterAction.VerifyReceipt(it)) }
    val onRetryWithChannel: (String) -> Unit = { onAction(TheaterAction.RetryWithChannel(it)) }

    val palette = LocalTheaterPalette.current
    BookPageEntry(hasBg) {
        Column(Modifier.fillMaxWidth()
            .background(palette.surface.copy(alpha = 0.16f),
                RoundedCornerShape(topStart = 4.dp, bottomStart = 4.dp, topEnd = 12.dp, bottomEnd = 12.dp))
            .drawBehind {
                // 批注式圆头细柱：上下各缩进 8dp，不贴边
                val ink = if (isSearchTarget) palette.dialogue else palette.accent.copy(alpha = 0.72f)
                val bar = 2.dp.toPx()
                val inset = 8.dp.toPx()
                drawRoundRect(ink, topLeft = Offset(4.dp.toPx(), inset),
                    size = Size(bar, (size.height - inset * 2).coerceAtLeast(bar)),
                    cornerRadius = CornerRadius(bar / 2))
            }
            .combinedClickable(interactionSource = remember { MutableInteractionSource() }, indication = null,
                onClick = onClickBubble, onLongClick = onLongPress)
            .padding(start = 14.dp, end = 12.dp, top = 9.dp, bottom = 10.dp)) {
            val metaShadow = if (hasBg) palette.textShadow else null
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (msg.isOoc) "场外指令" else playerName.ifBlank { "我" },
                    style = TextStyle(
                        color = if (msg.isOoc) palette.muted else palette.dialogue,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        shadow = metaShadow,
                    ),
                )
                if (msg.time.isNotBlank()) {
                    Text(" · ${msg.time}", style = TextStyle(color = palette.muted, fontSize = 11.sp, shadow = metaShadow))
                }
                Spacer(Modifier.weight(1f))
                if (isHighlighted) {
                    Icon(
                        imageVector = Icons.Rounded.Star,
                        contentDescription = "已收藏高光",
                        tint = palette.dialogue,
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            PlayerProse(state, onAction)
        }
        if (receipt != null) {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                SendReceiptFooter(receipt, hasBg, onRetryReceipt, onVerifyReceipt, onRetryWithChannel)
            }
        }
    }
}

@Composable
private fun PlayerProse(state: ReaderMessageState, dispatch: (TheaterAction) -> Unit) {
    val style = state.style.prose
    val size = style.fontSizeSp - 0.5f
    if (state.msg.isOoc) {
        val palette = LocalTheaterPalette.current
        val text = remember(state.msg.text, state.style.highlightQuery, palette) {
            applySearchHighlight(AnnotatedString(state.msg.text), state.style.highlightQuery, palette)
        }
        Text(text, color = palette.inkSecondary, fontSize = size.sp, lineHeight = (size * 1.65f).sp,
            fontFamily = style.fontFamily)
    } else {
        TheaterProseBlock(state.msg.text, style.copy(fontSizeSp = size, firstLineIndent = false),
            highlightQuery = state.style.highlightQuery) { paragraphActions(state.msg, it, dispatch) }
    }
}
