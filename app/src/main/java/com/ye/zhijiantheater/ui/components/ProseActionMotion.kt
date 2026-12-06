package com.ye.zhijiantheater.ui.components

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.TheaterUiColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 用户在「排版与电影底图」中控制的动作微光动效开关（默认开启）。 */
internal val LocalResolvedProseMotionEnabled = staticCompositionLocalOf { false }

/** 首次入场的消息才为 true（由 NewEntryReveal 提供）：新动作播一次入场，回滚历史不重播。 */
internal val LocalProseEntryMotion = staticCompositionLocalOf { false }

/** 阅读列表视口纵向范围：快照态仅由叶子 `drawBehind` 观察，键盘/分屏变化即时同步且零重组。 */
internal class ReaderViewportBounds {
    var topPx by mutableFloatStateOf(0f)
    var heightPx by mutableFloatStateOf(0f)
}

internal val LocalReaderViewportBounds = staticCompositionLocalOf<ReaderViewportBounds?> { null }

/** 实时跟随用户开关与系统「移除动画」倍率；预览截图一律渲染静止终态。 */
@Composable
internal fun rememberProseMotionEnabled(): Boolean =
    !LocalInspectionMode.current && LocalResolvedProseMotionEnabled.current

@Composable
internal fun ProvideProseActionMotion(enabled: Boolean, content: @Composable () -> Unit) {
    val resolved = enabled && !LocalInspectionMode.current && observeSystemMotionEnabled()
    CompositionLocalProvider(LocalResolvedProseMotionEnabled provides resolved, content = content)
}

@Composable
private fun observeSystemMotionEnabled(): Boolean {
    val resolver = LocalContext.current.contentResolver
    fun readScale() = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
    var systemEnabled by remember(resolver) { mutableStateOf(readScale()) }
    DisposableEffect(resolver) {
        systemEnabled = readScale()
        val uri = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                systemEnabled = readScale()
            }
        }
        val registered = uri != null && runCatching { resolver.registerContentObserver(uri, false, observer) }.isSuccess
        onDispose {
            if (registered) runCatching { resolver.unregisterContentObserver(observer) }
        }
    }
    return systemEnabled
}

private class AuroraBarBrushes(
    val barBrush: Brush,
    val coreBrush: Brush,
    val wash: Brush,
    val glow: Brush,
    val band: Brush,
    val bead: Brush,
    val aura: Brush,
    val tip: Brush,
)

private data class AuroraBarMetrics(
    val bar: Float,
    val barLeft: Float,
    val radius: CornerRadius,
    val coreW: Float,
    val coreLeft: Float,
    val maxAuraHeight: Float,
    val auraWidth: Float,
    val maxTipHeight: Float,
    val beadHeight: Float,
)

private fun DrawScope.drawAuroraBarSpine(
    brushes: AuroraBarBrushes,
    m: AuroraBarMetrics,
    barHeight: Float,
    barAlpha: Float,
    focus: Float,
    boost: Float,
    beadRatio: Float?,
) {
    drawRoundRect(
        brush = brushes.barBrush,
        topLeft = Offset(m.barLeft, 0f),
        size = Size(m.bar, barHeight),
        cornerRadius = m.radius,
        alpha = barAlpha,
    )
    drawRoundRect(
        brush = brushes.coreBrush,
        topLeft = Offset(m.coreLeft, 0f),
        size = Size(m.coreW, barHeight),
        cornerRadius = CornerRadius(m.coreW / 2f),
        alpha = (0.55f + 0.35f * focus + 0.10f * boost).coerceAtMost(1f),
    )
    if (beadRatio != null && focus > 0.15f && barHeight > m.beadHeight) {
        val beadTop = (barHeight * beadRatio - m.beadHeight / 2f).coerceIn(0f, barHeight - m.beadHeight)
        translate(left = m.barLeft, top = beadTop) {
            scale(scaleX = 1f, scaleY = m.beadHeight, pivot = Offset.Zero) {
                drawRoundRect(
                    brush = brushes.bead,
                    size = Size(m.bar, 1f),
                    cornerRadius = CornerRadius(m.radius.x, m.radius.y / m.beadHeight),
                    alpha = 0.62f * focus,
                )
            }
        }
    }
    if (boost > 0.01f && barHeight > 1f) {
        val auraHeight = m.maxAuraHeight.coerceAtMost(barHeight)
        clipRect(0f, barHeight - auraHeight, m.auraWidth, barHeight) {
            translate(m.barLeft + m.bar / 2f, barHeight - auraHeight * 0.25f) {
                scale((auraHeight * 0.85f).coerceAtLeast(1f), pivot = Offset.Zero) {
                    drawRect(brushes.aura, Offset(-1f, -1f), Size(2f, 2f), alpha = 0.44f * boost)
                }
            }
        }
        val tipHeight = m.maxTipHeight.coerceAtMost(barHeight)
        translate(left = m.barLeft, top = barHeight - tipHeight) {
            scale(scaleX = 1f, scaleY = tipHeight, pivot = Offset.Zero) {
                drawRoundRect(
                    brushes.tip,
                    size = Size(m.bar, 1f),
                    cornerRadius = CornerRadius(m.radius.x, m.radius.y / tipHeight),
                    alpha = 0.96f * boost,
                )
            }
        }
    }
}

/**
 * 旁白动作段落：3B 暮色极光双芯渐变灯带（雾靛蓝 → 珍珠白 → 温润香槟金，两端丝绸渐隐）+
 * 滚动视线追光珠、流式侧光笔锋与首次绘线拂光；纯 GPU `onDrawBehind` 零文字重排。
 */
@Composable
internal fun QuoteNarrationParagraph(
    styled: AnnotatedString,
    baseStyle: TextStyle,
    isBookMode: Boolean,
    streamingTip: Boolean?,
    entrance: Boolean,
    motionEnabled: Boolean,
    inlineContent: Map<String, InlineTextContent>,
) {
    val palette = LocalTheaterPalette.current
    val viewport = LocalReaderViewportBounds.current
    val barWidth = if (isBookMode) 2.dp else 3.1.dp

    val streamBoost = if (motionEnabled && streamingTip != null) {
        animateFloatAsState(if (streamingTip) 1f else 0f, tween(420, easing = FastOutSlowInEasing), label = "quoteStreamBoost")
    } else null
    var revealPending by remember { mutableStateOf(entrance && motionEnabled) }
    val activeReveal = motionEnabled && revealPending
    val barGrow = remember { if (activeReveal) Animatable(0f) else null }
    val sweep = remember { if (activeReveal) Animatable(0f) else null }
    LaunchedEffect(activeReveal) {
        if (!activeReveal) {
            revealPending = false
            return@LaunchedEffect
        }
        val growAnim = barGrow ?: return@LaunchedEffect
        val sweepAnim = sweep ?: return@LaunchedEffect
        launch { growAnim.animateTo(1f, tween(320, easing = FastOutSlowInEasing)) }
        sweepAnim.animateTo(1f, tween(550, easing = FastOutSlowInEasing))
        revealPending = false
    }
    var itemTopPx by remember { mutableFloatStateOf(Float.NaN) }
    var itemHeightPx by remember { mutableFloatStateOf(0f) }
    val positionTrack = if (motionEnabled && viewport != null) {
        Modifier.onGloballyPositioned { coords ->
            if (!coords.isAttached) return@onGloballyPositioned
            itemTopPx = coords.positionInWindow().y
            itemHeightPx = coords.size.height.toFloat()
        }
    } else Modifier

    Text(
        text = styled,
        style = baseStyle,
        inlineContent = inlineContent,
        modifier = Modifier
            .fillMaxWidth()
            .then(positionTrack)
            .drawWithCache {
                val bar = barWidth.toPx()
                val barLeft = if (isBookMode) 0f else 0.5.dp.toPx()
                val coreW = (if (isBookMode) 0.7.dp else 1.dp).toPx()
                val metrics = AuroraBarMetrics(
                    bar = bar,
                    barLeft = barLeft,
                    radius = CornerRadius(bar / 2f),
                    coreW = coreW,
                    coreLeft = barLeft + (bar - coreW) / 2f,
                    maxAuraHeight = 26.dp.toPx(),
                    auraWidth = 12.dp.toPx(),
                    maxTipHeight = 18.dp.toPx(),
                    beadHeight = 20.dp.toPx(),
                )
                val glowWidth = (if (isBookMode) 10.dp else 15.dp).toPx()
                val bandWidth = size.width * 0.48f
                val isDark = palette.isDark
                val cool = if (isDark) TheaterUiColors.auroraBarCool else TheaterUiColors.auroraLightCool
                val pearl = if (isDark) TheaterUiColors.auroraBarPearl else TheaterUiColors.auroraLightMid
                val amber = if (isDark) TheaterUiColors.auroraBarAmber else TheaterUiColors.auroraLightAmber
                val core = if (isDark) TheaterUiColors.auroraBarCore else TheaterUiColors.auroraLightCore
                val washTint = if (isDark) TheaterUiColors.auroraBarWash else TheaterUiColors.auroraLightCool
                val spanY = size.height.coerceAtLeast(1f)
                val brushes = AuroraBarBrushes(
                    barBrush = Brush.verticalGradient(
                        0.00f to cool.copy(alpha = if (isDark) 0.28f else 0.24f),
                        0.22f to cool.copy(alpha = if (isDark) 0.90f else 0.84f),
                        0.54f to pearl.copy(alpha = if (isDark) 0.90f else 0.82f),
                        0.82f to amber.copy(alpha = if (isDark) 0.86f else 0.82f),
                        1.00f to amber.copy(alpha = if (isDark) 0.24f else 0.20f),
                        startY = 0f, endY = spanY,
                    ),
                    coreBrush = Brush.verticalGradient(
                        0.00f to Color.Transparent,
                        0.18f to core.copy(alpha = if (isDark) 0.72f else 0.42f),
                        0.55f to core.copy(alpha = if (isDark) 0.46f else 0.26f),
                        0.84f to amber.copy(alpha = if (isDark) 0.56f else 0.30f),
                        1.00f to Color.Transparent,
                        startY = 0f, endY = spanY,
                    ),
                    wash = Brush.horizontalGradient(
                        0.00f to washTint.copy(alpha = if (isDark) 0.38f else 0.16f),
                        0.28f to palette.quoteCardFill.copy(alpha = if (isDark) 0.56f else 0.34f),
                        0.78f to Color.Transparent, 1.00f to Color.Transparent,
                    ),
                    glow = Brush.horizontalGradient(
                        0f to cool.copy(alpha = if (isDark) 0.88f else 0.48f),
                        0.52f to amber.copy(alpha = if (isDark) 0.38f else 0.20f),
                        1f to Color.Transparent, endX = glowWidth,
                    ),
                    band = Brush.horizontalGradient(
                        0f to Color.Transparent, 0.5f to amber.copy(alpha = 0.92f),
                        1f to Color.Transparent, endX = bandWidth,
                    ),
                    bead = Brush.verticalGradient(
                        0f to Color.Transparent, 0.5f to core.copy(alpha = if (isDark) 0.95f else 0.65f),
                        1f to Color.Transparent, endY = 1f,
                    ),
                    aura = Brush.radialGradient(0f to amber, 1f to Color.Transparent, center = Offset.Zero, radius = 1f),
                    tip = Brush.verticalGradient(0f to Color.Transparent, 1f to palette.dialogue.copy(alpha = 1f), endY = 1f),
                )
                onDrawBehind {
                    val vp = if (motionEnabled && itemTopPx.isFinite() && itemHeightPx > 0f) viewport else null
                    val relTop = if (vp != null) itemTopPx - vp.topPx else 0f
                    val focus = if (vp != null) {
                        ProseMotionLogic.viewportFocusFactor(relTop, relTop + itemHeightPx, vp.heightPx)
                    } else 0f
                    val boost = if (motionEnabled) (streamBoost?.value ?: 0f) else 0f
                    val barHeight = if (activeReveal && barGrow != null) size.height * barGrow.value else size.height
                    if (!isBookMode) {
                        val washAlpha = (ProseMotionLogic.quoteWashAlpha(motionEnabled, focus, boost) * 0.88f).coerceAtMost(0.32f)
                        drawRect(brushes.wash, alpha = washAlpha)
                    }
                    val glowAlpha = (ProseMotionLogic.quoteSideGlowAlpha(motionEnabled, focus, boost) + 0.08f).coerceAtMost(0.42f)
                    if (glowAlpha > 0.005f && barHeight > 0f) {
                        clipRect(bottom = barHeight) {
                            drawRect(brushes.glow, size = Size(glowWidth, size.height), alpha = glowAlpha)
                        }
                    }
                    val sweepBand = if (activeReveal && sweep != null) ProseMotionLogic.sweepLightBand(sweep.value) else null
                    if (sweepBand != null && sweepBand.alpha > 0.005f && sweepBand.end > sweepBand.start && bandWidth > 1f) {
                        clipRect {
                            translate(left = (sweepBand.center - 0.24f) * size.width) {
                                drawRect(brushes.band, size = Size(bandWidth, size.height), alpha = sweepBand.alpha)
                            }
                        }
                    }
                    if (barHeight > 0f) {
                        val baseAlpha = ProseMotionLogic.quoteBarAlpha(isBookMode, motionEnabled, focus, boost)
                        val barAlpha = (baseAlpha * 0.52f + 0.50f).coerceIn(0.68f, 1f)
                        val beadRatio = vp?.let {
                            ProseMotionLogic.focusBeadPosition(relTop, relTop + itemHeightPx, it.heightPx)
                        }
                        drawAuroraBarSpine(brushes, metrics, barHeight, barAlpha, focus, boost, beadRatio)
                    }
                }
            }
            .padding(
                start = if (isBookMode) 11.dp else 14.dp,
                top = if (isBookMode) 0.dp else 3.dp,
                bottom = if (isBookMode) 0.dp else 3.dp,
            ),
    )
}

/** 独段动作（`（动作）`/`*心声*`）：首行基线光学居中短横 + 首次「起手一划」，关闭或播完即静。 */
@Composable
internal fun ActionParagraph(
    styled: AnnotatedString,
    baseStyle: TextStyle,
    isBookMode: Boolean,
    entrance: Boolean,
    motionEnabled: Boolean,
    delayMs: Long,
    inlineContent: Map<String, InlineTextContent>,
) {
    val dashColor = LocalTheaterPalette.current.thought.copy(alpha = 0.52f)
    val dashLength = if (isBookMode) 7.dp else 8.dp
    var playingPending by remember { mutableStateOf(entrance && motionEnabled) }
    val activePlaying = motionEnabled && playingPending
    val dash = remember { if (activePlaying) Animatable(0f) else null }
    val slide = remember { if (activePlaying) Animatable(0f) else null }
    var firstLineBaseline by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(activePlaying) {
        if (!activePlaying) {
            playingPending = false
            return@LaunchedEffect
        }
        val dashAnim = dash ?: return@LaunchedEffect
        val slideAnim = slide ?: return@LaunchedEffect
        if (delayMs > 0L) delay(delayMs)
        launch { dashAnim.animateTo(1f, tween(220, easing = FastOutSlowInEasing)) }
        slideAnim.animateTo(1f, tween(280, easing = FastOutSlowInEasing))
        playingPending = false
    }
    val motion = if (activePlaying && slide != null) Modifier.graphicsLayer {
        translationX = -6.dp.toPx() * (1f - slide.value)
        alpha = 0.6f + 0.4f * slide.value
    } else Modifier
    Text(
        text = styled,
        style = baseStyle,
        inlineContent = inlineContent,
        onTextLayout = { layout -> if (layout.lineCount > 0) firstLineBaseline = layout.getLineBaseline(0) },
        modifier = Modifier
            .drawBehind {
                val h = 1.5.dp.toPx()
                val fontPx = baseStyle.fontSize.toPx()
                val opticalCenter = firstLineBaseline?.let { it - fontPx * 0.36f } ?: (fontPx * 0.65f)
                val top = (opticalCenter - h / 2f).coerceIn(0f, (size.height - h).coerceAtLeast(0f))
                val length = dashLength.toPx() * (if (activePlaying && dash != null) dash.value else 1f)
                if (length > 0f) {
                    drawRoundRect(dashColor, topLeft = Offset(0f, top), size = Size(length, h), cornerRadius = CornerRadius(h / 2f))
                }
            }
            .then(motion)
            .padding(start = if (isBookMode) 10.dp else 12.dp),
    )
}
