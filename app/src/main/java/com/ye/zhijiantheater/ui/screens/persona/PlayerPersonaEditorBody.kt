package com.ye.zhijiantheater.ui.screens.persona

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.cardforge.ForgeInterviewAnswer
import com.ye.zhijiantheater.data.cardforge.ForgeInterviewRole
import com.ye.zhijiantheater.data.model.ModelOption
import com.ye.zhijiantheater.data.persona.PersonaForgePreset
import com.ye.zhijiantheater.data.persona.PersonaForgeResult
import com.ye.zhijiantheater.ui.PersonaEditorState
import com.ye.zhijiantheater.ui.PlayerPersonaUiState
import com.ye.zhijiantheater.ui.designsystem.glass.GlassBadge
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillSize
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillTone
import com.ye.zhijiantheater.ui.designsystem.glass.GlassToggleRow
import com.ye.zhijiantheater.ui.designsystem.glass.glassCardSurface
import com.ye.zhijiantheater.ui.designsystem.glass.glassPanelSurface
import com.ye.zhijiantheater.ui.designsystem.glass.pressScale
import com.ye.zhijiantheater.ui.designsystem.glass.theaterOutlinedTextFieldColors
import com.ye.zhijiantheater.ui.screens.cardforge.ForgeInterviewMessageBubble
import com.ye.zhijiantheater.ui.screens.cardforge.ForgeInterviewPendingBubble
import com.ye.zhijiantheater.ui.screens.cardforge.ForgeInterviewQuestionGroup
import com.ye.zhijiantheater.ui.screens.cardforge.ForgeModelStrip
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

internal enum class PersonaEditorTab(val label: String) {
    CO_CREATE("AI 问答共创"),
    FORM("档案正文与头像"),
}

internal data class PersonaEditorActions(
    val onOpenModelPicker: () -> Unit,
    val onOpenByokWizard: () -> Unit,
    val onUpdateBrief: (String) -> Unit,
    val onSendInterview: (String) -> Unit,
    val onSubmitAnswers: (List<ForgeInterviewAnswer>) -> Unit,
    val onGeneratePersona: () -> Unit,
    val onUpdateDraft: ((PersonaForgeResult) -> PersonaForgeResult) -> Unit,
    val onToggleDefault: (Boolean) -> Unit,
)

@Composable
internal fun PlayerPersonaEditorBody(
    state: PlayerPersonaUiState,
    editor: PersonaEditorState,
    tab: PersonaEditorTab,
    activeModel: ModelOption?,
    avatarDeps: PersonaAvatarStudioDeps,
    avatarActions: PersonaAvatarActions,
    onSelectTab: (PersonaEditorTab) -> Unit,
    actions: PersonaEditorActions,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PersonaEditorTab.entries.forEach { item ->
                GlassPill(
                    label = item.label,
                    onClick = { onSelectTab(item) },
                    modifier = Modifier.weight(1f),
                    selected = tab == item,
                    enabled = !state.isBusy,
                    size = GlassPillSize.Regular,
                )
            }
        }
        when (tab) {
            PersonaEditorTab.CO_CREATE -> PersonaCoCreateSection(
                state = state,
                activeModel = activeModel,
                actions = actions,
            )
            PersonaEditorTab.FORM -> PersonaFormSection(
                editor = editor,
                style = state.imageStyle,
                busy = state.isBusy,
                avatarDeps = avatarDeps,
                avatarActions = avatarActions,
                onUpdateDraft = actions.onUpdateDraft,
                onToggleDefault = actions.onToggleDefault,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PersonaCoCreateSection(
    state: PlayerPersonaUiState,
    activeModel: ModelOption?,
    actions: PersonaEditorActions,
) {
    val hasModel = activeModel != null
    var inputText by rememberSaveable(state.editor?.creationId.toString()) { mutableStateOf("") }
    var lastCount by rememberSaveable(state.editor?.creationId.toString()) { mutableIntStateOf(state.interviewMessages.size) }
    LaunchedEffect(state.interviewMessages.size) {
        if (state.interviewMessages.size > lastCount) inputText = ""
        lastCount = state.interviewMessages.size
    }

    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ForgeModelStrip(
            activeModel = activeModel,
            isOverride = state.overrideModelId != null,
            busy = state.isBusy,
            onOpenPicker = actions.onOpenModelPicker,
        )
        if (!hasModel) {
            PersonaMissingModelCard(onOpenByokWizard = actions.onOpenByokWizard)
        }
        PersonaDirectorWelcomeCard(
            showPresets = state.interviewMessages.isEmpty() && state.pendingInterviewInput == null,
            busy = state.isBusy,
            onPickPreset = { preset ->
                actions.onUpdateBrief(preset.brief)
                if (hasModel) actions.onSendInterview(preset.brief)
            },
        )
        if (state.brief.isNotBlank() && state.interviewMessages.isEmpty()) {
            PersonaBriefSeedCard(
                brief = state.brief,
                enabled = !state.isBusy,
                onBriefChange = actions.onUpdateBrief,
            )
        }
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
        PersonaInterviewComposer(
            text = inputText,
            enabled = hasModel && !state.isBusy,
            hasHistory = state.interviewMessages.isNotEmpty(),
            onTextChange = { inputText = it },
            onSend = {
                val clean = inputText.trim()
                if (clean.isNotEmpty()) {
                    if (state.brief.isBlank()) actions.onUpdateBrief(clean)
                    actions.onSendInterview(clean)
                }
            },
        )
        val canGenerate = hasModel && !state.isBusy &&
            (state.brief.isNotBlank() || inputText.isNotBlank() || state.interviewMessages.isNotEmpty())
        GlassPill(
            label = if (state.interviewReady) "已就绪 · 一键生成主控档案" else "一键生成主控档案",
            onClick = {
                if (state.brief.isBlank() && inputText.isNotBlank()) actions.onUpdateBrief(inputText.trim())
                actions.onGeneratePersona()
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = canGenerate,
            tone = GlassPillTone.Accent,
            size = GlassPillSize.Prominent,
            leadingIcon = Icons.Rounded.AutoAwesome,
        )
    }
}

@Composable
private fun PersonaMissingModelCard(onOpenByokWizard: () -> Unit) {
    val p = LocalTheaterPalette.current
    Column(
        modifier = Modifier.fillMaxWidth()
            .glassCardSurface(shape = RoundedCornerShape(16.dp), active = true)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("尚未接入文本对话模型", color = p.dialogue, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, fontStyle = FontStyle.Normal)
        Text("接入任意中转通道即可 AI 问答共创主控，也可直接切到「档案正文与头像」手动填写。", color = p.inkSecondary,
            fontSize = 12.sp, lineHeight = 18.sp, fontStyle = FontStyle.Normal)
        GlassPill("前往配置中转模型", onOpenByokWizard, tone = GlassPillTone.Accent, leadingIcon = Icons.Rounded.Key)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PersonaDirectorWelcomeCard(
    showPresets: Boolean,
    busy: Boolean,
    onPickPreset: (PersonaForgePreset) -> Unit,
) {
    val p = LocalTheaterPalette.current
    val shape = RoundedCornerShape(topStart = 6.dp, topEnd = 18.dp, bottomEnd = 18.dp, bottomStart = 18.dp)
    Column(
        modifier = Modifier.fillMaxWidth()
            .glassPanelSurface(shape = shape, fill = p.heroBubbleFill, borderColor = p.heroBubbleBorder)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.Rounded.AutoAwesome, null, tint = p.accent, modifier = Modifier.size(15.dp))
            Text("主控共创助手", color = p.dialogue, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, fontStyle = FontStyle.Normal)
            GlassBadge("不限性别")
        }
        Text(
            text = "说说你想在故事里扮演怎样的「我」——职业、性格、称呼或某个小习惯都行。聊一两轮或直接点下方「一键生成主控档案」，" +
                "结果会自动填入正文与头像描述。",
            color = p.ink,
            fontSize = 13.sp,
            lineHeight = 20.sp,
            fontStyle = FontStyle.Normal,
        )
        if (showPresets) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PersonaForgePreset.presets.forEach { preset ->
                    GlassPill(preset.title, { onPickPreset(preset) }, enabled = !busy, size = GlassPillSize.Compact)
                }
            }
        }
    }
}

@Composable
private fun PersonaBriefSeedCard(brief: String, enabled: Boolean, onBriefChange: (String) -> Unit) {
    OutlinedTextField(
        value = brief,
        onValueChange = onBriefChange,
        enabled = enabled,
        label = { Text("初始主控灵感", fontSize = 12.sp, fontStyle = FontStyle.Normal) },
        minLines = 2,
        maxLines = 4,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
        colors = theaterOutlinedTextFieldColors(),
    )
}

@Composable
private fun PersonaInterviewComposer(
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
                    text = if (hasHistory) "补充你的称呼、性格或偏好…" else "一句话形容你想扮演的「我」…",
                    fontSize = 13.sp,
                    fontStyle = FontStyle.Normal,
                )
            },
            minLines = 1,
            maxLines = 4,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.weight(1f),
            colors = theaterOutlinedTextFieldColors(),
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
                contentDescription = "发送共创消息",
                tint = if (canSend) p.inkOnAccent else p.muted,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PersonaFormSection(
    editor: PersonaEditorState,
    style: com.ye.zhijiantheater.data.cardforge.ForgeImageStyle,
    busy: Boolean,
    avatarDeps: PersonaAvatarStudioDeps,
    avatarActions: PersonaAvatarActions,
    onUpdateDraft: ((PersonaForgeResult) -> PersonaForgeResult) -> Unit,
    onToggleDefault: (Boolean) -> Unit,
) {
    val p = LocalTheaterPalette.current
    val draft = editor.draft
    val personaBytes = remember(draft.personaText) { draft.personaText.toByteArray().size }
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PersonaAvatarStudioCard(
            editor = editor,
            style = style,
            busy = busy,
            deps = avatarDeps,
            actions = avatarActions,
        )
        Column(
            modifier = Modifier.fillMaxWidth()
                .glassCardSurface(shape = RoundedCornerShape(18.dp), glintInset = 18.dp)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = draft.displayName,
                    onValueChange = { next -> onUpdateDraft { it.copy(displayName = next) } },
                    enabled = !busy,
                    label = { Text("我的称呼（必填）", maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1.2f),
                    colors = theaterOutlinedTextFieldColors(),
                )
                OutlinedTextField(
                    value = draft.pronouns,
                    onValueChange = { next -> onUpdateDraft { it.copy(pronouns = next) } },
                    enabled = !busy,
                    label = { Text("人称（选填）", maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp) },
                    placeholder = { Text("如 她 / 他 / TA", fontSize = 12.sp, fontStyle = FontStyle.Normal) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(0.85f),
                    colors = theaterOutlinedTextFieldColors(),
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("留空", "她", "他", "TA").forEach { choice ->
                    val target = if (choice == "留空") "" else choice
                    GlassPill(
                        label = choice,
                        onClick = { onUpdateDraft { it.copy(pronouns = target) } },
                        selected = draft.pronouns.trim() == target,
                        enabled = !busy,
                        size = GlassPillSize.Compact,
                    )
                }
            }
            OutlinedTextField(
                value = draft.tagline,
                onValueChange = { next -> onUpdateDraft { it.copy(tagline = next) } },
                enabled = !busy,
                label = { Text("一句话简介（选填）", fontSize = 12.sp, fontStyle = FontStyle.Normal) },
                placeholder = { Text("例：独居旧物修复师 · 嘴硬心软", fontSize = 12.5.sp, fontStyle = FontStyle.Normal) },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
                colors = theaterOutlinedTextFieldColors(),
            )
            OutlinedTextField(
                value = draft.personaText,
                onValueChange = { next -> onUpdateDraft { it.copy(personaText = next) } },
                enabled = !busy,
                label = { Text("主控人设正文（选填，留空自由扮演）", fontSize = 12.sp, fontStyle = FontStyle.Normal) },
                placeholder = { Text("写清你的职业、经历、性格、外貌气质或处事习惯…", fontSize = 12.5.sp, fontStyle = FontStyle.Normal) },
                minLines = 4,
                maxLines = 10,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
                colors = theaterOutlinedTextFieldColors(),
            )
            Text(
                text = "正文长度：$personaBytes / 3072 字节",
                color = if (personaBytes > 3072) p.danger else p.muted,
                fontSize = 11.sp,
                fontStyle = FontStyle.Normal,
            )
            GlassToggleRow(
                title = "设为全局默认主控",
                subtitle = "未单独指定面具的书目将自动沿用这套身份",
                checked = editor.isDefault,
                onCheckedChange = { checked -> if (!busy) onToggleDefault(checked) },
            )
        }
    }
}
