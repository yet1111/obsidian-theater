package com.ye.zhijiantheater.data.vault

import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.model.*
import com.ye.zhijiantheater.data.savecore.SaveCore
import java.util.PriorityQueue
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

data class VaultArchiveLink(val rev: String, val parentRev: String, val sourceDevice: String, val hasEnvelope: Boolean, val isHead: Boolean,
    val version: Int? = null, val hasFiles: Boolean = false)

@Serializable
data class VaultPushWatermark(val remoteSessionId: String, val headMsgId: String, val title: String,
    val archived: Boolean, val model: String, val nodeCount: Int, val receiptHeadMsgId: String = headMsgId) {
    fun acknowledged(session: VaultSessionEntity) = matches(session) && (headMsgId.isEmpty() || receiptHeadMsgId == headMsgId)
    fun matches(session: VaultSessionEntity) = session.source == "local" && headMsgId == session.headMsgId &&
        title == session.title && archived == session.archived && model == session.model && nodeCount == session.messageCount
}

data class VaultPushInventory(val novel: VaultNovelEntity, val sessions: List<VaultSessionEntity>,
    val chain: List<VaultArchiveLink>, val fork: VaultArchiveForkSummary?)

object VaultPushLogic {
    private val wireJson = Json { encodeDefaults = true }
    fun encodeRequest(request: SyncPushRequest) = wireJson.encodeToString(request)
    fun remoteSessionId(bookId: String, localSessionId: String) = "app_" + SaveCore.sha256Hex("$bookId\n$localSessionId").take(12)

    fun forkRemoteSessionId(bookId: String, localSessionId: String, headMsgId: String) =
        "app_f_" + SaveCore.sha256Hex("$bookId\n$localSessionId\n$headMsgId").take(10)
    fun promotedPrefix(bookId: String) = "vault.promoted.$bookId."
    fun forkKey(bookId: String) = "vault.fork.$bookId"
    fun sessionPrefix(bookId: String) = "vault.push.session.$bookId."

    fun ancestry(links: List<VaultArchiveLink>): List<VaultArchiveLink> {
        val index = links.associateBy { it.rev }
        val seen = hashSetOf<String>()
        return buildList {
            var node = links.singleOrNull { it.isHead }
            while (node != null) {
                val current = node
                check(seen.add(current.rev)) { "存档父链存在环" }
                add(current)
                node = index[current.parentRev]
            }
        }
    }

    fun pendingSessions(sessions: List<VaultSessionEntity>, marks: Map<String, VaultPushWatermark>) =
        sessions.filter { s ->
            val watermark = marks[s.sessionId]
            s.source == "local" && (s.messageCount > 0 || s.headMsgId.isNotBlank() || watermark != null ||
                s.title.isNotBlank() || s.recapSnapshot.isNotBlank()) && watermark?.acknowledged(s) != true
        }

    fun inventory(novel: VaultNovelEntity, sessions: List<VaultSessionEntity>, marks: Map<String, VaultPushWatermark>,
        links: List<VaultArchiveLink>, fork: VaultArchiveForkSummary?): VaultPushInventory {
        val head = links.singleOrNull { it.isHead }
        val visibleFork = fork ?: head?.takeIf { it.sourceDevice == "android" && !it.hasEnvelope &&
            novel.archiveRev.isNotBlank() && novel.archiveRev != it.rev }?.let { phone ->
            val mac = links.find { it.rev == novel.archiveRev }
            VaultArchiveForkSummary(novel.bookId, novel.legacyProjectId.ifBlank { novel.bookId }, novel.title.ifBlank { novel.name },
                phone.parentRev, phone.rev, novel.archiveRev, phone.version, mac?.version, macFilesAvailable = mac?.hasFiles == true)
        }
        val chain = if (visibleFork?.forkId.isNullOrEmpty()) ancestry(links)
            .takeWhile { it.sourceDevice == "android" && it.hasEnvelope }.asReversed() else emptyList()
        return VaultPushInventory(novel, pendingSessions(sessions, marks), chain, visibleFork)
    }

    fun session(s: VaultSessionEntity, messages: List<VaultMessageEntity>): SyncPushSessionItem {
        val nodes = messages.map { m ->
            SyncPushNodeItem(m.msgId, m.parentId, m.orderIndex, m.role, m.text, m.time, m.tsMs, m.sourceDevice,
                m.isOoc, m.kind, m.tombstone, m.model, m.requestId, m.turnId, m.usageJson?.let { Json.decodeFromString<TokenUsage>(it) }, m.saveSummary)
        }
        return SyncPushSessionItem(s.sessionId, s.title, s.model, s.archived, s.createdAtMs, s.updatedAtMs,
            s.recapSnapshot, s.recapVersion, s.recapStoryDate, s.headMsgId, nodes)
    }

    suspend fun archive(rows: List<VaultArchiveSnapshotEntity>, lookup: suspend (String) -> SyncPushTurnItem): SyncPushArchivePayload {
        val commits = rows.map { row ->
            val refs = Json.decodeFromString<List<String>>(row.coveredTurnRefsJson)
            val turns = Json.decodeFromString<List<SyncPushTurnItem>>(row.coveredTurnsJson).ifEmpty { refs.map { lookup(it) } }
            require(turns.map { it.id } == refs) { "存档轮次引用不一致" }
            SyncPushArchiveCommit(row.saveId, row.opId, row.parentRev, row.rev, row.coversUpToMsgId, refs, turns,
                row.envelopeJson, row.createdAtMs)
        }
        val files = Json.decodeFromString<Map<String, String>>(rows.last().filesJson)
        require(SaveCore.canonicalRev(files) == commits.last().expectedNewRev)
        return SyncPushArchivePayload(commits, files)
    }

    private const val MAX_BODY_BYTES = 2 * 1024 * 1024
    private const val MAX_BATCH_NODES = 500
    private fun bodyBytes(request: SyncPushRequest) = encodeRequest(request).toByteArray(Charsets.UTF_8).size

    private fun topologicalNodes(nodes: List<SyncPushNodeItem>): List<SyncPushNodeItem> {
        val ids = nodes.mapTo(hashSetOf()) { it.id }
        require(ids.size == nodes.size) { "章节包含重复节点" }
        val children = nodes.groupBy { it.parentId }
        val ready = PriorityQueue(compareBy(SyncPushNodeItem::orderIndex, SyncPushNodeItem::id))
        ready.addAll(nodes.filter { it.parentId.isEmpty() || it.parentId !in ids })
        return buildList {
            while (ready.isNotEmpty()) {
                val node = ready.remove()
                add(node)
                ready.addAll(children[node.id].orEmpty())
            }
            require(size == nodes.size) { "章节父链存在环" }
        }
    }

    fun sessionRequests(id: String, sessions: List<SyncPushSessionItem>): List<SyncPushRequest> = buildList {
        val pending = mutableListOf<SyncPushSessionItem>()
        fun flush() {
            if (pending.isNotEmpty()) add(SyncPushRequest(bookId = id, sessions = pending.toList()))
            pending.clear()
        }
        fun slice(s: SyncPushSessionItem, nodes: List<SyncPushNodeItem>, start: Int, end: Int) {
            val head = if (end == nodes.size) s.headMsgId else nodes[end - 1].id
            val item = s.copy(headMsgId = head, nodes = nodes.subList(start, end), precedingNodeCount = start)
            val request = SyncPushRequest(bookId = id, sessions = listOf(item))
            if (bodyBytes(request) <= MAX_BODY_BYTES) add(request) else {
                require(end - start > 1) { "单节点章节请求超出网关回传体积上限" }
                val middle = start + (end - start) / 2
                slice(s, nodes, start, middle)
                slice(s, nodes, middle, end)
            }
        }
        for (session in sessions) {
            require(session.nodes.size <= 2048) { "章节总节点数超出网关回传上限" }
            if (session.nodes.size > MAX_BATCH_NODES ||
                bodyBytes(SyncPushRequest(bookId = id, sessions = listOf(session))) > MAX_BODY_BYTES) {
                flush()
                require(session.nodes.isNotEmpty()) { "空章节元数据超出网关回传体积上限" }
                val nodes = topologicalNodes(session.nodes)
                for (start in nodes.indices step MAX_BATCH_NODES) slice(session, nodes, start, minOf(start + MAX_BATCH_NODES, nodes.size))
            } else {
                if (pending.size == 32 || pending.isNotEmpty() &&
                    bodyBytes(SyncPushRequest(bookId = id, sessions = pending + session)) > MAX_BODY_BYTES) flush()
                pending.add(session)
            }
        }
        flush()
    }

    suspend fun archiveRequests(id: String, rows: List<VaultArchiveSnapshotEntity>,
        lookup: suspend (String) -> SyncPushTurnItem): List<SyncPushRequest> = buildList {
        suspend fun pack(saves: List<VaultArchiveSnapshotEntity>) {
            val request = SyncPushRequest(bookId = id, archive = archive(saves, lookup))
            if (bodyBytes(request) <= MAX_BODY_BYTES) add(request) else {
                require(saves.size > 1) { "单条存档提交超出网关回传体积上限" }
                val middle = saves.size / 2
                pack(saves.take(middle))
                pack(saves.drop(middle))
            }
        }
        for (batch in rows.chunked(16)) pack(batch)
    }

    suspend fun requests(id: String, sessions: List<SyncPushSessionItem>, rows: List<VaultArchiveSnapshotEntity>,
        lookup: suspend (String) -> SyncPushTurnItem) = sessionRequests(id, sessions) + archiveRequests(id, rows, lookup)

    fun validate(request: SyncPushRequest, response: SyncPushResponse, gatewayId: String) {
        require(response.ok && response.schemaVersion == 1 && response.gatewayId == gatewayId && request.bookId == response.bookId)
        val sent = request.sessions.associateBy { it.localSessionId }
        require(response.sessions.map { it.localSessionId }.toSet() == sent.keys && response.sessions.size == sent.size)
        for (receipt in response.sessions) {
            val item = sent.getValue(receipt.localSessionId)
            val remoteId = remoteSessionId(request.bookId, item.localSessionId)
            val forkId = forkRemoteSessionId(request.bookId, item.localSessionId, item.headMsgId)
            require(receipt.remoteSessionId == remoteId || receipt.remoteSessionId == forkId && receipt.headMsgId == item.headMsgId)
            require(receipt.nodeCount >= item.nodes.size &&
                (item.headMsgId.isEmpty() || receipt.headMsgId.isNotBlank()))
        }
        val archive = request.archive
        val result = response.archive
        require((archive == null) == (result == null))
        if (archive != null && result != null) {
            require(result.baseRev == archive.commits.first().baseRev && result.phoneHeadRev == archive.commits.last().expectedNewRev)
            require(result.headRev.isNotBlank())
            when (result.status) {
                "FAST_FORWARD" -> require(result.headRev == result.phoneHeadRev)
                "ALREADY_SYNCED" -> Unit
                "DIVERGED" -> require(result.headRev != result.phoneHeadRev &&
                    (result.macFiles.isEmpty() || SaveCore.canonicalRev(result.macFiles) == result.headRev))
                else -> error("未知存档回传状态")
            }
        }
    }
}
