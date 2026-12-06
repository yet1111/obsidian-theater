package com.ye.zhijiantheater.data.vault

import androidx.room.withTransaction
import com.ye.zhijiantheater.data.TheaterCacheLogic
import com.ye.zhijiantheater.data.backup.parseCacheState
import com.ye.zhijiantheater.data.local.LocalStateEntity
import com.ye.zhijiantheater.data.local.OfflineDb
import com.ye.zhijiantheater.data.prologue.PrologueCatalog
import com.ye.zhijiantheater.data.prologue.deletedPrologueKey
import com.ye.zhijiantheater.data.prologue.prologueProgressKey

/** Single source of truth for deleting an owned local vault book and all dependent records. */
internal suspend fun deleteOwnedVaultBook(
    db: OfflineDb,
    owner: String,
    project: String,
    nowMs: Long = System.currentTimeMillis(),
): Boolean = db.withTransaction {
    val novel = db.vaultDao().findOwnedNovel(project, owner) ?: return@withTransaction false
    val dao = db.vaultBackupDao()
    val id = novel.bookId
    val projects = setOf(id, novel.legacyProjectId.ifBlank { id })
    val scope = TheaterCacheLogic.scopedKey(owner, "")
    val keys = dao.stateKeys(scope)
        .filter { parseCacheState(it.removePrefix(scope))?.projectId in projects }
        .toMutableList()
    keys += "vault.owner.$id"
    keys += VaultPushLogic.forkKey(id)
    for (prefix in listOf(VaultPushLogic.sessionPrefix(id), VaultPushLogic.promotedPrefix(id))) {
        keys += dao.stateKeys(prefix)
    }
    for (p in projects) {
        for (kind in listOf("novel_model", "receipts")) keys += scope + TheaterCacheLogic.stateKey(kind, p)
        for (kind in listOf("send_notes", "send_options")) {
            keys += dao.stateKeys(scope + TheaterCacheLogic.stateKey(kind, p) + ":")
        }
    }
    for (session in dao.readSession(id)) {
        val radar = "vault.lore.$id.${session.sessionId}"
        if (dao.radarOwners(radar) == listOf(id)) keys += radar
        for (p in projects) keys += prologueProgressKey(owner, p, session.sessionId)
    }
    keys.distinct().chunked(400).forEach { dao.deleteStates(it) }
    dao.deleteCharacterCard(id)
    dao.deleteBookDrafts(owner, id)
    db.vaultPromptReplayDao().deleteAllForBook(id)
    db.vaultEpisodeDao().deleteAllForBook(owner, id)
    db.vaultCoreEventDao().deleteAllForBook(owner, id)
    db.vaultPersonaDao().deleteBinding(owner, id)
    dao.deleteMessage(id)
    dao.deleteSession(id)
    dao.deleteLoreEntry(id)
    dao.deleteArchiveSnapshot(id)
    dao.deleteAsset(id)
    dao.deleteNovel(id)
    val logical = novel.legacyProjectId.ifBlank { project }
    PrologueCatalog.find(logical)?.let { spec ->
        db.localStateDao().put(LocalStateEntity(deletedPrologueKey(owner, spec.bookId), "true", nowMs))
    }
    true
}
