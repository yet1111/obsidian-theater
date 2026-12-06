package com.ye.zhijiantheater.data.backup

import com.ye.zhijiantheater.data.local.*
import kotlinx.serialization.Serializable

@Serializable
internal data class BackupArchiveSnapshot(
    val rev: String,
    val sourceDevice: BackupDevice,
    val isHead: Boolean,
    val version: Int?,
    val filesJson: String,
    val saveId: String,
    val opId: String,
    val parentRev: String,
    val coversUpToMsgId: String,
    val coveredTurnRefsJson: String,
    val createdAtMs: Long,
    val coveredTurnsJson: String,
)

internal fun VaultArchiveSnapshotEntity.portable() = BackupArchiveSnapshot(
    rev = rev,
    sourceDevice = BackupDevice.ANDROID,
    isHead = isHead,
    version = version,
    filesJson = filesJson,
    saveId = saveId,
    opId = opId,
    parentRev = parentRev,
    coversUpToMsgId = coversUpToMsgId,
    coveredTurnRefsJson = coveredTurnRefsJson,
    createdAtMs = createdAtMs,
    coveredTurnsJson = coveredTurnsJson,
)

internal fun BackupArchiveSnapshot.entity(targetId: String) = VaultArchiveSnapshotEntity(
    bookId = targetId,
    rev = rev,
    isHead = isHead,
    version = version,
    filesJson = filesJson,
    saveId = saveId,
    opId = opId,
    parentRev = parentRev,
    coversUpToMsgId = coversUpToMsgId,
    coveredTurnRefsJson = coveredTurnRefsJson,
    sourceDevice = "android",
    createdAtMs = createdAtMs,
    envelopeJson = "",
    coveredTurnsJson = coveredTurnsJson,
)
