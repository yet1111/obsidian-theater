package com.ye.zhijiantheater.ui.screens.sheets

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.selected as semanticsSelected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.relay.*
import com.ye.zhijiantheater.data.workspace.AppEdition
import com.ye.zhijiantheater.ui.RelayState
import com.ye.zhijiantheater.ui.designsystem.glass.*
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.theaterOpticalGlass

internal data class ByokWizardActions(val clear: () -> Unit, val test: (String, String, String) -> Unit,
    val save: (ByokWizardDraft, String, List<String>) -> Unit)

private val ProviderCardShape = RoundedCornerShape(16.dp)
private val SoftCardShape = RoundedCornerShape(14.dp)
private val FieldShape = RoundedCornerShape(14.dp)
private val EffortLabels = listOf("auto" to "自动", "off" to "关", "low" to "低", "medium" to "中", "high" to "高", "xhigh" to "极高")

private fun DirectRelayProtocol.label(): String = when (this) {
    DirectRelayProtocol.OPENAI -> "OpenAI 兼容"
    DirectRelayProtocol.ANTHROPIC -> "Anthropic"
    DirectRelayProtocol.GEMINI -> "Gemini"
}

@Composable
internal fun ByokWizardSheet(state: RelayState, actions: ByokWizardActions) {
    var key by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf(ByokWizardDraft()) }
    var candidates by remember { mutableStateOf(emptyList<String>()) }
    var message by remember { mutableStateOf<String?>(null) }
    var advanced by remember { mutableStateOf(false) }
    var revealKey by remember { mutableStateOf(false) }
    var detectedName by remember { mutableStateOf<String?>(null) }
    var testEpoch by remember { mutableLongStateOf(0L) }
    var testedSnapshot by remember { mutableStateOf<Triple<String, String, String>?>(null) }
    var autoSavedEpoch by remember { mutableLongStateOf(-1L) }
    val clipboard = LocalClipboardManager.current
    val uri = LocalUriHandler.current
    val result = state.byokTestState.dataOrNull
    val probing = state.byokTestState.isLoading || state.busy
    fun invalidate() { actions.clear(); message = null; detectedName = null; testEpoch++; testedSnapshot = null }
    fun select(id: String, preserveKey: Boolean = false) {
        invalidate()
        if (!preserveKey) key = ""
        draft = ByokWizardLogic.select(id)
        candidates = emptyList()
        advanced = draft.preset?.isCustom == true
    }
    fun paste() {
        invalidate()
        key = clipboard.getText()?.text.orEmpty()
        val detected = ByokWizardLogic.paste(draft, key)
        draft = detected.draft
        candidates = detected.candidates
        message = detected.error
        advanced = draft.preset?.isCustom == true
        if (ByokProviderCatalog.detectFromKey(key) is KeyDetectionResult.Matched) detectedName = draft.preset?.displayName
    }
    LaunchedEffect(result, testEpoch) {
        if (result?.ok == true) {
            if (testedSnapshot != Triple(draft.protocol, draft.baseUrl, key)) return@LaunchedEffect
            val nextDraft = draft.copy(model = ByokProviderCatalog.pickRecommendedModel(draft.preset, result.models))
            draft = nextDraft
            if (!advanced && key.isNotBlank() && autoSavedEpoch != testEpoch &&
                ByokWizardLogic.canSave(nextDraft, result, AppEdition.requireHttpsRelay)) {
                autoSavedEpoch = testEpoch
                actions.save(nextDraft, key, result.models)
            }
        } else if (ByokWizardLogic.allowManual(result)) draft = draft.copy(model = "")
    }
    val test = {
        ++testEpoch
        testedSnapshot = Triple(draft.protocol, draft.baseUrl, key)
        actions.test(draft.protocol, draft.baseUrl, key)
    }
    val connected = result?.ok == true
    val manualReady = connected || ByokWizardLogic.allowManual(result)
    GlassSheetScaffold("接入我的模型", subtitle = "选一家常用接口，粘贴密钥即可开始续写") {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            ByokTrustCard()
            Column {
                GlassSectionHeader("选择模型厂商", subtitle = "标注「国内直连」的无需额外网络")
                ByokProviderGrid(draft.presetId, enabled = !state.busy, onSelect = { select(it) })
                draft.preset?.takeIf { it.consoleUrl.startsWith("https://") }?.let { preset ->
                    ByokConsoleHint(preset.keyHint, Modifier.padding(top = 10.dp)) {
                        try { uri.openUri(preset.consoleUrl) } catch (unavailable: IllegalArgumentException) { message = "未找到可打开官网的浏览器" }
                    }
                }
            }
            Column {
                GlassSectionHeader("粘贴 API Key")
                ByokKeyInput(
                    key = key,
                    reveal = revealKey,
                    enabled = !state.busy,
                    detectedName = detectedName,
                    onChange = {
                        invalidate()
                        key = it
                        candidates = emptyList()
                    },
                    onToggleReveal = { revealKey = !revealKey },
                    onPaste = ::paste,
                )
            }
            if (candidates.isNotEmpty()) ByokCandidatesCard(candidates) { select(it, preserveKey = true) }
            result?.diagnostic?.let { diagnostic ->
                ByokDiagnosticCard(diagnostic) {
                    when (diagnostic.action) {
                        ByokRecoveryAction.REPASTE_KEY -> paste()
                        ByokRecoveryAction.OPEN_ADVANCED -> advanced = true
                        ByokRecoveryAction.SWITCH_FREE_OR_DOMESTIC -> { invalidate(); key = ""; draft = ByokWizardDraft() }
                        ByokRecoveryAction.RETRY -> test()
                        ByokRecoveryAction.MANUAL_MODEL_ID -> draft = draft.copy(model = "")
                    }
                }
            }
            (message ?: state.byokTestState.errorOrNull ?: state.actionError)?.let { GlassInlineBanner(it) }
            if (manualReady) {
                ByokModelSection(latencyMs = result?.latencyMs?.takeIf { connected }, models = result?.models.orEmpty(),
                    recommended = draft.preset?.recommendedModels.orEmpty(), selected = draft.model,
                    enabled = !state.busy, onModel = { draft = draft.copy(model = it) })
                ByokPrimaryAction("保存并开始续写", loading = probing,
                    enabled = !probing && ByokWizardLogic.canSave(draft, result, AppEdition.requireHttpsRelay)) {
                    actions.save(draft, key, result?.models.orEmpty())
                }
            } else {
                ByokPrimaryAction(if (probing) "正在测通…" else "一键测通并开始续写", loading = probing,
                    enabled = !probing && key.isNotBlank() && draft.preset != null, onClick = test)
            }
            Column {
                ByokAdvancedToggle(advanced, enabled = !probing) { advanced = !advanced }
                AnimatedVisibility(advanced, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                    ByokAdvancedFields(draft, enabled = !state.busy) { next ->
                        if (next.protocol != draft.protocol || next.baseUrl != draft.baseUrl) invalidate()
                        draft = next
                    }
                }
            }
        }
    }
}

@Composable
private fun ByokTrustCard() {
    val p = LocalTheaterPalette.current
    Row(
        Modifier.fillMaxWidth()
            .theaterOpticalGlass(SoftCardShape, fill = p.ok.copy(alpha = 0.08f), borderColor = p.ok.copy(alpha = 0.26f),
                topGlint = p.topGlint.copy(alpha = p.topGlint.alpha * 0.5f), glintInset = 14.dp)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(30.dp).background(p.ok.copy(alpha = 0.14f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Lock, contentDescription = null, tint = p.ok, modifier = Modifier.size(15.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("密钥仅加密存于本机 Keystore", color = p.ink, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold,
                fontStyle = FontStyle.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("对话由手机直连厂商 · 零服务器经手", color = p.muted, fontSize = 11.sp, lineHeight = 15.sp,
                fontStyle = FontStyle.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun ByokProviderGrid(selectedId: String, enabled: Boolean, onSelect: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ByokProviderCatalog.presets.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { preset ->
                    ByokProviderCard(preset, selectedId == preset.id, enabled, { onSelect(preset.id) },
                        Modifier.weight(1f).fillMaxHeight())
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun ByokProviderCard(preset: ByokProviderPreset, selected: Boolean, enabled: Boolean, onClick: () -> Unit,
    modifier: Modifier = Modifier) {
    val p = LocalTheaterPalette.current
    Box(
        modifier
            .alpha(if (enabled) 1f else 0.5f)
            .semantics { semanticsSelected = selected }
            .pressScale(onClick = onClick, enabled = enabled, pressedScale = 0.97f)
            .theaterOpticalGlass(ProviderCardShape,
                fill = if (selected) p.cardFillActive else p.cardFill,
                borderColor = if (selected) p.cardBorderActive else p.cardBorder,
                topGlint = if (selected) p.topGlint else p.topGlint.copy(alpha = p.topGlint.alpha * 0.55f),
                glintInset = 14.dp)
            .padding(horizontal = 12.dp, vertical = 11.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(preset.displayName, color = p.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                fontStyle = FontStyle.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(end = 18.dp))
            Text(preset.subtitle, color = p.muted, fontSize = 11.sp, fontStyle = FontStyle.Normal,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                preset.networkTags.forEach { tag ->
                    val tint = when (tag) {
                        ProviderNetworkTag.DOMESTIC_DIRECT -> p.ok
                        ProviderNetworkTag.FREE_TIER -> p.accent
                        ProviderNetworkTag.GLOBAL_NETWORK -> p.muted
                        ProviderNetworkTag.CUSTOM -> p.dialogue
                    }
                    GlassBadge(tag.label, Modifier.weight(1f, fill = false), tint = tint)
                }
            }
        }
        if (selected) Icon(Icons.Rounded.CheckCircle, contentDescription = "已选择", tint = p.accent,
            modifier = Modifier.align(Alignment.TopEnd).size(16.dp))
    }
}

@Composable
private fun ByokConsoleHint(keyHint: String, modifier: Modifier = Modifier, onOpen: () -> Unit) {
    val p = LocalTheaterPalette.current
    Row(
        modifier.fillMaxWidth()
            .glassPanelSurface(SoftCardShape, fill = p.cardFill.copy(alpha = p.cardFill.alpha * 0.6f),
                topGlint = p.topGlint.copy(alpha = 0f))
            .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Key, contentDescription = null, tint = p.accent.copy(alpha = 0.85f), modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(8.dp))
        Text(keyHint, color = p.inkSecondary, fontSize = 11.5.sp, lineHeight = 16.sp, fontStyle = FontStyle.Normal,
            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        GlassPill("去官网拿 Key ↗", onOpen, size = GlassPillSize.Compact)
    }
}

@Composable
private fun ByokKeyInput(key: String, reveal: Boolean, enabled: Boolean, detectedName: String?,
    onChange: (String) -> Unit, onToggleReveal: () -> Unit, onPaste: () -> Unit) {
    val p = LocalTheaterPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ByokField("API Key", key, onChange, enabled = enabled, keyboardType = KeyboardType.Ascii,
            visual = if (reveal) VisualTransformation.None else PasswordVisualTransformation(),
            placeholder = "粘贴或输入以 sk- / AIza 开头的密钥") {
            Box(
                modifier = Modifier
                    .pressScale(onClick = onToggleReveal, pressedScale = 0.9f)
                    .size(36.dp)
                    .clip(CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (reveal) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                    contentDescription = if (reveal) "隐藏密钥" else "显示密钥",
                    tint = p.muted,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            GlassPill("粘贴 Key", onPaste, enabled = enabled, tone = GlassPillTone.Accent, leadingIcon = Icons.Rounded.ContentPaste)
            Spacer(Modifier.width(10.dp))
            if (detectedName != null) {
                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = p.ok, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(5.dp))
            }
            Text(if (detectedName != null) "已按前缀识别为 $detectedName" else "粘贴后自动识别厂商",
                color = if (detectedName != null) p.ok else p.muted, fontSize = 11.5.sp, fontStyle = FontStyle.Normal,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun ByokCandidatesCard(candidates: List<String>, onSelect: (String) -> Unit) {
    val p = LocalTheaterPalette.current
    Column(
        Modifier.fillMaxWidth()
            .theaterOpticalGlass(SoftCardShape, fill = p.dialogue.copy(alpha = 0.07f), borderColor = p.dialogue.copy(alpha = 0.24f),
                topGlint = p.topGlint.copy(alpha = p.topGlint.alpha * 0.5f), glintInset = 14.dp)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("这类密钥多家共用，请点一下所属厂商", color = p.ink, fontSize = 12.5.sp, fontWeight = FontWeight.Medium,
            fontStyle = FontStyle.Normal)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            candidates.forEach { id ->
                val name = ByokProviderCatalog.presets.find { it.id == id }?.displayName.orEmpty()
                GlassPill(name, { onSelect(id) }, size = GlassPillSize.Compact)
            }
        }
    }
}

@Composable
private fun ByokDiagnosticCard(diagnostic: ByokDiagnostic, onAction: () -> Unit) {
    val p = LocalTheaterPalette.current
    val tone = if (diagnostic.allowManualModelSave) p.warn else p.danger
    Column(
        Modifier.fillMaxWidth()
            .theaterOpticalGlass(ProviderCardShape, fill = tone.copy(alpha = 0.09f), borderColor = tone.copy(alpha = 0.30f),
                topGlint = p.topGlint.copy(alpha = 0f))
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = tone, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(diagnostic.title, color = p.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, fontStyle = FontStyle.Normal)
        }
        Spacer(Modifier.height(6.dp))
        Text(diagnostic.explanation, color = p.inkSecondary, fontSize = 12.5.sp, lineHeight = 19.sp,
            fontStyle = FontStyle.Normal, modifier = Modifier.padding(start = 26.dp))
        Spacer(Modifier.height(10.dp))
        GlassPill(diagnostic.actionLabel, onAction, Modifier.padding(start = 26.dp), tone = GlassPillTone.Accent,
            size = GlassPillSize.Compact)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ByokModelSection(latencyMs: Int?, models: List<String>, recommended: List<String>, selected: String,
    enabled: Boolean, onModel: (String) -> Unit) {
    val p = LocalTheaterPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (latencyMs != null) Row(
            Modifier.theaterOpticalGlass(CircleShape, fill = p.ok.copy(alpha = 0.12f), borderColor = p.ok.copy(alpha = 0.34f),
                topGlint = p.topGlint.copy(alpha = 0f)).padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = p.ok, modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(5.dp))
            Text("已连通 · $latencyMs ms", color = p.ok, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, fontStyle = FontStyle.Normal)
        }
        if (models.isNotEmpty()) {
            Text("推荐模型", color = p.muted, fontSize = 11.sp, letterSpacing = 0.4.sp, fontStyle = FontStyle.Normal)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                (recommended.filter { it in models } + models.take(3)).distinct().take(4).forEach { model ->
                    GlassPill(model, { onModel(model) }, selected = selected == model, enabled = enabled, size = GlassPillSize.Compact)
                }
            }
        }
        ByokField("续写模型 ID", selected, onModel, enabled = enabled, placeholder = "填写厂商提供的完整模型 ID")
    }
}

@Composable
private fun ByokPrimaryAction(label: String, loading: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val p = LocalTheaterPalette.current
    GlassPill(label, onClick, Modifier.fillMaxWidth(), enabled = enabled, tone = GlassPillTone.Accent,
        size = GlassPillSize.Prominent,
        leadingContent = if (loading) {
            {
                CircularProgressIndicator(
                    modifier = Modifier.size(15.dp),
                    color = p.dialogue,
                    trackColor = p.dialogue.copy(alpha = 0.18f),
                    strokeWidth = 1.8.dp,
                )
            }
        } else null)
}

@Composable
private fun ByokAdvancedToggle(expanded: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    val p = LocalTheaterPalette.current
    Row(
        Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.5f)
            .pressScale(onClick = onToggle, enabled = enabled, pressedScale = 0.98f)
            .clip(SoftCardShape)
            .padding(horizontal = 4.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Tune, contentDescription = null, tint = p.muted, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text("高级设置", color = p.inkSecondary, fontSize = 13.sp, fontWeight = FontWeight.Medium, fontStyle = FontStyle.Normal)
        Text(" · Base URL / 协议 / 思考强度 / 温度 / 输出上限", color = p.muted, fontSize = 11.sp, fontStyle = FontStyle.Normal,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Icon(if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
            contentDescription = if (expanded) "收起高级设置" else "展开高级设置", tint = p.muted, modifier = Modifier.size(20.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ByokAdvancedFields(draft: ByokWizardDraft, enabled: Boolean, change: (ByokWizardDraft) -> Unit) {
    Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ByokField("Base URL", draft.baseUrl, { change(draft.copy(baseUrl = it)) }, enabled = enabled,
            keyboardType = KeyboardType.Uri, placeholder = "https://")
        ByokCaption("接口协议")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            DirectRelayProtocol.entries.forEach { protocol ->
                GlassPill(protocol.label(), { change(draft.copy(protocol = protocol.wire)) },
                    selected = draft.protocol == protocol.wire, enabled = enabled, size = GlassPillSize.Compact)
            }
        }
        ByokCaption("思考强度")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            EffortLabels.forEach { (effort, label) ->
                GlassPill(label, { change(draft.copy(effort = effort)) }, selected = draft.effort == effort,
                    enabled = enabled, size = GlassPillSize.Compact)
            }
        }
        ByokField("温度（0–2，可留空）", draft.temperature, { change(draft.copy(temperature = it)) },
            enabled = enabled, keyboardType = KeyboardType.Decimal)
        ByokField("输出上限（256–65536，可留空）", draft.maxTokens, { change(draft.copy(maxTokens = it)) },
            enabled = enabled, keyboardType = KeyboardType.Number)
    }
}

@Composable
private fun ByokCaption(text: String) {
    Text(text, color = LocalTheaterPalette.current.muted, fontSize = 11.sp, letterSpacing = 0.4.sp, fontStyle = FontStyle.Normal)
}

@Composable
private fun ByokField(label: String, value: String, change: (String) -> Unit, enabled: Boolean = true,
    keyboardType: KeyboardType = KeyboardType.Text, visual: VisualTransformation = VisualTransformation.None,
    placeholder: String? = null, trailing: (@Composable () -> Unit)? = null) {
    OutlinedTextField(
        value = value,
        onValueChange = change,
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
        singleLine = true,
        label = { Text(label, fontStyle = FontStyle.Normal) },
        placeholder = placeholder?.let { { Text(it, fontSize = 13.sp, fontStyle = FontStyle.Normal) } },
        trailingIcon = trailing,
        visualTransformation = visual,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, autoCorrectEnabled = false),
        shape = FieldShape,
        colors = theaterOutlinedTextFieldColors(),
    )
}
