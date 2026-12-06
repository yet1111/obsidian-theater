package com.ye.zhijiantheater.data.backup

import com.ye.zhijiantheater.data.local.*
import kotlinx.serialization.Serializable

@Serializable
internal data class BackupMessage(
    val sessionId: String,
    val msgId: String,
    val orderIndex: Int,
    val parentId: String,
    val role: String,
    val text: String,
    val time: String,
    val tsMs: Long,
    val sourceDevice: String,
    val isOoc: Boolean,
    val kind: String,
    val tombstone: Boolean,
    val model: String,
    val requestId: String,
    val turnId: String,
    val activeVariantId: String,
    val variantsJson: String,
    val usageJson: String?,
    val saveSummary: String,
)

internal fun VaultMessageEntity.portable() = BackupMessage(
    sessionId = sessionId,
    msgId = msgId,
    orderIndex = orderIndex,
    parentId = parentId,
    role = role,
    text = text,
    time = time,
    tsMs = tsMs,
    sourceDevice = sourceDevice,
    isOoc = isOoc,
    kind = kind,
    tombstone = tombstone,
    model = model,
    requestId = requestId,
    turnId = turnId,
    activeVariantId = activeVariantId,
    variantsJson = variantsJson,
    usageJson = usageJson,
    saveSummary = saveSummary,
)

internal fun BackupMessage.entity(targetId: String) = VaultMessageEntity(
    bookId = targetId,
    sessionId = sessionId,
    msgId = msgId,
    orderIndex = orderIndex,
    parentId = parentId,
    role = role,
    text = text,
    time = time,
    tsMs = tsMs,
    sourceDevice = sourceDevice,
    isOoc = isOoc,
    kind = kind,
    tombstone = tombstone,
    model = model,
    requestId = requestId,
    turnId = turnId,
    activeVariantId = activeVariantId,
    variantsJson = variantsJson,
    usageJson = usageJson,
    saveSummary = saveSummary,
)
