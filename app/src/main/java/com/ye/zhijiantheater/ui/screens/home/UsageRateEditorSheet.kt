package com.ye.zhijiantheater.ui.screens.home

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.model.ModelOption
import com.ye.zhijiantheater.data.model.UsageLedgerResponse
import com.ye.zhijiantheater.data.relay.CustomUsageRate
import com.ye.zhijiantheater.data.relay.LocalUsagePricingConfig
import com.ye.zhijiantheater.data.relay.LocalUsagePricingLogic
import com.ye.zhijiantheater.data.relay.ResolvedUsageRate
import com.ye.zhijiantheater.data.relay.UsageRateMode
import com.ye.zhijiantheater.data.relay.parseRelayModelId
import com.ye.zhijiantheater.ui.components.LocalDisguiseActive
import com.ye.zhijiantheater.ui.designsystem.glass.GlassInlineBanner
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillSize
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillTone
import com.ye.zhijiantheater.ui.designsystem.glass.GlassSectionHeader
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterActionSheet
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterSheetSegmentedRow
import com.ye.zhijiantheater.ui.designsystem.glass.glassCardSurface
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import java.util.Locale

private data class PricingTargetOption(val key: String?, val label: String)

private data class PricingTokenSample(
    val label: String,
    val inputTokens: Long,
    val cacheReadTokens: Long,
    val billedOutputTokens: Long,
)

private data class PricingFieldInputs(
    val mode: UsageRateMode,
    val inputText: String,
    val cacheText: String,
    val outputText: String,
    val exchangeText: String,
)

internal data class UsageRateEditorState(
    val pricing: LocalUsagePricingConfig,
    val activeModelId: String,
    val modelChoices: List<ModelOption>,
    val ledger: UsageLedgerResponse?,
)

@Composable
internal fun UsageRateEditorSheet(
    visible: Boolean,
    state: UsageRateEditorState,
    onSave: (String?, CustomUsageRate?) -> Unit,
    onDismiss: () -> Unit,
) {
    if (!visible) return
    val disguised = LocalDisguiseActive.current
    LaunchedEffect(disguised) {
        if (disguised) onDismiss()
    }
    if (disguised) return
    val targets = remember(state.activeModelId, state.modelChoices, state.ledger) {
        buildPricingTargets(state.activeModelId, state.modelChoices, state.ledger)
    }
    var selectedKey by rememberSaveable { mutableStateOf(targets.firstOrNull()?.key) }
    val activeTarget = targets.firstOrNull { it.key == selectedKey } ?: targets.last()
    val saved = remember(state.pricing, activeTarget.key) {
        LocalUsagePricingLogic.storedRateForTarget(state.pricing, activeTarget.key)
    }
    var mode by rememberSaveable(activeTarget.key) { mutableStateOf(saved?.mode ?: UsageRateMode.CNY_DIRECT) }
    var inputText by rememberSaveable(activeTarget.key) { mutableStateOf(saved?.inputPerMillion?.let(::formatRateNum).orEmpty()) }
    var cacheText by rememberSaveable(activeTarget.key) {
        mutableStateOf(saved?.cacheReadPerMillion?.let(::formatRateNum).orEmpty())
    }
    var outputText by rememberSaveable(activeTarget.key) { mutableStateOf(saved?.outputPerMillion?.let(::formatRateNum).orEmpty()) }
    var exchangeText by rememberSaveable(activeTarget.key) {
        mutableStateOf(formatRateNum(saved?.usdToCnyRate ?: CustomUsageRate.DEFAULT_USD_TO_CNY))
    }
    LaunchedEffect(saved, activeTarget.key) {
        mode = saved?.mode ?: UsageRateMode.CNY_DIRECT
        inputText = saved?.inputPerMillion?.let(::formatRateNum).orEmpty()
        cacheText = saved?.cacheReadPerMillion?.let(::formatRateNum).orEmpty()
        outputText = saved?.outputPerMillion?.let(::formatRateNum).orEmpty()
        exchangeText = formatRateNum(saved?.usdToCnyRate ?: CustomUsageRate.DEFAULT_USD_TO_CNY)
    }
    val parsed = remember(mode, inputText, cacheText, outputText, exchangeText) {
        LocalUsagePricingLogic.parseDraft(mode, inputText, cacheText, outputText, exchangeText)
    }
    val hasDraftText = inputText.isNotBlank() || cacheText.isNotBlank() || outputText.isNotBlank()
    val validationError = if (hasDraftText) parsed.exceptionOrNull()?.message else null
    val reference = remember(activeTarget.key) {
        LocalUsagePricingLogic.referenceRateForModel(activeTarget.key.orEmpty())
    }
    val sample = remember(activeTarget.key, state.ledger) { tokenSampleFor(activeTarget.key, state.ledger) }

    TheaterActionSheet(
        visible = true,
        title = "自定义实际费率",
        subtitle = "按每百万 Token 实际单价计算本机消费金额",
        onDismiss = onDismiss,
        imeAware = true,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PricingTargetStrip(targets, activeTarget.key, state.pricing) { selectedKey = it }
            TheaterSheetSegmentedRow(
                title = "计价方式",
                items = UsageRateMode.entries,
                selected = mode,
                label = UsageRateMode::label,
                onSelect = { mode = it },
            )
            PricingFieldsBlock(
                fields = PricingFieldInputs(mode, inputText, cacheText, outputText, exchangeText),
                onChange = { next ->
                    inputText = next.inputText
                    cacheText = next.cacheText
                    outputText = next.outputText
                    exchangeText = next.exchangeText
                },
            )
            validationError?.let { GlassInlineBanner(it) }
            PricingPreviewCard(
                draftRate = parsed.getOrNull(),
                savedRate = saved,
                reference = reference,
                sample = sample,
                onFillReference = {
                    mode = UsageRateMode.CNY_DIRECT
                    inputText = formatRateNum(reference.inputCny)
                    cacheText = formatRateNum(reference.cacheReadCny)
                    outputText = formatRateNum(reference.outputCny)
                },
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (saved != null) {
                    GlassPill(
                        label = "恢复默认",
                        onClick = { onSave(activeTarget.key, null) },
                        tone = GlassPillTone.Subtle,
                        modifier = Modifier.weight(1f),
                    )
                }
                GlassPill(
                    label = "保存费率",
                    onClick = { parsed.getOrNull()?.let { onSave(activeTarget.key, it) } },
                    enabled = parsed.isSuccess,
                    tone = GlassPillTone.Accent,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun PricingTargetStrip(
    targets: List<PricingTargetOption>,
    selectedKey: String?,
    pricing: LocalUsagePricingConfig,
    onSelect: (String?) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GlassSectionHeader("配置对象")
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            targets.forEach { target ->
                val hasCustom = LocalUsagePricingLogic.storedRateForTarget(pricing, target.key) != null
                val text = if (hasCustom) "${target.label} · 已设" else target.label
                GlassPill(
                    label = text,
                    onClick = { onSelect(target.key) },
                    selected = target.key == selectedKey,
                    size = GlassPillSize.Compact,
                )
            }
        }
    }
}

@Composable
private fun PricingFieldsBlock(
    fields: PricingFieldInputs,
    onChange: (PricingFieldInputs) -> Unit,
) {
    val unit = if (fields.mode == UsageRateMode.USD_EXCHANGE) "$ / 1M" else "¥ / 1M"
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RateDecimalField(
                value = fields.inputText,
                onValueChange = { onChange(fields.copy(inputText = it)) },
                label = "输入（$unit）",
                modifier = Modifier.weight(1f),
            )
            RateDecimalField(
                value = fields.outputText,
                onValueChange = { onChange(fields.copy(outputText = it)) },
                label = "输出（$unit）",
                modifier = Modifier.weight(1f),
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RateDecimalField(
                value = fields.cacheText,
                onValueChange = { onChange(fields.copy(cacheText = it)) },
                label = "缓存读取（留空同输入）",
                modifier = Modifier.weight(1f),
            )
            if (fields.mode == UsageRateMode.USD_EXCHANGE) {
                RateDecimalField(
                    value = fields.exchangeText,
                    onValueChange = { onChange(fields.copy(exchangeText = it)) },
                    label = "汇率（¥ / $）",
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun RateDecimalField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
) {
    val p = LocalTheaterPalette.current
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, fontStyle = FontStyle.Normal) },
        modifier = modifier,
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = p.accent,
            unfocusedBorderColor = p.hairline,
            focusedTextColor = p.ink,
            unfocusedTextColor = p.ink,
            focusedLabelColor = p.dialogue,
            unfocusedLabelColor = p.muted,
        ),
    )
}

@Composable
private fun PricingPreviewCard(
    draftRate: CustomUsageRate?,
    savedRate: CustomUsageRate?,
    reference: ResolvedUsageRate,
    sample: PricingTokenSample?,
    onFillReference: () -> Unit,
) {
    val p = LocalTheaterPalette.current
    val resolved = draftRate?.let {
        ResolvedUsageRate(
            inputCny = it.effectiveInputCnyPerMillion(),
            cacheReadCny = it.effectiveCacheReadCnyPerMillion(),
            outputCny = it.effectiveOutputCnyPerMillion(),
            isCustom = true,
        )
    }
    Column(
        modifier = Modifier.fillMaxWidth()
            .glassCardSurface(shape = RoundedCornerShape(14.dp), active = resolved != null)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (resolved != null) {
            val rateLine = "折合实付：输入 ¥${formatRateNum(resolved.inputCny)} · " +
                "缓存 ¥${formatRateNum(resolved.cacheReadCny)} · " +
                "输出 ¥${formatRateNum(resolved.outputCny)} / 1M"
            Text(
                text = rateLine,
                color = p.ink,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                fontStyle = FontStyle.Normal,
            )
            if (sample != null) {
                val previewCny = LocalUsagePricingLogic.computeCostCny(
                    sample.inputTokens,
                    sample.cacheReadTokens,
                    sample.billedOutputTokens,
                    resolved,
                )
                val previewLine = "${sample.label}：输入 ${formatCompactTokens(sample.inputTokens)} · " +
                    "缓存 ${formatCompactTokens(sample.cacheReadTokens)} · " +
                    "输出 ${formatCompactTokens(sample.billedOutputTokens)} → " +
                    String.format(Locale.US, "¥%.4f", previewCny)
                Text(
                    text = previewLine,
                    color = p.dialogue,
                    fontSize = 12.sp,
                    fontStyle = FontStyle.Normal,
                )
            }
        } else {
            val status = if (savedRate == null) "未设自定义费率，当前使用系统参考单价" else "请补全输入与输出单价以预览实付金额"
            Text(status, color = p.inkSecondary, fontSize = 12.sp, fontStyle = FontStyle.Normal)
        }
        val refLine = "参考价：¥${formatRateNum(reference.inputCny)} / " +
            "¥${formatRateNum(reference.cacheReadCny)} / ¥${formatRateNum(reference.outputCny)}"
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                text = refLine,
                color = p.muted,
                fontSize = 11.sp,
                fontStyle = FontStyle.Normal,
                modifier = Modifier.weight(1f),
            )
            if (draftRate == null) {
                GlassPill("填入参考价", onFillReference, size = GlassPillSize.Compact, tone = GlassPillTone.Subtle)
            }
        }
    }
}

private fun buildPricingTargets(
    activeModelId: String,
    choices: List<ModelOption>,
    ledger: UsageLedgerResponse?,
): List<PricingTargetOption> {
    val labelById = choices.associate { it.id to it.label }
    val seen = linkedSetOf<String>()
    val out = mutableListOf<PricingTargetOption>()
    fun addModel(id: String) {
        val clean = id.trim()
        if (clean.isBlank() || !seen.add(clean)) return
        val label = labelById[clean] ?: parseRelayModelId(clean)?.second ?: clean
        out += PricingTargetOption(clean, label)
    }
    if (activeModelId.startsWith("relay:")) addModel(activeModelId)
    ledger?.byModelToday.orEmpty().forEach { addModel(it.model) }
    choices.filter { it.id.startsWith("relay:") }.forEach { addModel(it.id) }
    out += PricingTargetOption(null, "全局默认费率")
    return out
}

private fun tokenSampleFor(targetKey: String?, ledger: UsageLedgerResponse?): PricingTokenSample? {
    if (ledger == null) return null
    if (targetKey == null) {
        val t = ledger.today
        if (t.turns == 0) return null
        return PricingTokenSample("按今日总用量预览", t.inputTokens, t.cacheReadTokens, t.outputTokens + t.thinkingTokens)
    }
    val row = ledger.byModelToday.firstOrNull { it.model.equals(targetKey, ignoreCase = true) } ?: return null
    return PricingTokenSample("按该模型今日用量预览", row.inputTokens, row.cacheReadTokens, row.outputTokens + row.thinkingTokens)
}

private fun formatRateNum(value: Double): String {
    val formatted = String.format(Locale.US, "%.4f", value).trimEnd('0').trimEnd('.')
    return if (formatted == "-0" || formatted.isBlank()) "0" else formatted
}

private fun formatCompactTokens(tokens: Long): String = when {
    tokens >= 1_000_000L -> String.format(Locale.US, "%.2fM", tokens / 1_000_000.0)
    tokens >= 1_000L -> String.format(Locale.US, "%.1fk", tokens / 1_000.0)
    else -> tokens.toString()
}
