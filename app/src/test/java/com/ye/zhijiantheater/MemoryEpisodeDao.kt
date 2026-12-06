package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.local.*

internal class MemoryEpisodeDao : VaultEpisodeDao {
    val rows = mutableListOf<VaultEpisodeEntity>()
    val words = mutableListOf<VaultEpisodeKeywordEntity>()
    override suspend fun list(owner: String, book: String, session: String) =
        rows.filter { it.ownerKey == owner && it.bookId == book && it.sessionId == session }
    override suspend fun find(owner: String, book: String, session: String, id: String) =
        list(owner, book, session).singleOrNull { it.cardId == id }
    private fun terms(owner: String, book: String, session: String) =
        words.filter { it.ownerKey == owner && it.bookId == book && it.sessionId == session }
    override suspend fun vocabulary(owner: String, book: String, session: String) =
        terms(owner, book, session).map { it.normalizedKeyword }.distinct()
    override suspend fun matches(owner: String, book: String, session: String, terms: List<String>) =
        terms(owner, book, session).filter { it.normalizedKeyword in terms }
    override suspend fun occupy(card: VaultEpisodeEntity): Long {
        if (list(card.ownerKey, card.bookId, card.sessionId).any {
                it.cardId == card.cardId || it.startUserId == card.startUserId && it.endAssistantId == card.endAssistantId
            }) return -1
        rows.add(card)
        return rows.size.toLong()
    }
    override suspend fun update(card: VaultEpisodeEntity): Int {
        val old = list(card.ownerKey, card.bookId, card.sessionId).find { it.cardId == card.cardId } ?: return 0
        rows[rows.indexOf(old)] = card
        return 1
    }
    override suspend fun settle(owner: String, book: String, session: String, id: String, revision: Long, hash: String,
        token: String, status: EpisodeStatus, payload: String?, now: Long): Int {
        val card = list(owner, book, session).singleOrNull {
            it.cardId == id && it.revision == revision && it.sourceHash == hash &&
                it.claimToken == token && it.status == EpisodeStatus.DISPATCHED
        } ?: return 0
        return update(card.copy(status = status, payloadJson = payload, updatedAtMs = now, claimToken = null, leaseUntilMs = null))
    }
    override suspend fun insertKeywords(keys: List<VaultEpisodeKeywordEntity>) { words.addAll(keys) }
    override suspend fun clearKeywords(owner: String, book: String, session: String, card: String) {
        words.removeAll(terms(owner, book, session).filter { it.cardId == card }.toSet())
    }
    override suspend fun deleteBookKeywords(owner: String, book: String) {
        words.removeAll { it.ownerKey == owner && it.bookId == book }
    }
    override suspend fun deleteBookEpisodes(owner: String, book: String) {
        rows.removeAll { it.ownerKey == owner && it.bookId == book }
    }
    override suspend fun recoverDispatches(): Int {
        val dispatched = rows.filter { it.status == EpisodeStatus.DISPATCHED }
        dispatched.forEach { update(it.copy(status = EpisodeStatus.FAILED, claimToken = null)) }
        return dispatched.size
    }
}

internal fun episodeStory(turns: Int): List<VaultMessageEntity> = (1..turns).flatMap { i ->
    val parent = if (i == 1) "" else "a${i - 1}"
    listOf(VaultMessageEntity("book1", "s", "u$i", 2 * i - 2, parent, "user", "沈舟开门"),
        VaultMessageEntity("book1", "s", "a$i", 2 * i - 1, "u$i", "assistant", "铜钥匙在旧码头"))
}
