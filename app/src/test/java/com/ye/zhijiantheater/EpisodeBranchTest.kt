package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.vault.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

internal class EpisodeBranchTest {
    private val owner = "local:test"
    private val story = episodeStory(10)
    private val payload = EpisodePayload("门", null, "旧码头", "主线结局", listOf("沈舟"), emptyList(), listOf(EpisodeEvidence(1, "沈舟")))
    private fun row(start: Int, end: Int, id: String) = VaultEpisodeEntity(owner, "book1", "s", id, "u$start", "a$end",
        EpisodeTree.hash(story.take(end * 2)), 1, EpisodeStatus.READY, 100, payloadJson = Json.encodeToString(payload))

    @Test fun cloningMapsOnlyWholeSegmentsAndUserDeletionPersistsOnTheNewBranch() = runBlocking {
        val dao = ChapterDao("book1", owner)
        val episodes = MemoryEpisodeDao()
        val store = EpisodeCardStore(episodes, dao, MemoryPromptReplayDao(), VaultTransactionRunner.DIRECT)
        val main = VaultSessionEntity("book1", "s", "local", headMsgId = "a10")
        val survivor = row(1, 2, "keep").copy(humanEdited = true)
        val removed = row(3, 4, "gone").copy(status = EpisodeStatus.USER_DELETED, humanEdited = true, payloadJson = null)
        for (card in listOf(survivor, removed, row(6, 10, "crossing"))) episodes.occupy(card)
        var seq = 0
        val plan = (LocalStoryBranchLogic.planForkFromMessage(story, main, "a8", "branch", null, 50) {
            (++seq).toString()
        } as BranchOpResult.Success).value
        store.fork(owner, "book1", "s", story, plan)
        val cloned = episodes.list(owner, "book1", "branch")
        assertEquals(2, cloned.size)
        assertEquals(plan.messageIdMap.getValue("a2"), cloned.single { it.status == EpisodeStatus.READY }.endAssistantId)
        assertTrue(cloned.all { it.cardId !in setOf("keep", "gone") && it.humanEdited })
        assertNotEquals(survivor.sourceHash, cloned.single { it.status == EpisodeStatus.READY }.sourceHash)
        assertNull(cloned.single { it.status == EpisodeStatus.USER_DELETED }.payloadJson)
        assertTrue(episodes.list(owner, "book1", "new-session").isEmpty())
    }

    @Test fun swipeAndSharedAncestorEditsIsolateVariantContentAndInvalidateBothDescendants() = runBlocking {
        val sibling = story.last().copy(msgId = "b10", text = "另一结局")
        val all = story + sibling
        val episodes = MemoryEpisodeDao()
        val original = row(6, 10, "ending")
        val alternative = original.copy(cardId = "alt", endAssistantId = sibling.msgId,
            sourceHash = EpisodeTree.hash(EpisodeTree.chain(all, sibling.msgId)))
        val common = row(1, 2, "common")
        val cards = listOf(original, alternative, common)
        fun seen(path: List<VaultMessageEntity>) = EpisodeRecallLogic.select(path, cards, emptyMap(),
            LocalPromptCacheLogic.buildReplayWindow(path, emptyList(), Json), 11).refs.map { it.cardId }
        assertEquals(listOf("ending", "common"), seen(story))
        assertEquals(listOf("alt", "common"), seen(EpisodeTree.chain(all, "b10")))
        assertEquals(listOf("common"), seen(requireNotNull(StandaloneSessionTreeLogic.resolveSwipeTarget(all, "a10", "a10")).context))
        val store = EpisodeCardStore(episodes, ChapterDao("book1", owner), MemoryPromptReplayDao(), VaultTransactionRunner.DIRECT)
        cards.forEach { episodes.occupy(it) }
        store.invalidate(owner, "book1", "s", all, "u5")
        assertEquals(listOf("common"), episodes.rows.filter { it.status == EpisodeStatus.READY }.map { it.cardId })
        assertTrue(episodes.rows.filter { it.status == EpisodeStatus.STALE }.all { it.payloadJson == null })
        val main = VaultSessionEntity("book1", "s", "local", headMsgId = "a10")
        val deleted = (LocalStoryBranchLogic.planDeleteFromMessage(all, main, "u5", 10) as BranchOpResult.Success).value
        assertEquals(1L, deleted.updatedSession.historyEpoch)
        val greeting = sibling.copy(parentId = "", kind = CARD_GREETING_KIND)
        val switched = LocalStoryBranchLogic.planSwitchOpeningGreeting(listOf(greeting), main.copy(headMsgId = "b10"), "新开场", 11)
        assertEquals(1L, (switched as BranchOpResult.Success).value.updatedSession.historyEpoch)
    }

    @Test fun earlyTrimCreatesOneNonOverlappingSegmentEvenWhenOrdinaryTriggerAlsoFires() {
        assertTrue(EpisodeTree.select(story.take(16), emptyList(), emptySet()).isEmpty())
        assertEquals(16, EpisodeTree.select(story.take(16), emptyList(), setOf("u1")).size)
        assertEquals(20, EpisodeTree.select(story, emptyList(), setOf("u1")).size)
        assertTrue(EpisodeTree.select(story, listOf(row(1, 8, "sealed")), setOf("u1")).isEmpty())
    }

    @Test fun rejectsMalformedDuplicateUnknownOutOfRangeAndUnsubstantiatedPayloads() {
        val raw = Json.encodeToString(payload)
        val bad = listOf(raw.dropLast(1), raw.replaceFirst("{", """{"title":"冒名","""),
            raw.replaceFirst("{", """{"unknown":true,"""), raw.replace("\"floor\":1", "\"floor\":42"),
            raw.replace("\"quote\":\"沈舟\"", "\"quote\":\"凭空臆测\""), raw.replace("\"floor\":1", "\"floor\":\"1\""),
            raw.replace("主线结局", "字".repeat(121)))
        assertEquals(payload, EpisodeContent.parse(raw, story))
        bad.forEach { assertTrue(it, runCatching { EpisodeContent.parse(it, story) }.isFailure) }
        assertTrue(runCatching { EpisodeContent.parse(raw, story, "主线") }.isFailure)
    }
}
