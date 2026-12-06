package com.ye.zhijiantheater.data.backup

import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.vault.EpisodeContent
import com.ye.zhijiantheater.data.vault.EpisodePayload
import com.ye.zhijiantheater.data.vault.EpisodeSourceIndex
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class BackupEpisode(
    val sessionId: String, val cardId: String, val startUserId: String, val endAssistantId: String, val sourceHash: String,
    val revision: Long, val status: EpisodeStatus, val updatedAtMs: Long, val humanEdited: Boolean, val payload: EpisodePayload?,
    val extractRevision: Long = 0,
) {
    fun entity(owner: String, book: String) = VaultEpisodeEntity(owner, book, sessionId, cardId, startUserId, endAssistantId,
        sourceHash, revision, status, updatedAtMs, humanEdited = humanEdited,
        payloadJson = payload?.let { Json.encodeToString(it) }, extractRevision = extractRevision)
}

internal fun VaultEpisodeEntity.portableEpisode(): BackupEpisode? {
    if (status != EpisodeStatus.READY && status != EpisodeStatus.USER_DELETED &&
        !(humanEdited && status == EpisodeStatus.STALE)) return null
    return BackupEpisode(sessionId, cardId, startUserId, endAssistantId, sourceHash, revision, status, updatedAtMs, humanEdited,
        payloadJson?.let { Json.decodeFromString<EpisodePayload>(it) }, extractRevision)
}

internal fun BackupBook.validateEpisodes() {
    if (episodes.isEmpty()) return
    val rows = messages.map { it.entity(novel.bookId) }.groupBy { it.sessionId }
    val indices = mutableMapOf<String, EpisodeSourceIndex>()
    val ids = hashSetOf<Pair<String, String>>()
    val segments = hashSetOf<Triple<String, String, String>>()
    for (card in episodes) {
        require(card.cardId.isNotBlank() && card.cardId.length <= 128 && card.revision > 0 && validHash.matches(card.sourceHash))
        require(ids.add(card.sessionId to card.cardId) && segments.add(Triple(card.sessionId, card.startUserId, card.endAssistantId)))
        val index = indices.getOrPut(card.sessionId) { EpisodeSourceIndex(rows.getValue(card.sessionId)) }
        require(card.extractRevision in 0..card.revision)
        val section = index.segment(card.startUserId, card.endAssistantId)
        when (card.status) {
            EpisodeStatus.USER_DELETED -> require(card.payload == null && card.humanEdited)
            EpisodeStatus.READY, EpisodeStatus.STALE -> {
                val ready = card.status == EpisodeStatus.READY
                require(if (ready) index.matches(card.endAssistantId, card.sourceHash) else card.humanEdited)
                val payload = requireNotNull(card.payload)
                require(EpisodeContent.parse(Json.encodeToString(payload), section, verifyQuotes = ready) == payload)
            }
            else -> error("备份含不可迁移任务")
        }
    }
}
