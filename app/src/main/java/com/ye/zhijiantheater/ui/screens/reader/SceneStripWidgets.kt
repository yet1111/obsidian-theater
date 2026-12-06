package com.ye.zhijiantheater.ui.screens.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.size.Scale
import com.ye.zhijiantheater.data.model.SceneItem
import com.ye.zhijiantheater.ui.components.DisplayImageQualityLogic
import com.ye.zhijiantheater.ui.components.cinemaPreviewArtwork
import com.ye.zhijiantheater.ui.components.displayImageRequest
import com.ye.zhijiantheater.ui.components.displayPixelSize
import com.ye.zhijiantheater.ui.designsystem.glass.GlassBadge
import com.ye.zhijiantheater.ui.designsystem.glass.glassPanelSurface
import com.ye.zhijiantheater.ui.designsystem.glass.pressScale
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

@Composable
internal fun LinkedSceneStrip(
    linkedScenes: List<SceneItem>,
    resolveUrl: (String) -> String,
    onOpenScene: (SceneItem) -> Unit,
) {
    val mode = SceneStripLayoutLogic.resolveMode(linkedScenes.size)
    if (mode == SceneStripMode.EMPTY) return
    Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        when (mode) {
            SceneStripMode.EMPTY -> Unit
            SceneStripMode.CINEMA_SINGLE -> SceneCard(
                linkedScenes.single(), resolveUrl, onOpenScene,
                Modifier.fillMaxWidth().aspectRatio(16f / 9f), cinema = true,
            )
            SceneStripMode.DUO_GRID -> Row(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                linkedScenes.forEach { scene ->
                    SceneCard(scene, resolveUrl, onOpenScene, Modifier.weight(1f).aspectRatio(4f / 3f))
                }
            }
            SceneStripMode.HORIZONTAL_RAIL -> Row(
                Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                linkedScenes.forEach { scene ->
                    SceneCard(scene, resolveUrl, onOpenScene, Modifier.size(168.dp, 104.dp))
                }
            }
        }
    }
}

@Composable
private fun SceneCard(
    scene: SceneItem,
    resolveUrl: (String) -> String,
    onOpenScene: (SceneItem) -> Unit,
    modifier: Modifier,
    cinema: Boolean = false,
) {
    val palette = LocalTheaterPalette.current
    BoxWithConstraints(
        modifier.pressScale(onClick = { onOpenScene(scene) }, pressedScale = 0.985f)
            .glassPanelSurface(RoundedCornerShape(14.dp), fill = palette.surface, glintInset = 12.dp),
    ) {
        val model = if (cinema) {
            val slotWidthPx = constraints.maxWidth.takeIf { it in 1..4096 } ?: displayPixelSize().width
            val target = DisplayImageQualityLogic.shelfCoverDecodeSize(slotWidthPx)
            displayImageRequest(resolveUrl(scene.fullUrl.ifBlank { scene.thumbUrl }), target, Scale.FIT)
        } else {
            resolveUrl(scene.thumbUrl.ifBlank { scene.fullUrl })
        }
        val artwork = cinemaPreviewArtwork()
        AsyncImage(
            placeholder = artwork, error = artwork,
            model = model,
            contentDescription = if (scene.caption.isBlank()) "剧照" else null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(
            0f to palette.bgAlpha(0f), 0.48f to palette.bgAlpha(0f),
            0.78f to palette.bgAlpha(0.28f), 1f to palette.bgAlpha(0.86f),
        )))
        Row(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                scene.caption, modifier = Modifier.weight(1f), color = palette.ink,
                fontSize = if (cinema) 13.sp else 11.sp, fontStyle = FontStyle.Normal,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (cinema) GlassBadge("剧照", tint = palette.dialogue)
        }
    }
}
