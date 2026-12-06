package com.ye.zhijiantheater.ui.screens.sheets

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Unarchive
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.model.TheaterResponse
import com.ye.zhijiantheater.data.model.UnifiedSession
import com.ye.zhijiantheater.ui.designsystem.glass.*
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.theaterOpticalGlass

data class SessionsSheetState(
    val theater: TheaterResponse?,
    val exportingManuscript: Boolean,
)

data class SessionsSheetAction(
    val openNewSessionDialog: () -> Unit,
    val exportCurrentSessionManuscript: (String, Boolean) -> Unit,
    val switchSession: (UnifiedSession) -> Unit,
    val toggleArchiveSession: (UnifiedSession) -> Unit,
    val renameSession: (UnifiedSession, String) -> Unit,
)

@Composable
internal fun SessionsSheetContent(state: SessionsSheetState, actions: SessionsSheetAction) {
    val theater = state.theater ?: return
    var renameTarget by remember { mutableStateOf<UnifiedSession?>(null) }
    var renameInput by remember { mutableStateOf("") }
    var showArchived by remember { mutableStateOf(false) }

    val filtered = remember(theater.sessions, showArchived) {
        theater.sessions.filter { showArchived || !it.archived }
    }

    GlassSheetScaffold(
        title = "章节与多窗切换", scrollable = false, modifier = Modifier.heightIn(max = 580.dp),
        headerTrailing = {
            GlassPill(label = if (showArchived) "隐藏归档" else "显示归档",
                selected = showArchived, onClick = { showArchived = !showArchived })
        },
    ) {

        SessionCreationAndExport(state, actions)

        Spacer(Modifier.height(12.dp))

        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 20.dp),
            modifier = Modifier.fillMaxWidth().heightIn(max = 350.dp),
        ) {
            items(filtered, key = { "${it.source}_${it.id}" }) { s ->
                val isCurrent = s.id == theater.activeSessionId
                SessionRow(s, isCurrent, actions) {
                    renameTarget = s
                    renameInput = s.title
                }
            }
        }
    }

    renameTarget?.let { target ->
        TheaterGlassDialog(
            title = "修改章节名称",
            onDismiss = { renameTarget = null },
            imeAware = true,
            footer = {
                GlassPill("取消", { renameTarget = null }, tone = GlassPillTone.Subtle)
                GlassPill(
                    label = "确定保存",
                    onClick = {
                        actions.renameSession(target, renameInput)
                        renameTarget = null
                    },
                    tone = GlassPillTone.Accent,
                )
            },
        ) {
            OutlinedTextField(
                value = renameInput,
                onValueChange = { renameInput = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = theaterOutlinedTextFieldColors(),
            )
        }
    }
}

@Composable
private fun SessionRow(s: UnifiedSession, isCurrent: Boolean, actions: SessionsSheetAction, onRename: () -> Unit) {
    val palette = LocalTheaterPalette.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(onClick = { actions.switchSession(s) })
            .theaterOpticalGlass(
                shape = RoundedCornerShape(16.dp),
                fill = if (isCurrent) palette.cardFillActive else palette.cardFill,
                borderColor = if (isCurrent) palette.cardBorderActive else palette.cardBorder,
                topGlint = if (isCurrent) palette.topGlint else Color.Transparent,
            )
            .padding(horizontal = 14.dp, vertical = 11.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        shape = CircleShape,
                        color = when (s.source) {
                            "local" -> palette.cardFillActive
                            "app" -> palette.ok.copy(alpha = 0.165f)
                            else -> palette.cardFill
                        },
                    ) {
                        Text(
                            text = when (s.source) {
                                "local" -> "本机独立"
                                "app" -> "App 流式"
                                else -> "电脑端"
                            },
                            color = if (s.source == "app" || s.source == "local") palette.ok else palette.inkSecondary,
                            fontSize = 10.sp,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = s.title.ifBlank { s.id.take(10) },
                        color = if (isCurrent) palette.dialogue else palette.ink,
                        fontSize = 14.sp,
                        fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    text = buildString {
                        append("${s.turns} 轮")
                        if (s.archived) append(" · 已归档")
                        if (s.isGenerating) append(" · 正在生成")
                    },
                    color = palette.muted,
                    fontSize = 11.5.sp,
                )
            }

            IconButton(
                onClick = onRename,
                modifier = Modifier.size(34.dp),
            ) {
                Icon(Icons.Rounded.Edit, contentDescription = "改名", tint = palette.inkSecondary, modifier = Modifier.size(18.dp))
            }
            IconButton(
                onClick = { actions.toggleArchiveSession(s) },
                modifier = Modifier.size(34.dp),
            ) {
                Icon(
                    if (s.archived) Icons.Rounded.Unarchive else Icons.Rounded.Archive,
                    contentDescription = if (s.archived) "取消归档" else "归档",
                    tint = palette.inkSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun SessionCreationAndExport(state: SessionsSheetState, actions: SessionsSheetAction) {
    val palette = LocalTheaterPalette.current
    GlassPill(
        label = "存完档再开新局 / 开启空白新局",
        onClick = actions.openNewSessionDialog,
        modifier = Modifier.fillMaxWidth(),
        tone = GlassPillTone.Accent,
        size = GlassPillSize.Prominent,
        leadingIcon = Icons.Rounded.Add,
    )

    Spacer(Modifier.height(10.dp))
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .theaterOpticalGlass(
                shape = RoundedCornerShape(14.dp),
                fill = palette.cardFill,
                borderColor = palette.cardBorder,
                topGlint = palette.topGlint,
            )
            .padding(horizontal = 12.dp, vertical = 9.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Description, contentDescription = null, tint = palette.dialogue, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("私人手抄本导出", color = palette.ink, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                Text("自动滤除 (( )) 指令，保留正文与 ★ 高光", color = palette.muted, fontSize = 10.5.sp)
            }
            Surface(
                shape = CircleShape,
                color = palette.cardFillActive,
                border = BorderStroke(0.7.dp, palette.cardBorderActive),
                modifier = Modifier
                    .pressScale(enabled = !state.exportingManuscript, onClick = {
                        actions.exportCurrentSessionManuscript("md", false)
                    }),
            ) {
                Text(
                    text = if (state.exportingManuscript) "导出中…" else "存 MD",
                    color = palette.dialogue,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
            Spacer(Modifier.width(6.dp))
            Surface(
                shape = CircleShape,
                color = palette.cardFill,
                border = BorderStroke(0.7.dp, palette.hairline),
                modifier = Modifier
                    .pressScale(enabled = !state.exportingManuscript, onClick = {
                        actions.exportCurrentSessionManuscript("txt", true)
                    }),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Share, contentDescription = null, tint = palette.inkSecondary, modifier = Modifier.size(12.dp))
                    Spacer(Modifier.width(3.dp))
                    Text("分享", color = palette.inkSecondary, fontSize = 11.sp)
                }
            }
        }
    }
}
