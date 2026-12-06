package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.local.*

internal open class MemoryCoreDao : VaultCoreEventDao {
    val rows = mutableListOf<VaultCoreEventEntity>()
    val links = mutableListOf<VaultEpisodeCoreInputEntity>()
    override suspend fun events(owner: String, book: String, session: String) =
        rows.filter { it.ownerKey == owner && it.bookId == book && it.sessionId == session }
    override suspend fun inputs(owner: String, book: String, session: String) =
        links.filter { it.ownerKey == owner && it.bookId == book && it.sessionId == session }
    override suspend fun lastSeq(owner: String, book: String, session: String) = events(owner, book, session).maxOfOrNull { it.seq } ?: 0L
    override suspend fun insert(events: List<VaultCoreEventEntity>) { rows.addAll(events) }
    override suspend fun link(inputs: List<VaultEpisodeCoreInputEntity>) { links.addAll(inputs) }
    override suspend fun update(event: VaultCoreEventEntity): Int {
        val i = rows.indexOfFirst {
            it.eventId == event.eventId && it.ownerKey == event.ownerKey && it.bookId == event.bookId && it.sessionId == event.sessionId
        }
        if (i < 0) return 0
        rows[i] = event
        return 1
    }
    override suspend fun unlink(owner: String, book: String, session: String, id: String) {
        links.removeAll(inputs(owner, book, session).filter { it.consumerCardId == id }.toSet())
    }
    override suspend fun deleteBookInputs(owner: String, book: String) {
        links.removeAll { it.ownerKey == owner && it.bookId == book }
    }
    override suspend fun deleteBookEvents(owner: String, book: String) {
        rows.removeAll { it.ownerKey == owner && it.bookId == book }
    }
}
