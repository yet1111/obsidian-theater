package com.ye.zhijiantheater.ui.screens.treasury

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ye.zhijiantheater.data.model.LightboxItem
import com.ye.zhijiantheater.data.model.TheaterResponse
import com.ye.zhijiantheater.data.vault.VaultImageTarget
import com.ye.zhijiantheater.ui.GalleryManageController
import com.ye.zhijiantheater.ui.designsystem.glass.GlassBadge
import com.ye.zhijiantheater.ui.designsystem.glass.GlassEmptyState
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillSize
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillTone
import com.ye.zhijiantheater.ui.designsystem.glass.pressScale
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

private enum class AlbumSubTab { SCENES, GALLERY }

private data class AlbumToolbarState(
    val sceneCount: Int,
    val galleryCount: Int,
    val sub: AlbumSubTab,
    val editMode: Boolean,
    val canEdit: Boolean,
    val busy: Boolean,
    val canWrite: Boolean,
    val showDraw: Boolean,
)

private data class AlbumToolbarActions(
    val onSelectSub: (AlbumSubTab) -> Unit,
    val onToggleEdit: () -> Unit,
    val onImport: () -> Unit,
    val onDraw: () -> Unit,
)

private data class AlbumModalState(
    val editing: GalleryEditableItem? = null,
    val renaming: GalleryEditableItem? = null,
    val deleting: List<GalleryEditableItem> = emptyList(),
)

@Composable
internal fun StillsAlbumTab(
    theater: TheaterResponse,
    isLocalWorkspace: Boolean,
    isReadOnly: Boolean,
    actions: TreasuryAction,
) {
    val busy by actions.gallery.busy.collectAsState()
    val canWrite = !isReadOnly
    var sub by remember(theater.project.id) {
        mutableStateOf(if (theater.scenes.isNotEmpty() || theater.gallery.isEmpty()) AlbumSubTab.SCENES else AlbumSubTab.GALLERY)
    }
    var editMode by remember(theater.project.id, sub, canWrite) { mutableStateOf(false) }
    var selectedIds by remember(theater.project.id, sub) { mutableStateOf(setOf<String>()) }
    var modals by remember { mutableStateOf(AlbumModalState()) }

    val handlePicked: (Uri?) -> Unit = { uri ->
        if (uri != null && canWrite) {
            actions.gallery.importFromUri(theater.project.id, uri) {
                sub = if (isLocalWorkspace) AlbumSubTab.GALLERY else AlbumSubTab.SCENES
            }
        }
    }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia(), handlePicked)
    val docPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(), handlePicked)

    val activeItems = remember(theater.scenes, theater.gallery, theater.bgImageFile, theater.heroineAvatarFile,
        theater.playerAvatarFile, sub) {
        buildAlbumEntries(theater, sub)
    }
    val lightboxItems = remember(activeItems) {
        activeItems.map { LightboxItem(it.fullUrl, it.title, it.sceneId, it.fileParam, it.subtitle) }
    }

    AlbumToolbar(
        state = AlbumToolbarState(
            sceneCount = theater.scenes.size,
            galleryCount = theater.gallery.size,
            sub = sub,
            editMode = editMode,
            canEdit = canWrite && activeItems.isNotEmpty(),
            busy = busy,
            canWrite = canWrite,
            showDraw = canWrite,
        ),
        actions = AlbumToolbarActions(
            onSelectSub = { sub = it },
            onToggleEdit = {
                editMode = !editMode
                selectedIds = emptySet()
            },
            onImport = {
                val req = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                runCatching { photoPicker.launch(req) }.onFailure {
                    runCatching { docPicker.launch(arrayOf("image/*")) }
                        .onFailure { actions.showToast("无法打开相册或文件选择器") }
                }
            },
            onDraw = actions.openSceneStudio,
        ),
    )

    if (editMode && canWrite && activeItems.isNotEmpty()) {
        AlbumSelectionBar(
            totalCount = activeItems.size,
            selectedCount = selectedIds.size,
            busy = busy,
            onToggleAll = {
                val allIds = activeItems.map { it.stableId }.toSet()
                selectedIds = if (selectedIds.size == allIds.size) emptySet() else allIds
            },
            onDeleteSelected = {
                val chosen = activeItems.filter { it.stableId in selectedIds }
                if (chosen.isNotEmpty()) modals = modals.copy(deleting = chosen)
            },
        )
    }

    Spacer(Modifier.height(10.dp))

    if (activeItems.isEmpty()) {
        AlbumEmptyHint(sub, isLocalWorkspace, canWrite)
    } else {
        val aspect = if (sub == AlbumSubTab.SCENES) 1.38f else 1.2f
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(bottom = 22.dp),
            modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp),
        ) {
            itemsIndexed(activeItems, key = { _, it -> it.stableId }) { index, item ->
                val checked = item.stableId in selectedIds
                StillTile(
                    item = item,
                    url = actions.resolveImageUrl(item.thumbUrl),
                    aspect = aspect,
                    editMode = editMode,
                    checked = checked,
                    canEdit = canWrite,
                    onClick = {
                        if (editMode) {
                            selectedIds = if (checked) selectedIds - item.stableId else selectedIds + item.stableId
                        } else {
                            actions.closeSheet()
                            actions.openLightboxList(lightboxItems, index)
                        }
                    },
                    onOpenEdit = { modals = modals.copy(editing = item) },
                )
            }
        }
    }

    AlbumModalsHost(
        projectId = theater.project.id,
        canWrite = canWrite,
        modals = modals,
        actions = actions,
        onModalsChange = { modals = it },
        onDeleted = { deletedRefs ->
            val removedIds = activeItems.filter {
                GalleryManageController.resolveImageRef(it.fileParam, it.sceneId) in deletedRefs
            }.map { it.stableId }.toSet()
            selectedIds = selectedIds - removedIds
            if (editMode && removedIds.size >= activeItems.size) editMode = false
        },
    )
}

@Composable
private fun AlbumSelectionBar(
    totalCount: Int,
    selectedCount: Int,
    busy: Boolean,
    onToggleAll: () -> Unit,
    onDeleteSelected: () -> Unit,
) {
    val allSelected = selectedCount == totalCount && totalCount > 0
    Spacer(Modifier.height(8.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        GlassPill(
            label = if (allSelected) "取消全选" else "全选 ($totalCount)",
            onClick = onToggleAll,
            size = GlassPillSize.Compact,
            tone = GlassPillTone.Subtle,
        )
        Spacer(Modifier.weight(1f))
        GlassPill(
            label = if (selectedCount == 0) "删除所选" else "删除 ($selectedCount)",
            leadingIcon = Icons.Rounded.DeleteOutline,
            onClick = onDeleteSelected,
            enabled = selectedCount > 0 && !busy,
            size = GlassPillSize.Compact,
            tone = GlassPillTone.Danger,
        )
    }
}

@Composable
private fun AlbumEmptyHint(sub: AlbumSubTab, isLocalWorkspace: Boolean, canWrite: Boolean) {
    val title = if (sub == AlbumSubTab.SCENES) "还没有剧照素材" else "角色画廊为空"
    val body = when {
        !canWrite -> "离线只读模式下仅支持浏览已缓存图片，连接后即可导入与编辑。"
        sub == AlbumSubTab.SCENES -> "点上方「画这一幕」生成剧照，或「添加图片」从手机相册导入。"
        else -> "点上方「添加图片」从手机相册导入立绘或底图，支持重命名、设头像与删除。"
    }
    GlassEmptyState(title = title, body = body)
}

@Composable
private fun AlbumModalsHost(
    projectId: String,
    canWrite: Boolean,
    modals: AlbumModalState,
    actions: TreasuryAction,
    onModalsChange: (AlbumModalState) -> Unit,
    onDeleted: (Set<String>) -> Unit,
) {
    modals.editing?.let { target ->
        GalleryImageEditSheet(
            item = target,
            resolvedThumbUrl = actions.resolveImageUrl(target.thumbUrl),
            callbacks = GalleryEditCallbacks(
                onSetBackdrop = { actions.gallery.setBackdrop(target.projectId, target.fileParam, target.sceneId) },
                onSetHeroineAvatar = {
                    actions.gallery.setRoleAvatar(target.projectId, target.fileParam, target.sceneId, true)
                },
                onSetPlayerAvatar = {
                    actions.gallery.setRoleAvatar(target.projectId, target.fileParam, target.sceneId, false)
                },
                onRename = { onModalsChange(modals.copy(editing = null, renaming = target)) },
                onSaveAlbum = { actions.gallery.saveImageToSystemAlbum(target.fullUrl, target.title) },
                onDelete = { onModalsChange(modals.copy(editing = null, deleting = listOf(target))) },
                onRegenerate = target.sceneId?.takeIf { canWrite }?.let { sid ->
                    { actions.regenerateScene(sid) }
                },
            ),
            onDismiss = { onModalsChange(modals.copy(editing = null)) },
        )
    }

    modals.renaming?.let { target ->
        GalleryRenameDialog(
            initialTitle = target.title,
            onConfirm = { next ->
                onModalsChange(modals.copy(renaming = null))
                actions.gallery.renameImage(target.projectId, target.fileParam, target.sceneId, next)
            },
            onDismiss = { onModalsChange(modals.copy(renaming = null)) },
        )
    }

    if (modals.deleting.isNotEmpty()) {
        val batch = modals.deleting
        GalleryDeleteConfirmDialog(
            count = batch.size,
            singleTitle = batch.firstOrNull()?.title.orEmpty(),
            onConfirm = {
                onModalsChange(modals.copy(deleting = emptyList()))
                val targets = batch.map { VaultImageTarget(it.fileParam.orEmpty(), it.sceneId.orEmpty()) }
                actions.gallery.deleteImages(projectId, targets, onDeleted)
            },
            onDismiss = { onModalsChange(modals.copy(deleting = emptyList())) },
        )
    }
}

@Composable
private fun AlbumToolbar(state: AlbumToolbarState, actions: AlbumToolbarActions) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GlassPill(
                label = "剧照 ${state.sceneCount}",
                onClick = { actions.onSelectSub(AlbumSubTab.SCENES) },
                selected = state.sub == AlbumSubTab.SCENES,
                size = GlassPillSize.Compact,
            )
            GlassPill(
                label = "画廊 ${state.galleryCount}",
                onClick = { actions.onSelectSub(AlbumSubTab.GALLERY) },
                selected = state.sub == AlbumSubTab.GALLERY,
                size = GlassPillSize.Compact,
            )
        }
        if (state.canEdit) {
            Spacer(Modifier.width(6.dp))
            GlassPill(
                label = if (state.editMode) "完成" else "管理",
                onClick = actions.onToggleEdit,
                selected = state.editMode,
                size = GlassPillSize.Compact,
                tone = if (state.editMode) GlassPillTone.Accent else GlassPillTone.Subtle,
            )
        }
    }
    if (state.canWrite) {
        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassPill(
                label = if (state.busy) "处理中…" else "添加图片",
                leadingIcon = Icons.Rounded.AddPhotoAlternate,
                onClick = actions.onImport,
                enabled = !state.busy,
                modifier = Modifier.weight(1f),
                size = GlassPillSize.Compact,
                tone = if (state.showDraw) GlassPillTone.Neutral else GlassPillTone.Accent,
            )
            if (state.showDraw) {
                GlassPill(
                    label = "画这一幕",
                    leadingIcon = Icons.Rounded.Image,
                    onClick = actions.onDraw,
                    enabled = !state.busy,
                    modifier = Modifier.weight(1f),
                    size = GlassPillSize.Compact,
                    tone = GlassPillTone.Accent,
                )
            }
        }
    }
}

private fun buildAlbumEntries(theater: TheaterResponse, sub: AlbumSubTab): List<GalleryEditableItem> {
    val pid = theater.project.id
    val bgFile = theater.bgImageFile
    val heroFile = theater.heroineAvatarFile
    val playerFile = theater.playerAvatarFile
    return if (sub == AlbumSubTab.SCENES) {
        theater.scenes.map { sc ->
            val ref = "scene:${sc.id}"
            GalleryEditableItem(
                projectId = pid,
                fullUrl = sc.fullUrl,
                thumbUrl = sc.thumbUrl.ifBlank { sc.fullUrl },
                title = sc.caption.ifBlank { "剧照" },
                subtitle = "${sc.style} · ${sc.framing}",
                sceneId = sc.id,
                isBackdrop = theater.bgEnabled && bgFile == ref,
                isHeroineAvatar = heroFile == ref,
                isPlayerAvatar = playerFile == ref,
            )
        }
    } else {
        theater.gallery.map { g ->
            GalleryEditableItem(
                projectId = pid,
                fullUrl = g.fullUrl,
                thumbUrl = g.thumbUrl.ifBlank { g.fullUrl },
                title = g.label.ifBlank { g.filename },
                subtitle = g.group,
                fileParam = g.filename,
                isBackdrop = theater.bgEnabled && bgFile == g.filename,
                isHeroineAvatar = heroFile == g.filename,
                isPlayerAvatar = playerFile == g.filename,
            )
        }
    }
}

@Composable
private fun StillTile(
    item: GalleryEditableItem,
    url: String,
    aspect: Float,
    editMode: Boolean,
    checked: Boolean,
    canEdit: Boolean,
    onClick: () -> Unit,
    onOpenEdit: () -> Unit,
) {
    val palette = LocalTheaterPalette.current
    val borderColor = if (checked) palette.accent else palette.hairline
    val borderWidth = if (checked) 1.5.dp else 0.8.dp
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(aspect)
            .pressScale(
                onClick = onClick,
                onLongClick = if (editMode || !canEdit) null else onOpenEdit,
                onLongClickLabel = "编辑图片",
            )
            .clip(RoundedCornerShape(16.dp))
            .background(palette.cardFill)
            .border(borderWidth, borderColor, RoundedCornerShape(16.dp)),
    ) {
        AsyncImage(
            model = url,
            contentDescription = item.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Row(
            modifier = Modifier.align(Alignment.TopStart).padding(7.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (item.isBackdrop) GlassBadge("底图", strong = true)
            if (item.isHeroineAvatar) GlassBadge("女主", strong = true)
            if (item.isPlayerAvatar) GlassBadge("我", strong = true)
        }
        if (editMode) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(7.dp)
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(if (checked) palette.accent else palette.bgAlpha(0.62f))
                    .border(1.dp, if (checked) palette.accent else palette.ink.copy(alpha = 0.5f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (checked) {
                    Icon(Icons.Rounded.Check, "已选中", Modifier.size(15.dp), tint = palette.inkOnAccent)
                }
            }
        } else if (canEdit) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .pressScale(onClick = onOpenEdit, pressedScale = 0.88f)
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(palette.bgAlpha(0.64f))
                    .border(0.6.dp, palette.cardBorder, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.MoreHoriz, "编辑图片", Modifier.size(16.dp), tint = palette.ink)
            }
        }
        if (item.title.isNotBlank()) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, palette.bgAlpha(0.78f))))
                    .padding(horizontal = 9.dp, vertical = 6.dp),
            ) {
                Text(
                    text = item.title,
                    color = palette.ink,
                    fontSize = 11.sp,
                    fontStyle = FontStyle.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
