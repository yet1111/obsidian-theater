package com.ye.zhijiantheater.data.backup

import com.ye.zhijiantheater.data.local.*
import kotlinx.serialization.Serializable

@Serializable
internal data class BackupAsset(
    val assetKey: String,
    val kind: String,
    val fileParam: String,
    val label: String,
    val group: String,
    val mime: String,
    val sha256: String,
    val sizeBytes: Long,
    val localReady: Boolean,
    val sceneId: String,
    val msgId: String,
    val caption: String,
)

internal fun VaultAssetEntity.portable() = BackupAsset(
    assetKey = assetKey,
    kind = kind,
    fileParam = fileParam,
    label = label,
    group = group,
    mime = mime,
    sha256 = sha256,
    sizeBytes = sizeBytes,
    localReady = true,
    sceneId = sceneId,
    msgId = msgId,
    caption = caption,
)

internal fun BackupAsset.entity(targetId: String, localPath: String) = VaultAssetEntity(
    bookId = targetId,
    assetKey = assetKey,
    kind = kind,
    fileParam = fileParam,
    label = label,
    group = group,
    mime = mime,
    sha256 = sha256,
    sizeBytes = sizeBytes,
    downloadPath = localPath,
    sceneId = sceneId,
    msgId = msgId,
    caption = caption,
    localReady = true,
)
