package com.ye.zhijiantheater.data.backup

import com.ye.zhijiantheater.data.local.*
import kotlinx.serialization.Serializable

@Serializable
internal data class BackupTurnDraft(
    val sessionId: String,
    val requestId: String,
    val turnId: String,
    val attempt: Int,
    val seq: Int,
    val status: BackupDraftStatus,
    val mode: String,
    val targetMsgId: String,
    val targetUserMsgId: String,
    val expectedHeadMsgId: String,
    val preallocUserMsgId: String,
    val preallocAssistantMsgId: String,
    val userText: String,
    val partialText: String,
    val model: String,
    val errorReason: String,
    val updatedAtMs: Long,
)

internal fun VaultTurnDraftEntity.portable() = BackupTurnDraft(
    sessionId = sessionId,
    requestId = requestId,
    turnId = turnId,
    attempt = attempt,
    seq = seq,
    status = BackupDraftStatus.INTERRUPTED,
    mode = mode,
    targetMsgId = targetMsgId,
    targetUserMsgId = targetUserMsgId,
    expectedHeadMsgId = expectedHeadMsgId,
    preallocUserMsgId = preallocUserMsgId,
    preallocAssistantMsgId = preallocAssistantMsgId,
    userText = userText,
    partialText = partialText,
    model = model,
    errorReason = "",
    updatedAtMs = updatedAtMs,
)

internal fun BackupTurnDraft.entity(targetId: String, owner: String) = VaultTurnDraftEntity(
    expectedHistoryEpoch = -1,
    ownerKey = owner,
    bookId = targetId,
    sessionId = sessionId,
    requestId = requestId,
    turnId = turnId,
    attempt = attempt,
    seq = seq,
    mode = mode,
    targetMsgId = targetMsgId,
    targetUserMsgId = targetUserMsgId,
    expectedHeadMsgId = expectedHeadMsgId,
    preallocUserMsgId = preallocUserMsgId,
    preallocAssistantMsgId = preallocAssistantMsgId,
    userText = userText,
    partialText = partialText,
    model = model,
    status = "INTERRUPTED",
    errorReason = errorReason,
    updatedAtMs = updatedAtMs,
)
