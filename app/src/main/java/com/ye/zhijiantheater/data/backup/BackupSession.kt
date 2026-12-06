package com.ye.zhijiantheater.data.backup

import com.ye.zhijiantheater.data.local.*
import kotlinx.serialization.Serializable

@Serializable
internal data class BackupSession(
    val sessionId: String,
    val source: BackupSessionSource,
    val title: String,
    val model: String,
    val archived: Boolean,
    val turns: Int,
    val messageCount: Int,
    val headMsgId: String,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val recapSnapshot: String,
    val recapVersion: Int?,
    val recapStoryDate: String,
    val contentSha256: String,
)

internal fun VaultSessionEntity.portable() = BackupSession(
    sessionId = sessionId,
    source = BackupSessionSource.LOCAL,
    title = title,
    model = model,
    archived = archived,
    turns = turns,
    messageCount = messageCount,
    headMsgId = headMsgId,
    createdAtMs = createdAtMs,
    updatedAtMs = updatedAtMs,
    recapSnapshot = recapSnapshot,
    recapVersion = recapVersion,
    recapStoryDate = recapStoryDate,
    contentSha256 = contentSha256,
)

internal fun BackupSession.entity(targetId: String) = VaultSessionEntity(
    bookId = targetId,
    sessionId = sessionId,
    source = "local",
    title = title,
    model = model,
    archived = archived,
    turns = turns,
    messageCount = messageCount,
    headMsgId = headMsgId,
    createdAtMs = createdAtMs,
    updatedAtMs = updatedAtMs,
    recapSnapshot = recapSnapshot,
    recapVersion = recapVersion,
    recapStoryDate = recapStoryDate,
    contentSha256 = contentSha256,
)
