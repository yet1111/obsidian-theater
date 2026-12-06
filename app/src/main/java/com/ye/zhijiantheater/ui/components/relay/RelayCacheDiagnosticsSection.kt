package com.ye.zhijiantheater.ui.components.relay

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.data.relay.CacheHitProbeStatus
import com.ye.zhijiantheater.data.relay.DirectRelayCachePolicy
import com.ye.zhijiantheater.data.relay.DirectRelayProtocol
import com.ye.zhijiantheater.data.relay.DirectRelayOptionalField
import com.ye.zhijiantheater.data.relay.RelayCacheHintPref
import com.ye.zhijiantheater.data.relay.RelayCacheProbeSummary
import com.ye.zhijiantheater.data.relay.RelayChannelCacheSnapshot
import com.ye.zhijiantheater.data.relay.SystemPromptProbeStatus
import com.ye.zhijiantheater.data.workspace.AppEdition
import com.ye.zhijiantheater.ui.Async
import com.ye.zhijiantheater.ui.RelayCacheDiagnosticsLogic
import com.ye.zhijiantheater.ui.RelayState
import com.ye.zhijiantheater.ui.designsystem.glass.GlassBadge
import com.ye.zhijiantheater.ui.designsystem.glass.GlassInlineBanner
import com.ye.zhijiantheater.ui.designsystem.glass.GlassMenuGroup
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillSize
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillTone
import com.ye.zhijiantheater.ui.designsystem.glass.GlassSectionHeader
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

@Composable
internal fun RelayCacheDiagnosticsSection(
    profile: RelayProfile,
    selectedModel: String?,
    state: RelayState,
    enabled: Boolean,
    isLocalWorkspace: Boolean,
    onAction: (RelayAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeModel = RelayCacheDiagnosticsLogic.model(profile, selectedModel)
    val bound = state.cacheIdentities[profile.id]
    val matches = bound != null && bound == RelayCacheDiagnosticsLogic.identity(bound.channel.ownerKey, profile, activeModel)
    val snapshotAsync = state.cacheSnapshots[profile.id]?.takeIf { matches } ?: Async.Idle
    val needsLoad = enabled && (!matches || snapshotAsync is Async.Idle)
    LaunchedEffect(profile.id, profile.protocol, profile.baseUrl, activeModel, isLocalWorkspace, needsLoad) {
        if (needsLoad) onAction(RelayAction.LoadCacheSnapshot(profile, activeModel))
    }
    val snapshot = snapshotAsync.dataOrNull
    val probeAsync = state.cacheProbes[profile.id]?.takeIf { matches } ?: Async.Idle
    val probing = probeAsync.isLoading
    val summary = probeAsync.dataOrNull ?: snapshot?.lastProbe
    val canProbe = enabled && matches && profile.enabled && !probing && activeModel.isNotBlank()
    val hasClaudeModel = remember(activeModel, profile.defaultModel, profile.models) {
        (listOf(activeModel, profile.defaultModel) + profile.models).any(DirectRelayCachePolicy::isClaudeModel)
    }

    GlassMenuGroup(modifier = modifier) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassSectionHeader("缓存与 system 体检")
            RelayCacheDiagnosticsLogic.scopeNotice(isLocalWorkspace)?.let { GlassInlineBanner(it, isError = false) }
            val protocol = DirectRelayProtocol.fromWireOrNull(profile.protocol)
            val endpoint = protocol?.let { DirectRelayCachePolicy.normalizeChannelEndpoint(it, profile.baseUrl) }
            val notice = if (endpoint == null) "无法识别接口地址或协议，请检查配置后重新导出密钥。"
                else RelayCacheDiagnosticsLogic.snapshotNotice(snapshotAsync)
            notice?.let { GlassInlineBanner(it, isError = endpoint == null || snapshotAsync is Async.Error) }
            RelayCacheProbeRow(summary, probing, canProbe) {
                onAction(RelayAction.ProbeCache(profile, activeModel))
            }
            probeAsync.errorOrNull?.takeIf(String::isNotBlank)?.let { err ->
                GlassInlineBanner(err)
            }
            if (summary != null) {
                RelayCacheProbeDetail(profile, summary, enabled) {
                    onAction(RelayAction.UpdateSystemPromptMode(profile, "user_turn"))
                }
            }
            if (snapshot != null && protocol != null) {
                RelayCachePrefs(
                    snapshot = snapshot,
                    protocol = protocol,
                    hasClaudeModel = hasClaudeModel,
                    enabled = enabled && profile.enabled,
                    onUpdate = { sticky, cc ->
                        onAction(RelayAction.UpdateCacheHintPref(profile, activeModel, sticky, cc))
                    },
                )
            }
        }
    }
}

@Composable
private fun RelayCacheProbeRow(
    summary: RelayCacheProbeSummary?,
    probing: Boolean,
    canProbe: Boolean,
    onProbe: () -> Unit,
) {
    val p = LocalTheaterPalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        if (summary != null) {
            val sysStatus = SystemPromptProbeStatus.fromWire(summary.systemStatus)
            val cacheStatus = CacheHitProbeStatus.fromWire(summary.cacheStatus)
            val tint = when {
                sysStatus == SystemPromptProbeStatus.SWALLOWED -> p.warn
                sysStatus == SystemPromptProbeStatus.SUPPORTED && cacheStatus == CacheHitProbeStatus.HIT -> p.ok
                sysStatus == SystemPromptProbeStatus.INCONCLUSIVE -> p.warn
                else -> p.muted
            }
            val badgeText = buildString {
                append(
                    when (sysStatus) {
                        SystemPromptProbeStatus.SUPPORTED -> "system 生效"
                        SystemPromptProbeStatus.SWALLOWED -> "检测到吞 system"
                        SystemPromptProbeStatus.INCONCLUSIVE -> "未检出暗号"
                    },
                )
                append(" · ")
                append(
                    when (cacheStatus) {
                        CacheHitProbeStatus.HIT -> "缓存 ${summary.cacheHitPct ?: 0}%"
                        CacheHitProbeStatus.NO_HIT -> "未命中缓存"
                        CacheHitProbeStatus.NO_USAGE -> "接口未返回缓存计数字段"
                        CacheHitProbeStatus.INCOMPARABLE -> "前缀变化，无法比较"
                    },
                )
            }
            GlassBadge(badgeText, modifier = Modifier.weight(1f, fill = false), tint = tint)
        } else {
            Text(
                text = if (probing) "正在检测 system 与两轮缓存命中…" else RelayCacheDiagnosticsLogic.probeCost,
                color = p.muted,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                fontStyle = FontStyle.Normal,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.width(8.dp))
        GlassPill(
            label = if (probing) "体检中…" else "一键体检",
            onClick = onProbe,
            enabled = canProbe,
            size = GlassPillSize.Compact,
        )
    }
}

@Composable
private fun RelayCacheProbeDetail(
    profile: RelayProfile,
    summary: RelayCacheProbeSummary,
    enabled: Boolean,
    onSwitchUserTurn: () -> Unit,
) {
    val p = LocalTheaterPalette.current
    val sysStatus = SystemPromptProbeStatus.fromWire(summary.systemStatus)
    val modeLabel = if (summary.testedMode == "user_turn") "首轮对话注入" else "标准 system"
    val cacheDetail = when (CacheHitProbeStatus.fromWire(summary.cacheStatus)) {
        CacheHitProbeStatus.HIT ->
            "缓存命中 ${summary.cacheHitPct ?: 0}%（${summary.cacheReadTokens} / ${summary.totalPromptTokens} tok）"
        CacheHitProbeStatus.NO_HIT -> "缓存命中 0 / ${summary.totalPromptTokens} tok"
        CacheHitProbeStatus.NO_USAGE -> "接口未返回缓存计数字段"
        CacheHitProbeStatus.INCOMPARABLE -> "复测前缀变化，无法比较缓存命中"
    }
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(
            text = "${summary.modelId} · $modeLabel · $cacheDetail · ${summary.latencyMs}ms",
            color = p.ink,
            fontSize = 11.5.sp,
            lineHeight = 16.sp,
            fontStyle = FontStyle.Normal,
        )
        if (summary.acceptedOptionalFields.isNotEmpty() || summary.rejectedOptionalFields.isNotEmpty()) {
            val parts = buildList {
                if (summary.acceptedOptionalFields.isNotEmpty()) {
                    add("已验证：${summary.acceptedOptionalFields.joinToString(" / ")}")
                }
                if (summary.rejectedOptionalFields.isNotEmpty()) {
                    add("已自动降级：${summary.rejectedOptionalFields.joinToString(" / ")}")
                }
            }
            Text(
                text = parts.joinToString(" · "),
                color = p.muted,
                fontSize = 10.5.sp,
                lineHeight = 15.sp,
                fontStyle = FontStyle.Normal,
            )
        }
        Text(
            text = RelayCacheDiagnosticsLogic.recommendation(summary, profile.systemPromptMode),
            color = p.muted,
            fontSize = 11.sp,
            lineHeight = 15.5.sp,
            fontStyle = FontStyle.Normal,
        )
        if (sysStatus == SystemPromptProbeStatus.SWALLOWED &&
            !profile.systemPromptMode.equals("user_turn", ignoreCase = true)
        ) {
            GlassPill(
                label = "一键切为「首轮对话注入」",
                onClick = onSwitchUserTurn,
                enabled = enabled && profile.enabled,
                tone = GlassPillTone.Accent,
                size = GlassPillSize.Compact,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RelayCachePrefs(
    snapshot: RelayChannelCacheSnapshot,
    protocol: DirectRelayProtocol,
    hasClaudeModel: Boolean,
    enabled: Boolean,
    onUpdate: (RelayCacheHintPref?, RelayCacheHintPref?) -> Unit,
) {
    val p = LocalTheaterPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val title = if (AppEdition.isPublicEdition) {
            "会话粘性优化（保持多轮缓存稳定）"
        } else {
            when (protocol) {
                DirectRelayProtocol.OPENAI -> "粘性会话键（会话头 / prompt_cache_key / user）"
                DirectRelayProtocol.GEMINI -> "粘性会话键（会话头 X-Session-Id / session_id）"
                DirectRelayProtocol.ANTHROPIC -> "粘性会话键（会话头 / metadata.user_id）"
            }
        }
        GlassSectionHeader(title)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            RelayCacheHintPref.entries.forEach { pref ->
                GlassPill(
                    label = pref.label,
                    onClick = { onUpdate(pref, null) },
                    selected = snapshot.stickyRoutingPref == pref,
                    enabled = enabled,
                    size = GlassPillSize.Compact,
                )
            }
        }
        if (protocol == DirectRelayProtocol.OPENAI && hasClaudeModel) {
            GlassSectionHeader(if (AppEdition.isPublicEdition) "Claude 缓存加速标记" else "Claude 缓存断点（cache_control）")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                RelayCacheHintPref.entries.forEach { pref ->
                    GlassPill(
                        label = pref.label,
                        onClick = { onUpdate(null, pref) },
                        selected = snapshot.cacheControlPref == pref,
                        enabled = enabled,
                        size = GlassPillSize.Compact,
                    )
                }
            }
        }
        val capNote = buildCapabilityHint(snapshot)
        Text(
            text = capNote,
            color = p.muted,
            fontSize = 11.sp,
            lineHeight = 16.sp,
            fontStyle = FontStyle.Normal,
        )
    }
}

private fun buildCapabilityHint(snapshot: RelayChannelCacheSnapshot): String {
    val verified = snapshot.verifiedFields.map(DirectRelayOptionalField::wire).sorted()
    val rejected = snapshot.rejectedFields.map(DirectRelayOptionalField::wire).sorted()
    val status = buildList {
        if (verified.isNotEmpty()) add("渠道已验证 ${verified.joinToString("/")}")
        if (rejected.isNotEmpty()) add("已记住降级 ${rejected.joinToString("/")}")
    }.joinToString(" · ")
    val base = if (AppEdition.isPublicEdition) {
        "「自动」模式下会优先启用多轮缓存优化；若服务商不支持某项参数，会自动降级并记住该模型的适配结果。"
    } else {
        "第三方中转站在「自动」模式下默认启用会话粘性。若 400/422 明确拒收某项，会自动降级，并为该站点的当前模型记住结果。"
    }
    return if (status.isBlank()) base else "$status。$base"
}
