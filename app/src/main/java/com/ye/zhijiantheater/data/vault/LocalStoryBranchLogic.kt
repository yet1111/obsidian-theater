package com.ye.zhijiantheater.data.vault

import com.ye.zhijiantheater.data.local.VaultMessageEntity
import com.ye.zhijiantheater.data.local.VaultSessionEntity

sealed interface BranchOpResult<out T> {
    data class Success<T>(val value: T) : BranchOpResult<T>
    data class Failure(val reason: String) : BranchOpResult<Nothing>
}

data class EditMessagePlan(
    val updatedMessage: VaultMessageEntity,
    val updatedSession: VaultSessionEntity,
)

data class DeleteFromPlan(
    val tombstonedMessages: List<VaultMessageEntity>,
    val updatedSession: VaultSessionEntity,
    val removedCount: Int,
)

data class ForkSessionPlan(
    val newSession: VaultSessionEntity,
    val clonedMessages: List<VaultMessageEntity>,
    val messageIdMap: Map<String, String>,
)

object LocalStoryBranchLogic {
    private const val SAVE_KIND = "save"

    fun defaultForkTitle(sourceTitle: String, turnNumber: Int): String {
        val clean = sourceTitle.trim().ifBlank { "章节" }.take(12)
        val marker = if (turnNumber > 0) "第${turnNumber}轮" else "开场"
        return "分支 · $clean（$marker）"
    }

    fun countAffectedByDeleteFrom(
        allMessages: List<VaultMessageEntity>,
        session: VaultSessionEntity,
        targetMsgId: String,
    ): Int {
        if (session.source != "local" || targetMsgId.isBlank()) return 0
        val chain = StandaloneSessionTreeLogic.resolveActiveChain(allMessages, session.headMsgId)
        val idx = chain.indexOfFirst { it.msgId == targetMsgId }
        if (idx < 0) return 0
        return chain.size - idx
    }

    fun planEditMessage(
        allMessages: List<VaultMessageEntity>,
        session: VaultSessionEntity,
        targetMsgId: String,
        newText: String,
        nowMs: Long,
    ): BranchOpResult<EditMessagePlan> {
        if (session.source != "local") return BranchOpResult.Failure("仅本机章节支持编辑历史楼层")
        val trimmed = newText.trim()
        if (trimmed.isEmpty()) return BranchOpResult.Failure("内容不能为空")
        val chain = StandaloneSessionTreeLogic.resolveActiveChain(allMessages, session.headMsgId)
        val target = chain.firstOrNull { it.msgId == targetMsgId }
            ?: return BranchOpResult.Failure("找不到目标楼层")
        if (target.kind == SAVE_KIND) return BranchOpResult.Failure("存档记录节点不支持直接编辑")
        val updatedMsg = target.copy(text = trimmed)
        val updatedSession = session.copy(updatedAtMs = maxOf(session.updatedAtMs, nowMs), historyEpoch = session.historyEpoch + 1)
        return BranchOpResult.Success(EditMessagePlan(updatedMsg, updatedSession))
    }

    fun planDeleteFromMessage(
        allMessages: List<VaultMessageEntity>,
        session: VaultSessionEntity,
        targetMsgId: String,
        nowMs: Long,
    ): BranchOpResult<DeleteFromPlan> {
        if (session.source != "local") return BranchOpResult.Failure("仅本机章节支持回溯删除")
        val chain = StandaloneSessionTreeLogic.resolveActiveChain(allMessages, session.headMsgId)
        val idx = chain.indexOfFirst { it.msgId == targetMsgId }
        if (idx < 0) return BranchOpResult.Failure("找不到目标楼层")
        val target = chain[idx]
        if (target.kind == SAVE_KIND) return BranchOpResult.Failure("存档记录节点不可直接删除")
        val toRemove = chain.subList(idx, chain.size)
        if (toRemove.any { it.kind == SAVE_KIND }) {
            return BranchOpResult.Failure("该楼层之后已写入正式存档，请改用「从此分叉平行新卷」")
        }
        val removeIds = toRemove.mapTo(HashSet(toRemove.size)) { it.msgId }
        val remainingChain = chain.subList(0, idx)
        val tombstoned = toRemove.map { it.copy(tombstone = true) }
        val newHeadId = remainingChain.lastOrNull()?.msgId.orEmpty()
        val newTurns = remainingChain.count { it.isStoryNode() && it.role == "user" }
        val visibleCount = allMessages.count { !it.tombstone && it.msgId !in removeIds }
        val updatedSession = session.copy(
            historyEpoch = session.historyEpoch + 1,
            headMsgId = newHeadId,
            turns = newTurns,
            messageCount = visibleCount,
            updatedAtMs = maxOf(session.updatedAtMs, nowMs),
        )
        return BranchOpResult.Success(DeleteFromPlan(tombstoned, updatedSession, tombstoned.size))
    }

    fun planForkFromMessage(
        allMessages: List<VaultMessageEntity>,
        sourceSession: VaultSessionEntity,
        targetMsgId: String,
        newSessionId: String,
        titleOverride: String?,
        nowMs: Long,
        idGenerator: () -> String,
    ): BranchOpResult<ForkSessionPlan> {
        if (sourceSession.source != "local") return BranchOpResult.Failure("仅本机章节支持创建平行分叉")
        if (newSessionId.isBlank()) return BranchOpResult.Failure("新章节编号无效")
        val chain = StandaloneSessionTreeLogic.resolveActiveChain(allMessages, sourceSession.headMsgId)
        val idx = chain.indexOfFirst { it.msgId == targetMsgId }
        if (idx < 0) return BranchOpResult.Failure("找不到分叉起点楼层")
        val prefix = chain.subList(0, idx + 1).filter { !it.tombstone && it.kind != SAVE_KIND }
        if (prefix.isEmpty()) return BranchOpResult.Failure("分叉起点没有可承接的正文内容")
        var parentId = ""
        val cloned = prefix.mapIndexed { order, src ->
            val clonedId = "m_" + idGenerator()
            val node = src.copy(
                sessionId = newSessionId,
                msgId = clonedId,
                orderIndex = order,
                parentId = parentId,
                requestId = "",
                tombstone = false,
                activeVariantId = "",
                variantsJson = "[]",
            )
            parentId = clonedId
            node
        }
        val turnCount = cloned.count { it.isStoryNode() && it.role == "user" }
        val title = titleOverride?.trim()?.takeIf { it.isNotBlank() }
            ?: defaultForkTitle(sourceSession.title, turnCount)
        val newSession = VaultSessionEntity(
            bookId = sourceSession.bookId,
            sessionId = newSessionId,
            source = "local",
            title = title,
            model = sourceSession.model,
            archived = false,
            headMsgId = cloned.last().msgId,
            turns = turnCount,
            messageCount = cloned.size,
            createdAtMs = nowMs,
            updatedAtMs = nowMs,
            recapSnapshot = sourceSession.recapSnapshot,
            recapVersion = sourceSession.recapVersion,
            recapStoryDate = sourceSession.recapStoryDate,
        )
        val messageIds = prefix.zip(cloned).associate { (old, new) -> old.msgId to new.msgId }
        return BranchOpResult.Success(ForkSessionPlan(newSession, cloned, messageIds))
    }

    fun canSwitchOpeningGreeting(
        allMessages: List<VaultMessageEntity>,
        session: VaultSessionEntity,
    ): Boolean {
        if (session.source != "local") return false
        val chain = StandaloneSessionTreeLogic.resolveActiveChain(allMessages, session.headMsgId)
        if (chain.any { it.isStoryNode() && it.role == "user" }) return false
        return findOpeningMessage(chain) != null
    }

    fun planSwitchOpeningGreeting(
        allMessages: List<VaultMessageEntity>,
        session: VaultSessionEntity,
        newGreetingText: String,
        nowMs: Long,
    ): BranchOpResult<EditMessagePlan> {
        if (session.source != "local") return BranchOpResult.Failure("仅本机章节支持切换开场白")
        val trimmed = newGreetingText.trim()
        if (trimmed.isEmpty()) return BranchOpResult.Failure("开场白不能为空")
        val chain = StandaloneSessionTreeLogic.resolveActiveChain(allMessages, session.headMsgId)
        if (chain.any { it.isStoryNode() && it.role == "user" }) {
            return BranchOpResult.Failure("已开始续写，请开新卷后再切换不同开场")
        }
        val opening = findOpeningMessage(chain)
            ?: return BranchOpResult.Failure("当前章节没有可切换的开场白")
        val updatedMsg = opening.copy(text = trimmed)
        val updatedSession = session.copy(updatedAtMs = maxOf(session.updatedAtMs, nowMs), historyEpoch = session.historyEpoch + 1)
        return BranchOpResult.Success(EditMessagePlan(updatedMsg, updatedSession))
    }

    fun mergeGreetingCandidates(currentOpening: String, alternates: List<String>): List<String> =
        buildList {
            val first = currentOpening.trim()
            if (first.isNotEmpty()) add(first)
            alternates.forEach { raw ->
                val clean = raw.trim()
                if (clean.isNotEmpty() && clean !in this) add(clean)
            }
        }

    fun updatedAlternateList(allCandidates: List<String>, activeGreeting: String): List<String> {
        val active = activeGreeting.trim()
        return allCandidates.map { it.trim() }.filter { it.isNotEmpty() && it != active }.distinct()
    }

    private fun findOpeningMessage(chain: List<VaultMessageEntity>): VaultMessageEntity? =
        chain.firstOrNull { !it.tombstone && it.role == "assistant" && it.kind == CARD_GREETING_KIND }
            ?: chain.firstOrNull { it.isStoryNode() && it.role == "assistant" }
}
