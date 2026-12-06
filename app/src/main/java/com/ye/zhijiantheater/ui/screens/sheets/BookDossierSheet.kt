package com.ye.zhijiantheater.ui.screens.sheets

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.model.TheaterResponse
import com.ye.zhijiantheater.data.workspace.AppEdition
import com.ye.zhijiantheater.ui.components.PortraitAvatar
import com.ye.zhijiantheater.ui.designsystem.glass.*
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

import com.ye.zhijiantheater.ui.DossierTab

@Composable
internal fun BookDossierSheet(
    theater: TheaterResponse,
    initial: DossierTab,
    seal: () -> Unit,
    onSwitchPersona: (() -> Unit)? = null,
    memory: (@Composable () -> Unit)? = null,
    core: (@Composable (DossierTab) -> Unit)? = null,
    lore: @Composable () -> Unit,
) {
    val palette = LocalTheaterPalette.current
    val moment = theater.moment
    val tabs = remember(memory != null) {
        if (memory != null) DossierTab.entries else DossierTab.entries.filterNot { it == DossierTab.MEMORY }
    }
    var tab by remember(theater.project.id, initial, memory != null) {
        mutableStateOf(if (initial in tabs) initial else DossierTab.NOW)
    }
    GlassSheetScaffold("本书档案", scrollable = false, modifier = Modifier.fillMaxHeight(0.76f)) {
        Column(modifier = Modifier.fillMaxSize()) {
            LiquidSegmentedControl(
                items = tabs,
                selected = tab,
                label = { page ->
                    when (page) {
                        DossierTab.NOW -> "此刻"
                        DossierTab.MEMORY -> "记忆"
                        DossierTab.CAST -> "人物"
                        DossierTab.LORE -> "世界书"
                        DossierTab.CLUES -> "线索"
                    }
                },
                modifier = Modifier.padding(bottom = 12.dp),
                select = { tab = it },
            )
            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                if (tab == DossierTab.LORE) lore()
                else if (tab == DossierTab.MEMORY && memory != null) memory()
                else if (core != null) core(tab)
                else Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    when (tab) {
                        DossierTab.NOW -> {
                            if (moment == null) {
                                Text("暂无存档进度元数据", color = palette.muted, fontSize = 13.sp)
                            } else {
                                GlassInfoCard("当前停点", moment.stopPoint.ifBlank { "等待新一幕展开" })
                                if (moment.relationSummary.isNotBlank()) {
                                    GlassInfoCard("关系温度", moment.relationSummary)
                                }
                                val todos = moment.arrangements.ifEmpty { moment.pending }
                                if (todos.isNotEmpty()) {
                                    GlassInfoCard("待办与安排", todos.joinToString("\n") { "• $it" })
                                }
                            }
                            GlassInfoCard("本局进度", formatDossierHealthLine(theater))
                            GlassPill("封卷", seal)
                        }
                        DossierTab.CAST -> {
                            GlassInfoCard("主角", theater.heroineName.ifBlank { theater.project.name })
                            if (onSwitchPersona != null) {
                                DossierPlayerMaskCard(
                                    playerName = theater.playerName.ifBlank { "我" },
                                    avatarUrl = theater.playerAvatarUrl,
                                    onSwitch = onSwitchPersona,
                                )
                            }
                            if (moment == null || moment.cast.isEmpty()) {
                                Text("暂未收录配角档案", color = palette.muted, fontSize = 13.sp)
                            } else {
                                moment.cast.forEach { c ->
                                    GlassInfoCard("${c.name}  ·  ${c.role}", c.relation.ifBlank { "已入场人物" })
                                }
                            }
                        }
                        DossierTab.CLUES -> {
                            if (moment == null || moment.echoes.isEmpty()) {
                                Text("暂无未兑现伏笔回响", color = palette.muted, fontSize = 13.sp)
                            } else {
                                moment.echoes.forEach { e ->
                                    GlassInfoCard(
                                        title = if (e.resolved) "✓ ${e.title}" else "✦ ${e.title}",
                                        body = e.detail.ifBlank { e.promptHint },
                                    )
                                }
                            }
                            val k = moment?.knowledge
                            if (k == null) {
                                Text("暂未解析信息差视界", color = palette.muted, fontSize = 13.sp)
                            } else {
                                if (k.heroineKnown.isNotEmpty()) {
                                    GlassInfoCard("${k.heroineName.ifBlank { theater.heroineName }}已知",
                                        k.heroineKnown.joinToString("\n") { "• $it" })
                                }
                                if (k.heroineBlindSpots.isNotEmpty()) {
                                    GlassInfoCard("${k.heroineName.ifBlank { theater.heroineName }}盲区",
                                        k.heroineBlindSpots.joinToString("\n") { "• $it" })
                                }
                                k.actors.forEach { a ->
                                    val lines = buildList {
                                        if (a.knownSummary.isNotEmpty()) add("已知：" + a.knownSummary.joinToString("；"))
                                        if (a.blindSpots.isNotEmpty()) add("未知：" + a.blindSpots.joinToString("；"))
                                    }.joinToString("\n")
                                    GlassInfoCard(a.name, lines.ifBlank { a.knowsLabel })
                                }
                            }
                        }
                        DossierTab.LORE, DossierTab.MEMORY -> Unit
                    }
                }
            }
        }
    }
}

internal fun formatDossierHealthLine(theater: TheaterResponse): String {
    val health = theater.health
    val hits = health?.cacheHitRatePct?.let { "$it%" } ?: "待统计"
    return if (AppEdition.isPublicEdition) {
        val ctx = formatContextSpan(health?.totalContextTokens ?: 0)
        "${health?.turns ?: 0} 轮 · 缓存命中 $hits · 上下文 $ctx"
    } else {
        "${health?.turns ?: 0} 轮 · 缓存 $hits · 上下文 ${health?.totalContextTokens ?: 0} tokens"
    }
}

private fun formatContextSpan(tokens: Int): String = when {
    tokens >= 10_000 -> String.format(java.util.Locale.US, "约 %.1f 万字量", tokens / 10_000.0)
    tokens >= 1_000 -> String.format(java.util.Locale.US, "约 %.1f 千字量", tokens / 1_000.0)
    tokens > 0 -> "约 $tokens 字量"
    else -> "尚未累计"
}

@Composable
internal fun DossierPlayerMaskCard(playerName: String, avatarUrl: String, onSwitch: () -> Unit) {
    val p = LocalTheaterPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(onClick = onSwitch, pressedScale = 0.985f)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PortraitAvatar(imageUrl = avatarUrl, contentDescription = playerName, size = 38.dp)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = playerName,
                color = p.ink,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                fontStyle = FontStyle.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text("我的当前身份", color = p.muted, fontSize = 12.sp, fontStyle = FontStyle.Normal)
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = "切换",
            color = p.accent,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            fontStyle = FontStyle.Normal,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
        )
    }
}
