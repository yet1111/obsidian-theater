package com.ye.zhijiantheater.data.vault

import com.ye.zhijiantheater.data.local.VaultDao
import com.ye.zhijiantheater.data.local.VaultM2Dao
import com.ye.zhijiantheater.data.local.VaultPromptReplayDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

data class OpeningGreetingChoices(
    val activeText: String,
    val candidates: List<String>,
    val canSwitch: Boolean,
)

class LocalStoryBranchEngine(
    private val dao: VaultDao,
    private val m2Dao: VaultM2Dao,
    private val promptReplay: VaultPromptReplayDao,
    private val txRunner: VaultTransactionRunner,
    private val json: Json,
    private val currentOwner: () -> String,
    private val memory: EpisodeMemoryEngine? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val idGenerator: () -> String = { UUID.randomUUID().toString().replace("-", "") },
) {
    private suspend fun <T> mutate(owner: String, project: String, session: String, revises: Boolean = true, block: suspend () -> T): T {
        val engine = memory ?: return txRunner.run(block)
        val book = dao.findOwnedNovel(project, owner)?.bookId ?: return txRunner.run(block)
        val ticket = engine.ticket()
        val action = suspend {
            txRunner.run {
                check(ticket.first == owner && engine.ticket() == ticket)
                block().also { check(engine.ticket() == ticket) }
            }
        }
        val key = SessionScopeKey(owner, book, session)
        return if (revises) engine.gate.revise(key, action) else engine.gate.edit(key, action)
    }

    suspend fun editMessage(
        projectId: String,
        sessionId: String,
        msgId: String,
        newText: String,
    ): BranchOpResult<Unit> = withContext(Dispatchers.IO) {
        val owner = currentOwner()
        mutate(owner, projectId, sessionId) run@{
            val novel = dao.findOwnedNovel(projectId, owner)
                ?: return@run BranchOpResult.Failure("找不到当前本机书目")
            val session = dao.findSession(novel.bookId, sessionId)
                ?: return@run BranchOpResult.Failure("找不到当前本机章节")
            val all = dao.listMessages(novel.bookId, sessionId)
            when (val res = LocalStoryBranchLogic.planEditMessage(all, session, msgId, newText, clock())) {
                is BranchOpResult.Failure -> res
                is BranchOpResult.Success -> {
                    memory?.cards?.invalidate(owner, novel.bookId, sessionId, all, res.value.updatedMessage.msgId)
                    dao.upsertMessages(listOf(res.value.updatedMessage))
                    dao.upsertSession(res.value.updatedSession)
                    promptReplay.deleteAllForSession(novel.bookId, sessionId)
                    BranchOpResult.Success(Unit)
                }
            }
        }
    }

    suspend fun deleteFromMessage(
        projectId: String,
        sessionId: String,
        msgId: String,
    ): BranchOpResult<Int> = withContext(Dispatchers.IO) {
        val owner = currentOwner()
        mutate(owner, projectId, sessionId) run@{
            val novel = dao.findOwnedNovel(projectId, owner)
                ?: return@run BranchOpResult.Failure("找不到当前本机书目")
            val session = dao.findSession(novel.bookId, sessionId)
                ?: return@run BranchOpResult.Failure("找不到当前本机章节")
            val all = dao.listMessages(novel.bookId, sessionId)
            when (val res = LocalStoryBranchLogic.planDeleteFromMessage(all, session, msgId, clock())) {
                is BranchOpResult.Failure -> res
                is BranchOpResult.Success -> {
                    memory?.cards?.invalidate(owner, novel.bookId, sessionId, all, msgId)
                    dao.upsertMessages(res.value.tombstonedMessages)
                    dao.upsertSession(res.value.updatedSession)
                    promptReplay.deleteAllForSession(novel.bookId, sessionId)
                    BranchOpResult.Success(res.value.removedCount)
                }
            }
        }
    }

    suspend fun forkFromMessage(
        projectId: String,
        sessionId: String,
        msgId: String,
        titleOverride: String? = null,
    ): BranchOpResult<String> = withContext(Dispatchers.IO) {
        val owner = currentOwner()
        mutate(owner, projectId, sessionId, revises = false) run@{
            val novel = dao.findOwnedNovel(projectId, owner)
                ?: return@run BranchOpResult.Failure("找不到当前本机书目")
            val session = dao.findSession(novel.bookId, sessionId)
                ?: return@run BranchOpResult.Failure("找不到当前本机章节")
            val all = dao.listMessages(novel.bookId, sessionId)
            if (memory != null && EpisodeTree.chain(all, session.headMsgId).none { it.msgId == msgId }) {
                return@run BranchOpResult.Failure("无法证明分叉来源")
            }
            val newSessionId = "local_" + idGenerator().lowercase().take(12)
            val res = LocalStoryBranchLogic.planForkFromMessage(
                allMessages = all,
                sourceSession = session,
                targetMsgId = msgId,
                newSessionId = newSessionId,
                titleOverride = titleOverride,
                nowMs = clock(),
                idGenerator = idGenerator,
            )
            when (res) {
                is BranchOpResult.Failure -> res
                is BranchOpResult.Success -> {
                    dao.writeLocalSession(
                        expected = null,
                        session = res.value.newSession,
                        messages = res.value.clonedMessages,
                        radar = null,
                    )
                    memory?.cards?.fork(owner, novel.bookId, sessionId, all, res.value)
                    BranchOpResult.Success(newSessionId)
                }
            }
        }
    }

    suspend fun loadOpeningGreetings(projectId: String, sessionId: String): OpeningGreetingChoices? =
        withContext(Dispatchers.IO) {
            val owner = currentOwner()
            val novel = dao.findOwnedNovel(projectId, owner) ?: return@withContext null
            val session = dao.findSession(novel.bookId, sessionId) ?: return@withContext null
            val all = dao.listMessages(novel.bookId, sessionId)
            val chain = StandaloneSessionTreeLogic.resolveActiveChain(all, session.headMsgId)
            val opening = chain.firstOrNull { !it.tombstone && it.role == "assistant" && it.kind == CARD_GREETING_KIND }
                ?: chain.firstOrNull { it.isStoryNode() && it.role == "assistant" }
                ?: return@withContext null
            val card = m2Dao.findCard(novel.bookId)
            val alternates = card?.alternateGreetingsJson?.let { raw ->
                try {
                    json.decodeFromString<List<String>>(raw)
                } catch (invalid: IllegalArgumentException) {
                    emptyList()
                }
            }.orEmpty()
            val candidates = LocalStoryBranchLogic.mergeGreetingCandidates(opening.text, alternates)
            OpeningGreetingChoices(
                activeText = opening.text.trim(),
                candidates = candidates,
                canSwitch = candidates.size > 1 && LocalStoryBranchLogic.canSwitchOpeningGreeting(all, session),
            )
        }

    suspend fun switchOpeningGreeting(
        projectId: String,
        sessionId: String,
        newGreetingText: String,
    ): BranchOpResult<Unit> = withContext(Dispatchers.IO) {
        val owner = currentOwner()
        mutate(owner, projectId, sessionId) run@{
            val novel = dao.findOwnedNovel(projectId, owner)
                ?: return@run BranchOpResult.Failure("找不到当前本机书目")
            val session = dao.findSession(novel.bookId, sessionId)
                ?: return@run BranchOpResult.Failure("找不到当前本机章节")
            val all = dao.listMessages(novel.bookId, sessionId)
            val oldChain = StandaloneSessionTreeLogic.resolveActiveChain(all, session.headMsgId)
            val oldOpening = oldChain.firstOrNull { !it.tombstone && it.role == "assistant" && it.kind == CARD_GREETING_KIND }
                ?: oldChain.firstOrNull { it.isStoryNode() && it.role == "assistant" }
            val res = LocalStoryBranchLogic.planSwitchOpeningGreeting(all, session, newGreetingText, clock())
            when (res) {
                is BranchOpResult.Failure -> res
                is BranchOpResult.Success -> {
                    memory?.cards?.invalidate(owner, novel.bookId, sessionId, all, res.value.updatedMessage.msgId)
                    dao.upsertMessages(listOf(res.value.updatedMessage))
                    dao.upsertSession(res.value.updatedSession)
                    promptReplay.deleteAllForSession(novel.bookId, sessionId)
                    val card = m2Dao.findCard(novel.bookId)
                    if (card != null && oldOpening != null) {
                        val existing = try {
                            json.decodeFromString<List<String>>(card.alternateGreetingsJson)
                        } catch (invalid: IllegalArgumentException) {
                            emptyList()
                        }
                        val allCandidates = LocalStoryBranchLogic.mergeGreetingCandidates(oldOpening.text, existing)
                        val nextAlts = LocalStoryBranchLogic.updatedAlternateList(allCandidates, newGreetingText)
                        m2Dao.deleteCard(novel.bookId)
                        m2Dao.insertCard(card.copy(alternateGreetingsJson = json.encodeToString(nextAlts)))
                    }
                    BranchOpResult.Success(Unit)
                }
            }
        }
    }
}
