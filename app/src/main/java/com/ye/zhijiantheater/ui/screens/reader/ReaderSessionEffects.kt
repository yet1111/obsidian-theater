package com.ye.zhijiantheater.ui.screens.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import com.ye.zhijiantheater.data.model.StreamingLiveState
import com.ye.zhijiantheater.ui.ReaderState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive

@Composable
internal fun ReaderSessionEffects(
    data: ReaderTimelineState?,
    reader: ReaderState,
    currentSessionKey: String,
    scroll: ReaderScrollController,
    streamingFlow: StateFlow<StreamingLiveState>,
    onAction: (TheaterAction) -> Unit,
) {
    if (data == null || reader.isPeekMode) return
    val items = data.items
    val latestItems by rememberUpdatedState(items)
    val firstId = items.firstMessageId()
    val streamHere by rememberUpdatedState(data.isStreamingVisibleHere)
    val jumpTarget by rememberUpdatedState(reader.pendingJumpMsgId)
    val loadingOlder by rememberUpdatedState(data.isLoadingOlder)
    val dispatch by rememberUpdatedState(onAction)
    val list = scroll.listState

    LaunchedEffect(scroll, reader.readingAnchorSessionKey) {
        if (scroll.restored || reader.readingAnchorSessionKey != currentSessionKey) return@LaunchedEffect
        snapshotFlow { list.layoutInfo.visibleItemsInfo.isNotEmpty() }.first { it }
        val anchor = reader.savedReadingAnchor
        val position = ReaderScrollLogic.restorePosition(latestItems, anchor?.anchorMsgId, anchor?.firstVisibleOffset ?: 0)
        scroll.position(position.index, position.offset, streamHere)
        scroll.restored = true
    }

    LaunchedEffect(scroll, data.isLoadingOlder) {
        if (data.isLoadingOlder) scroll.capturePrependAnchor(items)
        val result = ReaderScrollLogic.prepend(scroll.pendingPrepend, items, data.isLoadingOlder)
        scroll.pendingPrepend = result.pending
        result.position?.let { scroll.position(it.index, it.offset, streamHere) }
    }

    LaunchedEffect(scroll, scroll.restored) {
        if (!scroll.restored) return@LaunchedEffect
        snapshotFlow { list.isScrollInProgress }.filter { !it }.collect {
            val (id, offset) = scroll.visibleAnchor(latestItems) ?: return@collect
            dispatch(TheaterAction.SaveAnchor(list.firstVisibleItemIndex, offset, id))
        }
    }

    LaunchedEffect(scroll, reader.pendingJumpMsgId, scroll.restored, items) {
        val id = reader.pendingJumpMsgId ?: return@LaunchedEffect
        if (!scroll.restored && firstId != null) return@LaunchedEffect
        val index = items.indexOfFirst { it.key == messageKey(id) }
        // Observe idle transitions sequentially. The jump's own animation also toggles isScrollInProgress.
        snapshotFlow { scroll.busy }.first { busy ->
            !busy && ReaderScrollLogic.completeJump(index, { scroll.busy }, { withFrameNanos { } }) {
                scroll.position(it, 0, streamHere, animate = true)
            }
        }
        dispatch(TheaterAction.ConsumeJump)
    }

    // An initial restore or an explicit jump owns its destination. Only a new tail starts follow.
    LaunchedEffect(scroll, streamHere) {
        if (streamHere) return@LaunchedEffect
        snapshotFlow { latestItems.lastOrNull { it is TimelineItem.Message }?.key }
            .distinctUntilChanged()
            .drop(1).collect {
                if (!streamHere && !loadingOlder && jumpTarget == null) scroll.followArrival(latestItems)
            }
    }
    StreamingAutoFollowEffect(streamingFlow, data, scroll)
}

@Composable
private fun StreamingAutoFollowEffect(
    streamingFlow: StateFlow<StreamingLiveState>,
    data: ReaderTimelineState,
    scroll: ReaderScrollController,
) {
    val projectId = data.theater.project.id
    val sessionId = data.theater.activeSessionId
    LaunchedEffect(streamingFlow, scroll, projectId, sessionId) {
        streamingFlow.map { it.active && it.projectId == projectId && it.sessionId == sessionId }
            .distinctUntilChanged().collectLatest { active ->
                if (!active) return@collectLatest
                var previous = 0L
                while (isActive) {
                    val now = withFrameNanos { it }
                    val dt = if (previous == 0L) 1f / 120f else ((now - previous) / 1e9f).coerceIn(0.001f, 0.05f)
                    previous = now
                    scroll.followFrame(dt)
                }
            }
    }
}
