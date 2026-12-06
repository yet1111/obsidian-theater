package com.ye.zhijiantheater.data.vault

import com.ye.zhijiantheater.data.local.*
import kotlinx.serialization.json.Json

internal data class CoreMemorySnapshot(
    val facts: Map<String, CoreFact> = emptyMap(), val versions: Map<String, Long> = emptyMap(), val manualLocked: Set<String> = emptySet(),
) {
    private val priority = listOf(CoreFactCategory.STOP_POINT, CoreFactCategory.RELATION, CoreFactCategory.ARRANGEMENT,
        CoreFactCategory.ECHO, CoreFactCategory.KNOWLEDGE, CoreFactCategory.CAST)
    private fun ordered() = facts.values.filter { !it.removed && !it.resolved && it.value != null }
        .sortedWith(compareBy<CoreFact> { priority.indexOf(it.event.category) }.thenBy { it.event.factKey })
    private fun lines(limit: Int, heading: String, ids: Boolean): Pair<String, List<CoreFact>> {
        val selected = mutableListOf<CoreFact>()
        val body = StringBuilder(heading)
        for (fact in ordered()) {
            val id = if (ids) "[${fact.event.factKey}] " else ""
            val line = "\n$id${fact.event.category}：${fact.value?.display()}"
            if (body.length + line.length <= limit) {
                body.append(line)
                selected.add(fact)
            }
        }
        return (if (selected.isEmpty()) "" else body.toString()) to selected
    }
    fun suppressedThreads() = facts.values.flatMapTo(hashSetOf()) { it.value?.threadHashes().orEmpty() }
    fun render() = lines(600, "[当前故事活体档案]", false).first
    fun delivery(retained: String): String {
        val current = render()
        val next = if (current.isEmpty() && retained.isNotEmpty()) "[当前故事活体档案已清空，前文活体状态均已结束或兑现，请以最新正文为准]" else current
        return next.takeUnless { it.isEmpty() || LocalPromptCacheLogic.sha256Hex(it) == retained }.orEmpty()
    }
    fun input(limit: Int = 1200): CoreInput {
        val (body, selected) = lines(limit.coerceIn(0, 1200), "[前置活体档案]", true)
        val bytes = selected.joinToString("\n") {
            val e = it.event
            listOf(e.eventId, e.seq.toString(), e.factKey, LocalPromptCacheLogic.sha256Hex(e.payloadJson.orEmpty()))
                .joinToString("") { field -> "${field.length}:$field" }
        }
        return CoreInput(body, LocalPromptCacheLogic.sha256Hex(body + "\n" + bytes), selected.associateBy { it.event.factKey })
    }
}

internal object CoreMemoryFoldLogic {
    fun fold(path: List<VaultMessageEntity>, events: List<VaultCoreEventEntity>, cards: List<VaultEpisodeEntity>,
        hashes: Map<String, String> = EpisodeTree.hashes(path)): CoreMemorySnapshot {
        val order = path.mapIndexed { i, row -> row.msgId to i }.toMap()
        val byId = cards.associateBy { it.cardId }
        val visible = events.filter { e ->
            e.status == CoreEventStatus.ACTIVE && e.anchorMsgId in order && hashes[e.anchorMsgId] == e.sourceHash &&
                (e.origin == CoreEventOrigin.MANUAL && e.episodeCardId == null && e.episodeRevision == null && e.opIndex == 0 ||
                    e.origin == CoreEventOrigin.AUTO && byId[e.episodeCardId]?.let { c ->
                    c.status == EpisodeStatus.READY && c.extractRevision == e.episodeRevision && c.endAssistantId == e.anchorMsgId &&
                        c.sourceHash == e.sourceHash && c.ownerKey == e.ownerKey && c.sessionId == e.sessionId && c.bookId == e.bookId
                } == true)
        }.sortedWith(compareBy<VaultCoreEventEntity> { order[it.anchorMsgId] }.thenBy { it.origin }.thenBy { it.seq }.thenBy { it.opIndex })
        val facts = mutableMapOf<String, CoreFact>()
        val versions = mutableMapOf<String, Long>()
        val locked = mutableSetOf<String>()
        for (event in visible) {
            val key = event.factKey
            if (event.origin == CoreEventOrigin.AUTO && key in locked) continue
            versions[key] = event.seq
            if (event.op == CoreEventOp.RELEASE_AUTO) {
                locked.remove(key)
                continue
            }
            if (event.origin == CoreEventOrigin.MANUAL) locked.add(key)
            val value = event.payloadJson?.let { Json.decodeFromString<CoreEventPayload>(it) } ?: facts[key]?.value
            facts[key] = CoreFact(event, value, event.op == CoreEventOp.RESOLVE, event.op == CoreEventOp.REMOVE)
        }
        return CoreMemorySnapshot(facts.toMap(), versions.toMap(), locked.toSet())
    }
}
