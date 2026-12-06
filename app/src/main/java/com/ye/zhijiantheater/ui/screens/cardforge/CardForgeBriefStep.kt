package com.ye.zhijiantheater.ui.screens.cardforge

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.cardforge.ForgeBrief
import com.ye.zhijiantheater.data.cardforge.ForgeInterviewAnswer
import com.ye.zhijiantheater.data.cardforge.ForgeInterviewRole
import com.ye.zhijiantheater.data.cardforge.ForgeLoreDensity
import com.ye.zhijiantheater.data.cardforge.ForgePreset
import com.ye.zhijiantheater.data.local.VaultPlayerPersonaEntity
import com.ye.zhijiantheater.ui.CardForgeLogic
import com.ye.zhijiantheater.ui.CardForgeUiState
import com.ye.zhijiantheater.ui.designsystem.glass.GlassIconCircleButton
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillSize
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillTone
import com.ye.zhijiantheater.ui.designsystem.glass.GlassToggleRow
import com.ye.zhijiantheater.ui.designsystem.glass.glassCardSurface
import com.ye.zhijiantheater.ui.designsystem.glass.pressScale
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

internal data class ForgeBriefActions(
    val onSendMessage: (String) -> Unit,
    val onSubmitAnswers: (List<ForgeInterviewAnswer>) -> Unit,
    val onStartPreset: (ForgePreset) -> Unit,
    val onUpdateBrief: ((ForgeBrief) -> ForgeBrief) -> Unit,
    val onToggleDetails: () -> Unit,
    val onOpenByokWizard: () -> Unit,
    val onOpenPersonaLibrary: () -> Unit = {},
)

@Composable
internal fun CardForgeBriefStep(
    state: CardForgeUiState,
    personas: List<VaultPlayerPersonaEntity>,
    hasActiveModel: Boolean,
    actions: ForgeBriefActions,
) {
    var composerText by rememberSaveable { mutableStateOf("") }
    var lastCommittedCount by rememberSaveable { mutableIntStateOf(state.interviewMessages.size) }
    LaunchedEffect(state.interviewMessages.size) {
        if (state.interviewMessages.size > lastCommittedCount) {
            composerText = ""
        }
        lastCommittedCount = state.interviewMessages.size
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!hasActiveModel) {
            MissingModelCard(onOpenByokWizard = actions.onOpenByokWizard)
        }
        SettledBriefDrawer(
            brief = state.brief,
            personas = personas,
            expanded = state.detailsExpanded,
            busy = state.isBusy,
            onToggle = actions.onToggleDetails,
            onUpdateBrief = actions.onUpdateBrief,
            onOpenPersonaLibrary = actions.onOpenPersonaLibrary,
        )
        ForgeWelcomeBubble(
            hasActiveModel = hasActiveModel,
            showPresets = state.interviewMessages.isEmpty() && state.pendingInterviewInput == null,
            busy = state.isBusy,
            onSelectPreset = actions.onStartPreset,
        )
        state.interviewMessages.forEach { message ->
            ForgeInterviewMessageBubble(message = message)
        }
        val latest = state.interviewMessages.lastOrNull()
        if (latest != null && latest.role == ForgeInterviewRole.ASSISTANT && latest.questions.isNotEmpty() && !state.isBusy) {
            ForgeInterviewQuestionGroup(
                messageId = latest.id,
                questions = latest.questions,
                busy = state.isBusy,
                onSubmit = actions.onSubmitAnswers,
            )
        }
        state.pendingInterviewInput?.let { pending ->
            ForgeInterviewPendingBubble(userText = pending)
        }
        InterviewComposerCard(
            text = composerText,
            enabled = hasActiveModel && !state.isBusy,
            hasHistory = state.interviewMessages.isNotEmpty(),
            onTextChange = { composerText = it },
            onSend = {
                val clean = composerText.trim()
                if (clean.isNotEmpty()) actions.onSendMessage(clean)
            },
        )
    }
}

@Composable
private fun MissingModelCard(onOpenByokWizard: () -> Unit) {
    val p = LocalTheaterPalette.current
    Column(
        modifier = Modifier.fillMaxWidth()
            .glassCardSurface(shape = RoundedCornerShape(16.dp), active = true)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "还没有可用的本机对话模型",
            color = p.dialogue,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            fontStyle = FontStyle.Normal,
        )
        Text(
            text = "接入任意一条 API 中转通道后，就可以和导演对话共创人设卡；配置完成返回不会丢失工坊草稿。",
            color = p.inkSecondary,
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
            fontStyle = FontStyle.Normal,
        )
        GlassPill(
            label = "前往配置中转模型",
            onClick = onOpenByokWizard,
            tone = GlassPillTone.Accent,
            leadingIcon = Icons.Rounded.Key,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettledBriefDrawer(
    brief: ForgeBrief,
    personas: List<VaultPlayerPersonaEntity>,
    expanded: Boolean,
    busy: Boolean,
    onToggle: () -> Unit,
    onUpdateBrief: ((ForgeBrief) -> ForgeBrief) -> Unit,
    onOpenPersonaLibrary: () -> Unit,
) {
    val p = LocalTheaterPalette.current
    val pills = remember(brief) { CardForgeLogic.briefPills(brief) }
    Column(
        modifier = Modifier.fillMaxWidth()
            .glassCardSurface(shape = RoundedCornerShape(15.dp), active = expanded, glintInset = 14.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pressScale(onClick = onToggle, pressedScale = 0.985f)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Rounded.Tune, null, tint = p.accent, modifier = Modifier.size(16.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "已收拢设定与成卡偏好",
                    color = p.ink,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontStyle = FontStyle.Normal,
                )
                Text(
                    text = pills.joinToString(" · "),
                    color = p.muted,
                    fontSize = 11.sp,
                    fontStyle = FontStyle.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = if (expanded) "收起" else "展开",
                tint = p.muted,
                modifier = Modifier.size(18.dp),
            )
        }
        if (expanded) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ForgePersonaPickerStrip(
                    brief = brief,
                    personas = personas,
                    busy = busy,
                    onUpdateBrief = onUpdateBrief,
                    onOpenLibrary = onOpenPersonaLibrary,
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ForgeCompactField(
                        value = brief.heroineName,
                        onValueChange = { next -> onUpdateBrief { it.copy(heroineName = next) } },
                        label = "主角姓名（留空自动）",
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                    )
                    ForgeCompactField(
                        value = brief.playerName,
                        onValueChange = { next -> onUpdateBrief { it.copy(playerName = next) } },
                        label = "我的称呼",
                        enabled = !busy,
                        modifier = Modifier.weight(0.75f),
                    )
                }
                ForgeCompactField(
                    value = brief.playerPersona,
                    onValueChange = { next -> onUpdateBrief { it.copy(playerPersona = next) } },
                    label = "我的人设（可选，留空自由扮演）",
                    enabled = !busy,
                )
                ForgeCompactField(
                    value = brief.extraConstraints,
                    onValueChange = { next -> onUpdateBrief { it.copy(extraConstraints = next) } },
                    label = "雷区或必含要求（可选）",
                    enabled = !busy,
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("世界书规模", color = p.inkSecondary, fontSize = 12.sp, fontStyle = FontStyle.Normal)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ForgeLoreDensity.entries.forEach { density ->
                            val chipLabel = if (density == ForgeLoreDensity.CUSTOM && brief.loreDensity == density) {
                                brief.loreDensitySummary
                            } else {
                                density.label
                            }
                            GlassPill(
                                label = chipLabel,
                                onClick = { onUpdateBrief { it.copy(loreDensity = density) } },
                                selected = brief.loreDensity == density,
                                enabled = !busy,
                                size = GlassPillSize.Compact,
                            )
                        }
                    }
                    if (brief.loreDensity == ForgeLoreDensity.CUSTOM) {
                        CustomLoreCountRow(
                            count = brief.effectiveLoreCount,
                            enabled = !busy,
                            onCountChange = { next ->
                                val clamped = next.coerceIn(
                                    ForgeBrief.MIN_CUSTOM_LORE_COUNT,
                                    ForgeBrief.MAX_CUSTOM_LORE_COUNT,
                                )
                                onUpdateBrief { it.copy(loreDensity = ForgeLoreDensity.CUSTOM, customLoreCount = clamped) }
                            },
                        )
                    }
                }
                GlassToggleRow(
                    title = "同时生成 2 版备选开场白",
                    subtitle = "成卡后可在装帧页挑最合眼缘的开局",
                    checked = brief.generateAlternateGreeting,
                    onCheckedChange = { checked ->
                        if (!busy) onUpdateBrief { it.copy(generateAlternateGreeting = checked) }
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ForgePersonaPickerStrip(
    brief: ForgeBrief,
    personas: List<VaultPlayerPersonaEntity>,
    busy: Boolean,
    onUpdateBrief: ((ForgeBrief) -> ForgeBrief) -> Unit,
    onOpenLibrary: () -> Unit,
) {
    val p = LocalTheaterPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("套用我的主控面具", color = p.inkSecondary, fontSize = 12.sp, fontStyle = FontStyle.Normal)
            GlassPill(
                label = "管理面具库",
                onClick = onOpenLibrary,
                enabled = !busy,
                tone = GlassPillTone.Subtle,
                size = GlassPillSize.Compact,
            )
        }
        if (personas.isEmpty()) {
            Text(
                text = "暂无保存的主控面具，可在面具库中独立创建或 AI 共创后跨书套用。",
                color = p.muted,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                fontStyle = FontStyle.Normal,
            )
        } else {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                personas.forEach { persona ->
                    val active = brief.boundPersonaId == persona.personaId
                    val label = if (persona.isDefault) "${persona.displayName} · 默认" else persona.displayName
                    GlassPill(
                        label = label,
                        onClick = {
                            if (active) {
                                onUpdateBrief { it.copy(boundPersonaId = null) }
                            } else {
                                onUpdateBrief {
                                    it.copy(
                                        playerName = persona.displayName,
                                        playerPersona = persona.personaText,
                                        boundPersonaId = persona.personaId,
                                    )
                                }
                            }
                        },
                        selected = active,
                        enabled = !busy,
                        size = GlassPillSize.Compact,
                    )
                }
            }
            if (brief.boundPersonaId != null) {
                Text(
                    text = "入架后将自动挂载该面具与头像；手动改动下方称呼或人设将自动解绑。",
                    color = p.muted,
                    fontSize = 11.sp,
                    lineHeight = 15.5.sp,
                    fontStyle = FontStyle.Normal,
                )
            }
        }
    }
}

@Composable
private fun CustomLoreCountRow(
    count: Int,
    enabled: Boolean,
    onCountChange: (Int) -> Unit,
) {
    val p = LocalTheaterPalette.current
    var rawText by rememberSaveable(count) { mutableStateOf(count.toString()) }
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        GlassIconCircleButton(
            icon = Icons.Rounded.Remove,
            contentDescription = "减少条数",
            onClick = { onCountChange(count - 1) },
            size = 32.dp,
            enabled = enabled && count > ForgeBrief.MIN_CUSTOM_LORE_COUNT,
        )
        OutlinedTextField(
            value = rawText,
            onValueChange = { input ->
                val digits = input.filter(Char::isDigit).take(2)
                val parsed = digits.toIntOrNull()
                if (parsed == null) {
                    rawText = ""
                } else {
                    val clamped = parsed.coerceIn(
                        ForgeBrief.MIN_CUSTOM_LORE_COUNT,
                        ForgeBrief.MAX_CUSTOM_LORE_COUNT,
                    )
                    rawText = clamped.toString()
                    onCountChange(clamped)
                }
            },
            enabled = enabled,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.width(68.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = p.accent,
                unfocusedBorderColor = p.hairline,
                focusedTextColor = p.ink,
                unfocusedTextColor = p.ink,
            ),
        )
        GlassIconCircleButton(
            icon = Icons.Rounded.Add,
            contentDescription = "增加条数",
            onClick = { onCountChange(count + 1) },
            size = 32.dp,
            enabled = enabled && count < ForgeBrief.MAX_CUSTOM_LORE_COUNT,
        )
        Text(
            text = "条（0=不生成，上限 ${ForgeBrief.MAX_CUSTOM_LORE_COUNT} 条）",
            color = p.muted,
            fontSize = 11.5.sp,
            fontStyle = FontStyle.Normal,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ForgeCompactField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val p = LocalTheaterPalette.current
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        enabled = enabled,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, fontStyle = FontStyle.Normal) },
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier.fillMaxWidth(),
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
private fun InterviewComposerCard(
    text: String,
    enabled: Boolean,
    hasHistory: Boolean,
    onTextChange: (String) -> Unit,
    onSend: () -> Unit,
) {
    val p = LocalTheaterPalette.current
    val canSend = enabled && text.isNotBlank()
    Row(
        modifier = Modifier.fillMaxWidth()
            .glassCardSurface(shape = RoundedCornerShape(16.dp), active = text.isNotBlank(), glintInset = 14.dp)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            value = text,
            onValueChange = onTextChange,
            enabled = enabled,
            placeholder = {
                Text(
                    text = if (hasHistory) "自由补充细节、修改方向，或直接告诉导演你的偏好…" else "一句话说出你想写的人设、关系或画面…",
                    fontSize = 13.sp,
                    fontStyle = FontStyle.Normal,
                )
            },
            minLines = 1,
            maxLines = 4,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.weight(1f),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = p.accent,
                unfocusedBorderColor = p.hairline,
                focusedTextColor = p.ink,
                unfocusedTextColor = p.ink,
                focusedPlaceholderColor = p.muted,
                unfocusedPlaceholderColor = p.muted,
            ),
        )
        Box(
            modifier = Modifier
                .padding(bottom = 4.dp)
                .pressScale(onClick = onSend, enabled = canSend, pressedScale = 0.90f)
                .size(40.dp)
                .clip(CircleShape)
                .background(if (canSend) p.accent else p.surface.copy(alpha = 0.6f))
                .border(0.8.dp, if (canSend) p.cardBorderActive else p.hairline, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.Send,
                contentDescription = "发送给导演",
                tint = if (canSend) p.inkOnAccent else p.muted,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
