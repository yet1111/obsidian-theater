package com.ye.zhijiantheater.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.model.QuotaBucket
import com.ye.zhijiantheater.data.model.QuotaGroup
import com.ye.zhijiantheater.data.model.QuotaResponse
import com.ye.zhijiantheater.ui.designsystem.glass.*
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.TheaterPalette
import kotlinx.coroutines.delay

@Composable
private fun rememberLiveClockMs(intervalMs: Long = 30_000L): Long {
    val now by produceState(initialValue = System.currentTimeMillis()) {
        while (true) {
            delay(intervalMs)
            value = System.currentTimeMillis()
        }
    }
    return now
}

private fun quotaAccentColor(pct: Int, palette: TheaterPalette): Color = when {
    pct >= 50 -> palette.ok
    pct >= 20 -> palette.dialogue
    else -> palette.hot
}

/** Compact overview shown immediately before choosing an official model. */
@Composable
fun CompactQuotaStrip(
    quota: QuotaResponse?,
    loading: Boolean,
    error: String?,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalTheaterPalette.current
    val groups = quota?.groups.orEmpty()
    val nowMs = rememberLiveClockMs()
    Column(
        modifier.fillMaxWidth().glassCardSurface().padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("账号剩余额度", color = p.ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (quota != null && quota.fetchedAtMs > 0L) {
                val ago = QuotaFormatLogic.formatUpdatedAgo(quota.fetchedAtMs, nowMs)
                GlassBadge(if (quota.stale) "$ago · 缓存" else ago, tint = if (quota.stale) p.warn else p.muted)
                Spacer(Modifier.width(6.dp))
            }
            QuotaRefresh(loading, onRefresh)
        }
        if (groups.isNotEmpty()) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                groups.take(2).forEach { CompactQuotaGroupTile(it, nowMs, Modifier.weight(1f)) }
            }
        }
        QuotaStatus(groups.isNotEmpty(), loading, error, compact = true)
    }
}

@Composable
private fun CompactQuotaGroupTile(group: QuotaGroup, nowMs: Long, modifier: Modifier = Modifier) {
    val p = LocalTheaterPalette.current
    val fiveH = group.buckets.firstOrNull { it.window == "5h" }
    val weekly = group.buckets.firstOrNull { it.window == "weekly" }
    val lead = fiveH ?: weekly ?: group.buckets.firstOrNull()
    val minPct = group.buckets.minOfOrNull { QuotaFormatLogic.clampPct(it.remainingPct) }
        ?: QuotaFormatLogic.clampPct(lead?.remainingPct ?: 0)
    Column(
        modifier.clip(RoundedCornerShape(12.dp)).background(p.ink.copy(alpha = 0.05f)).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                group.name.ifBlank { group.rawName }, color = p.ink, fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            if (fiveH != null) {
                val pct = QuotaFormatLogic.clampPct(fiveH.remainingPct)
                GlassBadge("$pct%", tint = quotaAccentColor(pct, p))
            }
        }
        QuotaBar(minPct, compact = true)
        Text(
            when {
                fiveH != null && weekly != null -> "5h ${QuotaFormatLogic.clampPct(fiveH.remainingPct)}% · 周 ${QuotaFormatLogic.clampPct(weekly.remainingPct)}%"
                weekly != null -> "每周 ${QuotaFormatLogic.clampPct(weekly.remainingPct)}%"
                fiveH != null -> "5h ${QuotaFormatLogic.clampPct(fiveH.remainingPct)}%"
                else -> "--"
            },
            color = p.inkSecondary, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        val reset = weekly?.takeIf { it.remainingPct < (fiveH?.remainingPct ?: 101) && it.resetTimeMs > 0L }
            ?: fiveH?.takeIf { it.resetTimeMs > 0L } ?: weekly
        val resetLabel = reset?.let { QuotaFormatLogic.formatCompactReset(it.resetTimeMs, it.remainingPct, nowMs) }.orEmpty()
        if (resetLabel.isNotEmpty()) Text(resetLabel, color = p.muted, fontSize = 10.sp)
    }
}

/** Full account detail used by the companion, Mac tools and bookshelf sheets. */
@Composable
fun ModelQuotaCard(
    quota: QuotaResponse?,
    loading: Boolean,
    error: String?,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalTheaterPalette.current
    val groups = quota?.groups.orEmpty()
    val nowMs = rememberLiveClockMs()
    Column(
        modifier.fillMaxWidth().glassCardSurface(shape = RoundedCornerShape(18.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("账号模型剩余额度", color = p.dialogue, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                val metadata = buildList {
                    if (quota != null && quota.fetchedAtMs > 0L) add("更新于 ${QuotaFormatLogic.formatUpdatedAgo(quota.fetchedAtMs, nowMs)}")
                    if (quota?.stale == true) add("本地缓存")
                    quota?.remainingCredits?.let { add("AI Credits $it") }
                }
                if (metadata.isNotEmpty()) Text(metadata.joinToString(" · "), color = p.muted, fontSize = 11.sp)
            }
            QuotaRefresh(loading, onRefresh)
        }
        groups.forEach { QuotaGroupDetailBlock(it, nowMs) }
        QuotaStatus(groups.isNotEmpty(), loading, error, compact = false)
    }
}

@Composable
private fun QuotaRefresh(loading: Boolean, onRefresh: () -> Unit) {
    GlassPill(
        if (loading) "刷新中…" else "刷新", onRefresh, enabled = !loading,
        size = GlassPillSize.Compact, leadingIcon = Icons.Rounded.Refresh,
    )
}

@Composable
private fun QuotaStatus(hasData: Boolean, loading: Boolean, error: String?, compact: Boolean) {
    val p = LocalTheaterPalette.current
    when {
        !error.isNullOrBlank() -> GlassInlineBanner(if (hasData) "上次刷新提示：$error" else "额度读取失败：$error（点右上角重试）")
        !hasData -> Text(
            if (loading) "正在向 Mac 查询最新模型额度…"
            else if (compact) "点击右上角刷新查看当前账号剩余额度"
            else "点右上角「刷新」同步当前 Antigravity 账号的 5 小时与每周剩余额度。",
            color = p.muted, fontSize = 11.5.sp, lineHeight = 18.sp,
        )
    }
}

@Composable
private fun QuotaGroupDetailBlock(group: QuotaGroup, nowMs: Long) {
    val p = LocalTheaterPalette.current
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(p.ink.copy(alpha = 0.05f)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(group.name.ifBlank { group.rawName }, color = p.ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        if (group.modelsSummary.isNotBlank()) {
            Text(group.modelsSummary, color = p.muted, fontSize = 10.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        group.buckets.forEach { QuotaBucketRow(it, nowMs) }
    }
}

@Composable
private fun QuotaBucketRow(bucket: QuotaBucket, nowMs: Long) {
    val p = LocalTheaterPalette.current
    val pct = QuotaFormatLogic.clampPct(bucket.remainingPct)
    val reset = QuotaFormatLogic.formatResetCountdown(bucket.resetTimeMs, pct, nowMs)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(bucket.label.ifBlank { bucket.window }, color = p.inkSecondary, fontSize = 11.5.sp, modifier = Modifier.weight(1f))
            if (reset.isNotEmpty()) {
                Text(reset, color = p.muted, fontSize = 10.5.sp)
                Spacer(Modifier.width(8.dp))
            }
            GlassBadge("$pct%", tint = quotaAccentColor(pct, p), strong = true)
        }
        QuotaBar(pct)
    }
}

@Composable
private fun QuotaBar(pct: Int, compact: Boolean = false) {
    val p = LocalTheaterPalette.current
    LinearProgressIndicator(
        progress = { QuotaFormatLogic.clampPct(pct) / 100f },
        color = quotaAccentColor(pct, p), trackColor = p.ink.copy(alpha = 0.14f), strokeCap = StrokeCap.Round,
        modifier = Modifier.fillMaxWidth().height(if (compact) 4.dp else 5.5.dp).clip(CircleShape),
    )
}

/** Bookshelf quota pill retains stale/error and low-quota emphasis. */
@Composable
fun ShelfQuotaChip(
    quota: QuotaResponse?,
    loading: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    error: String? = null,
) {
    val p = LocalTheaterPalette.current
    val summary = QuotaFormatLogic.shelfSummaryText(quota)
    val minPct = QuotaFormatLogic.minPrimaryPct(quota)
    val staleOrError = quota?.stale == true || !error.isNullOrBlank()
    val tint = when {
        minPct != null && minPct < 25 -> quotaAccentColor(minPct, p)
        staleOrError -> p.warn
        minPct != null -> quotaAccentColor(minPct, p)
        else -> p.inkSecondary
    }
    val label = when {
        summary != null && staleOrError -> "$summary · 旧"
        summary != null -> summary
        loading -> "额度同步…"
        !error.isNullOrBlank() -> "额度待刷新"
        else -> "查看额度"
    }
    Row(
        modifier.pressScale(onClick = onClick).glassCardSurface(shape = CircleShape).padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Speed, contentDescription = null, tint = tint, modifier = Modifier.size(12.dp))
        Spacer(Modifier.width(4.dp))
        Text(label, color = if (minPct != null && minPct < 25) tint else p.inkSecondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
