package com.ye.zhijiantheater.data.vault

import com.ye.zhijiantheater.data.local.VaultArchiveSnapshotEntity
import com.ye.zhijiantheater.data.local.VaultMessageEntity
import com.ye.zhijiantheater.data.model.*
import com.ye.zhijiantheater.data.savecore.SaveTurnRef
import kotlinx.serialization.json.Json

internal fun VaultMessageEntity.isStoryNode() = !tombstone && !isOoc && kind != "save" &&
    (role == "user" || role == "assistant")

internal fun VaultMessageEntity.toTheaterMessage(json: Json): TheaterMessage = TheaterMessage(
    id = msgId, role = role, text = text, time = time, tsMs = tsMs, isOoc = isOoc, kind = kind,
    saveSummary = saveSummary, model = model, requestId = requestId, turnId = turnId, activeVariantId = activeVariantId,
    usage = usage(json), variants = try { json.decodeFromString(variantsJson) } catch (invalid: IllegalArgumentException) { emptyList() },
)

private fun VaultMessageEntity.usage(json: Json): TokenUsage? = try {
    usageJson?.let { json.decodeFromString<TokenUsage>(it) }
} catch (invalid: IllegalArgumentException) {
    null
}

object StandaloneSessionTreeLogic {
    data class SwipeTarget(val targetAsst: VaultMessageEntity, val pairedUser: VaultMessageEntity, val context: List<VaultMessageEntity>)
    data class EditTarget(val targetUser: VaultMessageEntity, val pairedAsst: VaultMessageEntity?, val context: List<VaultMessageEntity>)
    data class VariantSwitch(val target: VaultMessageEntity, val response: SwipeSelectResponse)

    fun resolveActiveChain(allMessages: List<VaultMessageEntity>, headMsgId: String?): List<VaultMessageEntity> {
        val byId = allMessages.associateBy { it.msgId }
        var node = headMsgId?.takeIf { it.isNotBlank() }?.let(byId::get)
            ?: return allMessages.filterNot { it.tombstone }.sortedBy { it.orderIndex }
        val seen = mutableSetOf<String>()
        val chain = mutableListOf<VaultMessageEntity>()
        while (seen.add(node.msgId)) {
            if (!node.tombstone) chain.add(node)
            node = byId[node.parentId] ?: break
        }
        return chain.asReversed()
    }

    private class Siblings(messages: List<VaultMessageEntity>, val json: Json) {
        val byId = messages.associateBy { it.msgId }
        val children = messages.filter { it.isStoryNode() && it.role == "assistant" }.groupBy { it.parentId }
        val userSlots = messages.filter { it.isStoryNode() && it.role == "user" && it.turnId.isNotBlank() }
            .groupBy { it.parentId to it.turnId }

        fun variants(node: VaultMessageEntity): List<MessageVariant> {
            val user = byId[node.parentId]?.takeIf { it.isStoryNode() && it.role == "user" }
            if (user == null) return listOf(variant(node))
            val parents = userSlots[user.parentId to user.turnId] ?: listOf(user)
            return parents.flatMap { children[it.msgId].orEmpty() }
                .sortedWith(compareBy<VaultMessageEntity> { it.orderIndex }.thenBy { it.tsMs }.thenBy { it.msgId })
                .map(::variant)
        }

        private fun variant(node: VaultMessageEntity) = MessageVariant(node.msgId, node.text, node.model, "relay",
            node.tsMs, node.usage(json), byId[node.parentId]?.text.orEmpty())
    }

    fun projectMessagesWithVariants(allMessages: List<VaultMessageEntity>, activeChain: List<VaultMessageEntity>,
        json: Json): List<TheaterMessage> {
        val siblings = Siblings(allMessages, json)
        return activeChain.filterNot { it.tombstone }.map { node ->
            val message = node.toTheaterMessage(json)
            if (node.isStoryNode() && node.role == "assistant") message.copy(activeVariantId = node.msgId,
                variants = siblings.variants(node)) else message
        }
    }

    fun resolveSwipeTarget(allMessages: List<VaultMessageEntity>, headMsgId: String, targetMsgId: String): SwipeTarget? {
        if (headMsgId.isBlank() || headMsgId != targetMsgId) return null
        val chain = resolveActiveChain(allMessages, headMsgId)
        val assistant = chain.lastOrNull()?.takeIf { it.msgId == headMsgId && it.role == "assistant" && it.isStoryNode() } ?: return null
        val user = chain.getOrNull(chain.lastIndex - 1)?.takeIf {
            it.role == "user" && it.msgId == assistant.parentId && it.isStoryNode()
        } ?: return null
        return SwipeTarget(assistant, user, chain.dropLast(2))
    }

    fun resolveEditLastTarget(allMessages: List<VaultMessageEntity>, headMsgId: String, targetUserMsgId: String): EditTarget? {
        if (headMsgId.isBlank()) return null
        val chain = resolveActiveChain(allMessages, headMsgId)
        val head = chain.lastOrNull()?.takeIf { it.msgId == headMsgId && it.isStoryNode() } ?: return null
        val assistant = head.takeIf { it.role == "assistant" }
        val user = if (assistant == null) head else chain.getOrNull(chain.lastIndex - 1)?.takeIf {
            it.msgId == assistant.parentId
        } ?: return null
        if (user.role != "user" || !user.isStoryNode() || user.msgId != targetUserMsgId) return null
        return EditTarget(user, assistant, chain.dropLast(if (assistant == null) 1 else 2))
    }

    fun resolveVariantSwitch(allMessages: List<VaultMessageEntity>, headMsgId: String, msgId: String, variantId: String,
        json: Json): VariantSwitch? {
        val swipe = resolveSwipeTarget(allMessages, headMsgId, msgId) ?: return null
        val siblings = Siblings(allMessages, json)
        val variants = siblings.variants(swipe.targetAsst)
        if (variants.none { it.id == variantId }) return null
        val target = siblings.byId[variantId] ?: return null
        val user = siblings.byId[target.parentId] ?: return null
        return VariantSwitch(target, SwipeSelectResponse(ok = true, sessionId = target.sessionId, msgId = swipe.targetAsst.msgId,
            activeVariantId = variantId, text = target.text, model = target.model, pairedUserMsgId = swipe.pairedUser.msgId,
            pairedUserText = user.text, variants = variants))
    }

    fun findUnarchivedCoveredTurns(activeChain: List<VaultMessageEntity>, archiveSnapshots: List<VaultArchiveSnapshotEntity>): List<SaveTurnRef> {
        val byRev = archiveSnapshots.associateBy { it.rev }
        val visited = hashSetOf<String>()
        val covered = hashSetOf<String>()
        var snapshot = archiveSnapshots.firstOrNull { it.isHead }
        while (snapshot != null && visited.add(snapshot.rev)) {
            covered.add(snapshot.coversUpToMsgId)
            snapshot = byRev[snapshot.parentRev]
        }
        return activeChain.drop(activeChain.indexOfLast { it.msgId in covered } + 1)
            .filter { it.isStoryNode() }.map { SaveTurnRef(it.msgId, it.role, it.text) }.takeLast(200)
    }
}
