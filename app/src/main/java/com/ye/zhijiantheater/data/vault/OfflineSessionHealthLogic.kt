package com.ye.zhijiantheater.data.vault

import com.ye.zhijiantheater.data.local.VaultLoreEntryEntity
import com.ye.zhijiantheater.data.local.VaultMessageEntity
import com.ye.zhijiantheater.data.local.VaultNovelEntity
import com.ye.zhijiantheater.data.local.VaultSessionEntity
import com.ye.zhijiantheater.data.model.HealthAdvice
import com.ye.zhijiantheater.data.model.SessionHealth
import kotlin.math.roundToInt

/**
 * 离线 / 本机公测会话健康度纯逻辑估算：
 * 与 M2ExperienceLogic 水位阈值（45 轮 / 160k tokens）保持一致，
 * 在无 Mac 网关统计时提供真实的轮次、上下文估算与封卷提醒。
 */
internal object OfflineSessionHealthLogic {
    private const val WARN_RATIO = 0.70f
    private const val HOT_RATIO = 0.85f
    private const val MAX_TURNS_REF = 45f
    private const val MAX_TOKENS_REF = 160_000f
    private const val WINDOW_MESSAGE_LIMIT = 44

    fun compute(
        novel: VaultNovelEntity,
        loreEntries: List<VaultLoreEntryEntity>,
        session: VaultSessionEntity?,
        activeChain: List<VaultMessageEntity>,
    ): SessionHealth {
        val visible = activeChain.filterNot { it.tombstone }
        val storyAssistant = visible.filter { it.role == "assistant" && !it.isOoc }
        val storyTurns = storyAssistant.size
        val turns = maxOf(session?.turns ?: 0, storyTurns)
        val hasStory = storyTurns > 0
        val lastAssistant = visible.lastOrNull { it.role == "assistant" }
        val contextTokens = estimateContextTokens(novel, loreEntries, visible)
        val ratio = maxOf(
            (turns / MAX_TURNS_REF).coerceIn(0f, 1f),
            (contextTokens / MAX_TOKENS_REF).coerceIn(0f, 1f),
        )
        val advice = when {
            !hasStory -> HealthAdvice(level = "info", text = "等待开卷")
            ratio >= HOT_RATIO -> HealthAdvice(
                level = "hot",
                text = "本卷已聊 $turns 轮，建议一键封卷开新卷以保持文笔稳定",
            )
            ratio >= WARN_RATIO -> HealthAdvice(
                level = "warn",
                text = "本卷已聊 $turns 轮，上下文渐满，可适时封卷",
            )
            else -> HealthAdvice(level = "info", text = "上下文充裕")
        }
        return SessionHealth(
            convId = session?.sessionId.orEmpty(),
            turns = turns,
            storyTurns = storyTurns,
            calls = visible.count { it.role == "assistant" },
            lastTurnStatus = if (lastAssistant != null) "ok" else "none",
            lastTurnOutputChars = lastAssistant?.text?.length ?: 0,
            cacheHitRatePct = null,
            seenCacheHit = false,
            totalContextTokens = contextTokens,
            model = session?.model.orEmpty(),
            advice = advice,
            hasStory = hasStory,
        )
    }

    internal fun estimateTokens(text: String): Int {
        if (text.isEmpty()) return 0
        var cjk = 0
        var other = 0
        for (ch in text) {
            if (ch.code in 0x4E00..0x9FFF || ch.code in 0x3000..0x303F || ch.code in 0xFF00..0xFFEF) {
                cjk++
            } else if (!ch.isWhitespace()) {
                other++
            }
        }
        return (cjk * 0.85f + other * 0.30f).roundToInt()
    }

    private fun estimateContextTokens(
        novel: VaultNovelEntity,
        loreEntries: List<VaultLoreEntryEntity>,
        visible: List<VaultMessageEntity>,
    ): Int {
        var total = estimateTokens(novel.title) + estimateTokens(novel.stopPoint) +
            estimateTokens(novel.momentJson.orEmpty())
        val stage = novel.stage ?: 0
        for (entry in loreEntries) {
            if (entry.enabled && entry.constant && stage in entry.minStage..entry.maxStage) {
                total += estimateTokens(entry.content)
            }
        }
        for (msg in visible.takeLast(WINDOW_MESSAGE_LIMIT)) {
            total += estimateTokens(msg.text)
        }
        return total
    }
}
