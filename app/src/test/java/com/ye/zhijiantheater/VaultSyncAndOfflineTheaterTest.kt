package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.RepoResult
import com.ye.zhijiantheater.data.RepoSource
import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.network.GatewaySyncClient
import com.ye.zhijiantheater.data.network.GatewayHttpException
import com.ye.zhijiantheater.ui.TheaterLoadLogic
import com.ye.zhijiantheater.util.TheaterLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.encodeToString
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import com.ye.zhijiantheater.data.model.*
import com.ye.zhijiantheater.data.savecore.SaveCore
import com.ye.zhijiantheater.data.vault.*
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import javax.crypto.KeyGenerator
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VaultSyncAndOfflineTheaterTest {
    @get:Rule val temp = TemporaryFolder()
    private val json = Json { ignoreUnknownKeys = true }
    private val files = mapOf("record.md" to "开场\r\n")
    private val bookId = "bk_0123456789abcdef"
    private val gatewayId = "gw_test"
    private val bytes = "image fixture".toByteArray()
    private fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private fun asset(file: String, kind: String, hash: String) =
        SyncAssetItem(file, kind, file, file, "heroine", "image/png", hash, bytes.size.toLong(),
            "/__app_api/image?project=p&file=$file", if (kind == "scene") "sc_1" else "", "m", "剧照")
    private val portrait = asset("cover.png", "gallery", digest(bytes))
    private val scene = asset("scene:sc_1", "scene", digest("scene".toByteArray()))
    private fun lore(id: String, revision: String = id) = SyncBundleLoreEntry(id, "$id.md", id, "stage", 10, 2, 4,
        listOf("关键词"), listOf("表情"), emptyList(), 1.0, 1.0, "提醒", "正文 $revision", revision, revision, 60)
    private fun session(id: String, source: String = "app", revision: String = id) = SyncBundleSessionItem(id, source, id,
        "model", false, 1, 2, 3, "前情", 1, "周一", revision, listOf(message("a"), message("deleted").copy(tombstone = true), message("b")))
    private fun message(id: String) = SyncBundleMessageItem(id, "", "assistant", "原文 $id", "", 1, "mac", false, "", false,
        "", "", "", "v", listOf(MessageVariant(id = "v", text = "变体")), TokenUsage(total_tokens = 7), "")

    private inner class Remote : VaultSyncPort {
        var entries = listOf(lore("L1"), lore("L2"), lore("gone"))
        var items = listOf(session("a"), session("d", "desktop"))
        var assets = listOf(portrait, scene)
        var pinnedId = gatewayId
        var prepareId = gatewayId
        var claimId = gatewayId
        var switchDuringClaim: String? = null
        var omitted = emptySet<String>()
        var skipped = emptyList<SyncSkippedBook>()
        var agentsSha = "a"
        override fun currentGatewayId() = pinnedId
        var archiveRev = SaveCore.canonicalRev(files)
        var archiveFiles = files
        var loreHash = "first"
        var badImage = true
        var bundleFailure: Exception? = null
        var assetFailure: Exception? = null
        val queries = mutableListOf<SyncBundleQuery>()
        val downloads = mutableListOf<String>()
        val exportSteps = mutableListOf<String>()
        val profile = RelayProfile(id = "relay", name = "R", hasApiKey = true)
        fun book() = SyncManifestBook(bookId, "p", "classic_dual", "书", "标题", "女主", "我", 3, "阶段", "周一", 1,
            "停点", "下一章", archiveRev, emptyMap(), "g", 1, agentsSha, loreHash,
            entries.map { SyncManifestLoreEntry(it.entryId, it.file, it.title, it.category, it.priority, it.minStage,
                it.maxStage, it.contentSha256, it.metaSha256, it.sizeBytes) },
            items.map { SyncManifestSession(it.sessionId, it.source, it.title, it.model, it.archived, it.turns,
                it.messages.size, it.messages.lastOrNull()?.id.orEmpty(), it.updatedAtMs, it.contentSha256) },
            portrait.assetKey, "", portrait.assetKey, true, assets, 100)
        override suspend fun fetchManifest(bookId: String?, projectId: String?) =
            SyncManifestResponse(true, 1, gatewayId, 120, listOf(book()), listOf(profile), skipped)
        override suspend fun fetchBundle(request: SyncBundleQuery): SyncBundleResponse {
            bundleFailure?.let { throw it }
            queries += request
            val book = book()
            val novel = SyncBundleNovel("书", "标题", "女主", "我", 3, "阶段", "周一", 1, "停点", "下一章",
                portrait.assetKey, "", portrait.assetKey, true, buildJsonObject { put("fontFamily", "serif") },
                buildJsonObject {}, buildJsonArray {}, 100)
            val unchanged = request.sinceArchiveRev == archiveRev
            return SyncBundleResponse(true, 1, gatewayId, 120, book.bookId, "p", "classic_dual", novel,
                SyncBundleTextBlob("g", request.sinceGeminiSha256 == "g", "G".takeUnless { request.sinceGeminiSha256 == "g" }),
                SyncBundleTextBlob(agentsSha, agentsSha.isEmpty() || request.sinceAgentsSha256 == agentsSha,
                    "A".takeUnless { agentsSha.isEmpty() || request.sinceAgentsSha256 == agentsSha }),
                SyncBundleArchive(archiveRev, unchanged, 1, if (unchanged) emptyMap() else archiveFiles,
                    listOf(SyncArchiveHistoryItem("save", "op", "", archiveRev, 1, "b", listOf("b"), "mac", 100))),
                SyncBundleLore(loreHash, loreHash == request.sinceLoreManifestHash, true, entries.filter { it.entryId in request.loreIds }),
                SyncBundleSessions(true, items.filter { it.sessionId in request.sessionIds && it.sessionId !in omitted }), assets)
        }

        override suspend fun downloadAssetBlob(downloadPath: String, expectedSha256: String, writeBlob: (String, InputStream) -> File): File {
            assetFailure?.let { throw it }
            downloads += downloadPath
            val content = if (expectedSha256 == scene.sha256 && !badImage) "scene".toByteArray() else bytes
            return content.inputStream().use { writeBlob(expectedSha256, it) }
        }
        override suspend fun prepareRelayExport(profileIds: List<String>?): RelayExportPrepareResponse {
            exportSteps += "prepare"
            assertEquals(listOf(profile.id), profileIds)
            return RelayExportPrepareResponse(true, "token", 100, 60, "EXPORT_RELAY_KEYS_ONCE", listOf(profile), prepareId)
        }
        override suspend fun claimRelayExport(exportToken: String, confirmPhrase: String): RelayExportClaimResponse {
            exportSteps += "claim"
            assertEquals("token", exportToken)
            assertEquals("EXPORT_RELAY_KEYS_ONCE", confirmPhrase)
            switchDuringClaim?.let { pinnedId = it }
            return RelayExportClaimResponse(true, true, 2, listOf(ExportedRelayCredential("relay", "R", "openai",
                "https://example.invalid", "test-only-secret", "", emptyList(), "auto", enabled = true)), claimId)
        }
    }

    private inner class Store : VaultStorePort {
        var novel: VaultNovelEntity? = null
        val loreRows = mutableMapOf<String, VaultLoreEntryEntity>()
        val sessionRows = mutableMapOf<String, VaultSessionEntity>()
        val messages = mutableMapOf<String, List<VaultMessageEntity>>()
        val assetRows = mutableMapOf<String, VaultAssetEntity>()
        var head: VaultArchiveSnapshotEntity? = null
        var commits = 0
        override suspend fun novel(id: String, gatewayId: String) = novel
        override suspend fun lore(id: String) = loreRows.values.toList()
        override suspend fun sessions(id: String) = sessionRows.values.toList()
        override suspend fun assets(id: String) = assetRows.values.toList()
        override suspend fun commit(id: String, book: VaultBookWrite?, assets: List<VaultAssetEntity>,
            retainedSessions: Set<String>, gatewayId: String): Boolean {
            commits++
            if (book != null) {
                novel = book.novel
                loreRows.putAll(book.lore.associateBy { it.entryId })
                loreRows.keys.retainAll(book.retainedLore)
                for ((s, rows) in book.sessions) { sessionRows[s.sessionId] = s; messages[s.sessionId] = rows }
                book.head?.let { head = it }
            }
            sessionRows.keys.retainAll(retainedSessions)
            messages.keys.retainAll(retainedSessions)
            assetRows.clear()
            assetRows.putAll(assets.associateBy { it.assetKey })
            return false
        }
        override suspend fun markReady(asset: VaultAssetEntity) { assetRows[asset.assetKey] = asset.copy(localReady = true) }
        override suspend fun referencedSha256s() = assetRows.values.map { it.sha256 }.toSet()
        override suspend fun recordManifest(manifest: SyncManifestResponse) = Unit
    }

    private val remote = Remote()
    private val store = Store()
    private val blobs by lazy { VaultBlobStore(File(temp.root, "blobs")) }
    private val secretFile by lazy { File(temp.root, "relay_secrets.enc.json") }
    private val credentials by lazy {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        VaultRelayCredentialStore(secretFile, VaultAesGcmCodec(object : VaultSecretKeyProvider {
            override fun getOrCreateAesKey() = key
            override fun deleteKey() = Unit
        }), json)
    }
    private val engine by lazy { VaultSyncEngine(remote, store, blobs, credentials, json) }

    @Test fun syncKeepsAndroidHeadAndBookMetadataAfterLocalSave() = runBlocking {
        remote.entries = emptyList()
        remote.items = emptyList()
        remote.assets = emptyList()
        val dao = ChapterDao(bookId, gatewayId)
        val previous = dao.currentArchiveSnapshot(bookId)
        val sid = "local_s"
        val oldSession = VaultSessionEntity(bookId, sid, "local", headMsgId = "story")
        dao.upsertSession(oldSession)
        val files = mapOf("record.md" to "本机 v2")
        val rev = SaveCore.canonicalRev(files)
        val saved = dao.book.copy(archiveRev = rev, archiveFileHashesJson = "本机摘要", version = 2,
            stage = 4, stageLabel = "本机阶段", storyDate = "周三", stopPoint = "本机停点", momentJson = "{}", lastUpdatedMs = 110)
        val head = previous.copy(rev = rev, version = 2, filesJson = json.encodeToString(files),
            sourceDevice = "android", parentRev = previous.rev, coversUpToMsgId = "story")
        val node = VaultMessageEntity(bookId, sid, "save", parentId = "story", role = "assistant", kind = "save")
        assertTrue(dao.commitLocalArchiveSave(bookId, previous.rev, saved, head, oldSession.copy(headMsgId = "save"), listOf(node)))
        dao.putArchiveHistory(listOf(VaultArchiveSnapshotEntity(bookId, remote.archiveRev, sourceDevice = "mac")))
        val engine = VaultSyncEngine(remote, RoomVaultStore(dao), blobs, credentials, json)
        repeat(2) {
            val report = engine.syncAll(downloadAssets = false)
            assertEquals(listOf(bookId), report.divergedArchiveBooks)
            assertEquals(head, dao.currentArchiveSnapshot(bookId))
            assertEquals(saved.archiveRev, dao.book.archiveRev)
            assertEquals(saved.archiveFileHashesJson, dao.book.archiveFileHashesJson)
            assertEquals(saved.version, dao.book.version)
            assertEquals(saved.stage, dao.book.stage)
            assertEquals(saved.stageLabel, dao.book.stageLabel)
            assertEquals(saved.storyDate, dao.book.storyDate)
            assertEquals(saved.stopPoint, dao.book.stopPoint)
            assertEquals(saved.momentJson, dao.book.momentJson)
            assertEquals(saved.lastUpdatedMs, dao.book.lastUpdatedMs)
            assertEquals("G", dao.book.geminiMd)
            val branch = dao.listArchiveSnapshots(bookId).single { it.rev == remote.archiveRev }
            assertFalse(branch.isHead)
            assertEquals(remote.archiveFiles, json.decodeFromString<Map<String, String>>(branch.filesJson))
        }
    }

    @Test fun imageQueryAndInterceptorUseTheVerifiedDigest() = runBlocking {
        val path = "/__app_api/image?project=p&file=scene%3Asc_1&thumb=1"
        for (url in listOf(path, "https://mac:8789$path")) assertEquals("p" to "scene:sc_1", VaultReadModelMapper.parseImageQuery(url))
        for (url in listOf("file://mac$path", "/other?project=p&file=f", "/__app_api/image?project=p", "$path&file=x",
            "/__app_api/image?project=p&file=%2e%2e")) assertNull(VaultReadModelMapper.parseImageQuery(url))
        val file = blobs.writeVerifiedBlob(portrait.sha256, bytes.inputStream())
        val interceptor = VaultImageInterceptor { url -> file.takeIf { VaultReadModelMapper.parseImageQuery(url) != null } }
        val original = Any()
        assertEquals("vault_blob:" + file.name, interceptor.mapRequest(path, original) { actual, key -> assertEquals(file, actual); key })
        for (miss in listOf("elsewhere", file)) assertSame(original, interceptor.mapRequest(miss, original) { _, _ -> error("unexpected rewrite") })
    }

    @Test fun syncRetriesOnlyMissingImagesAndChangedRowsAndRejectsTamperedArchives() = runBlocking {
        val orphan = digest("unused".toByteArray())
        blobs.writeVerifiedBlob(orphan, "unused".byteInputStream())
        val first = engine.syncAll()
        assertEquals(1, first.syncedBooks)
        assertEquals(1, first.failedAssets)
        assertEquals(1, first.prunedBlobs)
        assertFalse(blobs.hasBlob(orphan))
        assertFalse(blobs.hasBlob(scene.sha256))
        assertEquals("正文 L1", store.loreRows["L1"]?.content)
        assertEquals("save", store.head?.saveId)
        remote.badImage = false
        assertEquals(1, engine.syncAll().downloadedAssets)
        assertTrue(store.assetRows.getValue(scene.assetKey).localReady)
        val commits = store.commits
        assertEquals(1, engine.syncAll().skippedBooks)
        assertEquals(commits, store.commits)
        assertEquals(1, remote.queries.size)
        assertEquals(3, remote.downloads.size)
        remote.entries = listOf(lore("L1", "updated"), lore("L2"))
        remote.items = listOf(session("a", revision = "a2"), session("d", "desktop"))
        remote.loreHash = "second"
        remote.assets = listOf(portrait)
        assertEquals(1, engine.syncAll().syncedBooks)
        val query = remote.queries.last()
        assertEquals(listOf("L1"), query.loreIds)
        assertEquals(listOf("a"), query.sessionIds)
        assertEquals("first", query.sinceLoreManifestHash)
        assertEquals("G", store.novel?.geminiMd)
        assertEquals("A", store.novel?.agentsMd)
        assertEquals(setOf("L1", "L2"), store.loreRows.keys)
        assertEquals("正文 updated", store.loreRows["L1"]?.content)
        assertFalse(blobs.hasBlob(scene.sha256))
        remote.archiveRev = SaveCore.canonicalRev(mapOf("record.md" to "legitimate change"))
        val before = store.commits
        assertEquals(listOf(bookId), engine.syncAll().failedBooks)
        assertEquals(before, store.commits)
        assertEquals(SaveCore.canonicalRev(files), store.head?.rev)
    }

    @Test fun offlineShelfSessionsLoreAndAssetsSurviveMalformedOptionalFields() = runBlocking {
        engine.syncAll(false)
        val novel = requireNotNull(store.novel)
        val newer = novel.copy(bookId = "new", legacyProjectId = "", lastUpdatedMs = 101)
        val shelf = VaultReadModelMapper.toOfflineBootstrap(listOf(novel, newer), mapOf(bookId to store.sessions(bookId)),
            mapOf(bookId to store.assets(bookId)), listOf(remote.profile), gatewayId)
        assertEquals(listOf("new", "p"), shelf.novels.map { it.id })
        assertEquals(portrait.downloadPath, shelf.novels.last().heroineAvatarUrl)
        assertEquals(portrait.downloadPath, shelf.novels.last().coverBgUrl)
        val broken = novel.copy(prefsJson = "{", momentJson = "[", highlightsJson = "x")
        val entries = store.lore(bookId).map { if (it.entryId == "L2") it.copy(minStage = 4) else it }
        suspend fun theater(id: String, source: String, limit: Int) = VaultReadModelMapper.toOfflineTheater(broken, entries,
            store.sessions(bookId), id, source, { store.messages.getValue(it) }, store.assets(bookId), json, limit)
        val t = theater("d", "desktop", 1)
        assertTrue(t.ok)
        assertFalse(t.canSend || t.isGenerating)
        assertTrue(t.activeTaskId.isEmpty() && t.sessions.none { it.canSend })
        assertEquals("d", t.activeSessionId)
        assertEquals(2, t.totalMessages)
        assertTrue(t.hasMore)
        assertEquals("b", t.messages.single().id)
        assertEquals("变体", t.messages.single().variants.single().text)
        assertEquals(7, t.messages.single().usage?.total_tokens)
        assertEquals(TheaterPrefs(), t.prefs)
        assertNull(t.moment)
        assertTrue(t.highlights.isEmpty())
        assertEquals(2, t.lore?.inStageCount)
        assertEquals(portrait.downloadPath, t.gallery.single().fullUrl)
        assertEquals("sc_1", t.scenes.single().id)
        val detail = VaultReadModelMapper.toOfflineLoreDetail(novel, entries.first(), json)
        assertEquals(entries.first().content, detail.content)
        assertEquals(listOf("关键词"), detail.keywords)
        assertEquals(listOf("a", "b"), theater("a", "app", 10).messages.map { it.id })
        store.messages["a"] = emptyList()
        assertEquals("前情", theater("a", "app", 10).recap?.text)
    }

    @Test fun largeBooksUseBoundedBatchesAndMetadataOnlyChangesRemainVisible() = runBlocking {
        remote.entries = (1..201).map { lore("entry_$it") }
        remote.items = (1..101).map { session("session_$it") }
        assertTrue(engine.syncAll(false).failedBooks.isEmpty())
        assertEquals(listOf(200, 1), remote.queries.filter { it.loreIds.isNotEmpty() }.map { it.loreIds.size })
        assertTrue(remote.queries.all { it.sessionIds.size <= 8 })
        assertEquals(remote.items.map { it.sessionId }, remote.queries.flatMap { it.sessionIds })
        assertEquals(201, store.loreRows.size)
        assertEquals(101, store.sessionRows.size)
        remote.items = remote.items.mapIndexed { i, item -> if (i == 0) item.copy(title = "重命名") else item }
        assertTrue(engine.syncAll(false).failedBooks.isEmpty())
        assertEquals(listOf("session_1"), remote.queries.last().sessionIds)
        assertEquals("重命名", store.sessionRows["session_1"]?.title)
    }

    @Test fun assetOnlyRemovalPrunesItsBlobWithoutAnotherBundle() = runBlocking {
        remote.badImage = false
        engine.syncAll()
        remote.assets = listOf(portrait)
        assertEquals(1, engine.syncAll().prunedBlobs)
        assertEquals(1, remote.queries.size)
        assertEquals(setOf(portrait.assetKey), store.assetRows.keys)
        assertTrue(blobs.hasBlob(portrait.sha256))
    }

    @Test fun offlineArbitrationPreservesFreshTailAndSupportsHistoryExpansion() {
        fun snapshot(count: Int, vararg timestamps: Long) = TheaterResponse(activeSessionId = "s",
            totalMessages = count, messages = timestamps.map { TheaterMessage(tsMs = it) })
        fun pick(cache: TheaterResponse?, vault: TheaterResponse?, limit: Int) =
            VaultReadModelMapper.pickFresherOfflineTheater(cache, vault, limit)
        val fresh = snapshot(5, 9, 3)
        val old = snapshot(4, 1, 2, 3, 4)
        assertEquals(RepoSource.ResponseCache, pick(fresh, old, 80)?.source)
        assertSame(fresh, pick(old, fresh, 2)?.data)
        val tied = snapshot(6, 4)
        assertSame(tied, pick(tied, old, 1)?.data)
        assertSame(old, pick(tied, old, 4)?.data)
        val otherOld = old.copy(activeSessionId = "other")
        val otherFresh = fresh.copy(activeSessionId = "other")
        assertSame(fresh, pick(fresh, otherOld, 2)?.data)
        assertSame(otherFresh, pick(old, otherFresh, 2)?.data)
        assertEquals(RepoSource.Vault, pick(null, old, 1)?.source)
        assertSame(fresh, pick(fresh, null, 80)?.data)
        assertNull(pick(null, null, 80))
    }

    @Test fun silentOfflineRefreshKeepsVisibleSessionUntilHistoryIsRequested() {
        val current = TheaterResponse(project = ProjectMeta(id = "p"), activeSessionId = "s", canSend = true)
        for (source in listOf(RepoSource.ResponseCache, RepoSource.Vault)) {
            val offline = RepoResult(current.copy(canSend = false), source)
            assertTrue(TheaterLoadLogic.keepVisibleTheater(true, offline.fromCache, null, current, "p", "s", source))
            assertEquals(
                source == RepoSource.ResponseCache,
                TheaterLoadLogic.keepVisibleTheater(true, offline.fromCache, 150, current, "p", "s", source),
            )
            assertFalse(TheaterLoadLogic.keepVisibleTheater(true, offline.fromCache, null, current, "p", "other", source))
            assertFalse(TheaterLoadLogic.keepVisibleTheater(true, offline.fromCache, null, current, "other", "s", source))
        }
        assertFalse(TheaterLoadLogic.keepVisibleTheater(true, false, null, current, "p", "s", RepoSource.Gateway))
    }

    @Test fun manifestDeletionPrunesSessionsAndMessagesWithoutFetchingABundle() = runBlocking {
        remote.assets = emptyList()
        engine.syncAll(false)
        assertTrue(store.messages.getValue("d").isNotEmpty())
        val retained = store.messages.getValue("a")
        remote.items = remote.items.filter { it.sessionId == "a" }
        assertEquals(1, engine.syncAll(false).syncedBooks)
        assertEquals(setOf("a"), store.sessionRows.keys)
        assertEquals(mapOf("a" to retained), store.messages)
        remote.items = emptyList()
        assertEquals(1, engine.syncAll(false).syncedBooks)
        assertTrue(store.sessionRows.isEmpty() && store.messages.isEmpty())
        assertEquals(1, remote.queries.size)
    }

    @Test fun syncFailureDiagnosticsContainExceptionClassAndOmitMessage() = runBlocking {
        val sensitive = "fixture-private-response-body"
        remote.assets = listOf(portrait)
        remote.assetFailure = java.io.IOException(sensitive)
        assertEquals(1, engine.syncAll().failedAssets)
        remote.items = listOf(session("a", revision = "updated"))
        remote.bundleFailure = IllegalStateException(sensitive)
        assertEquals(listOf(bookId), engine.syncAll().failedBooks)
        val log = TheaterLog.exportText()
        assertTrue(log.contains("asset_sync_failed errorClass=IOException"))
        assertTrue(log.contains("book_sync_failed errorClass=IllegalStateException"))
        assertFalse(log.contains(sensitive))
    }

    @Test fun deletingAgentsFileClearsPreviousBodyEvenWhenMarkedUnchanged() = runBlocking {
        engine.syncAll(false)
        assertEquals("A", store.novel?.agentsMd)
        remote.agentsSha = ""
        assertEquals(1, engine.syncAll(false).syncedBooks)
        val novel = requireNotNull(store.novel)
        assertNull(novel.agentsMd)
        assertEquals("G", novel.geminiMd)
        store.novel = novel.copy(agentsMd = "stale body from a previous sync")
        assertEquals(1, engine.syncAll(false).syncedBooks)
        assertNull(requireNotNull(store.novel).agentsMd)
    }

    @Test fun skippedDesktopCanRecoverWhileMissingAppSessionRejectsTheWholeBatch() = runBlocking {
        remote.skipped = listOf(SyncSkippedBook(legacyProjectId = "other"))
        remote.omitted = setOf("d")
        val first = engine.syncAll(false)
        assertEquals(1, first.skippedBooks)
        assertEquals(1, first.syncedBooks)
        assertEquals(setOf("a"), store.sessionRows.keys)
        remote.omitted = emptySet()
        assertEquals(1, engine.syncAll(false).syncedBooks)
        assertEquals(listOf("d"), remote.queries.last().sessionIds)
        remote.items = remote.items.map { it.copy(contentSha256 = "changed") }
        remote.omitted = setOf("a")
        assertEquals(listOf(bookId), engine.syncAll(false).failedBooks)
        assertEquals("d", store.sessionRows.getValue("d").contentSha256)
    }

    @Test fun gatewayClientChecksClaimTransportAndBothResponseIdentities() = runBlocking {
        val base = MutableStateFlow("http://192.168.1.5:8788")
        val pin = MutableStateFlow(gatewayId)
        var responseId = gatewayId
        val requests = mutableListOf<okhttp3.Request>()
        val query = SyncBundleQuery(bookId, null, null, null, null, emptyList(), emptyList())
        val bundle = json.parseToJsonElement(json.encodeToString(remote.fetchBundle(query))).jsonObject
        val withoutAssets = JsonObject(bundle - "assets").toString()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests.add(request)
            val body = when (request.url.pathSegments.last()) {
                "prepare" -> json.encodeToString(RelayExportPrepareResponse(true, "test", 0, 60,
                    "EXPORT_RELAY_KEYS_ONCE", emptyList(), responseId))
                "claim" -> json.encodeToString(RelayExportClaimResponse(true, true, 0, emptyList(), responseId))
                else -> withoutAssets
            }
            Response.Builder().protocol(Protocol.HTTP_1_1).code(200).message("OK").request(request)
                .body(body.toResponseBody()).build()
        }.build()
        val client = GatewaySyncClient(base, pin, http, json)
        fun rejected(block: suspend () -> Unit) = assertThrows(GatewayHttpException::class.java) { runBlocking { block() } }
        try {
            for (url in listOf(base.value, "http://localhost.example.invalid")) {
                base.value = url
                assertEquals("仅支持通过 HTTPS 或 USB 本地隧道导出密钥", rejected { client.prepareRelayExport() }.message)
                assertEquals("仅支持通过 HTTPS 或 USB 本地隧道导出密钥", rejected { client.claimRelayExport("test", "confirm") }.message)
            }
            assertTrue(requests.isEmpty())
            for (url in listOf("https://mac.invalid", "http://127.0.0.1:8788", "http://localhost", "http://[::1]")) {
                base.value = url
                assertTrue(client.prepareRelayExport().ok)
                assertTrue(client.claimRelayExport("test", "confirm").ok)
            }
            responseId = "other"
            assertEquals("金库网关身份不匹配", rejected { client.prepareRelayExport() }.message)
            assertEquals("金库网关身份不匹配", rejected { client.claimRelayExport("test", "confirm") }.message)
            assertTrue(client.fetchBundle(query).assets.isEmpty())
            assertEquals("1", requests.last().url.queryParameter("skipAssets"))
        } finally {
            http.dispatcher.executorService.shutdown()
        }
    }

    @Test fun exportRejectsGatewaySwitchAndMismatchedOrMissingResponseIdentityBeforeSaving() = runBlocking {
        fun rejected() {
            assertThrows(GatewayHttpException::class.java) { runBlocking { engine.exportRelayKeysOnce(listOf("relay")) } }
            assertFalse(secretFile.exists())
        }
        remote.prepareId = "other"
        rejected()
        assertEquals(listOf("prepare"), remote.exportSteps)
        remote.prepareId = gatewayId
        remote.claimId = ""
        rejected()
        remote.claimId = "other"
        rejected()
        remote.claimId = gatewayId
        remote.switchDuringClaim = "other"
        rejected()
        assertEquals(0, credentials.count(gatewayId))
        assertEquals(0, credentials.count("other"))
    }

    @Test fun explicitExportOnlyReturnsMaskedProfiles() = runBlocking {
        engine.syncAll(false)
        assertTrue(remote.exportSteps.isEmpty())
        val result = engine.exportRelayKeysOnce(listOf("relay"))
        assertEquals(listOf("prepare", "claim"), remote.exportSteps)
        assertEquals(1, result.count)
        assertFalse(result.toString().contains("test-only-secret"))
        assertFalse(secretFile.readText().contains("test-only-secret"))
        assertEquals("test-only-secret", credentials.decryptApiKey("relay", gatewayId))
        assertNull(credentials.decryptApiKey("relay"))
    }
}
