package com.ye.zhijiantheater.data.backup

import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.vault.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class BackupCoreEvent(
    val sessionId: String, val eventId: String, val anchorMsgId: String, val episodeCardId: String?, val episodeRevision: Long?,
    val sourceHash: String, val seq: Long, val opIndex: Int, val category: CoreFactCategory, val factKey: String, val op: CoreEventOp,
    val origin: CoreEventOrigin, val status: CoreEventStatus, val payload: CoreEventPayload?, val createdAtMs: Long, val updatedAtMs: Long,
) {
    fun entity(owner: String, book: String) = VaultCoreEventEntity(owner, book, sessionId, eventId, anchorMsgId, episodeCardId,
        episodeRevision, sourceHash, seq, opIndex, category, factKey, op, origin, status, payload?.let { Json.encodeToString(it) },
        createdAtMs, updatedAtMs)
}

@Serializable
internal data class BackupEpisodeCoreInput(val sessionId: String, val consumerCardId: String, val sourceEventId: String)

internal fun VaultCoreEventEntity.portableCore(): BackupCoreEvent? {
    if (status == CoreEventStatus.STALE && origin == CoreEventOrigin.AUTO) return null
    return BackupCoreEvent(sessionId, eventId, anchorMsgId, episodeCardId, episodeRevision, sourceHash, seq, opIndex, category, factKey,
        op, origin, status, payloadJson?.let { Json.decodeFromString<CoreEventPayload>(it) }, createdAtMs, updatedAtMs)
}

private fun ancestorRanges(rows: List<VaultMessageEntity>): Map<String, IntRange> {
    val children = rows.groupBy { it.parentId }
    val pending = ArrayDeque<Pair<String, Boolean>>()
    children[""].orEmpty().forEach { pending.addLast(it.msgId to false) }
    val ranges = mutableMapOf<String, IntRange>()
    var position = 0
    while (pending.isNotEmpty()) {
        val (id, exiting) = pending.removeLast()
        if (exiting) {
            ranges[id] = ranges.getValue(id).first..position
        } else {
            check(id !in ranges)
            position++
            ranges[id] = position..position
            pending.addLast(id to true)
            children[id].orEmpty().forEach { pending.addLast(it.msgId to false) }
        }
    }
    require(ranges.size == rows.size)
    return ranges
}

internal fun BackupBook.validateCore() {
    if (coreEvents.isEmpty() && episodeCoreInputs.isEmpty()) return
    val chapters = sessions.mapTo(hashSetOf()) { it.sessionId }
    val all = messages.groupBy { it.sessionId }
    val bySession = all.mapValues { (_, rows) -> rows.map { it.entity(novel.bookId) } }
    val indices = mutableMapOf<String, EpisodeSourceIndex>()
    val anchors = all.mapValues { (_, rows) -> rows.mapTo(hashSetOf()) { it.msgId } }
    val cards = episodes.associateBy { it.sessionId to it.cardId }
    val events = coreEvents.associateBy { it.sessionId to it.eventId }
    require(events.size == coreEvents.size && episodeCoreInputs.distinct().size == episodeCoreInputs.size)
    val seqs = hashSetOf<Pair<String, Long>>()
    val extractions = hashSetOf<Pair<Pair<String, String>, Pair<Long, Int>>>()
    for (e in coreEvents) {
        require(e.eventId.isNotBlank() && e.eventId.length <= 128 && CoreKeys.safe(e.eventId))
        require(e.sessionId in chapters && e.anchorMsgId in anchors[e.sessionId].orEmpty() && validHash.matches(e.sourceHash))
        require(e.seq in 1 until Long.MAX_VALUE && seqs.add(e.sessionId to e.seq) && CoreKeys.valid(e.category, e.factKey))
        require(e.updatedAtMs >= 0 && e.createdAtMs >= 0)
        val card = if (e.origin == CoreEventOrigin.AUTO) {
            val id = requireNotNull(e.episodeCardId)
            val revision = requireNotNull(e.episodeRevision)
            require(id.isNotBlank() && revision > 0 && e.opIndex in 0..5)
            require(extractions.add((e.sessionId to id) to (revision to e.opIndex)))
            require(e.op == CoreEventOp.UPSERT || e.op == CoreEventOp.RESOLVE)
            requireNotNull(cards[e.sessionId to id]).also {
                require(it.endAssistantId == e.anchorMsgId && revision <= it.revision)
                if (e.status == CoreEventStatus.ACTIVE) require(it.status == EpisodeStatus.READY &&
                    it.extractRevision == revision && it.sourceHash == e.sourceHash)
            }
        } else {
            require(e.episodeCardId == null && e.episodeRevision == null && e.opIndex == 0)
            null
        }
        if (e.status == CoreEventStatus.USER_DELETED) {
            require(e.payload == null)
            continue
        }
        if (e.op == CoreEventOp.RESOLVE) require(e.category in setOf(CoreFactCategory.ARRANGEMENT, CoreFactCategory.ECHO))
        when (e.op) {
            CoreEventOp.RELEASE_AUTO -> require(e.payload == null)
            CoreEventOp.REMOVE -> e.payload?.checkRemoval()
            else -> requireNotNull(e.payload).checked(e.category)
        }
        if (card == null) require(e.payload?.floor == null && e.payload?.quote == null)
        if (e.status == CoreEventStatus.STALE) {
            require(e.origin == CoreEventOrigin.MANUAL)
            continue
        }
        val index = indices.getOrPut(e.sessionId) { EpisodeSourceIndex(bySession.getValue(e.sessionId)) }
        require(index.matches(e.anchorMsgId, e.sourceHash))
        if (card != null) CoreMemoryWireParser.evidence(requireNotNull(e.payload), e.category, e.op,
            index.segment(card.startUserId, card.endAssistantId), e.payload)
    }
    val ancestry = mutableMapOf<String, Map<String, IntRange>>()
    for (link in episodeCoreInputs) {
        val key = link.sessionId to link.consumerCardId
        val card = requireNotNull(cards[key])
        require(card.status == EpisodeStatus.READY && card.extractRevision > 0)
        val source = requireNotNull(events[link.sessionId to link.sourceEventId])
        val ranges = ancestry.getOrPut(link.sessionId) { ancestorRanges(bySession.getValue(link.sessionId)) }
        val parent = ranges.getValue(source.anchorMsgId)
        val start = ranges.getValue(card.startUserId)
        require(parent.first < start.first && start.last <= parent.last)
    }
}
