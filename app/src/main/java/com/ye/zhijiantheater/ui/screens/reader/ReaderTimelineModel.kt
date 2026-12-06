package com.ye.zhijiantheater.ui.screens.reader

import com.ye.zhijiantheater.data.local.VaultTurnDraftEntity
import com.ye.zhijiantheater.data.model.SendReceipt
import com.ye.zhijiantheater.data.model.StreamingLiveState
import com.ye.zhijiantheater.data.model.TheaterMessage
import com.ye.zhijiantheater.data.model.TheaterResponse
import kotlinx.coroutines.flow.StateFlow

sealed interface TimelineItem {
    val key: String
    val contentType: String

    sealed class Fixed(name: String) : TimelineItem {
        final override val key = "@reader/$name"
        final override val contentType = name
    }

    data object DesktopReadonlyBanner : Fixed("desktop")
    data object LoadOlder : Fixed("older")
    data object RecapWelcome : Fixed("recap")
    data object HealthAdvice : Fixed("health")
    data object BottomSpacer : Fixed("bottom")

    data class InterruptedDraft(val draft: VaultTurnDraftEntity) : TimelineItem {
        override val key = "@reader/interrupted/${draft.requestId}"
        override val contentType = "interrupted"
    }

    data class Message(val message: TheaterMessage) : TimelineItem {
        override val key = messageKey(message.id)
        override val contentType = if (message.role == "user") "user" else "assistant"
    }

    data class OrphanReceipt(val receipt: SendReceipt) : TimelineItem {
        override val key = "@reader/receipt/${receipt.requestId}"
        override val contentType = "receipt"
    }

    data class StreamingTurn(val targetId: String = "") : TimelineItem {
        override val key = if (targetId.isEmpty()) "@reader/stream" else messageKey(targetId)
        override val contentType = "stream"
    }
}

internal fun messageKey(id: String): String = if (id.startsWith('@')) "@$id" else id

internal fun StreamingLiveState.replaceTarget(): String =
    if (active && (mode == "swipe" || mode == "edit_last")) targetMsgId else ""

internal fun currentStreamSlot(
    flow: StateFlow<StreamingLiveState>,
    select: (StreamingLiveState) -> String?,
): String? = select(flow.value)

internal fun buildTimelineItems(
    theater: TheaterResponse,
    messages: List<TheaterMessage>,
    orphanReceipts: List<SendReceipt>,
    isStreamingVisibleHere: Boolean,
    activeReplaceTargetId: String,
    interruptedDraft: VaultTurnDraftEntity? = null,
): List<TimelineItem> = buildList {
    if (!theater.canSend) add(TimelineItem.DesktopReadonlyBanner)
    if (theater.hasMore) add(TimelineItem.LoadOlder)
    if (messages.isEmpty() && !isStreamingVisibleHere) add(TimelineItem.RecapWelcome)
    val seenIds = HashSet<String>()
    for (message in messages) {
        if (!seenIds.add(message.id)) continue
        if (isStreamingVisibleHere && activeReplaceTargetId.isNotBlank() && message.id == activeReplaceTargetId) {
            add(TimelineItem.StreamingTurn(message.id))
        } else {
            add(TimelineItem.Message(message))
        }
    }
    val visibleDraft = interruptedDraft?.takeIf {
        !isStreamingVisibleHere && it.status in setOf("INTERRUPTED", "CONFLICT")
    }
    orphanReceipts.distinctBy { it.requestId }
        .filterNot { it.requestId == visibleDraft?.requestId }
        .forEach { add(TimelineItem.OrphanReceipt(it)) }
    if (isStreamingVisibleHere && (activeReplaceTargetId.isBlank() || activeReplaceTargetId !in seenIds)) {
        add(TimelineItem.StreamingTurn())
    }
    if (visibleDraft != null) {
        add(TimelineItem.InterruptedDraft(visibleDraft))
    }
    if (!isStreamingVisibleHere && !theater.health?.advice?.text.isNullOrBlank()) add(TimelineItem.HealthAdvice)
    add(TimelineItem.BottomSpacer)
}

internal fun List<TimelineItem>.firstMessageId(): String? = firstNotNullOfOrNull {
    when (it) {
        is TimelineItem.Message -> it.message.id
        is TimelineItem.StreamingTurn -> it.targetId.takeIf(String::isNotBlank)
        else -> null
    }
}
