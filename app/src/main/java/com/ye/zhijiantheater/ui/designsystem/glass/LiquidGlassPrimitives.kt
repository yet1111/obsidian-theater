package com.ye.zhijiantheater.ui.designsystem.glass

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.model.BubbleStyle
import com.ye.zhijiantheater.ui.theme.LocalBubbleStyle
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import dev.chrisbanes.haze.HazeProgressive
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect

/** 当前页面的内容层 Haze 源；仅悬浮功能层（顶栏/底栏/执笔岛/浮球）可消费，严禁用于内容卡片。 */
val LocalHazeState = compositionLocalOf<HazeState?> { null }

/** 仅绑定阅读页纯 2K 底图的独立 Haze 源；供「柔雾液玻」气泡精准高斯模糊底图而不与列表自引用。 */
val LocalBackdropHazeState = compositionLocalOf<HazeState?> { null }

/** 减弱透明度（可由系统/应用无障碍设置触发），开启时浮层退化为高对比度实底材质。 */
val LocalReduceTransparency = compositionLocalOf { false }

enum class LiquidGlassVariant {
    /** 标准浮层玻璃：用于悬浮底栏、折叠顶栏、设置岛（较厚实，保字迹清晰）。 */
    REGULAR,

    /** 通透浮层玻璃：用于阅读页 2K 底图之上的悬浮顶栏与执笔胶囊（保画面通透）。 */
    CLEAR,
}

enum class LiquidGlassEdgeFade { NONE, TOP_TO_BOTTOM, BOTTOM_TO_TOP }

/**
 * 遵循 Apple HIG `liquid-glass.md` 的浮层实时液态玻璃原语：
 * - API 31+ 且绑定 `HazeState` 时，通过硬件 RenderEffect 实时模糊背后滚动内容（绝不分配全屏 FBO）；
 * - 叠加克制的 0.55dp 折光描边与顶缘故事情境微光；
 * - API 29–30 或开启「减弱透明度」时，自动退化为高质感实底材质，确保可读性与 120Hz 流畅度。
 */
@Composable
fun Modifier.liquidGlassSurface(
    shape: Shape = RoundedCornerShape(24.dp),
    variant: LiquidGlassVariant = LiquidGlassVariant.REGULAR,
    hazeState: HazeState? = LocalHazeState.current,
    edgeFade: LiquidGlassEdgeFade = LiquidGlassEdgeFade.NONE,
    borderColor: Color? = null,
    glintInset: Dp = 20.dp,
    borderWidth: Dp = 0.6.dp,
    extraDimAlpha: Float = 0f,
): Modifier {
    val p = LocalTheaterPalette.current
    val reduceTransparency = LocalReduceTransparency.current
    val activeHaze = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !reduceTransparency) hazeState else null
    val rim = borderColor ?: p.barBorder.copy(alpha = if (p.isDark) 0.12f else 0.08f)

    val base = if (activeHaze != null) {
        val blurRadius = if (variant == LiquidGlassVariant.REGULAR) 24.dp else 16.dp
        val tintBase = if (variant == LiquidGlassVariant.REGULAR) p.bar else p.bar
        val baseAlpha = when {
            variant == LiquidGlassVariant.REGULAR && !p.isDark -> 0.80f
            variant == LiquidGlassVariant.REGULAR -> 0.72f
            !p.isDark -> 0.36f
            else -> 0.34f
        }
        val tintAlpha = (baseAlpha + extraDimAlpha.coerceIn(0f, 0.30f)).coerceAtMost(0.92f)
        val style = HazeStyle(
            backgroundColor = tintBase,
            tint = HazeTint(tintBase.copy(alpha = tintAlpha)),
            blurRadius = if (variant == LiquidGlassVariant.CLEAR) 12.dp else blurRadius,
            noiseFactor = 0.015f,
        )
        this.clip(shape).hazeEffect(state = activeHaze, style = style) {
            progressive = when (edgeFade) {
                LiquidGlassEdgeFade.NONE -> null
                LiquidGlassEdgeFade.TOP_TO_BOTTOM -> HazeProgressive.verticalGradient(
                    startIntensity = 1f,
                    endIntensity = 0.25f,
                )
                LiquidGlassEdgeFade.BOTTOM_TO_TOP -> HazeProgressive.verticalGradient(
                    startIntensity = 0.25f,
                    endIntensity = 1f,
                )
            }
        }
    } else {
        val fallbackFill = when {
            reduceTransparency -> p.bar
            variant == LiquidGlassVariant.REGULAR -> p.bar.copy(alpha = 0.94f)
            else -> p.bar.copy(alpha = (0.82f + extraDimAlpha).coerceAtMost(0.94f))
        }
        this.clip(shape).background(fallbackFill, shape)
    }

    return if (variant == LiquidGlassVariant.CLEAR && !reduceTransparency && borderWidth > 0.dp) {
        base.fresnelLiquidRim(shape = shape, isDark = p.isDark, overrideColor = borderColor)
    } else if (borderWidth > 0.dp && rim.alpha > 0.001f) {
        base.border(borderWidth, rim, shape)
    } else {
        base
    }
}

/**
 * 45° 双对角菲涅尔镜面亮边（Apple iOS 26 Liquid Glass 核心物理标识）：
 * 左上与右下弧段亮白折光，侧面渐隐透底；浅色模式另附极细外折射暗轮廓提升亮景分离度。
 */
private fun Modifier.fresnelLiquidRim(
    shape: Shape,
    isDark: Boolean,
    overrideColor: Color? = null,
    strokeWidth: Dp = 1.15.dp,
): Modifier = drawWithCache {
    val outline = shape.createOutline(size, layoutDirection, this)
    val rimBrush = if (overrideColor != null && overrideColor.alpha >= 0.30f) {
        Brush.linearGradient(
            0f to overrideColor,
            1f to overrideColor.copy(alpha = overrideColor.alpha * 0.72f),
        )
    } else if (isDark) {
        Brush.linearGradient(
            colorStops = arrayOf(
                0f to Color.White.copy(alpha = 0.64f),
                0.24f to Color.White.copy(alpha = 0.22f),
                0.50f to Color.White.copy(alpha = 0.05f),
                0.76f to Color.White.copy(alpha = 0.16f),
                1f to Color.White.copy(alpha = 0.50f),
            ),
            start = Offset.Zero,
            end = Offset(size.width, size.height),
        )
    } else {
        Brush.linearGradient(
            colorStops = arrayOf(
                0f to Color.White.copy(alpha = 0.96f),
                0.24f to Color.White.copy(alpha = 0.44f),
                0.50f to Color.White.copy(alpha = 0.10f),
                0.76f to Color.White.copy(alpha = 0.28f),
                1f to Color.White.copy(alpha = 0.88f),
            ),
            start = Offset.Zero,
            end = Offset(size.width, size.height),
        )
    }
    val outerHairline = if (isDark) Color.Black.copy(alpha = 0.35f) else Color.Black.copy(alpha = 0.13f)
    val rimStroke = Stroke(width = strokeWidth.toPx())
    val outerStroke = Stroke(width = 0.6.dp.toPx())
    onDrawWithContent {
        drawContent()
        drawOutline(outline = outline, color = outerHairline, style = outerStroke)
        drawOutline(outline = outline, brush = rimBrush, style = rimStroke)
    }
}

/**
 * 阅读页双轨液态水晶气泡表面（单一真源原语）：
 * - `CRYSTAL`（全透原画）：0px 无模糊清晰直透 2K 底图 + 晶透渐变镜片 + 45° 菲涅尔亮边（0 GPU 模糊开销，120Hz 满帧）；
 * - `FROSTED`（柔雾液玻）：通过 `LocalBackdropHazeState` 对纯底图施加 10dp 硬件高斯模糊 + 45° 菲涅尔亮边；
 * - `SOLID` / 无底图：极简纯净实底卡片，零多余视觉噪音。
 */
@Composable
fun Modifier.liquidCrystalBubbleSurface(
    shape: Shape,
    fill: Color,
    hasBg: Boolean,
    bubbleStyle: BubbleStyle = LocalBubbleStyle.current,
    borderColor: Color? = null,
    borderWidth: Dp = 0.6.dp,
    highlightBorder: Boolean = false,
): Modifier {
    val p = LocalTheaterPalette.current
    val reduceTransparency = LocalReduceTransparency.current
    val isLiquid = hasBg && bubbleStyle != BubbleStyle.SOLID && !reduceTransparency
    if (!isLiquid) {
        val solidFill = if (reduceTransparency) p.card else fill
        val edge = borderColor ?: p.hairline.copy(alpha = 0.55f)
        val clipped = this.clip(shape).background(solidFill, shape)
        return if (borderWidth > 0.dp && edge.alpha > 0.001f) clipped.border(borderWidth, edge, shape) else clipped
    }

    val backdropHaze = LocalBackdropHazeState.current
    val blurHaze = backdropHaze?.takeIf {
        bubbleStyle == BubbleStyle.FROSTED && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    }

    val elevation = if (p.isDark) 5.dp else 4.dp
    val ambient = p.scrim(if (p.isDark) 0.36f else 0.12f)
    val spot = p.scrim(if (p.isDark) 0.44f else 0.14f)
    val topAlpha = (fill.alpha + 0.03f).coerceAtMost(0.95f)
    val botAlpha = fill.alpha.coerceAtLeast(0.18f)
    val crystalBrush = Brush.linearGradient(
        0f to fill.copy(alpha = topAlpha),
        1f to fill.copy(alpha = botAlpha),
    )

    val surfaceBase = this
        .shadow(elevation, shape, ambientColor = ambient, spotColor = spot)
        .clip(shape)
        .then(
            if (blurHaze != null) {
                val style = HazeStyle(
                    backgroundColor = fill.copy(alpha = 1f),
                    tint = HazeTint(fill),
                    blurRadius = 18.dp,
                    noiseFactor = 0.018f,
                )
                Modifier.hazeEffect(state = blurHaze, style = style)
            } else {
                Modifier.background(crystalBrush, shape)
            },
        )

    return surfaceBase.fresnelLiquidRim(
        shape = shape,
        isDark = p.isDark,
        overrideColor = if (highlightBorder) borderColor else null,
        strokeWidth = if (highlightBorder) 1.35.dp else 1.15.dp,
    )
}

/**
 * iOS Dark Grouped Inset 内容分组容器：
 * 与悬浮液态玻璃明确分层——使用柔和不透明抬升底色（无硬白外框），
 * 内部项目以 0.5dp 缩进发丝线区隔。
 */
@Composable
fun GroupedInsetSection(
    modifier: Modifier = Modifier,
    header: String? = null,
    footer: String? = null,
    cornerRadius: Dp = 16.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = LocalTheaterPalette.current
    val shape = RoundedCornerShape(cornerRadius)
    Column(modifier = modifier.fillMaxWidth()) {
        if (!header.isNullOrBlank()) {
            Text(
                text = header,
                color = p.muted,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                fontStyle = FontStyle.Normal,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 7.dp),
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(p.card, shape),
            content = content,
        )
        if (!footer.isNullOrBlank()) {
            Text(
                text = footer,
                color = p.muted,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                fontStyle = FontStyle.Normal,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 7.dp),
            )
        }
    }
}

@Composable
fun GroupedInsetDivider(startInset: Dp = 16.dp, endInset: Dp = 0.dp) {
    val p = LocalTheaterPalette.current
    HorizontalDivider(
        modifier = Modifier.padding(start = startInset, end = endInset),
        thickness = 0.5.dp,
        color = p.hairline.copy(alpha = 0.65f),
    )
}

/** 48dp 无障碍标准热区图标按钮（视觉可维持 36-40dp 精致比例，不缩减触摸热区）。 */
@Composable
fun AccessibleGlassIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = Color.Unspecified,
    active: Boolean = false,
    showCircleBackdrop: Boolean = false,
    iconSize: Dp = 21.dp,
    touchSize: Dp = 48.dp,
    visualSize: Dp = 36.dp,
) {
    val p = LocalTheaterPalette.current
    val resolvedTint = when {
        tint != Color.Unspecified -> tint
        active -> p.accent
        else -> p.ink
    }
    Box(
        modifier = modifier
            .size(touchSize)
            .pressScale(onClick = onClick, pressedScale = 0.90f, role = Role.Button),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(visualSize)
                .clip(CircleShape)
                .then(
                    if (showCircleBackdrop) {
                        Modifier.background(if (active) p.accentSoft else p.ink.copy(alpha = 0.08f))
                    } else Modifier,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription, Modifier.size(iconSize), tint = resolvedTint)
        }
    }
}
