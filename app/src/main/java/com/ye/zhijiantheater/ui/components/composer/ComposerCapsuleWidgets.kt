package com.ye.zhijiantheater.ui.components.composer

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.ui.designsystem.glass.LiquidGlassVariant
import com.ye.zhijiantheater.ui.designsystem.glass.glassCardSurface
import com.ye.zhijiantheater.ui.designsystem.glass.liquidGlassSurface
import com.ye.zhijiantheater.ui.designsystem.glass.pressScale
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

internal class DockAction(val label: String, val icon: ImageVector, val badgeCount: Int = 0, val onClick: () -> Unit)

@Composable
fun FloatingScrollBottomButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    hasStreamingUpdate: Boolean = false,
) {
    val palette = LocalTheaterPalette.current
    Row(
        modifier
            .pressScale(onClick, pressedScale = 0.94f)
            .heightIn(min = 44.dp)
            .liquidGlassSurface(
                shape = CircleShape,
                variant = LiquidGlassVariant.REGULAR,
                borderColor = if (hasStreamingUpdate) palette.accent.copy(alpha = 0.45f) else null,
                glintInset = 12.dp,
            )
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AnimatedVisibility(
            visible = hasStreamingUpdate,
            enter = expandHorizontally(tween(220)) + fadeIn(tween(160)),
            exit = shrinkHorizontally(tween(200)) + fadeOut(tween(140)),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val pulse = rememberInfiniteTransition(label = "newContent")
                    .animateFloat(0.4f, 0.92f, infiniteRepeatable(tween(1050), RepeatMode.Reverse), label = "dot")
                Box(Modifier.size(5.dp).graphicsLayer { alpha = pulse.value }.background(palette.accent, CircleShape))
                Text(
                    "新内容", Modifier.padding(start = 6.dp, end = 2.dp), color = palette.dialogue,
                    fontSize = 12.sp, fontStyle = FontStyle.Normal, maxLines = 1,
                )
            }
        }
        Icon(Icons.Rounded.KeyboardArrowDown, "回到最新消息", Modifier.size(18.dp), tint = palette.ink)
    }
}

@Composable
internal fun composerCapsuleFill(hasBg: Boolean, active: Boolean): Color {
    val palette = LocalTheaterPalette.current
    return when {
        hasBg && active -> palette.bgAlpha(0.90f)
        hasBg -> palette.bgAlpha(0.84f)
        active -> palette.surface.copy(alpha = 0.96f)
        else -> palette.surface.copy(alpha = 0.92f)
    }
}

@Composable
internal fun ComposerCapsule(editor: ComposerEditorState) {
    val palette = LocalTheaterPalette.current
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val hasText by remember(editor.valueProvider) { derivedStateOf { editor.valueProvider().text.isNotEmpty() } }
    val trailingMode by remember(editor.valueProvider, editor.isStreaming) {
        derivedStateOf { ComposerDockLogic.trailingMode(editor.isStreaming, editor.valueProvider().text) }
    }
    val active = editor.focused || hasText

    LaunchedEffect(editor.focused) {
        if (editor.focused && editor.showActionDock) editor.onToggleDock()
    }

    val edge = if (editor.focused) palette.accent.copy(alpha = 0.36f) else palette.barBorder
    val variant = if (editor.hasBg) LiquidGlassVariant.CLEAR else LiquidGlassVariant.REGULAR

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .liquidGlassSurface(
                shape = RoundedCornerShape(26.dp),
                variant = variant,
                borderColor = edge,
                borderWidth = 0.5.dp,
                extraDimAlpha = when {
                    editor.hasBg && active -> 0.14f
                    editor.hasBg -> 0.04f
                    active -> 0.10f
                    else -> 0.02f
                },
            )
            .padding(7.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        PlusToggle(editor.showActionDock) {
            if (!editor.showActionDock) {
                focusManager.clearFocus()
                keyboard?.hide()
            }
            editor.onToggleDock()
        }
        ComposerTextField(editor, Modifier.weight(1f))
        AnimatedContent(
            targetState = trailingMode,
            transitionSpec = {
                val enter = fadeIn(tween(180)) + scaleIn(
                    animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium),
                    initialScale = 0.74f,
                )
                val exit = fadeOut(tween(110)) + scaleOut(animationSpec = tween(110), targetScale = 0.74f)
                (enter togetherWith exit).using(SizeTransform(clip = false))
            },
            contentAlignment = Alignment.Center,
            label = "composerTrailing",
        ) { target ->
            when (target) {
                ComposerTrailingMode.STOP -> StopButton(editor.onCancel)
                ComposerTrailingMode.SEND -> SendCircleButton {
                    focusManager.clearFocus()
                    keyboard?.hide()
                    editor.onSend()
                }
                ComposerTrailingMode.TOOLS -> InlineTools(
                    suggestLoading = editor.suggestLoading,
                    hasBg = editor.hasBg,
                    onOpenSuggest = editor.onOpenSuggest,
                    onTogglePeek = editor.onTogglePeek,
                )
            }
        }
    }
}

@Composable
private fun ComposerTextField(editor: ComposerEditorState, modifier: Modifier) {
    val palette = LocalTheaterPalette.current
    val value = editor.valueProvider()
    BasicTextField(
        value = value,
        onValueChange = editor.onValueChange,
        modifier = modifier
            .focusRequester(editor.focusRequester)
            .padding(start = 9.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
        textStyle = TextStyle(
            color = palette.ink,
            fontSize = 15.sp,
            lineHeight = 22.sp,
            letterSpacing = 0.15.sp,
            fontStyle = FontStyle.Normal,
        ),
        cursorBrush = SolidColor(palette.accent),
        minLines = 1,
        maxLines = 5,
        interactionSource = editor.fieldSource,
        decorationBox = { inner ->
            Box(contentAlignment = Alignment.CenterStart) {
                if (value.text.isEmpty()) {
                    Text(
                        text = if (editor.isStreaming) "剧情演绎中…" else "写下你的话或动作…",
                        color = palette.inkSecondary.copy(alpha = 0.78f),
                        fontSize = 14.5.sp,
                        lineHeight = 22.sp,
                        fontStyle = FontStyle.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                inner()
            }
        },
    )
}

@Composable
internal fun SendCircleButton(onClick: () -> Unit) {
    val palette = LocalTheaterPalette.current
    Box(
        modifier = Modifier
            .pressScale(onClick = onClick, pressedScale = 0.90f)
            .size(38.dp)
            .clip(CircleShape)
            .background(palette.accent),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Rounded.ArrowUpward,
            contentDescription = "发送",
            tint = palette.inkOnAccent,
            modifier = Modifier.size(19.dp),
        )
    }
}

@Composable
internal fun PlusToggle(expanded: Boolean, onClick: () -> Unit) {
    val palette = LocalTheaterPalette.current
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 45f else 0f,
        animationSpec = spring(dampingRatio = 0.68f, stiffness = Spring.StiffnessMediumLow),
        label = "plusRotation",
    )
    Box(
        modifier = Modifier
            .pressScale(onClick)
            .size(38.dp)
            .clip(CircleShape)
            .background(palette.ink.copy(alpha = if (expanded) 0.12f else 0.06f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Rounded.Add,
            contentDescription = if (expanded) "收起导演面板" else "展开导演面板",
            tint = if (expanded) palette.accent else palette.inkSecondary,
            modifier = Modifier
                .size(21.dp)
                .graphicsLayer { rotationZ = rotation },
        )
    }
}

@Composable
internal fun StopButton(onClick: () -> Unit) {
    val palette = LocalTheaterPalette.current
    Box(
        modifier = Modifier
            .pressScale(onClick)
            .size(38.dp)
            .clip(CircleShape)
            .background(palette.danger.copy(alpha = 0.18f))
            .border(0.8.dp, palette.danger.copy(alpha = 0.35f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Rounded.Stop,
            contentDescription = "停止生成",
            tint = palette.danger,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
internal fun InlineTools(
    suggestLoading: Boolean,
    hasBg: Boolean,
    onOpenSuggest: (() -> Unit)?,
    onTogglePeek: () -> Unit,
) {
    val palette = LocalTheaterPalette.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (onOpenSuggest != null) {
            Box(
                modifier = Modifier
                    .pressScale(onClick = onOpenSuggest, enabled = !suggestLoading, pressedScale = 0.90f)
                    .size(38.dp)
                    .clip(CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (suggestLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        color = palette.dialogue,
                        strokeWidth = 1.8.dp,
                        trackColor = Color.Transparent,
                        strokeCap = StrokeCap.Round,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = "三选灵感",
                        tint = palette.dialogue.copy(alpha = 0.92f),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
        if (hasBg) {
            Box(
                modifier = Modifier
                    .pressScale(onClick = onTogglePeek, pressedScale = 0.90f)
                    .size(38.dp)
                    .clip(CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Visibility,
                    contentDescription = "纯享赏图",
                    tint = palette.ink.copy(alpha = 0.80f),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}
