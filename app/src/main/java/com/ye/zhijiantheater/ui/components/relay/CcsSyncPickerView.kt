package com.ye.zhijiantheater.ui.components.relay

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.model.CcsChannelItem
import com.ye.zhijiantheater.ui.RelayState
import com.ye.zhijiantheater.ui.components.RelayModelFormatLogic
import com.ye.zhijiantheater.ui.designsystem.glass.*
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CcsSyncPickerView(
    state: RelayState,
    onBack: () -> Unit,
    onAction: (RelayAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val channels = state.ccsState.dataOrNull.orEmpty()
    var filter by rememberSaveable { mutableStateOf("all") }
    var selected by remember(channels) {
        mutableStateOf(channels.filter { !it.alreadyImported && it.isCurrent }.map { it.ccsRef }.toSet())
    }
    val filtered = channels.filter {
        when (filter) {
            "claude" -> it.appType in setOf("claude", "claude-desktop")
            "all" -> true
            else -> it.appType == filter
        }
    }
    val unsynced = filtered.filter { !it.alreadyImported }.map { it.ccsRef }.toSet()
    val refresh: () -> Unit = { onAction(RelayAction.RefreshCcs) }
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        GlassSectionHeader("CC-Switch 通道只读同步", trailingText = "返回列表", onTrailingClick = onBack)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("all" to "全部", "claude" to "Claude", "codex" to "Codex", "custom" to "自定义").forEach { (id, label) ->
                GlassPill(label, { filter = id }, selected = filter == id, size = GlassPillSize.Compact)
            }
            GlassPill("刷新", refresh, enabled = !state.ccsState.isLoading, size = GlassPillSize.Compact)
            if (unsynced.isNotEmpty()) {
                val allPicked = selected.containsAll(unsynced)
                GlassPill(if (allPicked) "取消全选" else "全选未同步", {
                    selected = if (allPicked) selected - unsynced else selected + unsynced
                }, size = GlassPillSize.Compact)
            }
        }
        AsyncContent(
            state = state.ccsState,
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
            onRetry = refresh,
            loadingLabel = "正在只读扫描本机 CC-Switch 通道…",
        ) { _, refreshing, error ->
            // AsyncContent owns a Box: arrange banner and list explicitly in this Column.
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                error?.let { GlassInlineBanner(it, actionLabel = "重试", onAction = refresh) }
                if (refreshing) GlassInlineBanner("正在刷新通道…", isError = false)
                if (!state.ccsAvailable || filtered.isEmpty()) {
                    GlassEmptyState(
                        title = if (!state.ccsAvailable) "未检测到 CC-Switch" else "暂无可导入通道",
                        body = if (!state.ccsAvailable) "未找到 Mac 本机的 ~/.cc-switch/cc-switch.db，可返回手动添加中转站。"
                            else "该分类下暂无自定义中转通道。",
                    )
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(bottom = 8.dp),
                    ) {
                        items(filtered, key = { it.ccsRef }) { channel ->
                            CcsChannelCard(channel, channel.ccsRef in selected) {
                                selected = if (channel.ccsRef in selected) selected - channel.ccsRef else selected + channel.ccsRef
                            }
                        }
                    }
                }
            }
        }
        GlassPill(
            label = if (state.ccsImporting) "正在安全同步至 Mac 网关…"
                else if (selected.isEmpty()) "请先勾选要同步的通道"
                else "一键同步所选 ${selected.size} 条通道（密钥仅留 Mac）",
            onClick = { onAction(RelayAction.ImportCcs(selected.toList())); onBack() },
            enabled = !state.ccsImporting && selected.isNotEmpty(),
            tone = GlassPillTone.Accent, modifier = Modifier.fillMaxWidth(),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CcsChannelCard(channel: CcsChannelItem, selected: Boolean, onToggle: () -> Unit) {
    val p = LocalTheaterPalette.current
    Column(
        Modifier.fillMaxWidth().pressScale(onClick = onToggle).glassCardSurface(active = selected).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text((if (selected) "✓ " else "") + channel.name, color = p.ink, fontWeight = FontWeight.SemiBold)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            GlassBadge(channel.appLabel.ifBlank { channel.appType })
            if (channel.isCurrent) GlassBadge("当前")
            if (channel.alreadyImported) GlassBadge("已同步", tint = p.ok)
        }
        Text(
            "${channel.host.ifBlank { channel.baseUrl }} · ${RelayModelFormatLogic.protocolLabel(channel.protocol)} · ${channel.apiKeyMasked}",
            color = p.muted, fontSize = 10.5.sp,
        )
        val models = (listOf(channel.defaultModel) + channel.models).filter { it.isNotBlank() }.distinct()
        Text(
            if (models.isEmpty()) "导入后可拉取 /models 清单"
            else models.take(3).joinToString(" · ") + if (models.size > 3) " 等 ${models.size} 个" else "",
            color = p.inkSecondary, fontSize = 11.sp,
        )
    }
}
