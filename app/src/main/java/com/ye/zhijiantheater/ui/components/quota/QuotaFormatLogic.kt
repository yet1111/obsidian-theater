package com.ye.zhijiantheater.ui.components

import com.ye.zhijiantheater.data.model.QuotaResponse

/** Pure, Android-independent formatters for remaining model quota and reset timers. */
object QuotaFormatLogic {
    fun clampPct(pct: Int): Int = pct.coerceIn(0, 100)

    fun formatResetCountdown(
        resetTimeMs: Long,
        remainingPct: Int = 100,
        nowMs: Long = System.currentTimeMillis(),
    ): String {
        if (resetTimeMs <= 0L) return if (clampPct(remainingPct) >= 100) "满额" else ""
        val diffSec = (resetTimeMs - nowMs) / 1000L
        if (diffSec <= 0L) return "已到刷新点"
        if (diffSec <= 60L) return "即将刷新"
        val totalMin = diffSec / 60L
        val days = totalMin / (24L * 60L)
        val hours = (totalMin % (24L * 60L)) / 60L
        val mins = totalMin % 60L
        return when {
            days > 0L && hours > 0L -> "${days}天${hours}小时后刷新"
            days > 0L -> "${days}天后刷新"
            hours > 0L && mins > 0L -> "${hours}小时${mins}分后刷新"
            hours > 0L -> "${hours}小时后刷新"
            else -> "${mins}分钟后刷新"
        }
    }

    fun formatCompactReset(
        resetTimeMs: Long,
        remainingPct: Int = 100,
        nowMs: Long = System.currentTimeMillis(),
    ): String {
        if (resetTimeMs <= 0L) return if (clampPct(remainingPct) >= 100) "满额" else ""
        val diffSec = (resetTimeMs - nowMs) / 1000L
        if (diffSec <= 0L) return "待更新"
        if (diffSec <= 60L) return "即将刷新"
        val totalMin = diffSec / 60L
        val days = totalMin / (24L * 60L)
        val hours = (totalMin % (24L * 60L)) / 60L
        val mins = totalMin % 60L
        return when {
            days > 0L && hours > 0L -> "${days}天${hours}h"
            days > 0L -> "${days}天"
            hours > 0L && mins > 0L -> "${hours}h${mins}m"
            hours > 0L -> "${hours}h"
            else -> "${mins}m"
        }
    }

    fun formatUpdatedAgo(fetchedAtMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        if (fetchedAtMs <= 0L) return ""
        val diffSec = ((nowMs - fetchedAtMs) / 1000L).coerceAtLeast(0L)
        return when {
            diffSec < 45L -> "刚刚"
            diffSec < 3600L -> "${diffSec / 60L} 分钟前"
            else -> "${diffSec / 3600L} 小时前"
        }
    }

    /** Compact pill summary for Bookshelf header (prioritizes Gemini group, falls back to first group). */
    fun shelfSummaryText(quota: QuotaResponse?): String? {
        val groups = quota?.groups.orEmpty()
        if (groups.isEmpty()) return null
        val primary = groups.firstOrNull { it.id == "gemini" } ?: groups.first()
        val fiveH = primary.buckets.firstOrNull { it.window == "5h" }
        val weekly = primary.buckets.firstOrNull { it.window == "weekly" }
        return when {
            fiveH != null && weekly != null -> "额度 ${clampPct(fiveH.remainingPct)}% · 周${clampPct(weekly.remainingPct)}%"
            fiveH != null -> "5h 额度 ${clampPct(fiveH.remainingPct)}%"
            weekly != null -> "周额度 ${clampPct(weekly.remainingPct)}%"
            else -> null
        }
    }

    fun minPrimaryPct(quota: QuotaResponse?): Int? {
        val groups = quota?.groups.orEmpty()
        if (groups.isEmpty()) return null
        val primary = groups.firstOrNull { it.id == "gemini" } ?: groups.first()
        return primary.buckets.minOfOrNull { clampPct(it.remainingPct) }
    }
}
