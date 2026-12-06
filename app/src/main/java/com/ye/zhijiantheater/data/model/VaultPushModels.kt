package com.ye.zhijiantheater.data.model

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class SyncPushRequest(
    val schemaVersion: Int = 1, val bookId: String,
    val sessions: List<SyncPushSessionItem> = emptyList(),
    @EncodeDefault(EncodeDefault.Mode.NEVER) val archive: SyncPushArchivePayload? = null,
)

@Serializable
data class SyncPushSessionItem(
    val localSessionId: String, val title: String, val model: String, val archived: Boolean,
    val createdAtMs: Long, val updatedAtMs: Long, val recapSnapshot: String, val recapVersion: Int?,
    val recapStoryDate: String, val headMsgId: String, val nodes: List<SyncPushNodeItem>,
    // Local acknowledgement needs the cumulative count even when the true head falls in an earlier slice.
    @Transient val precedingNodeCount: Int = 0,
)

@Serializable
data class SyncPushNodeItem(
    val id: String, val parentId: String, val orderIndex: Int, val role: String, val text: String,
    val time: String, val tsMs: Long, val sourceDevice: String, val isOoc: Boolean, val kind: String,
    val tombstone: Boolean, val model: String, val requestId: String, val turnId: String,
    val usage: TokenUsage?, val saveSummary: String,
)

@Serializable
data class SyncPushArchivePayload(val commits: List<SyncPushArchiveCommit>, val tipFiles: Map<String, String>)

@Serializable
data class SyncPushArchiveCommit(
    val saveId: String, val opId: String, val baseRev: String, val expectedNewRev: String,
    val coversUpToMsgId: String, val coveredTurnRefs: List<String>, val coveredTurns: List<SyncPushTurnItem>,
    val rawEnvelope: String, val createdAtMs: Long,
)

@Serializable
data class SyncPushTurnItem(val id: String, val role: String, val text: String)

@Serializable
data class SyncPushResponse(
    val ok: Boolean, val schemaVersion: Int, val gatewayId: String, val bookId: String,
    val legacyProjectId: String, val sessions: List<SyncPushSessionReceipt>, val archive: SyncPushArchiveResult? = null,
)

@Serializable
data class SyncPushSessionReceipt(val localSessionId: String, val remoteSessionId: String, val headMsgId: String, val nodeCount: Int)

@Serializable
data class SyncPushArchiveResult(
    val status: String, val baseRev: String, val phoneHeadRev: String, val headRev: String, val version: Int? = null,
    val appliedCount: Int = 0, val forkId: String = "", val macFiles: Map<String, String> = emptyMap(),
)

@Serializable
data class VaultArchiveForkSummary(
    val bookId: String, val legacyProjectId: String, val title: String, val baseRev: String,
    val phoneHeadRev: String, val macHeadRev: String, val phoneVersion: Int?, val macVersion: Int?,
    val forkId: String = "", val macFilesAvailable: Boolean = true,
)

@Serializable
data class VaultSessionPromotion(val bookId: String, val legacyProjectId: String, val localSessionId: String, val remoteSessionId: String)

@Serializable
data class VaultPendingBook(val legacyProjectId: String, val sessions: Int, val saves: Int)
