package com.ye.zhijiantheater

import androidx.compose.ui.unit.dp
import com.ye.zhijiantheater.ui.screens.reader.ReaderEdgeFadeLogic
import com.ye.zhijiantheater.ui.screens.reader.ReaderScrollLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderViewportEdgeAndNavTest {
    @Test
    fun visibleBarAndDockLeaveBothEndsOfTheListInTheOpaqueRegion() {
        val top = ReaderEdgeFadeLogic.topEdge(topVisible = true, statusBarTop = 24.dp, measuredTop = 80.dp)
        val dock = 72f
        val height = 512f
        val stops = requireNotNull(ReaderEdgeFadeLogic.stops(height, top.clear.value, top.fadeBand.value, dock, 18f))

        assertEquals(ReaderEdgeFadeLogic.Stops(74f / height, 92f / height, 422f / height, 440f / height), stops)
        val positions = listOf(0f, stops.topFadeStart, stops.topFadeEnd, stops.bottomFadeStart, stops.bottomFadeEnd, 1f)
        assertTrue(positions.zipWithNext().all { (left, right) -> left < right })
        assertEquals(92.dp, top.listPadding)
        assertTrue(top.listPadding.value / height >= stops.topFadeEnd)
        assertTrue((height - dock - 24f - 10f) / height < stops.bottomFadeStart)
    }

    @Test
    fun immersiveModeClearsOnlyTheStatusBarEvenWithAPreviousBarMeasurement() {
        val top = ReaderEdgeFadeLogic.topEdge(topVisible = false, statusBarTop = 24.dp, measuredTop = 80.dp)
        val stops = requireNotNull(ReaderEdgeFadeLogic.stops(256f, top.clear.value, top.fadeBand.value, 64f, 18f))
        assertEquals(24f / 256f, stops.topFadeStart, 0f)
        assertEquals(36f / 256f, stops.topFadeEnd, 0f)
        assertTrue(top.listPadding.value / 256f >= stops.topFadeEnd)
    }

    @Test
    fun keyboardLiftMovesOnlyTheBottomFadeByTheSameNumberOfPixels() {
        fun stops(lift: Float) = requireNotNull(ReaderEdgeFadeLogic.stops(512f, 24f, 12f, 64f + lift, 18f))
        val before = stops(0f)
        val during = stops(128f)
        assertEquals(before.topFadeStart, during.topFadeStart, 0f)
        assertEquals(before.topFadeEnd, during.topFadeEnd, 0f)
        assertEquals(128f / 512f, before.bottomFadeStart - during.bottomFadeStart, 0f)
        assertEquals(128f / 512f, before.bottomFadeEnd - during.bottomFadeEnd, 0f)
    }

    @Test
    fun emptyOverlappingOrJustTouchingBandsLeaveTheViewportUnmasked() {
        for (height in listOf(0f, 1f, 117f, 118f)) {
            assertNull(ReaderEdgeFadeLogic.stops(height, 24f, 12f, 64f, 18f))
        }
        val stops = requireNotNull(ReaderEdgeFadeLogic.stops(119f, 24f, 12f, 64f, 18f))
        assertTrue(stops.topFadeEnd < stops.bottomFadeStart)
    }

    private fun showButton(distance: Int, detachedStream: Boolean = false, canScrollForward: Boolean = true) =
        ReaderScrollLogic.shouldShowScrollBottomButton(canScrollForward, distance, 140, detachedStream, 48)

    @Test
    fun bottomOverridesDistanceAndIdleOrAttachedStreamingUsesTheHigherThreshold() {
        assertFalse(showButton(0, canScrollForward = false))
        assertFalse(showButton(Int.MAX_VALUE, detachedStream = true, canScrollForward = false))
        assertFalse(showButton(0))
        assertFalse(showButton(48))
        assertFalse(showButton(139))
        assertTrue(showButton(140))
        assertTrue(showButton(Int.MAX_VALUE))
    }

    @Test
    fun detachedStreamingUsesTheLowerThresholdInclusively() {
        assertFalse(showButton(47, detachedStream = true))
        assertTrue(showButton(48, detachedStream = true))
        assertTrue(showButton(Int.MAX_VALUE, detachedStream = true))
    }
}
