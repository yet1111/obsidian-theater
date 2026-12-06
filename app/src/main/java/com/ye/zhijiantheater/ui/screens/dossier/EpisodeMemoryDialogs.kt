package com.ye.zhijiantheater.ui.screens.dossier

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.vault.EpisodeCardFormLogic
import com.ye.zhijiantheater.data.vault.EpisodeContent
import com.ye.zhijiantheater.data.vault.EpisodeEditDraft
import com.ye.zhijiantheater.data.vault.EpisodeFormCheck
import com.ye.zhijiantheater.data.vault.EpisodeMemoryCardItem
import com.ye.zhijiantheater.data.vault.EpisodePayload
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillTone
import com.ye.zhijiantheater.ui.designsystem.glass.SheetActionTone
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterConfirmDialog
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterGlassDialog
import com.ye.zhijiantheater.ui.designsystem.glass.theaterOutlinedTextFieldColors
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

@Composable
internal fun EpisodeMemoryEditDialog(
    card: EpisodeMemoryCardItem,
    saving: Boolean,
    onDismiss: () -> Unit,
    onSave: (EpisodePayload) -> Unit,
) {
    val payload = card.payload ?: return
    val p = LocalTheaterPalette.current
    val key = "${card.cardId}:${card.revision}"
    var title by rememberSaveable(key) { mutableStateOf(payload.title) }
    var time by rememberSaveable(key) { mutableStateOf(payload.time.orEmpty()) }
    var place by rememberSaveable(key) { mutableStateOf(payload.place.orEmpty()) }
    var summary by rememberSaveable(key) { mutableStateOf(payload.summary) }
    var keywordsRaw by rememberSaveable(key) { mutableStateOf(payload.keywords.joinToString("，")) }
    var threadsRaw by rememberSaveable(key) { mutableStateOf(payload.openThreads.joinToString("\n")) }

    val draft = EpisodeEditDraft(title, time, place, summary, keywordsRaw, threadsRaw)
    val check = remember(draft, payload.evidence) {
        EpisodeCardFormLogic.buildPayload(draft, payload.evidence)
    }
    val summaryCount = EpisodeCardFormLogic.codePoints(summary.trim())
    val keywordCount = remember(keywordsRaw) { EpisodeContent.splitKeywords(keywordsRaw).size }
    val threadCount = remember(threadsRaw) { threadsRaw.lines().map { it.trim() }.filter { it.isNotEmpty() }.distinct().size }
    val fieldColors = theaterOutlinedTextFieldColors()
    val fieldShape = RoundedCornerShape(14.dp)

    TheaterGlassDialog(
        title = "编辑幕间记忆",
        subtitle = "${card.turnRangeLabel} · 保存后下一轮对话自动按修订版续写",
        onDismiss = { if (!saving) onDismiss() },
        imeAware = true,
        footer = {
            GlassPill("取消", onDismiss, enabled = !saving, tone = GlassPillTone.Subtle)
            GlassPill(
                label = if (saving) "保存中…" else "保存修改",
                onClick = { if (check is EpisodeFormCheck.Valid) onSave(check.payload) },
                enabled = !saving && check is EpisodeFormCheck.Valid,
                tone = GlassPillTone.Accent,
            )
        },
    ) {
        OutlinedTextField(
            value = title,
            onValueChange = { title = it },
            label = {
                val count = EpisodeCardFormLogic.codePoints(title.trim())
                Text("幕间标题（$count/${EpisodeCardFormLogic.MAX_TITLE}）", fontStyle = FontStyle.Normal)
            },
            singleLine = true,
            colors = fieldColors,
            shape = fieldShape,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = time,
                onValueChange = { time = it },
                label = { Text("时间（选填）", fontStyle = FontStyle.Normal) },
                placeholder = { Text("如：深秋雨夜", fontStyle = FontStyle.Normal) },
                singleLine = true,
                colors = fieldColors,
                shape = fieldShape,
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = place,
                onValueChange = { place = it },
                label = { Text("地点（选填）", fontStyle = FontStyle.Normal) },
                placeholder = { Text("如：旧码头", fontStyle = FontStyle.Normal) },
                singleLine = true,
                colors = fieldColors,
                shape = fieldShape,
                modifier = Modifier.weight(1f),
            )
        }
        OutlinedTextField(
            value = summary,
            onValueChange = { summary = it },
            label = {
                Text(
                    text = "幕间摘要（$summaryCount/${EpisodeCardFormLogic.MAX_SUMMARY}）",
                    color = if (summaryCount > EpisodeCardFormLogic.MAX_SUMMARY) p.danger else p.inkSecondary,
                    fontStyle = FontStyle.Normal,
                )
            },
            minLines = 3,
            maxLines = 6,
            colors = fieldColors,
            shape = fieldShape,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = keywordsRaw,
            onValueChange = { keywordsRaw = it },
            label = { Text("召回关键词（$keywordCount/${EpisodeCardFormLogic.MAX_KEYWORD_COUNT}）", fontStyle = FontStyle.Normal) },
            placeholder = { Text("人名、别名、地点、物件，用逗号或顿号分隔", fontStyle = FontStyle.Normal) },
            singleLine = true,
            colors = fieldColors,
            shape = fieldShape,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = threadsRaw,
            onValueChange = { threadsRaw = it },
            label = { Text("未竟伏笔（每行一条，$threadCount/${EpisodeCardFormLogic.MAX_THREAD_COUNT}）", fontStyle = FontStyle.Normal) },
            placeholder = { Text("选填，记录尚未兑现的约定、秘密或线索", fontStyle = FontStyle.Normal) },
            minLines = 2,
            maxLines = 4,
            colors = fieldColors,
            shape = fieldShape,
            modifier = Modifier.fillMaxWidth(),
        )
        if (check is EpisodeFormCheck.Invalid) {
            Text(text = check.reason, color = p.warn, fontSize = 11.5.sp, fontStyle = FontStyle.Normal)
        }
    }
}

@Composable
internal fun EpisodeMemoryDeleteDialog(
    card: EpisodeMemoryCardItem,
    deleting: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val label = card.payload?.title?.takeIf { it.isNotBlank() } ?: card.turnRangeLabel
    TheaterConfirmDialog(
        title = "删除这条幕间记忆？",
        message = "确认删除「$label」吗？删除后将从后续对话中彻底撤回，系统也不会再为这段剧情自动重新生成。",
        confirmLabel = if (deleting) "删除中…" else "确认删除",
        onConfirm = { if (!deleting) onConfirm() },
        onDismiss = { if (!deleting) onDismiss() },
        tone = SheetActionTone.Danger,
    )
}
