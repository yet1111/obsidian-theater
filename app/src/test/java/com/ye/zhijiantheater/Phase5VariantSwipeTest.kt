package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.model.MessageVariant
import com.ye.zhijiantheater.data.model.TheaterMessage
import com.ye.zhijiantheater.ui.screens.reader.VariantDragDecision
import com.ye.zhijiantheater.ui.screens.reader.VariantSwipeCapabilities
import com.ye.zhijiantheater.ui.screens.reader.VariantSwipeDirection
import com.ye.zhijiantheater.ui.screens.reader.VariantSwipeDirection.*
import com.ye.zhijiantheater.ui.screens.reader.VariantSwipeLogic
import com.ye.zhijiantheater.ui.screens.reader.VariantSwipeState
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test

class Phase5VariantSwipeTest {
    private val logic = VariantSwipeLogic
    private val variants = listOf("a", "b", "c").map { MessageVariant(id = it, text = "故事 $it") }
    private val message = TheaterMessage(id = "last", activeVariantId = "b", variants = variants)

    private fun caps(id: String) = logic.resolveCapabilities(message.copy(activeVariantId = id), true, false)

    private fun drag(raw: Float, caps: VariantSwipeCapabilities) = logic.computeState(
        raw, caps, logic.SWITCH_THRESHOLD_DP.toFloat(), logic.REGEN_THRESHOLD_DP.toFloat(), 48f,
    )

    @Test fun onlyTheLastWritableIdleStoryClaimsMovement() {
        for (canSend in listOf(false, true)) for (streaming in listOf(false, true)) {
            for (lastId in listOf(null, "older", message.id)) for (busyId in listOf(null, "older", message.id)) {
                val editable = logic.isLastEditableHeroine(canSend, streaming, message.id, lastId)
                val caps = logic.resolveCapabilities(message, editable && busyId == null, busyId == message.id)
                val expected = canSend && !streaming && lastId == message.id && busyId == null
                for (dx in listOf(-100f, 100f)) {
                    assertEquals(expected, logic.shouldAcceptHorizontalDrag(dx, caps))
                    assertEquals(expected, logic.decideDrag(dx, 0f, 8f, 1, caps) == VariantDragDecision.LOCK)
                    if (!expected) assertEquals(VariantSwipeState(), drag(dx, caps))
                }
            }
        }
        assertEquals(VariantSwipeState(), drag(-100f, logic.resolveCapabilities(message, true, true)))
    }

    @Test fun singleAndLegacyStoriesHaveOnlyADragToRewrite() {
        for (items in listOf(emptyList(), variants.take(1))) {
            val msg = message.copy(variants = items)
            val caps = logic.resolveCapabilities(msg, true, false)
            assertEquals(1, caps.total)
            assertFalse(logic.hasMultipleVariants(msg))
            assertNull(caps.prevVariantId)
            assertNull(caps.nextVariantId)
            assertFalse(caps.canPrev)
            assertFalse(caps.canNext)
            assertTrue(caps.canRegenerate)
            assertEquals(VariantSwipeState(), drag(0f, caps))
            assertEquals(VariantSwipeState(), drag(100f, caps))
            assertEquals(REGENERATE, drag(-92f, caps).armedAction)
        }
        assertTrue(logic.hasMultipleVariants(message))
    }

    @Test fun activeIndexUsesIdThenTextThenLastVariant() {
        assertEquals(1, logic.resolveActiveIndex(message.copy(text = variants.first().text)))
        assertEquals(0, logic.resolveActiveIndex(message.copy(activeVariantId = "missing", text = variants.first().text)))
        assertEquals(2, logic.resolveActiveIndex(message.copy(activeVariantId = "", text = "旧回复")))
        val middle = caps("b")
        assertEquals(3, middle.total)
        assertEquals("a", middle.prevVariantId)
        assertEquals("c", middle.nextVariantId)
        assertFalse(middle.canRegenerate)
    }

    @Test fun firstVersionYieldsRightSwipesAndMiddleVersionClaimsBothDirections() {
        val first = caps("a")
        assertFalse(logic.shouldAcceptHorizontalDrag(100f, first))
        assertTrue(logic.shouldAcceptHorizontalDrag(-100f, first))
        assertEquals(VariantDragDecision.YIELD, logic.decideDrag(65f, 1f, 8f, 1, first))
        assertEquals(VariantDragDecision.LOCK, logic.decideDrag(-65f, 1f, 8f, 1, first))
        for (dx in listOf(-65f, 65f)) {
            assertEquals(VariantDragDecision.LOCK, logic.decideDrag(dx, 1f, 8f, 1, caps("b")))
        }
    }

    @Test fun verticalMovementSlopAngleAndMultiplePointersTakePriority() {
        fun decision(dx: Float, dy: Float, count: Int = 1) = logic.decideDrag(dx, dy, 8f, count, caps("b"))
        // Tiny sub-slop jitter must stay WAIT so initial thumb wobble never kills horizontal swipes.
        assertEquals(VariantDragDecision.WAIT, decision(1f, -2f))
        assertEquals(VariantDragDecision.YIELD, decision(1f, -8.5f))
        assertEquals(VariantDragDecision.YIELD, decision(10f, 20f))
        assertEquals(VariantDragDecision.WAIT, decision(-8f, 0f))
        assertEquals(VariantDragDecision.WAIT, decision(14f, 10f))
        assertEquals(VariantDragDecision.LOCK, decision(-14.01f, 10f))
        assertEquals(VariantDragDecision.YIELD, decision(90f, 0f, 2))
    }

    @Test fun switchesArmAt64AndRewriteArmsAt92() {
        for ((sign, action) in listOf(1f to PREV, -1f to NEXT)) {
            val pending = drag(sign * 63.99f, caps("b"))
            assertEquals(action, pending.hintDirection)
            assertEquals(NONE, pending.armedAction)
            assertEquals(action, drag(sign * 64f, caps("b")).armedAction)
        }
        for (dx in listOf(-1f, -64f, -91.99f)) {
            val pending = drag(dx, caps("c"))
            assertEquals(REGENERATE, pending.hintDirection)
            assertEquals(NONE, pending.armedAction)
            assertTrue(pending.progress in 0f..1f)
        }
        assertEquals(REGENERATE, drag(-92f, caps("c")).armedAction)
        assertEquals(1f, drag(-120f, caps("c")).progress, 0f)
    }

    @Test fun offsetFollowsTheFingerAndApproachesItsBoundMonotonically() {
        for (sign in listOf(-1f, 1f)) {
            var previous = 0f
            for (distance in listOf(0f, 1f, 20f, 64f, 92f, 180f, Float.MAX_VALUE)) {
                val state = drag(sign * distance, caps("b"))
                val offset = abs(state.dampedOffsetPx)
                assertTrue(offset in previous..48f)
                if (distance > 0f) assertTrue(sign * state.dampedOffsetPx > previous)
                assertEquals(sign * distance, state.rawDragPx, 0f)
                assertTrue(state.progress in 0f..1f)
                previous = offset
            }
        }
    }

    @Test fun hapticFiresOnlyOnAnUnarmedToArmedCrossing() {
        for (previous in VariantSwipeDirection.entries) for (next in VariantSwipeDirection.entries) {
            assertEquals(previous == NONE && next != NONE, logic.shouldTriggerHaptic(previous, next))
        }
        val actions = listOf(0f, -63f, -64f, -84f, -70f, -62f, -64f).map { drag(it, caps("b")).armedAction }
        assertEquals(listOf(false, true, false, false, false, true), actions.zipWithNext(logic::shouldTriggerHaptic))
    }

    @Test fun transitionUsesVariantOrderAndRequiresKnownDistinctIds() {
        assertEquals(1, logic.transitionDirection("a", "c", variants))
        assertEquals(-1, logic.transitionDirection("c", "b", variants))
        for ((from, to) in listOf("a" to "a", "" to "c", "?" to "c", "a" to "?")) {
            assertEquals(0, logic.transitionDirection(from, to, variants))
        }
        assertEquals(0, logic.transitionDirection("a", "b", emptyList()))
    }

    @Test fun invalidThresholdsAndNonFiniteInputNeverArmOrProduceNaN() {
        for (invalid in listOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            assertEquals(VariantSwipeState(), logic.computeState(100f, caps("b"), invalid, 92f, 48f))
            assertEquals(VariantSwipeState(), logic.computeState(-100f, caps("c"), 64f, invalid, 48f))
            assertEquals(VariantSwipeState(), logic.computeState(-100f, caps("b"), 64f, 92f, invalid))
            if (!invalid.isFinite()) assertEquals(VariantSwipeState(), drag(invalid, caps("b")))
        }
    }
}
