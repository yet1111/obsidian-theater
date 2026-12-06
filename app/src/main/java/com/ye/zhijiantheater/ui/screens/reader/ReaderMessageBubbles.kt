package com.ye.zhijiantheater.ui.screens.reader

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Autorenew
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.model.SceneItem
import com.ye.zhijiantheater.data.model.TheaterMessage
import com.ye.zhijiantheater.ui.components.PortraitAvatar
import com.ye.zhijiantheater.ui.components.TheaterProseBlock
import com.ye.zhijiantheater.ui.designsystem.glass.liquidCrystalBubbleSurface
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.TheaterFonts

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HeroineMessageBubble(
    state: ReaderMessageState,
    onAction: (TheaterAction) -> Unit,
    resolveUrl: (String) -> String = { it },
    variantFooter: (@Composable () -> Unit)? = null,
    animateVariantChange: Boolean = false,
) {
    val msg = state.msg
    val style = state.style
    val hasBg = style.prose.hasBg
    val heroineName = state.name
    val avatarUrl = state.avatarUrl
    val isHighlighted = state.isHighlighted
    val isSearchTarget = state.isSearchTarget
    val linkedScenes = state.linkedScenes
    val onClickAvatar: () -> Unit = { onAction(TheaterAction.OpenHeroinePortrait) }
    val onClickBubble: () -> Unit = { onAction(TheaterAction.DismissInputs) }
    val onLongPress: () -> Unit = { onAction(TheaterAction.LongPress(msg)) }
    val onOpenScene: (SceneItem) -> Unit = { onAction(TheaterAction.OpenScene(it)) }

    val palette = LocalTheaterPalette.current
    val shape = RoundedCornerShape(24.dp)
    val highlightRim = isSearchTarget || isHighlighted
    val borderColor = when {
        isSearchTarget -> palette.accent.copy(alpha = 0.85f)
        isHighlighted -> palette.accent.copy(alpha = 0.45f)
        hasBg -> palette.heroBubbleBorder
        else -> palette.hairline.copy(alpha = 0.55f)
    }
    val borderWidth = when {
        isSearchTarget -> 1.3.dp
        isHighlighted -> 0.9.dp
        hasBg -> 0.7.dp
        else -> 0.5.dp
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .liquidCrystalBubbleSurface(
                shape = shape,
                fill = palette.heroBubbleFill,
                hasBg = hasBg,
                borderColor = borderColor,
                borderWidth = borderWidth,
                highlightBorder = highlightRim,
            )
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClickBubble,
                onLongClick = onLongPress,
            )
            .padding(horizontal = 18.dp, vertical = 16.dp),
    ) {
        Column {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(bottom = 9.dp),
            ) {
                PortraitAvatar(
                    imageUrl = avatarUrl,
                    contentDescription = heroineName,
                    size = 28.dp,
                    accentRim = false,
                    onClick = onClickAvatar,
                )
                Spacer(Modifier.width(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Text(
                        text = heroineName.ifBlank { "她" },
                        color = palette.ink,
                        fontFamily = TheaterFonts.serif,
                        fontSize = 13.5.sp,
                        letterSpacing = 0.4.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (msg.saveSummary.isNotBlank()) {
                        Spacer(Modifier.width(7.dp))
                        Surface(shape = CircleShape, color = palette.ok.copy(alpha = 0.16f)) {
                            Text(
                                text = msg.saveSummary,
                                color = palette.ok,
                                fontSize = 10.5.sp,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
                if (isHighlighted) {
                    Icon(
                        imageVector = Icons.Rounded.Star,
                        contentDescription = "已收藏高光",
                        tint = palette.accent.copy(alpha = 0.85f),
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                }
                if (msg.time.isNotBlank()) {
                    Text(
                        text = msg.time,
                        color = palette.muted.copy(alpha = 0.65f),
                        fontSize = 10.5.sp,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
                    .height(0.5.dp)
                    .background(palette.hairline.copy(alpha = 0.6f)),
            )
            HeroineVariantProse(msg, style, animateVariantChange, onAction)
            LinkedSceneStrip(linkedScenes, resolveUrl, onOpenScene)
            variantFooter?.invoke()
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun BookHeroineEntry(
    state: ReaderMessageState,
    onAction: (TheaterAction) -> Unit,
    resolveUrl: (String) -> String = { it },
    variantFooter: (@Composable () -> Unit)? = null,
    animateVariantChange: Boolean = false,
) {
    val msg = state.msg
    val palette = LocalTheaterPalette.current
    val marker = when {
        state.isSearchTarget -> palette.dialogue
        state.isHighlighted -> palette.accent.copy(alpha = 0.65f)
        else -> Color.Unspecified
    }
    BookPageEntry(state.style.prose.hasBg, marker = marker, modifier = Modifier.combinedClickable(
        interactionSource = remember { MutableInteractionSource() }, indication = null,
        onClick = { onAction(TheaterAction.DismissInputs) },
        onLongClick = { onAction(TheaterAction.LongPress(msg)) },
    )) {
        BookEntryRule()
        val metaShadow = if (state.style.prose.hasBg) palette.textShadow else null
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
            Text(
                text = state.name.ifBlank { "她" },
                style = TextStyle(color = palette.muted, fontSize = 11.sp, fontWeight = FontWeight.Medium, shadow = metaShadow),
            )
            if (msg.time.isNotBlank()) {
                Text(
                    text = " · ${msg.time}",
                    style = TextStyle(color = palette.muted, fontSize = 10.5.sp, shadow = metaShadow),
                )
            }
            Spacer(Modifier.weight(1f))
            if (state.isHighlighted) Icon(Icons.Rounded.Star, "已收藏高光", tint = palette.dialogue, modifier = Modifier.size(14.dp))
        }
        HeroineVariantProse(msg, state.style, animateVariantChange, onAction)
        LinkedSceneStrip(state.linkedScenes, resolveUrl) { onAction(TheaterAction.OpenScene(it)) }
        variantFooter?.invoke()
    }
}

@Composable
private fun HeroineVariantProse(msg: TheaterMessage, style: ReaderStyle, animateVariantChange: Boolean, dispatch: (TheaterAction) -> Unit) {
    val prose = style.prose.copy(
        bubbleNarrationBar = !style.prose.isBookMode,
        editorialDialogueRail = !style.prose.isBookMode && style.prose.dialogueAccent,
    )
    if (!animateVariantChange) {
        TheaterProseBlock(msg.text, prose, highlightQuery = style.highlightQuery) {
            paragraphActions(msg, it, dispatch)
        }
        return
    }
    val activeKey = msg.activeVariantId.ifBlank { msg.text }
    AnimatedContent(
        targetState = activeKey,
        transitionSpec = {
            fun variantId(key: String) = msg.variants.firstOrNull { it.id == key }?.id
                ?: msg.variants.firstOrNull { it.text == key }?.id.orEmpty()
            val direction = VariantSwipeLogic.transitionDirection(variantId(initialState), variantId(targetState), msg.variants)
            val enter = fadeIn(tween(180)) + slideInHorizontally(tween(180)) { 24 * direction }
            val exit = fadeOut(tween(180)) + slideOutHorizontally(tween(180)) { -24 * direction }
            (enter togetherWith exit).using(null)
        },
        label = "女主回复版本",
    ) { key ->
        // Keep the actually displayed prose for the outgoing slot, including local edits.
        val displayed = remember(key) { mutableStateOf(msg.text) }
        if (key == activeKey) SideEffect { displayed.value = msg.text }
        TheaterProseBlock(if (key == activeKey) msg.text else displayed.value, prose, highlightQuery = style.highlightQuery) {
            paragraphActions(msg, it, dispatch)
        }
    }
}

@Composable
internal fun VariantSwipeFooter(
    msg: TheaterMessage,
    modelLabel: (String) -> String,
    busy: Boolean,
    onSelectVariant: (String) -> Unit,
    onRegenerate: () -> Unit,
) {
    val palette = LocalTheaterPalette.current
    val variants = msg.variants
    val activeIndex = remember(msg.activeVariantId, msg.text, variants) {
        VariantSwipeLogic.resolveActiveIndex(msg)
    }
    val canPrev = !busy && activeIndex > 0
    val canNext = !busy && activeIndex < variants.lastIndex
    val activeModel = variants.getOrNull(activeIndex)?.model?.ifBlank { msg.model } ?: msg.model
    val label = modelLabel(activeModel)

    Spacer(Modifier.height(10.dp))
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(0.6.dp)
            .background(Brush.horizontalGradient(listOf(Color.Transparent, palette.hairline, Color.Transparent)))
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "‹",
            color = if (canPrev) palette.dialogue else palette.muted.copy(alpha = 0.45f),
            fontSize = 17.sp,
            modifier = Modifier
                .clip(CircleShape)
                .clickable(enabled = canPrev) { variants.getOrNull(activeIndex - 1)?.let { onSelectVariant(it.id) } }
                .semantics {
                    role = Role.Button
                    contentDescription = "上一个版本"
                }
                .sizeIn(minWidth = 40.dp, minHeight = 40.dp)
                .wrapContentSize(Alignment.Center)
                .padding(horizontal = 9.dp, vertical = 1.dp),
        )
        Text(
            text = "${activeIndex + 1} / ${variants.size}",
            color = palette.inkSecondary,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
        )
        Text(
            text = "›",
            color = if (canNext) palette.dialogue else palette.muted.copy(alpha = 0.45f),
            fontSize = 17.sp,
            modifier = Modifier
                .clip(CircleShape)
                .clickable(enabled = canNext) { variants.getOrNull(activeIndex + 1)?.let { onSelectVariant(it.id) } }
                .semantics {
                    role = Role.Button
                    contentDescription = "下一个版本"
                }
                .sizeIn(minWidth = 40.dp, minHeight = 40.dp)
                .wrapContentSize(Alignment.Center)
                .padding(horizontal = 9.dp, vertical = 1.dp),
        )
        if (label.isNotBlank()) {
            Spacer(Modifier.width(6.dp))
            Text(
                text = label,
                color = palette.muted,
                fontSize = 10.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
        Spacer(Modifier.weight(1f))
        Row(
            modifier = Modifier
                .clip(CircleShape)
                .clickable(enabled = !busy, onClick = onRegenerate)
                .semantics {
                    role = Role.Button
                    contentDescription = "重写本轮"
                }
                .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                .padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (busy) {
                CircularProgressIndicator(
                    color = palette.dialogue,
                    strokeWidth = 1.4.dp,
                    modifier = Modifier.size(11.dp),
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.Autorenew,
                    contentDescription = null,
                    tint = palette.inkSecondary,
                    modifier = Modifier.size(13.dp),
                )
            }
            Spacer(Modifier.width(4.dp))
            Text(
                text = "重写",
                color = palette.inkSecondary,
                fontSize = 11.sp,
            )
        }
    }
}
