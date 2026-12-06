package com.ye.zhijiantheater.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CallSplit
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.model.TheaterMessage
import com.ye.zhijiantheater.data.vault.OpeningGreetingChoices
import com.ye.zhijiantheater.ui.designsystem.glass.GlassBadge
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillTone
import com.ye.zhijiantheater.ui.designsystem.glass.GroupedInsetSection
import com.ye.zhijiantheater.ui.designsystem.glass.SheetActionTone
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterActionSheet
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterSheetAction
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterSheetActionGroup
import com.ye.zhijiantheater.ui.designsystem.glass.pressScale
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.TheaterFonts

@Composable
internal fun EditHistoryMessageSheet(
    msg: TheaterMessage,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    val p = LocalTheaterPalette.current
    var draft by rememberSaveable(msg.id) { mutableStateOf(msg.text) }
    val trimmed = draft.trim()
    val changed = trimmed.isNotEmpty() && trimmed != msg.text.trim()

    TheaterActionSheet(
        visible = true,
        title = if (msg.role == "user") "编辑此条发言" else "编辑此段剧情",
        subtitle = "修改后将即时生效，后续续写会自动承接修改后的正文",
        onDismiss = onDismiss,
        imeAware = true,
    ) {
        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp, max = 320.dp),
            shape = RoundedCornerShape(16.dp),
            placeholder = { Text("输入修改后的正文…", color = p.muted, fontStyle = FontStyle.Normal) },
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = p.ink,
                unfocusedTextColor = p.ink,
                focusedBorderColor = p.accent,
                unfocusedBorderColor = p.cardBorder,
                focusedContainerColor = p.card,
                unfocusedContainerColor = p.card,
                cursorColor = p.accent,
            ),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GlassPill(
                label = "取消",
                onClick = onDismiss,
                enabled = !busy,
                tone = GlassPillTone.Subtle,
                modifier = Modifier.weight(1f),
            )
            GlassPill(
                label = if (busy) "保存中…" else "保存修改",
                onClick = { onSave(trimmed) },
                enabled = !busy && changed,
                leadingIcon = Icons.Rounded.Check,
                tone = GlassPillTone.Accent,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
internal fun DeleteFromMessageSheet(
    affectedCount: Int,
    busy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val p = LocalTheaterPalette.current
    TheaterActionSheet(
        visible = true,
        title = "从此楼层回溯删除？",
        subtitle = "移除后当前章节将退回至此楼层之前",
        onDismiss = onDismiss,
    ) {
        GroupedInsetSection {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "将移除本条及后续共 $affectedCount 条对话。",
                    color = p.ink,
                    fontSize = 15.sp,
                    fontStyle = FontStyle.Normal,
                )
                Text(
                    text = "已有平行分叉卷与收藏书摘不受影响；若想保留原路线，建议改为「从此分叉平行新卷」。",
                    color = p.inkSecondary,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    fontStyle = FontStyle.Normal,
                )
            }
        }
        TheaterSheetActionGroup(
            actions = listOf(
                TheaterSheetAction(
                    icon = Icons.Rounded.DeleteOutline,
                    label = if (busy) "正在移除…" else "确认移除 $affectedCount 条对话",
                    tone = SheetActionTone.Danger,
                    enabled = !busy,
                    onClick = onConfirm,
                ),
            ),
        )
        GlassPill(
            label = "取消",
            onClick = onDismiss,
            enabled = !busy,
            tone = GlassPillTone.Subtle,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
internal fun ForkFromMessageSheet(
    defaultTitle: String,
    busy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val p = LocalTheaterPalette.current
    var title by rememberSaveable(defaultTitle) { mutableStateOf(defaultTitle) }

    TheaterActionSheet(
        visible = true,
        title = "从此分叉平行新卷",
        subtitle = "原卷剧情完整保留，新卷将从这一幕另起走向",
        onDismiss = onDismiss,
        imeAware = true,
    ) {
        OutlinedTextField(
            value = title,
            onValueChange = { title = it.take(40) },
            enabled = !busy,
            singleLine = true,
            label = { Text("新卷名称", fontStyle = FontStyle.Normal) },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = p.ink,
                unfocusedTextColor = p.ink,
                focusedBorderColor = p.accent,
                unfocusedBorderColor = p.cardBorder,
                focusedContainerColor = p.card,
                unfocusedContainerColor = p.card,
                cursorColor = p.accent,
            ),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GlassPill(
                label = "取消",
                onClick = onDismiss,
                enabled = !busy,
                tone = GlassPillTone.Subtle,
                modifier = Modifier.weight(1f),
            )
            GlassPill(
                label = if (busy) "创建中…" else "创建并进入",
                onClick = { onConfirm(title.trim().ifBlank { defaultTitle }) },
                enabled = !busy,
                leadingIcon = Icons.AutoMirrored.Rounded.CallSplit,
                tone = GlassPillTone.Accent,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
internal fun SwitchOpeningGreetingSheet(
    choices: OpeningGreetingChoices,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
) {
    val p = LocalTheaterPalette.current
    TheaterActionSheet(
        visible = true,
        title = "切换备用开场白",
        subtitle = "共 ${choices.candidates.size} 个开场切入点 · 首轮发言前可自由切换",
        onDismiss = onDismiss,
    ) {
        choices.candidates.forEachIndexed { idx, text ->
            val isActive = text.trim() == choices.activeText.trim()
            GroupedInsetSection {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .pressScale(
                            onClick = { if (!busy && !isActive) onSelect(text) },
                            enabled = !busy && !isActive,
                            pressedScale = 0.985f,
                        )
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "开场白 ${idx + 1}",
                            color = if (isActive) p.accent else p.ink,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontStyle = FontStyle.Normal,
                        )
                        if (isActive) {
                            GlassBadge("当前生效", tint = p.accent, strong = true)
                        } else {
                            Text(
                                text = "点此切换 ›",
                                color = p.accent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                fontStyle = FontStyle.Normal,
                            )
                        }
                    }
                    Text(
                        text = text,
                        color = p.inkSecondary,
                        fontFamily = TheaterFonts.serif,
                        fontSize = 14.sp,
                        lineHeight = 23.sp,
                        fontStyle = FontStyle.Normal,
                        maxLines = 6,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
