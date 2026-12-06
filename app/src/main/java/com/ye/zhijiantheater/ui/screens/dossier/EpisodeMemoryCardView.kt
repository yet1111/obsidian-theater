package com.ye.zhijiantheater.ui.screens.dossier

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.local.EpisodeStatus
import com.ye.zhijiantheater.data.vault.EpisodeCardFormLogic
import com.ye.zhijiantheater.data.vault.EpisodeMemoryCardItem
import com.ye.zhijiantheater.ui.designsystem.glass.GlassBadge
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillSize
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillTone
import com.ye.zhijiantheater.ui.designsystem.glass.glassCardSurface
import com.ye.zhijiantheater.ui.designsystem.glass.pressScale
import com.ye.zhijiantheater.ui.designsystem.glass.theaterOutlinedTextFieldColors
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.TheaterFonts

internal data class EpisodeCardActions(
    val onEdit: (EpisodeMemoryCardItem) -> Unit,
    val onDelete: (EpisodeMemoryCardItem) -> Unit,
    val onRetry: (EpisodeMemoryCardItem) -> Unit,
    val onAddKeywords: (EpisodeMemoryCardItem, String, () -> Unit) -> Unit,
    val onLoadEvidence: suspend (EpisodeMemoryCardItem) -> Map<String, List<String>>,
)

@Composable
internal fun EpisodeMemoryCard(
    card: EpisodeMemoryCardItem,
    busy: Boolean,
    anyBusy: Boolean,
    actions: EpisodeCardActions,
) {
    val p = LocalTheaterPalette.current
    val payload = card.payload
    var addingKeyword by remember(card.cardId, card.revision) { mutableStateOf(false) }
    var keywordInput by remember(card.cardId, card.revision) { mutableStateOf("") }
    var showEvidence by remember(card.cardId, card.revision) { mutableStateOf(false) }
    var verifiedCount by remember(card.cardId, card.revision) { mutableStateOf<Int?>(null) }
    val (badgeLabel, badgeTint, badgeStrong) = statusBadge(card, p.accent, p.ok, p.warn, p.danger, p.muted)

    LaunchedEffect(showEvidence, card.cardId, card.revision) {
        if (showEvidence && verifiedCount == null && card.canEdit) {
            verifiedCount = actions.onLoadEvidence(card).values.sumOf { it.size }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .glassCardSurface(shape = RoundedCornerShape(16.dp), active = card.canEdit && card.humanEdited, glintInset = 14.dp)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = payload?.title?.ifBlank { card.turnRangeLabel } ?: card.turnRangeLabel,
                color = p.ink,
                fontSize = 15.sp,
                fontFamily = TheaterFonts.serif,
                fontWeight = FontWeight.SemiBold,
                fontStyle = FontStyle.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            GlassBadge(badgeLabel, tint = badgeTint, strong = badgeStrong)
        }

        val meta = listOfNotNull(card.turnRangeLabel, payload?.time, payload?.place).joinToString(" · ")
        Text(text = meta, color = p.muted, fontSize = 11.5.sp, fontStyle = FontStyle.Normal)

        if (payload != null) {
            Text(
                text = payload.summary,
                color = if (card.isStaleHumanCard) p.muted else p.inkSecondary,
                fontSize = 13.5.sp,
                lineHeight = 20.sp,
                fontStyle = FontStyle.Normal,
            )
            if (payload.openThreads.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    payload.openThreads.forEach { thread ->
                        Text(
                            text = "✦ $thread",
                            color = p.dialogue,
                            fontSize = 12.sp,
                            lineHeight = 17.5.sp,
                            fontStyle = FontStyle.Normal,
                        )
                    }
                }
            }
            EpisodeKeywordStrip(
                keywords = payload.keywords,
                canAdd = card.canEdit && payload.keywords.size < EpisodeCardFormLogic.MAX_KEYWORD_COUNT && !anyBusy,
                adding = addingKeyword,
                onToggleAdd = { addingKeyword = !addingKeyword },
            )
            if (addingKeyword && card.canEdit) {
                EpisodeQuickKeywordBar(
                    input = keywordInput,
                    busy = busy,
                    onChange = { keywordInput = it },
                    onCancel = {
                        addingKeyword = false
                        keywordInput = ""
                    },
                    onSubmit = {
                        actions.onAddKeywords(card, keywordInput) {
                            addingKeyword = false
                            keywordInput = ""
                        }
                    },
                )
            }
            if (payload.evidence.isNotEmpty()) {
                EpisodeEvidenceDrawer(
                    expanded = showEvidence,
                    evidenceCount = payload.evidence.size,
                    verifiedCount = verifiedCount,
                    quotes = payload.evidence.map { "片段 #${it.floor} · 「${it.quote}」" },
                    onToggle = { showEvidence = !showEvidence },
                )
            }
        } else {
            EpisodeStatusBodyHint(card.status)
        }

        if (card.isStaleHumanCard) {
            Text(
                text = "原楼层正文已修订，此条手改记忆已自动停用（保留仅供查阅）。",
                color = p.warn,
                fontSize = 11.5.sp,
                fontStyle = FontStyle.Normal,
            )
        }

        EpisodeCardFooter(card = card, busy = busy, anyBusy = anyBusy, actions = actions)
    }
}

@Composable
private fun EpisodeStatusBodyHint(status: EpisodeStatus) {
    val p = LocalTheaterPalette.current
    val hint = when (status) {
        EpisodeStatus.FAILED -> "这段剧情的后台整理上次未能完成，可点击下方按钮重新整理。"
        EpisodeStatus.DISPATCHED, EpisodeStatus.CLAIMED, EpisodeStatus.PENDING ->
            "正在后台整理这段剧情的幕间记忆，若长时间未完成可手动重试。"
        else -> "暂无可展示摘要。"
    }
    Text(text = hint, color = p.muted, fontSize = 12.5.sp, lineHeight = 18.sp, fontStyle = FontStyle.Normal)
}

@Composable
private fun EpisodeCardFooter(
    card: EpisodeMemoryCardItem,
    busy: Boolean,
    anyBusy: Boolean,
    actions: EpisodeCardActions,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (card.canEdit) {
            GlassPill(
                label = "编辑",
                onClick = { actions.onEdit(card) },
                enabled = !anyBusy,
                size = GlassPillSize.Compact,
                leadingIcon = Icons.Rounded.Edit,
            )
        }
        if (card.canRetry) {
            GlassPill(
                label = if (busy) "整理中…" else "重试整理",
                onClick = { actions.onRetry(card) },
                enabled = !anyBusy,
                tone = GlassPillTone.Accent,
                size = GlassPillSize.Compact,
                leadingIcon = Icons.Rounded.Refresh,
            )
        }
        Spacer(Modifier.weight(1f))
        GlassPill(
            label = "删除",
            onClick = { actions.onDelete(card) },
            enabled = !anyBusy,
            tone = GlassPillTone.Danger,
            size = GlassPillSize.Compact,
            leadingIcon = Icons.Rounded.DeleteOutline,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EpisodeKeywordStrip(
    keywords: List<String>,
    canAdd: Boolean,
    adding: Boolean,
    onToggleAdd: () -> Unit,
) {
    val p = LocalTheaterPalette.current
    if (keywords.isEmpty() && !canAdd) return
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        keywords.forEach { term -> GlassBadge(term, tint = p.inkSecondary) }
        if (canAdd) {
            GlassPill(
                label = if (adding) "收起" else "补词",
                onClick = onToggleAdd,
                tone = if (adding) GlassPillTone.Subtle else GlassPillTone.Neutral,
                size = GlassPillSize.Compact,
                leadingIcon = if (adding) null else Icons.Rounded.Add,
            )
        }
    }
}

@Composable
private fun EpisodeQuickKeywordBar(
    input: String,
    busy: Boolean,
    onChange: (String) -> Unit,
    onCancel: () -> Unit,
    onSubmit: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = input,
            onValueChange = onChange,
            placeholder = { Text("输入人名、别名或物件，逗号分隔", fontSize = 12.sp, fontStyle = FontStyle.Normal) },
            singleLine = true,
            colors = theaterOutlinedTextFieldColors(),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            GlassPill("取消", onCancel, enabled = !busy, tone = GlassPillTone.Subtle, size = GlassPillSize.Compact)
            Spacer(Modifier.width(8.dp))
            GlassPill(
                label = if (busy) "保存中…" else "添加关键词",
                onClick = onSubmit,
                enabled = !busy && input.isNotBlank(),
                tone = GlassPillTone.Accent,
                size = GlassPillSize.Compact,
            )
        }
    }
}

@Composable
private fun EpisodeEvidenceDrawer(
    expanded: Boolean,
    evidenceCount: Int,
    verifiedCount: Int?,
    quotes: List<String>,
    onToggle: () -> Unit,
) {
    val p = LocalTheaterPalette.current
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier
                .pressScale(onClick = onToggle, pressedScale = 0.98f)
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val verifiedNote = verifiedCount?.let { " · 已核对 $it 条" }.orEmpty()
            Text(
                text = "原文依据（$evidenceCount 条$verifiedNote）",
                color = p.muted,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                fontStyle = FontStyle.Normal,
            )
            Spacer(Modifier.width(4.dp))
            Icon(
                imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = null,
                tint = p.muted,
                modifier = Modifier.size(16.dp),
            )
        }
        if (expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(p.cardFill.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 11.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                quotes.forEach { line ->
                    Text(
                        text = line,
                        color = p.muted,
                        fontSize = 11.5.sp,
                        lineHeight = 16.5.sp,
                        fontStyle = FontStyle.Normal,
                    )
                }
            }
        }
    }
}

private fun statusBadge(
    card: EpisodeMemoryCardItem,
    accent: Color,
    ok: Color,
    warn: Color,
    danger: Color,
    muted: Color,
): Triple<String, Color, Boolean> = when {
    card.isStaleHumanCard -> Triple("来源已变化 · 停用", warn, false)
    card.status == EpisodeStatus.FAILED -> Triple("整理未完成", danger, false)
    card.status == EpisodeStatus.DISPATCHED || card.status == EpisodeStatus.CLAIMED ||
        card.status == EpisodeStatus.PENDING -> Triple("正在整理", accent, false)
    !card.onActiveBranch -> Triple("其他分支", muted, false)
    card.humanEdited -> Triple("已手改", accent, true)
    else -> Triple("已归档", ok, false)
}
