package com.ye.zhijiantheater.ui.designsystem.glass

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.ui.components.LocalDisguiseActive
import com.ye.zhijiantheater.ui.components.twoFingerSwipeDownDisguise
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val DialogCardShape: Shape = RoundedCornerShape(22.dp)
private val OpticalSheetTopShape: Shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)

/**
 * 暗夜光学居中对话框：统一替代原生 M3 AlertDialog。
 * - 全屏根容器承载蒙层与卡片，任意处双指下滑即触发隐私伪装，伪装激活时自动关闭；
 * - 统一深邃底色、暖白细描边与顶边微光（预览原图可传 topGlint = Color.Transparent 防泛雾）。
 */
@Composable
fun TheaterGlassDialog(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    dismissible: Boolean = true,
    scrollable: Boolean = true,
    imeAware: Boolean = false,
    topGlint: Color? = null,
    footer: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val disguised = LocalDisguiseActive.current
    LaunchedEffect(disguised) {
        if (disguised) onDismiss()
    }
    if (disguised) return

    val p = LocalTheaterPalette.current
    TheaterFullScreenDialog(
        onDismissRequest = { if (dismissible) onDismiss() },
        dismissOnBackPress = dismissible,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .twoFingerSwipeDownDisguise()
                .background(p.scrim(if (p.isDark) 0.58f else 0.36f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    enabled = dismissible,
                    onClick = onDismiss,
                )
                .statusBarsPadding()
                .then(
                    if (imeAware) Modifier.windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                    else Modifier.navigationBarsPadding(),
                )
                .padding(horizontal = 22.dp, vertical = 20.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = modifier
                    .fillMaxWidth()
                    .widthIn(max = 420.dp)
                    .clip(DialogCardShape)
                    .background(p.card, DialogCardShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    )
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlassSheetTitle(title = title, subtitle = subtitle, modifier = Modifier.weight(1f))
                    if (dismissible) {
                        Spacer(Modifier.width(10.dp))
                        DialogCloseButton(onDismiss)
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    content = content,
                )
                if (footer != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                        content = footer,
                    )
                }
            }
        }
    }
}

/** 标准暗夜语义确认弹框：根据 [SheetActionTone] 自动匹配主动作胶囊色系。 */
@Composable
fun TheaterConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismissLabel: String = "取消",
    tone: SheetActionTone = SheetActionTone.Default,
    detailContent: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val p = LocalTheaterPalette.current
    val confirmTone = when (tone) {
        SheetActionTone.Danger -> GlassPillTone.Danger
        SheetActionTone.Accent -> GlassPillTone.Accent
        SheetActionTone.Default -> GlassPillTone.Neutral
    }
    TheaterGlassDialog(
        title = title,
        onDismiss = onDismiss,
        footer = {
            GlassPill(dismissLabel, onDismiss, tone = GlassPillTone.Subtle)
            GlassPill(confirmLabel, onConfirm, tone = confirmTone)
        },
    ) {
        if (message.isNotBlank()) {
            Text(
                text = message,
                color = p.inkSecondary,
                fontSize = 13.5.sp,
                lineHeight = 20.5.sp,
                fontStyle = FontStyle.Normal,
            )
        }
        detailContent?.invoke(this)
    }
}

/**
 * 暗夜光学无标题底部抽屉宿主：统一替代原生 M3 ModalBottomSheet。
 * - 内置全屏伪装守护、顶边微光拖拽手柄与弹簧回弹、键盘避让及返回栈支持；
 * - 返回键优先交给 [onBack]，为空时关闭抽屉；点蒙层或下拉把手直接关闭抽屉。
 */
@Composable
fun TheaterOpticalSheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    backLabel: String = "返回",
    imeAware: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val disguised = LocalDisguiseActive.current
    LaunchedEffect(disguised) {
        if (disguised) onDismiss()
    }
    if (disguised) return

    val p = LocalTheaterPalette.current
    val scope = rememberCoroutineScope()
    val dismissThresholdPx = with(LocalDensity.current) { 74.dp.toPx() }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    var closing by remember { mutableStateOf(false) }

    TheaterFullScreenDialog(
        onDismissRequest = { if (onBack != null) onBack() else onDismiss() },
        dismissOnBackPress = true,
    ) {
        Box(modifier = Modifier.fillMaxSize().twoFingerSwipeDownDisguise()) {
            val scrimBase = if (p.isDark) 0.56f else 0.34f
            val scrimAlpha = (scrimBase * (1f - (dragOffsetY / 520f).coerceIn(0f, 0.7f))).coerceIn(0f, scrimBase)
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(p.scrim(scrimAlpha))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss,
                    ),
            )
            Column(
                modifier = modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(top = 24.dp)
                    .graphicsLayer { translationY = dragOffsetY }
                    .clip(OpticalSheetTopShape)
                    .background(p.sheetBg, OpticalSheetTopShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    )
                    .then(
                        if (imeAware) Modifier.windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                        else Modifier.navigationBarsPadding(),
                    ),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .pointerInput(Unit) {
                            detectVerticalDragGestures(
                                onDragEnd = {
                                    if (closing) return@detectVerticalDragGestures
                                    if (dragOffsetY > dismissThresholdPx) {
                                        closing = true
                                        scope.launch {
                                            animate(dragOffsetY, 440f, animationSpec = tween(150)) { v, _ -> dragOffsetY = v }
                                            onDismiss()
                                            delay(220)
                                            closing = false
                                            dragOffsetY = 0f
                                        }
                                    } else {
                                        scope.launch {
                                            animate(dragOffsetY, 0f, animationSpec = spring(dampingRatio = 0.78f)) { v, _ ->
                                                dragOffsetY = v
                                            }
                                        }
                                    }
                                },
                                onDragCancel = {
                                    if (!closing) {
                                        scope.launch {
                                            animate(dragOffsetY, 0f, animationSpec = spring()) { v, _ -> dragOffsetY = v }
                                        }
                                    }
                                },
                            ) { change, dragAmount ->
                                if (closing) return@detectVerticalDragGestures
                                change.consume()
                                dragOffsetY = (dragOffsetY + dragAmount).coerceAtLeast(0f)
                            }
                        },
                ) {
                    OpticalSheetHandle()
                    if (onBack != null) {
                        Row(
                            modifier = Modifier
                                .padding(horizontal = 14.dp, vertical = 2.dp)
                                .pressScale(onClick = onBack, pressedScale = 0.95f)
                                .padding(horizontal = 4.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                                contentDescription = backLabel,
                                tint = p.accent,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = backLabel,
                                color = p.accent,
                                fontSize = 14.5.sp,
                                fontStyle = FontStyle.Normal,
                            )
                        }
                    }
                }
                Column(
                    modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                    content = content,
                )
            }
        }
    }
}

/** 全 App 统一暗夜光学输入框配色。 */
@Composable
fun theaterOutlinedTextFieldColors(): TextFieldColors {
    val p = LocalTheaterPalette.current
    val fill = p.ink.copy(alpha = if (p.isDark) 0.06f else 0.045f)
    return OutlinedTextFieldDefaults.colors(
        focusedBorderColor = p.accent,
        unfocusedBorderColor = p.hairline,
        disabledBorderColor = p.hairline,
        focusedContainerColor = fill,
        unfocusedContainerColor = fill,
        disabledContainerColor = fill.copy(alpha = 0.5f),
        focusedTextColor = p.ink,
        unfocusedTextColor = p.ink,
        disabledTextColor = p.muted,
        focusedLabelColor = p.ink,
        unfocusedLabelColor = p.muted,
        focusedPlaceholderColor = p.muted,
        unfocusedPlaceholderColor = p.muted,
        cursorColor = p.accent,
    )
}

@Composable
private fun DialogCloseButton(onDismiss: () -> Unit) {
    val p = LocalTheaterPalette.current
    Box(
        modifier = Modifier
            .pressScale(onClick = onDismiss, pressedScale = 0.90f)
            .size(44.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape)
                .background(p.ink.copy(alpha = 0.07f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Close, "关闭对话框", Modifier.size(16.dp), tint = p.inkSecondary)
        }
    }
}

@Composable
private fun OpticalSheetHandle() {
    val p = LocalTheaterPalette.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp, bottom = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(width = 36.dp, height = 4.dp).clip(CircleShape).background(p.ink.copy(alpha = 0.20f)))
    }
}
