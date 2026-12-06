package com.ye.zhijiantheater.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.model.ImageRelayStatus
import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.data.relay.DirectRelayTestResult
import com.ye.zhijiantheater.data.relay.LocalImagePreset
import com.ye.zhijiantheater.data.relay.LocalImagePresets
import com.ye.zhijiantheater.data.relay.LocalImageProtocol
import com.ye.zhijiantheater.ui.Async
import com.ye.zhijiantheater.ui.ModelDefaults
import com.ye.zhijiantheater.ui.designsystem.glass.GlassBadge
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillSize
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillTone
import com.ye.zhijiantheater.ui.designsystem.glass.pressScale
import com.ye.zhijiantheater.ui.designsystem.glass.theaterOutlinedTextFieldColors
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.theaterOpticalGlass

data class ImageRelayDraft(
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val protocol: String = LocalImageProtocol.OPENAI_IMAGES.wire,
)

data class ImageRelayEditorState(
    val scopeKey: String,
    val status: ImageRelayStatus,
    val isLocalWorkspace: Boolean,
    val saving: Boolean,
    val testState: Async<DirectRelayTestResult> = Async.Idle,
    val textRelays: List<RelayProfile> = emptyList(),
    val collapsible: Boolean = true,
)

data class ImageRelayEditorActions(
    val onSave: (ImageRelayDraft, () -> Unit) -> Unit,
    val onTest: ((ImageRelayDraft) -> Unit)? = null,
    val onClear: (() -> Unit)? = null,
    val onClearTest: () -> Unit = {},
)

private data class RelayFormFieldsState(
    val relayUrl: String,
    val relayKey: String,
    val relayModel: String,
    val keyMask: String,
    val canKeepKey: Boolean,
    val isLocal: Boolean,
    val protocol: LocalImageProtocol,
)

private data class RelayActionRowState(
    val saving: Boolean,
    val testing: Boolean,
    val configured: Boolean,
    val canSubmit: Boolean,
    val showLocalActions: Boolean,
)

@Composable
internal fun ImageRelayEditorCard(
    state: ImageRelayEditorState,
    actions: ImageRelayEditorActions,
    modifier: Modifier = Modifier,
) {
    val palette = LocalTheaterPalette.current
    val imgRelay = state.status
    var expanded by rememberSaveable(state.scopeKey, state.collapsible) {
        mutableStateOf(!state.collapsible || !imgRelay.configured)
    }
    var dirty by rememberSaveable(state.scopeKey) { mutableStateOf(false) }
    var protocolWire by rememberSaveable(state.scopeKey) {
        mutableStateOf(LocalImageProtocol.fromWire(imgRelay.protocol).wire)
    }
    var relayUrl by rememberSaveable(state.scopeKey) { mutableStateOf(imgRelay.baseUrl) }
    var relayKey by remember(state.scopeKey) { mutableStateOf("") }
    var keyOrigin by remember(state.scopeKey) { mutableStateOf("") }
    var relayModel by rememberSaveable(state.scopeKey) {
        mutableStateOf(resolveDefaultModel(imgRelay, state.isLocalWorkspace))
    }

    LaunchedEffect(imgRelay, state.isLocalWorkspace) {
        if (!dirty) {
            protocolWire = LocalImageProtocol.fromWire(imgRelay.protocol).wire
            relayUrl = imgRelay.baseUrl
            relayModel = resolveDefaultModel(imgRelay, state.isLocalWorkspace)
            if (state.collapsible && imgRelay.configured && relayKey.isEmpty()) expanded = false
        }
    }

    fun updateDestination(nextUrl: String, nextProtocolWire: String) {
        val nextOrigin = originBindingKey(nextProtocolWire, nextUrl)
        if (relayKey.isNotEmpty() && keyOrigin.isNotEmpty() && nextOrigin != keyOrigin) {
            relayKey = ""
            keyOrigin = ""
        }
        relayUrl = nextUrl
        protocolWire = nextProtocolWire
        dirty = true
        actions.onClearTest()
    }

    val protocol = LocalImageProtocol.fromWire(protocolWire)
    val canKeepKey = imgRelay.configured && sameRelayOrigin(relayUrl, imgRelay.baseUrl)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .theaterOpticalGlass(
                shape = RoundedCornerShape(14.dp),
                fill = palette.cardFill,
                borderColor = if (imgRelay.configured) palette.cardBorder else palette.warn.copy(alpha = 0.55f),
                topGlint = palette.topGlint,
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ImageRelaySummaryHeader(imgRelay, state.isLocalWorkspace, state.collapsible, expanded) { expanded = !expanded }
        if (expanded) {
            if (state.isLocalWorkspace) {
                LocalRelayQuickControls(
                    protocol = protocol,
                    textRelays = state.textRelays,
                    onApplyPreset = { preset ->
                        val nextUrl = if (preset.defaultBaseUrl.isNotBlank()) preset.defaultBaseUrl else relayUrl
                        if (preset.defaultBaseUrl.isBlank() && relayKey.isNotEmpty()) {
                            relayKey = ""
                            keyOrigin = ""
                        }
                        updateDestination(nextUrl, preset.protocol.wire)
                        relayModel = preset.defaultModel
                    },
                    onSelectProtocol = { next ->
                        updateDestination(relayUrl, next.wire)
                        val validModels = LocalImagePresets.modelsForProtocol(next).map { it.first }
                        val isPresetModel = LocalImagePresets.all.any { it.defaultModel == relayModel }
                        if (relayModel.isBlank() || (isPresetModel && relayModel !in validModels)) {
                            relayModel = LocalImagePresets.defaultModelFor(next)
                        }
                    },
                    onCopyTextRelay = { profile ->
                        val inferred = if (profile.protocol.equals("gemini", ignoreCase = true)) {
                            LocalImageProtocol.GEMINI_NATIVE.wire
                        } else LocalImageProtocol.OPENAI_IMAGES.wire
                        updateDestination(profile.baseUrl, inferred)
                        if (relayModel.isBlank()) {
                            relayModel = LocalImagePresets.defaultModelFor(LocalImageProtocol.fromWire(inferred))
                        }
                    },
                )
            }
            ImageRelayFormFields(
                form = RelayFormFieldsState(
                    relayUrl = relayUrl,
                    relayKey = relayKey,
                    relayModel = relayModel,
                    keyMask = imgRelay.keyMask,
                    canKeepKey = canKeepKey,
                    isLocal = state.isLocalWorkspace,
                    protocol = protocol,
                ),
                onUrlChange = { updateDestination(it, protocolWire) },
                onKeyChange = { nextKey ->
                    relayKey = nextKey
                    keyOrigin = if (nextKey.isNotBlank()) originBindingKey(protocolWire, relayUrl) else ""
                    dirty = true
                    actions.onClearTest()
                },
                onModelChange = {
                    relayModel = it
                    dirty = true
                },
            )
            if (state.isLocalWorkspace) {
                ImageRelayTestFeedback(state.testState, relayModel.trim()) {
                    relayModel = it
                    dirty = true
                }
            }
            ImageRelayActionRow(
                rowState = RelayActionRowState(
                    saving = state.saving,
                    testing = state.testState.isLoading,
                    configured = imgRelay.configured,
                    canSubmit = relayUrl.isNotBlank() && (relayKey.isNotBlank() || canKeepKey),
                    showLocalActions = state.isLocalWorkspace,
                ),
                onTest = actions.onTest?.let { testFn ->
                    { testFn(ImageRelayDraft(relayUrl.trim(), relayKey.trim(), relayModel.trim(), protocol.wire)) }
                },
                onSave = {
                    val keyCopy = relayKey.trim()
                    relayKey = ""
                    keyOrigin = ""
                    actions.onSave(ImageRelayDraft(relayUrl.trim(), keyCopy, relayModel.trim(), protocol.wire)) {
                        dirty = false
                        if (state.collapsible) expanded = false
                    }
                },
                onClear = actions.onClear?.let { clearFn ->
                    {
                        relayKey = ""
                        keyOrigin = ""
                        dirty = false
                        clearFn()
                    }
                },
            )
        }
    }
}

private fun resolveDefaultModel(imgRelay: ImageRelayStatus, isLocal: Boolean): String {
    val fallback = if (isLocal) {
        LocalImagePresets.defaultModelFor(LocalImageProtocol.fromWire(imgRelay.protocol))
    } else ModelDefaults.IMAGE_MODEL_ID
    return imgRelay.model.ifBlank { fallback }
}

@Composable
private fun ImageRelaySummaryHeader(
    imgRelay: ImageRelayStatus,
    isLocal: Boolean,
    collapsible: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val palette = LocalTheaterPalette.current
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = if (imgRelay.configured) "生图渠道：${imgRelay.model}" else "尚未配置生图接口",
                    color = if (imgRelay.configured) palette.ok else palette.warn,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontStyle = FontStyle.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (isLocal && imgRelay.configured) {
                    GlassBadge(LocalImageProtocol.fromWire(imgRelay.protocol).label, tint = palette.accent)
                }
            }
            Text(
                text = if (imgRelay.configured) {
                    "${imgRelay.baseUrl} · ${imgRelay.keyMask.ifBlank { "已加密存储" }}"
                } else {
                    "填写兼容生图接口地址与 API Key 即可开启剧照绘制"
                },
                color = palette.muted,
                fontSize = 11.sp,
                fontStyle = FontStyle.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (collapsible) {
            Text(
                text = if (expanded) "收起" else "换模型/配置",
                color = palette.dialogue,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                fontStyle = FontStyle.Normal,
                modifier = Modifier
                    .pressScale(onClick = onToggle)
                    .clip(CircleShape)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun LocalRelayQuickControls(
    protocol: LocalImageProtocol,
    textRelays: List<RelayProfile>,
    onApplyPreset: (LocalImagePreset) -> Unit,
    onSelectProtocol: (LocalImageProtocol) -> Unit,
    onCopyTextRelay: (RelayProfile) -> Unit,
) {
    val palette = LocalTheaterPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        LocalImagePresets.all.forEach { preset ->
            GlassPill(
                label = preset.label,
                size = GlassPillSize.Compact,
                tone = GlassPillTone.Subtle,
                onClick = { onApplyPreset(preset) },
            )
        }
    }
    textRelays.firstOrNull { it.enabled && it.baseUrl.isNotBlank() }?.let { relay ->
        GlassPill(
            label = "填入文字通道地址（${relay.name}）",
            size = GlassPillSize.Compact,
            tone = GlassPillTone.Subtle,
            onClick = { onCopyTextRelay(relay) },
        )
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        LocalImageProtocol.entries.forEach { entry ->
            GlassPill(
                label = entry.label,
                size = GlassPillSize.Compact,
                selected = protocol == entry,
                onClick = { onSelectProtocol(entry) },
                modifier = Modifier.weight(1f),
            )
        }
    }
    Text(protocol.hint, color = palette.muted, fontSize = 11.sp, fontStyle = FontStyle.Normal)
}

@Composable
private fun ImageRelayFormFields(
    form: RelayFormFieldsState,
    onUrlChange: (String) -> Unit,
    onKeyChange: (String) -> Unit,
    onModelChange: (String) -> Unit,
) {
    val fieldColors = theaterOutlinedTextFieldColors()
    val urlPlaceholder = when {
        !form.isLocal -> "https://api.example.com/v1"
        form.protocol == LocalImageProtocol.GEMINI_NATIVE -> "https://generativelanguage.googleapis.com"
        else -> "https://api.openai.com/v1"
    }
    val keyLabel = when {
        form.canKeepKey -> "API Key（同域名留空保持：${form.keyMask}）"
        form.isLocal -> "API Key（仅存本机加密区）"
        else -> "API Key（将发送至已配对 Mac 保存）"
    }
    OutlinedTextField(
        value = form.relayUrl,
        onValueChange = onUrlChange,
        label = { Text("生图接口地址（HTTPS）", fontSize = 11.5.sp) },
        placeholder = { Text(urlPlaceholder, fontSize = 12.sp) },
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        colors = fieldColors,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = form.relayKey,
        onValueChange = onKeyChange,
        label = { Text(keyLabel, fontSize = 11.5.sp) },
        visualTransformation = PasswordVisualTransformation(),
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        colors = fieldColors,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = form.relayModel,
        onValueChange = onModelChange,
        label = { Text("生图模型 ID", fontSize = 11.5.sp) },
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        colors = fieldColors,
        modifier = Modifier.fillMaxWidth(),
    )
    val modelChoices = if (form.isLocal) {
        LocalImagePresets.modelsForProtocol(form.protocol)
    } else ModelDefaults.imageModelOptions
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        modelChoices.forEach { (mid, shortLbl) ->
            GlassPill(
                label = shortLbl,
                size = GlassPillSize.Compact,
                onClick = { onModelChange(mid) },
                modifier = Modifier.weight(1f),
                selected = form.relayModel.trim() == mid,
            )
        }
    }
}

@Composable
private fun ImageRelayTestFeedback(
    testState: Async<DirectRelayTestResult>,
    selectedModel: String,
    onPickModel: (String) -> Unit,
) {
    val palette = LocalTheaterPalette.current
    when (testState) {
        is Async.Loading -> Text("正在检测接口连通性…", color = palette.muted, fontSize = 11.5.sp, fontStyle = FontStyle.Normal)
        is Async.Error -> Text(testState.message, color = palette.danger, fontSize = 11.5.sp, fontStyle = FontStyle.Normal)
        is Async.Success -> {
            val res = testState.data
            val modelListed = selectedModel.isNotBlank() && res.models.any { it.equals(selectedModel, ignoreCase = true) }
            val imageHints = remember(res.models) {
                res.models.filter { id ->
                    val low = id.lowercase()
                    listOf("image", "flux", "kolors", "dall-e", "cogview", "seedream", "banana", "ideogram")
                        .any { it in low }
                }.take(4)
            }
            val modelStatus = when {
                res.models.isEmpty() || selectedModel.isBlank() -> ""
                modelListed -> " · 所选模型可用"
                else -> " · 列表未见「$selectedModel」"
            }
            Text(
                text = "连接正常（${res.latencyMs}ms，发现 ${res.models.size} 个模型$modelStatus）",
                color = if (res.models.isNotEmpty() && selectedModel.isNotBlank() && !modelListed) palette.warn else palette.ok,
                fontSize = 11.5.sp,
                fontStyle = FontStyle.Normal,
            )
            if (imageHints.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    imageHints.forEach { id ->
                        GlassPill(
                            label = id.substringAfterLast('/'),
                            size = GlassPillSize.Compact,
                            tone = GlassPillTone.Subtle,
                            onClick = { onPickModel(id) },
                        )
                    }
                }
            }
        }
        Async.Idle -> Unit
    }
}

@Composable
private fun ImageRelayActionRow(
    rowState: RelayActionRowState,
    onTest: (() -> Unit)?,
    onSave: () -> Unit,
    onClear: (() -> Unit)?,
) {
    val palette = LocalTheaterPalette.current
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (rowState.showLocalActions && onTest != null) {
            OutlinedButton(
                onClick = onTest,
                enabled = !rowState.saving && !rowState.testing && rowState.canSubmit,
                border = BorderStroke(0.9.dp, palette.cardBorder),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(0.9f),
            ) {
                Text(
                    text = if (rowState.testing) "测速中…" else "测试连通",
                    color = palette.inkSecondary,
                    fontSize = 12.sp,
                    fontStyle = FontStyle.Normal,
                )
            }
        }
        OutlinedButton(
            onClick = onSave,
            enabled = !rowState.saving && rowState.canSubmit,
            border = BorderStroke(0.9.dp, palette.accent.copy(alpha = 0.6f)),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.weight(1.3f),
        ) {
            Text(
                text = if (rowState.saving) "保存中…" else "保存生图配置",
                color = palette.dialogue,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                fontStyle = FontStyle.Normal,
            )
        }
    }
    if (rowState.showLocalActions && rowState.configured && onClear != null) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Text(
                text = "清除已保存的生图配置",
                color = palette.danger,
                fontSize = 11.5.sp,
                fontStyle = FontStyle.Normal,
                modifier = Modifier
                    .pressScale(enabled = !rowState.saving, onClick = onClear)
                    .clip(CircleShape)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

internal fun originBindingKey(protocolWire: String, url: String): String {
    val uri = runCatching { java.net.URI(url.trim()) }.getOrNull() ?: return ""
    val scheme = uri.scheme?.lowercase() ?: return ""
    val host = uri.host?.lowercase() ?: return ""
    val port = if (uri.port > 0) uri.port else if (scheme == "https") 443 else 80
    return "${protocolWire.trim().lowercase()}|$scheme://$host:$port"
}

private fun sameRelayOrigin(candidate: String, saved: String): Boolean {
    val a = originBindingKey("x", candidate)
    val b = originBindingKey("x", saved)
    return a.isNotEmpty() && a == b
}
