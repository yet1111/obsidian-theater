package com.ye.zhijiantheater

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.ye.zhijiantheater.ui.components.BackdropVeilLogic
import com.ye.zhijiantheater.ui.screens.reader.ReaderProgressLogic
import com.ye.zhijiantheater.ui.theme.BubbleStyle
import com.ye.zhijiantheater.ui.theme.TheaterAtmosphere
import com.ye.zhijiantheater.ui.theme.buildTheaterPalette
import com.ye.zhijiantheater.data.model.MessageVariant
import com.ye.zhijiantheater.data.model.StreamingLiveState
import com.ye.zhijiantheater.data.model.TheaterMessage
import com.ye.zhijiantheater.ui.screens.reader.ReaderLiquidPolarityLogic
import com.ye.zhijiantheater.ui.screens.reader.ReaderRewriteLogic
import com.ye.zhijiantheater.ui.screens.reader.RewriteUndoSnapshot
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class ReaderStage3BehaviorTest {
    @Test fun veilMaintainsOrderedStopsAcrossSliderRangeAndInvalidInputs() {
        val opacities = (0..100).map { it / 100f } + listOf(-3f, 4f, Float.NaN, Float.POSITIVE_INFINITY)
        for (opacity in opacities) for (night in listOf(false, true)) {
            val stops = BackdropVeilLogic.computeStops(opacity, night)
            assertTrue("top=${stops.top}", stops.top in 0.14f..0.52f)
            assertTrue("body=${stops.body}", stops.body in 0.24f..0.80f)
            assertTrue("bottom=${stops.bottom}", stops.bottom in 0.42f..0.86f)
            assertTrue(stops.top < stops.body && stops.body < stops.bottom)
        }
        val low = BackdropVeilLogic.computeStops(BackdropVeilLogic.MIN_OPACITY, false)
        val mid = BackdropVeilLogic.computeStops(BackdropVeilLogic.DEFAULT_OPACITY, false)
        val high = BackdropVeilLogic.computeStops(BackdropVeilLogic.MAX_OPACITY, false)
        assertTrue(BackdropVeilLogic.computeStops(BackdropVeilLogic.DEFAULT_OPACITY, true).body > mid.body)
        assertTrue(high.body < mid.body && mid.body < low.body)
        assertTrue("slider must provide noticeable clarity span", low.body - high.body >= 0.35f)
        val lowNight = BackdropVeilLogic.computeStops(BackdropVeilLogic.MIN_OPACITY, true)
        val highNight = BackdropVeilLogic.computeStops(BackdropVeilLogic.MAX_OPACITY, true)
        assertTrue("night dim must remain responsive to clarity slider", lowNight.body - highNight.body >= 0.30f)
    }

    @Test fun crystalBubbleKeepsTextContrastOverDefaultBackdropVeil() {
        val brightSky = Color(0xFFC0D8EE)
        for (userAtmosphere in TheaterAtmosphere.entries) for (night in listOf(false, true)) {
            for (style in listOf(BubbleStyle.CRYSTAL, BubbleStyle.FROSTED)) {
                for ((sampleLum, sampleBg) in listOf(0.20f to Color.White, 0.72f to brightSky)) {
                    val stage = ReaderLiquidPolarityLogic.resolveStageAtmosphere(
                        userAtmosphere, hasBg = true, style, sampleLum,
                    )
                    val palette = buildTheaterPalette(style, true, night, atmosphere = stage)
                    val baseBody = BackdropVeilLogic.computeStops(BackdropVeilLogic.DEFAULT_OPACITY, night).body
                    val veil = palette.backdropVeil(if (palette.isDark) baseBody * 0.48f else baseBody * 0.26f)
                    val surface = palette.heroBubbleFill.compositeOver(veil.compositeOver(sampleBg))
                    val bgLum = surface.luminance()
                    for (ink in listOf(palette.ink, palette.narration, palette.dialogue)) {
                        val fgLum = ink.compositeOver(surface).luminance()
                        val ratio = (maxOf(fgLum, bgLum) + 0.05f) / (minOf(fgLum, bgLum) + 0.05f)
                        assertTrue("$style $userAtmosphere->$stage night=$night lum=$sampleLum contrast=$ratio", ratio >= 4.5f)
                    }
                }
            }
            val solid = buildTheaterPalette(BubbleStyle.SOLID, true, night, atmosphere = userAtmosphere)
            val solidBg = solid.heroBubbleFill.compositeOver(if (solid.isDark) Color.White else Color.Black)
            for (ink in listOf(solid.ink, solid.narration, solid.dialogue)) {
                val ratio = (maxOf(ink.luminance(), solidBg.luminance()) + 0.05f) /
                    (minOf(ink.luminance(), solidBg.luminance()) + 0.05f)
                assertTrue("SOLID $userAtmosphere night=$night contrast=$ratio", ratio >= 7.0f)
            }
        }
    }

    @Test fun undoSelectsTheSavedVariantEvenIfTwoVersionsShareText() {
        val undo = RewriteUndoSnapshot("row", "original", "旧稿", 5000)
        val variants = listOf(MessageVariant("other", text = "旧稿"), MessageVariant("original", text = "旧稿"))
        val row = TheaterMessage(id = "row", variants = variants)
        assertEquals("original", ReaderRewriteLogic.previousVariant(row, undo))
        assertEquals("other", ReaderRewriteLogic.previousVariant(row, undo.copy(previousVariantId = "")))
        assertNull(ReaderRewriteLogic.previousVariant(row.copy(id = "different"), undo))
        assertNull(ReaderRewriteLogic.previousVariant(row.copy(variants = emptyList()), undo))
    }

    @Test fun undoWaitsForTheTargetThenForSettlementAfterTheTerminalFrame() = runTest {
        val undo = RewriteUndoSnapshot("row", "before", "旧稿", 5000)
        val preparing = StreamingLiveState(active = true, projectId = "book", sessionId = "chapter")
        val target = preparing.copy(targetMsgId = "row", mode = "swipe")
        val stream = MutableStateFlow(preparing)
        var stops = 0
        val restore = async(start = CoroutineStart.UNDISPATCHED) {
            ReaderRewriteLogic.awaitSettlement(stream, "book", "chapter", undo) { stops++ }
        }
        assertEquals(0, stops)
        stream.value = target
        yield()
        assertEquals(1, stops)
        stream.value = target.copy(active = false)
        yield()
        assertFalse(restore.isCompleted)
        stream.value = StreamingLiveState()
        restore.await()
        assertEquals(1, stops)
    }

    @Test fun undoNeverStopsAnUnrelatedGeneration() = runTest {
        val undo = RewriteUndoSnapshot("row", "before", "旧稿", 5000)
        val target = StreamingLiveState(active = true, projectId = "book", sessionId = "chapter", targetMsgId = "row", mode = "swipe")
        val others = listOf(target.copy(projectId = "other"), target.copy(sessionId = "other"), target.copy(targetMsgId = "other"),
            target.copy(mode = "normal"), StreamingLiveState())
        for (other in others) {
            ReaderRewriteLogic.awaitSettlement(MutableStateFlow(other), "book", "chapter", undo) { fail("Stopped unrelated generation") }
        }
        val scoped = undo.copy(requestId = "req-1")
        val superseded = ReaderRewriteLogic.awaitSettlement(MutableStateFlow(target), "book", "chapter", scoped, { "req-2" }) {
            fail("Stopped newer rewrite with different requestId")
        }
        assertFalse(superseded)
    }

    @Test fun progressTargetsMessageRowsAndSkipsBanners() {
        val rows = listOf(2, 5, 6, 10, 12)
        for ((ordinal, row) in rows.withIndex()) {
            assertEquals(ordinal, ReaderProgressLogic.visibleOrdinal(rows, row))
            val fraction = ReaderProgressLogic.fraction(ordinal, rows.size)
            assertEquals(row, rows[ReaderProgressLogic.ordinal(fraction, rows.size)])
        }
        assertEquals(0, ReaderProgressLogic.visibleOrdinal(rows, 0))
        assertEquals(2, ReaderProgressLogic.visibleOrdinal(rows, 9))
        assertEquals(4, ReaderProgressLogic.visibleOrdinal(rows, 99))
        assertEquals(0, ReaderProgressLogic.ordinal(-1f, rows.size))
        assertEquals(4, ReaderProgressLogic.ordinal(3f, rows.size))
        assertEquals(0, ReaderProgressLogic.ordinal(Float.NaN, rows.size))
        assertEquals(-1, ReaderProgressLogic.ordinal(0.6f, 0))
        assertEquals(-1, ReaderProgressLogic.visibleOrdinal(emptyList(), 0))
        assertEquals(0, ReaderProgressLogic.ordinal(1f, 1))
        assertEquals(0f, ReaderProgressLogic.fraction(0, 1), 0f)
    }
}
