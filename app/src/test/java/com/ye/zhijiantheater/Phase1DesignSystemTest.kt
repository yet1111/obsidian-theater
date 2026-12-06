package com.ye.zhijiantheater

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontStyle
import com.ye.zhijiantheater.ui.components.BackdropVeilLogic
import com.ye.zhijiantheater.ui.theme.BubbleStyle
import com.ye.zhijiantheater.ui.theme.TheaterAtmosphere
import com.ye.zhijiantheater.ui.theme.TheaterTypography
import com.ye.zhijiantheater.ui.theme.buildTheaterPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase1DesignSystemTest {
    private fun contrast(fg: Color, bg: Color): Float {
        val l1 = fg.compositeOver(bg).luminance()
        val l2 = bg.luminance()
        return (maxOf(l1, l2) + 0.05f) / (minOf(l1, l2) + 0.05f)
    }

    @Test
    fun adaptiveBackdropAndBookPaperKeepExtremeScenesLegibleAcrossAllThreeThemes() {
        val snowBright = Color(0xFFE8E6E0)
        val nightBlack = Color(0xFF0A0A0C)
        val snowLum = snowBright.luminance()
        val stops = BackdropVeilLogic.computeAdaptiveStops(
            opacity = BackdropVeilLogic.MAX_OPACITY,
            nightDim = false,
            backdropLuminance = snowLum,
        )
        val paperAlpha = BackdropVeilLogic.bookPaperAlpha(
            opacity = BackdropVeilLogic.MAX_OPACITY,
            nightDim = false,
            backdropLuminance = snowLum,
        )
        assertTrue("Bright backdrop should raise body veil >= 0.55f (got ${stops.body})", stops.body >= 0.55f)
        for (atmosphere in TheaterAtmosphere.entries) {
            val palette = buildTheaterPalette(BubbleStyle.CRYSTAL, hasBg = true, nightDim = false, atmosphere = atmosphere)
            val extremeBackdrop = if (palette.isDark) snowBright else nightBlack
            val veilAlpha = if (palette.isDark) stops.body else stops.body * 0.22f
            val veiledBackdrop = palette.backdropVeil(veilAlpha).compositeOver(extremeBackdrop)
            val effectivePaperAlpha = if (palette.isDark) paperAlpha else 0.90f
            val bookSurface = palette.bookPaperFill.copy(alpha = effectivePaperAlpha).compositeOver(veiledBackdrop)
            val inkRatio = contrast(palette.ink, bookSurface)
            val dialogueRatio = contrast(palette.dialogue, bookSurface)
            val narrationRatio = contrast(palette.narration, bookSurface)
            assertTrue("$atmosphere inkRatio=$inkRatio", inkRatio >= 6.5f)
            assertTrue("$atmosphere dialogueRatio=$dialogueRatio", dialogueRatio >= 4.5f)
            assertTrue("$atmosphere narrationRatio=$narrationRatio", narrationRatio >= 4.5f)
        }
    }

    @Test
    fun darkBackdropKeepsOriginalVeilClarityCurveUnchanged() {
        val base = BackdropVeilLogic.computeStops(0.65f, nightDim = false)
        val darkAdaptive = BackdropVeilLogic.computeAdaptiveStops(0.65f, nightDim = false, backdropLuminance = 0.12f)
        assertEquals(base, darkAdaptive)
    }

    @Test
    fun theaterTypographyHonorsAppleMinimumSizeAndNoChineseItalic() {
        val styles = listOf(
            TheaterTypography.displaySmall,
            TheaterTypography.headlineMedium,
            TheaterTypography.headlineSmall,
            TheaterTypography.titleLarge,
            TheaterTypography.titleMedium,
            TheaterTypography.titleSmall,
            TheaterTypography.bodyLarge,
            TheaterTypography.bodyMedium,
            TheaterTypography.bodySmall,
            TheaterTypography.labelLarge,
            TheaterTypography.labelMedium,
            TheaterTypography.labelSmall,
        )
        for (style in styles) {
            assertTrue("Font size below 11sp: ${style.fontSize}", style.fontSize.value >= 11f)
            assertEquals(FontStyle.Normal, style.fontStyle)
        }
        assertEquals(34f, TheaterTypography.displaySmall.fontSize.value, 0f)
        assertEquals(11f, TheaterTypography.labelSmall.fontSize.value, 0f)
    }
}
