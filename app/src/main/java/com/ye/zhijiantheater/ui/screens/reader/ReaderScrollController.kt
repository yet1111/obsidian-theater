package com.ye.zhijiantheater.ui.screens.reader

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp

internal class ReaderScrollController(val listState: LazyListState) {
    var mode by mutableStateOf(ReaderScrollLogic.initialMode)
        private set
    var restored by mutableStateOf(false)
    var pendingPrepend by mutableStateOf<PrependAnchor?>(null)
    var dragging by mutableStateOf(false)
    var imeAnimating by mutableStateOf(false)
    var pendingCommitLiftPx by mutableFloatStateOf(0f)
        private set
    val isAtBottom get() = !listState.canScrollForward
    val busy get() = dragging || listState.isScrollInProgress
    private var positionVersion = 0L
    private var activeScrollJob: Job? = null
    private var pendingDockScrollPx = 0f
    private var requiredDockPaddingPx = 0
    private var stagedCommitScrollPx = 0f
    private var requiredCommitPaddingPx = 0
    private val commitSignal = Channel<Unit>(Channel.CONFLATED)
    private val viewportSignal = Channel<Unit>(Channel.CONFLATED)

    private suspend fun runProgrammaticScroll(block: suspend () -> Unit): Boolean = coroutineScope {
        activeScrollJob?.cancel()
        val child = launch(start = CoroutineStart.UNDISPATCHED) { block() }
        activeScrollJob = child
        try {
            child.join()
            !child.isCancelled
        } finally {
            if (activeScrollJob === child) activeScrollJob = null
        }
    }

    fun cancelProgrammaticScroll() {
        positionVersion++
        activeScrollJob?.cancel()
        activeScrollJob = null
    }

    val detachConnection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (source == NestedScrollSource.UserInput) {
                positionVersion++
                clearViewportCompensation()
                mode = ReaderScrollLogic.onGesture(mode, available.y)
                pendingPrepend = null
            }
            return Offset.Zero
        }
    }

    fun settleAtBottom() {
        if (!busy && isAtBottom) mode = FollowMode.Attached
    }

    fun attachForUserSend() {
        mode = FollowMode.Attached
    }

    fun visibleAnchor(items: List<TimelineItem>): Pair<String, Int>? {
        for (entry in listState.layoutInfo.visibleItemsInfo) {
            val row = items.getOrNull(entry.index)
            if (row?.key != entry.key) continue
            val id = when (row) {
                is TimelineItem.Message -> row.message.id
                is TimelineItem.StreamingTurn -> row.targetId
                else -> continue
            }
            if (id.isNotBlank()) return id to (-entry.offset).coerceAtLeast(0)
        }
        return null
    }

    fun capturePrependAnchor(items: List<TimelineItem>) {
        val firstId = items.firstMessageId() ?: return
        val (id, offset) = visibleAnchor(items) ?: (firstId to 0)
        pendingPrepend = PrependAnchor(firstId, id, offset)
    }

    suspend fun position(index: Int, offset: Int, streaming: Boolean, animate: Boolean = false): Boolean {
        if (index < 0 || dragging || (animate && listState.isScrollInProgress)) return false
        val version = ++positionVersion
        mode = FollowMode.Detached
        return try {
            runProgrammaticScroll {
                when {
                    streaming -> positionByPixels(index, offset)
                    animate -> listState.animateScrollToItem(index, offset)
                    else -> listState.scrollToItem(index, offset)
                }
            } && positionVersion == version && !dragging
        } finally {
            if (positionVersion == version) mode = ReaderScrollLogic.afterPosition(isAtBottom)
        }
    }

    private suspend fun positionByPixels(index: Int, offset: Int) {
        listState.scroll {
            while (true) {
                val layout = listState.layoutInfo
                val first = layout.visibleItemsInfo.firstOrNull() ?: break
                val viewport = (layout.viewportEndOffset - layout.viewportStartOffset).coerceAtLeast(1)
                val target = layout.visibleItemsInfo.firstOrNull { it.index == index }
                val delta = when {
                    target != null -> target.offset + offset
                    index < first.index -> -viewport
                    else -> viewport
                }.toFloat()
                if (abs(delta) < 1f || abs(scrollBy(delta)) < 1f || target != null) break
                withFrameNanos { }
            }
        }
    }

    suspend fun followArrival(items: List<TimelineItem>) {
        if (restored && !busy && mode == FollowMode.Attached && pendingPrepend == null) {
            runProgrammaticScroll { listState.animateScrollToItem(items.lastIndex) }
        }
    }

    suspend fun followFrame(dt: Float) {
        val imePaused = ReaderImeLiftLogic.shouldPauseStreamingFollow(
            imeAnimating = imeAnimating,
            pendingCommitLiftPx = pendingCommitLiftPx,
            pendingDockScrollPx = pendingDockScrollPx,
        )
        if (!restored || busy || mode != FollowMode.Attached || imePaused) return
        val layout = listState.layoutInfo
        val last = layout.visibleItemsInfo.lastOrNull() ?: return
        if (last.index != layout.totalItemsCount - 1 && layout.visibleItemsInfo.none { it.contentType == "stream" }) return
        val overflow = last.offset + last.size - (layout.viewportEndOffset - layout.afterContentPadding)
        if (overflow > 1) {
            val step = overflow * (1f - exp(-18f * dt))
            compensate(step.coerceAtLeast(minOf(overflow.toFloat(), 1.25f)))
        }
    }

    suspend fun compensate(pixels: Float) {
        if (busy || pixels <= 0f) return
        runProgrammaticScroll { listState.scrollBy(pixels) }
    }

    fun distanceFromBottomPx(): Int {
        if (isAtBottom) return 0
        val layout = listState.layoutInfo
        val last = layout.visibleItemsInfo.lastOrNull() ?: return 0
        if (last.index != layout.totalItemsCount - 1) return Int.MAX_VALUE
        return (last.offset + last.size - (layout.viewportEndOffset - layout.afterContentPadding)).coerceAtLeast(0)
    }

    fun gapBelowContentPx(): Float {
        if (!isAtBottom) return 0f
        val layout = listState.layoutInfo
        val effectiveBottom = (layout.viewportEndOffset - layout.afterContentPadding).coerceAtLeast(0)
        val last = layout.visibleItemsInfo.lastOrNull() ?: return effectiveBottom.toFloat()
        val contentBottom = last.offset + last.size
        return (effectiveBottom - contentBottom).coerceAtLeast(0).toFloat()
    }

    fun preRetractAvailablePx(maxStepPx: Float): Float {
        if (listState.firstVisibleItemIndex > 0) return maxStepPx.coerceAtLeast(0f)
        return minOf(maxStepPx.coerceAtLeast(0f), listState.firstVisibleItemScrollOffset.toFloat())
    }

    private fun attachedBottomOverflowPx(): Float {
        val layout = listState.layoutInfo
        val last = layout.visibleItemsInfo.lastOrNull() ?: return 0f
        if (last.index < layout.totalItemsCount - 1) return Float.MAX_VALUE
        val effectiveBottom = (layout.viewportEndOffset - layout.afterContentPadding).coerceAtLeast(0)
        return (last.offset + last.size - effectiveBottom).coerceAtLeast(0).toFloat()
    }

    /** 键盘停稳瞬间挂起 GPU 交接偏移，待新 `afterContentPadding` 生效后由 `drainImeCommits` 同步写入。 */
    fun stageImeCommitLift(pixels: Float, expectedAfterPaddingPx: Int) {
        if (dragging || pixels <= 0.5f) return
        cancelProgrammaticScroll()
        pendingCommitLiftPx += pixels
        stagedCommitScrollPx += pixels
        requiredCommitPaddingPx = maxOf(requiredCommitPaddingPx, expectedAfterPaddingPx)
        commitSignal.trySend(Unit)
    }

    /** 键盘收起首帧同步反向回滚，返回折算后的等效底部留白供 GPU 丝滑落回。 */
    fun retractForImeClose(previousSettledPx: Int, nextSettledPx: Int): Float {
        val removed = (previousSettledPx - nextSettledPx).coerceAtLeast(0)
        if (removed <= 0) return 0f
        cancelProgrammaticScroll()
        val request = ReaderImeLiftLogic.retractRequestPx(
            previousSettledPx = previousSettledPx,
            nextSettledPx = nextSettledPx,
            followMode = mode,
            attachedOverflowPx = if (mode == FollowMode.Attached) attachedBottomOverflowPx() else 0f,
        )
        val unflushed = pendingCommitLiftPx
        pendingCommitLiftPx = 0f
        stagedCommitScrollPx = 0f
        requiredCommitPaddingPx = 0
        val fromList = (request - unflushed).coerceAtLeast(0f)
        val scrolledBack = if (fromList > 0.5f && !dragging) {
            -listState.dispatchRawDelta(-fromList)
        } else {
            0f
        }
        return ReaderImeLiftLogic.effectiveGapAfterRetractPx(removed, unflushed + scrolledBack)
    }

    suspend fun drainImeCommits() {
        for (ignored in commitSignal) {
            var waitedFrames = 0
            while (!dragging && stagedCommitScrollPx > 0.5f && waitedFrames < 24) {
                withFrameNanos { }
                waitedFrames++
                val ready = listState.layoutInfo.afterContentPadding >= requiredCommitPaddingPx - 2 ||
                    listState.layoutInfo.totalItemsCount == 0
                if (ready) {
                    val target = stagedCommitScrollPx
                    stagedCommitScrollPx = 0f
                    requiredCommitPaddingPx = 0
                    cancelProgrammaticScroll()
                    Snapshot.withMutableSnapshot {
                        if (!dragging && target > 0.5f) listState.dispatchRawDelta(target)
                        pendingCommitLiftPx = 0f
                    }
                    break
                }
            }
            if (dragging || stagedCommitScrollPx <= 0.5f || waitedFrames >= 24) {
                stagedCommitScrollPx = 0f
                requiredCommitPaddingPx = 0
                if (dragging || waitedFrames >= 24) pendingCommitLiftPx = 0f
            }
        }
    }

    fun enqueueDockScrollDelta(deltaPx: Float, expectedAfterPaddingPx: Int = 0) {
        if (dragging || abs(deltaPx) <= 0.5f) return
        pendingDockScrollPx += deltaPx
        if (deltaPx > 0f) requiredDockPaddingPx = maxOf(requiredDockPaddingPx, expectedAfterPaddingPx)
        viewportSignal.trySend(Unit)
    }

    fun clearViewportCompensation() {
        pendingDockScrollPx = 0f
        requiredDockPaddingPx = 0
        stagedCommitScrollPx = 0f
        requiredCommitPaddingPx = 0
        pendingCommitLiftPx = 0f
    }

    suspend fun drainViewportCompensation() {
        for (ignored in viewportSignal) {
            var waitedFrames = 0
            while (!dragging && abs(pendingDockScrollPx) > 0.5f && waitedFrames < 24) {
                withFrameNanos { }
                waitedFrames++
                val delta = pendingDockScrollPx
                val ready = delta < 0f || listState.layoutInfo.afterContentPadding >= requiredDockPaddingPx - 2 ||
                    listState.layoutInfo.totalItemsCount == 0
                if (ready) {
                    pendingDockScrollPx = 0f
                    requiredDockPaddingPx = 0
                    cancelProgrammaticScroll()
                    if (!dragging && abs(delta) > 0.5f) listState.dispatchRawDelta(delta)
                    break
                }
            }
            if (dragging || waitedFrames >= 24) {
                pendingDockScrollPx = 0f
                requiredDockPaddingPx = 0
            }
        }
    }
}

@Composable
internal fun rememberReaderScrollController(sessionKey: String): ReaderScrollController {
    val list = key(sessionKey) { rememberLazyListState() }
    val scroll = remember(sessionKey, list) { ReaderScrollController(list) }
    val dragging by list.interactionSource.collectIsDraggedAsState()
    SideEffect {
        scroll.dragging = dragging
        if (dragging) scroll.clearViewportCompensation()
    }
    LaunchedEffect(scroll) {
        snapshotFlow { (list.isScrollInProgress || scroll.dragging) to scroll.isAtBottom }.collect { (moving, bottom) ->
            if (!moving && bottom) scroll.settleAtBottom()
        }
    }
    return scroll
}
