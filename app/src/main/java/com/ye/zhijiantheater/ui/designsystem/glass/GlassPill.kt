package com.ye.zhijiantheater.ui.designsystem.glass

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.selected as semanticsSelected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.theaterOpticalGlass

enum class GlassPillTone { Neutral, Accent, Subtle, Danger, Success }

enum class GlassPillSize { Compact, Regular, Prominent }

private val PillShapeCompact: Shape = RoundedCornerShape(10.dp)
private val PillShapeRegular: Shape = RoundedCornerShape(12.dp)
private val BadgeShape: Shape = RoundedCornerShape(7.dp)

private fun GlassPillSize.shape(): Shape = when (this) {
    GlassPillSize.Compact -> PillShapeCompact
    GlassPillSize.Regular -> PillShapeRegular
    GlassPillSize.Prominent -> CircleShape
}

private fun GlassPillSize.fontSize(): TextUnit = when (this) {
    GlassPillSize.Compact -> 11.5.sp
    GlassPillSize.Regular -> 12.5.sp
    GlassPillSize.Prominent -> 13.5.sp
}

private fun GlassPillSize.hPad(): Dp = when (this) {
    GlassPillSize.Compact -> 10.dp
    GlassPillSize.Regular -> 12.dp
    GlassPillSize.Prominent -> 16.dp
}

private fun GlassPillSize.vPad(): Dp = when (this) {
    GlassPillSize.Compact -> 6.dp
    GlassPillSize.Regular -> 8.5.dp
    GlassPillSize.Prominent -> 10.dp
}

private fun GlassPillSize.iconSize(): Dp = when (this) {
    GlassPillSize.Compact -> 14.dp
    GlassPillSize.Regular -> 16.dp
    GlassPillSize.Prominent -> 18.dp
}

/** 光学玻璃圆角胶囊：选项 / 动作 / 筛选通用。 */
@Composable
fun GlassPill(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    tone: GlassPillTone = GlassPillTone.Neutral,
    size: GlassPillSize = GlassPillSize.Regular,
    leadingIcon: ImageVector? = null,
    leadingContent: (@Composable () -> Unit)? = null,
) {
    val p = LocalTheaterPalette.current
    val primary = tone == GlassPillTone.Accent ||
        (selected && (tone == GlassPillTone.Neutral || tone == GlassPillTone.Subtle))
    val semantic = when (tone) {
        GlassPillTone.Danger -> p.danger
        GlassPillTone.Success -> p.ok
        else -> Color.Unspecified
    }
    val fill: Color
    val ink: Color
    when {
        primary -> {
            fill = p.accent
            ink = p.inkOnAccent
        }
        semantic != Color.Unspecified -> {
            fill = if (selected) semantic else semantic.copy(alpha = 0.12f)
            ink = if (selected) p.toastInk else semantic
        }
        tone == GlassPillTone.Subtle -> {
            fill = p.ink.copy(alpha = if (p.isDark) 0.08f else 0.055f)
            ink = p.inkSecondary
        }
        else -> {
            fill = p.ink.copy(alpha = if (p.isDark) 0.12f else 0.075f)
            ink = p.ink
        }
    }
    val shape = size.shape()
    Row(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.42f)
            .semantics { semanticsSelected = selected }
            .pressScale(onClick = onClick, enabled = enabled)
            .theaterOpticalGlass(
                shape = shape,
                fill = fill,
                borderColor = Color.Transparent,
                topGlint = Color.Transparent,
                borderWidth = 0.dp,
            )
            .padding(horizontal = size.hPad(), vertical = size.vPad()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (leadingContent != null) {
            leadingContent()
            Spacer(Modifier.width(6.dp))
        } else if (leadingIcon != null) {
            Icon(leadingIcon, contentDescription = null, tint = ink, modifier = Modifier.size(size.iconSize()))
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = label,
            color = ink,
            fontSize = size.fontSize(),
            fontStyle = FontStyle.Normal,
            fontWeight = if (primary || selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 精致微胶囊标签：书架、模型族、世界书、顶栏阶段徽章。 */
@Composable
fun GlassBadge(
    text: String,
    modifier: Modifier = Modifier,
    tint: Color? = null,
    strong: Boolean = false,
) {
    val p = LocalTheaterPalette.current
    val base = tint ?: p.accent
    val ink = tint ?: if (strong) p.ink else p.inkSecondary
    Text(
        text = text,
        color = ink,
        fontSize = 11.sp,
        fontStyle = FontStyle.Normal,
        fontWeight = if (strong) FontWeight.SemiBold else FontWeight.Medium,
        letterSpacing = 0.1.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .theaterOpticalGlass(
                shape = BadgeShape,
                fill = base.copy(alpha = if (strong) 0.14f else 0.08f),
                borderColor = Color.Transparent,
                topGlint = Color.Transparent,
                borderWidth = 0.dp,
            )
            .padding(horizontal = 7.dp, vertical = 2.5.dp),
    )
}

/** 圆形光学玻璃图标按钮。 */
@Composable
fun GlassIconCircleButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    size: Dp = 36.dp,
    tint: Color? = null,
    enabled: Boolean = true,
) {
    val p = LocalTheaterPalette.current
    val bg = if (active) p.accentSoft else p.ink.copy(alpha = if (p.isDark) 0.10f else 0.065f)
    Box(
        modifier = modifier
            .size(size)
            .alpha(if (enabled) 1f else 0.45f)
            .pressScale(onClick = onClick, enabled = enabled, pressedScale = 0.92f)
            .background(bg, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint ?: if (active) p.accent else p.ink,
            modifier = Modifier.size(size * 0.5f),
        )
    }
}

/** 悬浮胶囊分组容器：顶栏 / 书架右侧玻璃操作组，配合 [GlassCapsuleDivider] 使用。 */
@Composable
fun GlassActionCapsule(
    modifier: Modifier = Modifier,
    hasBg: Boolean = false,
    content: @Composable RowScope.() -> Unit,
) {
    val p = LocalTheaterPalette.current
    Row(
        modifier = modifier
            .glassPanelSurface(
                shape = CircleShape,
                fill = if (hasBg) p.surfaceStrong else p.surfaceGlass,
                glintInset = 16.dp,
            )
            .padding(horizontal = 4.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally),
        content = content,
    )
}

/** 胶囊内微妙竖线分隔。 */
@Composable
fun GlassCapsuleDivider(modifier: Modifier = Modifier) {
    val p = LocalTheaterPalette.current
    Box(
        modifier = modifier
            .padding(horizontal = 3.dp)
            .width(0.8.dp)
            .height(16.dp)
            .background(p.hairline),
    )
}
