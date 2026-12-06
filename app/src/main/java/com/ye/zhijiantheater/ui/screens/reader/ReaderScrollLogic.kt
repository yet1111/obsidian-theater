package com.ye.zhijiantheater.ui.screens.reader

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

enum class FollowMode { Attached, Detached }

internal data class PrependAnchor(val originalFirstId: String, val visibleId: String, val offset: Int)
internal data class ReaderPosition(val index: Int, val offset: Int)
internal data class PrependResult(val pending: PrependAnchor?, val position: ReaderPosition? = null)

internal object ReaderScrollLogic {
    val initialMode = FollowMode.Attached

    fun onGesture(mode: FollowMode, availableY: Float): FollowMode =
        if (availableY > 0.5f) FollowMode.Detached else mode

    fun afterPosition(atBottom: Boolean): FollowMode = if (atBottom) FollowMode.Attached else FollowMode.Detached

    fun shouldShowScrollBottomButton(
        canScrollForward: Boolean,
        distanceFromBottomPx: Int,
        idleThresholdPx: Int,
        streamingDetached: Boolean,
        streamingThresholdPx: Int,
    ): Boolean {
        val threshold = if (streamingDetached) streamingThresholdPx else idleThresholdPx
        return canScrollForward && distanceFromBottomPx >= threshold
    }

    fun viewportShrinkDelta(
        previousHeight: Int,
        currentHeight: Int,
        overlayOpen: Boolean,
        dragging: Boolean,
        followMode: FollowMode,
        composingOrIme: Boolean,
    ): Float {
        if (overlayOpen || dragging || previousHeight <= 0 || currentHeight !in 1 until previousHeight) return 0f
        return if (followMode == FollowMode.Attached || composingOrIme) {
            (previousHeight - currentHeight).toFloat()
        } else 0f
    }

    suspend fun completeJump(index: Int, busy: () -> Boolean, nextFrame: suspend () -> Unit,
        position: suspend (Int) -> Boolean): Boolean {
        if (busy()) return false
        if (index < 0 || position(index)) return true
        if (busy()) return false
        nextFrame()
        return !busy() && position(index)
    }

    fun restorePosition(timelineItems: List<TimelineItem>, messageId: String?, offset: Int): ReaderPosition {
        val id = messageId?.takeIf(String::isNotBlank)?.let(::messageKey)
        val index = timelineItems.indexOfFirst { it.key == id }
        return if (index >= 0) ReaderPosition(index, offset.coerceAtLeast(0)) else ReaderPosition(timelineItems.lastIndex, 0)
    }

    fun prepend(anchor: PrependAnchor?, timelineItems: List<TimelineItem>, loading: Boolean): PrependResult {
        if (anchor == null || loading) return PrependResult(anchor)
        val firstId = timelineItems.firstMessageId()
        val position = if (firstId != null && firstId != anchor.originalFirstId) {
            restorePosition(timelineItems, anchor.visibleId, anchor.offset)
        } else null
        return PrependResult(pending = null, position = position)
    }
}

// Compose can cancel just this child when a drag takes over. Parent cancellation still propagates.
internal suspend fun interruptibleScroll(scroll: suspend () -> Unit): Boolean = coroutineScope {
    val child = launch(start = CoroutineStart.UNDISPATCHED) { scroll() }
    child.join()
    !child.isCancelled
}
