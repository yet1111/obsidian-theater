package com.ye.zhijiantheater.ui.designsystem.glass

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.ui.components.LocalDisguiseActive
import com.ye.zhijiantheater.ui.components.rememberProseMotionEnabled
import com.ye.zhijiantheater.ui.components.twoFingerSwipeDownDisguise
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.TheaterMotion
import kotlinx.coroutines.launch

enum class SheetActionTone { Default, Accent, Danger }

data class TheaterSheetAction(
    val icon: ImageVector,
    val label: String,
    val subtitle: String? = null,
    val trailing: String? = null,
    val tone: SheetActionTone = SheetActionTone.Default,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
)

private val SheetTopShape: Shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
private val GroupCardShape: Shape = RoundedCornerShape(16.dp)
private val SegmentTrackShape: Shape = RoundedCornerShape(12.dp)
private val SegmentItemShape: Shape = RoundedCornerShape(9.dp)
private val IconSeatShape: Shape = RoundedCornerShape(10.dp)
private val CompactMenuShape: Shape = RoundedCornerShape(16.dp)

/**
 * 主模板：大屏单手优先的暗夜光学底部操作单。
 * - 全屏 Dialog 根容器统一承载蒙层与卡片，确保全屏任意处（含上方蒙层）双指下滑秒触发伪装；
 * - 顶部拖拽条与标题区支持单指下拉关闭，带弹簧回弹与顶边光学微光。
 */
@Composable
fun TheaterActionSheet(
    visible: Boolean,
    title: String,
    onDismiss: () -> Unit,
    subtitle: String? = null,
    scrollable: Boolean = true,
    imeAware: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val disguised = LocalDisguiseActive.current
    LaunchedEffect(disguised, visible) {
        if (disguised && visible) onDismiss()
    }
    if (!visible || disguised) return

    val p = LocalTheaterPalette.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val motionEnabled = rememberProseMotionEnabled()
    val dismissThresholdPx = with(density) { 72.dp.toPx() }
    val fallbackSheetPx = with(density) { 420.dp.toPx() }
    val enterShiftPx = with(density) { 56.dp.toPx() }
    var sheetHeightPx by remember { mutableFloatStateOf(0f) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    var enterProgress by remember { mutableFloatStateOf(if (motionEnabled) 0f else 1f) }
    var closing by remember { mutableStateOf(false) }

    LaunchedEffect(motionEnabled) {
        if (!motionEnabled) {
            enterProgress = 1f
            return@LaunchedEffect
        }
        animate(0f, 1f, animationSpec = TheaterMotion.chromeSpring()) { value, _ ->
            enterProgress = value
        }
    }

    TheaterFullScreenDialog(
        onDismissRequest = onDismiss,
        dismissOnBackPress = true,
    ) {
        Box(modifier = Modifier.fillMaxSize().twoFingerSwipeDownDisguise()) {
            val fadeSpanPx = sheetHeightPx.takeIf { it > 1f } ?: fallbackSheetPx
            val dragFactor = (1f - (dragOffsetY / fadeSpanPx).coerceIn(0f, 0.85f))
            val scrimAlpha = (0.56f * dragFactor * enterProgress.coerceIn(0f, 1f)).coerceIn(0f, 0.56f)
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
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(top = 36.dp)
                    .onSizeChanged { sheetHeightPx = it.height.toFloat() }
                    .graphicsLayer {
                        val enterOffset = (1f - enterProgress) * enterShiftPx
                        translationY = dragOffsetY + enterOffset
                        alpha = enterProgress.coerceIn(0f, 1f)
                    }
                    .clip(SheetTopShape)
                    .background(p.sheetBg, SheetTopShape)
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
                                        val targetY = sheetHeightPx.takeIf { it > 1f } ?: fallbackSheetPx
                                        scope.launch {
                                            animate(dragOffsetY, targetY, animationSpec = tween(180)) { v, _ ->
                                                dragOffsetY = v
                                            }
                                            onDismiss()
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
                    TheaterSheetDragHandle()
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 14.dp, bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GlassSheetTitle(title = title, subtitle = subtitle, modifier = Modifier.weight(1f))
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = "完成",
                            color = p.accent,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontStyle = FontStyle.Normal,
                            modifier = Modifier
                                .pressScale(onClick = onDismiss, pressedScale = 0.94f)
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                        )
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .then(
                            if (scrollable) {
                                Modifier.verticalScroll(rememberScrollState()).padding(start = 18.dp, end = 18.dp, bottom = 18.dp)
                            } else {
                                Modifier.padding(bottom = 12.dp)
                            },
                        ),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    content = content,
                )
            }
        }
    }
}

@Composable
private fun TheaterSheetDragHandle() {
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

/** 底部操作单内的直观单选分段条（如网格/列表、排序方式，一点即切无需钻第二层）。 */
@Composable
fun <T> TheaterSheetSegmentedRow(
    title: String,
    items: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    icon: ((T) -> ImageVector)? = null,
) {
    val p = LocalTheaterPalette.current
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = title,
            color = p.muted,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
            fontStyle = FontStyle.Normal,
            letterSpacing = 0.4.sp,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup()
                .clip(SegmentTrackShape)
                .background(p.ink.copy(alpha = if (p.isDark) 0.14f else 0.08f))
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            items.forEach { item ->
                val active = item == selected
                val bg = if (active) (if (p.isDark) p.elev else p.card) else Color.Transparent
                val fg = if (active) p.ink else p.inkSecondary
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 36.dp)
                        .clip(SegmentItemShape)
                        .background(bg, SegmentItemShape)
                        .selectable(selected = active, role = Role.Tab, onClick = { onSelect(item) })
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (icon != null) {
                        Icon(
                            imageVector = icon(item),
                            contentDescription = null,
                            tint = if (active) p.accent else p.muted,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(Modifier.width(5.dp))
                    }
                    Text(
                        text = label(item),
                        color = fg,
                        fontSize = 12.5.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        fontStyle = FontStyle.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** 底部操作单内的语义动作分组卡片。 */
@Composable
fun TheaterSheetActionGroup(
    actions: List<TheaterSheetAction>,
    modifier: Modifier = Modifier,
    title: String? = null,
) {
    if (actions.isEmpty()) return
    val p = LocalTheaterPalette.current
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (!title.isNullOrBlank()) {
            Text(
                text = title,
                color = p.muted,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                fontStyle = FontStyle.Normal,
                letterSpacing = 0.4.sp,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(GroupCardShape)
                .background(p.card, GroupCardShape),
        ) {
            actions.forEachIndexed { index, action ->
                if (index > 0) {
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 58.dp, end = 14.dp),
                        thickness = 0.5.dp,
                        color = p.hairline,
                    )
                }
                TheaterSheetActionRow(action)
            }
        }
    }
}

@Composable
private fun TheaterSheetActionRow(action: TheaterSheetAction) {
    val p = LocalTheaterPalette.current
    val alpha = if (action.enabled) 1f else 0.44f
    val iconTint = when (action.tone) {
        SheetActionTone.Default -> p.dialogue
        SheetActionTone.Accent -> p.accent
        SheetActionTone.Danger -> p.danger
    }.copy(alpha = alpha)
    val labelTint = when (action.tone) {
        SheetActionTone.Danger -> p.danger
        SheetActionTone.Accent -> p.accent
        SheetActionTone.Default -> p.ink
    }.copy(alpha = alpha)
    val seatColor = when (action.tone) {
        SheetActionTone.Danger -> p.danger.copy(alpha = 0.13f * alpha)
        SheetActionTone.Accent -> p.accent.copy(alpha = 0.15f * alpha)
        SheetActionTone.Default -> p.ink.copy(alpha = 0.07f * alpha)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(
                onClick = action.onClick,
                enabled = action.enabled,
                pressedScale = 0.985f,
                pressedAlpha = 0.82f,
            )
            .clip(RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(32.dp).clip(IconSeatShape).background(seatColor),
            contentAlignment = Alignment.Center,
        ) {
            Icon(action.icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = action.label,
                color = labelTint,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Medium,
                fontStyle = FontStyle.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!action.subtitle.isNullOrBlank()) {
                Text(
                    text = action.subtitle,
                    color = p.muted.copy(alpha = alpha),
                    fontSize = 11.5.sp,
                    lineHeight = 15.sp,
                    fontStyle = FontStyle.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!action.trailing.isNullOrBlank()) {
            Spacer(Modifier.width(8.dp))
            Text(
                text = action.trailing,
                color = p.muted.copy(alpha = alpha),
                fontSize = 12.sp,
                fontStyle = FontStyle.Normal,
                maxLines = 1,
            )
        }
        if (action.tone != SheetActionTone.Danger) {
            Spacer(Modifier.width(4.dp))
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = p.muted.copy(alpha = 0.65f * alpha),
                modifier = Modifier.size(17.dp),
            )
        }
    }
}

/**
 * 轻模板：精雕微光浮窗菜单（用于引擎切源等极短纯单选浮窗，统一圆角细描边与防伪装）。
 */
@Composable
fun TheaterCompactMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset(0.dp, 6.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val disguised = LocalDisguiseActive.current
    LaunchedEffect(disguised, expanded) {
        if (disguised && expanded) onDismiss()
    }
    val p = LocalTheaterPalette.current
    DropdownMenu(
        expanded = expanded && !disguised,
        onDismissRequest = onDismiss,
        modifier = modifier.twoFingerSwipeDownDisguise(),
        offset = offset,
        shape = CompactMenuShape,
        containerColor = p.sheetBg,
        tonalElevation = 0.dp,
        shadowElevation = 14.dp,
        border = BorderStroke(0.7.dp, p.cardBorder),
        content = content,
    )
}

@Composable
fun TheaterCompactMenuItem(
    label: String,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    selected: Boolean = false,
    tone: SheetActionTone = SheetActionTone.Default,
) {
    val p = LocalTheaterPalette.current
    val fg = when {
        tone == SheetActionTone.Danger -> p.danger
        selected -> p.accent
        else -> p.ink
    }
    DropdownMenuItem(
        text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = label,
                    color = fg,
                    fontSize = 14.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    fontStyle = FontStyle.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (selected) {
                    Spacer(Modifier.width(10.dp))
                    Icon(Icons.Rounded.Check, contentDescription = null, tint = p.accent, modifier = Modifier.size(16.dp))
                }
            }
        },
        leadingIcon = icon?.let { vector ->
            {
                val iconTint = if (selected) p.accent else fg.copy(alpha = 0.82f)
                Icon(vector, contentDescription = null, tint = iconTint, modifier = Modifier.size(18.dp))
            }
        },
        onClick = onClick,
        modifier = if (selected) Modifier.background(p.accentSoft.copy(alpha = 0.55f)) else Modifier,
    )
}

@Composable
fun TheaterCompactMenuDivider() {
    val p = LocalTheaterPalette.current
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
        thickness = 0.5.dp,
        color = p.hairline,
    )
}
