package com.ye.zhijiantheater.ui.designsystem.glass

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

private val QuickTileShape: Shape = RoundedCornerShape(16.dp)
private val ChoiceGroupShape: Shape = RoundedCornerShape(18.dp)

data class TheaterSheetQuickTile(
    val icon: ImageVector,
    val label: String,
    val active: Boolean = false,
    val enabled: Boolean = true,
    val tone: SheetActionTone = SheetActionTone.Default,
    val onClick: () -> Unit,
)

data class TheaterSheetChoiceItem(
    val label: String,
    val subtitle: String? = null,
    val selected: Boolean = false,
    val badge: String? = null,
    val onClick: () -> Unit,
)

/** 暗夜光学细轨滑块：3.5dp 微光细轨 + 暖琥珀高亮进度 + 珍珠圆点滑块，替代原生厚重 M3 样式。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TheaterSlimSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    enabled: Boolean = true,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    val p = LocalTheaterPalette.current
    val alpha = if (enabled) 1f else 0.42f
    Slider(
        value = value,
        onValueChange = onValueChange,
        onValueChangeFinished = onValueChangeFinished,
        valueRange = valueRange,
        steps = steps,
        enabled = enabled,
        modifier = modifier.height(30.dp),
        thumb = {
            Box(
                modifier = Modifier.size(22.dp).alpha(alpha),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(p.accent.copy(alpha = 0.22f)),
                )
                Box(
                    modifier = Modifier
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(p.dialogue)
                        .border(1.4.dp, p.accent, CircleShape),
                )
            }
        },
        track = { sliderState ->
            val start = sliderState.valueRange.start
            val span = sliderState.valueRange.endInclusive - start
            val fraction = if (span > 0f && sliderState.value.isFinite()) {
                ((sliderState.value - start) / span).coerceIn(0f, 1f)
            } else {
                0f
            }
            Canvas(modifier = Modifier.fillMaxWidth().height(20.dp).alpha(alpha)) {
                val trackH = 3.5.dp.toPx()
                val top = (size.height - trackH) / 2f
                val radius = CornerRadius(trackH / 2f, trackH / 2f)
                drawRoundRect(
                    color = p.ink.copy(alpha = 0.14f),
                    topLeft = Offset(0f, top),
                    size = Size(size.width, trackH),
                    cornerRadius = radius,
                )
                val activeW = (size.width * fraction).coerceAtLeast(0f)
                if (activeW > 0.5f) {
                    drawRoundRect(
                        brush = Brush.horizontalGradient(listOf(p.accent, p.dialogue)),
                        topLeft = Offset(0f, top),
                        size = Size(activeW, trackH),
                        cornerRadius = radius,
                    )
                }
            }
        },
    )
}

/** 带标题与右侧数值读数的暗夜光学细轨滑块，用于排版、通透度与精细设置。 */
@Composable
fun TheaterLabeledSlider(
    label: String,
    formatted: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    steps: Int = 0,
    onFinished: (() -> Unit)? = null,
) {
    val p = LocalTheaterPalette.current
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                color = p.inkSecondary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                fontStyle = FontStyle.Normal,
            )
            Text(
                text = formatted,
                color = p.dialogue,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                fontStyle = FontStyle.Normal,
            )
        }
        TheaterSlimSlider(
            value = value,
            onValueChange = onChange,
            onValueChangeFinished = onFinished,
            valueRange = range,
            steps = steps,
        )
    }
}

/** 底部面板等宽快捷磁贴网格（默认 4 列），用于消息长按高频操作等单手直达入口。 */
@Composable
fun TheaterSheetTileGrid(
    tiles: List<TheaterSheetQuickTile>,
    modifier: Modifier = Modifier,
    columns: Int = 4,
) {
    if (tiles.isEmpty()) return
    val cols = columns.coerceAtLeast(1)
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        tiles.chunked(cols).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                row.forEach { tile -> QuickTileCell(tile, Modifier.weight(1f)) }
                repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun QuickTileCell(tile: TheaterSheetQuickTile, modifier: Modifier) {
    val p = LocalTheaterPalette.current
    val highlighted = tile.active || tile.tone == SheetActionTone.Accent
    val tint = when {
        tile.tone == SheetActionTone.Danger -> p.danger
        highlighted -> p.accent
        else -> p.dialogue
    }
    val seat = when {
        tile.tone == SheetActionTone.Danger -> p.danger.copy(alpha = 0.14f)
        highlighted -> p.accent.copy(alpha = 0.18f)
        else -> p.ink.copy(alpha = 0.08f)
    }
    Column(
        modifier = modifier
            .alpha(if (tile.enabled) 1f else 0.44f)
            .pressScale(
                onClick = tile.onClick,
                enabled = tile.enabled,
                pressedScale = 0.94f,
                pressedAlpha = 0.84f,
            )
            .glassCardSurface(shape = QuickTileShape, active = highlighted, glintInset = 10.dp, borderWidth = 0.7.dp)
            .padding(horizontal = 4.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier.size(34.dp).clip(CircleShape).background(seat),
            contentAlignment = Alignment.Center,
        ) {
            Icon(tile.icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
        }
        Text(
            text = tile.label,
            color = if (highlighted) p.dialogue else p.ink,
            fontSize = 11.5.sp,
            fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium,
            fontStyle = FontStyle.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 分组光学单选列表卡：用于章节目录、模式单选等列表，取代零散竖排按钮。 */
@Composable
fun TheaterSheetChoiceGroup(
    items: List<TheaterSheetChoiceItem>,
    modifier: Modifier = Modifier,
    title: String? = null,
) {
    if (items.isEmpty()) return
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
                .selectableGroup()
                .glassCardSurface(shape = ChoiceGroupShape, glintInset = 16.dp, borderWidth = 0.7.dp),
        ) {
            items.forEachIndexed { index, item ->
                if (index > 0) {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 14.dp),
                        thickness = 0.5.dp,
                        color = p.hairline,
                    )
                }
                ChoiceGroupRow(item)
            }
        }
    }
}

@Composable
private fun ChoiceGroupRow(item: TheaterSheetChoiceItem) {
    val p = LocalTheaterPalette.current
    val rowBg = if (item.selected) p.accentSoft.copy(alpha = 0.36f) else p.cardFill.copy(alpha = 0f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(rowBg)
            .selectable(selected = item.selected, role = Role.RadioButton, onClick = item.onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(if (item.selected) p.accent else p.muted.copy(alpha = 0.36f)),
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = item.label,
                color = if (item.selected) p.dialogue else p.ink,
                fontSize = 14.sp,
                fontWeight = if (item.selected) FontWeight.SemiBold else FontWeight.Medium,
                fontStyle = FontStyle.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!item.subtitle.isNullOrBlank()) {
                Text(
                    text = item.subtitle,
                    color = p.muted,
                    fontSize = 11.5.sp,
                    fontStyle = FontStyle.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!item.badge.isNullOrBlank()) {
            Spacer(Modifier.width(8.dp))
            GlassBadge(item.badge, strong = item.selected)
        }
        if (item.selected) {
            Spacer(Modifier.width(8.dp))
            Icon(Icons.Rounded.Check, contentDescription = null, tint = p.accent, modifier = Modifier.size(17.dp))
        }
    }
}
