package com.ye.zhijiantheater.data.model

import kotlinx.serialization.Serializable

@Serializable
data class PingResponse(
    val ok: Boolean = false,
    val app: String = "",
    val name: String = "",
    val rev: String = "",
    val gatewayId: String = "",
    val lanIp: String = "",
    val httpPort: Int = 8788,
    val httpsPort: Int = 8789,
    val ts: Long = 0L,
)

@Serializable
data class MacPowerInfo(
    val known: Boolean = false,
    val percent: Int = 0,
    val charging: Boolean = false,
    val charged: Boolean = false,
    val ac: Boolean = false,
    val remaining: String = "",
)

@Serializable
data class CaffeinateStatus(
    val active: Boolean = false,
    val remainingSec: Int = 0,
)

@Serializable
data class ModelOption(
    val id: String = "",
    val label: String = "",
)

@Serializable
data class QuotaBucket(
    val id: String = "",
    val window: String = "", // "5h" | "weekly" | ...
    val label: String = "",
    val remainingPct: Int = 0,
    val remainingFraction: Double = 0.0,
    val resetTime: String = "",
    val resetTimeMs: Long = 0L,
)

@Serializable
data class QuotaGroup(
    val id: String = "", // "gemini" | "claude_gpt" | ...
    val name: String = "",
    val rawName: String = "",
    val modelsSummary: String = "",
    val buckets: List<QuotaBucket> = emptyList(),
)

@Serializable
data class QuotaResponse(
    val ok: Boolean = false,
    val fetchedAtMs: Long = 0L,
    val stale: Boolean = false,
    val remainingCredits: Int? = null,
    val groups: List<QuotaGroup> = emptyList(),
    val error: String? = null,
)

@Serializable
data class RelayDeepTestSummary(
    val ok: Boolean = false,
    val status: String = "",
    val label: String = "",
    val detail: String = "",
    val model: String = "",
    val latencyMs: Int = 0,
    val ttftMs: Int = 0,
    val testedAtMs: Long = 0L,
)

@Serializable
data class RelayProfile(
    val id: String = "",
    val ccsRef: String = "",
    val name: String = "",
    val protocol: String = "openai", // "openai" | "anthropic" | "gemini"
    val baseUrl: String = "",
    val apiKeyMasked: String = "",
    val hasApiKey: Boolean = false,
    val defaultModel: String = "",
    val models: List<String> = emptyList(),
    val reasoningEffort: String = "auto", // "auto" | "off" | "low" | "medium" | "high" | "xhigh"
    val temperature: Double? = null,
    val maxTokens: Int? = null,
    val enabled: Boolean = true,
    val lastLatencyMs: Int? = null,
    val lastTestedAtMs: Long = 0L,
    val lastDeepTest: RelayDeepTestSummary? = null,
    val systemPromptMode: String = "system", // "system" | "user_turn"
)

@Serializable
data class RelayDeepTestResponse(
    val ok: Boolean = false,
    val status: String = "",
    val label: String = "",
    val detail: String = "",
    val model: String = "",
    val latencyMs: Int = 0,
    val ttftMs: Int = 0,
    val preview: String = "",
    val testedAtMs: Long = 0L,
    val relays: List<RelayProfile> = emptyList(),
    val error: String? = null,
)

@Serializable
data class CcsChannelItem(
    val ccsRef: String = "",
    val appType: String = "",
    val appLabel: String = "",
    val name: String = "",
    val isCurrent: Boolean = false,
    val protocol: String = "openai",
    val baseUrl: String = "",
    val host: String = "",
    val apiKeyMasked: String = "",
    val defaultModel: String = "",
    val models: List<String> = emptyList(),
    val reasoningEffort: String = "auto",
    val alreadyImported: Boolean = false,
    val importedProfileId: String = "",
)

@Serializable
data class CcsChannelsResponse(
    val ok: Boolean = false,
    val available: Boolean = false,
    val channels: List<CcsChannelItem> = emptyList(),
    val error: String? = null,
)

@Serializable
data class CcsImportResponse(
    val ok: Boolean = false,
    val importedCount: Int = 0,
    val updatedCount: Int = 0,
    val skippedCount: Int = 0,
    val syncedNames: List<String> = emptyList(),
    val relays: List<RelayProfile> = emptyList(),
    val error: String? = null,
)

@Serializable
data class UsageLedgerBucket(
    val turns: Int = 0,
    val officialTurns: Int = 0,
    val relayTurns: Int = 0,
    val inputTokens: Long = 0L,
    val cacheReadTokens: Long = 0L,
    val outputTokens: Long = 0L,
    val thinkingTokens: Long = 0L,
    val totalTokens: Long = 0L,
    val cacheHitRatePct: Int? = null,
    val estimatedCostUsd: Double = 0.0,
    val estimatedCostCny: Double = 0.0,
)

@Serializable
data class UsageLedgerModelRow(
    val model: String = "",
    val isRelay: Boolean = false,
    val turns: Int = 0,
    val officialTurns: Int = 0,
    val relayTurns: Int = 0,
    val inputTokens: Long = 0L,
    val cacheReadTokens: Long = 0L,
    val outputTokens: Long = 0L,
    val thinkingTokens: Long = 0L,
    val totalTokens: Long = 0L,
    val cacheHitRatePct: Int? = null,
    val estimatedCostUsd: Double = 0.0,
    val estimatedCostCny: Double = 0.0,
)

@Serializable
data class UsageLedgerResponse(
    val ok: Boolean = false,
    val sessionId: String = "",
    val projectId: String = "",
    val session: UsageLedgerBucket = UsageLedgerBucket(),
    val today: UsageLedgerBucket = UsageLedgerBucket(),
    val byModelToday: List<UsageLedgerModelRow> = emptyList(),
    val note: String = "",
    val error: String? = null,
    val hasCustomPricing: Boolean = false,
    val allCustomPriced: Boolean = false,
)

@Serializable
data class RelayListResponse(
    val ok: Boolean = false,
    val relays: List<RelayProfile> = emptyList(),
    val error: String? = null,
)

@Serializable
data class RelayUpsertResponse(
    val ok: Boolean = false,
    val relay: RelayProfile? = null,
    val relays: List<RelayProfile> = emptyList(),
    val error: String? = null,
)

@Serializable
data class RelayTestResponse(
    val ok: Boolean = false,
    val latencyMs: Int = 0,
    val models: List<String> = emptyList(),
    val totalModels: Int = 0,
    val note: String = "",
    val relays: List<RelayProfile> = emptyList(),
    val error: String? = null,
)

@Serializable
data class NovelSummary(
    val id: String = "",
    val name: String = "",
    val title: String = "",
    val heroineName: String = "",
    val playerName: String = "我",
    val stage: Int? = null,
    val stageLabel: String = "",
    val storyDate: String = "",
    val version: Int? = null,
    val stopPoint: String = "",
    val suggestedChapterTitle: String = "",
    val heroineAvatarUrl: String = "",
    val coverBgUrl: String = "",
    val appSessionCount: Int = 0,
    val desktopSessionCount: Int = 0,
    val isGenerating: Boolean = false,
    val lastUpdatedMs: Long = 0L,
)

@Serializable
data class BootstrapResponse(
    val ok: Boolean = false,
    val error: String? = null,
    val rev: String = "",
    val gatewayId: String = "",
    val lanIp: String = "",
    val httpPort: Int = 8788,
    val httpsPort: Int = 8789,
    val macPower: MacPowerInfo = MacPowerInfo(),
    val caffeinate: CaffeinateStatus = CaffeinateStatus(),
    val models: List<ModelOption> = emptyList(),
    val relays: List<RelayProfile> = emptyList(),
    val novels: List<NovelSummary> = emptyList(),
)

@Serializable
data class ProjectMeta(
    val id: String = "",
    val name: String = "",
    val title: String = "",
    val version: Int? = null,
    val storyDate: String = "",
    val stage: Int? = null,
    val stageLabel: String = "",
    val suggestedChapterTitle: String = "",
)

@Serializable
data class TheaterPrefs(
    val bgEnabled: Boolean = false,
    val bgOpacity: Float = 0.42f,
    val bgFit: String = "auto",
    val bgFocusX: Int = 50,
    val bgImage: String = "",
    val mobileBgImage: String = "",
    val fontSize: String = "md",
    val fontFamily: String = "sans",
    val dialogueAccent: Boolean = true,
    val nightDim: Boolean = true,
    val layoutMode: String = "bubble",
    val bubbleStyle: String = "crystal",
    val showOoc: Boolean = false,
    val suggestFormat: String = "first",
    val suggestModel: String = "fast",
    val sceneStyle: String = "cinematic",
    val sceneFraming: String = "duo",
    val sceneAspect: String = "landscape",
)

@Serializable
data class HealthAdvice(
    val level: String = "info", // "info" | "warn" | "hot"
    val text: String = "",
)

@Serializable
data class SessionHealth(
    val convId: String = "",
    val turns: Int = 0,
    val storyTurns: Int = 0,
    val calls: Int = 0,
    val lastTurnStatus: String = "none",
    val lastTurnOutputChars: Int = 0,
    val cacheHitRatePct: Int? = null,
    val seenCacheHit: Boolean = false,
    val totalContextTokens: Int = 0,
    val model: String = "",
    val advice: HealthAdvice? = null,
    val hasStory: Boolean = false,
)

@Serializable
data class CastMember(
    val name: String = "",
    val role: String = "",
    val relation: String = "",
)

@Serializable
data class StoryEcho(
    val id: String = "",
    val title: String = "",
    val detail: String = "",
    val promptHint: String = "",
    val resolved: Boolean = false,
)

@Serializable
data class ActorKnowledge(
    val name: String = "",
    val knowsLabel: String = "",
    val knownSummary: List<String> = emptyList(),
    val blindSpots: List<String> = emptyList(),
)

@Serializable
data class StoryKnowledge(
    val heroineName: String = "",
    val heroineKnown: List<String> = emptyList(),
    val heroineBlindSpots: List<String> = emptyList(),
    val actors: List<ActorKnowledge> = emptyList(),
)

@Serializable
data class StoryMoment(
    val storyDate: String = "",
    val stage: Int? = null,
    val stageShort: String = "",
    val stageLabel: String = "",
    val stopPoint: String = "",
    val pending: List<String> = emptyList(),
    val arrangements: List<String> = emptyList(),
    val relationSummary: String = "",
    val lastTurnRaw: String = "",
    val cast: List<CastMember> = emptyList(),
    val echoes: List<StoryEcho> = emptyList(),
    val knowledge: StoryKnowledge? = null,
)

@Serializable
data class StoryRecap(
    val text: String = "",
    val version: Int? = null,
    val storyDate: String = "",
)

@Serializable
data class HighlightItem(
    val id: String = "",
    val sessionId: String = "",
    val msgId: String = "",
    val role: String = "assistant",
    val speaker: String = "",
    val time: String = "",
    val text: String = "",
    val savedAt: Long = 0L,
)

@Serializable
data class ImageRelayStatus(
    val configured: Boolean = false,
    val baseUrl: String = "",
    val model: String = "gpt-image-2.6-exact",
    val keyMask: String = "",
    val protocol: String = "openai_images",
)

@Serializable
data class ImageRelaySaveResponse(
    val ok: Boolean = false,
    val imageRelay: ImageRelayStatus? = null,
    val error: String? = null,
)

@Serializable
data class SceneItem(
    val id: String = "",
    val msgId: String = "",
    val style: String = "cinematic",
    val framing: String = "duo",
    val aspect: String = "landscape",
    val caption: String = "",
    val thumbUrl: String = "",
    val fullUrl: String = "",
    val createdAt: Long = 0L,
)

@Serializable
data class GalleryItem(
    val filename: String = "",
    val label: String = "",
    val group: String = "other",
    val sizeBytes: Long = 0L,
    val thumbUrl: String = "",
    val fullUrl: String = "",
)

@Serializable
data class UnifiedSession(
    val id: String = "",
    val source: String = "app", // "app" | "desktop"
    val cliConvId: String = "",
    val title: String = "",
    val model: String = "",
    val archived: Boolean = false,
    val turns: Int = 0,
    val lastModifiedMs: Long = 0L,
    val isGenerating: Boolean = false,
    val canSend: Boolean = false,
)

@Serializable
data class TokenUsage(
    val input_tokens: Int = 0,
    val output_tokens: Int = 0,
    val thinking_tokens: Int = 0,
    val cache_read_tokens: Int = 0,
    val total_tokens: Int = 0,
)

@Serializable
data class MessageVariant(
    val id: String = "",
    val text: String = "",
    val model: String = "",
    val engine: String = "",
    val tsMs: Long = 0L,
    val usage: TokenUsage? = null,
    val userText: String = "",
)

@Serializable
data class TheaterMessage(
    val id: String = "",
    val role: String = "assistant", // "user" | "assistant"
    val text: String = "",
    val time: String = "",
    val tsMs: Long = 0L,
    val isOoc: Boolean = false,
    val kind: String = "",
    val saveSummary: String = "",
    val model: String = "",
    val requestId: String = "",
    val usage: TokenUsage? = null,
    val turnId: String = "",
    val activeVariantId: String = "",
    val variants: List<MessageVariant> = emptyList(),
)

@Serializable
data class TheaterResponse(
    val ok: Boolean = false,
    val error: String? = null,
    val project: ProjectMeta = ProjectMeta(),
    val heroineName: String = "",
    val playerName: String = "我",
    val heroineAvatarUrl: String = "",
    val heroineAvatarFile: String = "",
    val playerAvatarUrl: String = "",
    val playerAvatarFile: String = "",
    val bgEnabled: Boolean = false,
    val bgImageFile: String = "",
    val bgImageUrl: String = "",
    val prefs: TheaterPrefs = TheaterPrefs(),
    val moment: StoryMoment? = null,
    val lore: LoreOverview? = null,
    val health: SessionHealth? = null,
    val recap: StoryRecap? = null,
    val highlights: List<HighlightItem> = emptyList(),
    val imageRelay: ImageRelayStatus = ImageRelayStatus(),
    val scenes: List<SceneItem> = emptyList(),
    val gallery: List<GalleryItem> = emptyList(),
    val activeSessionId: String = "",
    val activeSource: String = "app",
    val activeModel: String = "gemini-4-neon-medium",
    val canSend: Boolean = false,
    val isGenerating: Boolean = false,
    val activeTaskId: String = "",
    val totalMessages: Int = 0,
    val hasMore: Boolean = false,
    val sessions: List<UnifiedSession> = emptyList(),
    val messages: List<TheaterMessage> = emptyList(),
)
