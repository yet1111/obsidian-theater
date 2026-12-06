package com.ye.zhijiantheater.data.backup

import com.ye.zhijiantheater.data.local.*
import kotlinx.serialization.Serializable

@Serializable
internal data class BackupCharacterCard(
    val sourceFormat: String,
    val specVersion: String,
    val cardFingerprint: String,
    val creator: String,
    val tagsJson: String,
    val alternateGreetingsJson: String,
    val extensionsSummaryJson: String,
    val importedAtMs: Long,
)

internal fun VaultCharacterCardEntity.portable() = BackupCharacterCard(
    sourceFormat = sourceFormat,
    specVersion = specVersion,
    cardFingerprint = cardFingerprint,
    creator = creator,
    tagsJson = tagsJson,
    alternateGreetingsJson = alternateGreetingsJson,
    extensionsSummaryJson = extensionsSummaryJson,
    importedAtMs = importedAtMs,
)

internal fun BackupCharacterCard.entity(targetId: String) = VaultCharacterCardEntity(
    bookId = targetId,
    sourceFormat = sourceFormat,
    specVersion = specVersion,
    cardFingerprint = cardFingerprint,
    creator = creator,
    tagsJson = tagsJson,
    alternateGreetingsJson = alternateGreetingsJson,
    extensionsSummaryJson = extensionsSummaryJson,
    importedAtMs = importedAtMs,
)
