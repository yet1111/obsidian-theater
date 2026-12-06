package com.ye.zhijiantheater.ui.screens.sheets

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Face
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.size.Scale
import com.ye.zhijiantheater.data.model.LightboxItem
import com.ye.zhijiantheater.ui.GalleryManageController
import com.ye.zhijiantheater.ui.components.DisplayImageQualityLogic
import com.ye.zhijiantheater.ui.components.displayImageRequest
import com.ye.zhijiantheater.ui.components.displayPixelSize
import com.ye.zhijiantheater.ui.designsystem.glass.GlassIconCircleButton
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillSize
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillTone
import com.ye.zhijiantheater.ui.screens.treasury.GalleryDeleteConfirmDialog
import com.ye.zhijiantheater.ui.screens.treasury.GalleryRenameDialog
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.TheaterUiColors

data class LightboxOverlayState(
    val items: List<LightboxItem>,
    val index: Int,
    val savingImage: Boolean,
    val activeBgFile: String = "",
    val heroineAvatarFile: String = "",
    val playerAvatarFile: String = "",
    val canMutate: Boolean = true,
    val canRegenerate: Boolean = true,
)

data class LightboxAction(
    val onPageChanged: (Int) -> Unit,
    val onClose: () -> Unit,
    val onSaveAlbum: (LightboxItem) -> Unit,
    val onSetAsBackdrop: (LightboxItem) -> Unit,
    val onSetAsHeroineAvatar: (LightboxItem) -> Unit,
    val onSetAsPlayerAvatar: (LightboxItem) -> Unit,
    val onRename: (LightboxItem, String) -> Unit,
    val onRegenerateScene: (LightboxItem) -> Unit,
    val onDelete: (LightboxItem) -> Unit,
)

@Composable
internal fun HdLightboxOverlay(
    state: LightboxOverlayState,
    actions: LightboxAction,
) {
    val palette = LocalTheaterPalette.current
    val items = state.items
    if (items.isEmpty()) return

    BackHandler(onBack = actions.onClose)

    val safeInit = state.index.coerceIn(0, items.lastIndex)
    val pagerState = rememberPagerState(initialPage = safeInit, pageCount = { items.size })
    var currentZoomScale by remember { mutableFloatStateOf(1f) }
    var pendingDeleteItem by remember { mutableStateOf<LightboxItem?>(null) }
    var pendingRenameItem by remember { mutableStateOf<LightboxItem?>(null) }

    LaunchedEffect(items.size, state.index) {
        val target = state.index.coerceIn(0, items.lastIndex)
        if (pagerState.currentPage != target) {
            pagerState.scrollToPage(target)
            currentZoomScale = 1f
        }
    }

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }.collect { page ->
            currentZoomScale = 1f
            actions.onPageChanged(page)
        }
    }

    val cur = items.getOrNull(pagerState.currentPage) ?: items.first()
    val titleShadow = Shadow(palette.scrim(0.84f), Offset(0f, 1.5f), 8f)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(TheaterUiColors.lightboxBg),
    ) {
        HorizontalPager(
            state = pagerState,
            key = { page -> items.getOrNull(page)?.stableKey ?: "idx_$page" },
            userScrollEnabled = currentZoomScale <= 1.02f,
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            val item = items.getOrNull(page) ?: return@HorizontalPager
            ZoomableImage(item) { scale ->
                if (page == pagerState.currentPage) currentZoomScale = scale
            }
        }

        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(118.dp)
                .background(Brush.verticalGradient(listOf(TheaterUiColors.lightboxFade, Color.Transparent))),
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(168.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, TheaterUiColors.lightboxFade))),
        )

        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(start = 6.dp)) {
                Text(
                    text = cur.title.ifBlank { "高清预览" },
                    style = TextStyle(
                        color = TheaterUiColors.lightboxInk,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        fontStyle = FontStyle.Normal,
                        shadow = titleShadow,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (items.size > 1) {
                    Text(
                        text = "${pagerState.currentPage + 1} / ${items.size} · 左右滑切浏览",
                        style = TextStyle(
                            color = TheaterUiColors.lightboxMuted,
                            fontSize = 11.sp,
                            fontStyle = FontStyle.Normal,
                            shadow = titleShadow,
                        ),
                    )
                }
            }
            GlassIconCircleButton(
                icon = Icons.Rounded.Close, contentDescription = "关闭", onClick = actions.onClose,
            )
        }

        LightboxActions(
            cur = cur,
            state = state,
            actions = actions,
            onRename = { pendingRenameItem = cur },
            onDelete = { pendingDeleteItem = cur },
        )
    }

    pendingRenameItem?.let { target ->
        GalleryRenameDialog(
            initialTitle = target.title,
            onConfirm = { next ->
                pendingRenameItem = null
                actions.onRename(target, next)
            },
            onDismiss = { pendingRenameItem = null },
        )
    }

    pendingDeleteItem?.let { deleteTarget ->
        GalleryDeleteConfirmDialog(
            count = 1,
            singleTitle = deleteTarget.title,
            onConfirm = {
                pendingDeleteItem = null
                actions.onDelete(deleteTarget)
            },
            onDismiss = { pendingDeleteItem = null },
        )
    }
}

@Composable
internal fun ZoomableImage(item: LightboxItem, onScaleChange: (Float) -> Unit) {
    val onZoom by rememberUpdatedState(onScaleChange)
    val screen = displayPixelSize()
    val target = DisplayImageQualityLogic.lightboxDecodeSize(screen.width, screen.height)
    var scale by remember(item.stableKey) { mutableFloatStateOf(1f) }
    var offset by remember(item.stableKey) { mutableStateOf(Offset.Zero) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(item.stableKey) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val multi = event.changes.count { it.pressed } > 1
                        if (multi || scale > 1.01f) {
                            val zoom = event.calculateZoom()
                            val nextScale = (scale * zoom).coerceIn(1f, 4f)
                            scale = nextScale
                            val maxX = size.width * (nextScale - 1f) / 2f
                            val maxY = size.height * (nextScale - 1f) / 2f
                            val pan = event.calculatePan()
                            offset = if (nextScale > 1.01f) {
                                Offset(
                                    (offset.x + pan.x).coerceIn(-maxX, maxX),
                                    (offset.y + pan.y).coerceIn(-maxY, maxY),
                                )
                            } else {
                                Offset.Zero
                            }
                            onZoom(nextScale)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .pointerInput(item.stableKey) {
                detectTapGestures(
                    onDoubleTap = {
                        if (scale > 1.2f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            scale = 2.2f
                        }
                        onZoom(scale)
                    },
                )
            },
    ) {
        AsyncImage(
            model = displayImageRequest(item.fullUrl, target, Scale.FIT),
            contentDescription = item.title,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(
                    scaleX = scale,
                    scaleY = scale,
                    translationX = offset.x,
                    translationY = offset.y,
                ),
        )
    }
}

@Composable
private fun BoxScope.LightboxActions(
    cur: LightboxItem,
    state: LightboxOverlayState,
    actions: LightboxAction,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    val palette = LocalTheaterPalette.current
    val ref = GalleryManageController.resolveImageRef(cur.galleryFile, cur.sceneId)
    val canMutate = state.canMutate && ref.isNotBlank()
    val isBg = canMutate && state.activeBgFile == ref
    val isHeroine = canMutate && state.heroineAvatarFile == ref
    val isPlayer = canMutate && state.playerAvatarFile == ref

    Column(
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .navigationBarsPadding()
            .padding(bottom = 18.dp, start = 12.dp, end = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (canMutate) {
            Surface(
                shape = CircleShape,
                color = palette.sheetBg.copy(alpha = 0.88f),
                border = BorderStroke(0.8.dp, palette.cardBorder),
            ) {
                Row(
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 9.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlassPill(
                        leadingIcon = Icons.Rounded.Wallpaper,
                        label = if (isBg) "当前底图" else "设底图",
                        selected = isBg,
                        size = GlassPillSize.Compact,
                        onClick = { actions.onSetAsBackdrop(cur) },
                    )
                    GlassPill(
                        leadingIcon = Icons.Rounded.Face,
                        label = if (isHeroine) "女主头像" else "设女主",
                        selected = isHeroine,
                        size = GlassPillSize.Compact,
                        onClick = { actions.onSetAsHeroineAvatar(cur) },
                    )
                    GlassPill(
                        leadingIcon = Icons.Rounded.Person,
                        label = if (isPlayer) "我的头像" else "设我的",
                        selected = isPlayer,
                        size = GlassPillSize.Compact,
                        onClick = { actions.onSetAsPlayerAvatar(cur) },
                    )
                }
            }
        }
        Surface(
            shape = CircleShape,
            color = palette.sheetBg.copy(alpha = 0.90f),
            border = BorderStroke(0.8.dp, palette.cardBorder),
        ) {
            Row(
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 9.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (canMutate) {
                    GlassPill(
                        leadingIcon = Icons.Rounded.Edit,
                        label = "改名称",
                        size = GlassPillSize.Compact,
                        onClick = onRename,
                    )
                }
                GlassPill(
                    leadingIcon = Icons.Rounded.Download,
                    label = if (state.savingImage) "保存中…" else "存相册",
                    size = GlassPillSize.Compact,
                    onClick = { actions.onSaveAlbum(cur) },
                )
                if (!cur.sceneId.isNullOrBlank() && state.canRegenerate) {
                    GlassPill(
                        leadingIcon = Icons.Rounded.Refresh,
                        label = "重画",
                        size = GlassPillSize.Compact,
                        onClick = { actions.onRegenerateScene(cur) },
                    )
                }
                if (canMutate) {
                    GlassPill(
                        leadingIcon = Icons.Rounded.DeleteOutline,
                        label = "删除",
                        size = GlassPillSize.Compact,
                        tone = GlassPillTone.Danger,
                        onClick = onDelete,
                    )
                }
            }
        }
    }
}
