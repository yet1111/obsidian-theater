package com.ye.zhijiantheater.data.model

import kotlinx.serialization.Serializable

@Serializable
data class RequestStatusResponse(
    val ok: Boolean = false,
    val status: String = "unknown", // "running" | "completed" | "accepted_incomplete" | "unknown"
    val sessionId: String = "",
    val requestId: String = "",
    val taskId: String = "",
    val seq: Int = 0,
    val userMsgId: String = "",
    val assistantMsgId: String = "",
    val error: String? = null,
)

@Serializable
data class SwipeSelectResponse(
    val ok: Boolean = false,
    val sessionId: String = "",
    val msgId: String = "",
    val activeVariantId: String = "",
    val text: String = "",
    val model: String = "",
    val pairedUserMsgId: String = "",
    val pairedUserText: String = "",
    val variants: List<MessageVariant> = emptyList(),
    val error: String? = null,
)

/** Isolated high-frequency live streaming state (collected ONLY by the streaming bubble to guarantee 0 parent recompositions at 120Hz). */
data class StreamingLiveState(
    val active: Boolean = false,
    val projectId: String = "",
    val sessionId: String = "",
    val taskId: String = "",
    val lastSeq: Int = 0,
    val mode: String = "normal", // "normal" | "swipe" | "edit_last"
    val targetMsgId: String = "",
    val text: String = "",
    val status: String = "",
    val isResuming: Boolean = false,
    val replaceVersion: Int = 0,
)

@Serializable
data class ActiveStreamCursor(
    val projectId: String = "",
    val sessionId: String = "",
    val taskId: String = "",
    val requestId: String = "",
    val lastSeq: Int = 0,
    val mode: String = "normal",
    val targetMsgId: String = "",
    val updatedAt: Long = 0L,
)

/** Sealed volume commemorative colophon card stored strictly in local Room DB. */
@Serializable
data class VolumeColophonCard(
    val id: String = "",
    val projectId: String = "",
    val sessionId: String = "",
    val novelTitle: String = "",
    val heroineName: String = "",
    val volumeTitle: String = "",
    val storyDate: String = "",
    val stageLabel: String = "",
    val archiveVersion: Int? = null,
    val turns: Int = 0,
    val highlightQuote: String = "",
    val summary: String = "",
    val closingExcerpt: String = "",
    val coverImageUrl: String = "",
    val createdAt: Long = 0L,
)

/** Pure local 3-line return recap shown only when returning after >6 hours away (zero tokens). */
data class ReturnRecapSnapshot(
    val projectId: String = "",
    val awayHours: Int = 0,
    val timeAndStage: String = "",
    val stopPointLine: String = "",
    val lastLine: String = "",
)

/** Computed context waterline telemetry for the subtle 1px topbar shimmer. */
data class ContextWaterlineState(
    val ratio: Float = 0f,
    val level: String = "hidden", // "hidden" (<70%) | "warm" (70%-84%) | "hot" (>=85% or cache drop)
    val cacheDropped: Boolean = false,
    val turns: Int = 0,
    val totalTokens: Int = 0,
    val promptHint: String = "",
)

/** Subtle ambient time-of-day story tint bucket (only active when user enables storyTimeTintEnabled). */
enum class StoryTimePeriod(val label: String) {
    NEUTRAL("默认"),
    MORNING("清晨"),
    AFTERNOON("午后"),
    DUSK("黄昏"),
    NIGHT("深夜"),
}

@Serializable
data class SuggestItem(
    val tone: String = "",
    val label: String = "",
    val text: String = "",
    val reason: String = "",
)

@Serializable
data class SuggestResponse(
    val ok: Boolean = false,
    val error: String? = null,
    val items: List<SuggestItem> = emptyList(),
    val suggestions: List<SuggestItem> = emptyList(),
    val modelLabel: String = "",
    val elapsedMs: Long = 0L,
) {
    val resolvedItems: List<SuggestItem> get() = items.ifEmpty { suggestions }
}

@Serializable
data class RehearseResponse(
    val ok: Boolean = false,
    val error: String? = null,
    val reaction: String = "",
    val moodShift: String = "",
    val riskLevel: String = "safe",
    val riskNote: String = "",
    val direction: String = "",
    val draftAction: String = "",
    val modelLabel: String = "",
    val elapsedMs: Long = 0L,
)

@Serializable
data class ClipboardResponse(
    val ok: Boolean = false,
    val text: String = "",
    val error: String? = null,
)

@Serializable
data class GenericOkResponse(
    val ok: Boolean = false,
    val error: String? = null,
)

@Serializable
data class CreateSessionResponse(
    val ok: Boolean = false,
    val error: String? = null,
    val session: UnifiedSession? = null,
)

@Serializable
data class SceneGenerateResponse(
    val ok: Boolean = false,
    val error: String? = null,
    val needsConfig: Boolean = false,
    val scene: SceneItem? = null,
    val evictedSceneIds: List<String> = emptyList(),
)

@Serializable
data class MacCardImportResponse(
    val ok: Boolean = false,
    val error: String? = null,
    val projectId: String = "",
    val sessionId: String = "",
    val title: String = "",
    val folderName: String = "",
)

/** Native project lorebook card metadata & live hook trigger radar. */
@Serializable
data class LoreCardItem(
    val id: String = "",
    val file: String = "",
    val title: String = "",
    val category: String = "background", // "guard" | "background" | "stage" | ...
    val priority: Int = 0,
    val minStage: Int = 0,
    val maxStage: Int = 7,
    val inStage: Boolean = true,
    val sizeBytes: Long = 0L,
    val lastHitTurn: Int? = null,
    val cooldownLeft: Int = 0,
    val keywords: List<String> = emptyList(),
    val regexCount: Int = 0,
    val reminder: String = "",
    val enabled: Boolean = true,
    val constant: Boolean = false,
)

@Serializable
data class LoreOverview(
    val totalCount: Int = 0,
    val inStageCount: Int = 0,
    val hitCount: Int = 0,
    val turnCount: Int = 0,
    val cooldownTurns: Int = 18,
    val cards: List<LoreCardItem> = emptyList(),
)

@Serializable
data class LoreEntryDetailResponse(
    val ok: Boolean = false,
    val error: String? = null,
    val projectId: String = "",
    val id: String = "",
    val file: String = "",
    val title: String = "",
    val category: String = "background",
    val priority: Int = 0,
    val minStage: Int = 0,
    val maxStage: Int = 7,
    val keywords: List<String> = emptyList(),
    val regexCount: Int = 0,
    val reminder: String = "",
    val content: String = "",
    val sizeBytes: Long = 0L,
)

/** Per-novel mobile custom lorebook entry (keyword-triggered or always-active, stored locally in Room DB). */
@Serializable
data class LocalLoreEntry(
    val id: String = "",
    val title: String = "",
    val keywords: List<String> = emptyList(),
    val content: String = "",
    val enabled: Boolean = true,
    val alwaysActive: Boolean = false,
    val updatedAt: Long = 0L,
)

/** Per-novel persistent memory pin or director note (stored strictly in local Room DB). */
@Serializable
data class MemoryPinItem(
    val id: String = "",
    val text: String = "",
    val enabled: Boolean = true,
    val createdAt: Long = 0L,
)

/** Per-novel local reading fine-tuning (stored locally without polluting novel dirs). */
@Serializable
data class LocalTypographyStyle(
    val lineHeightMultiplier: Float = 1.78f, // 1.50f .. 2.15f
    val paragraphSpacingDp: Float = 11f,     // 6f .. 22f
    val fontSizeOverrideSp: Float? = null,
    val horizontalPaddingDp: Float = 16f,
    val firstLineIndent: Boolean = false,
    val cjkLatinSpacing: Boolean = true,
    val presetId: String = "",
)

/** Per-session saved reading scroll anchor (anchored primarily by message ID, index fallback). */
@Serializable
data class ReadingAnchor(
    val firstVisibleIndex: Int = 0,
    val firstVisibleOffset: Int = 0,
    val updatedAt: Long = 0L,
    val anchorMsgId: String = "",
)

/** Idempotent send receipt tracked locally across transient network drops. */
enum class SendReceiptStatus {
    SENDING,
    ACCEPTED,
    FAILED_RETRYABLE,
    NEEDS_VERIFICATION,
}

data class SendReceipt(
    val requestId: String,
    val projectId: String,
    val sessionId: String,
    val localMsgId: String,
    val text: String,
    val status: SendReceiptStatus,
    val errorDetail: String = "",
    val attachedOneShotNote: String = "",
)

/** Lightbox item enabling smooth horizontal swipe browsing across gallery & scenes. */
data class LightboxItem(
    val fullUrl: String,
    val title: String,
    val sceneId: String? = null,
    val galleryFile: String? = null,
    val subtitle: String = "",
) {
    val stableKey: String
        get() = sceneId?.takeIf { it.isNotBlank() }?.let { "sc:$it" }
            ?: galleryFile?.takeIf { it.isNotBlank() }?.let { "gal:$it" }
            ?: "url:$fullUrl"
}
