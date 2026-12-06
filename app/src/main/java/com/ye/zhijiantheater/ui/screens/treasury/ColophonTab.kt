package com.ye.zhijiantheater.ui.screens.treasury

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import com.ye.zhijiantheater.ui.theme.TheaterFonts
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ye.zhijiantheater.data.model.VolumeColophonCard
import com.ye.zhijiantheater.ui.designsystem.glass.*
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.theaterOpticalGlass
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun ColophonTab(
    cards: List<VolumeColophonCard>,
    rendering: Boolean,
    resolveUrl: (String) -> String,
    onExport: (VolumeColophonCard) -> Unit,
    onDelete: (VolumeColophonCard) -> Unit,
) {
    if (cards.isEmpty()) {
        GlassEmptyState(
            title = "还没有卷尾页",
            body = "点「+」面板里的「存档开新 / 封卷续写」后，每卷都会自动为你留存一张卷尾纪念页。",
        )
        return
    }
    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 500.dp),
        contentPadding = PaddingValues(bottom = 22.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        items(cards, key = { it.id }) { card ->
            ColophonCard(
                card = card,
                rendering = rendering,
                resolveUrl = resolveUrl,
                onExport = { onExport(card) },
                onDelete = { onDelete(card) },
            )
        }
    }
}

@Composable
internal fun ColophonCard(
    card: VolumeColophonCard,
    rendering: Boolean,
    resolveUrl: (String) -> String,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    val palette = LocalTheaterPalette.current
    val shape = RoundedCornerShape(20.dp)
    val meta = remember(card) {
        listOfNotNull(
            card.storyDate.trim().takeIf { it.isNotBlank() },
            card.stageLabel.trim().takeIf { it.isNotBlank() },
            card.archiveVersion?.let { "v$it" },
            card.turns.takeIf { it > 0 }?.let { "$it 轮" },
        ).joinToString(" · ")
    }
    val sealedOn = remember(card.createdAt) {
        if (card.createdAt > 0L) SimpleDateFormat("yyyy.MM.dd", Locale.CHINA).format(Date(card.createdAt)) else ""
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .theaterOpticalGlass(
                shape = shape,
                fill = palette.bgBottom.copy(alpha = 0.941f),
                borderColor = palette.cardBorderActive.copy(alpha = 0.32f),
                topGlint = palette.topGlint,
            )
            .background(Brush.verticalGradient(listOf(palette.dialogue.copy(alpha = 0.102f),
                Color.Transparent, palette.dialogue.copy(alpha = 0.051f)))),
    ) {
        if (card.coverImageUrl.isNotBlank()) {
            Box(modifier = Modifier.fillMaxWidth().height(92.dp)) {
                AsyncImage(
                    model = resolveUrl(card.coverImageUrl),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Brush.verticalGradient(listOf(palette.bgAlpha(0.2f), palette.bgBottom.copy(alpha = 0.941f))))
                )
            }
        }
        Column(modifier = Modifier.padding(start = 18.dp, end = 18.dp,
            top = if (card.coverImageUrl.isNotBlank()) 2.dp else 16.dp, bottom = 12.dp)) {
            Text(
                text = "卷 尾 · COLOPHON",
                color = palette.muted,
                fontSize = 9.5.sp,
                letterSpacing = 2.4.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = card.volumeTitle.ifBlank { card.novelTitle.ifBlank { "未命名卷" } },
                color = palette.ink,
                fontSize = 18.sp,
                lineHeight = 25.sp,
                fontFamily = TheaterFonts.serif,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (meta.isNotBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(meta, color = palette.dialogue.copy(alpha = 0.78f), fontSize = 11.5.sp, letterSpacing = 0.3.sp)
            }
            Text(
                text = "— ✦ —",
                color = palette.accent.copy(alpha = 0.55f),
                fontSize = 11.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            )
            if (card.highlightQuote.isNotBlank()) {
                Text(
                    text = "「${card.highlightQuote.trim()}」",
                    color = palette.dialogue,
                    fontSize = 15.sp,
                    lineHeight = 24.sp,
                    fontFamily = TheaterFonts.serif,
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(10.dp))
            }
            if (card.summary.isNotBlank()) {
                Text("停于此处", color = palette.muted, fontSize = 10.5.sp, letterSpacing = 1.sp)
                Spacer(Modifier.height(2.dp))
                Text(
                    text = card.summary.trim(),
                    color = palette.inkSecondary,
                    fontSize = 12.5.sp,
                    lineHeight = 19.sp,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(8.dp))
            }
            if (card.closingExcerpt.isNotBlank()) {
                Text(
                    text = card.closingExcerpt.trim(),
                    color = palette.narration.copy(alpha = 0.78f),
                    fontSize = 12.5.sp,
                    lineHeight = 20.sp,
                    fontFamily = TheaterFonts.serif,
                    fontStyle = FontStyle.Normal,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(8.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (sealedOn.isNotBlank()) "$sealedOn 封卷" else card.heroineName,
                    color = palette.muted,
                    fontSize = 10.5.sp,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "删除卷尾页", tint = palette.muted, modifier = Modifier.size(17.dp))
                }
                Spacer(Modifier.width(4.dp))
                GlassPill(label = if (rendering) "渲染中…" else "存卷尾长图", leadingIcon = Icons.Rounded.AutoStories,
                    enabled = !rendering, onClick = onExport)
            }
        }
    }
}
