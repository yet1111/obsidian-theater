package com.ye.zhijiantheater.ui.screens.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.data.relay.parseRelayModelId
import com.ye.zhijiantheater.data.vault.EpisodeMemoryEngine
import com.ye.zhijiantheater.ui.designsystem.glass.GlassBadge
import com.ye.zhijiantheater.ui.designsystem.glass.GroupedInsetDivider
import com.ye.zhijiantheater.ui.designsystem.glass.GroupedInsetSection
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterActionSheet
import com.ye.zhijiantheater.ui.designsystem.glass.pressScale
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

internal data class MemoryModelSummary(
    val subtitle: String,
    val badge: String,
    val dedicatedActive: Boolean,
)

internal object MemoryModelSummaryLogic {
    fun summarize(overrideModel: String, activeModel: String, relays: List<RelayProfile>): MemoryModelSummary {
        val cleaned = overrideModel.trim()
        if (cleaned.isEmpty()) {
            val activeSupported = isSupported(activeModel, relays)
            val sub = if (activeModel.isBlank()) {
                "跟随当前主力模型（每 10 轮自动整理）"
            } else if (activeSupported) {
                "跟随当前主力模型 · 支持自动整理"
            } else {
                "当前主力不支持无思考整理 · 建议指定专用模型"
            }
            return MemoryModelSummary(sub, "跟随", dedicatedActive = false)
        }
        val parsed = parseRelayModelId(cleaned)
        val profile = parsed?.let { (pid, _) -> relays.firstOrNull { it.enabled && it.id == pid } }
        val modelId = parsed?.second.orEmpty()
        val valid = profile != null && EpisodeMemoryEngine.supportsProfileModel(profile, modelId)
        return if (valid) {
            MemoryModelSummary("专用 · ${profile?.name} / $modelId", "专用", dedicatedActive = true)
        } else {
            MemoryModelSummary("原专用模型已不可用，已自动回落主力模型", "已回落", dedicatedActive = false)
        }
    }

    fun isSupported(relayModelId: String, relays: List<RelayProfile>): Boolean {
        val parsed = parseRelayModelId(relayModelId) ?: return false
        val profile = relays.firstOrNull { it.enabled && it.id == parsed.first } ?: return false
        return EpisodeMemoryEngine.supportsProfileModel(profile, parsed.second)
    }
}

@Composable
internal fun MemoryModelPickerSheet(
    overrideModel: String,
    activeModel: String,
    relays: List<RelayProfile>,
    onSelect: (String, String) -> Unit,
    onUnsupportedTap: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalTheaterPalette.current
    val activeSupported = remember(activeModel, relays) { MemoryModelSummaryLogic.isSupported(activeModel, relays) }
    val enabled = remember(relays) {
        relays.filter { profile ->
            profile.enabled && (profile.defaultModel.isNotBlank() || profile.models.any { it.isNotBlank() })
        }
    }

    TheaterActionSheet(
        visible = true,
        title = "后台记忆模型",
        subtitle = "每 10 轮异步提炼幕间卡与活体档案，不阻塞正文",
        onDismiss = onDismiss,
        scrollable = false,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.72f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            GroupedInsetSection(
                header = "默认策略",
                footer = "旗舰主力模型对复杂伏笔与信息差理解更准；若主力不支持关闭思考（如 Gemini 3 原生），可单独指定下方支持整理的快模型。",
            ) {
                MemoryModelOptionRow(
                    title = "跟随当前主力模型（推荐）",
                    subtitle = if (activeSupported || activeModel.isBlank()) "自动复用当前章节模型，强制关闭思考" else "当前主力模型不支持关思考，建议在下方另选",
                    badge = if (activeModel.isBlank() || activeSupported) "默认" else "需另选",
                    badgeOk = activeModel.isBlank() || activeSupported,
                    selected = overrideModel.isBlank(),
                    enabled = true,
                    onClick = { onSelect("", "跟随主力模型") },
                )
            }
            if (enabled.isEmpty()) {
                GroupedInsetSection(header = "可用中转模型") {
                    Text(
                        text = "尚未配置已启用的中转通道，请先在「API Key 与通道」添加。",
                        color = p.muted,
                        fontSize = 13.sp,
                        fontStyle = FontStyle.Normal,
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                    )
                }
            } else {
                enabled.forEach { profile ->
                    val models = remember(profile) {
                        (listOf(profile.defaultModel) + profile.models).map(String::trim).filter(String::isNotEmpty).distinct()
                    }
                    if (models.isEmpty()) return@forEach
                    GroupedInsetSection(header = profile.name.ifBlank { profile.id }) {
                        models.forEachIndexed { index, modelId ->
                            if (index > 0) GroupedInsetDivider(startInset = 16.dp)
                            val wireId = "relay:${profile.id}:$modelId"
                            val supported = EpisodeMemoryEngine.supportsProfileModel(profile, modelId)
                            MemoryModelOptionRow(
                                title = modelId,
                                subtitle = if (supported) "支持无思考后台整理" else "当前协议不支持关闭思考，无法用于后台整理",
                                badge = if (supported) "支持" else "不支持",
                                badgeOk = supported,
                                selected = overrideModel.trim() == wireId,
                                enabled = supported,
                                onClick = {
                                    if (supported) onSelect(wireId, modelId)
                                    else onUnsupportedTap("「$modelId」当前协议不支持关思考，请换用 OpenAI 兼容协议或其他支持关闭思考的模型")
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MemoryModelOptionRow(
    title: String,
    subtitle: String,
    badge: String,
    badgeOk: Boolean,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val p = LocalTheaterPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(onClick = onClick, pressedScale = 0.985f)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                color = if (enabled) p.ink else p.muted,
                fontSize = 15.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                fontStyle = FontStyle.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                color = p.muted,
                fontSize = 12.sp,
                fontStyle = FontStyle.Normal,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        if (!badgeOk && !selected) {
            Text(
                text = badge,
                color = p.muted,
                fontSize = 12.sp,
                fontStyle = FontStyle.Normal,
            )
        }
        if (selected) {
            Icon(Icons.Rounded.Check, contentDescription = "已选中", tint = p.accent, modifier = Modifier.size(19.dp))
        }
    }
}
