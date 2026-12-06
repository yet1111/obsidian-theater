package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.vault.*
import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.data.relay.*
import org.junit.Assert.*
import org.junit.Test

class EpisodeMemoryInvariantTest {
    private fun node(id: String, parent: String, role: String) =
        VaultMessageEntity("book", "session", id, parentId = parent, role = role, text = "沈舟把铜钥匙放回旧码头")

    private val user = node("u", "", "user")
    private val reply = node("a", "u", "assistant")

    @Test fun editedHistoryRejectsPendingDraftEvenWhenHeadIsUnchanged() {
        val session = VaultSessionEntity("book", "session", source = "local", headMsgId = "a")
        val edit = LocalStoryBranchLogic.planEditMessage(listOf(user, reply), session, "u", "改词", 1)
        assertNotEquals(session, (edit as BranchOpResult.Success).value.updatedSession.copy(updatedAtMs = session.updatedAtMs))
    }

    @Test fun invalidParentsAndSiblingEndingsCannotSupplyMemory() {
        val sibling = node("b", "u", "assistant")
        val tree = listOf(user, reply, sibling)
        assertEquals(listOf(user, sibling), EpisodeTree.chain(tree, "b"))
        assertTrue(EpisodeTree.chain(tree, "missing").isEmpty())
        assertTrue(EpisodeTree.chain(listOf(user.copy(parentId = "a"), reply), "a").isEmpty())
        assertTrue(EpisodeTree.chain(listOf(user.copy(tombstone = true), reply), "a").isEmpty())
        assertNotEquals(EpisodeTree.hash(listOf(user, reply)), EpisodeTree.hash(listOf(user.copy(text = "改写"), reply)))
    }

    @Test fun actualWireMustDisableThinkingWithinTheHardOutputLimitBeforePaidDispatch() {
        fun request(protocol: String, model: String) = DirectRelayRequest(
            RelayProfile(protocol = protocol, maxTokens = 24_000), model, "摘要", listOf(DirectRelayTurn("user", "正文")),
            reasoningEffortOverride = "off", maxTokensOverride = 768, attempts = RelayAttempts.SINGLE,
        )
        for ((protocol, model) in listOf("openai" to "gpt-4o", "anthropic" to "claude-sonnet", "gemini" to "gemini-2.5-flash")) {
            val request = request(protocol, model)
            EpisodeRelayBudget.verify(request)
            assertTrue(runCatching { EpisodeRelayBudget.verify(request.copy(maxTokensOverride = 8192)) }.isFailure)
        }
        assertTrue(runCatching { EpisodeRelayBudget.verify(request("gemini", "gemini-3-pro")) }.isFailure)
    }

    @Test fun shortChineseNamesAndCompatibilityCharactersMatchWithoutTokenizers() {
        assertTrue(EpisodeContent.normalize(user.text).contains(EpisodeContent.normalize("沈舟")))
        assertEquals("abc 铜钥匙", EpisodeContent.normalize(" ＡＢＣ　铜钥匙 "))
    }
}
