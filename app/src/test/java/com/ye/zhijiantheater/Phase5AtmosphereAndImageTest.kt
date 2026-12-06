package com.ye.zhijiantheater

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.ye.zhijiantheater.data.model.StoryTimePeriod
import com.ye.zhijiantheater.ui.components.DisplayImageQualityLogic
import com.ye.zhijiantheater.ui.components.TargetPixelSize
import com.ye.zhijiantheater.ui.components.buildStyledParagraph
import com.ye.zhijiantheater.ui.components.parseTheaterParagraphs
import com.ye.zhijiantheater.ui.theme.BubbleStyle
import com.ye.zhijiantheater.ui.theme.TheaterAtmosphere
import com.ye.zhijiantheater.ui.theme.buildTheaterPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase5AtmosphereAndImageTest {
    @Test
    fun storedIdsAreStableAndLegacyDarkPreferencesMigrateGracefully() {
        assertEquals(listOf("light", "paper", "dark"), TheaterAtmosphere.entries.map { it.id })
        for (atmosphere in TheaterAtmosphere.entries) {
            assertEquals(atmosphere, TheaterAtmosphere.fromId(atmosphere.id))
            assertEquals(atmosphere, TheaterAtmosphere.fromId("  ${atmosphere.id.uppercase()} "))
        }
        for (legacy in listOf("amber", "indigo", "jade", "frost", "crimson")) {
            assertEquals(TheaterAtmosphere.PURE_DARK, TheaterAtmosphere.fromId(legacy))
        }
        for (invalid in listOf(null, "", " ", "unknown")) {
            assertEquals(TheaterAtmosphere.PURE_LIGHT, TheaterAtmosphere.fromId(invalid))
        }
    }

    @Test
    fun allSixtyReadingSurfacesMeetTheirTextContrastThresholds() {
        for (atmosphere in TheaterAtmosphere.entries) {
            for (style in BubbleStyle.entries) {
                for (backdrop in listOf(false, true)) for (night in listOf(false, true)) {
                    val palette = buildTheaterPalette(style, backdrop, night, atmosphere = atmosphere)
                    val surface = palette.heroBubbleFill.compositeOver(palette.bg)
                    for ((ink, minimum) in listOf(palette.ink to 7.0f, palette.dialogue to 7.0f,
                        palette.narration to 7.0f, palette.thought to 4.5f)) {
                        val a = ink.compositeOver(surface).luminance()
                        val b = surface.luminance()
                        val ratio = (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)
                        assertTrue("$atmosphere $style backdrop=$backdrop night=$night ink=$ink ratio=$ratio", ratio >= minimum)
                    }
                    val playerSurface = palette.playerBubbleFill.compositeOver(palette.bg)
                    for ((ink, minimum) in listOf(palette.playerBubbleInk to 7.0f, palette.playerBubbleNarration to 4.5f,
                        palette.playerBubbleMuted to 3.8f)) {
                        val a = ink.compositeOver(playerSurface).luminance()
                        val b = playerSurface.luminance()
                        val ratio = (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)
                        assertTrue("player $atmosphere $style backdrop=$backdrop night=$night ratio=$ratio", ratio >= minimum)
                    }
                }
            }
        }
    }

    @Test
    fun atmospheresHaveDistinctSurfacesAndPreserveMonochromeMinimalism() {
        val palettes = TheaterAtmosphere.entries.map { buildTheaterPalette(BubbleStyle.CRYSTAL, false, false, atmosphere = it) }
        assertEquals(3, palettes.distinctBy { it.bg }.size)
        assertEquals(3, palettes.distinctBy { it.accent }.size)
        assertEquals(3, palettes.distinctBy { it.dialogue }.size)
        val classic = buildTheaterPalette(BubbleStyle.CRYSTAL, false, false)
        assertEquals(classic, palettes.first())
        assertEquals(Color(0xFFF2F2F7), classic.bg)
        assertEquals(Color(0xFF1C1C1E), classic.accent)
        assertEquals(Color(0xFF0A0A0C), classic.dialogue)
        for ((index, palette) in palettes.withIndex()) {
            assertEquals(palette.bookPaperFill, palette.bookBgNoBackdrop)
            assertEquals(palette.bg, palette.bgAlpha(2f))
            assertEquals(0f, palette.bgAlpha(-1f).alpha, 0f)
            val dusk = buildTheaterPalette(BubbleStyle.CRYSTAL, false, false, StoryTimePeriod.DUSK, TheaterAtmosphere.entries[index])
            assertNotEquals(palette.topGlint, dusk.topGlint)
            assertEquals(palette.dialogue, dusk.dialogue)
        }
    }

    @Test
    fun realProseUsesTheActionAndDialogueTokens() {
        val palette = buildTheaterPalette(BubbleStyle.CRYSTAL, false, false, atmosphere = TheaterAtmosphere.WARM_PAPER)
        val text = "甲（乙）“丙”"
        val styled = buildStyledParagraph(parseTheaterParagraphs(text).single(), palette, true, false)
        fun inkAt(index: Int) = styled.spanStyles.first { index >= it.start && index < it.end }.item.color
        assertEquals(palette.narration, inkAt(0))
        assertEquals(palette.thought, inkAt(2))
        assertEquals(palette.dialogue, inkAt(5))
    }

    @Test
    fun backdropKeepsNativeWidthAndCapsEachRequestedEdge() {
        for (cover in listOf(false, true)) {
            fun size(w: Int, h: Int) = DisplayImageQualityLogic.backdropDecodeSize(w, h, cover)
            assertEquals(TargetPixelSize(1080, 2400), size(1080, 2400))
            assertEquals(TargetPixelSize(1440, 3200), size(1440, 3200))
            assertEquals(TargetPixelSize(3200, 1440), size(3200, 1440))
            assertEquals(TargetPixelSize(3200, 1800), size(3840, 2160))
            assertEquals(TargetPixelSize(3200, 3200), size(Int.MAX_VALUE, Int.MAX_VALUE))
            assertEquals(TargetPixelSize(1440, 2560), size(-1, 2400))
            assertEquals(TargetPixelSize(1440, 2560), size(1440, 0))
        }
    }

    @Test
    fun zoomAndShelfHaveIndependentBudgets() {
        val logic = DisplayImageQualityLogic
        assertEquals(TargetPixelSize(1620, 3600), logic.lightboxDecodeSize(1080, 2400))
        assertEquals(TargetPixelSize(1620, 3600), logic.lightboxDecodeSize(1440, 3200))
        assertEquals(TargetPixelSize(3600, 2025), logic.lightboxDecodeSize(3840, 2160))
        assertEquals(TargetPixelSize(3600, 3600), logic.lightboxDecodeSize(Int.MAX_VALUE, Int.MAX_VALUE))
        assertEquals(TargetPixelSize(1440, 2560), logic.lightboxDecodeSize(0, 3200))
        assertEquals(TargetPixelSize(1440, 2560), logic.lightboxDecodeSize(1080, -1))
        assertEquals(TargetPixelSize(1080, 608), logic.shelfCoverDecodeSize(1080))
        assertEquals(TargetPixelSize(1440, 810), logic.shelfCoverDecodeSize(1440))
        assertEquals(TargetPixelSize(2160, 1215), logic.shelfCoverDecodeSize(Int.MAX_VALUE))
        assertEquals(TargetPixelSize(1440, 810), logic.shelfCoverDecodeSize(-1))
        assertEquals(TargetPixelSize(1440, 810), logic.shelfCoverDecodeSize(0))
        assertEquals(TargetPixelSize(1, 1), logic.shelfCoverDecodeSize(1))
    }
}
