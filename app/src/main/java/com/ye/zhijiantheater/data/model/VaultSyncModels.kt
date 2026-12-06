package com.ye.zhijiantheater.data.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

@Serializable
data class SyncManifestResponse(
    val ok: Boolean, val schemaVersion: Int,
    val gatewayId: String,
    val generatedAtMs: Long,
    val books: List<SyncManifestBook>,
    val relayProfiles: List<RelayProfile>,
    val skippedBooks: List<SyncSkippedBook> = emptyList(),
)

@Serializable
data class SyncSkippedBook(val legacyProjectId: String = "", val bookId: String = "", val error: String = "")

@Serializable
data class SyncManifestBook(
    val bookId: String, val legacyProjectId: String,
    val archetype: String,
    val name: String, val title: String,
    val heroineName: String, val playerName: String,
    val stage: Int? = null, val stageLabel: String,
    val storyDate: String,
    val version: Int? = null,
    val stopPoint: String,
    val suggestedChapterTitle: String,
    val archiveRev: String,
    val archiveFileHashes: Map<String, String>,
    val geminiSha256: String,
    val geminiBytes: Long,
    val agentsSha256: String,
    val loreManifestHash: String,
    val loreEntries: List<SyncManifestLoreEntry>,
    val sessions: List<SyncManifestSession>,
    val heroineAvatarAssetKey: String,
    val playerAvatarAssetKey: String,
    val coverBgAssetKey: String,
    val bgEnabled: Boolean,
    val assets: List<SyncAssetItem>,
    val lastUpdatedMs: Long,
)

@Serializable
data class SyncManifestLoreEntry(
    val entryId: String,
    val file: String,
    val title: String,
    val category: String,
    val priority: Int,
    val minStage: Int, val maxStage: Int,
    val contentSha256: String,
    val metaSha256: String,
    val sizeBytes: Long,
)

@Serializable
data class SyncManifestSession(
    val sessionId: String,
    val source: String,
    val title: String,
    val model: String,
    val archived: Boolean,
    val turns: Int, val messageCount: Int,
    val headMsgId: String,
    val updatedAtMs: Long,
    val contentSha256: String,
)

@Serializable
data class SyncAssetItem(
    val assetKey: String,
    val kind: String,
    val fileParam: String, val label: String,
    val group: String,
    val mime: String,
    val sha256: String,
    val sizeBytes: Long,
    val downloadPath: String,
    val sceneId: String, val msgId: String,
    val caption: String,
)

@Serializable
data class SyncBundleResponse(
    val ok: Boolean, val schemaVersion: Int,
    val gatewayId: String,
    val generatedAtMs: Long,
    val bookId: String, val legacyProjectId: String,
    val archetype: String,
    val novel: SyncBundleNovel,
    val gemini: SyncBundleTextBlob,
    val agents: SyncBundleTextBlob,
    val archive: SyncBundleArchive,
    val lore: SyncBundleLore,
    val sessions: SyncBundleSessions,
    val assets: List<SyncAssetItem> = emptyList(),
)

@Serializable
data class SyncBundleNovel(
    val name: String, val title: String,
    val heroineName: String, val playerName: String,
    val stage: Int? = null, val stageLabel: String,
    val storyDate: String,
    val version: Int? = null,
    val stopPoint: String,
    val suggestedChapterTitle: String,
    val heroineAvatarAssetKey: String,
    val playerAvatarAssetKey: String,
    val coverBgAssetKey: String,
    val bgEnabled: Boolean,
    val prefs: JsonObject,
    val moment: JsonObject? = null,
    val highlights: JsonArray,
    val lastUpdatedMs: Long,
)

@Serializable
data class SyncBundleTextBlob(
    val sha256: String,
    val unchanged: Boolean, val content: String? = null,
)

@Serializable
data class SyncBundleArchive(
    val rev: String, val unchanged: Boolean,
    val version: Int? = null,
    val files: Map<String, String>,
    val history: List<SyncArchiveHistoryItem>,
)

@Serializable
data class SyncArchiveHistoryItem(
    val saveId: String,
    val opId: String,
    val parentRev: String,
    val newRev: String,
    val newVersion: Int? = null,
    val coversUpToMsgId: String,
    val coveredTurnRefs: List<String>,
    val sourceDevice: String, val createdAtMs: Long,
)

@Serializable
data class SyncBundleLore(
    val manifestHash: String,
    val unchanged: Boolean,
    val incremental: Boolean,
    val entries: List<SyncBundleLoreEntry>,
)

@Serializable
data class SyncBundleLoreEntry(
    val entryId: String,
    val file: String,
    val title: String,
    val category: String,
    val priority: Int,
    val minStage: Int, val maxStage: Int,
    val keywords: List<String>,
    val regexPatterns: List<String>,
    val excludeRegex: List<String>,
    val minScore: Double, val keywordWeight: Double,
    val reminder: String,
    val content: String,
    val contentSha256: String,
    val metaSha256: String,
    val sizeBytes: Long,
)

@Serializable
data class SyncBundleSessions(
    val incremental: Boolean, val items: List<SyncBundleSessionItem>,
)

@Serializable
data class SyncBundleSessionItem(
    val sessionId: String,
    val source: String,
    val title: String,
    val model: String,
    val archived: Boolean,
    val turns: Int,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val recapSnapshot: String,
    val recapVersion: Int? = null,
    val recapStoryDate: String,
    val contentSha256: String,
    val messages: List<SyncBundleMessageItem>,
)

@Serializable
data class SyncBundleMessageItem(
    val id: String, val parentId: String,
    val role: String,
    val text: String,
    val time: String,
    val tsMs: Long,
    val sourceDevice: String,
    val isOoc: Boolean, val kind: String,
    val tombstone: Boolean,
    val model: String,
    val requestId: String,
    val turnId: String, val activeVariantId: String,
    val variants: List<MessageVariant>,
    val usage: TokenUsage? = null,
    val saveSummary: String,
)

@Serializable
data class RelayExportPrepareResponse(
    val ok: Boolean,
    val exportToken: String,
    val expiresAtMs: Long,
    val ttlSec: Int,
    val confirmPhrase: String,
    val profiles: List<RelayProfile>,
    val gatewayId: String = "",
) {
    override fun toString(): String = "RelayExportPrepareResponse(redacted)"
}

@Serializable
data class RelayExportClaimResponse(
    val ok: Boolean,
    val oneTime: Boolean,
    val exportedAtMs: Long,
    val credentials: List<ExportedRelayCredential>,
    val gatewayId: String = "",
)

@Serializable
data class ExportedRelayCredential(
    val id: String,
    val name: String,
    val protocol: String,
    val baseUrl: String,
    val apiKey: String,
    val defaultModel: String,
    val models: List<String>,
    val reasoningEffort: String,
    val temperature: Double? = null, val maxTokens: Int? = null,
    val enabled: Boolean,
    val systemPromptMode: String = "system",
) {
    override fun toString(): String = "ExportedRelayCredential(redacted)"
}

@Serializable
data class VaultLocalSummary(
    val syncedBookCount: Int = 0,
    val blobCount: Int = 0,
    val blobBytes: Long = 0L,
    val encryptedCredentialCount: Int = 0,
    val lastSyncMs: Long = 0L,
    val syncing: Boolean = false,
    val pendingPushSessionCount: Int = 0,
    val pendingPushSaveCount: Int = 0,
    val divergedBooks: List<VaultArchiveForkSummary> = emptyList(),
    val pendingBooks: List<VaultPendingBook> = emptyList(),
) {
    val hasPendingPush: Boolean get() = pendingPushSessionCount > 0 || pendingPushSaveCount > 0
}
