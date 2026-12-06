package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.model.*
import com.ye.zhijiantheater.data.network.ChatStreamEvent
import com.ye.zhijiantheater.data.network.DuplicateChatRequestException
import com.ye.zhijiantheater.data.relay.DirectRelayClient
import com.ye.zhijiantheater.data.savecore.*
import com.ye.zhijiantheater.data.vault.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.toList
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.spec.SecretKeySpec

class StandaloneSessionAndSaveTest {
    @get:Rule val temp = TemporaryFolder()
    private val json = Json { ignoreUnknownKeys = true }
    private val model = "relay:p:test"
    private val files = mapOf("record.md" to "# 剧情\r\n状态版本：v1\r\n开头")
    private val base = SaveCore.canonicalRev(files)
    private fun node(id: String, role: String, parent: String, index: Int, turn: String = "t") =
        VaultMessageEntity("b", "s", id, index, parent, role, id, tsMs = index.toLong(), turnId = turn)

    @Test fun treeBoundariesVariantsAndCoverage() {
        val user = node("u", "user", "", 1)
        val a = node("a", "assistant", "u", 2)
        val edit = node("e", "user", "", 3)
        val b = node("b", "assistant", "e", 4)
        val c = node("c", "assistant", "u", 4)
        val next = node("next", "user", "a", 5)
        val save = node("save", "assistant", "c", 6).copy(kind = "save")
        val dead = c.copy(msgId = "dead", tombstone = true)
        val other = edit.copy(msgId = "other", turnId = "another")
        val all = listOf(next, dead, b, c, user, edit, a, other, save, b.copy(msgId = "outside", parentId = "other"))
        val tree = StandaloneSessionTreeLogic
        val chain = tree.resolveActiveChain(all, "c")
        assertEquals(listOf(user, c), chain)
        val projected = tree.projectMessagesWithVariants(all, chain, json).last()
        assertEquals(listOf("a", "b", "c"), projected.variants.map { it.id })
        assertEquals(listOf("u", "e", "u"), projected.variants.map { it.userText })
        assertEquals("c", projected.activeVariantId)
        assertNull(tree.resolveSwipeTarget(all, "save", "c"))
        assertNull(tree.resolveEditLastTarget(all, "save", "u"))
        assertNull(tree.resolveVariantSwitch(all, "c", "c", "outside", json))
        val switched = requireNotNull(tree.resolveVariantSwitch(all, "c", "c", "b", json))
        assertEquals("c", switched.response.msgId)
        assertEquals(user.msgId, switched.response.pairedUserMsgId)
        assertEquals(edit.text, switched.response.pairedUserText)
        assertEquals("b", switched.target.msgId)
        assertNull(tree.resolveEditLastTarget(all, "next", "u"))
        assertEquals(listOf(user, a), tree.resolveEditLastTarget(all, "next", "next")?.context)
        assertEquals(user, tree.resolveSwipeTarget(all, "c", "c")?.pairedUser)
        assertEquals(a, tree.resolveEditLastTarget(all, "a", "u")?.pairedAsst)
        assertEquals(all.filterNot { it.tombstone }.sortedBy { it.orderIndex }, tree.resolveActiveChain(all, "missing"))
        assertEquals(listOf("u", "c"), tree.resolveActiveChain(listOf(user.copy(parentId = "c"), c), "c").map { it.msgId })
        val snaps = listOf(
            VaultArchiveSnapshotEntity("b", "fork", coversUpToMsgId = "c"),
            VaultArchiveSnapshotEntity("b", "head", isHead = true, parentRev = "base", coversUpToMsgId = "outside"),
            VaultArchiveSnapshotEntity("b", "base", parentRev = "head", coversUpToMsgId = "u"),
        )
        assertEquals(listOf("u", "c"), tree.findUnarchivedCoveredTurns(chain, snaps.filterNot { it.isHead }).map { it.id })
        assertEquals(listOf("c"), tree.findUnarchivedCoveredTurns(tree.resolveActiveChain(all, "save"), snaps).map { it.id })
    }

    @Test fun commandAndArchiveMetadata() {
        for (command in listOf("((存档))", "((同步存档))", "(( 归档 ))", "（（存档））", "【OOC】同步归档", "归档", "（（同步存档))", "\uFEFF【OOC】\uFEFF存档")) {
            assertTrue(command, LocalSavePromptBuilder.isArchiveCommand(command))
        }
        for (text in listOf("[ooc]存档", "【ooc】存档", "同步归档", "请存档", "((存档))继续")) {
            assertFalse(text, LocalSavePromptBuilder.isArchiveCommand(text))
        }
        val rich = mapOf("state.json" to """{"state_version":4,"stage":3,"stage_label":"重逢","story_date":"周二"}""",
            "record.md" to "# 档案\r\n## 1 停点\r\n窗边\r\n\r\n## 2 关系与知情\r\n朋友\r\n\r\n## 3 有效安排\r\n- 拜访\r\n\r\n## 4 历史\r\n- 条目\r\n\r\n## 5 末条（勿重演）\r\n末句")
        val meta = LocalSavePromptBuilder.applyArchiveMetaToNovel(VaultNovelEntity("b", archetype = "rich_tri_v2"), rich, 4, 42, json)
        assertEquals("重逢", meta.stageLabel)
        assertEquals("窗边", meta.stopPoint)
        assertEquals("周二", meta.storyDate)
        assertEquals(3, meta.stage)
        assertEquals(4, meta.version)
        assertEquals(42L, meta.lastUpdatedMs)
        val moment = json.decodeFromString<StoryMoment>(requireNotNull(meta.momentJson))
        assertEquals(listOf("拜访"), moment.arrangements)
        assertEquals("末句", moment.lastTurnRaw)
        val normalized = LocalSavePromptBuilder.applyArchiveMetaToNovel(meta, rich.mapValues { (_, v) -> v.replace("\r\n", "\n") }, 4, 43, json)
        assertEquals(meta.archiveFileHashesJson, normalized.archiveFileHashesJson)
        assertEquals(SaveCore.canonicalRev(rich), meta.archiveRev)
    }

    private inner class Memory : StandaloneVaultStore {
        var book = VaultNovelEntity("b", archetype = "classic_dual", archiveRev = base, version = 1, stage = 0)
        val rows = mutableMapOf<String, VaultSessionEntity>()
        val nodes = mutableListOf<VaultMessageEntity>()
        val snapshots = mutableListOf(VaultArchiveSnapshotEntity("b", base, true, 1, json.encodeToString(files)))
        var radar = emptyMap<String, Int>()
        var conflict = false
        val drafts = object : MemoryCardDraftDao() {
            override suspend fun owner(bookId: String) = "gw"
            override suspend fun session(bookId: String, sessionId: String) = rows[sessionId]
            override suspend fun insertMessages(rows: List<VaultMessageEntity>) { nodes.addAll(rows) }
            override suspend fun advance(session: VaultSessionEntity) { rows[session.sessionId] = session }
            override suspend fun putState(row: LocalStateEntity) { radar = json.decodeFromString(row.json) }
        }
        override suspend fun novel(projectId: String, gatewayId: String) = book.takeIf { gatewayId == "gw" && projectId == "b" }
        override suspend fun session(bookId: String, sessionId: String) = rows[sessionId]
        override suspend fun sessions(bookId: String) = rows.values.toList()
        override suspend fun messages(bookId: String, sessionId: String) = nodes.filter { it.sessionId == sessionId }
        override suspend fun lore(bookId: String) = listOf(VaultLoreEntryEntity("b", "cat", keywordsJson = """["猫"]""", content = "窗边"))
        override suspend fun assets(bookId: String) = emptyList<VaultAssetEntity>()
        override suspend fun archiveHead(bookId: String) = snapshots.single { it.isHead }
        override suspend fun archiveSnapshots(bookId: String) = snapshots.toList()
        override suspend fun loreLastHitTurns(bookId: String, sessionId: String) = radar
        override suspend fun updateLocalSessionMeta(bookId: String, sessionId: String, title: String?, archived: Boolean?,
            model: String?, updatedAtMs: Long): Boolean {
            val row = rows[sessionId]?.takeIf { it.source == "local" } ?: return false
            rows[sessionId] = row.copy(title = title ?: row.title, archived = archived ?: row.archived,
                model = model ?: row.model, updatedAtMs = updatedAtMs)
            return true
        }
        override suspend fun writeSession(expected: VaultSessionEntity?, session: VaultSessionEntity,
            messages: List<VaultMessageEntity>, lastHitTurns: Map<String, Int>?) {
            check(expected == rows[session.sessionId])
            check(messages.none { incoming -> nodes.any { it.msgId == incoming.msgId } })
            nodes.addAll(messages)
            rows[session.sessionId] = session
            lastHitTurns?.let { radar = it }
        }
        override suspend fun commitLocalArchiveSave(bookId: String, expectedBaseRev: String, updatedNovel: VaultNovelEntity,
            newHead: VaultArchiveSnapshotEntity, updatedSession: VaultSessionEntity, saveMessages: List<VaultMessageEntity>): Boolean {
            if (conflict || book.archiveRev != expectedBaseRev || archiveHead(bookId).rev != expectedBaseRev) return false
            writeSession(rows[updatedSession.sessionId], updatedSession, saveMessages, null)
            snapshots.replaceAll { it.copy(isHead = false) }
            snapshots.add(newHead)
            book = updatedNovel
            return true
        }
    }

    private fun reply(text: String, reason: String = "stop") =
        """{"choices":[{"message":{"content":${JsonPrimitive(text)}},"finish_reason":${JsonPrimitive(reason)}}]}"""
            .toResponseBody("application/json".toMediaType())
    private fun envelope(id: String) =
        """{"schemaVersion":1,"opId":"$id","baseRev":"$base","finishReason":"stop","storyDate":"周三","recordPatch":{"stopPoint":"窗边","historyEntry":"相遇"},"opsCount":0,"ops":[]}"""

    private inner class Fixture(val store: Memory = Memory()) {
        var gateway = "gw"
        lateinit var engine: StandaloneVaultEngine
        lateinit var sid: String
        var provider: (Interceptor.Chain) -> ResponseBody = { reply("正文") }
        suspend fun start(effort: String = "off", protocol: String = "openai", maxTokens: Int? = null) {
            val codec = VaultAesGcmCodec(object : VaultSecretKeyProvider {
                override fun getOrCreateAesKey() = SecretKeySpec(ByteArray(32), "AES")
                override fun deleteKey() = Unit
            })
            val creds = VaultRelayCredentialStore(File(temp.newFolder(), "keys"), codec, json)
            creds.saveExportedCredentials(listOf(ExportedRelayCredential("p", "p", protocol, "https://relay.invalid",
                "fixture-secret-0123", "test", listOf("test"), effort, maxTokens = maxTokens, enabled = true)), "gw")
            val http = OkHttpClient.Builder().addInterceptor { chain ->
                val body = provider(chain)
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("ok")
                    .body(body).header("Content-Type", body.contentType().toString()).build()
            }.build()
            val ids = AtomicInteger()
            engine = StandaloneVaultEngine(store, creds, DirectRelayClient(http), json, { gateway }, store.drafts, { 42 },
                { "%012x".format(ids.incrementAndGet()) })
            sid = requireNotNull(engine.createLocalSession("b", "本地", model, "上回").session).id
        }
        suspend fun send(message: String, request: String, mode: String = "normal", a: String? = null, u: String? = null) =
            engine.streamLocalTurn("b", sid, message, model, request, mode = mode, targetMsgId = a, targetUserMsgId = u).toList()
    }

    @Test fun immutableChatRepairSaveAndDuplicate() = runBlocking {
        val f = Fixture()
        f.start()
        assertTrue(f.sid.matches(Regex("local_[0-9a-f]{12}")))
        assertTrue(f.engine.hasUsableRelays())
        val events = f.send("猫", "one")
        assertEquals("", (events.first() as ChatStreamEvent.Session).taskId)
        assertTrue(events.any { it is ChatStreamEvent.Status && it.stage == "tool" })
        val user = f.store.nodes.first()
        val first = f.store.nodes.last()
        f.send("", "two", "swipe", a = first.msgId)
        f.send("改写", "three", "edit_last", u = user.msgId)
        val before = f.store.nodes.toList()
        assertEquals(5, before.size)
        val response = f.engine.selectLocalSwipeVariant("b", f.sid, before.last().msgId, first.msgId)
        assertTrue(response.ok)
        assertEquals(before, f.store.nodes)
        val view = requireNotNull(f.engine.readStandaloneTheater("b", f.sid, "local", 1))
        assertTrue(view.canSend && view.hasMore)
        assertEquals(2, view.totalMessages)
        assertEquals(3, view.messages.single().variants.size)
        assertEquals(1, view.lore?.hitCount)
        var calls = 0
        f.provider = { chain ->
            if (++calls == 1) reply("invalid") else {
                val buf = Buffer()
                requireNotNull(chain.request().body).writeTo(buf)
                assertTrue(buf.readUtf8().contains("MALFORMED_ENVELOPE"))
                reply(envelope("save"))
            }
        }
        val done = f.send("((存档))", "save").last() as ChatStreamEvent.Done
        assertEquals(true, done.archiveUpdated)
        assertEquals(2, done.archiveVersion)
        assertEquals(2, calls)
        val head = f.store.archiveHead("b")
        assertEquals(f.store.book.archiveRev, head.rev)
        assertEquals(first.msgId, head.coversUpToMsgId)
        assertEquals(listOf(user.msgId, first.msgId), json.decodeFromString<List<String>>(head.coveredTurnRefsJson))
        assertEquals("窗边", f.store.book.stopPoint)
        assertEquals("周三", f.store.book.storyDate)
        assertEquals(before, f.store.nodes.take(5))
        assertEquals(false, (f.send("归档", "noop").last() as ChatStreamEvent.Done).archiveUpdated)
        assertEquals(2, calls)
        assertTrue(f.send("", "sealed", "swipe", a = first.msgId).last() is ChatStreamEvent.Error)
        try {
            f.send("猫", "one")
            fail("duplicate accepted")
        } catch (duplicate: DuplicateChatRequestException) {
            assertEquals("ALREADY_PROCESSED", duplicate.code)
        }
    }

    @Test fun saveRequestsCapReasoningAndVerifyOnlyPersistedAssistantNodes() = runBlocking {
        for (effort in listOf("medium", "high", "xhigh")) {
            val f = Fixture()
            f.start(effort)
            f.send("剧情", "story")
            f.provider = { chain ->
                val buffer = Buffer()
                requireNotNull(chain.request().body).writeTo(buffer)
                val request = json.parseToJsonElement(buffer.readUtf8()).jsonObject
                assertEquals("low", request.getValue("reasoning_effort").jsonPrimitive.content)
                reply(envelope("save"))
            }
            assertTrue(f.send("存档", "save").last() is ChatStreamEvent.Done)
            suspend fun status(request: String) = f.engine.getLocalRequestStatus("b", f.sid, request).status
            assertEquals("completed", status("story"))
            assertEquals("completed", status("save"))
            f.store.nodes.replaceAll { if (it.role == "assistant") it.copy(tombstone = true) else it }
            assertEquals("failed", status("save"))
            assertEquals("failed", status("absent"))
        }
    }

    @Test fun localSaveUsesEachProtocolsConfiguredTokenLimit() = runBlocking {
        for (protocol in listOf("openai", "gemini", "Anthropic")) for (limit in listOf(null, 128, 8192)) {
            val f = Fixture()
            f.start(protocol = protocol, maxTokens = limit)
            val user = node("u", "user", "", 0).copy(sessionId = f.sid)
            val assistant = node("a", "assistant", "u", 1).copy(sessionId = f.sid)
            f.store.nodes.addAll(listOf(user, assistant))
            f.store.rows[f.sid] = f.store.rows.getValue(f.sid).copy(headMsgId = "a", messageCount = 2)
            f.provider = { chain ->
                val buffer = Buffer()
                requireNotNull(chain.request().body).writeTo(buffer)
                val body = json.parseToJsonElement(buffer.readUtf8()).jsonObject
                val tokens = if (protocol == "gemini") body["generationConfig"]?.jsonObject?.get("maxOutputTokens") else body["max_tokens"]
                val expected = if (protocol == "Anthropic") maxOf(4096, limit ?: 4096) else limit
                assertEquals(protocol, expected, tokens?.jsonPrimitive?.int)
                val proposal = JsonPrimitive(envelope("save"))
                when (protocol) {
                    "gemini" -> """{"candidates":[{"content":{"parts":[{"text":$proposal}]},"finishReason":"STOP"}]}"""
                        .toResponseBody("application/json".toMediaType())
                    "Anthropic" -> """{"content":[{"type":"text","text":$proposal}],"stop_reason":"end_turn"}"""
                        .toResponseBody("application/json".toMediaType())
                    else -> reply(envelope("save"))
                }
            }
            assertTrue("$protocol $limit", f.send("((存档))", "save").last() is ChatStreamEvent.Done)
        }
    }

    @Test fun ordinaryOocUserIsExcludedFromStoryHistory() = runBlocking {
        val f = Fixture()
        f.start()
        f.send("((场外\n提问))", "ooc")
        assertTrue(f.store.nodes.first().isOoc)
        assertTrue(LocalPromptAssembler.history(f.store.nodes).isEmpty())
        assertFalse(StandaloneSessionTreeLogic.findUnarchivedCoveredTurns(f.store.nodes, emptyList()).any { it.role == "user" })
    }

    @Test fun failedSavesAndGatewaySwitchNeverCommit() = runBlocking {
        val f = Fixture()
        f.start()
        f.send("猫", "one")
        val initial = f.store.nodes.toList()
        val session = f.store.rows[f.sid]
        for (failure in listOf("length", "content_filter", "malformed", "opId", "conflict", "gateway")) {
            var calls = 0
            f.provider = {
                calls++
                when (failure) {
                    "length", "content_filter" -> reply("{}", failure)
                    "malformed" -> reply("{}")
                    "opId" -> reply(envelope("wrong"))
                    else -> reply(envelope("save"))
                }.also { if (failure == "gateway") f.gateway = "other" }
            }
            f.store.conflict = failure == "conflict"
            val err = f.send("存档", "save").last() as ChatStreamEvent.Error
            assertTrue(err.rolledBack)
            assertEquals(if (failure == "malformed") 2 else 1, calls)
            assertEquals(initial, f.store.nodes)
            assertEquals(session, f.store.rows[f.sid])
            assertEquals(base, f.store.book.archiveRev)
            assertEquals(1, f.store.snapshots.size)
        }
        assertFalse(f.engine.hasUsableRelays())
    }

    @Test fun upstreamErrorsEmptyOutputAndMissingProfileLeaveNoNodesOrRadar() = runBlocking {
        val f = Fixture()
        f.start()
        val before = f.store.rows.getValue(f.sid)
        f.provider = { throw AssertionError("unexpected HTTP request") }
        for (selection in listOf("cli", "relay:missing:test")) {
            val result = f.engine.streamLocalTurn("b", f.sid, "猫", selection, "test").toList()
            assertTrue((result.single() as ChatStreamEvent.Error).rolledBack)
        }
        f.provider = { reply("") }
        assertTrue((f.send("猫", "empty").last() as ChatStreamEvent.Error).rolledBack)
        f.provider = {
            ("data: {\"choices\":[{\"delta\":{\"content\":\"片段\"}}]}\n\n" +
                "event: error\ndata: {\"error\":{\"message\":\"fixture-secret-0123\"}}\n\n")
                .toResponseBody("text/event-stream".toMediaType())
        }
        val err = f.send("猫", "network").last() as ChatStreamEvent.Error
        assertTrue(err.rolledBack)
        assertTrue(err.interruptedDraft)
        assertFalse(err.message.contains("fixture-secret-0123"))
        f.provider = { reply("fixture-secret-0123") }
        val echo = f.send("猫", "echo")
        assertTrue((echo.last() as ChatStreamEvent.Error).rolledBack)
        assertFalse(echo.toString().contains("fixture-secret-0123"))
        f.provider = { f.gateway = "other"; reply("不应写入") }
        assertTrue((f.send("猫", "switched").last() as ChatStreamEvent.Error).rolledBack)
        assertEquals(before, f.store.rows[f.sid])
        assertTrue(f.store.nodes.isEmpty() && f.store.radar.isEmpty())
    }

    @Test fun richSaveCommitsValidatedFilesAndRejectsStaleBaseBeforeHttp() = runBlocking {
        val f = Fixture()
        val archive = mapOf("record.md" to "# 记录\n状态版本：v1\n\n## 1 停点\n旧\n\n## 2 关系与知情\n朋友\n\n" +
            "## 3 有效安排\n无\n\n## 4 历史\n- 第一天\n\n## 5 末条（勿重演）\n旧",
            "state.json" to """{"state_version":1,"stage":0,"stage_label":"初识","story_date":"周二"}""",
            "cast_memory.json" to """{"state_version":1,"actors":{}}""")
        val rev = SaveCore.canonicalRev(archive)
        f.store.book = f.store.book.copy(archetype = "rich_tri_v2", archiveRev = rev)
        f.store.snapshots[0] = f.store.snapshots[0].copy(rev = rev, filesJson = json.encodeToString(archive))
        f.start()
        f.send("问候", "first")
        val before = f.store.nodes.toList()
        f.store.book = f.store.book.copy(archiveRev = base)
        f.provider = { throw AssertionError("stale archive called relay") }
        assertTrue((f.send("存档", "rich").last() as ChatStreamEvent.Error).rolledBack)
        assertEquals(before, f.store.nodes)
        f.store.book = f.store.book.copy(archiveRev = rev)
        f.provider = {
            reply("""{"schemaVersion":1,"opId":"rich","baseRev":"$rev","finishReason":"stop","storyDate":"周三",
                "recordPatch":{"stopPoint":"重逢","historyEntry":"见面"},"opsCount":3,"ops":[
                {"target":"state","op":"set","field":"stage","oldValue":0,"value":1},
                {"target":"state","op":"set","field":"stage_label","oldValue":"初识","value":"朋友"},
                {"target":"state","op":"set","field":"story_date","oldValue":"周二","value":"周三"}]}""")
        }
        val done = f.send("存档", "rich").last() as ChatStreamEvent.Done
        assertEquals(true, done.archiveUpdated)
        val head = f.store.archiveHead("b")
        val saved = json.decodeFromString<Map<String, String>>(head.filesJson)
        assertEquals(archive.keys, saved.keys)
        assertEquals(SaveCore.canonicalRev(saved), head.rev)
        assertEquals(head.rev, f.store.book.archiveRev)
        assertEquals(rev, head.parentRev)
        assertEquals("rich", head.opId)
        assertEquals(1, f.store.book.stage)
        assertEquals("朋友", f.store.book.stageLabel)
        assertEquals("周三", f.store.book.storyDate)
        assertEquals("重逢", f.store.book.stopPoint)
    }

    @Test fun cancellationOwnsPartialCommitAndSessionSlot() = runBlocking {
        for (partial in listOf("", "部分正文")) withTimeout(8000) {
            val f = Fixture()
            f.start()
            val reading = CompletableDeferred<Unit>()
            f.provider = { chain ->
                val frames = Buffer()
                if (partial.isNotEmpty()) frames.writeUtf8("data: {\"choices\":[{\"delta\":{\"content\":\"$partial\"}}]}\n\n")
                object : ForwardingSource(frames) {
                    override fun read(sink: Buffer, byteCount: Long): Long {
                        if (frames.size > 0) return super.read(sink, byteCount)
                        reading.complete(Unit)
                        while (!chain.call().isCanceled()) Thread.sleep(5)
                        throw IOException("cancelled")
                    }
                }.buffer().asResponseBody("text/event-stream".toMediaType())
            }
            val delta = CompletableDeferred<Unit>()
            val events = async {
                val list = mutableListOf<ChatStreamEvent>()
                f.engine.streamLocalTurn("b", f.sid, "猫", model, "cancel").collect {
                    list.add(it)
                    if (it is ChatStreamEvent.Delta) delta.complete(Unit)
                }
                list
            }
            reading.await()
            if (partial.isNotEmpty()) delta.await()
            assertTrue((f.send("争用", "other").single() as ChatStreamEvent.Error).rolledBack)
            assertEquals("running", f.engine.getLocalRequestStatus("b", f.sid, "cancel").status)
            if (partial.isEmpty()) f.gateway = "other"
            assertTrue(f.engine.cancelLocalStream(f.sid).ok)
            assertEquals(ChatStreamEvent.Cancelled(f.sid, partial), events.await().last())
            assertEquals(if (partial.isEmpty()) 0 else 2, f.store.nodes.size)
            assertEquals(partial.isNotEmpty(), f.store.radar.isNotEmpty())
        }
    }

    @Test fun syncPruningOmitsLocalAndOfflineModeStaysReadonly() = runBlocking {
        val f = Fixture()
        f.start()
        val local = f.store.rows.getValue(f.sid)
        val remote = local.copy(sessionId = "app-id", source = "app")
        f.store.rows[remote.sessionId] = remote
        val manifest = SyncManifestBook("b", "", "classic_dual", "", "", "", "", 0, "", "", 1, "", "",
            base, emptyMap(), "", 0, "", "", emptyList(), emptyList(), "", "", "", false, emptyList(), 0)
        val delta = VaultReadModelMapper.computeBookDelta(manifest, f.store.book, emptyList(), listOf(local, remote)) { true }
        assertEquals(setOf(remote.sessionId), delta.removedSessionIds)
        assertFalse(f.engine.updateLocalSession("b", remote.sessionId, "改名").ok)
        val offline = VaultReadModelMapper.toOfflineTheater(f.store.book, emptyList(), listOf(local, remote), f.sid,
            null, { emptyList() }, emptyList(), json, 10)
        assertFalse(offline.canSend)
        assertTrue(offline.sessions.none { it.canSend })
        val standalone = requireNotNull(f.engine.readStandaloneTheater("b", remote.sessionId, null, 10))
        assertFalse(standalone.canSend)
        assertEquals(listOf(f.sid), standalone.sessions.filter { it.canSend }.map { it.id })
    }
}
