package com.ye.zhijiantheater.data.local

import androidx.room.*

private const val SCOPE = "ownerKey=:owner AND bookId=:book AND sessionId=:session"

@Dao
interface VaultEpisodeDao {
    @Query("SELECT * FROM vault_episodes WHERE " + SCOPE + " ORDER BY updatedAtMs,cardId")
    suspend fun list(owner: String, book: String, session: String): List<VaultEpisodeEntity>

    @Query("SELECT * FROM vault_episodes WHERE " + SCOPE + " AND cardId=:id")
    suspend fun find(owner: String, book: String, session: String, id: String): VaultEpisodeEntity?

    @Query("SELECT DISTINCT normalizedKeyword FROM vault_episode_keywords WHERE " + SCOPE)
    suspend fun vocabulary(owner: String, book: String, session: String): List<String>

    @Query("SELECT * FROM vault_episode_keywords WHERE " + SCOPE + " AND normalizedKeyword IN (:terms)")
    suspend fun matches(owner: String, book: String, session: String, terms: List<String>): List<VaultEpisodeKeywordEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun occupy(card: VaultEpisodeEntity): Long

    @Update suspend fun update(card: VaultEpisodeEntity): Int

    @Query("UPDATE vault_episodes SET status=:status,payloadJson=:payload,claimToken=NULL,leaseUntilMs=NULL,updatedAtMs=:now " +
        "WHERE " + SCOPE + " AND cardId=:id AND revision=:revision AND sourceHash=:hash AND claimToken=:token AND status='DISPATCHED'")
    suspend fun settle(owner: String, book: String, session: String, id: String, revision: Long, hash: String,
        token: String, status: EpisodeStatus, payload: String?, now: Long): Int

    @Insert suspend fun insertKeywords(keys: List<VaultEpisodeKeywordEntity>)

    @Query("DELETE FROM vault_episode_keywords WHERE " + SCOPE + " AND cardId=:card")
    suspend fun clearKeywords(owner: String, book: String, session: String, card: String)

    @Query("DELETE FROM vault_episode_keywords WHERE ownerKey=:owner AND bookId=:book")
    suspend fun deleteBookKeywords(owner: String, book: String)

    @Query("DELETE FROM vault_episodes WHERE ownerKey=:owner AND bookId=:book")
    suspend fun deleteBookEpisodes(owner: String, book: String)

    @Transaction
    suspend fun deleteAllForBook(owner: String, book: String) {
        deleteBookKeywords(owner, book)
        deleteBookEpisodes(owner, book)
    }

    @Query("UPDATE vault_episodes SET status='FAILED',claimToken=NULL,leaseUntilMs=NULL WHERE status='DISPATCHED'")
    suspend fun recoverDispatches(): Int
}
