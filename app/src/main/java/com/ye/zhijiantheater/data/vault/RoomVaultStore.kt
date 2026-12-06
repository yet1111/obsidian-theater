package com.ye.zhijiantheater.data.vault

import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.model.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class RoomVaultStore(
    private val dao: VaultDao,
    private val promptReplay: VaultPromptReplayDao? = null,
    private val txRunner: VaultTransactionRunner = VaultTransactionRunner.DIRECT,
    private val drafts: VaultM2Dao? = null,
) : VaultStorePort {
    override suspend fun ownedBooks(gatewayId: String) = dao.listOwnedNovels(gatewayId).map { it.bookId }
    override suspend fun pushRequests(id: String, gatewayId: String) = dao.pushRequests(id, gatewayId)
    override suspend fun sessionRequests(id: String, gatewayId: String) = dao.sessionRequests(id, gatewayId)
    override suspend fun archiveRequests(id: String, gatewayId: String) = dao.archiveRequests(id, gatewayId)
    override suspend fun acknowledge(request: SyncPushRequest, response: SyncPushResponse, gatewayId: String) =
        dao.acknowledge(request, response, gatewayId)
    override suspend fun awaitingPull(id: String) = dao.statesWithPrefix(VaultPushLogic.sessionPrefix(id)).map {
        Json.decodeFromString<VaultPushWatermark>(it.json).remoteSessionId
    }
    override suspend fun commitWithPromotions(id: String, book: VaultBookWrite?, assets: List<VaultAssetEntity>,
        retainedSessions: Set<String>, gatewayId: String): VaultCommitResult = txRunner.run {
        val prefix = VaultPushLogic.sessionPrefix(id)
        val held = drafts?.listActiveDraftSessionIds(id).orEmpty().mapNotNull { dao.vaultState(prefix + it) }
        val result = try {
            held.forEach { dao.deleteVaultState(it.stateKey) }
            dao.commitBundle(id, book, assets, retainedSessions, gatewayId)
        } finally {
            held.forEach { dao.putVaultState(it) }
        }
        if (promptReplay != null) {
            result.promotedSessions.forEach { promptReplay.deleteAllForSession(it.bookId, it.localSessionId) }
            book?.sessions?.forEach { (session, _) -> promptReplay.deleteAllForSession(id, session.sessionId) }
        }
        result
    }
    override suspend fun novel(id: String, gatewayId: String): VaultNovelEntity? {
        val novel = dao.findOwnedNovel(id, gatewayId) ?: return null
        val headRev = dao.currentArchiveRev(id) ?: return novel
        return if (headRev == novel.archiveRev) novel else novel.copy(archiveRev = headRev)
    }
    override suspend fun lore(id: String) = dao.listLoreEntries(id)
    override suspend fun sessions(id: String) = dao.listSessions(id)
    override suspend fun assets(id: String) = dao.listAssets(id)
    override suspend fun commit(id: String, book: VaultBookWrite?, assets: List<VaultAssetEntity>,
        retainedSessions: Set<String>, gatewayId: String): Boolean =
        commitWithPromotions(id, book, assets, retainedSessions, gatewayId).diverged
    override suspend fun markReady(asset: VaultAssetEntity) {
        dao.updateLocalReady(asset.bookId, asset.assetKey, asset.sha256, true)
    }
    override suspend fun referencedSha256s() = dao.referencedSha256s()
    override suspend fun recordManifest(manifest: SyncManifestResponse) {
        dao.putVaultState(LocalStateEntity("vault.relays." + manifest.gatewayId, Json.encodeToString(manifest.relayProfiles),
            System.currentTimeMillis()))
    }
}
