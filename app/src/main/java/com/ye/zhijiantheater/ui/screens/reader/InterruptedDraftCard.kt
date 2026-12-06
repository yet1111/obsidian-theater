package com.ye.zhijiantheater.ui.screens.reader

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import com.ye.zhijiantheater.data.local.VaultTurnDraftEntity
import com.ye.zhijiantheater.ui.DraftAction
import com.ye.zhijiantheater.ui.designsystem.glass.*

@Composable
internal fun InterruptedDraftCard(row: VaultTurnDraftEntity, dispatch: (TheaterAction) -> Unit) {
    val count = row.partialText.codePointCount(0, row.partialText.length)
    val hasPartial = row.partialText.isNotBlank()
    val title = when {
        !hasPartial -> "本轮生成失败"
        row.status == "CONFLICT" -> "原分支已切换 · 已保留 $count 字"
        else -> "生成已中断 · 已保留 $count 字"
    }
    val preview = row.partialText.take(180) + if (row.partialText.length > 180) "…" else ""
    val detail = listOf(preview, row.errorReason.ifBlank { if (hasPartial) "直连生成中断" else "上次生成未返回内容，可重试或忽略" })
        .filter { it.isNotBlank() }
        .joinToString("\n")
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GlassInfoCard(title, detail)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (hasPartial) {
                GlassPill("接着写", { dispatch(TheaterAction.RecoverDraft(DraftAction.CONTINUE, row)) }, tone = GlassPillTone.Accent)
                GlassPill("重试本轮", { dispatch(TheaterAction.RecoverDraft(DraftAction.RETRY, row)) })
            } else {
                GlassPill("重试本轮", { dispatch(TheaterAction.RecoverDraft(DraftAction.RETRY, row)) }, tone = GlassPillTone.Accent)
            }
            GlassPill("忽略", { dispatch(TheaterAction.RecoverDraft(DraftAction.DISMISS, row)) })
        }
    }
}
