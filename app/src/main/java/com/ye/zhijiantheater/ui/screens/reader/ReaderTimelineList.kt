package com.ye.zhijiantheater.ui.screens.reader

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillSize
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillTone
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ye.zhijiantheater.data.model.StreamingLiveState
import com.ye.zhijiantheater.data.model.SceneItem
import com.ye.zhijiantheater.data.model.TheaterMessage
import com.ye.zhijiantheater.ui.components.LocalReaderViewportBounds
import com.ye.zhijiantheater.ui.components.ReaderViewportBounds
import kotlinx.coroutines.flow.StateFlow

@Composable
internal fun ReaderTimelineList(
    data: ReaderTimelineState,
    scroll: ReaderScrollController,
    streamingFlow: StateFlow<StreamingLiveState>,
    reveal: StreamRevealHolder,
    resolveUrl: (String) -> String,
    variantModelLabel: (String) -> String,
    onAction: (TheaterAction) -> Unit,
    modifier: Modifier = Modifier,
    topPadding: Dp? = null,
    bottomPadding: Dp = 20.dp,
) {
    val theater = data.theater
    val style = data.style
    val scenesByMsg = remember(theater.scenes) { theater.scenes.groupBy { it.msgId } }
    val tracker = remember(theater.project.id, theater.activeSessionId) { ReaderEntryMotionTracker() }
    val streamTracker = remember(tracker) { BooleanArray(1) }
    val wasStreaming = streamTracker[0]
    SideEffect { streamTracker[0] = data.isStreamingVisibleHere }
    val ids = remember(theater.messages) { theater.messages.map { it.id } }
    val settledAssistantIds = remember(theater.messages, data.isStreamingVisibleHere, wasStreaming) {
        if (data.isStreamingVisibleHere || wasStreaming) {
            theater.messages.asSequence().filter { it.role == "assistant" }.map { it.id }.toSet()
        } else emptySet()
    }
    val entryWindow = remember(tracker, ids) {
        val arrivals = tracker.syncSession(theater.activeSessionId, ids, settledAssistantIds)
        val eligible = arrivals.isNotEmpty() && scroll.mode == FollowMode.Attached && !scroll.dragging
        if (eligible) ReaderEntryMotionWindow(arrivals, SystemClock.uptimeMillis()) else null
    }
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val book = style.prose.isBookMode
    val margin = style.prose.pageMargin.dp
    val viewportBounds = remember { ReaderViewportBounds() }
    CompositionLocalProvider(LocalReaderViewportBounds provides viewportBounds) {
        LazyColumn(
            state = scroll.listState,
            contentPadding = PaddingValues(
                start = margin,
                end = margin,
                top = topPadding ?: (statusBarTop + if (data.isSearchActive) 62.dp else 16.dp),
                bottom = bottomPadding,
            ),
            verticalArrangement = Arrangement.spacedBy(if (book) 0.dp else 14.dp),
            modifier = modifier.onGloballyPositioned { coords ->
                if (!coords.isAttached) return@onGloballyPositioned
                viewportBounds.topPx = coords.positionInWindow().y
                viewportBounds.heightPx = coords.size.height.toFloat()
            },
        ) {
            items(data.items, key = { it.key }, contentType = { it.contentType }) { item ->
                when (item) {
                    TimelineItem.DesktopReadonlyBanner -> when {
                        data.standaloneMode -> StandaloneReadonlyBanner({ onAction(TheaterAction.OpenNewSession) },
                            { onAction(TheaterAction.SetStandaloneMode(false)) })
                        data.isOfflineCache -> OfflineVaultBanner(data.canEnterStandalone) {
                            onAction(TheaterAction.SetStandaloneMode(true))
                        }
                        else -> DesktopReadonlyBanner { onAction(TheaterAction.OpenNewSession) }
                    }
                    TimelineItem.LoadOlder -> LoadOlderHistoryPill(
                        loadedCount = theater.messages.size,
                        totalCount = theater.totalMessages,
                        isLoading = data.isLoadingOlder,
                        onClick = { onAction(TheaterAction.LoadOlder) },
                    )
                    TimelineItem.RecapWelcome -> RecapWelcomeCard(theater, data.heroineAvatarUrl, style, onAction)
                    is TimelineItem.Message -> key(tracker) {
                        val id = item.message.id
                        val animate = remember(id) {
                            entryWindow?.claim(id, SystemClock.uptimeMillis()) == true &&
                                scroll.mode == FollowMode.Attached && !scroll.dragging
                        }
                        NewEntryReveal(animate, id) {
                            TimelineMessage(item.message, data, scenesByMsg[id].orEmpty(), resolveUrl, variantModelLabel, onAction)
                        }
                    }
                    is TimelineItem.InterruptedDraft -> InterruptedDraftCard(item.draft, onAction)
                    is TimelineItem.OrphanReceipt -> {
                        val id = item.receipt.requestId
                        OrphanSendReceiptCard(
                            receipt = item.receipt,
                            onRetry = { onAction(TheaterAction.RetryReceipt(id)) },
                            onVerify = { onAction(TheaterAction.VerifyReceipt(id)) },
                            onRetryWithChannel = { onAction(TheaterAction.RetryWithChannel(id)) },
                            onDismiss = { onAction(TheaterAction.DismissReceipt(id)) },
                        )
                    }
                    is TimelineItem.StreamingTurn -> StreamingHeroineBubble(
                        streamingFlow,
                        ReaderStreamState(theater.project.id, theater.activeSessionId, theater.heroineName, data.heroineAvatarUrl, style),
                        reveal,
                    )
                    TimelineItem.HealthAdvice -> theater.health?.advice?.let {
                        SessionHealthAdviceBanner(it.level, it.text) { onAction(TheaterAction.OpenNewSession) }
                    }
                    TimelineItem.BottomSpacer -> Spacer(Modifier.height(10.dp))
                }
            }
        }
    }
}

@Composable
private fun TimelineMessage(
    msg: TheaterMessage,
    data: ReaderTimelineState,
    scenes: List<SceneItem>,
    resolveUrl: (String) -> String,
    variantModelLabel: (String) -> String,
    onAction: (TheaterAction) -> Unit,
) {
    val theater = data.theater
    val player = msg.role == "user"
    val state = ReaderMessageState(
        msg = msg,
        name = if (player) theater.playerName else theater.heroineName,
        avatarUrl = if (player) data.playerAvatarUrl else data.heroineAvatarUrl,
        style = data.style,
        isHighlighted = msg.id in data.highlightedIds,
        isSearchTarget = data.isSearchActive && data.searchMatchId == msg.id,
        linkedScenes = scenes,
        receipt = data.receiptsByMsgId[msg.id] ?: msg.requestId.takeIf(String::isNotBlank)?.let(data.pendingReceipts::get),
    )
    val book = data.style.prose.isBookMode
    if (player) {
        if (book) BookPlayerEntry(state, onAction) else PlayerMessageBubble(state, onAction)
        return
    }
    val isLastEditableHeroine = VariantSwipeLogic.isLastEditableHeroine(
        theater.canSend, data.isStreamingVisibleHere, msg.id, data.lastStoryAsstMsgId,
    )
    val select: (String) -> Unit = { onAction(TheaterAction.SelectVariant(msg, it)) }
    val regenerate = { onAction(TheaterAction.Regenerate(msg)) }
    val multiple = isLastEditableHeroine && VariantSwipeLogic.hasMultipleVariants(msg)
    val busyHere = data.swipeBusyMsgId == msg.id
    val footer: (@Composable () -> Unit)? = if (multiple) {
        { VariantSwipeFooter(msg, variantModelLabel, busyHere, select, regenerate) }
    } else if (isLastEditableHeroine) {
        {
            Box(Modifier.fillMaxWidth().padding(top = 6.dp), contentAlignment = Alignment.CenterEnd) {
                Box(
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    GlassPill(
                        label = "↻ 重写",
                        onClick = regenerate,
                        enabled = !busyHere,
                        tone = GlassPillTone.Subtle,
                        size = GlassPillSize.Compact,
                    )
                }
            }
        }
    } else null
    // Always keep VariantSwipeableContainer in the tree so eligibility flips never tear down bubble state.
    VariantSwipeableContainer(
        msg = msg,
        eligible = isLastEditableHeroine,
        busy = busyHere,
        onSelectVariant = select,
        onRegenerate = regenerate,
    ) {
        if (book) BookHeroineEntry(state, onAction, resolveUrl, footer, animateVariantChange = multiple)
        else HeroineMessageBubble(state, onAction, resolveUrl, footer, animateVariantChange = multiple)
    }
}
