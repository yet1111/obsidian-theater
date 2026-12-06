package com.ye.zhijiantheater.data.local

import androidx.room.*

private const val SCOPE = "ownerKey=:owner AND bookId=:book AND sessionId=:session"

@Dao
interface VaultCoreEventDao {
    @Query("SELECT * FROM vault_core_events WHERE " + SCOPE + " ORDER BY seq")
    suspend fun events(owner: String, book: String, session: String): List<VaultCoreEventEntity>
    @Query("SELECT * FROM vault_episode_core_inputs WHERE " + SCOPE)
    suspend fun inputs(owner: String, book: String, session: String): List<VaultEpisodeCoreInputEntity>
    @Query("SELECT COALESCE(MAX(seq),0) FROM vault_core_events WHERE " + SCOPE)
    suspend fun lastSeq(owner: String, book: String, session: String): Long
    @Insert suspend fun insert(events: List<VaultCoreEventEntity>)
    @Insert suspend fun link(inputs: List<VaultEpisodeCoreInputEntity>)
    @Update suspend fun update(event: VaultCoreEventEntity): Int
    @Query("DELETE FROM vault_episode_core_inputs WHERE " + SCOPE + " AND consumerCardId=:id")
    suspend fun unlink(owner: String, book: String, session: String, id: String)

    @Query("DELETE FROM vault_episode_core_inputs WHERE ownerKey=:owner AND bookId=:book")
    suspend fun deleteBookInputs(owner: String, book: String)

    @Query("DELETE FROM vault_core_events WHERE ownerKey=:owner AND bookId=:book")
    suspend fun deleteBookEvents(owner: String, book: String)

    @Transaction
    suspend fun deleteAllForBook(owner: String, book: String) {
        deleteBookInputs(owner, book)
        deleteBookEvents(owner, book)
    }
}
