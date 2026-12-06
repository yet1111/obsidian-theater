package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.local.*
import java.util.concurrent.ConcurrentHashMap

internal class MemoryPromptReplayDao : VaultPromptReplayDao() {
    val sessions = ConcurrentHashMap<List<String>, VaultPromptSessionEntity>()
    val turns = ConcurrentHashMap<List<String>, VaultPromptTurnSnapshotEntity>()
    val drafts = ConcurrentHashMap<List<String>, VaultPromptDraftSnapshotEntity>()

    override suspend fun clearMemoryDrafts(owner: String, book: String, session: String) {
        drafts.values.removeIf { it.ownerKey == owner && it.bookId == book && it.sessionId == session }
    }
    override suspend fun deleteTurn(row: VaultPromptTurnSnapshotEntity) {
        turns.remove(listOf(row.ownerKey, row.bookId, row.sessionId, row.assistantMsgId))
    }

    override suspend fun findPromptSession(ownerKey: String, bookId: String, sessionId: String) =
        sessions[listOf(ownerKey, bookId, sessionId)]

    override suspend fun upsertPromptSession(row: VaultPromptSessionEntity) {
        sessions[listOf(row.ownerKey, row.bookId, row.sessionId)] = row
    }

    override suspend fun listTurnSnapshots(ownerKey: String, bookId: String, sessionId: String) =
        turns.values.filter { it.ownerKey == ownerKey && it.bookId == bookId && it.sessionId == sessionId }

    override suspend fun upsertTurnSnapshot(row: VaultPromptTurnSnapshotEntity) {
        turns[listOf(row.ownerKey, row.bookId, row.sessionId, row.assistantMsgId)] = row
    }

    override suspend fun findDraftSnapshot(ownerKey: String, bookId: String, sessionId: String, requestId: String) =
        drafts[listOf(ownerKey, bookId, sessionId, requestId)]

    override suspend fun upsertDraftSnapshot(row: VaultPromptDraftSnapshotEntity) {
        drafts[listOf(row.ownerKey, row.bookId, row.sessionId, row.requestId)] = row
    }

    override suspend fun deleteDraftSnapshot(ownerKey: String, bookId: String, sessionId: String, requestId: String) {
        drafts.remove(listOf(ownerKey, bookId, sessionId, requestId))
    }

    override suspend fun deleteBookPromptSessions(bookId: String) {
        sessions.values.removeIf { it.bookId == bookId }
    }

    override suspend fun deleteBookTurnSnapshots(bookId: String) {
        turns.values.removeIf { it.bookId == bookId }
    }

    override suspend fun deleteBookDraftSnapshots(bookId: String) {
        drafts.values.removeIf { it.bookId == bookId }
    }

    override suspend fun deleteSessionPromptRow(bookId: String, sessionId: String) {
        sessions.values.removeIf { it.bookId == bookId && it.sessionId == sessionId }
    }

    override suspend fun deleteSessionTurnSnapshots(bookId: String, sessionId: String) {
        turns.values.removeIf { it.bookId == bookId && it.sessionId == sessionId }
    }

    override suspend fun deleteSessionDraftSnapshots(bookId: String, sessionId: String) {
        drafts.values.removeIf { it.bookId == bookId && it.sessionId == sessionId }
    }

    override suspend fun deleteOwnerPromptSessions(ownerKey: String) {
        sessions.values.removeIf { it.ownerKey == ownerKey }
    }

    override suspend fun deleteOwnerTurnSnapshots(ownerKey: String) {
        turns.values.removeIf { it.ownerKey == ownerKey }
    }

    override suspend fun deleteOwnerDraftSnapshots(ownerKey: String) {
        drafts.values.removeIf { it.ownerKey == ownerKey }
    }
}
