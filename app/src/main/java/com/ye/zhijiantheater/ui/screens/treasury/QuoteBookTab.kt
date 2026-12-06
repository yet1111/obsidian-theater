package com.ye.zhijiantheater.ui.screens.treasury

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Style
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import com.ye.zhijiantheater.ui.theme.TheaterFonts
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.model.HighlightItem
import com.ye.zhijiantheater.data.model.TheaterResponse
import com.ye.zhijiantheater.ui.designsystem.glass.*
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.theaterOpticalGlass

@Composable
internal fun QuoteBookTab(
    theater: TheaterResponse,
    actions: TreasuryAction,
    onMakePostcard: (HighlightItem) -> Unit,
) {
    val palette = LocalTheaterPalette.current
    val clipboard = LocalClipboardManager.current
    val highlights = remember(theater.highlights) { theater.highlights.sortedByDescending { it.savedAt } }

    if (highlights.isEmpty()) {
        GlassEmptyState(
            title = "金句本还是空的",
            body = "长按任意打动你的剧情气泡，选「收藏高光」即可收进金句本；之后可一键做成明信片存进相册。",
        )
        return
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 500.dp),
        contentPadding = PaddingValues(bottom = 22.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(highlights, key = { it.id.ifBlank { "${it.msgId}_${it.savedAt}" } }) { hl ->
            val speaker = hl.speaker.ifBlank { if (hl.role == "user") theater.playerName else theater.heroineName }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .pressScale(enabled = hl.msgId.isNotBlank(), onClick = {
                        actions.closeSheet()
                        actions.jumpToMessage(hl.msgId)
                    })
                    .theaterOpticalGlass(
                        shape = RoundedCornerShape(18.dp),
                        fill = palette.cardFill,
                        borderColor = palette.cardBorderActive.copy(alpha = 0.4f),
                        topGlint = palette.topGlint,
                    )
                    .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = buildString {
                            append("— ")
                            append(speaker.ifBlank { "无名" })
                            if (hl.time.isNotBlank()) append(" · ${hl.time}")
                        },
                        color = palette.dialogue.copy(alpha = 0.9f),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(hl.text))
                            actions.showToast("已复制金句")
                        },
                        modifier = Modifier.size(30.dp),
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = "复制", tint = palette.inkSecondary, modifier = Modifier.size(15.dp))
                    }
                    IconButton(onClick = { actions.removeHighlight(hl.id) }, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "移出金句本", tint = palette.muted, modifier = Modifier.size(16.dp))
                    }
                }
                Text(
                    text = hl.text.trim(),
                    color = palette.narration,
                    fontSize = 14.sp,
                    lineHeight = 23.sp,
                    fontFamily = TheaterFonts.serif,
                    maxLines = 8,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(end = 8.dp),
                )
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth().padding(end = 6.dp), horizontalArrangement = Arrangement.End) {
                    GlassPill(label = "明信片", leadingIcon = Icons.Rounded.Style, onClick = { onMakePostcard(hl) })
                }
            }
        }
    }
}
