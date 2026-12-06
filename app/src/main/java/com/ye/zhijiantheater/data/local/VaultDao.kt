package com.ye.zhijiantheater.data.local

import com.ye.zhijiantheater.data.TheaterCacheLogic
import com.ye.zhijiantheater.data.model.*
import com.ye.zhijiantheater.data.savecore.SaveCore
import com.ye.zhijiantheater.data.vault.*
import kotlinx.serialization.encodeToString
import com.ye.zhijiantheater.data.toWirePatch
import kotlinx.serialization.json.*
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert

data class VaultUsageRow(val model: String, val usageJson: String, val tsMs: Long, val sessionId: String)

@Dao
abstract class VaultDao {
    @Transaction
    open suspend fun seedPrologueBook(novel: VaultNovelEntity, archive: VaultArchiveSnapshotEntity,
        session: VaultSessionEntity, opening: VaultMessageEntity, assets: List<VaultAssetEntity>,
        owner: LocalStateEntity, progress: LocalStateEntity) {
        val existing = findNovel(novel.bookId)
        if (existing == null) {
            upsertNovel(novel)
            putArchiveSnapshotAsHead(archive)
            replaceSessionMessages(session, listOf(opening))
            putVaultState(owner)
            putVaultState(progress)
        } else {
            check(vaultState(owner.stateKey)?.json == owner.json) { "书目归属已变化" }
            if (assets.any { it.assetKey == novel.coverBgAssetKey }) {
                val prefs = Json.parseToJsonElement(existing.prefsJson).jsonObject + ("bgEnabled" to JsonPrimitive(true))
                upsertNovel(existing.copy(bgEnabled = true, prefsJson = JsonObject(prefs).toString()))
            }
        }
        upsertAssets(assets)
    }

    @Transaction
    open suspend fun resetPrologueSession(owner: String, opening: VaultMessageEntity, progress: LocalStateEntity): Boolean {
        if (findOwnedNovel(opening.bookId, owner) == null) return false
        val session = findSession(opening.bookId, opening.sessionId) ?: return false
        replaceSessionMessages(session.copy(headMsgId = opening.msgId, turns = 0, messageCount = 1,
            updatedAtMs = progress.updatedAt), listOf(opening))
        putVaultState(progress)
        return true
    }

    @Transaction
    open suspend fun handOffPrologue(owner: String, bookId: String, sessionId: String, before: LocalStateEntity, after: LocalStateEntity) {
        check(findOwnedNovel(bookId, owner) != null && findSession(bookId, sessionId) != null)
        check(vaultState(before.stateKey) == before) { "序章进度已变化" }
        putVaultState(after)
    }

    @Transaction
    open suspend fun advancePrologue(owner: String, expected: VaultSessionEntity, next: VaultSessionEntity,
        messages: List<VaultMessageEntity>, before: LocalStateEntity, after: LocalStateEntity) {
        check(findOwnedNovel(expected.bookId, owner) != null && vaultState(before.stateKey) == before) { "序章进度已变化" }
        writeLocalSession(expected, next, messages, after)
    }

    @Query("UPDATE vault_novels SET prefsJson = :prefsJson, lastUpdatedMs = :updatedAtMs WHERE bookId = :bookId")
    abstract suspend fun updateNovelPrefsJson(bookId: String, prefsJson: String, updatedAtMs: Long)

    @Query("UPDATE vault_novels SET highlightsJson = :highlightsJson, lastUpdatedMs = :updatedAtMs WHERE bookId = :bookId")
    abstract suspend fun updateNovelHighlightsJson(bookId: String, highlightsJson: String, updatedAtMs: Long)

    @Query("""SELECT model, usageJson, tsMs, sessionId FROM vault_messages
        WHERE bookId = :bookId AND role = 'assistant' AND usageJson IS NOT NULL ORDER BY tsMs, sessionId, msgId""")
    abstract suspend fun listAssistantUsageRows(bookId: String): List<VaultUsageRow>

    @Transaction
    open suspend fun updateOwnedPref(projectId: String, owner: String, change: TheaterPrefChange, now: Long): Boolean {
        val novel = findOwnedNovel(projectId, owner) ?: return false
        val prefs = Json.parseToJsonElement(novel.prefsJson).jsonObject
        val merged = JsonObject(prefs + change.toWirePatch())
        val enabled = merged["bgEnabled"]?.jsonPrimitive?.booleanOrNull ?: novel.bgEnabled
        upsertNovel(novel.copy(prefsJson = merged.toString(), bgEnabled = enabled, lastUpdatedMs = now))
        return true
    }

    @Transaction
    open suspend fun updateOwnedHighlight(projectId: String, owner: String, item: HighlightItem, add: Boolean, now: Long): Boolean {
        val novel = findOwnedNovel(projectId, owner) ?: return false
        require(item.id.isNotBlank()) { "缺少珍藏 ID" }
        val rows = Json.parseToJsonElement(novel.highlightsJson).jsonArray.filterNot {
            ((it as? JsonObject)?.get("id") as? JsonPrimitive)?.content == item.id
        }
        val next = if (add) rows + Json.encodeToJsonElement(item) else rows
        updateNovelHighlightsJson(novel.bookId, JsonArray(next).toString(), now)
        return true
    }

    @Transaction
    open suspend fun ownedUsageRows(projectId: String, owner: String): List<VaultUsageRow>? =
        findOwnedNovel(projectId, owner)?.let { listAssistantUsageRows(it.bookId) }

    @Query("SELECT * FROM vault_novels ORDER BY lastUpdatedMs DESC, bookId")
    abstract suspend fun listNovels(): List<VaultNovelEntity>

    @Query("SELECT * FROM vault_novels WHERE bookId = :bookId")
    abstract suspend fun findNovel(bookId: String): VaultNovelEntity?

    @Query("SELECT * FROM vault_novels WHERE legacyProjectId = :legacyProjectId ORDER BY lastUpdatedMs DESC, bookId LIMIT 1")
    abstract suspend fun findNovelByLegacyProjectId(legacyProjectId: String): VaultNovelEntity?

    @Upsert
    abstract suspend fun upsertNovel(novel: VaultNovelEntity)

    @Query("SELECT * FROM vault_lore_entries WHERE bookId = :bookId ORDER BY priority DESC, entryId")
    abstract suspend fun listLoreEntries(bookId: String): List<VaultLoreEntryEntity>

    @Query("SELECT * FROM vault_lore_entries WHERE bookId = :bookId AND entryId = :entryId")
    abstract suspend fun findLoreEntry(bookId: String, entryId: String): VaultLoreEntryEntity?

    @Upsert
    abstract suspend fun upsertLoreEntries(entries: List<VaultLoreEntryEntity>)

    @Query("SELECT entryId FROM vault_lore_entries WHERE bookId = :bookId")
    protected abstract suspend fun loreIds(bookId: String): List<String>

    @Query("DELETE FROM vault_lore_entries WHERE bookId = :bookId AND entryId IN (:ids)")
    protected abstract suspend fun deleteLoreEntries(bookId: String, ids: List<String>)

    @Transaction
    open suspend fun pruneLoreEntries(bookId: String, retainedIds: Set<String>) {
        loreIds(bookId).filterNot(retainedIds::contains).chunked(DELETE_BATCH_SIZE).forEach {
            deleteLoreEntries(bookId, it)
        }
    }

    @Query("SELECT * FROM vault_sessions WHERE bookId = :bookId ORDER BY updatedAtMs DESC, sessionId")
    abstract suspend fun listSessions(bookId: String): List<VaultSessionEntity>

    @Query("SELECT * FROM vault_sessions WHERE bookId = :bookId AND sessionId = :sessionId")
    abstract suspend fun findSession(bookId: String, sessionId: String): VaultSessionEntity?

    @Query("SELECT sessionId FROM vault_sessions WHERE bookId = :bookId AND source != 'local'")
    protected abstract suspend fun sessionIds(bookId: String): List<String>

    @Query("DELETE FROM vault_messages WHERE bookId = :bookId AND sessionId IN (:ids)")
    protected abstract suspend fun deleteMessagesForSessions(bookId: String, ids: List<String>)

    @Query("DELETE FROM vault_sessions WHERE bookId = :bookId AND sessionId IN (:ids)")
    protected abstract suspend fun deleteSessions(bookId: String, ids: List<String>)

    @Transaction
    open suspend fun pruneSessions(bookId: String, retainedIds: Set<String>) {
        sessionIds(bookId).filterNot(retainedIds::contains).chunked(DELETE_BATCH_SIZE).forEach { ids ->
            deleteMessagesForSessions(bookId, ids)
            deleteSessions(bookId, ids)
        }
    }

    @Query("SELECT * FROM vault_messages WHERE bookId = :bookId AND sessionId = :sessionId ORDER BY orderIndex ASC, msgId")
    abstract suspend fun listMessages(bookId: String, sessionId: String): List<VaultMessageEntity>

    @Upsert
    abstract suspend fun upsertSession(session: VaultSessionEntity)

    @Upsert
    abstract suspend fun upsertMessages(messages: List<VaultMessageEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    protected abstract suspend fun insertImmutableMessages(messages: List<VaultMessageEntity>)

    @Transaction
    open suspend fun appendLocalMessagesAndAdvanceHead(session: VaultSessionEntity, newMessages: List<VaultMessageEntity>) {
        require(session.source == "local" && newMessages.all { it.bookId == session.bookId && it.sessionId == session.sessionId })
        if (newMessages.isNotEmpty()) insertImmutableMessages(newMessages)
        upsertSession(session)
    }

    @Transaction
    open suspend fun writeLocalSession(expected: VaultSessionEntity?, session: VaultSessionEntity,
        messages: List<VaultMessageEntity>, radar: LocalStateEntity?) {
        val current = findSession(session.bookId, session.sessionId)
        val merged = if (expected == null) {
            check(current == null)
            session
        } else {
            check(current?.source == "local" && current.headMsgId == expected.headMsgId && current.historyEpoch == expected.historyEpoch)
            session.copy(title = current.title, archived = current.archived,
                model = if (current.model != expected.model) current.model else session.model,
                updatedAtMs = maxOf(current.updatedAtMs, session.updatedAtMs))
        }
        appendLocalMessagesAndAdvanceHead(merged, messages)
        radar?.let { putVaultState(it) }
    }

    @Transaction
    open suspend fun updateLocalSessionMeta(bookId: String, sessionId: String, title: String?, archived: Boolean?,
        model: String?, updatedAtMs: Long): Boolean {
        val current = findSession(bookId, sessionId)?.takeIf { it.source == "local" } ?: return false
        upsertSession(current.copy(title = title ?: current.title, archived = archived ?: current.archived,
            model = model ?: current.model, updatedAtMs = maxOf(current.updatedAtMs, updatedAtMs)))
        return true
    }

    @Transaction
    open suspend fun commitLocalArchiveSave(bookId: String, expectedBaseRev: String, updatedNovel: VaultNovelEntity,
        newHead: VaultArchiveSnapshotEntity, updatedSession: VaultSessionEntity, saveMessages: List<VaultMessageEntity>): Boolean {
        val currentNovel = findNovel(bookId) ?: return false
        if (currentNovel.archiveRev != expectedBaseRev || currentArchiveSnapshot(bookId)?.rev != expectedBaseRev) return false
        require(updatedNovel.bookId == bookId && newHead.bookId == bookId && updatedSession.bookId == bookId &&
            newHead.rev == updatedNovel.archiveRev && newHead.parentRev == expectedBaseRev)
        val current = findSession(bookId, updatedSession.sessionId) ?: return false
        val parent = saveMessages.firstOrNull()?.parentId ?: return false
        if (current.source != "local" || current.historyEpoch != updatedSession.historyEpoch) return false
        if (current.headMsgId != parent) {
            val chain = StandaloneSessionTreeLogic.resolveActiveChain(listMessages(bookId, current.sessionId), current.headMsgId)
            if (chain.lastOrNull()?.msgId != parent) return false
        }
        clearArchiveHead(bookId)
        upsertArchiveSnapshot(newHead.copy(isHead = true))
        upsertNovel(currentNovel.withArchiveFrom(updatedNovel))
        fork(bookId)?.let { saveFork(updatedNovel, newHead, it.macHeadRev, it.macVersion, it.baseRev, "") }
        appendLocalMessagesAndAdvanceHead(updatedSession.copy(title = current.title, archived = current.archived, model = current.model), saveMessages)
        return true
    }

    @Query("DELETE FROM vault_messages WHERE bookId = :bookId AND sessionId = :sessionId")
    protected abstract suspend fun deleteSessionMessages(bookId: String, sessionId: String)

    @Transaction
    open suspend fun replaceSessionMessages(session: VaultSessionEntity, messages: List<VaultMessageEntity>) {
        require(messages.all { it.bookId == session.bookId && it.sessionId == session.sessionId })
        upsertSession(session)
        deleteSessionMessages(session.bookId, session.sessionId)
        upsertMessages(messages)
    }

    @Query("SELECT * FROM vault_archive_snapshots WHERE bookId = :bookId AND isHead = 1 LIMIT 1")
    abstract suspend fun currentArchiveSnapshot(bookId: String): VaultArchiveSnapshotEntity?

    @Query("SELECT rev FROM vault_archive_snapshots WHERE bookId = :bookId AND isHead = 1 LIMIT 1")
    abstract suspend fun currentArchiveRev(bookId: String): String?

    @Query("SELECT * FROM vault_archive_snapshots WHERE bookId = :bookId ORDER BY createdAtMs DESC, rev")
    abstract suspend fun listArchiveSnapshots(bookId: String): List<VaultArchiveSnapshotEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun insertMissingSnapshots(snapshots: List<VaultArchiveSnapshotEntity>)

    @Query("""UPDATE vault_archive_snapshots SET filesJson = :filesJson
        WHERE bookId = :bookId AND rev = :rev AND isHead = 0 AND filesJson = '{}'""")
    protected abstract suspend fun fillArchiveHistoryFiles(bookId: String, rev: String, filesJson: String)

    suspend fun putArchiveHistory(snapshots: List<VaultArchiveSnapshotEntity>) {
        insertMissingSnapshots(snapshots.map { it.copy(isHead = false) })
        for (snapshot in snapshots) {
            if (snapshot.filesJson != "{}") fillArchiveHistoryFiles(snapshot.bookId, snapshot.rev, snapshot.filesJson)
        }
    }

    @Upsert
    protected abstract suspend fun upsertArchiveSnapshot(snapshot: VaultArchiveSnapshotEntity)

    @Query("UPDATE vault_archive_snapshots SET isHead = 0 WHERE bookId = :bookId AND isHead = 1")
    protected abstract suspend fun clearArchiveHead(bookId: String)

    @Transaction
    open suspend fun putArchiveSnapshotAsHead(snapshot: VaultArchiveSnapshotEntity) {
        clearArchiveHead(snapshot.bookId)
        upsertArchiveSnapshot(snapshot.copy(isHead = true))
    }

    @Query("SELECT * FROM vault_assets WHERE bookId = :bookId ORDER BY assetKey")
    abstract suspend fun listAssets(bookId: String): List<VaultAssetEntity>

    @Query("""SELECT a.* FROM vault_assets AS a JOIN vault_novels AS n ON n.bookId = a.bookId
        WHERE n.legacyProjectId = :legacyProjectId AND a.fileParam = :fileParam
        ORDER BY n.lastUpdatedMs DESC, a.localReady DESC, a.bookId, a.assetKey LIMIT 1""")
    abstract suspend fun findAssetForLegacyFile(legacyProjectId: String, fileParam: String): VaultAssetEntity?

    @Upsert
    abstract suspend fun upsertAssets(assets: List<VaultAssetEntity>)

    // A download finishing after a manifest refresh must only mark its own digest ready.
    @Query("""UPDATE vault_assets SET localReady = :localReady
        WHERE bookId = :bookId AND assetKey = :assetKey AND sha256 = :sha256""")
    abstract suspend fun updateLocalReady(bookId: String, assetKey: String, sha256: String, localReady: Boolean): Int

    @Query("SELECT DISTINCT sha256 FROM vault_assets WHERE sha256 != '' UNION " +
        "SELECT DISTINCT avatarSha256 FROM vault_player_personas WHERE avatarSha256 != ''")
    protected abstract suspend fun referencedHashes(): List<String>
    suspend fun referencedSha256s(): Set<String> = referencedHashes().toSet()

    @Query("SELECT assetKey FROM vault_assets WHERE bookId = :bookId")
    protected abstract suspend fun assetKeys(bookId: String): List<String>

    @Query("DELETE FROM vault_assets WHERE bookId = :bookId AND assetKey IN (:keys)")
    protected abstract suspend fun deleteAssets(bookId: String, keys: List<String>)

    @Transaction
    open suspend fun pruneAssets(bookId: String, retainedKeys: Set<String>) {
        assetKeys(bookId).filterNot(retainedKeys::contains).chunked(DELETE_BATCH_SIZE).forEach {
            deleteAssets(bookId, it)
        }
    }

    @Query("DELETE FROM vault_messages WHERE bookId = :bookId")
    protected abstract suspend fun deleteBookMessages(bookId: String)

    @Query("DELETE FROM vault_sessions WHERE bookId = :bookId")
    protected abstract suspend fun deleteBookSessions(bookId: String)

    @Query("DELETE FROM vault_lore_entries WHERE bookId = :bookId")
    protected abstract suspend fun deleteBookLore(bookId: String)

    @Query("DELETE FROM vault_archive_snapshots WHERE bookId = :bookId")
    protected abstract suspend fun deleteBookArchives(bookId: String)

    @Query("DELETE FROM vault_assets WHERE bookId = :bookId")
    protected abstract suspend fun deleteBookAssets(bookId: String)

    @Query("DELETE FROM vault_novels WHERE bookId = :bookId")
    protected abstract suspend fun deleteNovelRow(bookId: String)

    @Transaction
    open suspend fun deleteBook(bookId: String) {
        deleteBookMessages(bookId)
        deleteBookSessions(bookId)
        deleteBookLore(bookId)
        deleteBookArchives(bookId)
        deleteBookAssets(bookId)
        deleteNovelRow(bookId)
        deleteVaultState(VaultPushLogic.forkKey(bookId))
        deleteVaultState("vault.owner.$bookId")
        for (prefix in listOf(VaultPushLogic.sessionPrefix(bookId), VaultPushLogic.promotedPrefix(bookId), "vault.lore.$bookId.")) {
            statesWithPrefix(prefix).forEach { deleteVaultState(it.stateKey) }
        }
    }

    @Query("SELECT COUNT(*) FROM vault_novels")
    abstract suspend fun countNovels(): Int

    @Upsert
    abstract suspend fun putVaultState(row: LocalStateEntity)

    @Query("SELECT * FROM local_state WHERE stateKey = :key")
    abstract suspend fun vaultState(key: String): LocalStateEntity?

    @Query("""SELECT n.* FROM vault_novels n JOIN local_state s ON s.stateKey = 'vault.owner.' || n.bookId
        WHERE s.json = :gatewayId ORDER BY n.lastUpdatedMs DESC, n.bookId""")
    abstract suspend fun listOwnedNovels(gatewayId: String): List<VaultNovelEntity>

    @Query("""SELECT n.* FROM vault_novels n JOIN local_state s ON s.stateKey = 'vault.owner.' || n.bookId
        WHERE s.json = :gatewayId AND (n.bookId = :id OR n.legacyProjectId = :id)
        ORDER BY n.lastUpdatedMs DESC, n.bookId LIMIT 1""")
    abstract suspend fun findOwnedNovel(id: String, gatewayId: String): VaultNovelEntity?

    @Query("DELETE FROM local_state WHERE stateKey = :key")
    abstract suspend fun deleteVaultState(key: String)

    @Query("SELECT * FROM local_state WHERE substr(stateKey, 1, length(:prefix)) = :prefix ORDER BY stateKey")
    abstract suspend fun statesWithPrefix(prefix: String): List<LocalStateEntity>

    @Query("SELECT rev, parentRev, sourceDevice, trim(envelopeJson) != '' AS hasEnvelope, isHead, version, filesJson != '{}' AS hasFiles FROM vault_archive_snapshots WHERE bookId = :id")
    abstract suspend fun archiveLinks(id: String): List<VaultArchiveLink>

    @Query("SELECT * FROM vault_archive_snapshots WHERE bookId = :id AND rev = :rev")
    abstract suspend fun snapshot(id: String, rev: String): VaultArchiveSnapshotEntity?

    @Query("SELECT DISTINCT msgId AS id, role, text FROM vault_messages WHERE bookId = :id AND msgId = :msg")
    abstract suspend fun coveredTurn(id: String, msg: String): List<SyncPushTurnItem>

    suspend fun fork(id: String) = vaultState(VaultPushLogic.forkKey(id))?.let { Json.decodeFromString<VaultArchiveForkSummary>(it.json) }

    private suspend fun marks(id: String): Map<String, VaultPushWatermark> {
        val prefix = VaultPushLogic.sessionPrefix(id)
        return statesWithPrefix(prefix).associate { it.stateKey.removePrefix(prefix) to Json.decodeFromString<VaultPushWatermark>(it.json) }
    }

    @Transaction
    open suspend fun inventory(id: String, gatewayId: String): VaultPushInventory {
        val novel = requireNotNull(findOwnedNovel(id, gatewayId))
        val storedFork = fork(id)
        val inventory = VaultPushLogic.inventory(novel, listSessions(id), marks(id), archiveLinks(id), storedFork)
        if (storedFork == null) inventory.fork?.let { putFork(it) }
        return inventory
    }

    @Transaction
    open suspend fun pushRequests(id: String, gatewayId: String) =
        sessionRequests(id, gatewayId) + archiveRequests(id, gatewayId)

    @Transaction
    open suspend fun sessionRequests(id: String, gatewayId: String): List<SyncPushRequest> {
        requireNotNull(findOwnedNovel(id, gatewayId))
        val sessions = VaultPushLogic.pendingSessions(listSessions(id), marks(id))
        return VaultPushLogic.sessionRequests(id, sessions.map { VaultPushLogic.session(it, listMessages(id, it.sessionId)) })
    }

    @Transaction
    open suspend fun archiveRequests(id: String, gatewayId: String): List<SyncPushRequest> {
        val rows = inventory(id, gatewayId).chain.map { requireNotNull(snapshot(id, it.rev)) }
        return VaultPushLogic.archiveRequests(id, rows) { coveredTurn(id, it).single() }
    }

    private suspend fun saveFork(novel: VaultNovelEntity, phone: VaultArchiveSnapshotEntity, macRev: String,
        version: Int?, baseRev: String, forkId: String) {
        val summary = VaultArchiveForkSummary(novel.bookId, novel.legacyProjectId.ifBlank { novel.bookId }, novel.title.ifBlank { novel.name },
            baseRev, phone.rev, macRev, phone.version, version, forkId, snapshot(novel.bookId, macRev)?.let { it.filesJson != "{}" } == true)
        putFork(summary)
    }

    private suspend fun putFork(summary: VaultArchiveForkSummary) {
        putVaultState(LocalStateEntity(VaultPushLogic.forkKey(summary.bookId), Json.encodeToString(summary), System.currentTimeMillis()))
    }

    @Transaction
    open suspend fun acknowledge(request: SyncPushRequest, response: SyncPushResponse, gatewayId: String) {
        val id = request.bookId
        val novel = requireNotNull(findOwnedNovel(id, gatewayId))
        VaultPushLogic.validate(request, response, gatewayId)
        val sent = request.sessions.associateBy { it.localSessionId }
        for (receipt in response.sessions) {
            val s = sent.getValue(receipt.localSessionId)
            val currentLocal = findSession(id, s.localSessionId) ?: continue
            if (s.headMsgId != currentLocal.headMsgId || s.precedingNodeCount + s.nodes.size != currentLocal.messageCount ||
                receipt.nodeCount < currentLocal.messageCount) continue
            // A more advanced Mac head is only a pull target until its messages prove inclusion.
            val mark = VaultPushWatermark(receipt.remoteSessionId, s.headMsgId, s.title, s.archived, s.model,
                currentLocal.messageCount, receipt.headMsgId)
            putVaultState(LocalStateEntity(VaultPushLogic.sessionPrefix(id) + s.localSessionId, Json.encodeToString(mark), System.currentTimeMillis()))
        }
        val result = response.archive ?: return
        if (result.status == "DIVERGED") {
            val current = requireNotNull(currentArchiveSnapshot(id))
            require(current.sourceDevice == "android" && current.rev != result.headRev)
            val old = snapshot(id, result.headRev) ?: VaultArchiveSnapshotEntity(id, result.headRev)
            val filesJson = if (result.macFiles.isEmpty()) old.filesJson else Json.encodeToString(result.macFiles)
            upsertArchiveSnapshot(old.copy(isHead = false, sourceDevice = "mac", version = result.version, filesJson = filesJson))
            val base = fork(id)?.takeIf { it.macHeadRev == result.headRev }?.baseRev ?: result.baseRev
            val forkId = result.forkId.takeIf { result.phoneHeadRev == current.rev }.orEmpty()
            saveFork(novel, current, result.headRev, result.version, base, forkId)
        } else {
            requireNotNull(request.archive).commits.forEach {
                val row = requireNotNull(snapshot(id, it.expectedNewRev))
                upsertArchiveSnapshot(row.copy(sourceDevice = "mac"))
            }
            deleteVaultState(VaultPushLogic.forkKey(id))
        }
    }

    @Transaction
    open suspend fun forkDocument(id: String, gatewayId: String): VaultArchiveDocument {
        val novel = requireNotNull(findOwnedNovel(id, gatewayId))
        val fork = requireNotNull(fork(id))
        val phone = requireNotNull(currentArchiveSnapshot(id))
        require(phone.sourceDevice == "android" && phone.rev == fork.phoneHeadRev)
        return VaultArchiveForkExporter.document(novel, fork, Json.decodeFromString(phone.filesJson))
    }

    @Transaction
    open suspend fun adoptMacArchiveHead(id: String, gatewayId: String): Boolean {
        val novel = findOwnedNovel(id, gatewayId) ?: return false
        val fork = fork(id) ?: return false
        val phone = currentArchiveSnapshot(id)?.takeIf { it.sourceDevice == "android" && it.rev == fork.phoneHeadRev } ?: return false
        val mac = snapshot(id, fork.macHeadRev)?.takeIf { it.filesJson != "{}" } ?: return false
        val files = Json.decodeFromString<Map<String, String>>(mac.filesJson)
        require(SaveCore.canonicalRev(files) == mac.rev)
        val macVer = fork.macVersion ?: mac.version ?: novel.version ?: 0
        val meta = LocalSavePromptBuilder.applyArchiveMetaToNovel(novel, files, macVer.toLong(),
            System.currentTimeMillis(), Json)
        upsertArchiveSnapshot(phone.copy(isHead = false, sourceDevice = "android_fork"))
        upsertArchiveSnapshot(mac.copy(isHead = true, sourceDevice = "mac", version = fork.macVersion ?: mac.version))
        upsertNovel(meta)
        deleteVaultState(VaultPushLogic.forkKey(id))
        return true
    }

    private fun anchorKey(gateway: String, project: String, session: String) =
        TheaterCacheLogic.scopedKey(gateway, TheaterCacheLogic.stateKey("anchor", project, session))

    private suspend fun saveNewerAnchor(anchor: LocalStateEntity) {
        if ((vaultState(anchor.stateKey)?.updatedAt ?: Long.MIN_VALUE) <= anchor.updatedAt) putVaultState(anchor)
    }

    suspend fun promotedSessionId(bookId: String, localId: String): String? {
        if (findSession(bookId, localId) != null) return null
        val remote = vaultState(VaultPushLogic.promotedPrefix(bookId) + localId)?.json
            ?: VaultPushLogic.remoteSessionId(bookId, localId)
        return remote.takeIf { findSession(bookId, it)?.source == "app" }
    }

    @Transaction
    open suspend fun savePhoneReadingAnchor(project: String, session: String, gateway: String, anchor: ReadingAnchor): Boolean {
        val novel = findOwnedNovel(project, gateway) ?: return false
        val target = if (findSession(novel.bookId, session)?.source == "local") session
            else promotedSessionId(novel.bookId, session) ?: return false
        saveNewerAnchor(LocalStateEntity(anchorKey(gateway, project, target), Json.encodeToString(anchor), anchor.updatedAt))
        return true
    }

    private suspend fun promoteSessions(id: String, gatewayId: String): List<VaultSessionPromotion> {
        val project = findNovel(id)?.let { it.legacyProjectId.ifBlank { it.bookId } } ?: return emptyList()
        return buildList {
            for ((sid, mark) in marks(id)) {
                val local = findSession(id, sid) ?: continue
                if (!mark.matches(local) || !Regex("local_[0-9a-f]{12}").matches(sid) ||
                    findSession(id, mark.remoteSessionId)?.source != "app") continue
                if (mark.headMsgId.isNotBlank() && listMessages(id, mark.remoteSessionId).none {
                        !it.tombstone && it.msgId == mark.headMsgId
                    }) continue
                putVaultState(LocalStateEntity(VaultPushLogic.promotedPrefix(id) + sid, mark.remoteSessionId, System.currentTimeMillis()))
                vaultState(anchorKey(gatewayId, project, sid))?.let {
                    saveNewerAnchor(it.copy(stateKey = anchorKey(gatewayId, project, mark.remoteSessionId)))
                    deleteVaultState(it.stateKey)
                }
                deleteSessionMessages(id, sid)
                deleteSessions(id, listOf(sid))
                deleteVaultState("vault.lore.$id.$sid")
                deleteVaultState(VaultPushLogic.sessionPrefix(id) + sid)
                add(VaultSessionPromotion(id, project, sid, mark.remoteSessionId))
            }
        }
    }

    @Transaction
    open suspend fun commitBundle(id: String, book: VaultBookWrite?, assets: List<VaultAssetEntity>,
        retainedSessions: Set<String>, gatewayId: String): VaultCommitResult {
        val owner = vaultState("vault.owner." + id)
        require(owner == null || owner.json == gatewayId) { "书目已绑定其他网关" }
        var diverged = false
        if (book != null) {
            val currentHead = currentArchiveSnapshot(id)
            val currentNovel = findNovel(id)
            val legacyHead = currentHead?.sourceDevice == "android" && currentHead.envelopeJson.isBlank()
            val protect = currentHead != null && currentHead.sourceDevice == "android" &&
                book.novel.archiveRev != currentHead.rev && (legacyHead || book.history.none { it.rev == currentHead.rev })
            val lineage = if (protect) VaultPushLogic.ancestry(archiveLinks(id)) else emptyList()
            val existingFork = if (protect) fork(id) else null
            diverged = protect && (legacyHead || lineage.none { it.parentRev == book.novel.archiveRev } ||
                existingFork?.let { it.macHeadRev == book.novel.archiveRev && it.forkId.isNotEmpty() } == true)
            upsertNovel(if (protect && currentNovel != null) book.novel.withArchiveFrom(currentNovel).copy(archiveRev = requireNotNull(currentHead).rev) else book.novel)
            upsertLoreEntries(book.lore)
            pruneLoreEntries(id, book.retainedLore)
            for ((session, messages) in book.sessions) {
                require(findSession(id, session.sessionId)?.source != "local" && session.source != "local") { "同步会话与本地会话冲突" }
                replaceSessionMessages(session, messages)
            }
            if (protect) {
                putArchiveHistory(listOfNotNull(book.head?.copy(sourceDevice = "mac")))
                if (diverged) {
                    val base = existingFork?.baseRev ?: lineage.takeWhile { it.sourceDevice == "android" }.last().parentRev
                    saveFork(book.novel, requireNotNull(currentHead), book.novel.archiveRev, book.novel.version,
                        base, existingFork?.takeIf { it.macHeadRev == book.novel.archiveRev }?.forkId.orEmpty())
                } else deleteVaultState(VaultPushLogic.forkKey(id))
            } else {
                if (currentHead?.sourceDevice == "android") {
                    for (link in VaultPushLogic.ancestry(archiveLinks(id)).takeWhile { it.sourceDevice == "android" }) {
                        val row = requireNotNull(snapshot(id, link.rev))
                        upsertArchiveSnapshot(row.copy(sourceDevice = "mac"))
                    }
                }
                book.head?.let { head ->
                    val existing = snapshot(id, head.rev)
                    putArchiveSnapshotAsHead(existing?.takeIf { it.filesJson != "{}" }?.copy(sourceDevice = "mac") ?: head.copy(sourceDevice = "mac"))
                }
                deleteVaultState(VaultPushLogic.forkKey(id))
            }
            putArchiveHistory(book.history)
            putVaultState(LocalStateEntity("vault.owner." + id, gatewayId, System.currentTimeMillis()))
        }
        pruneSessions(id, retainedSessions)
        upsertAssets(assets)
        pruneAssets(id, assets.mapTo(hashSetOf()) { it.assetKey })
        return VaultCommitResult(diverged, promoteSessions(id, gatewayId))
    }

    private companion object {
        const val DELETE_BATCH_SIZE = 900
    }
}
