package com.ye.zhijiantheater.ui.screens.cardforge

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.RadioButtonChecked
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import com.ye.zhijiantheater.data.cardforge.CardForgePresets
import com.ye.zhijiantheater.data.cardforge.ForgeInterviewAnswer
import com.ye.zhijiantheater.data.cardforge.ForgeInterviewMessage
import com.ye.zhijiantheater.data.cardforge.ForgeInterviewOption
import com.ye.zhijiantheater.data.cardforge.ForgeInterviewQuestion
import com.ye.zhijiantheater.data.cardforge.ForgeInterviewRole
import com.ye.zhijiantheater.data.cardforge.ForgePreset
import com.ye.zhijiantheater.ui.designsystem.glass.GlassBadge
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillSize
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillTone
import com.ye.zhijiantheater.ui.designsystem.glass.glassCardSurface
import com.ye.zhijiantheater.ui.designsystem.glass.glassPanelSurface
import com.ye.zhijiantheater.ui.designsystem.glass.pressScale
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ForgeWelcomeBubble(
    hasActiveModel: Boolean,
    showPresets: Boolean,
    busy: Boolean,
    onSelectPreset: (ForgePreset) -> Unit,
) {
    val p = LocalTheaterPalette.current
    val shape = RoundedCornerShape(topStart = 6.dp, topEnd = 18.dp, bottomEnd = 18.dp, bottomStart = 18.dp)
    Column(
        modifier = Modifier.fillMaxWidth()
            .glassPanelSurface(shape = shape, fill = p.heroBubbleFill, borderColor = p.heroBubbleBorder)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.Rounded.AutoAwesome, null, tint = p.accent, modifier = Modifier.size(15.dp))
            Text(
                text = "构思导演",
                color = p.dialogue,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                fontStyle = FontStyle.Normal,
            )
            GlassBadge("问答共创")
        }
        Text(
            text = "说说你脑海里的人物、关系或画面——一句话就行，也可以点下面的灵感起手。" +
                "我会顺着你的想法出几道选择题帮你把设定聊透，聊够了随时可以点下方「先出大纲」或「一键成卡」。",
            color = p.ink,
            fontSize = 13.5.sp,
            lineHeight = 21.sp,
            fontStyle = FontStyle.Normal,
        )
        if (showPresets) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CardForgePresets.items.forEach { preset ->
                    GlassPill(
                        label = preset.title,
                        onClick = { onSelectPreset(preset) },
                        enabled = !busy && hasActiveModel,
                        size = GlassPillSize.Compact,
                        tone = GlassPillTone.Subtle,
                    )
                }
            }
        }
    }
}

@Composable
internal fun ForgeInterviewMessageBubble(message: ForgeInterviewMessage) {
    val p = LocalTheaterPalette.current
    if (message.role == ForgeInterviewRole.USER) {
        val shape = RoundedCornerShape(topStart = 18.dp, topEnd = 6.dp, bottomEnd = 18.dp, bottomStart = 18.dp)
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            Column(
                modifier = Modifier.widthIn(max = 310.dp)
                    .glassPanelSurface(shape = shape, fill = p.playerBubbleFill, borderColor = p.playerBubbleBorder)
                    .padding(horizontal = 13.dp, vertical = 10.dp),
            ) {
                Text(
                    text = message.text,
                    color = p.ink,
                    fontSize = 13.5.sp,
                    lineHeight = 20.sp,
                    fontStyle = FontStyle.Normal,
                )
            }
        }
        return
    }
    val shape = RoundedCornerShape(topStart = 6.dp, topEnd = 18.dp, bottomEnd = 18.dp, bottomStart = 18.dp)
    Column(
        modifier = Modifier.fillMaxWidth()
            .glassPanelSurface(shape = shape, fill = p.heroBubbleFill, borderColor = p.heroBubbleBorder)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.Rounded.AutoAwesome, null, tint = p.accent, modifier = Modifier.size(14.dp))
            Text(
                text = "构思导演",
                color = p.dialogue,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                fontStyle = FontStyle.Normal,
            )
            if (message.readyToForge) GlassBadge("可成卡", strong = true)
        }
        Text(
            text = message.text,
            color = p.ink,
            fontSize = 13.5.sp,
            lineHeight = 21.sp,
            fontStyle = FontStyle.Normal,
        )
        if (message.readinessHint.isNotBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                if (message.readyToForge) {
                    Icon(Icons.Rounded.CheckCircle, null, tint = p.ok, modifier = Modifier.size(14.dp))
                }
                Text(
                    text = message.readinessHint,
                    color = if (message.readyToForge) p.ok else p.muted,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    fontStyle = FontStyle.Normal,
                )
            }
        }
    }
}

@Composable
internal fun ForgeInterviewPendingBubble(userText: String) {
    val p = LocalTheaterPalette.current
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ForgeInterviewMessageBubble(ForgeInterviewMessage("pending_user", ForgeInterviewRole.USER, userText))
        val shape = RoundedCornerShape(topStart = 6.dp, topEnd = 18.dp, bottomEnd = 18.dp, bottomStart = 18.dp)
        Row(
            modifier = Modifier.fillMaxWidth()
                .glassPanelSurface(shape = shape, fill = p.heroBubbleFill, borderColor = p.accent.copy(alpha = 0.38f))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CircularProgressIndicator(color = p.accent, strokeWidth = 2.dp, modifier = Modifier.size(15.dp))
            Text(
                text = "导演正在顺着你的想法提炼设定与下一轮追问…",
                color = p.inkSecondary,
                fontSize = 13.sp,
                fontStyle = FontStyle.Normal,
            )
        }
    }
}

@Composable
internal fun ForgeInterviewQuestionGroup(
    messageId: String,
    questions: List<ForgeInterviewQuestion>,
    busy: Boolean,
    onSubmit: (List<ForgeInterviewAnswer>) -> Unit,
) {
    var selectedByQ by remember(messageId) { mutableStateOf<Map<String, Set<String>>>(emptyMap()) }
    var customByQ by remember(messageId) { mutableStateOf<Map<String, String>>(emptyMap()) }
    val answers = remember(questions, selectedByQ, customByQ) {
        questions.map { q ->
            val pickedIds = selectedByQ[q.id].orEmpty()
            val labels = q.options.filter { it.id in pickedIds }.map { it.label }
            ForgeInterviewAnswer(
                questionId = q.id,
                questionText = q.question,
                selectedLabels = labels,
                customText = customByQ[q.id].orEmpty().trim(),
            )
        }
    }
    val canSubmit = !busy && answers.any { it.selectedLabels.isNotEmpty() || it.customText.isNotEmpty() }

    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        questions.forEachIndexed { index, q ->
            ForgeInterviewQuestionCard(
                index = index + 1,
                question = q,
                selectedIds = selectedByQ[q.id].orEmpty(),
                customText = customByQ[q.id].orEmpty(),
                busy = busy,
                onToggleOption = { optId ->
                    val current = selectedByQ[q.id].orEmpty()
                    val next = if (q.multiSelect) {
                        if (optId in current) current - optId else current + optId
                    } else {
                        if (optId in current) emptySet() else setOf(optId)
                    }
                    selectedByQ = selectedByQ + (q.id to next)
                },
                onCustomChange = { text -> customByQ = customByQ + (q.id to text) },
            )
        }
        GlassPill(
            label = "确认回答并继续",
            onClick = { onSubmit(answers) },
            enabled = canSubmit,
            tone = GlassPillTone.Accent,
            size = GlassPillSize.Prominent,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ForgeInterviewQuestionCard(
    index: Int,
    question: ForgeInterviewQuestion,
    selectedIds: Set<String>,
    customText: String,
    busy: Boolean,
    onToggleOption: (String) -> Unit,
    onCustomChange: (String) -> Unit,
) {
    val p = LocalTheaterPalette.current
    Column(
        modifier = Modifier.fillMaxWidth()
            .glassCardSurface(shape = RoundedCornerShape(16.dp), glintInset = 14.dp)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            GlassBadge("Q$index", strong = true)
            Text(
                text = question.question,
                color = p.ink,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                fontStyle = FontStyle.Normal,
                modifier = Modifier.weight(1f),
            )
            GlassBadge(if (question.multiSelect) "可多选" else "单选")
        }
        question.options.forEach { option ->
            ForgeQuestionOptionRow(
                option = option,
                multiSelect = question.multiSelect,
                selected = option.id in selectedIds,
                enabled = !busy,
                onClick = { onToggleOption(option.id) },
            )
        }
        if (question.allowCustom) {
            OutlinedTextField(
                value = customText,
                onValueChange = onCustomChange,
                enabled = !busy,
                placeholder = { Text("自定义补充（可选）…", fontSize = 12.5.sp, fontStyle = FontStyle.Normal) },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = p.accent,
                    unfocusedBorderColor = p.hairline,
                    focusedTextColor = p.ink,
                    unfocusedTextColor = p.ink,
                    focusedPlaceholderColor = p.muted,
                    unfocusedPlaceholderColor = p.muted,
                ),
            )
        }
    }
}

@Composable
private fun ForgeQuestionOptionRow(
    option: ForgeInterviewOption,
    multiSelect: Boolean,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val p = LocalTheaterPalette.current
    val icon = when {
        multiSelect && selected -> Icons.Rounded.CheckBox
        multiSelect -> Icons.Rounded.CheckBoxOutlineBlank
        selected -> Icons.Rounded.RadioButtonChecked
        else -> Icons.Rounded.RadioButtonUnchecked
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(onClick = onClick, enabled = enabled, pressedScale = 0.985f)
            .glassCardSurface(shape = RoundedCornerShape(13.dp), active = selected, glintInset = 10.dp)
            .padding(horizontal = 11.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) p.dialogue else p.muted,
            modifier = Modifier.size(18.dp),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = option.label,
                    color = if (selected) p.ink else p.inkSecondary,
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    fontStyle = FontStyle.Normal,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (option.recommended) GlassBadge("推荐", strong = true)
            }
            if (option.detail.isNotBlank()) {
                Text(
                    text = option.detail,
                    color = p.muted,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    fontStyle = FontStyle.Normal,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
