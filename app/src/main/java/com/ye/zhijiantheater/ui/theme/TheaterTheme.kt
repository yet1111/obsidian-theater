package com.ye.zhijiantheater.ui.theme

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ye.zhijiantheater.data.model.StoryTimePeriod

typealias BubbleStyle = com.ye.zhijiantheater.data.model.BubbleStyle

@Immutable
data class TheaterPalette(
    val isDark: Boolean,
    val bg: Color,
    val bar: Color,
    val card: Color,
    val elev: Color,
    val barBorder: Color,
    val surface: Color,
    val surfaceGlass: Color,
    val surfaceStrong: Color,
    val ink: Color,
    val inkSecondary: Color,
    val muted: Color,
    val accent: Color,
    val accentSoft: Color,
    val dialogue: Color,
    val narration: Color,
    val hairline: Color,
    val topGlint: Color,
    val heroBubbleFill: Color,
    val heroBubbleBorder: Color,
    val playerBubbleFill: Color,
    val playerBubbleBorder: Color,
    val playerBubbleInk: Color,
    val playerBubbleNarration: Color,
    val playerBubbleMuted: Color,
    val danger: Color,
    val ok: Color,
    val sheetBg: Color,
    val cardFill: Color,
    val cardFillActive: Color,
    val cardBorder: Color,
    val cardBorderActive: Color,
    val searchHighlightBg: Color,
    val warn: Color,
    val hot: Color,
    val bgTop: Color,
    val bgBottom: Color,
    val ambientGlow: Color,
    val thought: Color,
    val quoteCardFill: Color,
    val quoteCardBorder: Color,
    val bookPaperFill: Color,
    val inkOnAccent: Color,
    val toastBg: Color,
    val toastInk: Color,
    val material: TheaterMaterialTones,
) {
    fun scrim(alpha: Float): Color = Color.Black.copy(alpha = alpha.coerceIn(0f, 1f))
    fun backdropVeil(alpha: Float): Color =
        if (isDark) Color.Black.copy(alpha = alpha.coerceIn(0f, 1f))
        else bg.copy(alpha = alpha.coerceIn(0f, 1f))
    fun bgAlpha(alpha: Float): Color = bg.copy(alpha = alpha.coerceIn(0f, 1f))
    val bookBgNoBackdrop get() = bookPaperFill
    val textShadow: Shadow? = if (isDark) Shadow(scrim(0.72f), Offset(0f, 1.5f), 8f) else null
}

private fun Color.opacity(byte: Int): Color = copy(alpha = byte / 255f)

fun buildTheaterPalette(
    bubbleStyle: BubbleStyle,
    hasBg: Boolean,
    nightDim: Boolean,
    storyTimePeriod: StoryTimePeriod = StoryTimePeriod.NEUTRAL,
    atmosphere: TheaterAtmosphere = TheaterAtmosphere.PURE_LIGHT,
): TheaterPalette {
    val tones = atmosphere.tones
    val isDark = atmosphere.isDark
    val bg = atmosphere.swatchBg
    fun soften(c: Color, f: Float): Color = if (nightDim) lerp(c, bg, f) else c

    val heroFill = if (isDark) {
        when (bubbleStyle) {
            BubbleStyle.CRYSTAL -> when {
                hasBg && nightDim -> Color(0xFF0E1118).opacity(158)
                hasBg -> Color(0xFF0E1118).opacity(138)
                else -> tones.card.opacity(246)
            }
            BubbleStyle.FROSTED -> when {
                hasBg && nightDim -> Color(0xFF10131C).opacity(160)
                hasBg -> Color(0xFF10131C).opacity(140)
                else -> tones.card.opacity(252)
            }
            BubbleStyle.SOLID -> tones.card
        }
    } else {
        val warm = atmosphere == TheaterAtmosphere.WARM_PAPER
        when (bubbleStyle) {
            BubbleStyle.CRYSTAL -> if (hasBg) tones.card.opacity(if (warm) 114 else 110) else tones.card
            BubbleStyle.FROSTED -> if (hasBg) tones.card.opacity(if (warm) 128 else 124) else tones.card
            BubbleStyle.SOLID -> tones.card
        }
    }

    val heroBorder = if (isDark) {
        when (bubbleStyle) {
            BubbleStyle.CRYSTAL -> tones.borderBase.opacity(72)
            BubbleStyle.FROSTED -> tones.borderBase.opacity(68)
            BubbleStyle.SOLID -> tones.borderBase.opacity(22)
        }
    } else {
        when (bubbleStyle) {
            BubbleStyle.CRYSTAL -> tones.borderBase.opacity(34)
            BubbleStyle.FROSTED -> tones.borderBase.opacity(32)
            BubbleStyle.SOLID -> tones.borderBase.opacity(18)
        }
    }

    val glintBase = if (isDark) tones.glintBase.opacity(26) else tones.glintBase.opacity(110)
    val periodTintTarget: Color? = when (storyTimePeriod) {
        StoryTimePeriod.MORNING -> Color(0xFFDCEBFF)
        StoryTimePeriod.AFTERNOON -> Color(0xFFFFF2D6)
        StoryTimePeriod.DUSK -> Color(0xFFFFBC80)
        StoryTimePeriod.NIGHT -> Color(0xFF9EB4E6)
        StoryTimePeriod.NEUTRAL -> null
    }
    val tintedGlintBase = if (periodTintTarget != null) {
        lerp(tones.glintBase, periodTintTarget, 0.42f).copy(alpha = glintBase.alpha)
    } else {
        glintBase
    }
    val glint = if (nightDim) tintedGlintBase.copy(alpha = tintedGlintBase.alpha * 0.45f) else tintedGlintBase
    val hairlineBase = if (isDark) tones.borderBase.copy(alpha = 0.11f) else tones.borderBase.copy(alpha = 0.12f)
    val tintedBorder = if (periodTintTarget != null) {
        lerp(tones.borderBase, periodTintTarget, 0.25f).copy(alpha = heroBorder.alpha)
    } else {
        heroBorder
    }

    val accent = soften(atmosphere.swatchAccent, 0.08f)
    val cardFill = if (isDark) {
        if (hasBg) tones.card.opacity(214) else tones.card
    } else {
        if (hasBg) tones.card.opacity(235) else tones.card
    }
    val playerFill = if (hasBg && bubbleStyle != BubbleStyle.SOLID) tones.playerFillWithBg else tones.playerFillNoBg
    val bookPaper = if (isDark) {
        if (hasBg) tones.surface.opacity(214) else tones.surface.opacity(180)
    } else {
        tones.card.opacity(244)
    }

    return TheaterPalette(
        isDark = isDark,
        bg = bg,
        bar = soften(tones.bar, 0.08f),
        card = soften(tones.card, 0.08f),
        elev = soften(tones.elev, 0.08f),
        barBorder = tones.borderBase.copy(alpha = if (nightDim) 0.08f else 0.11f),
        bgTop = tones.bgTop,
        bgBottom = tones.bgBottom,
        ambientGlow = tones.ambientGlow,
        thought = soften(tones.thought, 0.06f),
        quoteCardFill = if (isDark) tones.card.copy(alpha = 0.88f) else tones.elev.copy(alpha = 0.72f),
        quoteCardBorder = accent.copy(alpha = if (isDark) 0.36f else 0.28f),
        bookPaperFill = bookPaper,
        inkOnAccent = tones.inkOnAccent,
        toastBg = tones.toastBg,
        toastInk = Color(0xFFF5F5F7),
        material = atmosphere.materialTones(tones, accent),
        surface = tones.surface,
        surfaceGlass = heroFill,
        surfaceStrong = tones.strong.opacity(245),
        ink = soften(tones.ink, 0.08f),
        inkSecondary = soften(tones.secondary, 0.06f),
        muted = soften(tones.muted, 0.05f),
        accent = accent,
        accentSoft = accent.copy(alpha = if (isDark) 0.14f else 0.09f),
        dialogue = soften(atmosphere.swatchDialogue, 0.08f),
        narration = soften(tones.narration, 0.08f),
        hairline = hairlineBase,
        topGlint = glint,
        heroBubbleFill = heroFill,
        heroBubbleBorder = tintedBorder,
        playerBubbleFill = soften(playerFill, 0.04f),
        playerBubbleBorder = tones.playerEdge.copy(alpha = if (isDark) 0.16f else 0.10f),
        playerBubbleInk = tones.playerInk,
        playerBubbleNarration = tones.playerNarration,
        playerBubbleMuted = tones.playerMuted,
        danger = soften(tones.danger, 0.06f),
        ok = soften(tones.ok, 0.06f),
        sheetBg = tones.sheetBg,
        cardFill = cardFill,
        cardFillActive = accent.copy(alpha = if (isDark) 0.16f else 0.08f),
        cardBorder = tones.borderBase.copy(alpha = if (isDark) 0.10f else 0.08f),
        cardBorderActive = accent.copy(alpha = if (isDark) 0.45f else 0.38f),
        searchHighlightBg = tones.searchHighlight,
        warn = soften(tones.warn, 0.06f),
        hot = soften(tones.hot, 0.06f),
    )
}

@Composable
fun rememberTheaterPalette(
    bubbleStyle: BubbleStyle,
    hasBg: Boolean,
    nightDim: Boolean,
    storyTimePeriod: StoryTimePeriod = StoryTimePeriod.NEUTRAL,
    atmosphere: TheaterAtmosphere = TheaterAtmosphere.PURE_LIGHT,
): TheaterPalette = remember(bubbleStyle, hasBg, nightDim, storyTimePeriod, atmosphere) {
    buildTheaterPalette(bubbleStyle, hasBg, nightDim, storyTimePeriod, atmosphere)
}

val LocalTheaterPalette = staticCompositionLocalOf {
    buildTheaterPalette(BubbleStyle.CRYSTAL, hasBg = false, nightDim = false)
}

val LocalBubbleStyle = staticCompositionLocalOf { BubbleStyle.CRYSTAL }

/**
 * 极简内容层表面原语：去除高光泛雾层，仅保留干净裁切、纯面底色与极克制细边（borderWidth = 0.dp 时纯面无框）。
 */
fun Modifier.theaterOpticalGlass(
    shape: Shape,
    fill: Color,
    borderColor: Color,
    @Suppress("UNUSED_PARAMETER") topGlint: Color,
    @Suppress("UNUSED_PARAMETER") glintInset: Dp = 18.dp,
    borderWidth: Dp = 0.dp,
): Modifier {
    val base = this
        .clip(shape)
        .background(fill, shape)
    return if (borderWidth > 0.dp && borderColor.alpha > 0.001f) {
        base.border(borderWidth, borderColor, shape)
    } else {
        base
    }
}

/** 统一丝滑压感缩放：配合 graphicsLayer { scaleX = s.value; scaleY = s.value } 使用。 */
@Composable
fun rememberTheaterPressScale(
    interactionSource: InteractionSource,
    pressedScale: Float = 0.975f,
): State<Float> {
    val pressed by interactionSource.collectIsPressedAsState()
    return animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 520f),
        label = "theaterPressScale",
    )
}

@Composable
fun ZhijianTheaterTheme(
    bubbleStyle: BubbleStyle = BubbleStyle.CRYSTAL,
    hasBg: Boolean = false,
    nightDim: Boolean = false,
    storyTimePeriod: StoryTimePeriod = StoryTimePeriod.NEUTRAL,
    atmosphere: TheaterAtmosphere = TheaterAtmosphere.PURE_LIGHT,
    themedContent: @Composable () -> Unit,
): Unit = ZhijianTheaterTheme(bubbleStyle, hasBg, nightDim, storyTimePeriod, themedContent, atmosphere)

@Composable
fun ZhijianTheaterTheme(
    bubbleStyle: BubbleStyle = BubbleStyle.CRYSTAL,
    hasBg: Boolean = false,
    nightDim: Boolean = false,
    storyTimePeriod: StoryTimePeriod = StoryTimePeriod.NEUTRAL,
    content: @Composable () -> Unit,
    atmosphere: TheaterAtmosphere = TheaterAtmosphere.PURE_LIGHT,
) {
    val palette = rememberTheaterPalette(bubbleStyle, hasBg, nightDim, storyTimePeriod, atmosphere)
    val scheme = remember(palette) { theaterColorScheme(palette) }
    CompositionLocalProvider(
        LocalTheaterPalette provides palette,
        LocalBubbleStyle provides bubbleStyle,
    ) {
        MaterialTheme(
            colorScheme = scheme,
            typography = TheaterTypography,
            shapes = TheaterShapes,
        ) {
            CompositionLocalProvider(LocalContentColor provides palette.ink, content = content)
        }
    }
}

internal fun theaterColorScheme(palette: TheaterPalette) = if (palette.isDark) {
    darkColorScheme(
        primary = palette.accent,
        onPrimary = palette.inkOnAccent,
        primaryContainer = palette.material.primaryContainer,
        onPrimaryContainer = palette.ink,
        secondary = palette.dialogue,
        onSecondary = palette.inkOnAccent,
        tertiary = palette.ok,
        onTertiary = palette.material.onTertiary,
        secondaryContainer = palette.material.secondaryContainer,
        onSecondaryContainer = palette.ink,
        tertiaryContainer = palette.material.tertiaryContainer,
        onTertiaryContainer = palette.ok,
        surfaceContainerLowest = palette.bg,
        surfaceContainerLow = palette.surface,
        surfaceContainer = palette.material.surfaceContainer,
        surfaceContainerHigh = palette.material.surfaceContainerHigh,
        surfaceContainerHighest = palette.material.surfaceContainerHighest,
        surfaceTint = palette.accent,
        inverseSurface = palette.ink,
        inverseOnSurface = palette.bg,
        inversePrimary = palette.material.inversePrimary,
        background = palette.bg,
        onBackground = palette.ink,
        surface = palette.surface,
        surfaceBright = palette.material.surfaceBright,
        surfaceDim = palette.material.surfaceDim,
        onSurface = palette.ink,
        surfaceVariant = palette.material.surfaceContainer,
        onSurfaceVariant = palette.inkSecondary,
        outline = palette.cardBorder,
        outlineVariant = palette.hairline,
        error = palette.danger,
        onError = palette.material.onError,
        errorContainer = palette.material.errorContainer,
        onErrorContainer = palette.material.onErrorContainer,
        scrim = palette.scrim(0.60f),
    )
} else {
    lightColorScheme(
        primary = palette.accent,
        onPrimary = palette.inkOnAccent,
        primaryContainer = palette.material.primaryContainer,
        onPrimaryContainer = palette.ink,
        secondary = palette.dialogue,
        onSecondary = palette.inkOnAccent,
        tertiary = palette.ok,
        onTertiary = palette.material.onTertiary,
        secondaryContainer = palette.material.secondaryContainer,
        onSecondaryContainer = palette.ink,
        tertiaryContainer = palette.material.tertiaryContainer,
        onTertiaryContainer = palette.ok,
        surfaceContainerLowest = palette.bg,
        surfaceContainerLow = palette.surface,
        surfaceContainer = palette.material.surfaceContainer,
        surfaceContainerHigh = palette.material.surfaceContainerHigh,
        surfaceContainerHighest = palette.material.surfaceContainerHighest,
        surfaceTint = palette.accent,
        inverseSurface = palette.ink,
        inverseOnSurface = palette.card,
        inversePrimary = palette.material.inversePrimary,
        background = palette.bg,
        onBackground = palette.ink,
        surface = palette.surface,
        surfaceBright = palette.material.surfaceBright,
        surfaceDim = palette.material.surfaceDim,
        onSurface = palette.ink,
        surfaceVariant = palette.material.surfaceContainer,
        onSurfaceVariant = palette.inkSecondary,
        outline = palette.cardBorder,
        outlineVariant = palette.hairline,
        error = palette.danger,
        onError = palette.material.onError,
        errorContainer = palette.material.errorContainer,
        onErrorContainer = palette.material.onErrorContainer,
        scrim = palette.scrim(0.36f),
    )
}
