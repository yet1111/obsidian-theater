package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.local.*
import java.util.concurrent.ConcurrentHashMap

internal open class MemoryCardDraftDao(private val chapters: ChapterDao = ChapterDao(), private val gateway: String = "gw") : VaultM2Dao() {
    private val cards = mutableMapOf<String,VaultCharacterCardEntity>()
    private val drafts = ConcurrentHashMap<List<String>,VaultTurnDraftEntity>()
    private val VaultTurnDraftEntity.key get() = listOf(ownerKey, bookId, sessionId, requestId)
    override suspend fun insertNovel(novel: VaultNovelEntity) {
        check(chapters.findNovel(novel.bookId) == null)
        chapters.upsertNovel(novel)
    }
    override suspend fun insertCard(card: VaultCharacterCardEntity) { check(cards.putIfAbsent(card.bookId,card) == null) }
    override suspend fun findCard(bookId: String) = cards[bookId]
    override suspend fun insertLore(rows: List<VaultLoreEntryEntity>) = chapters.upsertLoreEntries(rows)
    override suspend fun insertArchive(snapshot: VaultArchiveSnapshotEntity) = chapters.putArchiveSnapshotAsHead(snapshot)
    override suspend fun insertSession(session: VaultSessionEntity) = chapters.upsertSession(session)
    override suspend fun advance(session: VaultSessionEntity) = chapters.upsertSession(session)
    override suspend fun insertMessages(rows: List<VaultMessageEntity>) = chapters.upsertMessages(rows)
    override suspend fun insertAssets(rows: List<VaultAssetEntity>) = chapters.upsertAssets(rows)
    override suspend fun insertOwner(row: LocalStateEntity) = chapters.putVaultState(row)
    override suspend fun putState(row: LocalStateEntity) = chapters.putVaultState(row)
    override suspend fun session(bookId: String, sessionId: String) = chapters.findSession(bookId, sessionId)
    override suspend fun owner(bookId: String) = chapters.vaultState("vault.owner." + bookId)?.json
        ?: gateway.takeIf { chapters.findOwnedNovel(bookId, gateway) != null }
    override suspend fun deleteCard(bookId: String) { cards.remove(bookId) }
    override suspend fun deleteDrafts(bookId: String) { drafts.values.removeIf { it.bookId == bookId } }
    override suspend fun findActiveDraft(ownerKey: String, bookId: String, sessionId: String) =
        drafts.values.filter { it.ownerKey == ownerKey && it.bookId == bookId && it.sessionId == sessionId && it.status != "COMMITTED" }
            .maxByOrNull { it.updatedAtMs }
    override suspend fun findActiveDraftPreferHead(ownerKey: String, bookId: String, sessionId: String, liveHeadMsgId: String) =
        drafts.values
            .filter { it.ownerKey == ownerKey && it.bookId == bookId && it.sessionId == sessionId && it.status != "COMMITTED" }
            .sortedWith(
                compareBy<VaultTurnDraftEntity> { if (it.expectedHeadMsgId == liveHeadMsgId) 0 else 1 }
                    .thenByDescending { it.updatedAtMs }
                    .thenBy { it.requestId },
            )
            .firstOrNull()
    override suspend fun listSessionRecoverableDrafts(ownerKey: String, bookId: String, sessionId: String) =
        drafts.values.filter {
            it.ownerKey == ownerKey && it.bookId == bookId && it.sessionId == sessionId &&
                it.status in setOf("INTERRUPTED", "CONFLICT")
        }
    override suspend fun findDraft(ownerKey: String, bookId: String, sessionId: String, requestId: String) =
        drafts[listOf(ownerKey, bookId, sessionId, requestId)]
    override suspend fun listActiveDraftSessionIds(bookId: String) = drafts.values
        .filter { it.bookId == bookId && it.status in setOf("STREAMING", "INTERRUPTED", "CONFLICT") }
        .map { it.sessionId }.distinct()
    override suspend fun listInterruptedOrStreamingDrafts(ownerKey: String) =
        drafts.values.filter { it.ownerKey == ownerKey && it.status in listOf("STREAMING","INTERRUPTED") }
    override suspend fun streamingOwners() = drafts.values.filter { it.status == "STREAMING" }.map { it.ownerKey }.distinct()
    override suspend fun upsertDraft(draft: VaultTurnDraftEntity) { drafts[draft.key] = draft }
    override suspend fun insertDraft(draft: VaultTurnDraftEntity) = if (drafts.putIfAbsent(draft.key, draft) == null) 1L else -1L
    override suspend fun updateDraftProgress(ownerKey: String, bookId: String, sessionId: String, requestId: String,
        attempt: Int, seq: Int, partialText: String, status: String, errorReason: String, updatedAtMs: Long): Int {
        val old = findDraft(ownerKey, bookId, sessionId, requestId) ?: return 0
        if (attempt != old.attempt || seq <= old.seq || old.status != "STREAMING") return 0
        return if (drafts.replace(old.key, old, old.copy(seq = seq, status = status, partialText = partialText,
                errorReason = errorReason, updatedAtMs = updatedAtMs))) 1 else 0
    }
    override suspend fun updateDraftProgressAndModel(
        ownerKey: String, bookId: String, sessionId: String, requestId: String,
        attempt: Int, seq: Int, partialText: String, status: String, errorReason: String,
        model: String, updatedAtMs: Long,
    ): Int {
        val old = findDraft(ownerKey, bookId, sessionId, requestId) ?: return 0
        if (attempt != old.attempt || seq <= old.seq || old.status != "STREAMING") return 0
        return if (drafts.replace(old.key, old, old.copy(seq = seq, status = status, partialText = partialText,
                errorReason = errorReason, model = model, updatedAtMs = updatedAtMs))) 1 else 0
    }
    override suspend fun interruptOwnedDraftAtSeq(
        ownerKey: String, bookId: String, sessionId: String, requestId: String,
        attempt: Int, expectedSeq: Int, reason: String, nowMs: Long,
    ): Int {
        val old = findDraft(ownerKey, bookId, sessionId, requestId) ?: return 0
        if (attempt != old.attempt || expectedSeq != old.seq || old.status != "STREAMING") return 0
        return if (drafts.replace(
                old.key, old, old.copy(seq = old.seq + 1, status = "INTERRUPTED", errorReason = reason, updatedAtMs = nowMs),
            )
        ) 1 else 0
    }
    override suspend fun claimDraftAttempt(ownerKey: String, bookId: String, sessionId: String, requestId: String,
        attempt: Int, retry: Boolean, nowMs: Long): Int {
        val old = findDraft(ownerKey, bookId, sessionId, requestId) ?: return 0
        if (attempt != old.attempt || old.status !in setOf("INTERRUPTED", "CONFLICT")) return 0
        return if (drafts.replace(old.key, old, old.copy(attempt = attempt + 1, seq = 0, status = "STREAMING",
                partialText = if (retry) "" else old.partialText, errorReason = "", updatedAtMs = nowMs))) 1 else 0
    }
    override suspend fun markStreamingDraftsInterruptedOnStartup(ownerKey: String, nowMs: Long): Int {
        var count = 0
        for (old in drafts.values) if (old.ownerKey == ownerKey && old.status == "STREAMING") {
            count += updateDraftProgress(ownerKey, old.bookId, old.sessionId, old.requestId, old.attempt, old.seq + 1,
                old.partialText, "INTERRUPTED", "生成进程中断", nowMs)
        }
        return count
    }
    override suspend fun deleteDraft(ownerKey: String, bookId: String, sessionId: String, requestId: String): Int {
        val old = findDraft(ownerKey,bookId,sessionId,requestId) ?: return 0
        return if (old.status in listOf("INTERRUPTED","CONFLICT") && drafts.remove(old.key,old)) 1 else 0
    }
    override suspend fun deleteOwnedStreamingDraft(
        ownerKey: String, bookId: String, sessionId: String, requestId: String, attempt: Int,
    ): Int {
        val old = findDraft(ownerKey, bookId, sessionId, requestId) ?: return 0
        return if (old.attempt == attempt && old.status == "STREAMING" && drafts.remove(old.key, old)) 1 else 0
    }
    override suspend fun listStaleEmptyDraftRequestIds(
        ownerKey: String, bookId: String, sessionId: String, liveHeadMsgId: String,
    ): List<String> = drafts.values
        .filter {
            it.ownerKey == ownerKey && it.bookId == bookId && it.sessionId == sessionId &&
                it.status in setOf("INTERRUPTED", "CONFLICT") && it.partialText.isBlank() &&
                it.expectedHeadMsgId != liveHeadMsgId
        }
        .map { it.requestId }
    override suspend fun deleteStaleEmptyDrafts(
        ownerKey: String, bookId: String, sessionId: String, liveHeadMsgId: String,
    ): Int {
        var count = 0
        for (old in drafts.values.toList()) {
            if (old.ownerKey == ownerKey && old.bookId == bookId && old.sessionId == sessionId &&
                old.status in setOf("INTERRUPTED", "CONFLICT") && old.partialText.isBlank() &&
                old.expectedHeadMsgId != liveHeadMsgId && drafts.remove(old.key, old)
            ) count++
        }
        return count
    }
    override suspend fun listSupersededSessionDraftIds(
        ownerKey: String, bookId: String, sessionId: String, keepRequestId: String, supersededHeadMsgId: String,
    ): List<String> = drafts.values
        .filter {
            it.ownerKey == ownerKey && it.bookId == bookId && it.sessionId == sessionId &&
                it.requestId != keepRequestId && it.status in setOf("INTERRUPTED", "CONFLICT") &&
                (it.expectedHeadMsgId == supersededHeadMsgId || it.partialText.isBlank())
        }
        .map { it.requestId }
    override suspend fun deleteSupersededSessionDrafts(
        ownerKey: String, bookId: String, sessionId: String, keepRequestId: String, supersededHeadMsgId: String,
    ): Int {
        var count = 0
        for (old in drafts.values.toList()) {
            if (old.ownerKey == ownerKey && old.bookId == bookId && old.sessionId == sessionId &&
                old.requestId != keepRequestId && old.status in setOf("INTERRUPTED", "CONFLICT") &&
                (old.expectedHeadMsgId == supersededHeadMsgId || old.partialText.isBlank()) &&
                drafts.remove(old.key, old)
            ) count++
        }
        return count
    }
}
