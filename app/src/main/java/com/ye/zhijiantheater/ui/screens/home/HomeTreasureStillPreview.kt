package com.ye.zhijiantheater.ui.screens.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Face
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ye.zhijiantheater.data.model.LightboxItem
import com.ye.zhijiantheater.data.vault.SavedStill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassBadge
import com.ye.zhijiantheater.ui.designsystem.glass.GlassIconCircleButton
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillSize
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillTone
import com.ye.zhijiantheater.ui.designsystem.glass.glassCardSurface
import com.ye.zhijiantheater.ui.designsystem.glass.glassPanelSurface
import com.ye.zhijiantheater.ui.designsystem.glass.pressScale
import com.ye.zhijiantheater.ui.screens.sheets.ZoomableImage
import com.ye.zhijiantheater.ui.screens.treasury.GalleryEditCallbacks
import com.ye.zhijiantheater.ui.screens.treasury.GalleryEditableItem
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

internal fun SavedStill.toEditableItem(): GalleryEditableItem = GalleryEditableItem(
    projectId = projectId,
    fullUrl = path,
    thumbUrl = path,
    title = caption.ifBlank { "剧照" },
    subtitle = "《$title》",
    fileParam = fileParam.takeIf(String::isNotBlank),
    sceneId = sceneId?.takeIf(String::isNotBlank),
    isBackdrop = isBackdrop,
    isHeroineAvatar = isHeroineAvatar,
    isPlayerAvatar = isPlayerAvatar,
)

@Composable
internal fun HomeStillGridCard(
    row: SavedStill,
    resolvedUrl: String,
    onPreview: () -> Unit,
    onOpenEdit: () -> Unit,
    modifier: Modifier = Modifier,
    showBookTitle: Boolean = true,
) {
    val p = LocalTheaterPalette.current
    val editable = row.projectId.isNotBlank() && (row.fileParam.isNotBlank() || !row.sceneId.isNullOrBlank())
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier
            .pressScale(
                onClick = onPreview,
                onLongClick = if (editable) onOpenEdit else null,
                onLongClickLabel = "编辑图片",
            )
            .clip(shape)
            .background(p.card, shape),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(4f / 3f)) {
            AsyncImage(resolvedUrl, row.caption, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Row(
                modifier = Modifier.align(Alignment.TopStart).padding(6.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (row.isBackdrop) GlassBadge("底图", strong = true)
                if (row.isHeroineAvatar) GlassBadge("女主", strong = true)
                if (row.isPlayerAvatar) GlassBadge("我", strong = true)
            }
            if (editable) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .pressScale(onClick = onOpenEdit, pressedScale = 0.88f)
                        .size(44.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(p.scrim(0.50f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.MoreHoriz, "编辑图片", Modifier.size(16.dp), tint = p.toastInk)
                    }
                }
            }
        }
        Column(
            Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = row.caption.ifBlank { "剧照" },
                color = p.ink,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                fontStyle = FontStyle.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (showBookTitle) {
                Text(
                    text = "《${row.title}》",
                    color = p.inkSecondary,
                    fontSize = 11.5.sp,
                    fontStyle = FontStyle.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun HomeStillPreviewBody(
    row: SavedStill,
    resolvedUrl: String,
    callbacks: GalleryEditCallbacks,
    onDismiss: () -> Unit,
) {
    val p = LocalTheaterPalette.current
    val editable = row.projectId.isNotBlank() && (row.fileParam.isNotBlank() || !row.sceneId.isNullOrBlank())
    Box(
        Modifier
            .fillMaxWidth()
            .fillMaxHeight(0.86f)
            .glassPanelSurface(
                shape = RoundedCornerShape(20.dp),
                fill = p.bg,
                borderColor = p.cardBorder,
                topGlint = Color.Transparent,
                borderWidth = 0.8.dp,
            ),
    ) {
        ZoomableImage(LightboxItem(resolvedUrl, row.caption.ifBlank { row.title }, row.sceneId, row.fileParam)) {}
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(p.bgAlpha(0.82f), Color.Transparent)))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = row.caption.ifBlank { "剧照" },
                    color = p.ink,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontStyle = FontStyle.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "《${row.title}》",
                    color = p.inkSecondary,
                    fontSize = 11.5.sp,
                    fontStyle = FontStyle.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            GlassIconCircleButton(Icons.Rounded.Close, "关闭剧照", onDismiss, size = 32.dp)
        }
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, p.bgAlpha(0.88f))))
                .padding(horizontal = 10.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (editable) {
                Surface(
                    shape = CircleShape,
                    color = p.sheetBg.copy(alpha = 0.88f),
                    border = BorderStroke(0.8.dp, p.cardBorder),
                ) {
                    Row(
                        modifier = Modifier
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        GlassPill(
                            label = if (row.isBackdrop) "当前底图" else "设底图",
                            leadingIcon = Icons.Rounded.Wallpaper,
                            selected = row.isBackdrop,
                            size = GlassPillSize.Compact,
                            onClick = callbacks.onSetBackdrop,
                        )
                        GlassPill(
                            label = if (row.isHeroineAvatar) "女主头像" else "设女主",
                            leadingIcon = Icons.Rounded.Face,
                            selected = row.isHeroineAvatar,
                            size = GlassPillSize.Compact,
                            onClick = callbacks.onSetHeroineAvatar,
                        )
                        GlassPill(
                            label = if (row.isPlayerAvatar) "我的头像" else "设我的",
                            leadingIcon = Icons.Rounded.Person,
                            selected = row.isPlayerAvatar,
                            size = GlassPillSize.Compact,
                            onClick = callbacks.onSetPlayerAvatar,
                        )
                    }
                }
            }
            Surface(
                shape = CircleShape,
                color = p.sheetBg.copy(alpha = 0.90f),
                border = BorderStroke(0.8.dp, p.cardBorder),
            ) {
                Row(
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (editable) {
                        GlassPill("改名称", callbacks.onRename, size = GlassPillSize.Compact, leadingIcon = Icons.Rounded.Edit)
                    }
                    GlassPill("存相册", callbacks.onSaveAlbum, size = GlassPillSize.Compact, leadingIcon = Icons.Rounded.Download)
                    if (editable) {
                        GlassPill(
                            label = "删除",
                            onClick = callbacks.onDelete,
                            size = GlassPillSize.Compact,
                            tone = GlassPillTone.Danger,
                            leadingIcon = Icons.Rounded.DeleteOutline,
                        )
                    }
                }
            }
        }
    }
}
