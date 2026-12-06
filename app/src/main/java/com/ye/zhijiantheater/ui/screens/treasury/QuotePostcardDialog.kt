package com.ye.zhijiantheater.ui.screens.treasury

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import com.ye.zhijiantheater.ui.theme.TheaterFonts
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ye.zhijiantheater.data.model.HighlightItem
import com.ye.zhijiantheater.data.model.SceneItem
import com.ye.zhijiantheater.data.model.TheaterResponse
import com.ye.zhijiantheater.ui.designsystem.glass.*
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

@Composable
internal fun QuotePostcardDialog(
    highlight: HighlightItem,
    theater: TheaterResponse,
    rendering: Boolean,
    resolveUrl: (String) -> String,
    onDismiss: () -> Unit,
    onExport: (String?) -> Unit,
) {
    val palette = LocalTheaterPalette.current
    var picked by remember { mutableStateOf<SceneItem?>(null) }
    var exportStarted by remember { mutableStateOf(false) }

    // Close automatically once the render/save pipeline we kicked off finishes (toast reports the result).
    LaunchedEffect(rendering) {
        if (exportStarted && !rendering) onDismiss()
    }

    TheaterGlassDialog(
        title = "3:4 书摘图",
        onDismiss = onDismiss,
        dismissible = !rendering,
        topGlint = Color.Transparent,
        footer = {
            GlassPill("取消", onDismiss, enabled = !rendering, tone = GlassPillTone.Subtle)
            GlassPill(
                label = if (rendering) "渲染中…" else "存入相册",
                onClick = {
                    exportStarted = true
                    onExport(picked?.fullUrl?.takeIf { it.isNotBlank() } ?: picked?.thumbUrl?.takeIf { it.isNotBlank() })
                },
                enabled = !rendering,
                tone = GlassPillTone.Accent,
                leadingIcon = Icons.Rounded.Download,
                leadingContent = if (rendering) ({ KeepsakeSpinner() }) else null,
            )
        },
    ) {
        QuotePostcardPreview(highlight, theater, picked, resolveUrl)
        Text("选择底图", color = palette.muted, fontSize = 11.5.sp, fontStyle = FontStyle.Normal)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item(key = "default") {
                ArtworkOption(selected = picked == null, onClick = { picked = null }) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Brush.linearGradient(listOf(palette.bgTop, palette.bg))),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "默认底图",
                            color = palette.dialogue,
                            fontSize = 10.sp,
                            fontStyle = FontStyle.Normal,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
            items(theater.scenes, key = { it.id }) { sc ->
                ArtworkOption(selected = picked?.id == sc.id, onClick = { picked = sc }) {
                    AsyncImage(
                        model = resolveUrl(sc.thumbUrl.ifBlank { sc.fullUrl }),
                        contentDescription = sc.caption,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        if (theater.scenes.isEmpty()) {
            Text("用「画这一幕」生成 AI 剧照后，可选作明信片底图。", color = palette.muted, fontSize = 11.sp, fontStyle = FontStyle.Normal)
        }
    }
}

@Composable
private fun QuotePostcardPreview(
    highlight: HighlightItem,
    theater: TheaterResponse,
    scene: SceneItem?,
    resolveUrl: (String) -> String,
) {
    val palette = LocalTheaterPalette.current
    val shape = RoundedCornerShape(16.dp)
    val artwork = scene?.thumbUrl?.ifBlank { scene.fullUrl } ?: theater.bgImageUrl
    val speaker = highlight.speaker.ifBlank { if (highlight.role == "user") theater.playerName else theater.heroineName }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(3f / 4f)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(palette.bgTop, palette.bg, palette.bgBottom)))
            .border(0.8.dp, palette.cardBorderActive.copy(alpha = 0.5f), shape),
    ) {
        if (artwork.isNotBlank()) {
            AsyncImage(
                model = resolveUrl(artwork),
                contentDescription = scene?.caption ?: "本书底图",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to palette.bgAlpha(0.149f),
                        0.45f to palette.bgAlpha(0.549f),
                        1f to palette.bgAlpha(0.941f),
                    )
                )
        )
        Column(modifier = Modifier.align(Alignment.BottomStart).padding(16.dp)) {
            Text(
                text = "“",
                color = palette.dialogue.copy(alpha = 0.7f),
                fontSize = 30.sp,
                fontFamily = TheaterFonts.serif,
                fontStyle = FontStyle.Normal,
                lineHeight = 30.sp,
            )
            Text(
                text = highlight.text.trim(),
                color = palette.dialogue,
                fontSize = 13.5.sp,
                lineHeight = 21.sp,
                fontFamily = TheaterFonts.serif,
                fontStyle = FontStyle.Normal,
                maxLines = 6,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "— ${speaker.ifBlank { "无名" }} · ${theater.project.title.ifBlank { theater.project.name }}",
                color = palette.ink.copy(alpha = 0.8f),
                fontSize = 10.5.sp,
                fontStyle = FontStyle.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ArtworkOption(selected: Boolean, onClick: () -> Unit, content: @Composable () -> Unit) {
    val palette = LocalTheaterPalette.current
    Box(
        modifier = Modifier
            .size(width = 62.dp, height = 46.dp)
            .pressScale(role = Role.RadioButton, onClick = onClick)
            .clip(RoundedCornerShape(10.dp))
            .border(
                width = if (selected) 1.6.dp else 0.8.dp,
                color = if (selected) palette.dialogue else palette.hairline,
                shape = RoundedCornerShape(10.dp),
            ),
    ) {
        content()
    }
}
