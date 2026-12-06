package com.ye.zhijiantheater.ui.screens.reader

import com.ye.zhijiantheater.data.model.MessageVariant
import com.ye.zhijiantheater.data.model.TheaterMessage
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sign

internal enum class VariantSwipeDirection { NONE, PREV, NEXT, REGENERATE }

internal data class VariantSwipeCapabilities(
    val activeIndex: Int,
    val total: Int,
    val canPrev: Boolean,
    val canNext: Boolean,
    val canRegenerate: Boolean,
    val prevVariantId: String?,
    val nextVariantId: String?,
)

internal data class VariantSwipeState(
    val rawDragPx: Float = 0f,
    val dampedOffsetPx: Float = 0f,
    val armedAction: VariantSwipeDirection = VariantSwipeDirection.NONE,
    val hintDirection: VariantSwipeDirection = VariantSwipeDirection.NONE,
    val progress: Float = 0f,
)

internal enum class VariantDragDecision { WAIT, YIELD, LOCK }

internal object VariantSwipeLogic {
    const val SWITCH_THRESHOLD_DP = 64
    const val REGEN_THRESHOLD_DP = 92

    fun isLastEditableHeroine(canSend: Boolean, streamingVisible: Boolean, msgId: String, lastStoryId: String?) =
        canSend && !streamingVisible && msgId == lastStoryId

    fun hasMultipleVariants(msg: TheaterMessage) = msg.variants.size > 1

    fun resolveActiveIndex(msg: TheaterMessage): Int {
        val variants = msg.variants
        return variants.indexOfFirst { it.id == msg.activeVariantId }.takeIf { it >= 0 }
            ?: variants.indexOfFirst { it.text == msg.text }.takeIf { it >= 0 }
            ?: variants.lastIndex
    }

    fun resolveCapabilities(msg: TheaterMessage, eligible: Boolean, busy: Boolean): VariantSwipeCapabilities {
        val index = resolveActiveIndex(msg)
        val enabled = eligible && !busy
        val canNext = enabled && index in 0 until msg.variants.lastIndex
        return VariantSwipeCapabilities(
            activeIndex = index,
            total = msg.variants.size.coerceAtLeast(1),
            canPrev = enabled && index > 0,
            canNext = canNext,
            canRegenerate = enabled && !canNext,
            prevVariantId = msg.variants.getOrNull(index - 1)?.id,
            nextVariantId = msg.variants.getOrNull(index + 1)?.id,
        )
    }

    fun shouldAcceptHorizontalDrag(dx: Float, caps: VariantSwipeCapabilities): Boolean = when {
        dx > 0f -> caps.canPrev
        dx < 0f -> caps.canNext || caps.canRegenerate
        else -> false
    }

    fun decideDrag(dx: Float, dy: Float, touchSlop: Float, pointerCount: Int, caps: VariantSwipeCapabilities) = when {
        pointerCount != 1 -> VariantDragDecision.YIELD
        abs(dy) > touchSlop && abs(dy) > abs(dx) -> VariantDragDecision.YIELD
        abs(dx) <= touchSlop || abs(dx) <= abs(dy) * 1.4f -> VariantDragDecision.WAIT
        shouldAcceptHorizontalDrag(dx, caps) -> VariantDragDecision.LOCK
        else -> VariantDragDecision.YIELD
    }

    fun computeState(
        rawDragPx: Float,
        caps: VariantSwipeCapabilities,
        switchThresholdPx: Float,
        regenThresholdPx: Float,
        maxOffsetPx: Float,
    ): VariantSwipeState {
        if (!rawDragPx.isFinite() || !shouldAcceptHorizontalDrag(rawDragPx, caps)) return VariantSwipeState()
        val direction = when {
            rawDragPx > 0f -> VariantSwipeDirection.PREV
            caps.canNext -> VariantSwipeDirection.NEXT
            else -> VariantSwipeDirection.REGENERATE
        }
        val threshold = if (direction == VariantSwipeDirection.REGENERATE) regenThresholdPx else switchThresholdPx
        if (!threshold.isFinite() || threshold <= 0f || !maxOffsetPx.isFinite() || maxOffsetPx <= 0f) {
            return VariantSwipeState()
        }
        val distance = abs(rawDragPx)
        return VariantSwipeState(
            rawDragPx = rawDragPx,
            dampedOffsetPx = sign(rawDragPx) * maxOffsetPx * (1f - exp(-distance / threshold)),
            armedAction = if (distance >= threshold) direction else VariantSwipeDirection.NONE,
            hintDirection = direction,
            progress = (distance / threshold).coerceAtMost(1f),
        )
    }

    fun shouldTriggerHaptic(previous: VariantSwipeDirection, next: VariantSwipeDirection) =
        previous == VariantSwipeDirection.NONE && next != VariantSwipeDirection.NONE

    fun transitionDirection(previousVariantId: String, nextVariantId: String, variants: List<MessageVariant>): Int {
        if (previousVariantId.isBlank() || nextVariantId.isBlank() || previousVariantId == nextVariantId) return 0
        val previous = variants.indexOfFirst { it.id == previousVariantId }
        val next = variants.indexOfFirst { it.id == nextVariantId }
        return if (previous >= 0 && next >= 0) next.compareTo(previous) else 0
    }
}
