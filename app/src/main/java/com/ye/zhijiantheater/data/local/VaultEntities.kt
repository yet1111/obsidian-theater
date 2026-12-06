package com.ye.zhijiantheater.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "vault_novels",
    indices = [Index(value = ["legacyProjectId"]), Index(value = ["lastUpdatedMs"])],
)
data class VaultNovelEntity(
    @PrimaryKey val bookId: String,
    val legacyProjectId: String = "",
    val archetype: String = "",
    val name: String = "",
    val title: String = "",
    val heroineName: String = "",
    val playerName: String = "",
    val stage: Int? = null,
    val stageLabel: String = "",
    val storyDate: String = "",
    val version: Int? = null,
    val stopPoint: String = "",
    val suggestedChapterTitle: String = "",
    val heroineAvatarAssetKey: String = "",
    val playerAvatarAssetKey: String = "",
    val coverBgAssetKey: String = "",
    val bgEnabled: Boolean = false,
    val archiveRev: String = "",
    val archiveFileHashesJson: String = "{}",
    val geminiSha256: String = "",
    val geminiBytes: Long = 0L,
    val geminiMd: String? = null,
    val agentsSha256: String = "",
    val agentsMd: String? = null,
    val loreManifestHash: String = "",
    val prefsJson: String = "{}",
    val momentJson: String? = null,
    val highlightsJson: String = "[]",
    val lastUpdatedMs: Long = 0L,
)

@Entity(
    tableName = "vault_lore_entries",
    primaryKeys = ["bookId", "entryId"],
    indices = [Index(value = ["bookId"])],
)
data class VaultLoreEntryEntity(
    val bookId: String,
    val entryId: String,
    val file: String = "",
    val title: String = "",
    val category: String = "",
    val priority: Int = 0,
    val minStage: Int = 0,
    val maxStage: Int = 0,
    val keywordsJson: String = "[]",
    val regexPatternsJson: String = "[]",
    val excludeRegexJson: String = "[]",
    val minScore: Double = 1.0,
    val keywordWeight: Double = 1.0,
    val reminder: String = "",
    val content: String = "",
    val contentSha256: String = "",
    val metaSha256: String = "",
    val sizeBytes: Long = 0L,
    @ColumnInfo(defaultValue = "1") val enabled: Boolean = true,
    @ColumnInfo(defaultValue = "0") val constant: Boolean = false,
    @ColumnInfo(defaultValue = "'[]'") val secondaryKeysJson: String = "[]",
    @ColumnInfo(defaultValue = "'AND_ANY'") val secondaryMode: String = "AND_ANY",
    @ColumnInfo(defaultValue = "0") val caseSensitive: Boolean = false,
    @ColumnInfo(defaultValue = "0") val useRegex: Boolean = false,
)

@Entity(
    tableName = "vault_sessions",
    primaryKeys = ["bookId", "sessionId"],
    indices = [Index(value = ["bookId", "updatedAtMs"])],
)
data class VaultSessionEntity(
    val bookId: String,
    val sessionId: String,
    val source: String = "",
    val title: String = "",
    val model: String = "",
    val archived: Boolean = false,
    val turns: Int = 0,
    val messageCount: Int = 0,
    val headMsgId: String = "",
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
    val recapSnapshot: String = "",
    val recapVersion: Int? = null,
    val recapStoryDate: String = "",
    val contentSha256: String = "",
    @ColumnInfo(defaultValue = "0") val historyEpoch: Long = 0,
)

@Entity(
    tableName = "vault_messages",
    primaryKeys = ["bookId", "sessionId", "msgId"],
    indices = [Index(value = ["bookId", "sessionId", "orderIndex"])],
)
data class VaultMessageEntity(
    val bookId: String,
    val sessionId: String,
    val msgId: String,
    val orderIndex: Int = 0,
    val parentId: String = "",
    val role: String = "",
    val text: String = "",
    val time: String = "",
    val tsMs: Long = 0L,
    val sourceDevice: String = "",
    val isOoc: Boolean = false,
    val kind: String = "",
    val tombstone: Boolean = false,
    val model: String = "",
    val requestId: String = "",
    val turnId: String = "",
    val activeVariantId: String = "",
    val variantsJson: String = "[]",
    val usageJson: String? = null,
    val saveSummary: String = "",
)

@Entity(
    tableName = "vault_archive_snapshots",
    primaryKeys = ["bookId", "rev"],
    indices = [Index(value = ["bookId", "isHead"]), Index(value = ["bookId", "createdAtMs"])],
)
data class VaultArchiveSnapshotEntity(
    val bookId: String,
    val rev: String,
    val isHead: Boolean = false,
    val version: Int? = null,
    val filesJson: String = "{}",
    val saveId: String = "",
    val opId: String = "",
    val parentRev: String = "",
    val coversUpToMsgId: String = "",
    val coveredTurnRefsJson: String = "[]",
    val sourceDevice: String = "",
    val createdAtMs: Long = 0L,
    @ColumnInfo(defaultValue = "''") val envelopeJson: String = "",
    @ColumnInfo(defaultValue = "'[]'") val coveredTurnsJson: String = "[]",
)

@Entity(
    tableName = "vault_assets",
    primaryKeys = ["bookId", "assetKey"],
    indices = [Index(value = ["bookId"]), Index(value = ["sha256"])],
)
data class VaultAssetEntity(
    val bookId: String,
    val assetKey: String,
    val kind: String = "",
    val fileParam: String = "",
    val label: String = "",
    val group: String = "",
    val mime: String = "",
    val sha256: String = "",
    val sizeBytes: Long = 0L,
    val downloadPath: String = "",
    val sceneId: String = "",
    val msgId: String = "",
    val caption: String = "",
    val localReady: Boolean = false,
)
