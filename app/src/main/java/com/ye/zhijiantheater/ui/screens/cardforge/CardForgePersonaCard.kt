package com.ye.zhijiantheater.ui.screens.cardforge

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.cardforge.ForgeCardDraft
import com.ye.zhijiantheater.data.cardforge.ForgeLoreDraft
import com.ye.zhijiantheater.ui.CardForgeLogic
import com.ye.zhijiantheater.ui.designsystem.glass.GlassBadge
import com.ye.zhijiantheater.ui.designsystem.glass.GlassIconTile
import com.ye.zhijiantheater.ui.designsystem.glass.GlassRowDivider
import com.ye.zhijiantheater.ui.designsystem.glass.GlassToggleRow
import com.ye.zhijiantheater.ui.designsystem.glass.glassCardSurface
import com.ye.zhijiantheater.ui.designsystem.glass.pressScale
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

private val PersonaPanelShape: Shape = RoundedCornerShape(18.dp)

@Composable
internal fun ForgePersonaAndLoreCard(
    draft: ForgeCardDraft,
    enabled: Boolean,
    onUpdateDraft: ((ForgeCardDraft) -> ForgeCardDraft) -> Unit,
) {
    val p = LocalTheaterPalette.current
    var expanded by rememberSaveable(draft.draftId) { mutableStateOf(false) }
    val geminiKb = remember(draft.geminiMd) {
        val kb = draft.geminiMd.toByteArray(Charsets.UTF_8).size / 1024.0
        "%.1f KB".format(kb)
    }
    Column(modifier = Modifier.fillMaxWidth().glassCardSurface(shape = PersonaPanelShape).animateContentSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pressScale(onClick = { expanded = !expanded }, pressedScale = 0.985f)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlassIconTile(Icons.AutoMirrored.Rounded.MenuBook, active = expanded)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("人设正文与世界书", color = p.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium, fontStyle = FontStyle.Normal)
                Text(
                    text = "设定 $geminiKb · ${draft.loreEntries.size} 条世界书 · 点击可检视与手改",
                    color = p.muted,
                    fontSize = 11.5.sp,
                    fontStyle = FontStyle.Normal,
                )
            }
            Icon(
                imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = null,
                tint = p.inkSecondary,
                modifier = Modifier.size(20.dp),
            )
        }
        GlassRowDivider()
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (draft.warnings.isEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = p.ok, modifier = Modifier.size(15.dp))
                    Text("存档契约与世界书校验通过，可直接入架开玩", color = p.inkSecondary, fontSize = 12.sp, fontStyle = FontStyle.Normal)
                }
            } else {
                draft.warnings.forEach { warning ->
                    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        Icon(
                            Icons.Rounded.WarningAmber,
                            contentDescription = null,
                            tint = p.warn,
                            modifier = Modifier.padding(top = 2.dp).size(15.dp),
                        )
                        Text(
                            text = "${warning.field} · ${warning.message}",
                            color = p.inkSecondary,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            fontStyle = FontStyle.Normal,
                        )
                    }
                }
            }
        }
        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                GlassRowDivider()
                ForgeTextField(
                    label = "书名",
                    value = draft.bookTitle,
                    onValueChange = { text -> onUpdateDraft { it.copy(bookTitle = text) } },
                    placeholder = "书名",
                    serif = true,
                    enabled = enabled,
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ForgeTextField(
                        label = "角色姓名",
                        value = draft.heroineName,
                        onValueChange = { text -> onUpdateDraft { it.copy(heroineName = text) } },
                        placeholder = "角色姓名",
                        modifier = Modifier.weight(1f),
                        enabled = enabled,
                    )
                    ForgeTextField(
                        label = "我的称呼",
                        value = draft.playerName,
                        onValueChange = { text -> onUpdateDraft { it.copy(playerName = text) } },
                        placeholder = "我",
                        modifier = Modifier.weight(0.75f),
                        enabled = enabled,
                    )
                }
                ForgeTextField(
                    label = "我的人设（玩家身份，入库首轮生效）",
                    value = draft.playerPersona,
                    onValueChange = { text -> onUpdateDraft { it.copy(playerPersona = text) } },
                    placeholder = "留空表示客观留白，开玩后自由塑造自己…",
                    minLines = 2,
                    maxLines = 4,
                    enabled = enabled,
                )
                ForgeTextField(
                    label = "核心人设与叙事法则（GEMINI.md）",
                    value = draft.geminiMd,
                    onValueChange = { text -> onUpdateDraft { it.copy(geminiMd = text) } },
                    placeholder = "核心人设正文…",
                    minLines = 6,
                    maxLines = 14,
                    enabled = enabled,
                )
                if (draft.loreEntries.isNotEmpty()) {
                    Text(
                        text = "世界书条目（${draft.loreEntries.size} 条）",
                        color = p.dialogue,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontStyle = FontStyle.Normal,
                    )
                    draft.loreEntries.forEach { entry ->
                        LoreDraftItemRow(entry = entry, enabled = enabled) { updated ->
                            onUpdateDraft { CardForgeLogic.updateLoreEntry(it, updated) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LoreDraftItemRow(
    entry: ForgeLoreDraft,
    enabled: Boolean,
    onUpdate: (ForgeLoreDraft) -> Unit,
) {
    val p = LocalTheaterPalette.current
    var open by rememberSaveable(entry.id) { mutableStateOf(false) }
    var keywordsText by rememberSaveable(entry.id, entry.keywords.joinToString(",")) {
        mutableStateOf(entry.keywords.joinToString("、"))
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .glassCardSurface(shape = RoundedCornerShape(14.dp), borderWidth = 0.6.dp)
            .animateContentSize()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().pressScale(onClick = { open = !open }, pressedScale = 0.985f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (entry.category.isNotBlank()) GlassBadge(entry.category)
            Text(
                text = entry.title.ifBlank { "未命名条目" },
                color = if (entry.enabled) p.ink else p.muted,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                fontStyle = FontStyle.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = entry.keywords.take(2).joinToString(" / "),
                color = p.muted,
                fontSize = 11.sp,
                fontStyle = FontStyle.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                imageVector = if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = null,
                tint = p.muted,
                modifier = Modifier.size(16.dp),
            )
        }
        AnimatedVisibility(visible = open) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassToggleRow(
                    title = "启用此条目",
                    subtitle = "对话命中触发词时自动注入",
                    checked = entry.enabled,
                    onCheckedChange = { checked ->
                        if (enabled) onUpdate(entry.copy(enabled = checked))
                    },
                )
                ForgeTextField(
                    label = "条目标题",
                    value = entry.title,
                    onValueChange = { onUpdate(entry.copy(title = it)) },
                    placeholder = "标题",
                    enabled = enabled,
                )
                ForgeTextField(
                    label = "触发词（逗号或顿号分隔，建议 2～6 字）",
                    value = keywordsText,
                    onValueChange = { raw ->
                        keywordsText = raw
                        val parsed = CardForgeLogic.parseKeywordsInput(raw)
                        onUpdate(entry.copy(keywords = parsed.ifEmpty { entry.keywords }))
                    },
                    placeholder = "如：旧饭盒、除霜、夜班",
                    enabled = enabled,
                )
                ForgeTextField(
                    label = "触发内容",
                    value = entry.content,
                    onValueChange = { onUpdate(entry.copy(content = it)) },
                    placeholder = "触发时注入的背景事实或防线规则…",
                    minLines = 3,
                    maxLines = 8,
                    enabled = enabled,
                )
            }
        }
    }
}
