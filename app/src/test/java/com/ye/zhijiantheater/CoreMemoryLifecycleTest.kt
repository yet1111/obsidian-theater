package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.backup.portableEpisode
import com.ye.zhijiantheater.data.vault.*
import com.ye.zhijiantheater.data.workspace.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

internal class CoreMemoryLifecycleTest : LocalPromptReplayFixture() {
    private val workspace = WorkspaceHolder(Workspace.Local("test"))
    private val k = SessionScopeKey(workspace.ownerKey(), "book1", "s")
    private val books = ChapterDao(k.book, k.owner)
    private val episodes = MemoryEpisodeDao()
    private val events = MemoryCoreDao()
    private val replay = MemoryPromptReplayDao()
    private val gate = SessionExecutionGate()
    private val core = CoreMemoryStore(events, books, episodes, replay, VaultTransactionRunner.DIRECT, workspace, gate)
    private val store = EpisodeCardStore(episodes, books, replay, VaultTransactionRunner.DIRECT, core, gate)
    private val story = episodeStory(3)
    private val hashes = EpisodeTree.hashes(story)
    private suspend fun seed() {
        seedBook(books)
        books.nodes.addAll(story)
        books.upsertSession(VaultSessionEntity(k.book, k.session, "local", headMsgId = "a3"))
    }
    private fun card(i: Int): VaultEpisodeEntity {
        val payload = EpisodePayload("卡$i", null, null, "哨兵$i", listOf("哨兵$i"), emptyList(), listOf(EpisodeEvidence(1, "沈舟")))
        return VaultEpisodeEntity(k.owner, k.book, k.session, "c$i", "u$i", "a$i", hashes.getValue("a$i"), 1, EpisodeStatus.READY, 1,
            payloadJson = Json.encodeToString(payload), extractRevision = 1)
    }
    private fun event(i: Int) = VaultCoreEventEntity(k.owner, k.book, k.session, "e$i", "a$i", "c$i", 1, hashes.getValue("a$i"),
        i.toLong(), 0, CoreFactCategory.RELATION, "relation", CoreEventOp.UPSERT, CoreEventOrigin.AUTO, CoreEventStatus.ACTIVE,
        Json.encodeToString(CoreEventPayload(text = "哨兵$i", floor = 1, quote = "沈舟")), 1, 1)
    private suspend fun chain() {
        for (i in 1..3) {
            episodes.occupy(card(i))
            store.replaceKeywords(card(i), store.payload(card(i)))
            events.insert(listOf(event(i)))
            if (i > 1) events.link(listOf(VaultEpisodeCoreInputEntity(k.owner, k.book, k.session, "c$i", "e${i-1}")))
        }
    }

    @Test fun deleteSourceRevokesEveryDependentCardButKeepsIndependentManualAndFrozenPrefix() = runBlocking {
        seed()
        chain()
        core.edit(core.editContext(k, "stop_point"), CoreFactCategory.STOP_POINT, CoreEventOp.UPSERT, CoreEventPayload(text = "独立手记"))
        val frozen = VaultPromptSessionEntity(k.owner, k.book, k.session, 8, "system", "冻结", "sha", "archive", 2)
        replay.upsertPromptSession(frozen)
        store.deleteCard(k.owner, k.book, k.session, "c1", 1)
        assertEquals(listOf(EpisodeStatus.USER_DELETED, EpisodeStatus.STALE, EpisodeStatus.STALE), episodes.rows.map { it.status })
        assertTrue(episodes.rows.all { it.payloadJson == null && it.extractRevision == 0L })
        assertTrue(episodes.words.isEmpty() && events.links.isEmpty())
        assertTrue(events.rows.filter { it.origin == CoreEventOrigin.AUTO }.all { it.status != CoreEventStatus.ACTIVE &&
            it.payloadJson == null })
        assertTrue("独立手记" in core.snapshot(k, story).render())
        assertEquals(frozen, replay.sessions.values.single())
    }

    @Test fun keywordEditPreservesExtractionAndDependencyGraph() = runBlocking {
        seed()
        chain()
        val original = episodes.rows.first()
        store.updateKeywordsOnly(k.owner, k.book, k.session, "c1", 1, store.payload(original).copy(keywords = listOf("补词")))
        assertEquals(1L, episodes.rows.first().extractRevision)
        assertEquals(2L, episodes.rows.first().revision)
        assertEquals(2, events.links.size)
        assertTrue(episodes.rows.all { it.status == EpisodeStatus.READY } && events.rows.all { it.status == CoreEventStatus.ACTIVE })
    }

    @Test fun revokeFollowsGeneratedBodyAfterKeywordEditButStopsAtAnIndependentRewrite() = runBlocking {
        seed()
        chain()
        val third = episodes.rows.single { it.cardId == "c3" }
        store.modifyBody(k.owner, k.book, k.session, "c3", 1, store.payload(third).copy(summary = "手写保留"))
        val second = episodes.rows.single { it.cardId == "c2" }
        store.updateKeywordsOnly(k.owner, k.book, k.session, "c2", 1, store.payload(second).copy(keywords = listOf("用户补词")))
        assertEquals(EpisodeStatus.READY, episodes.find(k.owner, k.book, k.session, "c2")?.status)
        store.deleteCard(k.owner, k.book, k.session, "c1", 1)
        val retracted = requireNotNull(episodes.find(k.owner, k.book, k.session, "c2"))
        assertEquals(EpisodeStatus.STALE, retracted.status)
        assertNull(retracted.payloadJson)
        assertNull(retracted.portableEpisode())
        assertTrue(episodes.words.none { it.cardId == "c2" })
        assertTrue(events.rows.filter { it.episodeCardId == "c2" }.all { it.payloadJson == null && it.status == CoreEventStatus.STALE })
        val independent = requireNotNull(episodes.find(k.owner, k.book, k.session, "c3"))
        assertEquals(EpisodeStatus.READY, independent.status)
        assertEquals("手写保留", store.payload(independent).summary)
        assertTrue(events.links.isEmpty())
    }

    @Test fun editContextRejectsBusyStaleOwnerEmptyAndSiblingHeads() = runBlocking {
        seed()
        val ctx = core.editContext(k, "relation")
        suspend fun edit() = core.edit(ctx, CoreFactCategory.RELATION, CoreEventOp.UPSERT, CoreEventPayload(text = "纠偏"))
        gate.reserve(k, "send")
        assertTrue(runCatching { edit() }.isFailure)
        gate.release(k, "send")
        books.upsertSession(books.rows.getValue("s").copy(headMsgId = "a2"))
        assertTrue(runCatching { edit() }.isFailure)
        assertTrue(runCatching { core.editContext(k.copy(owner = "local:other"), "relation") }.isFailure)
        books.upsertSession(books.rows.getValue("s").copy(headMsgId = ""))
        assertTrue(runCatching { core.editContext(k, "relation") }.isFailure)
        assertTrue(events.rows.isEmpty())
    }

    @Test fun siblingEditsInvalidateOnlyTheirOwnDescendantsAndSharedEditsInvalidateBoth() = runBlocking {
        seed()
        val sibling = story.last().copy(msgId = "b3", text = "另一结局")
        books.nodes.add(sibling)
        suspend fun manual(text: String) = core.edit(core.editContext(k, "relation"),
            CoreFactCategory.RELATION, CoreEventOp.UPSERT, CoreEventPayload(text))
        manual("结局甲")
        books.upsertSession(books.rows.getValue("s").copy(headMsgId = "b3"))
        manual("结局乙")
        assertTrue("结局甲" in core.snapshot(k, story).render())
        val other = EpisodeTree.chain(books.nodes, "b3")
        assertTrue("结局乙" in core.snapshot(k, other).render())
        assertFalse("结局甲" in core.snapshot(k, other).render())
        store.invalidate(k.owner, k.book, k.session, books.nodes, "a3")
        assertTrue(core.snapshot(k, story).render().isEmpty())
        assertTrue("结局乙" in core.snapshot(k, other).render())
        store.invalidate(k.owner, k.book, k.session, books.nodes, "u2")
        assertTrue(core.snapshot(k, other).render().isEmpty())
        assertTrue(events.rows.all { it.status == CoreEventStatus.STALE && it.payloadJson != null })
    }

    @Test fun prefixBudgetAndVisibleHashIgnoreFieldsThatNeverReachTheWire() = runBlocking {
        seed()
        core.edit(core.editContext(k, "stop_point"), CoreFactCategory.STOP_POINT, CoreEventOp.UPSERT, CoreEventPayload("停点"))
        for (i in 1..12) {
            val id = CoreKeys.allocate(CoreFactCategory.ARRANGEMENT)
            core.edit(core.editContext(k, id), CoreFactCategory.ARRANGEMENT, CoreEventOp.UPSERT, CoreEventPayload("第$i" + "约".repeat(160)))
        }
        val snapshot = core.snapshot(k, story)
        val block = snapshot.render()
        val hash = LocalPromptCacheLogic.sha256Hex(block)
        assertTrue(block.length <= 600 && block.lines().first().contains("活体"))
        assertEquals("", snapshot.delivery(hash))
        val input = snapshot.input()
        assertTrue(input.text.length <= 1200 && input.eventIds.size < snapshot.facts.size)
        assertEquals(input.eventIds.size, input.text.lines().size - 1)
        val changed = events.rows.map { it.copy(updatedAtMs = it.updatedAtMs + 10) }
        assertEquals("", CoreMemoryFoldLogic.fold(story, changed, emptyList()).delivery(hash))
        assertTrue(snapshot.input(1).text.isEmpty() && snapshot.input(1).eventIds.isEmpty())
    }

    @Test fun matchingHistoricalThreadsStaySuppressedAfterResolutionAndPhysicalTextRemoval() = runBlocking {
        seed()
        val key = CoreKeys.allocate(CoreFactCategory.ARRANGEMENT)
        val category = CoreFactCategory.ARRANGEMENT
        val phrase = "约定哨兵"
        val historic = store.payload(card(1)).copy(openThreads = listOf(phrase, "另一个伏笔"))
        core.edit(core.editContext(k, key), category, CoreEventOp.UPSERT, CoreEventPayload(phrase))
        for (op in listOf(CoreEventOp.RESOLVE, CoreEventOp.REMOVE)) {
            core.edit(core.editContext(k, key), category, op, null)
            val snapshot = core.snapshot(k, story)
            assertTrue(key in snapshot.manualLocked)
            assertTrue(snapshot.render().isEmpty())
            val rendered = historic.render(snapshot.suppressedThreads())
            assertFalse(phrase in rendered)
            assertTrue("当时待确认：另一个伏笔" in rendered)
        }
        assertTrue(events.rows.none { phrase in it.payloadJson.orEmpty() })
    }

    @Test fun forkRebindsBothForeignKeysAndKeepsOrderingAndInputs() = runBlocking {
        seed()
        chain()
        val plan = (LocalStoryBranchLogic.planForkFromMessage(story, books.rows.getValue("s"), "a2", "fork", "新卷", 7,
            { java.util.UUID.randomUUID().toString() }) as BranchOpResult.Success).value
        books.upsertSession(plan.newSession)
        books.nodes.addAll(plan.clonedMessages)
        val old = event(1).copy(episodeCardId = null, episodeRevision = null, origin = CoreEventOrigin.MANUAL)
        events.insert(listOf(old.copy(eventId = "deleted", seq = 4, status = CoreEventStatus.USER_DELETED, payloadJson = null),
            old.copy(eventId = "stale", seq = 5, status = CoreEventStatus.STALE, sourceHash = "0".repeat(64))))
        assertTrue(runCatching { core.fork(k, plan, emptyMap()) }.isFailure)
        assertTrue(events.events(k.owner, k.book, "fork").isEmpty())
        val ids = store.fork(k.owner, k.book, k.session, story, plan)
        val copied = events.events(k.owner, k.book, "fork")
        assertEquals(listOf(1L, 2L, 4L, 5L), copied.map { it.seq })
        assertEquals(CoreEventStatus.STALE, copied.last().status)
        assertNull(copied.single { it.status == CoreEventStatus.USER_DELETED }.payloadJson)
        assertEquals(ids.getValue("c2"), copied.single { it.seq == 2L }.episodeCardId)
        assertEquals(copied.first().eventId, events.inputs(k.owner, k.book, "fork").single().sourceEventId)
        assertEquals(core.snapshot(k, story.take(4)).render(), core.snapshot(k.copy(session = "fork"), plan.clonedMessages).render())
    }
}
