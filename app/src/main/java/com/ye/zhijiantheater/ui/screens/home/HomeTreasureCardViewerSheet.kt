package com.ye.zhijiantheater.ui.screens.home

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import com.ye.zhijiantheater.ui.theme.TheaterFonts
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.cardimport.CardPostHistoryLogic
import com.ye.zhijiantheater.data.cardimport.CharacterCardExporter
import com.ye.zhijiantheater.data.vault.HomeTreasuryRepository
import com.ye.zhijiantheater.data.vault.SavedBookCardDetail
import com.ye.zhijiantheater.data.vault.SavedCardLoreItem
import com.ye.zhijiantheater.ui.components.LocalDisguiseActive
import com.ye.zhijiantheater.ui.designsystem.glass.GlassBadge
import com.ye.zhijiantheater.ui.designsystem.glass.GlassEmptyState
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillSize
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillTone
import com.ye.zhijiantheater.ui.designsystem.glass.GlassSectionHeader
import com.ye.zhijiantheater.ui.designsystem.glass.GroupedInsetSection
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterActionSheet
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterGlassDialog
import com.ye.zhijiantheater.ui.designsystem.glass.glassCardSurface
import com.ye.zhijiantheater.ui.designsystem.glass.pressScale
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HomeTreasureCardViewerSheet(
    detail: SavedBookCardDetail?,
    onRequestRename: () -> Unit,
    onToast: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    if (detail == null) return
    val disguised = LocalDisguiseActive.current
    LaunchedEffect(disguised) {
        if (disguised) onDismiss()
    }
    if (disguised) return
    val p = LocalTheaterPalette.current
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var exporting by remember(detail.projectId) { mutableStateOf(false) }
    val (mainSetting, postHistory) = remember(detail.geminiMd) { CardPostHistoryLogic.split(detail.geminiMd) }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        exporting = true
        scope.launch {
            try {
                val payload = CharacterCardExporter.buildV2CardJson(detail)
                withContext(Dispatchers.IO) {
                    val out = context.contentResolver.openOutputStream(uri)
                        ?: throw IllegalStateException("无法打开导出目标文件")
                    out.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                }
                onToast("已导出标准角色卡 JSON（兼容 SillyTavern）")
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                onToast(err.message?.takeIf { it.isNotBlank() } ?: "导出角色卡失败")
            } finally {
                exporting = false
            }
        }
    }

    TheaterActionSheet(
        visible = true,
        title = "《${detail.title}》人设卡",
        subtitle = buildString {
            append(detail.sourceLabel)
            if (detail.heroineName.isNotBlank()) append(" · 主角：${detail.heroineName}")
            if (detail.playerName.isNotBlank()) append(" · 我的称呼：${detail.playerName}")
        },
        onDismiss = onDismiss,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (detail.canRename) {
                    GlassPill(
                        label = "修改书名",
                        onClick = onRequestRename,
                        leadingIcon = Icons.Rounded.Edit,
                        size = GlassPillSize.Compact,
                        tone = GlassPillTone.Accent,
                    )
                }
                GlassPill(
                    label = if (exporting) "导出中…" else "导出角色卡",
                    onClick = {
                        runCatching { exportLauncher.launch(CharacterCardExporter.suggestedFilename(detail.title)) }
                            .onFailure { onToast("无法打开文件保存器") }
                    },
                    enabled = !exporting,
                    leadingIcon = Icons.Rounded.IosShare,
                    size = GlassPillSize.Compact,
                    tone = GlassPillTone.Subtle,
                )
                if (detail.geminiMd.isNotBlank()) {
                    GlassPill(
                        label = "复制设定全文",
                        onClick = {
                            clipboard.setText(AnnotatedString(detail.geminiMd))
                            onToast("已复制人设卡设定全文")
                        },
                        leadingIcon = Icons.Rounded.ContentCopy,
                        size = GlassPillSize.Compact,
                        tone = GlassPillTone.Subtle,
                    )
                }
            }
            if (detail.tags.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    detail.tags.forEach { tag -> GlassBadge(tag) }
                }
            }
            GlassSectionHeader("核心人设设定")
            if (mainSetting.isBlank()) {
                GlassEmptyState("暂无设定正文", "这本书还没有写入角色设定文档。")
            } else {
                SelectionContainer {
                    GroupedInsetSection {
                        Text(
                            text = mainSetting,
                            color = p.ink,
                            fontSize = 13.5.sp,
                            lineHeight = 22.sp,
                            fontStyle = FontStyle.Normal,
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                        )
                    }
                }
            }
            if (postHistory.isNotBlank()) {
                GlassSectionHeader("贴底写作约束")
                SelectionContainer {
                    GroupedInsetSection {
                        Text(
                            text = postHistory,
                            color = p.inkSecondary,
                            fontSize = 13.sp,
                            lineHeight = 21.sp,
                            fontStyle = FontStyle.Normal,
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                        )
                    }
                }
            }
            if (detail.loreEntries.isNotEmpty()) {
                GlassSectionHeader("世界书条目（${detail.loreEntries.size} 条）")
                detail.loreEntries.forEachIndexed { idx, entry ->
                    CardViewerLoreRow(key = "${detail.projectId}:$idx", item = entry)
                }
            }
            val greetings = remember(detail.openingGreeting, detail.alternateGreetings) {
                buildList {
                    if (detail.openingGreeting.isNotBlank()) add("当前开场白" to detail.openingGreeting)
                    detail.alternateGreetings.forEachIndexed { idx, alt ->
                        if (alt != detail.openingGreeting) add("备选开场白 ${idx + 1}" to alt)
                    }
                }
            }
            if (greetings.isNotEmpty()) {
                GlassSectionHeader("开场白")
                greetings.forEach { (label, text) ->
                    GroupedInsetSection {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(15.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            GlassBadge(label, strong = label == "当前开场白")
                            SelectionContainer {
                                Text(
                                    text = text,
                                    color = p.inkSecondary,
                                    fontFamily = TheaterFonts.serif,
                                    fontSize = 13.5.sp,
                                    lineHeight = 22.sp,
                                    fontStyle = FontStyle.Normal,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CardViewerLoreRow(key: String, item: SavedCardLoreItem) {
    val p = LocalTheaterPalette.current
    var expanded by rememberSaveable(key) { mutableStateOf(false) }
    Column(
        modifier = Modifier.fillMaxWidth()
            .glassCardSurface(shape = RoundedCornerShape(14.dp), active = expanded, glintInset = 12.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pressScale(onClick = { expanded = !expanded }, pressedScale = 0.985f)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = item.title,
                    color = p.ink,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontStyle = FontStyle.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.keywords.isNotEmpty()) {
                    Text(
                        text = "触发词：${item.keywords.joinToString("、")}",
                        color = p.muted,
                        fontSize = 11.5.sp,
                        fontStyle = FontStyle.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (item.category.isNotBlank()) GlassBadge(item.category)
            Icon(
                imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = if (expanded) "收起" else "展开",
                tint = p.muted,
                modifier = Modifier.size(18.dp),
            )
        }
        if (expanded && item.content.isNotBlank()) {
            SelectionContainer {
                Text(
                    text = item.content,
                    color = p.inkSecondary,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    fontStyle = FontStyle.Normal,
                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                )
            }
        }
    }
}

@Composable
internal fun HomeBookRenameDialog(
    initialTitle: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalTheaterPalette.current
    var draft by remember(initialTitle) { mutableStateOf(initialTitle) }
    val clean = draft.replace(Regex("[\\r\\n\\t]+"), " ").trim()
    val tooLong = clean.length > HomeTreasuryRepository.MAX_BOOK_TITLE_LENGTH
    val valid = clean.isNotEmpty() && !tooLong
    TheaterGlassDialog(
        title = "修改书名",
        subtitle = "最多 ${HomeTreasuryRepository.MAX_BOOK_TITLE_LENGTH} 字，书架、阅读顶栏与珍藏相册会同步更新",
        onDismiss = onDismiss,
        imeAware = true,
        footer = {
            GlassPill("取消", onDismiss, tone = GlassPillTone.Subtle, size = GlassPillSize.Compact)
            GlassPill(
                label = "保存书名",
                onClick = { onConfirm(clean) },
                enabled = valid,
                tone = GlassPillTone.Accent,
                size = GlassPillSize.Compact,
            )
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                label = { Text("书名", fontStyle = FontStyle.Normal) },
                singleLine = true,
                isError = tooLong,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = p.accent,
                    unfocusedBorderColor = p.hairline,
                    focusedTextColor = p.ink,
                    unfocusedTextColor = p.ink,
                    focusedLabelColor = p.dialogue,
                    unfocusedLabelColor = p.muted,
                ),
            )
            if (tooLong) {
                Text(
                    text = "已超出 ${HomeTreasuryRepository.MAX_BOOK_TITLE_LENGTH} 字上限",
                    color = p.danger,
                    fontSize = 11.5.sp,
                    fontStyle = FontStyle.Normal,
                )
            }
        }
    }
}
