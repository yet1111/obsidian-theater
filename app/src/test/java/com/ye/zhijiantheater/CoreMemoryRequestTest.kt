package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.network.ChatStreamEvent
import com.ye.zhijiantheater.data.relay.*
import com.ye.zhijiantheater.data.vault.*
import com.ye.zhijiantheater.data.workspace.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.toList
import kotlinx.serialization.encodeToString
import com.ye.zhijiantheater.data.backup.*
import org.junit.Assert.*
import org.junit.Test

internal class CoreMemoryRequestTest : LocalPromptReplayFixture() {
    private val owner = "local:test"
    private val key = SessionScopeKey(owner, "book1", "s")

    @Test fun withdrawnEpochAfterBeginDraftCannotSendAnyHttpAndBusyGateRejectsManualWriter() = runBlocking {
        val books = ChapterDao("book1", owner)
        seedBook(books)
        books.nodes.addAll(episodeStory(1))
        books.upsertSession(VaultSessionEntity("book1", "s", "local", headMsgId = "a1"))
        val replay = MemoryPromptReplayDao()
        val (http, posts) = httpClient { _, _ -> sseBody("正文") }
        val (_, creds) = createEngine(books, replay, http)
        val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val client = DirectRelayClient(http, json)
            val memory = EpisodeMemoryEngine(MemoryEpisodeDao(), books, replay, VaultTransactionRunner.DIRECT,
                WorkspaceHolder(Workspace.Local("test")), background, creds, client, MemoryCoreDao())
            val core = requireNotNull(memory.core)
            core.edit(core.editContext(key, "relation"), CoreFactCategory.RELATION, CoreEventOp.UPSERT, CoreEventPayload(text = "哨兵旧状态"))
            val ctx = core.editContext(key, "relation")
            var checked = false
            val drafts = object : MemoryCardDraftDao(books, owner) {
                override suspend fun beginDraft(draft: VaultTurnDraftEntity): Boolean {
                    val ok = super.beginDraft(draft)
                    check(ok)
                    assertTrue(runCatching { core.edit(ctx, CoreFactCategory.RELATION, CoreEventOp.REMOVE, null) }.isFailure)
                    val session = books.rows.getValue("s")
                    books.upsertSession(session.copy(historyEpoch = session.historyEpoch + 1))
                    checked = true
                    return true
                }
            }
            val engine = StandaloneVaultEngine(RoomStandaloneVaultStore(books, json), creds, client, json, { owner }, drafts,
                promptReplay = replay, memory = memory)
            val result = engine.streamLocalTurn(key.book, key.session, "继续", relayModel(creds), "test").toList()
            assertTrue(checked && result.last() is ChatStreamEvent.Error && posts.isEmpty())
            core.edit(core.editContext(key, "relation"), CoreFactCategory.RELATION, CoreEventOp.REMOVE, null)
        } finally { background.cancel() }
    }

    @Test fun damagedAncestryRejectsRecoveryBeforeHttpAndFreshTurnFallsBackToRawStory() = runBlocking {
        val books = ChapterDao("book1", owner)
        seedBook(books)
        books.nodes.addAll(episodeStory(1))
        books.upsertSession(VaultSessionEntity("book1", "s", "local", headMsgId = "a1"))
        val replay = MemoryPromptReplayDao()
        val (http, posts) = httpClient { n, _ -> if (n == 2) interruptedBody() else sseBody("新正文") }
        val (_, creds, drafts) = createEngine(books, replay, http)
        val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val client = DirectRelayClient(http, json)
            val memory = EpisodeMemoryEngine(MemoryEpisodeDao(), books, replay, VaultTransactionRunner.DIRECT,
                WorkspaceHolder(Workspace.Local("test")), background, creds, client, MemoryCoreDao())
            val core = requireNotNull(memory.core)
            core.edit(core.editContext(key, "relation"), CoreFactCategory.RELATION, CoreEventOp.UPSERT, CoreEventPayload("坏链哨兵"))
            val engine = StandaloneVaultEngine(RoomStandaloneVaultStore(books, json), creds, client, json, { owner }, drafts,
                promptReplay = replay, memory = memory)
            val model = relayModel(creds)
            engine.streamLocalTurn(key.book, key.session, "继续", model, "seed").toList()
            engine.streamLocalTurn(key.book, key.session, "中断", model, "draft").toList()
            assertTrue("坏链哨兵" in posts.last().toString())
            books.nodes[0] = books.nodes[0].copy(parentId = "missing")
            assertTrue(engine.continueInterruptedDraft(key.book, key.session, "draft").toList().last() is ChatStreamEvent.Error)
            assertEquals(2, posts.size)
            engine.streamLocalTurn(key.book, key.session, "新请求", model, "clean").toList()
            assertEquals(3, posts.size)
            assertFalse("坏链哨兵" in posts.last().toString())
        } finally { background.cancel() }
    }

    @Test fun productionEditionWiringControlsLocalNarrationAndExcludesMacOwners() = runBlocking {
        val books = ChapterDao("book1", owner)
        seedBook(books)
        books.nodes.addAll(episodeStory(1))
        books.upsertSession(VaultSessionEntity("book1", "s", "local", headMsgId = "a1"))
        val replay = MemoryPromptReplayDao()
        val (http, sent) = httpClient { _, _ -> sseBody("正文") }
        val (_, creds, drafts) = createEngine(books, replay, http)
        val client = DirectRelayClient(http, json)
        val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val model = relayModel(creds)
            val ws = WorkspaceHolder(Workspace.Local("test"))
            var opened = 0
            val memory = EpisodeMemoryEngine.localVault {
                opened++
                EpisodeMemoryEngine(MemoryEpisodeDao(), books, replay, VaultTransactionRunner.DIRECT, ws, background,
                    creds, client, MemoryCoreDao())
            }
            val core = requireNotNull(memory.core)
            core.edit(core.editContext(key, "relation"), CoreFactCategory.RELATION,
                CoreEventOp.UPSERT, CoreEventPayload("本机核心记忆正文"))
            val baseline = books.book.momentJson
            val engine = StandaloneVaultEngine(RoomStandaloneVaultStore(books, json), creds, client, json,
                { owner }, drafts, promptReplay = replay, memory = memory)
            engine.streamLocalTurn(key.book, key.session, "续写", model, "edition").toList()
            assertEquals(1, opened)
            assertTrue("本机核心记忆正文" in sent.single().toString())
            assertEquals(baseline, books.book.momentJson)
            assertNull(memory.schedule(Workspace.Mac("gateway").ownerKey, key.book, key.session, model))
        } finally { background.cancel() }
    }

    @Test fun actualFreshOocAndRecoveryNeverSendRevokedSnapshotOrPartial() = runBlocking {
        val books = ChapterDao("book1", owner)
        seedBook(books)
        books.nodes.addAll(episodeStory(1))
        books.upsertSession(VaultSessionEntity("book1", "s", "local", headMsgId = "a1"))
        val replay = MemoryPromptReplayDao()
        val (http, posts) = httpClient { n, _ -> if (n == 3) interruptedBody() else sseBody("新楼") }
        val (_, creds, drafts) = createEngine(books, replay, http)
        val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val client = DirectRelayClient(http, json)
            val episodes = MemoryEpisodeDao()
            val eventDao = MemoryCoreDao()
            val memory = EpisodeMemoryEngine(episodes, books, replay, VaultTransactionRunner.DIRECT,
                WorkspaceHolder(Workspace.Local("test")), background, creds, client, eventDao)
            val sourceHash = EpisodeTree.hash(books.nodes)
            val original = EpisodePayload("原卡", null, null, "撤回哨兵", listOf("门"), emptyList(), listOf(EpisodeEvidence(1, "沈舟")))
            episodes.occupy(VaultEpisodeEntity(owner, key.book, key.session, "original", "u1", "a1", sourceHash, 1,
                EpisodeStatus.READY, 1, payloadJson = json.encodeToString(original), extractRevision = 1))
            val source = VaultCoreEventEntity(owner, key.book, key.session, "auto", "a1", "original", 1, sourceHash, 1, 0,
                CoreFactCategory.RELATION, "relation", CoreEventOp.UPSERT, CoreEventOrigin.AUTO, CoreEventStatus.ACTIVE,
                json.encodeToString(CoreEventPayload(text = "撤回哨兵", floor = 1, quote = "沈舟")), 1, 1)
            eventDao.insert(listOf(source))
            books.nodes.addAll(episodeStory(2).takeLast(2))
            books.upsertSession(books.rows.getValue("s").copy(headMsgId = "a2"))
            val historical = EpisodePayload("衍生卡", null, null, "撤回哨兵", listOf("撤回哨兵"), emptyList(),
                listOf(EpisodeEvidence(1, "沈舟")))
            val card = VaultEpisodeEntity(owner, key.book, key.session, "derived", "u2", "a2", EpisodeTree.hash(books.nodes),
                1, EpisodeStatus.READY, 1, payloadJson = json.encodeToString(historical), extractRevision = 1)
            episodes.occupy(card)
            eventDao.link(listOf(VaultEpisodeCoreInputEntity(owner, key.book, key.session, card.cardId, source.eventId)))
            val engine = StandaloneVaultEngine(RoomStandaloneVaultStore(books, json), creds, client, json, { owner }, drafts,
                promptReplay = replay, memory = memory)
            val model = relayModel(creds)
            engine.streamLocalTurn(key.book, key.session, "继续", model, "fresh").toList()
            assertTrue("撤回哨兵" in posts.single().toString())
            engine.streamLocalTurn(key.book, key.session, "((讨论))", model, "ooc").toList()
            assertFalse("撤回哨兵" in posts.last().toString())
            engine.streamLocalTurn(key.book, key.session, "继续", model, "interrupted").toList()
            val interrupted = requireNotNull(drafts.findDraft(owner, key.book, key.session, "interrupted")).copy(partialText = "撤回哨兵")
            drafts.upsertDraft(interrupted)
            val frozen = replay.sessions.values.single()
            memory.cards.deleteCard(owner, key.book, key.session, "original", 1)
            engine.continueInterruptedDraft(key.book, key.session, "interrupted").toList()
            engine.retryInterruptedDraft(key.book, key.session, "interrupted").toList()
            assertEquals(3, posts.size)
            engine.streamLocalTurn(key.book, key.session, "再续", model, "clean").toList()
            assertEquals(4, posts.size)
            assertFalse("撤回哨兵" in posts.last().toString())
            assertEquals(EpisodeStatus.STALE, episodes.find(owner, key.book, key.session, "derived")?.status)
            val backup = MemoryBackupDao()
            backup.insertNovel(listOf(books.book))
            backup.insertStates(listOf(LocalStateEntity("vault.owner.book1", owner, 1)))
            backup.insertSession(listOf(books.rows.getValue("s")))
            backup.insertMessage(books.nodes)
            backup.insertTurnDraft(listOf(interrupted))
            val portable = RoomBackupStore(backup, VaultBlobStore(temp.newFolder()), episodeDao = episodes, coreDao = eventDao)
                .snapshot(Workspace.Local("test"))
            val archive = BackupArchive(Argon2idBackupKdf()) { Long.MAX_VALUE }
            val bytes = java.io.ByteArrayOutputStream()
            archive.write(bytes, temp.newFolder(), "test".toByteArray(), BackupKdfProfile.COMPAT, portable) { error("unexpected blob") }
            val restored = archive.stage(bytes.toByteArray().inputStream(), temp.newFolder(), "test".toByteArray(), false).payload
            assertFalse("撤回哨兵" in json.encodeToString(restored))
            assertEquals("", restored.books.single().drafts.single().partialText)
            var parent = books.rows.getValue("s").headMsgId
            for (node in episodeStory(10)) {
                val next = node.copy(msgId = "extra-" + node.msgId, parentId = parent)
                books.nodes.add(next)
                parent = next.msgId
            }
            books.upsertSession(books.rows.getValue("s").copy(headMsgId = parent))
            requireNotNull(memory.schedule(owner, key.book, key.session, model)).join()
            assertEquals(5, posts.size)
            assertFalse("撤回哨兵" in posts.last().toString())
            assertEquals(frozen.promptVersion, replay.sessions.values.single().promptVersion)
            assertEquals(frozen.frozenSystemPrompt, replay.sessions.values.single().frozenSystemPrompt)
        } finally { background.cancel() }
    }
}
