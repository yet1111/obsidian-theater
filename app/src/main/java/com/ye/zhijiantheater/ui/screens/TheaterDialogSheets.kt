package com.ye.zhijiantheater.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.model.MemoryPinItem
import com.ye.zhijiantheater.data.model.TheaterMessage
import com.ye.zhijiantheater.data.model.TheaterResponse
import com.ye.zhijiantheater.ui.designsystem.glass.GlassEmptyState
import com.ye.zhijiantheater.ui.designsystem.glass.GlassIconCircleButton
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillSize
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillTone
import com.ye.zhijiantheater.ui.designsystem.glass.GlassSectionHeader
import com.ye.zhijiantheater.ui.designsystem.glass.GlassSheetScaffold
import com.ye.zhijiantheater.ui.designsystem.glass.GlassToggleRow
import com.ye.zhijiantheater.ui.designsystem.glass.SheetActionTone
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterActionSheet
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterGlassDialog
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterSheetAction
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterSheetActionGroup
import com.ye.zhijiantheater.ui.designsystem.glass.glassCardSurface
import com.ye.zhijiantheater.ui.designsystem.glass.theaterOutlinedTextFieldColors
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.theaterOpticalGlass

@Composable
internal fun NewSessionComboDialog(
    theater: TheaterResponse,
    onDismiss: () -> Unit,
    onSaveArchiveAndNew: (archiveOld: Boolean) -> Unit,
    onDirectBlankNew: (archiveOld: Boolean) -> Unit,
) {
    val isAppWithTurns = theater.activeSource == "app" && theater.messages.any { !it.isOoc }
    val isDesktop = theater.activeSource == "desktop"
    var archiveOld by rememberSaveable(theater.activeSessionId) { mutableStateOf(true) }

    TheaterActionSheet(
        visible = true,
        title = if (isAppWithTurns) "存完档再开新局" else "开启空白流式新局",
        subtitle = "承接最新存档与上回末段，零抢跑等你先开口",
        onDismiss = onDismiss,
    ) {
        NewSessionDescriptionCard(
            when {
                isAppWithTurns -> "先发 ((存档)) 落盘本轮最新剧情与记忆，存好后可收纳当前旧章节，再切到空白新局展示上回末段原文，等你先开口。"
                isDesktop -> "当前正在浏览电脑端章节。确认后将直接承接最新存档与末段原文开启一条手机端流式新局（零抢跑，等你先开口）。"
                else -> "将承接最新存档开启一条全新空白流式会话，零抢跑等你先开口。"
            },
        )
        if (isAppWithTurns || isDesktop) {
            GlassToggleRow(
                title = "自动归档收纳当前旧章节",
                subtitle = "收纳后仍可在章节列表点击「显示归档」随时回看",
                checked = archiveOld,
                onCheckedChange = { archiveOld = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .glassCardSurface(shape = RoundedCornerShape(16.dp))
                    .padding(horizontal = 14.dp, vertical = 4.dp),
            )
        }
        TheaterSheetActionGroup(
            actions = buildList {
                if (isAppWithTurns) {
                    add(
                        TheaterSheetAction(
                            icon = Icons.Rounded.Save,
                            label = if (archiveOld) "存完档 · 归档旧局 · 开新局" else "存完档并开新局",
                            tone = SheetActionTone.Accent,
                            onClick = { onSaveArchiveAndNew(archiveOld) },
                        ),
                    )
                }
                add(
                    TheaterSheetAction(
                        icon = Icons.Rounded.AddCircleOutline,
                        label = when {
                            isAppWithTurns -> "已存过档 · 直接开空白新局"
                            archiveOld && isDesktop -> "归档旧窗并开新局"
                            else -> "立即开启空白新局"
                        },
                        tone = if (isAppWithTurns) SheetActionTone.Default else SheetActionTone.Accent,
                        onClick = { onDirectBlankNew(archiveOld) },
                    ),
                )
            },
        )
    }
}

@Composable
internal fun NewSessionDescriptionCard(text: String) {
    Text(
        text = text,
        color = LocalTheaterPalette.current.inkSecondary,
        fontSize = 13.5.sp,
        lineHeight = 20.sp,
        fontStyle = FontStyle.Normal,
        modifier = Modifier.fillMaxWidth().glassCardSurface().padding(14.dp),
    )
}

@Composable
internal fun FreeTextSelectionDialog(
    msg: TheaterMessage,
    onDismiss: () -> Unit,
    onPinAsMemory: (String) -> Unit,
    onCopiedAll: () -> Unit,
) {
    val palette = LocalTheaterPalette.current
    val clipboard = LocalClipboardManager.current

    TheaterGlassDialog(
        title = "自由选字",
        subtitle = "长按拖选任意句子即可精准复制，或一键钉入记忆",
        onDismiss = onDismiss,
        scrollable = false,
        footer = {
            GlassPill("关闭", onDismiss, tone = GlassPillTone.Subtle, size = GlassPillSize.Compact)
            GlassPill(
                label = "钉入记忆",
                onClick = { onPinAsMemory(msg.text.trim().take(180)) },
                tone = GlassPillTone.Neutral,
                size = GlassPillSize.Compact,
            )
            GlassPill(
                label = "复制全文",
                onClick = {
                    clipboard.setText(AnnotatedString(msg.text))
                    onCopiedAll()
                    onDismiss()
                },
                tone = GlassPillTone.Accent,
                size = GlassPillSize.Compact,
            )
        },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 380.dp)
                .theaterOpticalGlass(
                    shape = RoundedCornerShape(14.dp),
                    fill = palette.cardFill,
                    borderColor = palette.cardBorder,
                    topGlint = palette.topGlint,
                )
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
        ) {
            SelectionContainer {
                Text(
                    text = msg.text,
                    color = palette.narration,
                    fontSize = 15.sp,
                    lineHeight = 25.sp,
                    fontStyle = FontStyle.Normal,
                )
            }
        }
    }
}

data class DirectorNotesSheetState(
    val oneShotDirectorNote: String,
    val memoryPins: List<MemoryPinItem>,
    val activeDirectorNoteCount: Int,
)

data class DirectorNotesAction(
    val clearAllDirectorNotes: () -> Unit,
    val updateOneShotDirectorNote: (String) -> Unit,
    val addMemoryPin: (String) -> Unit,
    val toggleMemoryPin: (String) -> Unit,
    val deleteMemoryPin: (String) -> Unit,
)

@Composable
internal fun DirectorNotesSheetContent(
    state: DirectorNotesSheetState,
    actions: DirectorNotesAction,
) {
    val palette = LocalTheaterPalette.current
    var oneShotInput by rememberSaveable { mutableStateOf(state.oneShotDirectorNote) }
    var newPinInput by rememberSaveable { mutableStateOf("") }
    // Sync external clear (e.g., consumed by server or Clear All) without interrupting active IME composition
    LaunchedEffect(state.oneShotDirectorNote) {
        if (state.oneShotDirectorNote.isEmpty() && oneShotInput.isNotEmpty()) {
            oneShotInput = ""
        }
    }

    GlassSheetScaffold(
        title = "临场导演便笺 & 记忆钉",
        modifier = Modifier.imePadding(),
        headerTrailing = {
            if (state.activeDirectorNoteCount > 0 || state.memoryPins.isNotEmpty()) {
                GlassPill(label = "全部清空", onClick = actions.clearAllDirectorNotes, tone = GlassPillTone.Subtle)
            }
        },
    ) {

        Text(
            text = "按当前小说独立保存，发消息时静默附带、绝不弄脏聊天气泡，也不会改动小说工作区。",
            color = palette.muted,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            fontStyle = FontStyle.Normal,
        )

        Spacer(Modifier.height(14.dp))

        // Section 1: One-Shot Director Note (Consumed only after server acknowledges)
        GlassSectionHeader("仅下一轮生效 · 临场节奏指令")
        OutlinedTextField(
            value = oneShotInput,
            onValueChange = {
                oneShotInput = it.take(260)
                actions.updateOneShotDirectorNote(oneShotInput)
            },
            placeholder = { Text("例如：这一段留在车里慢热多写对话，先别跳到目的地…", fontSize = 13.sp, fontStyle = FontStyle.Normal) },
            textStyle = LocalTextStyle.current.copy(fontStyle = FontStyle.Normal),
            maxLines = 3,
            shape = RoundedCornerShape(14.dp),
            colors = theaterOutlinedTextFieldColors(),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (state.oneShotDirectorNote.isNotBlank()) "✓ 已就绪：下一次发送被服务端受理后自动消费" else "留空则不附带单轮指令",
            color = if (state.oneShotDirectorNote.isNotBlank()) palette.ok else palette.muted,
            fontSize = 11.sp,
            fontStyle = FontStyle.Normal,
        )

        Spacer(Modifier.height(16.dp))
        HorizontalDivider(color = palette.hairline, thickness = 0.6.dp)
        Spacer(Modifier.height(14.dp))

        // Section 2: Persistent Per-Novel Memory Pins (up to 10)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            GlassSectionHeader("📌 常驻记忆钉（已启用 ${state.memoryPins.count { it.enabled }} / ${state.memoryPins.size}）")
            Text("最多 10 条", color = palette.muted, fontSize = 11.sp, fontStyle = FontStyle.Normal)
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = newPinInput,
                onValueChange = { newPinInput = it.take(200) },
                placeholder = { Text("添加人物细节、旧伤、约定或穿搭…", fontSize = 13.sp, fontStyle = FontStyle.Normal) },
                textStyle = LocalTextStyle.current.copy(fontStyle = FontStyle.Normal),
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = theaterOutlinedTextFieldColors(),
                modifier = Modifier.weight(1f),
            )
            GlassPill(
                label = "新增", leadingIcon = Icons.Rounded.Add, enabled = newPinInput.isNotBlank(),
                tone = GlassPillTone.Accent,
                onClick = { actions.addMemoryPin(newPinInput); newPinInput = "" },
            )
        }

        Spacer(Modifier.height(12.dp))

        if (state.memoryPins.isEmpty()) {
            GlassEmptyState("暂无常驻记忆钉", "也可长按任意对话气泡一键钉入")
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                state.memoryPins.forEach { pin ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .theaterOpticalGlass(
                                shape = RoundedCornerShape(14.dp),
                                fill = if (pin.enabled) palette.cardFillActive else palette.cardFill,
                                borderColor = if (pin.enabled) palette.cardBorderActive else palette.cardBorder,
                                topGlint = if (pin.enabled) palette.topGlint else Color.Transparent,
                            )
                            .padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            GlassToggleRow(
                                title = pin.text,
                                subtitle = "",
                                checked = pin.enabled,
                                onCheckedChange = { actions.toggleMemoryPin(pin.id) },
                                modifier = Modifier.weight(1f),
                            )
                            GlassIconCircleButton(
                                icon = Icons.Rounded.DeleteOutline, contentDescription = "删除",
                                onClick = { actions.deleteMemoryPin(pin.id) }, size = 32.dp,
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(22.dp))
    }
}
