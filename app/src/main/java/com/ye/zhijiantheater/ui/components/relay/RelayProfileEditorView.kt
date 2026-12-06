package com.ye.zhijiantheater.ui.components.relay

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.data.network.GatewayIdentityLogic
import com.ye.zhijiantheater.ui.RelayState
import com.ye.zhijiantheater.ui.designsystem.glass.*
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

@Composable
internal fun RelayProfileEditorView(
    initial: RelayProfile?,
    state: RelayState,
    onBack: () -> Unit,
    onAction: (RelayAction) -> Unit,
    modifier: Modifier = Modifier,
    isLocalWorkspace: Boolean = false,
) {
    var name by rememberSaveable(initial?.id) { mutableStateOf(initial?.name.orEmpty()) }
    var protocol by rememberSaveable(initial?.id) { mutableStateOf(initial?.protocol ?: "openai") }
    var baseUrl by rememberSaveable(initial?.id) { mutableStateOf(initial?.baseUrl.orEmpty()) }
    // API keys must never enter savedInstanceState; only the gateway persists them.
    var apiKey by remember(initial?.id) { mutableStateOf("") }
    var showKey by remember { mutableStateOf(false) }
    var enabled by rememberSaveable(initial?.id) { mutableStateOf(initial?.enabled ?: true) }
    var defaultModel by rememberSaveable(initial?.id) { mutableStateOf(initial?.defaultModel.orEmpty()) }
    var savedModels by rememberSaveable(initial?.id) { mutableStateOf(initial?.models.orEmpty().distinct()) }
    var effort by rememberSaveable(initial?.id) { mutableStateOf(initial?.reasoningEffort ?: "auto") }
    var systemPromptMode by rememberSaveable(initial?.id) {
        mutableStateOf(initial?.systemPromptMode?.takeIf(String::isNotBlank) ?: "system")
    }
    var tempText by rememberSaveable(initial?.id) { mutableStateOf(initial?.temperature?.toString().orEmpty()) }
    var maxText by rememberSaveable(initial?.id) { mutableStateOf(initial?.maxTokens?.toString().orEmpty()) }
    var advanced by remember { mutableStateOf(initial?.temperature != null || initial?.maxTokens != null || initial?.enabled == false) }
    val temp = tempText.trim().toDoubleOrNull()
    val max = maxText.trim().toIntOrNull()
    val tempValid = tempText.isBlank() || (temp != null && temp.isFinite() && temp in 0.0..2.0)
    val maxValid = maxText.isBlank() || (max != null && max in 256..65536)
    val originChanged = remember(initial?.baseUrl, baseUrl) {
        initial != null && !GatewayIdentityLogic.sameOrigin(initial.baseUrl, baseUrl)
    }
    val hasKey = apiKey.isNotBlank() || (initial?.hasApiKey == true && !originChanged)
    val testing = state.testState.isLoading
    val result = state.testState.dataOrNull
    val clearTest: () -> Unit = { onAction(RelayAction.ClearTest) }
    LaunchedEffect(result) {
        if (defaultModel.isBlank()) result?.models?.firstOrNull()?.let { defaultModel = it }
    }
    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        GlassSectionHeader(
            if (initial == null) "添加第三方中转站" else "编辑中转站",
            trailingText = "返回列表", onTrailingClick = onBack,
        )
        RelayProtocolSelectorRow(protocol, !state.busy, {
            if (protocol != it) { protocol = it; clearTest() }
        })
        RelayEditorField(name, { name = it }, "中转站名称（如：主力中转 / DeepSeek）")
        RelayEditorField(baseUrl, { baseUrl = it; clearTest() }, "接口地址 Base URL（自动兼容带或不带 /v1）")
        RelaySecretField(
            apiKey, { apiKey = it; clearTest() },
            when {
                originChanged -> "API Key（更换接口地址后须重新输入）"
                initial?.hasApiKey == true -> "API Key（留空保持已存：${initial.apiKeyMasked}）"
                isLocalWorkspace -> "API Key（本机加密存储）"
                else -> "API Key（仅 0600 存 Mac 本地）"
            },
            showKey, { showKey = !showKey },
        )
        GlassPill(
            if (testing) "正在测速并拉取模型清单…" else "测速并自动拉取可用模型（零扣费）",
            { onAction(RelayAction.TestProfile(initial?.id, protocol, baseUrl.trim(), apiKey.trim().ifBlank { null })) },
            enabled = !testing && !state.busy && baseUrl.isNotBlank() && hasKey,
            modifier = Modifier.fillMaxWidth(),
        )
        state.effectiveError?.takeIf { it.isNotBlank() }?.let { GlassInlineBanner(it) }
        if (result != null && result.ok) {
            GlassInlineBanner(
                result.note.ifBlank { "测速 ${result.latencyMs}ms · 已拉取 ${result.models.size} 个模型" }, isError = false,
            )
        }
        val fetchedModels = result?.models.orEmpty()
        if (fetchedModels.isNotEmpty()) {
            RelayFetchedModels(fetchedModels, savedModels, defaultModel) { model ->
                if (model in savedModels) savedModels = savedModels - model
                else {
                    savedModels = (savedModels + model).distinct()
                    if (defaultModel.isBlank()) defaultModel = model
                }
            }
        }
        RelayEditorField(defaultModel, { defaultModel = it }, "默认模型 ID（可手填或从上方点选）")
        RelaySystemPromptModeRow(systemPromptMode, !state.busy, { systemPromptMode = it })
        RelayEffortSelectorRow(effort, !state.busy, protocol, false, { effort = it })
        GlassPill(if (advanced) "收起高级参数" else "展开高级参数（温度 / 输出上限）", { advanced = !advanced })
        if (advanced) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RelayEditorField(tempText, { tempText = it }, "温度 0~2（留空默认）", Modifier.weight(1f), !tempValid, KeyboardType.Decimal)
                RelayEditorField(maxText, { maxText = it }, "输出上限（留空默认）", Modifier.weight(1f), !maxValid, KeyboardType.Number)
            }
            if (!tempValid || !maxValid) {
                GlassInlineBanner(if (!tempValid) "温度须为 0.0 ~ 2.0" else "最大输出 Token 须为 256 ~ 65536 的整数")
            }
            GlassPill(if (enabled) "已启用此中转站" else "已停用（点击恢复）", { enabled = !enabled }, selected = enabled)
        }
        GlassPill(
            if (state.busy) "正在保存…" else "保存中转站配置",
            onClick = {
                val models = (listOf(defaultModel.trim()) + savedModels).filter { it.isNotBlank() }.distinct()
                val draft = RelayDraft(
                    id = initial?.id, name = name.trim(), protocol = protocol, baseUrl = baseUrl.trim(),
                    apiKey = apiKey.trim().ifBlank { null }, defaultModel = defaultModel.trim(), models = models,
                    reasoningEffort = effort, temperature = temp, maxTokens = max, enabled = enabled,
                    systemPromptMode = systemPromptMode,
                )
                apiKey = ""
                onAction(RelayAction.SaveProfile(draft, onBack))
            },
            enabled = !state.busy && !testing && tempValid && maxValid && name.isNotBlank() && baseUrl.isNotBlank() && hasKey,
            tone = GlassPillTone.Accent, modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(14.dp))
    }
}

@Composable
private fun RelayEditorField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    val p = LocalTheaterPalette.current
    OutlinedTextField(
        value, onValueChange, label = { Text(label) }, modifier = modifier.fillMaxWidth(),
        singleLine = true, isError = isError, shape = RoundedCornerShape(14.dp),
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = p.accent, unfocusedBorderColor = p.hairline,
            focusedTextColor = p.ink, unfocusedTextColor = p.ink,
            focusedLabelColor = p.dialogue, unfocusedLabelColor = p.muted,
        ),
    )
}

@Composable
private fun RelaySecretField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    visible: Boolean,
    onToggle: () -> Unit,
) {
    val p = LocalTheaterPalette.current
    OutlinedTextField(
        value, onValueChange, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            GlassIconCircleButton(
                if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                if (visible) "隐藏密钥" else "显示密钥", onToggle, size = 32.dp,
            )
        },
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = p.accent, unfocusedBorderColor = p.hairline,
            focusedTextColor = p.ink, unfocusedTextColor = p.ink,
            focusedLabelColor = p.dialogue, unfocusedLabelColor = p.muted,
        ),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RelayFetchedModels(models: List<String>, selected: List<String>, defaultModel: String, onToggle: (String) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    Column(Modifier.glassCardSurface().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GlassSectionHeader("点选加入常用模型", trailingText = "已选 ${selected.size} 个")
        if (models.size > 8) RelayEditorField(query, { query = it }, "筛选模型（claude / deepseek / gemini）")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            models.filter { it.contains(query.trim(), ignoreCase = true) }.take(36).forEach { model ->
                GlassPill(model, { onToggle(model) }, selected = model in selected || model == defaultModel.trim(), size = GlassPillSize.Compact)
            }
        }
    }
}
