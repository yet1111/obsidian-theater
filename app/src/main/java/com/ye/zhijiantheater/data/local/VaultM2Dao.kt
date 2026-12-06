package com.ye.zhijiantheater.data.local

import androidx.room.*

private const val DRAFT_KEY = "ownerKey=:ownerKey AND bookId=:bookId AND sessionId=:sessionId AND requestId=:requestId"
private const val BLANK_PARTIAL = "TRIM(partialText, char(32, 9, 10, 13, 12288, 160))=''"

@Dao
abstract class VaultM2Dao {
    @Insert abstract suspend fun insertNovel(novel: VaultNovelEntity)
    @Insert abstract suspend fun insertCard(card: VaultCharacterCardEntity)
    @Insert abstract suspend fun insertLore(rows: List<VaultLoreEntryEntity>)
    @Insert abstract suspend fun insertArchive(snapshot: VaultArchiveSnapshotEntity)
    @Insert abstract suspend fun insertSession(session: VaultSessionEntity)
    @Insert abstract suspend fun insertMessages(rows: List<VaultMessageEntity>)
    @Insert abstract suspend fun insertAssets(rows: List<VaultAssetEntity>)
    @Insert abstract suspend fun insertOwner(row: LocalStateEntity)
    @Upsert abstract suspend fun putState(row: LocalStateEntity)
    @Update abstract suspend fun advance(session: VaultSessionEntity)
    @Query("SELECT * FROM vault_character_cards WHERE bookId=:bookId")
    abstract suspend fun findCard(bookId: String): VaultCharacterCardEntity?
    @Query("SELECT * FROM vault_sessions WHERE bookId=:bookId AND sessionId=:sessionId")
    abstract suspend fun session(bookId: String, sessionId: String): VaultSessionEntity?
    @Query("SELECT json FROM local_state WHERE stateKey='vault.owner.' || :bookId")
    abstract suspend fun owner(bookId: String): String?

    @Transaction
    open suspend fun insertImportedCardBook(ownerState: LocalStateEntity, novel: VaultNovelEntity,
        card: VaultCharacterCardEntity, loreEntries: List<VaultLoreEntryEntity>, snapshot: VaultArchiveSnapshotEntity,
        session: VaultSessionEntity, openingMessage: VaultMessageEntity?, assets: List<VaultAssetEntity>) {
        insertNovel(novel)
        insertOwner(ownerState)
        insertCard(card)
        insertLore(loreEntries)
        insertArchive(snapshot)
        insertSession(session)
        openingMessage?.let { insertMessages(listOf(it)) }
        insertAssets(assets)
    }

    @Query("DELETE FROM vault_character_cards WHERE bookId=:bookId")
    abstract suspend fun deleteCard(bookId: String)
    @Query("DELETE FROM vault_turn_drafts WHERE bookId=:bookId")
    abstract suspend fun deleteDrafts(bookId: String)
    @Transaction
    open suspend fun deleteCardAndDraftsForBook(bookId: String) {
        deleteCard(bookId)
        deleteDrafts(bookId)
    }

    @Query("SELECT * FROM vault_turn_drafts WHERE ownerKey=:ownerKey AND bookId=:bookId AND sessionId=:sessionId " +
        "AND status IN ('STREAMING','INTERRUPTED','CONFLICT') ORDER BY updatedAtMs DESC, requestId LIMIT 1")
    abstract suspend fun findActiveDraft(ownerKey: String, bookId: String, sessionId: String): VaultTurnDraftEntity?
    @Query("SELECT * FROM vault_turn_drafts WHERE ownerKey=:ownerKey AND bookId=:bookId AND sessionId=:sessionId " +
        "AND status IN ('STREAMING','INTERRUPTED','CONFLICT') " +
        "ORDER BY CASE WHEN expectedHeadMsgId=:liveHeadMsgId THEN 0 ELSE 1 END, updatedAtMs DESC, requestId LIMIT 1")
    abstract suspend fun findActiveDraftPreferHead(
        ownerKey: String, bookId: String, sessionId: String, liveHeadMsgId: String,
    ): VaultTurnDraftEntity?
    @Query("SELECT DISTINCT sessionId FROM vault_turn_drafts WHERE bookId=:bookId AND status IN ('STREAMING','INTERRUPTED','CONFLICT')")
    abstract suspend fun listActiveDraftSessionIds(bookId: String): List<String>
    @Query("SELECT * FROM vault_turn_drafts WHERE ownerKey=:ownerKey AND bookId=:bookId AND sessionId=:sessionId " +
        "AND status IN ('INTERRUPTED','CONFLICT')")
    abstract suspend fun listSessionRecoverableDrafts(
        ownerKey: String, bookId: String, sessionId: String,
    ): List<VaultTurnDraftEntity>
    @Query("SELECT * FROM vault_turn_drafts WHERE " + DRAFT_KEY)
    abstract suspend fun findDraft(ownerKey: String, bookId: String, sessionId: String, requestId: String): VaultTurnDraftEntity?
    @Query("SELECT * FROM vault_turn_drafts WHERE ownerKey=:ownerKey AND status IN ('STREAMING','INTERRUPTED') ORDER BY updatedAtMs,requestId")
    abstract suspend fun listInterruptedOrStreamingDrafts(ownerKey: String): List<VaultTurnDraftEntity>
    @Query("SELECT DISTINCT ownerKey FROM vault_turn_drafts WHERE status='STREAMING'")
    abstract suspend fun streamingOwners(): List<String>
    @Upsert abstract suspend fun upsertDraft(draft: VaultTurnDraftEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertDraft(draft: VaultTurnDraftEntity): Long

    @Transaction
    open suspend fun beginDraft(draft: VaultTurnDraftEntity): Boolean {
        val current = session(draft.bookId, draft.sessionId) ?: return false
        if (owner(draft.bookId) != draft.ownerKey || current.headMsgId != draft.expectedHeadMsgId ||
            current.historyEpoch != draft.expectedHistoryEpoch) return false
        return insertDraft(draft) != -1L
    }

    @Query("UPDATE vault_turn_drafts SET seq=:seq, partialText=:partialText, status=:status, errorReason=:errorReason, " +
        "updatedAtMs=:updatedAtMs WHERE " + DRAFT_KEY + " AND attempt=:attempt AND seq<:seq AND status='STREAMING'")
    abstract suspend fun updateDraftProgress(ownerKey: String, bookId: String, sessionId: String, requestId: String,
        attempt: Int, seq: Int, partialText: String, status: String, errorReason: String, updatedAtMs: Long): Int
    @Query("UPDATE vault_turn_drafts SET seq=:seq, partialText=:partialText, status=:status, errorReason=:errorReason, " +
        "model=:model, updatedAtMs=:updatedAtMs WHERE " + DRAFT_KEY + " AND attempt=:attempt AND seq<:seq AND status='STREAMING'")
    abstract suspend fun updateDraftProgressAndModel(
        ownerKey: String, bookId: String, sessionId: String, requestId: String,
        attempt: Int, seq: Int, partialText: String, status: String, errorReason: String,
        model: String, updatedAtMs: Long,
    ): Int
    @Query("UPDATE vault_turn_drafts SET seq=seq+1, status='INTERRUPTED', errorReason=:reason, updatedAtMs=:nowMs " +
        "WHERE " + DRAFT_KEY + " AND attempt=:attempt AND seq=:expectedSeq AND status='STREAMING'")
    abstract suspend fun interruptOwnedDraftAtSeq(
        ownerKey: String, bookId: String, sessionId: String, requestId: String,
        attempt: Int, expectedSeq: Int, reason: String, nowMs: Long,
    ): Int
    @Query("UPDATE vault_turn_drafts SET attempt=attempt+1, seq=0, status='STREAMING', errorReason='', " +
        "partialText=CASE WHEN :retry THEN '' ELSE partialText END, updatedAtMs=:nowMs WHERE " + DRAFT_KEY +
        " AND attempt=:attempt AND status IN ('INTERRUPTED','CONFLICT')")
    abstract suspend fun claimDraftAttempt(ownerKey: String, bookId: String, sessionId: String, requestId: String,
        attempt: Int, retry: Boolean, nowMs: Long): Int
    @Query("UPDATE vault_turn_drafts SET status='INTERRUPTED', seq=seq+1, errorReason='生成进程中断', updatedAtMs=:nowMs " +
        "WHERE ownerKey=:ownerKey AND status='STREAMING'")
    abstract suspend fun markStreamingDraftsInterruptedOnStartup(ownerKey: String, nowMs: Long): Int
    @Query("DELETE FROM vault_turn_drafts WHERE " + DRAFT_KEY + " AND status IN ('INTERRUPTED','CONFLICT')")
    abstract suspend fun deleteDraft(ownerKey: String, bookId: String, sessionId: String, requestId: String): Int
    @Query("DELETE FROM vault_turn_drafts WHERE " + DRAFT_KEY + " AND attempt=:attempt AND status='STREAMING'")
    abstract suspend fun deleteOwnedStreamingDraft(
        ownerKey: String, bookId: String, sessionId: String, requestId: String, attempt: Int,
    ): Int
    @Query(
        "SELECT requestId FROM vault_turn_drafts WHERE ownerKey=:ownerKey AND bookId=:bookId AND sessionId=:sessionId " +
            "AND status IN ('INTERRUPTED','CONFLICT') AND " + BLANK_PARTIAL + " AND expectedHeadMsgId!=:liveHeadMsgId",
    )
    abstract suspend fun listStaleEmptyDraftRequestIds(
        ownerKey: String, bookId: String, sessionId: String, liveHeadMsgId: String,
    ): List<String>
    @Query(
        "DELETE FROM vault_turn_drafts WHERE ownerKey=:ownerKey AND bookId=:bookId AND sessionId=:sessionId " +
            "AND status IN ('INTERRUPTED','CONFLICT') AND " + BLANK_PARTIAL + " AND expectedHeadMsgId!=:liveHeadMsgId",
    )
    abstract suspend fun deleteStaleEmptyDrafts(
        ownerKey: String, bookId: String, sessionId: String, liveHeadMsgId: String,
    ): Int
    @Query(
        "SELECT requestId FROM vault_turn_drafts WHERE ownerKey=:ownerKey AND bookId=:bookId AND sessionId=:sessionId " +
            "AND requestId!=:keepRequestId AND status IN ('INTERRUPTED','CONFLICT') " +
            "AND (expectedHeadMsgId=:supersededHeadMsgId OR " + BLANK_PARTIAL + ")",
    )
    abstract suspend fun listSupersededSessionDraftIds(
        ownerKey: String, bookId: String, sessionId: String, keepRequestId: String, supersededHeadMsgId: String,
    ): List<String>
    @Query(
        "DELETE FROM vault_turn_drafts WHERE ownerKey=:ownerKey AND bookId=:bookId AND sessionId=:sessionId " +
            "AND requestId!=:keepRequestId AND status IN ('INTERRUPTED','CONFLICT') " +
            "AND (expectedHeadMsgId=:supersededHeadMsgId OR " + BLANK_PARTIAL + ")",
    )
    abstract suspend fun deleteSupersededSessionDrafts(
        ownerKey: String, bookId: String, sessionId: String, keepRequestId: String, supersededHeadMsgId: String,
    ): Int

    @Transaction
    open suspend fun commitDraft(draft: VaultTurnDraftEntity, expected: VaultSessionEntity, next: VaultSessionEntity,
        messages: List<VaultMessageEntity>, radar: LocalStateEntity?): Boolean {
        val current = session(draft.bookId, draft.sessionId)
        val matches = owner(draft.bookId) == draft.ownerKey && current?.source == "local" &&
            current.headMsgId == draft.expectedHeadMsgId && current.historyEpoch == draft.expectedHistoryEpoch
        val updated = updateDraftProgress(draft.ownerKey, draft.bookId, draft.sessionId, draft.requestId,
            draft.attempt, draft.seq + 1, draft.partialText, if (matches) "COMMITTED" else "CONFLICT",
            if (matches) "" else "会话分支已变化", next.updatedAtMs)
        if (updated != 1 || !matches) return false
        insertMessages(messages)
        advance(next.copy(title = current.title, archived = current.archived, updatedAtMs = maxOf(next.updatedAtMs, current.updatedAtMs),
            model = if (current.model != expected.model) current.model else next.model))
        deleteSupersededSessionDrafts(draft.ownerKey, draft.bookId, draft.sessionId, draft.requestId, draft.expectedHeadMsgId)
        radar?.let { putState(it) }
        return true
    }
}
