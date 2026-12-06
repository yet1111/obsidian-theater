package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.local.VaultMessageEntity
import com.ye.zhijiantheater.data.local.VaultSessionEntity
import com.ye.zhijiantheater.data.vault.BranchOpResult
import com.ye.zhijiantheater.data.vault.CARD_GREETING_KIND
import com.ye.zhijiantheater.data.vault.LocalStoryBranchLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalStoryBranchLogicTest {
    private fun session(head: String = "m4", source: String = "local", title: String = "初雪之夜") =
        VaultSessionEntity(
            bookId = "book1",
            sessionId = "local_src",
            source = source,
            title = title,
            model = "relay:p1:m1",
            headMsgId = head,
            turns = 2,
            messageCount = 5,
            createdAtMs = 100L,
            updatedAtMs = 500L,
            recapSnapshot = "旧停点",
        )

    private fun msg(
        id: String,
        parent: String,
        role: String,
        text: String,
        order: Int,
        kind: String = "",
        requestId: String = "req_$id",
    ) = VaultMessageEntity(
        bookId = "book1",
        sessionId = "local_src",
        msgId = id,
        orderIndex = order,
        parentId = parent,
        role = role,
        text = text,
        tsMs = 100L + order,
        kind = kind,
        requestId = requestId,
    )

    private fun sampleChain() = listOf(
        msg("m0", "", "assistant", "开场白一", 0, kind = CARD_GREETING_KIND),
        msg("m1", "m0", "user", "第一句玩家输入", 1),
        msg("m2", "m1", "assistant", "第一轮回复", 2),
        msg("m3", "m2", "user", "第二句玩家输入", 3),
        msg("m4", "m3", "assistant", "第二轮回复", 4),
    )

    @Test
    fun editAnyHistoryMessageUpdatesTextAndRejectsBlankOrSave() {
        val all = sampleChain() + msg("m5", "m4", "assistant", "已存档", 5, kind = "save")
        val sess = session(head = "m5")
        val ok = LocalStoryBranchLogic.planEditMessage(all, sess, "m2", "  修订后的第一轮回复  ", 900L)
        assertTrue(ok is BranchOpResult.Success)
        val plan = (ok as BranchOpResult.Success).value
        assertEquals("修订后的第一轮回复", plan.updatedMessage.text)
        assertEquals("m2", plan.updatedMessage.msgId)
        assertEquals(900L, plan.updatedSession.updatedAtMs)

        val blank = LocalStoryBranchLogic.planEditMessage(all, sess, "m2", "   ", 900L)
        assertTrue(blank is BranchOpResult.Failure)

        val saveEdit = LocalStoryBranchLogic.planEditMessage(all, sess, "m5", "改存档", 900L)
        assertTrue(saveEdit is BranchOpResult.Failure)
    }

    @Test
    fun deleteFromMidChainTombstonesDownstreamAndRewindsHead() {
        val all = sampleChain()
        val sess = session(head = "m4")
        assertEquals(3, LocalStoryBranchLogic.countAffectedByDeleteFrom(all, sess, "m2"))

        val res = LocalStoryBranchLogic.planDeleteFromMessage(all, sess, "m2", 1000L)
        assertTrue(res is BranchOpResult.Success)
        val plan = (res as BranchOpResult.Success).value
        assertEquals(3, plan.removedCount)
        assertEquals(listOf("m2", "m3", "m4"), plan.tombstonedMessages.map { it.msgId })
        assertTrue(plan.tombstonedMessages.all { it.tombstone })
        assertEquals("m1", plan.updatedSession.headMsgId)
        assertEquals(1, plan.updatedSession.turns)
        assertEquals(2, plan.updatedSession.messageCount)
    }

    @Test
    fun deleteFromBlockedWhenCommittedSaveExistsDownstream() {
        val all = sampleChain() + msg("m5", "m4", "assistant", "已存档", 5, kind = "save")
        val sess = session(head = "m5")
        val res = LocalStoryBranchLogic.planDeleteFromMessage(all, sess, "m2", 1000L)
        assertTrue(res is BranchOpResult.Failure)
    }

    @Test
    fun forkFromMidChainClonesPrefixRemapsIdsAndSkipsSaveNodes() {
        val all = listOf(
            msg("m0", "", "assistant", "开场白一", 0, kind = CARD_GREETING_KIND),
            msg("m1", "m0", "user", "第一句", 1),
            msg("m2", "m1", "assistant", "第一轮", 2),
            msg("ms", "m2", "assistant", "已存档", 3, kind = "save"),
            msg("m3", "ms", "user", "第二句", 4),
            msg("m4", "m3", "assistant", "第二轮", 5),
        )
        val sess = session(head = "m4")
        var seq = 0
        val res = LocalStoryBranchLogic.planForkFromMessage(
            allMessages = all,
            sourceSession = sess,
            targetMsgId = "m3",
            newSessionId = "local_fork01",
            titleOverride = null,
            nowMs = 2000L,
            idGenerator = { "id${++seq}" },
        )
        assertTrue(res is BranchOpResult.Success)
        val plan = (res as BranchOpResult.Success).value
        assertEquals("local_fork01", plan.newSession.sessionId)
        assertEquals("分支 · 初雪之夜（第2轮）", plan.newSession.title)
        assertEquals(4, plan.clonedMessages.size)
        assertEquals(listOf("m_id1", "m_id2", "m_id3", "m_id4"), plan.clonedMessages.map { it.msgId })
        assertEquals(listOf("", "m_id1", "m_id2", "m_id3"), plan.clonedMessages.map { it.parentId })
        assertTrue(plan.clonedMessages.all { it.sessionId == "local_fork01" && it.requestId.isEmpty() })
        assertEquals("m_id4", plan.newSession.headMsgId)
        assertEquals(2, plan.newSession.turns)
    }

    @Test
    fun switchOpeningGreetingAllowedOnlyBeforeFirstUserTurnAndPreservesAlternates() {
        val fresh = listOf(msg("m0", "", "assistant", "开场A", 0, kind = CARD_GREETING_KIND))
        val freshSess = session(head = "m0")
        assertTrue(LocalStoryBranchLogic.canSwitchOpeningGreeting(fresh, freshSess))

        val switched = LocalStoryBranchLogic.planSwitchOpeningGreeting(fresh, freshSess, "开场B", 1200L)
        assertTrue(switched is BranchOpResult.Success)
        assertEquals("开场B", (switched as BranchOpResult.Success).value.updatedMessage.text)

        val candidates = LocalStoryBranchLogic.mergeGreetingCandidates("开场A", listOf("开场B", "开场C", "开场A"))
        assertEquals(listOf("开场A", "开场B", "开场C"), candidates)
        assertEquals(listOf("开场A", "开场C"), LocalStoryBranchLogic.updatedAlternateList(candidates, "开场B"))

        val started = sampleChain()
        val startedSess = session(head = "m4")
        assertFalse(LocalStoryBranchLogic.canSwitchOpeningGreeting(started, startedSess))
        assertTrue(LocalStoryBranchLogic.planSwitchOpeningGreeting(started, startedSess, "开场B", 1200L) is BranchOpResult.Failure)
    }
}
