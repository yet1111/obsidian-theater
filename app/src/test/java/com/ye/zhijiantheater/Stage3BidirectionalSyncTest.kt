package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.TheaterCacheLogic
import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.model.*
import com.ye.zhijiantheater.data.network.ChatStreamEvent
import com.ye.zhijiantheater.data.network.GatewaySyncClient
import com.ye.zhijiantheater.data.network.GatewayHttpException
import com.ye.zhijiantheater.data.savecore.*
import com.ye.zhijiantheater.data.vault.*
import com.ye.zhijiantheater.ui.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import java.io.File
import java.io.IOException
import java.io.InputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class Stage3BidirectionalSyncTest {
    @get:Rule val temp = TemporaryFolder()
    private val id = "bk_0123456789abcdef"
    private val project = "p"
    private val model = "relay:fixture:story"
    private val dao = ChapterDao(id)
    private val mac = Mac()
    private lateinit var vault: VaultRepository
    private lateinit var sid: String
    private val remoteId get() = "app_" + SaveCore.sha256Hex("$id\n$sid").take(12)
    private fun anchor(session: String) = TheaterCacheLogic.scopedKey("gw", TheaterCacheLogic.stateKey("anchor", project, session))

    private suspend fun start() {
        dao.book = dao.book.copy(legacyProjectId = project, title = "雨夜")
        mac.files = Json.decodeFromString(dao.currentArchiveSnapshot(id).filesJson)
        dao.putVaultState(LocalStateEntity("vault.owner.$id", "gw", 1))
        vault = standaloneTestVault(temp, dao, mac)
        sid = requireNotNull(vault.createLocalSession(id, "新章", model, "前情").session).id
        assertTrue(sid.matches(Regex("local_[0-9a-f]{12}")))
    }

    private suspend fun turn(text: String, mode: String = "normal", target: String? = null, user: String? = null) {
        val events = vault.streamLocalTurn(id, sid, text, model, mode = mode, targetMsgId = target, targetUserMsgId = user).toList()
        assertTrue(events.last().toString(), events.last() is ChatStreamEvent.Done)
    }

    @Test fun offlineBranchesAndTwoSavesFastForwardThenFollowMac() = runTest {
        start()
        turn("推门")
        val first = dao.listMessages(id, sid)
        turn("", "swipe", target = first.last().msgId)
        turn("敲门", "edit_last", user = first.first().msgId)
        turn("((存档))")
        val firstRev = dao.book.archiveRev
        val firstSave = dao.currentArchiveSnapshot(id)
        assertTrue(Json.decodeFromString<List<SyncPushTurnItem>>(firstSave.coveredTurnsJson).isNotEmpty())
        dao.putArchiveSnapshotAsHead(firstSave.copy(coveredTurnsJson = "[]"))
        turn("走进房间")
        turn("((存档))")
        val tip = dao.book.archiveRev
        val allNodes = dao.listMessages(id, sid)
        dao.putVaultState(LocalStateEntity(anchor(sid), "阅读位置", 7))
        assertEquals(2, vault.getSummary().pendingPushSaveCount)
        val report = vault.syncAll(false)
        assertEquals(emptyList<String>(), report.failedBooks)
        assertEquals(listOf("push", "push", "manifest", "bundle"), mac.calls)
        val (request, archiveRequest) = mac.pushes
        assertNull(request.archive)
        assertTrue(archiveRequest.sessions.isEmpty())
        assertEquals(allNodes.map { it.msgId to it.parentId }, request.sessions.single().nodes.map { it.id to it.parentId })
        assertEquals(listOf(firstRev, tip), requireNotNull(archiveRequest.archive).commits.map { it.expectedNewRev })
        assertEquals(tip, mac.rev)
        assertEquals("mac", dao.currentArchiveSnapshot(id).sourceDevice)
        assertNull(dao.findSession(id, sid))
        assertTrue(dao.listMessages(id, sid).isEmpty())
        assertNull(dao.vaultState("vault.lore.$id.$sid"))
        assertNull(dao.vaultState(anchor(sid)))
        assertEquals("阅读位置", dao.vaultState(anchor(remoteId))?.json)
        assertEquals("app", dao.findSession(id, remoteId)?.source)
        val h = Phase2SendOrchestratorTest.Harness(this)
        h.host.desiredSessionId = sid
        h.host.desiredSource = "local"
        VaultCoordinator(vault, h.host, {}, { _, _ -> }).refreshAfterSync(report.promotedSessions)
        assertEquals(remoteId, h.host.desiredSessionId)
        assertEquals("app", h.theater.activeSource)
        assertEquals(listOf(remoteId), h.loaded)
        val late = ReadingAnchor(3, 11, 9, first.first().msgId)
        assertTrue(vault.savePhoneReadingAnchor(project, sid, late))
        assertTrue(vault.savePhoneReadingAnchor(project, sid, late.copy(updatedAt = 8, firstVisibleOffset = 1)))
        assertEquals(late, Json.decodeFromString<ReadingAnchor>(requireNotNull(dao.vaultState(anchor(remoteId))).json))
        assertNull(dao.vaultState(anchor(sid)))

        // Exercise history recognition even if the local acknowledgement was lost.
        dao.putArchiveSnapshotAsHead(dao.currentArchiveSnapshot(id).copy(sourceDevice = "android"))
        mac.advance("Mac 续章")
        mac.pullOnly = true
        assertTrue(vault.syncAll(false).divergedArchiveBooks.isEmpty())
        assertTrue(vault.getSummary().divergedBooks.isEmpty())
        assertEquals(mac.rev, dao.currentArchiveSnapshot(id).rev)
        assertEquals(4, dao.book.version)
    }

    @Test fun interruptedPullPreservesWatermarkUntilTheExactRevisionRetires() = runBlocking {
        start()
        turn("初稿")
        turn("((存档))")
        mac.interrupt = true
        suspend fun disconnectedSync() {
            try { vault.syncAll(false); fail("expected disconnect") } catch (disconnected: IOException) { }
        }
        disconnectedSync()
        assertFalse(vault.getSummary().hasPendingPush)
        assertNotNull(dao.findSession(id, sid))
        disconnectedSync()
        assertEquals(2, mac.pushes.size)
        turn("断网续写")
        assertEquals(1, vault.getSummary().pendingPushSessionCount)
        mac.interrupt = false
        mac.afterPush = { vault.updateLocalSession(id, sid, "回传途中改名", null, null) }
        assertTrue(vault.syncAll(false).promotedSessions.isEmpty())
        assertEquals("回传途中改名", dao.findSession(id, sid)?.title)
        assertTrue(vault.getSummary().hasPendingPush)
        assertEquals(remoteId, vault.syncAll(false).promotedSessions.single().remoteSessionId)
        assertNull(dao.findSession(id, sid))
        assertFalse(vault.getSummary().hasPendingPush)
        assertNull(dao.vaultState(VaultPushLogic.sessionPrefix(id) + sid))
    }

    @Test fun forkPreservesBothSnapshotsExportsAndAdoptsAtomically() = runBlocking {
        start()
        val base = dao.book.archiveRev
        turn("手机原创")
        turn("((存档))")
        val phone = dao.currentArchiveSnapshot(id)
        mac.advance("Mac 分支")
        assertEquals(listOf(id), vault.syncAll(false).divergedArchiveBooks)
        val summary = vault.getSummary().divergedBooks.single()
        assertEquals(phone, dao.currentArchiveSnapshot(id))
        assertEquals(phone.rev, summary.phoneHeadRev)
        assertEquals(mac.rev, summary.macHeadRev)
        assertEquals(base, summary.baseRev)
        assertFalse(requireNotNull(dao.snapshot(id, mac.rev)).isHead)
        val newChapter = requireNotNull(vault.createLocalSession(id, "另起一章", model, "").session).id
        assertTrue(vault.syncAll(false).failedBooks.isEmpty())
        assertEquals(newChapter, mac.pushes.last().sessions.single().localSessionId)
        assertNull(mac.pushes.last().archive)
        val md = vault.exportDivergedArchive(id).content
        val files = Json.decodeFromString<Map<String, String>>(phone.filesJson)
        for (value in listOf(base, phone.rev, mac.rev, files.getValue("record.md"))) assertTrue(md.contains(value))
        val rich = VaultArchiveForkExporter.document(dao.book, summary,
            files + mapOf("state.json" to "{\"state\":2}", "cast_memory.json" to "{\"cast\":3}")).content
        assertTrue(rich.contains("关系状态.json\n\n```json\n{\"state\":2}\n```"))
        assertTrue(rich.contains("配角记忆.json\n\n```json\n{\"cast\":3}\n```"))
        assertTrue(vault.adoptMacArchiveHead(id))
        assertEquals(phone.copy(isHead = false, sourceDevice = "android_fork"), dao.snapshot(id, phone.rev))
        assertEquals(mac.rev, dao.currentArchiveSnapshot(id).rev)
        assertEquals(mac.rev, dao.book.archiveRev)
        assertTrue(vault.getSummary().divergedBooks.isEmpty())
        assertFalse(vault.adoptMacArchiveHead(id))
    }

    @Test fun gatewayPushUsesContractFieldsChecksIdentityAndRedactsUnknownErrors() = runBlocking {
        val request = SyncPushRequest(bookId = id)
        var body = """{"ok":true,"schemaVersion":1,"bookId":"$id","legacyProjectId":"p","gatewayId":"gw","sessions":[],"archive":null}"""
        var status = 200
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val sent = chain.request()
            assertEquals("POST", sent.method)
            assertEquals("/__app_api/sync/push", sent.url.encodedPath)
            val buffer = Buffer()
            requireNotNull(sent.body).writeTo(buffer)
            val wire = Json.parseToJsonElement(buffer.readUtf8()).jsonObject
            assertEquals(setOf("schemaVersion", "bookId", "sessions"), wire.keys)
            assertEquals(request, Json.decodeFromString<SyncPushRequest>(wire.toString()))
            Response.Builder().request(sent).protocol(Protocol.HTTP_1_1).code(status).message("response")
                .body(body.toResponseBody()).build()
        }.build()
        try {
            val client = GatewaySyncClient(MutableStateFlow("https://mac.invalid"), MutableStateFlow("gw"), http, Json)
            assertEquals(id, client.pushBook(request).bookId)
            body = body.replace("\"gw\"", "\"wrong\"")
            fun errorMessage() = assertThrows(GatewayHttpException::class.java) { runBlocking { client.pushBook(request) } }.message.orEmpty()
            assertTrue(errorMessage().contains("身份"))
            status = 409
            for (code in listOf("NODE_CONFLICT", "INVALID_PUSH_REQUEST", "OLD_VALUE_MISMATCH")) {
                body = """{"error":"$code"}"""
                assertTrue(errorMessage().contains(code))
            }
            body = """{"error":"secret-marker"}"""
            assertFalse(errorMessage().contains("secret-marker"))
        } finally { http.dispatcher.executorService.shutdown() }
    }

    @Test fun lostPushResponseRetriesAnAlreadyAppliedSave() = runBlocking {
        start()
        turn("第一次提交")
        turn("((存档))")
        mac.afterArchive = { mac.interrupt = true; throw IOException("回执丢失") }
        try { vault.syncAll(false); fail("expected disconnect") } catch (disconnected: IOException) { }
        val tip = dao.currentArchiveSnapshot(id)
        assertEquals(tip.rev, mac.rev)
        assertEquals(1, vault.getSummary().pendingPushSaveCount)
        mac.advance("回执丢失后 Mac 又前进")
        mac.interrupt = false
        assertTrue(vault.syncAll(false).failedBooks.isEmpty())
        assertEquals(mac.pushes[1], mac.pushes.last())
        assertEquals("mac", dao.snapshot(id, tip.rev)?.sourceDevice)
        assertEquals(mac.rev, dao.currentArchiveSnapshot(id).rev)
        assertFalse(vault.getSummary().hasPendingPush)
    }

    @Test fun pushBatchesHonorSessionAndUtf8ByteLimits() = runBlocking {
        val item = SyncPushSessionItem("local_000000000000", "", "", false, 1, 1, "", null, "", "", emptyList())
        val small = List(33) { item.copy(localSessionId = "local_" + it.toString(16).padStart(12, '0')) }
        val batches = VaultPushLogic.requests(id, small, emptyList()) { error("unexpected lookup") }
        assertEquals(listOf(32, 1), batches.map { it.sessions.size })
        val large = small.take(2).map { it.copy(recapSnapshot = "文".repeat(360_000)) }
        val split = VaultPushLogic.requests(id, large, emptyList()) { error("unexpected lookup") }
        assertEquals(large, split.flatMap { it.sessions })
        assertEquals(2, split.size)
        assertTrue(split.all { VaultPushLogic.encodeRequest(it).toByteArray().size <= 2 * 1024 * 1024 })
    }

    @Test fun invalidForkFilesPreserveTheHeadAndIndependentSessionWatermark() = runBlocking {
        start()
        turn("保留原文")
        turn("((存档))")
        val head = dao.currentArchiveSnapshot(id)
        val (chapter, request) = dao.pushRequests(id, "gw")
        dao.acknowledge(chapter, mac.pushBook(chapter), "gw")
        val markKey = VaultPushLogic.sessionPrefix(id) + sid
        val mark = requireNotNull(dao.vaultState(markKey))
        val result = SyncPushArchiveResult("DIVERGED", head.parentRev, head.rev, "wrong rev", 9,
            macFiles = mapOf("record.md" to "未经校验"))
        try {
            dao.acknowledge(request, SyncPushResponse(true, 1, "gw", id, project, emptyList(), result), "gw")
            fail("expected hash rejection")
        } catch (invalid: IllegalArgumentException) { }
        assertEquals(head, dao.currentArchiveSnapshot(id))
        assertNull(dao.fork(id))
        assertEquals(mark, dao.vaultState(markKey))
    }

    @Test fun pullOnlyDistinguishesAnAncestorFromARealFork() = runBlocking {
        start()
        mac.pullOnly = true
        turn("本机先行")
        turn("((存档))")
        val tip = dao.currentArchiveSnapshot(id)
        assertTrue(vault.syncAll(false).divergedArchiveBooks.isEmpty())
        assertEquals(tip, dao.currentArchiveSnapshot(id))
        assertEquals(1, vault.getSummary().pendingPushSaveCount)
        mac.advance("不同分支")
        assertEquals(listOf(id), vault.syncAll(false).divergedArchiveBooks)
        assertEquals(mac.rev, vault.getSummary().divergedBooks.single().macHeadRev)
        assertEquals(tip, dao.currentArchiveSnapshot(id))
        mac.pullOnly = false
        assertTrue(vault.syncAll(false).failedBooks.isEmpty())
        assertEquals(tip.rev, mac.pushes.last().archive?.commits?.last()?.expectedNewRev)
        assertTrue(vault.getSummary().divergedBooks.single().forkId.isNotEmpty())
    }

    @Test fun reconnectNoticeRepeatsOnlyAfterThePendingStateChanges() = runTest {
        start()
        val h = Phase2SendOrchestratorTest.Harness(this)
        coroutineScope {
            val uiScope = this
            val host = object : TheaterCoordinatorHost by h.host { override val scope = uiScope }
            val coordinator = VaultCoordinator(vault, host, {}, { _, _ -> })
            repeat(2) { coordinator.onGatewayConnected(); coroutineContext.job.children.toList().joinAll() }
            assertEquals(1, h.toasts.size)
            assertEquals(1, h.state.value.connection.vaultSummary.pendingPushSessionCount)
            turn("续写")
            turn("((存档))")
            coordinator.onGatewayConnected()
            coroutineContext.job.children.toList().joinAll()
            assertEquals(2, h.toasts.size)
            assertEquals(1, h.state.value.connection.vaultSummary.pendingPushSaveCount)
        }
    }

    private suspend fun seedChapter(count: Int, headIndex: Int = count - 1, text: String = "对白"): List<VaultMessageEntity> {
        val nodes = List(count) { index ->
            VaultMessageEntity(id, sid, "m_$index", count - index, if (index == 0) "" else "m_${index - 1}",
                if (index % 2 == 0) "user" else "assistant", text, sourceDevice = "android")
        }
        val local = requireNotNull(dao.findSession(id, sid))
        dao.replaceSessionMessages(local.copy(headMsgId = nodes[headIndex].msgId, messageCount = count), nodes.reversed())
        return nodes
    }

    @Test fun largeChapterPromotesOnlyAfterTheFinalTopologicalSlice() = runBlocking {
        start()
        val nodes = seedChapter(1001, headIndex = 499)
        val first = dao.sessionRequests(id, "gw").first()
        val stale = SyncPushSessionReceipt(sid, remoteId, nodes[499].msgId, nodes.size)
        dao.acknowledge(first, SyncPushResponse(true, 1, "gw", id, project, listOf(stale)), "gw")
        assertNull(dao.vaultState(VaultPushLogic.sessionPrefix(id) + sid))
        val report = vault.syncAll(false)
        assertTrue(report.failedBooks.isEmpty())
        val slices = mac.pushes.map { it.sessions.single() }
        assertEquals(listOf(500, 500, 1), slices.map { it.nodes.size })
        assertEquals(nodes.map { it.msgId }, slices.flatMap { it.nodes }.map { it.id })
        assertEquals(listOf("m_499", "m_999", "m_499"), slices.map { it.headMsgId })
        assertEquals(remoteId, report.promotedSessions.single().remoteSessionId)
        assertEquals(nodes.size, dao.listMessages(id, remoteId).size)
        assertNull(dao.findSession(id, sid))
    }

    @Test fun oversizedUtf8ChapterBisectsTopologicallyEvenBelow500Nodes() = runBlocking {
        start()
        seedChapter(6, headIndex = 1, text = "文".repeat(220_000))
        val requests = dao.sessionRequests(id, "gw")
        assertTrue(requests.size > 1)
        assertTrue(requests.all { VaultPushLogic.encodeRequest(it).toByteArray().size <= 2 * 1024 * 1024 })
        val slices = requests.map { it.sessions.single() }
        assertEquals((0..5).map { "m_$it" }, slices.flatMap { it.nodes }.map { it.id })
        assertTrue(slices.dropLast(1).all { it.headMsgId == it.nodes.last().id })
        assertEquals("m_1", slices.last().headMsgId)
    }

    @Test fun localSaveCoversOnlyTheLatest200StoryNodes() = runBlocking {
        start()
        val nodes = seedChapter(208)
        turn("((存档))")
        val snapshot = dao.currentArchiveSnapshot(id)
        assertEquals(nodes.takeLast(200).map { it.msgId }, Json.decodeFromString<List<String>>(snapshot.coveredTurnRefsJson))
        assertEquals(nodes.last().msgId, snapshot.coversUpToMsgId)
        assertTrue(vault.syncAll(false).failedBooks.isEmpty())
    }

    @Test fun concurrentMacContinuationPromotesToThePhoneForkAndRoutesLateAnchors() = runBlocking {
        start()
        turn("共同开头")
        mac.interrupt = true
        assertThrows(IOException::class.java) { runBlocking { vault.syncAll(false) } }
        mac.continueOnline()
        turn("手机续写")
        val head = requireNotNull(dao.findSession(id, sid)).headMsgId
        val expected = "app_f_" + SaveCore.sha256Hex("$id\n$sid\n$head").take(10)
        mac.interrupt = false
        assertEquals(expected, vault.syncAll(false).promotedSessions.single().remoteSessionId)
        assertEquals(mac.onlineHead, dao.findSession(id, remoteId)?.headMsgId)
        assertEquals(head, dao.findSession(id, expected)?.headMsgId)
        assertEquals(expected, vault.promotedSessionId(project, sid))
        assertTrue(vault.savePhoneReadingAnchor(project, sid, ReadingAnchor(1, 2, 3, head)))
        assertNotNull(dao.vaultState(anchor(expected)))
        assertNull(dao.vaultState(anchor(remoteId)))
    }

    @Test fun remoteAheadRequiresThePulledLocalHeadToExistAndBeLive() = runBlocking {
        start()
        turn("手机前缀")
        val local = requireNotNull(dao.findSession(id, sid))
        // The Mac has applied the prefix, but the phone lost the receipt.
        mac.pushBook(dao.sessionRequests(id, "gw").single())
        mac.continueOnline()
        mac.pulledNodes = { nodes -> nodes.filterNot { it.id == local.headMsgId } }
        assertTrue(vault.syncAll(false).promotedSessions.isEmpty())
        assertEquals(local, dao.findSession(id, sid))
        mac.pulledNodes = { nodes -> nodes.map { if (it.id == local.headMsgId) it.copy(tombstone = true) else it } }
        assertTrue(vault.syncAll(false).promotedSessions.isEmpty())
        assertEquals(local, dao.findSession(id, sid))
        mac.pulledNodes = { it }
        assertEquals(remoteId, vault.syncAll(false).promotedSessions.single().remoteSessionId)
        assertNull(dao.findSession(id, sid))
    }

    @Test fun archive422LeavesTheSavePendingWhileTheSameChapterPromotes() = runBlocking {
        start()
        turn("剧情")
        turn("((存档))")
        mac.rejectArchiveTip = dao.book.archiveRev
        val report = vault.syncAll(false)
        assertEquals(listOf(id), report.failedBooks)
        assertEquals(remoteId, report.promotedSessions.single().remoteSessionId)
        assertNull(dao.findSession(id, sid))
        assertEquals(1, vault.getSummary().pendingPushSaveCount)
        mac.rejectArchiveTip = null
        assertTrue(vault.syncAll(false).failedBooks.isEmpty())
        assertEquals(mac.rev, dao.book.archiveRev)
    }

    @Test fun over2048NodesDoesNotBlockTheIndependentArchiveRequest() = runBlocking {
        start()
        turn("已有剧情")
        turn("((存档))")
        val tip = dao.book.archiveRev
        seedChapter(2049)
        val report = vault.syncAll(false)
        assertEquals(listOf(id), report.failedBooks)
        assertTrue(report.promotedSessions.isEmpty())
        assertNotNull(dao.findSession(id, sid))
        assertTrue(mac.pushes.single().sessions.isEmpty())
        assertEquals(tip, mac.rev)
        assertEquals(0, vault.getSummary().pendingPushSaveCount)
    }

    @Test fun archiveByteSplitsCarryEachSlicesOwnTipFiles() = runBlocking {
        start()
        repeat(2) { turn("剧情$it"); turn("((存档))") }
        val rows = dao.inventory(id, "gw").chain.map { requireNotNull(dao.snapshot(id, it.rev)) }
        val padded = rows.map { it.copy(envelopeJson = it.envelopeJson + " ".repeat(1_100_000)) }
        val batches = VaultPushLogic.archiveRequests(id, padded) { error("unexpected lookup") }
        assertEquals(2, batches.size)
        for ((row, batch) in rows.zip(batches)) {
            assertTrue(VaultPushLogic.encodeRequest(batch).toByteArray().size <= 2 * 1024 * 1024)
            val archive = requireNotNull(batch.archive)
            assertEquals(row.rev, archive.commits.single().expectedNewRev)
            assertEquals(SaveCore.canonicalRev(archive.tipFiles), row.rev)
        }
    }

    @Test fun divergedPrefixDoesNotSuppressTheFinalSnapshotOrItsRetry() = runBlocking {
        start()
        repeat(17) { turn("第$it 幕"); turn("((存档))") }
        val tip = dao.currentArchiveSnapshot(id)
        mac.advance("Mac 分叉")
        mac.rejectArchiveTip = tip.rev
        assertEquals(listOf(id), vault.syncAll(false).failedBooks)
        assertEquals("", dao.fork(id)?.forkId)
        mac.rejectArchiveTip = null
        assertTrue(vault.syncAll(false).failedBooks.isEmpty())
        val archive = requireNotNull(mac.pushes.last().archive)
        assertEquals(Json.decodeFromString<Map<String, String>>(tip.filesJson), archive.tipFiles)
        assertEquals(tip.rev, archive.commits.single().expectedNewRev)
        assertEquals("fk_" + tip.rev.takeLast(16), dao.fork(id)?.forkId)
        assertEquals(0, vault.getSummary().pendingPushSaveCount)
    }

    @Test fun legacyAndroidHeadWithoutAnEnvelopeRemainsExportableAboveItsMacParent() = runBlocking {
        start()
        turn("历史剧情")
        turn("((存档))")
        val head = dao.currentArchiveSnapshot(id).copy(envelopeJson = "")
        dao.putArchiveSnapshotAsHead(head)
        assertEquals(listOf(id), vault.syncAll(false).divergedArchiveBooks)
        assertEquals(head.rev, vault.getSummary().divergedBooks.single().phoneHeadRev)
        assertTrue(vault.exportDivergedArchive(id).content.contains(head.rev))
        assertTrue(vault.adoptMacArchiveHead(id))
        assertEquals(mac.rev, dao.currentArchiveSnapshot(id).rev)
    }

    @Test fun legacyInventoryFindsThePhoneHeadEvenWhenTheBookAlreadyAdvertisesTheMacRev() = runBlocking {
        start()
        turn("旧版存档")
        turn("((存档))")
        val head = dao.currentArchiveSnapshot(id).copy(envelopeJson = "")
        dao.putArchiveSnapshotAsHead(head)
        mac.advance("本机尚未下载的 Mac 版本")
        dao.book = dao.book.copy(archiveRev = mac.rev)
        val fork = vault.getSummary().divergedBooks.single()
        assertEquals(head.rev, fork.phoneHeadRev)
        assertFalse(fork.macFilesAvailable)
        assertTrue(vault.exportDivergedArchive(id).content.contains(head.rev))
        assertEquals(listOf(id), vault.syncAll(false).divergedArchiveBooks)
        assertTrue(vault.adoptMacArchiveHead(id))
        assertEquals(mac.rev, dao.currentArchiveSnapshot(id).rev)
    }

    private inner class Mac : VaultSyncPort {
        lateinit var files: Map<String, String>
        val rev get() = SaveCore.canonicalRev(files)
        var version = 1
        var interrupt = false
        var pullOnly = false
        var afterPush: (suspend () -> Unit)? = null
        var afterArchive: (suspend () -> Unit)? = null
        var rejectArchiveTip: String? = null
        var onlineHead = ""
        var pulledNodes: (List<SyncPushNodeItem>) -> List<SyncPushNodeItem> = { it }
        val pushes = mutableListOf<SyncPushRequest>()
        val calls = mutableListOf<String>()
        private val sessions = linkedMapOf<String, SyncPushSessionItem>()
        private val history = mutableListOf<SyncArchiveHistoryItem>()

        override fun currentGatewayId() = "gw"

        fun advance(text: String) {
            val parent = rev
            files = files + ("record.md" to files.getValue("record.md") + "\n$text")
            version++
            history += SyncArchiveHistoryItem("mac", "op", parent, rev, version, "", emptyList(), "mac", version.toLong())
        }

        fun continueOnline() {
            val previous = sessions.getValue(remoteId)
            onlineHead = "m_mac"
            val next = previous.nodes.last().copy(id = onlineHead, parentId = previous.headMsgId, text = "Mac 续写")
            sessions[remoteId] = previous.copy(headMsgId = onlineHead, nodes = previous.nodes + next)
        }

        override suspend fun pushBook(request: SyncPushRequest): SyncPushResponse {
            if (pullOnly) return super.pushBook(request)
            calls += "push"
            pushes += request
            val receipts = request.sessions.map { s ->
                val primary = VaultPushLogic.remoteSessionId(id, s.localSessionId)
                val previous = sessions[primary]
                val behind = previous?.nodes.orEmpty().any { it.id == s.headMsgId }
                val fork = onlineHead.isNotEmpty() && !behind && s.nodes.none { it.id == onlineHead }
                val remote = if (fork) "app_f_" + SaveCore.sha256Hex("$id\n${s.localSessionId}\n${s.headMsgId}").take(10) else primary
                val merged = (sessions[remote]?.nodes.orEmpty() + s.nodes).associateBy { it.id }.values.toList()
                val head = if (onlineHead.isNotEmpty() && behind) onlineHead else s.headMsgId
                sessions[remote] = s.copy(headMsgId = head, nodes = merged)
                SyncPushSessionReceipt(s.localSessionId, remote, head, merged.size)
            }
            val archive = request.archive?.let { a ->
                val base = a.commits.first().baseRev
                val tip = a.commits.last().expectedNewRev
                if (tip == rejectArchiveTip) throw GatewayHttpException("HTTP 422 INVALID_PUSH_REQUEST")
                if (tip == rev || history.any { it.newRev == tip }) SyncPushArchiveResult("ALREADY_SYNCED", base, tip, rev, version)
                else if (base != rev) SyncPushArchiveResult("DIVERGED", base, tip, rev, version, forkId = "fk_" + tip.takeLast(16), macFiles = files)
                else {
                    for (c in a.commits) {
                        val turns = c.coveredTurns.map { SaveTurnRef(it.id, it.role, it.text) }
                        assertEquals(c.coveredTurnRefs, turns.map { it.id })
                        val save = SaveCore.applySaveProposal(SaveApplyRequest(id, BookArchetype.CLASSIC_DUAL, files,
                            turns, c.rawEnvelope, dao.book.playerName, dao.book.heroineName)) as SaveApplyResult.Success
                        assertEquals(c.expectedNewRev, save.newRev)
                        files = save.files
                        version = save.newVersion.toInt()
                        history += SyncArchiveHistoryItem(c.saveId, c.opId, c.baseRev, rev, version, c.coversUpToMsgId,
                            c.coveredTurnRefs, "mac", c.createdAtMs)
                    }
                    assertEquals(a.tipFiles, files)
                    SyncPushArchiveResult("FAST_FORWARD", base, tip, rev, version, a.commits.size)
                }
            }
            if (archive != null) afterArchive?.also { afterArchive = null }?.invoke()
            afterPush?.also { afterPush = null }?.invoke()
            return SyncPushResponse(true, 1, "gw", id, project, receipts, archive)
        }

        override suspend fun fetchManifest(bookId: String?, projectId: String?): SyncManifestResponse {
            calls += "manifest"
            if (interrupt) throw IOException("断网")
            val summaries = sessions.map { (remote, s) -> SyncManifestSession(remote, "app", s.title, s.model, s.archived,
                1, s.nodes.size, s.headMsgId, s.updatedAtMs, s.headMsgId) }
            val book = SyncManifestBook(id, project, "classic_dual", "", "雨夜", "", "", null, "", "", version,
                "", "", rev, emptyMap(), "", 0, "", "", emptyList(), summaries, "", "", "", false, emptyList(), version.toLong())
            return SyncManifestResponse(true, 1, "gw", 10, listOf(book), emptyList())
        }

        override suspend fun fetchBundle(request: SyncBundleQuery): SyncBundleResponse {
            calls += "bundle"
            val unchanged = request.sinceArchiveRev == rev
            val items = request.sessionIds.map { remote ->
                val s = sessions.getValue(remote)
                val messages = pulledNodes(s.nodes).map { n -> SyncBundleMessageItem(n.id, n.parentId, n.role, n.text, n.time, n.tsMs,
                    n.sourceDevice, n.isOoc, n.kind, n.tombstone, n.model, n.requestId, n.turnId, "", emptyList(), n.usage, n.saveSummary) }
                SyncBundleSessionItem(remote, "app", s.title, s.model, s.archived, 1, s.createdAtMs, s.updatedAtMs,
                    s.recapSnapshot, s.recapVersion, s.recapStoryDate, s.headMsgId, messages)
            }
            val novel = SyncBundleNovel("", "雨夜", "", "", null, "", "", version, "", "", "", "", "", false,
                JsonObject(emptyMap()), null, JsonArray(emptyList()), version.toLong())
            val empty = SyncBundleTextBlob("", false)
            return SyncBundleResponse(true, 1, "gw", 10, id, project, "classic_dual", novel, empty, empty,
                SyncBundleArchive(rev, unchanged, version, if (unchanged) emptyMap() else files, history.toList()),
                SyncBundleLore("", false, false, emptyList()), SyncBundleSessions(true, items))
        }

        override suspend fun downloadAssetBlob(downloadPath: String, expectedSha256: String,
            writeBlob: (String, InputStream) -> File): File = error("unexpected download")
        override suspend fun prepareRelayExport(profileIds: List<String>?): RelayExportPrepareResponse = error("unexpected export")
        override suspend fun claimRelayExport(exportToken: String, confirmPhrase: String): RelayExportClaimResponse = error("unexpected export")
    }
}
