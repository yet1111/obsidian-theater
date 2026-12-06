package com.ye.zhijiantheater.data.vault

import com.ye.zhijiantheater.data.local.VaultMessageEntity
import java.security.MessageDigest

/** Validate all portable cards with one tree walk per session, including inactive swipe siblings. */
internal class EpisodeSourceIndex(rows: List<VaultMessageEntity>) {
    private val byId = rows.associateBy { it.msgId }
    private val fingerprints = mutableMapOf<String, ByteArray>()
    private val lastPair = mutableMapOf<String, String>()
    private val tombstonedPaths = hashSetOf<String>()

    init {
        require(byId.size == rows.size && "" !in byId)
        val children = rows.groupBy { it.parentId }
        val pending = ArrayDeque(children[""].orEmpty())
        val digest = MessageDigest.getInstance("SHA-256")
        val root = ByteArray(32)
        while (pending.isNotEmpty()) {
            val node = pending.removeFirst()
            val parent = byId[node.parentId]
            val previous = if (parent == null) root else fingerprints.getValue(parent.msgId)
            fingerprints[node.msgId] = EpisodeTree.digestNode(digest, previous, node)
            if (node.tombstone || node.parentId in tombstonedPaths) tombstonedPaths.add(node.msgId)
            val paired = parent != null && parent.role == "user" && node.role == "assistant" &&
                sequenceOf(parent, node).all { !it.isOoc && it.kind != "save" && it.text.isNotBlank() }
            lastPair[node.msgId] = if (paired) node.msgId else lastPair[node.parentId].orEmpty()
            children[node.msgId].orEmpty().forEach(pending::addLast)
        }
        require(fingerprints.size == rows.size) { "消息祖先缺失或成环" }
    }

    fun matches(end: String, hash: String) =
        end !in tombstonedPaths && fingerprints[end]?.let { EpisodeTree.hex(it) } == hash

    fun segment(start: String, end: String): List<VaultMessageEntity> {
        require(lastPair[end] == end)
        var id = end
        val reversed = ArrayList<VaultMessageEntity>(20)
        repeat(10) {
            val answer = byId.getValue(id)
            val user = byId.getValue(answer.parentId)
            reversed.add(answer)
            reversed.add(user)
            if (user.msgId == start) return reversed.asReversed()
            id = lastPair[user.parentId].orEmpty()
            require(id.isNotEmpty())
        }
        error("幕间卡超出十轮或端点分属不同分支")
    }
}
