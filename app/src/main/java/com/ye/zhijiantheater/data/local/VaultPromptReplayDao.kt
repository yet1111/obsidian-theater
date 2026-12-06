package com.ye.zhijiantheater.data.local

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert

@Dao
abstract class VaultPromptReplayDao {
    @Query("DELETE FROM vault_prompt_draft_snapshots WHERE ownerKey=:owner AND bookId=:book AND sessionId=:session")
    abstract suspend fun clearMemoryDrafts(owner: String, book: String, session: String)
    @androidx.room.Delete
    abstract suspend fun deleteTurn(row: VaultPromptTurnSnapshotEntity)

    @Query(
        "SELECT * FROM vault_prompt_sessions " +
            "WHERE ownerKey=:ownerKey AND bookId=:bookId AND sessionId=:sessionId LIMIT 1",
    )
    abstract suspend fun findPromptSession(
        ownerKey: String,
        bookId: String,
        sessionId: String,
    ): VaultPromptSessionEntity?

    @Upsert
    abstract suspend fun upsertPromptSession(row: VaultPromptSessionEntity)

    @Query(
        "SELECT * FROM vault_prompt_turn_snapshots " +
            "WHERE ownerKey=:ownerKey AND bookId=:bookId AND sessionId=:sessionId",
    )
    abstract suspend fun listTurnSnapshots(
        ownerKey: String,
        bookId: String,
        sessionId: String,
    ): List<VaultPromptTurnSnapshotEntity>

    @Upsert
    abstract suspend fun upsertTurnSnapshot(row: VaultPromptTurnSnapshotEntity)

    @Query(
        "SELECT * FROM vault_prompt_draft_snapshots " +
            "WHERE ownerKey=:ownerKey AND bookId=:bookId AND sessionId=:sessionId AND requestId=:requestId LIMIT 1",
    )
    abstract suspend fun findDraftSnapshot(
        ownerKey: String,
        bookId: String,
        sessionId: String,
        requestId: String,
    ): VaultPromptDraftSnapshotEntity?

    @Upsert
    abstract suspend fun upsertDraftSnapshot(row: VaultPromptDraftSnapshotEntity)

    @Query(
        "DELETE FROM vault_prompt_draft_snapshots " +
            "WHERE ownerKey=:ownerKey AND bookId=:bookId AND sessionId=:sessionId AND requestId=:requestId",
    )
    abstract suspend fun deleteDraftSnapshot(
        ownerKey: String,
        bookId: String,
        sessionId: String,
        requestId: String,
    )

    @Query("DELETE FROM vault_prompt_sessions WHERE bookId=:bookId")
    protected abstract suspend fun deleteBookPromptSessions(bookId: String)

    @Query("DELETE FROM vault_prompt_turn_snapshots WHERE bookId=:bookId")
    protected abstract suspend fun deleteBookTurnSnapshots(bookId: String)

    @Query("DELETE FROM vault_prompt_draft_snapshots WHERE bookId=:bookId")
    protected abstract suspend fun deleteBookDraftSnapshots(bookId: String)

    @Transaction
    open suspend fun deleteAllForBook(bookId: String) {
        deleteBookDraftSnapshots(bookId)
        deleteBookTurnSnapshots(bookId)
        deleteBookPromptSessions(bookId)
    }

    @Query("DELETE FROM vault_prompt_sessions WHERE bookId=:bookId AND sessionId=:sessionId")
    protected abstract suspend fun deleteSessionPromptRow(bookId: String, sessionId: String)

    @Query("DELETE FROM vault_prompt_turn_snapshots WHERE bookId=:bookId AND sessionId=:sessionId")
    protected abstract suspend fun deleteSessionTurnSnapshots(bookId: String, sessionId: String)

    @Query("DELETE FROM vault_prompt_draft_snapshots WHERE bookId=:bookId AND sessionId=:sessionId")
    protected abstract suspend fun deleteSessionDraftSnapshots(bookId: String, sessionId: String)

    @Transaction
    open suspend fun deleteAllForSession(bookId: String, sessionId: String) {
        deleteSessionDraftSnapshots(bookId, sessionId)
        deleteSessionTurnSnapshots(bookId, sessionId)
        deleteSessionPromptRow(bookId, sessionId)
    }

    @Query("DELETE FROM vault_prompt_sessions WHERE ownerKey=:ownerKey")
    protected abstract suspend fun deleteOwnerPromptSessions(ownerKey: String)

    @Query("DELETE FROM vault_prompt_turn_snapshots WHERE ownerKey=:ownerKey")
    protected abstract suspend fun deleteOwnerTurnSnapshots(ownerKey: String)

    @Query("DELETE FROM vault_prompt_draft_snapshots WHERE ownerKey=:ownerKey")
    protected abstract suspend fun deleteOwnerDraftSnapshots(ownerKey: String)

    @Transaction
    open suspend fun deleteAllForOwner(ownerKey: String) {
        deleteOwnerDraftSnapshots(ownerKey)
        deleteOwnerTurnSnapshots(ownerKey)
        deleteOwnerPromptSessions(ownerKey)
    }
}
