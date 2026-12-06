package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.savecore.SaveCore
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

// Use the production DAO transaction bodies with in-memory tables and fail on unexpected queries.
internal class ChapterDao(private val bookId: String = "p", private val gateway: String = "gw") : VaultDao() {
    private val json = Json
    private val files = mapOf("record.md" to "# 剧情\n状态版本：v1\n开头")
    var book = VaultNovelEntity(bookId, archetype = "classic_dual", version = 1, archiveRev = SaveCore.canonicalRev(files))
    private val additionalBooks = mutableMapOf<String, VaultNovelEntity>()
    private val assets = mutableMapOf<Pair<String, String>, VaultAssetEntity>()
    val rows = mutableMapOf("synced" to VaultSessionEntity(bookId, "synced", "app"))
    val nodes = mutableListOf<VaultMessageEntity>()
    private val snapshots = mutableListOf(VaultArchiveSnapshotEntity(bookId, book.archiveRev, true, 1, json.encodeToString(files)))
    override suspend fun findOwnedNovel(id: String, gatewayId: String) = listOwnedNovels(gatewayId).find { it.bookId == id || it.legacyProjectId == id }
    override suspend fun updateNovelPrefsJson(bookId: String, prefsJson: String, updatedAtMs: Long) {
        findNovel(bookId)?.let { upsertNovel(it.copy(prefsJson = prefsJson, lastUpdatedMs = updatedAtMs)) }
    }
    override suspend fun updateNovelHighlightsJson(bookId: String, highlightsJson: String, updatedAtMs: Long) {
        findNovel(bookId)?.let { upsertNovel(it.copy(highlightsJson = highlightsJson, lastUpdatedMs = updatedAtMs)) }
    }
    override suspend fun listAssistantUsageRows(bookId: String) = nodes.filter { it.bookId == bookId && it.role == "assistant" }
        .mapNotNull { row -> row.usageJson?.let { VaultUsageRow(row.model, it, row.tsMs, row.sessionId) } }
    override suspend fun findNovel(bookId: String) = book.takeIf { it.bookId == bookId } ?: additionalBooks[bookId]
    override suspend fun upsertNovel(novel: VaultNovelEntity) { if (book.bookId == novel.bookId) book = novel else additionalBooks[novel.bookId] = novel }
    override suspend fun listSessions(bookId: String) = rows.values.filter { it.bookId == bookId }
    override suspend fun findSession(bookId: String, sessionId: String) = rows.values.find { it.bookId == bookId && it.sessionId == sessionId }
    override suspend fun upsertSession(session: VaultSessionEntity) {
        val key = rows.entries.find { it.value.bookId == session.bookId && it.value.sessionId == session.sessionId }?.key
            ?: if (session.sessionId in rows) "${session.bookId}:${session.sessionId}" else session.sessionId
        rows[key] = session
    }
    override suspend fun listMessages(bookId: String, sessionId: String) = nodes.filter { it.bookId == bookId && it.sessionId == sessionId }
    override suspend fun insertImmutableMessages(messages: List<VaultMessageEntity>) {
        check(messages.none { m -> nodes.any { it.bookId == m.bookId && it.sessionId == m.sessionId && it.msgId == m.msgId } })
        nodes.addAll(messages)
    }
    private val loreRows = mutableMapOf<Pair<String,String>,VaultLoreEntryEntity>()
    override suspend fun listLoreEntries(bookId: String) = loreRows.values.filter { it.bookId == bookId }
    override suspend fun listAssets(bookId: String) = assets.values.filter { it.bookId == bookId }
    val stateRows = mutableMapOf<String, LocalStateEntity>()
    override suspend fun vaultState(key: String) = stateRows[key]
    override suspend fun deleteVaultState(key: String) { stateRows.remove(key) }
    override suspend fun statesWithPrefix(prefix: String) = stateRows.values.filter { it.stateKey.startsWith(prefix) }
    override suspend fun archiveLinks(id: String) = snapshots.map { com.ye.zhijiantheater.data.vault.VaultArchiveLink(
        it.rev, it.parentRev, it.sourceDevice, it.envelopeJson.isNotBlank(), it.isHead, it.version, it.filesJson != "{}") }
    override suspend fun snapshot(id: String, rev: String) = snapshots.find { it.rev == rev }
    override suspend fun coveredTurn(id: String, msg: String) = nodes.filter { it.msgId == msg }.map {
        com.ye.zhijiantheater.data.model.SyncPushTurnItem(it.msgId, it.role, it.text)
    }.distinct()
    override suspend fun listArchiveSnapshots(bookId: String) = snapshots.toList()
    override suspend fun currentArchiveRev(bookId: String) = snapshots.singleOrNull { it.isHead }?.rev
    override suspend fun currentArchiveSnapshot(bookId: String) = snapshots.single { it.bookId == bookId && it.isHead }
    override suspend fun fillArchiveHistoryFiles(bookId: String, rev: String, filesJson: String) {
        snapshots.replaceAll { if (it.rev == rev && !it.isHead && it.filesJson == "{}") it.copy(filesJson = filesJson) else it }
    }
    override suspend fun clearArchiveHead(bookId: String) { snapshots.replaceAll { if (it.bookId == bookId) it.copy(isHead = false) else it } }
    override suspend fun upsertArchiveSnapshot(snapshot: VaultArchiveSnapshotEntity) {
        snapshots.removeAll { it.bookId == snapshot.bookId && it.rev == snapshot.rev }
        snapshots.add(snapshot)
    }
    override suspend fun listNovels() = error("Unexpected vault query")
    override suspend fun findNovelByLegacyProjectId(legacyProjectId: String) = error("Unexpected vault query")
    override suspend fun findLoreEntry(bookId: String, entryId: String) = error("Unexpected vault query")
    override suspend fun upsertLoreEntries(entries: List<VaultLoreEntryEntity>) { entries.forEach { loreRows[it.bookId to it.entryId] = it } }
    override suspend fun loreIds(bookId: String) = emptyList<String>()
    override suspend fun deleteLoreEntries(bookId: String, ids: List<String>) = error("Unexpected vault query")
    override suspend fun sessionIds(bookId: String) = rows.values.filter { it.source != "local" }.map { it.sessionId }
    override suspend fun deleteMessagesForSessions(bookId: String, ids: List<String>) { nodes.removeAll { it.sessionId in ids } }
    override suspend fun deleteSessions(bookId: String, ids: List<String>) { rows.keys.removeAll(ids.toSet()) }
    override suspend fun upsertMessages(messages: List<VaultMessageEntity>) { nodes.addAll(messages) }
    override suspend fun deleteSessionMessages(bookId: String, sessionId: String) { nodes.removeAll { it.bookId == bookId && it.sessionId == sessionId } }
    override suspend fun insertMissingSnapshots(snapshots: List<VaultArchiveSnapshotEntity>) {
        for (row in snapshots) if (this.snapshots.none { it.rev == row.rev }) this.snapshots.add(row)
    }
    override suspend fun findAssetForLegacyFile(legacyProjectId: String, fileParam: String) = assets.values.find { it.bookId == legacyProjectId && it.fileParam == fileParam }
    override suspend fun upsertAssets(assets: List<VaultAssetEntity>) { assets.forEach { this.assets[it.bookId to it.assetKey] = it } }
    override suspend fun updateLocalReady(bookId: String, assetKey: String, sha256: String, localReady: Boolean) = error("Unexpected vault query")
    override suspend fun referencedHashes() = emptyList<String>()
    override suspend fun assetKeys(bookId: String) = emptyList<String>()
    override suspend fun deleteAssets(bookId: String, keys: List<String>) = error("Unexpected vault query")
    override suspend fun deleteBookMessages(bookId: String) = error("Unexpected vault query")
    override suspend fun deleteBookSessions(bookId: String) = error("Unexpected vault query")
    override suspend fun deleteBookLore(bookId: String) = error("Unexpected vault query")
    override suspend fun deleteBookArchives(bookId: String) = error("Unexpected vault query")
    override suspend fun deleteBookAssets(bookId: String) = error("Unexpected vault query")
    override suspend fun deleteNovelRow(bookId: String) = error("Unexpected vault query")
    override suspend fun countNovels() = error("Unexpected vault query")
    override suspend fun putVaultState(row: LocalStateEntity) { stateRows[row.stateKey] = row }
    override suspend fun listOwnedNovels(gatewayId: String) = (listOf(book) + additionalBooks.values).filter { novel ->
        val owner = stateRows["vault.owner." + novel.bookId]?.json ?: gateway.takeIf { novel.bookId == book.bookId }
        owner == gatewayId
    }
}
