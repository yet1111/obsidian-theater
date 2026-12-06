package com.ye.zhijiantheater.data.vault

import com.ye.zhijiantheater.data.local.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

interface StandaloneVaultStore {
    suspend fun novel(projectId: String, gatewayId: String): VaultNovelEntity?
    suspend fun session(bookId: String, sessionId: String): VaultSessionEntity?
    suspend fun sessions(bookId: String): List<VaultSessionEntity>
    suspend fun messages(bookId: String, sessionId: String): List<VaultMessageEntity>
    suspend fun lore(bookId: String): List<VaultLoreEntryEntity>
    suspend fun assets(bookId: String): List<VaultAssetEntity>
    suspend fun archiveHead(bookId: String): VaultArchiveSnapshotEntity?
    suspend fun archiveSnapshots(bookId: String): List<VaultArchiveSnapshotEntity>
    suspend fun loreLastHitTurns(bookId: String, sessionId: String): Map<String, Int>

    suspend fun updateLocalSessionMeta(bookId: String, sessionId: String, title: String?, archived: Boolean?,
        model: String?, updatedAtMs: Long): Boolean

    /** Compare the session read by the caller, append immutable nodes, then advance head and radar together. */
    suspend fun writeSession(expected: VaultSessionEntity?, session: VaultSessionEntity,
        messages: List<VaultMessageEntity> = emptyList(), lastHitTurns: Map<String, Int>? = null)
    suspend fun commitLocalArchiveSave(bookId: String, expectedBaseRev: String, updatedNovel: VaultNovelEntity,
        newHead: VaultArchiveSnapshotEntity, updatedSession: VaultSessionEntity, saveMessages: List<VaultMessageEntity>): Boolean
}

class RoomStandaloneVaultStore(private val dao: VaultDao, private val json: Json) : StandaloneVaultStore {
    override suspend fun novel(projectId: String, gatewayId: String) = dao.findOwnedNovel(projectId, gatewayId)
    override suspend fun session(bookId: String, sessionId: String) = dao.findSession(bookId, sessionId)
    override suspend fun sessions(bookId: String) = dao.listSessions(bookId)
    override suspend fun messages(bookId: String, sessionId: String) = dao.listMessages(bookId, sessionId)
    override suspend fun lore(bookId: String) = dao.listLoreEntries(bookId)
    override suspend fun assets(bookId: String) = dao.listAssets(bookId)
    override suspend fun archiveHead(bookId: String) = dao.currentArchiveSnapshot(bookId)
    override suspend fun archiveSnapshots(bookId: String) = dao.listArchiveSnapshots(bookId)

    private fun radarKey(bookId: String, sessionId: String) = "vault.lore.$bookId.$sessionId"
    override suspend fun loreLastHitTurns(bookId: String, sessionId: String): Map<String, Int> =
        dao.vaultState(radarKey(bookId, sessionId))?.let { json.decodeFromString<Map<String, Int>>(it.json) }.orEmpty()

    override suspend fun updateLocalSessionMeta(bookId: String, sessionId: String, title: String?, archived: Boolean?,
        model: String?, updatedAtMs: Long) = dao.updateLocalSessionMeta(bookId, sessionId, title, archived, model, updatedAtMs)

    override suspend fun writeSession(expected: VaultSessionEntity?, session: VaultSessionEntity,
        messages: List<VaultMessageEntity>, lastHitTurns: Map<String, Int>?) {
        val radar = lastHitTurns?.let { LocalStateEntity(radarKey(session.bookId, session.sessionId),
            json.encodeToString(it), session.updatedAtMs) }
        dao.writeLocalSession(expected, session, messages, radar)
    }

    override suspend fun commitLocalArchiveSave(bookId: String, expectedBaseRev: String, updatedNovel: VaultNovelEntity,
        newHead: VaultArchiveSnapshotEntity, updatedSession: VaultSessionEntity, saveMessages: List<VaultMessageEntity>) =
        dao.commitLocalArchiveSave(bookId, expectedBaseRev, updatedNovel, newHead, updatedSession, saveMessages)
}
