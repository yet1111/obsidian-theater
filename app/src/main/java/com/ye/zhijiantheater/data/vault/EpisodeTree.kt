package com.ye.zhijiantheater.data.vault

import com.ye.zhijiantheater.data.local.*
import java.nio.ByteBuffer
import java.security.MessageDigest

internal object EpisodeTree {
    const val MAX_INPUT_CHARS = 24_000
    private const val LINE_OVERHEAD_CHARS = 24

    fun chain(rows: List<VaultMessageEntity>, head: String): List<VaultMessageEntity> {
        if (head.isBlank()) return emptyList()
        val byId = rows.associateBy { it.msgId }
        if (byId.size != rows.size) return emptyList()
        var id = head
        val seen = hashSetOf<String>()
        val path = ArrayList<VaultMessageEntity>()
        while (id.isNotEmpty()) {
            val node = byId[id] ?: return emptyList()
            if (node.tombstone || !seen.add(id)) return emptyList()
            path.add(node)
            id = node.parentId
        }
        path.reverse()
        return path
    }

    internal fun digestNode(digest: MessageDigest, previous: ByteArray, node: VaultMessageEntity): ByteArray {
        digest.update(previous)
        val fields = listOf(node.msgId, node.parentId, node.role, node.kind, node.text, node.isOoc.toString(), node.tombstone.toString())
        for (field in fields) {
            val bytes = field.toByteArray(Charsets.UTF_8)
            digest.update(ByteBuffer.allocate(4).putInt(bytes.size).array())
            digest.update(bytes)
        }
        return digest.digest()
    }

    internal fun hex(bytes: ByteArray) = buildString(64) {
        val digits = "0123456789abcdef"
        for (b in bytes) {
            append(digits[(b.toInt() and 255) ushr 4])
            append(digits[b.toInt() and 15])
        }
    }

    fun hashes(path: List<VaultMessageEntity>): Map<String, String> {
        val digest = MessageDigest.getInstance("SHA-256")
        var previous = ByteArray(32)
        return path.associate { node ->
            previous = digestNode(digest, previous, node)
            node.msgId to hex(previous)
        }
    }

    fun hash(path: List<VaultMessageEntity>): String = hashes(path).values.lastOrNull().orEmpty()

    fun pairs(path: List<VaultMessageEntity>): List<Pair<VaultMessageEntity, VaultMessageEntity>> =
        path.zipWithNext().filter { (u, a) ->
            u.isStoryNode() && a.isStoryNode() && u.text.isNotBlank() && a.text.isNotBlank() &&
                u.role == "user" && a.role == "assistant" && a.parentId == u.msgId
        }

    fun segment(path: List<VaultMessageEntity>, start: String, end: String): List<VaultMessageEntity> {
        val pairs = pairs(path)
        val first = pairs.indexOfFirst { it.first.msgId == start }
        val last = pairs.indexOfFirst { it.second.msgId == end }
        if (first < 0 || last < first) return emptyList()
        return pairs.subList(first, last + 1).flatMap { (u, a) -> listOf(u, a) }
    }

    fun select(
        path: List<VaultMessageEntity>,
        cards: List<VaultEpisodeEntity>,
        evictedIds: Set<String>,
        maxInputChars: Int = MAX_INPUT_CHARS,
    ): List<VaultMessageEntity> {
        val pairs = pairs(path)
        val endpoints = pairs.mapIndexed { index, pair -> pair.second.msgId to index }.toMap()
        val starts = pairs.mapIndexed { index, pair -> pair.first.msgId to index }.toMap()
        val covered = BooleanArray(pairs.size)
        for (card in cards) {
            if (card.status == EpisodeStatus.STALE && !card.humanEdited) continue
            val start = starts[card.startUserId] ?: continue
            val end = endpoints[card.endAssistantId] ?: continue
            for (index in start..end) covered[index] = true
        }
        val first = covered.indexOfFirst { !it }
        if (first < 0) return emptyList()
        val remaining = pairs.subList(first, pairs.size).takeWhile { !covered[endpoints.getValue(it.second.msgId)] }
        val count = when {
            remaining.size >= 10 -> 10
            remaining.isNotEmpty() && (remaining.first().first.msgId in evictedIds || first + remaining.size < pairs.size) -> remaining.size
            else -> 0
        }
        if (count <= 0) return emptyList()
        val chosen = ArrayList<VaultMessageEntity>(count * 2)
        var chars = 0L
        for (pair in remaining.take(count)) {
            val added = pair.first.text.length.toLong() + pair.second.text.length.toLong() + LINE_OVERHEAD_CHARS * 2
            if (chars + added > maxInputChars) break
            chars += added
            chosen.add(pair.first)
            chosen.add(pair.second)
        }
        return chosen
    }
}
