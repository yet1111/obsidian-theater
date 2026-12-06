package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.vault.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class CoreMemoryInvariantTest {
    private val path = episodeStory(2)
    private val hashes = EpisodeTree.hashes(path)
    @Test fun strictProofDistinguishesEmptyRewritesAndDamagedTrees() {
        assertEquals(ChainProof.ValidEmpty, StrictChainProofLogic.verify(emptyList(), "", emptyList()))
        assertTrue(StrictChainProofLogic.verify(path, "a2", emptyList()) is ChainProof.ValidPrefix)
        for (bad in listOf(path + path.first(), path.drop(1), path.map { it.copy(tombstone = true) })) {
            assertTrue(StrictChainProofLogic.verify(bad, "a2", emptyList()) is ChainProof.Corrupted)
        }
        assertTrue(StrictChainProofLogic.verify(path, "a1", path) is ChainProof.Corrupted)
        val cyclic = path.map { if (it.msgId == "u1") it.copy(parentId = "a2") else it }
        assertTrue(StrictChainProofLogic.verify(cyclic, "a2", emptyList()) is ChainProof.Corrupted)
    }
    @Test fun wireRejectsEscapedSecretsEvenInDiscardedItems() {
        val quote = path.first().text.take(2)
        val base = EpisodePayload("标题", null, null, "摘要", emptyList(), emptyList(), listOf(EpisodeEvidence(1, quote)))
        val card = Json.encodeToString(base).dropLast(1)
        fun parse(ops: String) = CoreMemoryWireParser.parse(card + ",\"coreOps\":" + ops + "}", path, "SECRET", emptyMap())
        val good = """{"category":"RELATION","op":"UPSERT","text":"和好","floor":1,"quote":"$quote"}"""
        val bad = good.replace("\"floor\":1", "\"floor\":0")
        assertEquals(base, parse("[$bad,$good]").episode)
        assertEquals(1, parse("[$bad,$good]").operations.size)
        assertTrue(parse("[$good,$good]").operations.isEmpty())
        assertTrue(runCatching { parse("[" + bad.replace("和好", "\\u0053ECRET") + "]") }.isFailure)
        assertTrue(runCatching { parse(List(7) { good }.joinToString(",", "[", "]")) }.isFailure)
    }
    @Test fun partsScrubOnlyInjectedTextAndRejectCorruptedBoundaries() {
        val parts = RenderedTurnParts("玩家哨兵", "历史哨兵", "活体哨兵", "导演哨兵")
        val row = VaultPromptTurnSnapshotEntity("o", "b", "s", "a", "u", 4, parts.render(), "[\"l\"]", "u", "r", 7,
            "[{}]", "hash", Json.encodeToString(parts))
        val clean = requireNotNull(PromptTurnPartsLogic.clean(row, true))
        assertEquals("玩家哨兵\n\n导演哨兵", clean.renderedUserText)
        assertEquals(row.coveredArchiveRev, clean.coveredArchiveRev)
        assertEquals(row.injectedLoreIdsJson, clean.injectedLoreIdsJson)
        assertNull(PromptTurnPartsLogic.clean(row.copy(renderedUserText = "伪造"), true))
    }
    @Test fun windowDeduplicatesOnlyLastVisibleDeliveryAndEmptyTransitionOnce() {
        fun snapshot(i: Int, hash: String) = VaultPromptTurnSnapshotEntity("o", "book1", "s", "a$i", "u$i", 1,
            "内容$i", "[]", "", "", i.toLong(), injectedCoreStateHash = hash)
        fun window(story: List<VaultMessageEntity>, rows: List<VaultPromptTurnSnapshotEntity>) =
            LocalPromptCacheLogic.buildReplayWindow(story, rows, Json).retainedCoreStateHash
        val A = LocalPromptCacheLogic.sha256Hex("a")
        val B = LocalPromptCacheLogic.sha256Hex("b")
        assertEquals(A, window(path, listOf(snapshot(1, A), snapshot(2, ""))))
        assertEquals(B, window(path, listOf(snapshot(1, A), snapshot(2, B))))
        assertEquals(A, window(episodeStory(3), listOf(snapshot(1, A), snapshot(2, B), snapshot(3, A))))
        assertEquals("", window(episodeStory(50), listOf(snapshot(1, A))))
        val cleared = CoreMemorySnapshot().delivery(A)
        assertTrue(cleared.isNotBlank())
        assertEquals("", CoreMemorySnapshot().delivery(LocalPromptCacheLogic.sha256Hex(cleared)))
        val consecutive = listOf(path[0], path[2].copy(parentId = "u1"), path[3])
        assertEquals(B, window(consecutive, listOf(snapshot(1, A), snapshot(2, B))))
    }
    @Test fun rejectFalseWitnessesAndUnsafeStructuresWithoutDiscardingIndependentCard() {
        val base = EpisodePayload("门", null, null, "摘要", emptyList(), emptyList(), listOf(EpisodeEvidence(1, "沈舟")))
        val card = Json.encodeToString(base)
        fun parse(ops: String, finish: String? = null) = CoreMemoryWireParser.parse(card.dropLast(1) +
            ",\"coreOps\":" + ops + "}", path, "", emptyMap(), finish)
        val badCast = """{"category":"CAST","op":"UPSERT","floor":1,"quote":"沈舟","name":"旁人"}"""
        val badBlind = """{"category":"KNOWLEDGE","op":"UPSERT","floor":1,"quote":"沈舟","actor":"沈舟","kind":"BLIND_SPOT","text":"秘密"}"""
        val badOp = """{"category":"RELATION","op":"REMOVE","floor":1,"quote":"沈舟"}"""
        assertEquals(base, CoreMemoryWireParser.parse(card, path, "", emptyMap()).episode)
        assertTrue(parse("[$badCast,$badBlind,$badOp]").operations.isEmpty())
        assertTrue(parse(List(6) { badCast }.joinToString(",", "[", "]")).operations.isEmpty())
        for (bad in listOf("null", "[false]", "[{\"extra\":1}]", "[{\"op\":1,\"\\u006fp\":2}]")) {
            assertTrue(runCatching { parse(bad) }.isFailure)
        }
        assertTrue(runCatching { parse("[]", "length") }.isFailure)
        assertTrue(runCatching { CoreMemoryWireParser.parse(" ".repeat(12289) + card, path, "", emptyMap()) }.isFailure)
    }

    @Test fun resolveRequiresVisibleTargetAndAffirmativeEvidenceOnItsFloor() {
        val key = "arr:000000000001"
        val prior = CoreEventPayload(text = "归还信件")
        val source = VaultCoreEventEntity("o", "book1", "s", "e", "a1", null, null, hashes.getValue("a1"), 1, 0,
            CoreFactCategory.ARRANGEMENT, key, CoreEventOp.UPSERT, CoreEventOrigin.MANUAL, CoreEventStatus.ACTIVE,
            Json.encodeToString(prior), 0, 0)
        val target = mapOf(key to CoreFact(source, prior, false, false))
        fun parse(quote: String, visible: Map<String, CoreFact>) : CoreExtraction {
            val card = EpisodePayload("信", null, null, "当日", emptyList(), emptyList(), listOf(EpisodeEvidence(1, quote)))
            val wire = Json.encodeToString(card).dropLast(1) + ""","coreOps":[{"category":"ARRANGEMENT","op":"RESOLVE",""" +
                """"targetId":"$key","floor":1,"quote":"$quote"}]}"""
            return CoreMemoryWireParser.parse(wire, listOf(path.first().copy(text = quote)), "", visible)
        }
        for (quote in listOf("他望向窗外", "尚未归还")) assertTrue(parse(quote, target).operations.isEmpty())
        assertTrue(parse("如约归还", emptyMap()).operations.isEmpty())
        assertEquals(key, parse("如约归还", target).operations.single().key)
    }

    @Test fun manualWinsUntilReleasedRegardlessOfClockOrder() {
        fun event(id: String, anchor: String, seq: Long, op: CoreEventOp, auto: Boolean = false) = VaultCoreEventEntity(
            "o", "book1", "s", id, anchor, if (auto) "card" else null, if (auto) 2L else null, hashes.getValue(anchor), seq, 0,
            CoreFactCategory.RELATION, "relation", op, if (auto) CoreEventOrigin.AUTO else CoreEventOrigin.MANUAL,
            CoreEventStatus.ACTIVE, if (op == CoreEventOp.UPSERT) Json.encodeToString(CoreEventPayload(text = id)) else null,
            20 - seq, 20 - seq)
        val card = VaultEpisodeEntity("o", "book1", "s", "card", "u2", "a2", hashes.getValue("a2"), 2,
            EpisodeStatus.READY, 0, extractRevision = 2)
        val events = listOf(event("first", "a1", 1, CoreEventOp.UPSERT), event("manual", "a1", 2, CoreEventOp.UPSERT),
            event("auto", "a2", 4, CoreEventOp.UPSERT, true))
        fun render(rows: List<VaultCoreEventEntity>) = CoreMemoryFoldLogic.fold(path, rows, listOf(card)).render()
        assertTrue("manual" in render(events.reversed()))
        assertFalse("auto" in render(events))
        assertTrue("auto" in render(events + event("release", "a1", 3, CoreEventOp.RELEASE_AUTO)))
    }
}
