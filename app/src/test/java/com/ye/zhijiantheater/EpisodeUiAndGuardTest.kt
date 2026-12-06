package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.data.relay.DirectRelayClient
import com.ye.zhijiantheater.data.vault.*
import com.ye.zhijiantheater.data.workspace.Workspace
import com.ye.zhijiantheater.data.workspace.WorkspaceHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

internal class EpisodeUiAndGuardTest : LocalPromptReplayFixture() {
    private val owner = "local:test"
    private val basePayload = EpisodePayload(
        title = "雨夜码头",
        time = "深夜",
        place = "旧码头",
        summary = "沈舟把铜钥匙放回旧码头。",
        keywords = listOf("沈舟", "铜钥匙"),
        openThreads = listOf("暗锁背后的去向"),
        evidence = listOf(EpisodeEvidence(1, "沈舟开门")),
    )

    @Test fun unsupportedThinkingModelSkipsWithoutCreatingFailedSlotOrHttp() = runBlocking {
        val dao = ChapterDao("book1", owner)
        seedBook(dao)
        dao.nodes.addAll(episodeStory(10))
        dao.upsertSession(VaultSessionEntity("book1", "s", "local", headMsgId = "a10"))
        val replay = MemoryPromptReplayDao()
        val cards = MemoryEpisodeDao()
        val (http, posts) = httpClient { _, _ -> sseBody("should not run") }
        val creds = VaultRelayCredentialStore(temp.newFolder().resolve("relays.enc.json"), testCodec(), json)
        val saved = creds.upsertLocalProfile(
            owner, null, "Gemini 通道", "gemini", "https://relay.example.com",
            secretKey, "gemini-3-pro", listOf("gemini-3-pro"),
            "auto", null, null, true, "system",
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val engine = EpisodeMemoryEngine(
                cards, dao, replay, VaultTransactionRunner.DIRECT, WorkspaceHolder(Workspace.Local("test")),
                scope, creds, DirectRelayClient(http, json),
            )
            val model = "relay:${saved.id}:gemini-3-pro"
            assertNotNull(engine.diagnoseModelSupport(owner, model))
            requireNotNull(engine.schedule(owner, "book1", "s", model)).join()
            assertEquals(0, posts.size)
            assertTrue(cards.rows.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test fun longProseSegmentAdaptsToInputBudgetWithoutStallingLaterTurns() {
        val longStory = (1..10).flatMap { i ->
            val parent = if (i == 1) "" else "a${i - 1}"
            listOf(
                VaultMessageEntity("book1", "s", "u$i", 2 * i - 2, parent, "user", "问" + "甲".repeat(400)),
                VaultMessageEntity("book1", "s", "a$i", 2 * i - 1, "u$i", "assistant", "答" + "乙".repeat(3100)),
            )
        }
        val firstChunk = EpisodeTree.select(longStory, emptyList(), emptySet())
        assertTrue(firstChunk.size in 12..14)
        assertTrue(firstChunk.sumOf { it.text.length } < EpisodeTree.MAX_INPUT_CHARS)
        val firstPairs = firstChunk.size / 2
        val sealed = VaultEpisodeEntity(
            owner, "book1", "s", "c1", "u1", "a$firstPairs",
            EpisodeTree.hash(longStory.take(firstChunk.size)), 1, EpisodeStatus.READY, 1,
            payloadJson = Json.encodeToString(basePayload),
        )
        val nextChunk = EpisodeTree.select(longStory, listOf(sealed), setOf("u${firstPairs + 1}"))
        assertEquals(20 - firstChunk.size, nextChunk.size)
    }

    @Test fun markdownCodeFenceUnwrapsStrictlyWithoutRelaxingSecurityChecks() {
        val story = episodeStory(2)
        val rawJson = Json.encodeToString(basePayload)
        val fencedJson = "```json\n$rawJson\n```"
        val fencedPlain = "```\n$rawJson\n```"
        assertEquals(basePayload, EpisodeContent.parse(fencedJson, story))
        assertEquals(basePayload, EpisodeContent.parse(fencedPlain, story))

        val chattered = "好的，这是整理结果：\n$fencedJson"
        val badTag = "```xml\n$rawJson\n```"
        val dupFenced = "```json\n${rawJson.replaceFirst("{", """{"title":"重复",""")}\n```"
        assertTrue(runCatching { EpisodeContent.parse(chattered, story) }.isFailure)
        assertTrue(runCatching { EpisodeContent.parse(badTag, story) }.isFailure)
        assertTrue(runCatching { EpisodeContent.parse(dupFenced, story) }.isFailure)
        assertTrue(runCatching { EpisodeContent.parse(fencedJson, story, "铜钥匙") }.isFailure)
    }

    @Test fun chapterViewResolvesLegacyProjectIdAndProjectsStatusesCleanly() = runBlocking {
        val dao = ChapterDao("real_book_id", owner)
        dao.upsertNovel(VaultNovelEntity(bookId = "real_book_id", legacyProjectId = "prologue_demo", name = "测试"))
        val story = episodeStory(4).map { it.copy(bookId = "real_book_id") }
        val sibling = story.last().copy(msgId = "b4", text = "支线结局")
        dao.nodes.addAll(story + sibling)
        dao.upsertSession(VaultSessionEntity("real_book_id", "s", "local", headMsgId = "a4"))
        val hashes = EpisodeTree.hashes(story)
        val episodes = MemoryEpisodeDao()
        val store = EpisodeCardStore(episodes, dao, MemoryPromptReplayDao(), VaultTransactionRunner.DIRECT)
        episodes.occupy(
            VaultEpisodeEntity(
                owner, "real_book_id", "s", "ready1", "u1", "a2", hashes.getValue("a2"), 2,
                EpisodeStatus.READY, 100, humanEdited = true, payloadJson = Json.encodeToString(basePayload),
            ),
        )
        episodes.occupy(
            VaultEpisodeEntity(
                owner, "real_book_id", "s", "staleHuman", "u3", "a3", "oldhash", 2,
                EpisodeStatus.STALE, 90, humanEdited = true, payloadJson = Json.encodeToString(basePayload),
            ),
        )
        episodes.occupy(
            VaultEpisodeEntity(
                owner, "real_book_id", "s", "staleAuto", "u3", "a4", "oldhash", 1,
                EpisodeStatus.STALE, 80, humanEdited = false, payloadJson = null,
            ),
        )
        episodes.occupy(
            VaultEpisodeEntity(
                owner, "real_book_id", "s", "deletedOne", "u4", "a4", hashes.getValue("a4"), 2,
                EpisodeStatus.USER_DELETED, 70, humanEdited = true, payloadJson = null,
            ),
        )
        episodes.occupy(
            VaultEpisodeEntity(
                owner, "real_book_id", "s", "siblingBranch", "u4", "b4",
                EpisodeTree.hash(EpisodeTree.chain(story + sibling, "b4")), 1,
                EpisodeStatus.READY, 110, payloadJson = Json.encodeToString(basePayload),
            ),
        )

        val view = store.chapterView(owner, "prologue_demo", "s")
        assertEquals("real_book_id", view.bookId)
        assertEquals(1, view.deletedCount)
        assertEquals(1, view.activeReadyCount)
        assertEquals(listOf("ready1", "staleHuman", "siblingBranch"), view.cards.map { it.cardId })
        val ready = view.cards.first()
        assertEquals("第 1–2 轮", ready.turnRangeLabel)
        assertTrue(ready.canEdit)
        val stale = view.cards[1]
        assertTrue(stale.isStaleHumanCard)
        assertFalse(stale.canEdit)
        val siblingCard = view.cards.last()
        assertFalse(siblingCard.onActiveBranch)
        assertEquals("其他分支", siblingCard.turnRangeLabel)
    }

    @Test fun formValidationAndQuickKeywordAppendEnforceBoundsAndNormalization() {
        val validDraft = EpisodeEditDraft(" 标题 ", "   ", " 旧码头 ", "沈舟收起钥匙。", "沈舟， ＡＢＣ，沈舟", "伏笔一\n\n伏笔二")
        val ok = EpisodeCardFormLogic.buildPayload(validDraft, basePayload.evidence)
        assertTrue(ok is EpisodeFormCheck.Valid)
        val built = (ok as EpisodeFormCheck.Valid).payload
        assertNull(built.time)
        assertEquals("旧码头", built.place)
        assertEquals(listOf("沈舟", "abc"), built.keywords)
        assertEquals(listOf("伏笔一", "伏笔二"), built.openThreads)

        val tooLong = EpisodeCardFormLogic.buildPayload(validDraft.copy(summary = "字".repeat(121)), basePayload.evidence)
        assertTrue(tooLong is EpisodeFormCheck.Invalid)

        val appended = EpisodeCardFormLogic.mergeAddedKeywords(listOf("沈舟"), "铜钥匙，  ＡＢＣ ").getOrThrow()
        assertEquals(listOf("沈舟", "铜钥匙", "abc"), appended)
        assertTrue(EpisodeCardFormLogic.mergeAddedKeywords(listOf("沈舟"), "沈舟").isFailure)
        assertTrue(EpisodeCardFormLogic.mergeAddedKeywords((1..8).map { "词$it" }, "新词").isFailure)
    }

    @Test fun corruptedMemoryRefsSnapshotDegradesGracefullyWithoutCrashingReplay() {
        val story = episodeStory(2)
        val snap = VaultPromptTurnSnapshotEntity(
            owner, "book1", "s", "a1", "u1", 1, "rendered", "[]", "u1", "", 1,
            injectedMemoryRefsJson = "{corrupted",
        )
        val window = LocalPromptCacheLogic.buildReplayWindow(story, listOf(snap), json)
        assertTrue(window.activeMemory.isEmpty())
    }
}
