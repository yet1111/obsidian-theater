package com.ye.zhijiantheater.ui.screens.treasury

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import com.ye.zhijiantheater.ui.title
import com.ye.zhijiantheater.ui.TreasuryTab
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp
import com.ye.zhijiantheater.data.model.HighlightItem
import com.ye.zhijiantheater.data.model.VolumeColophonCard
import com.ye.zhijiantheater.ui.designsystem.glass.*
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

@Composable
internal fun TreasurySheetContent(state: TreasurySheetState, actions: TreasuryAction) {
    val theater = state.theater ?: return
    var tab by remember(state.sheet.initialTab) { mutableStateOf(state.sheet.initialTab) }
    var postcardTarget by remember { mutableStateOf<HighlightItem?>(null) }
    var colophonPendingDelete by remember { mutableStateOf<VolumeColophonCard?>(null) }

    GlassSheetScaffold(
        title = "珍藏室", subtitle = theater.project.title.ifBlank { theater.project.name },
        scrollable = false, modifier = Modifier.heightIn(min = 380.dp, max = 640.dp),
        headerTrailing = {
            if (state.renderingKeepsake) {
                KeepsakeSpinner()
                GlassBadge("渲染中…")
            }
        },
    ) {

        Spacer(Modifier.height(12.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TreasuryTab.entries.forEach { page ->
                val count = when (page) {
                    TreasuryTab.HIGHLIGHTS -> theater.highlights.size
                    TreasuryTab.SCENES -> theater.scenes.size + theater.gallery.size
                    TreasuryTab.COLOPHONS -> state.volumeColophons.size
                }
                GlassPill("${page.title} $count", { tab = page }, selected = tab == page, modifier = Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(12.dp))

        when (tab) {
            TreasuryTab.HIGHLIGHTS -> QuoteBookTab(theater = theater, actions = actions, onMakePostcard = { postcardTarget = it })
            TreasuryTab.SCENES -> StillsAlbumTab(theater, state.isLocalWorkspace, state.isReadOnly, actions)
            TreasuryTab.COLOPHONS -> ColophonTab(
                cards = state.volumeColophons,
                rendering = state.renderingKeepsake,
                resolveUrl = actions.resolveImageUrl,
                onExport = actions.exportColophonToAlbum,
                onDelete = { colophonPendingDelete = it },
            )
        }
    }

    postcardTarget?.let { hl ->
        QuotePostcardDialog(
            highlight = hl,
            theater = theater,
            rendering = state.renderingKeepsake,
            resolveUrl = actions.resolveImageUrl,
            onDismiss = { postcardTarget = null },
            onExport = { url -> actions.exportQuotePostcardToAlbum(hl, url) },
        )
    }

    colophonPendingDelete?.let { card ->
        TheaterConfirmDialog(
            title = "删除这张卷尾页？",
            message = "「${card.volumeTitle.ifBlank { "未命名卷" }}」的纪念页只保存在本机，删除后无法恢复（存档与剧情不受影响）。",
            confirmLabel = "删除",
            onConfirm = {
                actions.deleteVolumeColophon(card.id)
                colophonPendingDelete = null
            },
            onDismiss = { colophonPendingDelete = null },
            dismissLabel = "保留",
            tone = SheetActionTone.Danger,
        )
    }
}

@Composable
internal fun KeepsakeSpinner() {
    val palette = LocalTheaterPalette.current
    CircularProgressIndicator(
        modifier = Modifier.size(13.dp),
        color = palette.dialogue,
        strokeWidth = 1.6.dp,
        trackColor = Color.Transparent,
        strokeCap = StrokeCap.Round,
    )
}
