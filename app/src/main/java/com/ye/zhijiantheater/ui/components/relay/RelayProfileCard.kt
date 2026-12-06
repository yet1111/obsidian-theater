package com.ye.zhijiantheater.ui.components.relay

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.data.model.RelayTestResponse
import com.ye.zhijiantheater.ui.Async
import com.ye.zhijiantheater.ui.RelayState
import com.ye.zhijiantheater.ui.components.models.ModelChoiceFlow
import com.ye.zhijiantheater.ui.components.models.ModelPickerSummaryRow
import com.ye.zhijiantheater.ui.designsystem.glass.GlassBadge
import com.ye.zhijiantheater.ui.designsystem.glass.GlassInlineBanner
import com.ye.zhijiantheater.ui.designsystem.glass.GlassMenuGroup
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillSize
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillTone
import com.ye.zhijiantheater.ui.designsystem.glass.GlassSectionHeader
import com.ye.zhijiantheater.ui.designsystem.glass.SheetActionTone
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterConfirmDialog
import com.ye.zhijiantheater.ui.designsystem.glass.glassCardSurface
import com.ye.zhijiantheater.ui.designsystem.glass.pressScale
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private val ProtocolOptions = listOf("openai" to "OpenAI 兼容", "gemini" to "Gemini 原生", "anthropic" to "Anthropic")
private val SystemPromptModeOptions = listOf("system" to "标准 system", "user_turn" to "首轮对话注入")
private val EffortOptions = listOf(
    "auto" to "默认", "off" to "关闭", "low" to "低",
    "medium" to "中", "high" to "高", "xhigh" to "极高",
)

@Composable
internal fun RelayProfileSummaryRow(profile: RelayProfile, active: Boolean, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val count = remember(profile.defaultModel, profile.models) { profile.pickerModels().size }
    ModelPickerSummaryRow(
        title = profile.name,
        subtitle = profile.pickerSubtitle(count),
        active = active,
        trailingIcon = Icons.Rounded.ChevronRight,
        minHeight = 56.dp,
        modifier = modifier
            .fillMaxWidth()
            .pressScale(onClick = onOpen, pressedScale = 0.985f)
            .glassCardSurface(shape = RoundedCornerShape(14.dp), active = active, glintInset = 14.dp),
    )
}

@Composable
internal fun RelayProfileDetailContent(
    profile: RelayProfile,
    selectedModel: String?,
    state: RelayState,
    onAction: (RelayAction) -> Unit,
    onEdit: () -> Unit,
    isLocalWorkspace: Boolean,
    scrollState: ScrollState,
    horizontalInset: Dp,
    modifier: Modifier = Modifier,
) {
    val p = LocalTheaterPalette.current
    val models = remember(profile.defaultModel, profile.models) { profile.pickerModels() }
    val canManage = !state.busy && !state.ccsImporting
    var confirmDelete by rememberSaveable(profile.id) { mutableStateOf(false) }
    Column(
        modifier.fillMaxWidth().verticalScroll(scrollState)
            .padding(start = horizontalInset, end = horizontalInset, top = 10.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        RelayConnectionCard(profile, state, onAction, onEdit)
        state.effectiveError?.takeIf { it.isNotBlank() && (isLocalWorkspace || it != profile.lastDeepTest?.detail) }?.let {
            GlassInlineBanner(it)
        }
        RelayDetailSection("选择模型") {
            if (models.isEmpty()) {
                Text("暂无模型，可在「编辑配置」中拉取或填写模型 ID。", color = p.muted, fontSize = 12.sp, fontStyle = FontStyle.Normal)
            } else {
                ModelChoiceFlow {
                    RelayModelChoices(models, selectedModel, enabled = profile.enabled) { onAction(RelayAction.SelectModel(profile, it)) }
                }
            }
        }
        RelayDetailSection("调参与试跑") {
            RelayDeepTestRow(
                profile = profile, deepTestingId = state.deepTestingId, enabled = canManage,
                localTest = state.testState.takeIf { isLocalWorkspace },
                onDeepTest = { onAction(RelayAction.DeepTestProfile(profile)) },
            )
            RelayProtocolSelectorRow(
                selected = profile.protocol, enabled = profile.enabled && canManage,
                onSelect = { onAction(RelayAction.UpdateProtocol(profile, it)) },
            )
            RelaySystemPromptModeRow(
                selected = profile.systemPromptMode, enabled = profile.enabled && canManage,
                onSelect = { nextMode -> onAction(RelayAction.UpdateSystemPromptMode(profile, nextMode)) },
            )
            RelayEffortSelectorRow(
                selected = profile.reasoningEffort, enabled = profile.enabled && canManage, protocol = profile.protocol,
                compact = false, onSelect = { onAction(RelayAction.UpdateEffort(profile, it)) },
            )
        }
        RelayCacheDiagnosticsSection(
            profile = profile,
            selectedModel = selectedModel,
            state = state,
            enabled = canManage,
            isLocalWorkspace = isLocalWorkspace,
            onAction = onAction,
        )
        GlassPill(
            label = "删除中转站", onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth(),
            enabled = canManage, tone = GlassPillTone.Danger, leadingIcon = Icons.Rounded.DeleteOutline,
        )
    }
    if (confirmDelete) {
        TheaterConfirmDialog(
            title = "删除中转站「${profile.name}」？",
            message = if (isLocalWorkspace) "将从本机移除此配置与密钥。"
                else "将从 Mac 本地移除此配置与密钥。当前使用此站点的对话会切回官方主力模型。",
            confirmLabel = "确认删除",
            onConfirm = {
                confirmDelete = false
                onAction(RelayAction.DeleteProfile(profile.id))
            },
            onDismiss = { confirmDelete = false },
            tone = SheetActionTone.Danger,
        )
    }
}

@Composable
private fun RelayConnectionCard(profile: RelayProfile, state: RelayState, onAction: (RelayAction) -> Unit, onEdit: () -> Unit) {
    val p = LocalTheaterPalette.current
    val host = remember(profile.baseUrl) { profile.baseUrl.trim().toHttpUrlOrNull()?.host ?: "接口地址未知" }
    val keyLabel = profile.apiKeyMasked.ifBlank { if (profile.hasApiKey) "已存密钥" else "未配置密钥" }
    val testing = state.testState.isLoading
    val latency = state.testState.dataOrNull?.latencyMs ?: profile.lastLatencyMs
    val status = if (profile.enabled) "已启用" else "已停用"
    val canManage = !state.busy && !state.ccsImporting
    RelayDetailSection("站点连接") {
        Text(
            host, color = p.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium,
            fontStyle = FontStyle.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Text(
            "Key $keyLabel · $status · ${relayLatencyLabel(latency)}", color = p.muted,
            fontSize = 12.sp, lineHeight = 16.sp, fontStyle = FontStyle.Normal,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassPill(
                label = if (testing) "测速中…" else "测速",
                onClick = { onAction(RelayAction.TestProfile(profile.id, profile.protocol, profile.baseUrl, null)) },
                enabled = !testing && canManage, size = GlassPillSize.Compact, leadingIcon = Icons.Rounded.Speed,
            )
            GlassPill(
                label = "编辑配置", onClick = onEdit, enabled = canManage,
                size = GlassPillSize.Compact, leadingIcon = Icons.Rounded.Edit,
            )
        }
    }
}

@Composable
private fun RelayDetailSection(title: String, content: @Composable () -> Unit) {
    GlassMenuGroup {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassSectionHeader(title)
            content()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RelayProtocolSelectorRow(
    selected: String,
    enabled: Boolean,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val normalized = selected.trim().lowercase().ifBlank { "openai" }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        GlassSectionHeader("接入协议（一键切换）")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ProtocolOptions.forEach { (id, label) ->
                GlassPill(label, { onSelect(id) }, selected = normalized == id, enabled = enabled, size = GlassPillSize.Compact)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RelaySystemPromptModeRow(
    selected: String,
    enabled: Boolean,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalTheaterPalette.current
    val normalized = selected.trim().lowercase().ifBlank { "system" }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        GlassSectionHeader("人设系统提示位置")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SystemPromptModeOptions.forEach { (id, label) ->
                GlassPill(label, { onSelect(id) }, selected = normalized == id, enabled = enabled, size = GlassPillSize.Compact)
            }
        }
        Text(
            text = "若中转站吞掉 system 设定或缓存命中偏低，切为「首轮对话注入」可完整生效并显著提升缓存命中。",
            color = p.muted, fontSize = 10.5.sp, lineHeight = 15.sp, fontStyle = FontStyle.Normal,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RelayEffortSelectorRow(
    selected: String,
    enabled: Boolean,
    protocol: String,
    compact: Boolean,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalTheaterPalette.current
    val normalized = selected.trim().lowercase().ifBlank { "auto" }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        GlassSectionHeader("思考强度")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            EffortOptions.forEach { (id, label) ->
                GlassPill(label, { onSelect(id) }, selected = normalized == id, enabled = enabled, size = GlassPillSize.Compact)
            }
        }
        if (!compact) {
            Text(
                text = when (protocol.lowercase()) {
                    "anthropic" -> "Anthropic 传 thinking.budget_tokens（开启时自动抬高输出上限并隐藏温度）"
                    "gemini" -> "Gemini 传 thinkingConfig.thinkingBudget（关=0 · 低2K · 中8K · 高16K · 极高24K）"
                    else -> "OpenAI 兼容传 reasoning_effort（中转站 / 推理模型支持即生效）"
                },
                color = p.muted, fontSize = 10.5.sp, lineHeight = 15.sp, fontStyle = FontStyle.Normal,
            )
        }
    }
}

@Composable
internal fun RelayDeepTestRow(profile: RelayProfile, deepTestingId: String?, onDeepTest: () -> Unit) {
    RelayDeepTestRow(profile, deepTestingId, enabled = true, localTest = null, onDeepTest = onDeepTest)
}

@Composable
private fun RelayDeepTestRow(
    profile: RelayProfile,
    deepTestingId: String?,
    enabled: Boolean,
    localTest: Async<RelayTestResponse>?,
    onDeepTest: () -> Unit,
) {
    val p = LocalTheaterPalette.current
    val result = profile.lastDeepTest.takeIf { localTest == null }
    val localResult = localTest?.dataOrNull
    val testing = localTest?.isLoading ?: (deepTestingId == profile.id)
    val canRun = enabled && profile.enabled && !testing && (localTest != null || deepTestingId == null) &&
        (profile.defaultModel.isNotBlank() || profile.models.any { it.isNotBlank() })
    val label = when {
        testing -> "试跑中…"
        localTest != null -> "连通试跑"
        else -> "真通试跑"
    }
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            if (result != null) {
                val tint = when {
                    result.ok -> p.ok
                    result.status in setOf("rate_limited", "timeout") -> p.warn
                    else -> p.danger
                }
                GlassBadge(
                    if (result.ok) "真通 · 首字 ${result.ttftMs.takeIf { it > 0 } ?: result.latencyMs}ms"
                    else result.label.ifBlank { "试跑未通过" },
                    modifier = Modifier.weight(1f, fill = false), tint = tint,
                )
            } else {
                Text(
                    text = when {
                        localTest == null -> "实测 1 tok 真实吐字"
                        localTest.isLoading -> "正在验证连接…"
                        localTest.errorOrNull != null -> "连接验证失败"
                        localResult?.ok == true -> "已连通 · ${localResult.models.size} 个模型"
                        else -> "本机直连 · 拉取模型清单验证连接"
                    },
                    color = p.muted,
                    fontSize = 11.sp,
                    fontStyle = FontStyle.Normal,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.width(8.dp))
            GlassPill(label, onDeepTest, enabled = canRun, size = GlassPillSize.Compact)
        }
        if (result != null && !result.ok && result.detail.isNotBlank()) {
            GlassInlineBanner(result.detail, isError = result.status !in setOf("rate_limited", "timeout"))
        }
    }
}
