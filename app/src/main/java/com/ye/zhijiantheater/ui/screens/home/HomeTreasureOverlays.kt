package com.ye.zhijiantheater.ui.screens.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.model.NovelSummary
import com.ye.zhijiantheater.data.vault.SavedQuote
import com.ye.zhijiantheater.data.vault.SavedStill
import com.ye.zhijiantheater.data.vault.VaultImageTarget
import com.ye.zhijiantheater.ui.components.LocalDisguiseActive
import com.ye.zhijiantheater.ui.components.twoFingerSwipeDownDisguise
import com.ye.zhijiantheater.ui.designsystem.glass.AccessibleGlassIconButton
import com.ye.zhijiantheater.ui.designsystem.glass.GlassBadge
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillTone
import com.ye.zhijiantheater.ui.designsystem.glass.SheetActionTone
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterActionSheet
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterFullScreenDialog
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterSheetAction
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterSheetActionGroup
import com.ye.zhijiantheater.ui.designsystem.glass.glassPanelSurface
import com.ye.zhijiantheater.ui.screens.treasury.GalleryDeleteConfirmDialog
import com.ye.zhijiantheater.ui.screens.treasury.GalleryEditCallbacks
import com.ye.zhijiantheater.ui.screens.treasury.GalleryEditableItem
import com.ye.zhijiantheater.ui.screens.treasury.GalleryImageEditSheet
import com.ye.zhijiantheater.ui.screens.treasury.GalleryRenameDialog
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.TheaterFonts

internal data class HomeTreasureModals(
    val quote: SavedQuote? = null,
    val still: SavedStill? = null,
    val editing: GalleryEditableItem? = null,
    val renaming: GalleryEditableItem? = null,
    val deleting: GalleryEditableItem? = null,
)

@Composable
internal fun HomeTreasureModalsHost(
    modals: HomeTreasureModals,
    exportBusy: Boolean,
    actions: HomeActions,
    onModalsChange: (HomeTreasureModals) -> Unit,
    onStillsChanged: () -> Unit,
) {
    fun callbacksFor(item: GalleryEditableItem, closePreview: Boolean = false) = GalleryEditCallbacks(
        onSetBackdrop = {
            actions.gallery.setBackdrop(item.projectId, item.fileParam, item.sceneId) {
                if (closePreview) onModalsChange(modals.copy(still = null))
                onStillsChanged()
            }
        },
        onSetHeroineAvatar = {
            actions.gallery.setRoleAvatar(item.projectId, item.fileParam, item.sceneId, true) {
                if (closePreview) onModalsChange(modals.copy(still = null))
                onStillsChanged()
            }
        },
        onSetPlayerAvatar = {
            actions.gallery.setRoleAvatar(item.projectId, item.fileParam, item.sceneId, false) {
                if (closePreview) onModalsChange(modals.copy(still = null))
                onStillsChanged()
            }
        },
        onRename = { onModalsChange(modals.copy(editing = null, renaming = item)) },
        onSaveAlbum = { actions.gallery.saveImageToSystemAlbum(item.fullUrl, item.title) },
        onDelete = { onModalsChange(modals.copy(editing = null, deleting = item)) },
    )
    modals.quote?.let { row ->
        QuotePreview(
            row = row,
            busy = exportBusy,
            onDismiss = { onModalsChange(modals.copy(quote = null)) },
            onExport = { actions.vault.exportHomeQuote(row) },
        )
    }
    modals.still?.let { row ->
        val editable = row.toEditableItem()
        TreasurePreviewDialog(onDismiss = { onModalsChange(modals.copy(still = null)) }) {
            HomeStillPreviewBody(
                row = row,
                resolvedUrl = actions.resolveUrl(row.path),
                callbacks = callbacksFor(editable, closePreview = true),
                onDismiss = { onModalsChange(modals.copy(still = null)) },
            )
        }
    }
    modals.editing?.let { item ->
        GalleryImageEditSheet(
            item = item,
            resolvedThumbUrl = actions.resolveUrl(item.thumbUrl),
            callbacks = callbacksFor(item),
            onDismiss = { onModalsChange(modals.copy(editing = null)) },
        )
    }
    modals.renaming?.let { item ->
        GalleryRenameDialog(
            initialTitle = item.title,
            onConfirm = { next ->
                val updatedStill = modals.still?.let { cur ->
                    if (cur.path == item.fullUrl) cur.copy(caption = next) else cur
                }
                onModalsChange(modals.copy(renaming = null, still = updatedStill))
                actions.gallery.renameImage(item.projectId, item.fileParam, item.sceneId, next) {
                    onStillsChanged()
                }
            },
            onDismiss = { onModalsChange(modals.copy(renaming = null)) },
        )
    }
    modals.deleting?.let { item ->
        GalleryDeleteConfirmDialog(
            count = 1,
            singleTitle = item.title,
            onConfirm = {
                onModalsChange(modals.copy(deleting = null))
                val target = VaultImageTarget(item.fileParam.orEmpty(), item.sceneId.orEmpty())
                actions.gallery.deleteImages(item.projectId, listOf(target)) {
                    if (modals.still?.path == item.fullUrl) {
                        onModalsChange(modals.copy(deleting = null, still = null))
                    }
                    onStillsChanged()
                }
            },
            onDismiss = { onModalsChange(modals.copy(deleting = null)) },
        )
    }
}

@Composable
private fun TreasurePreviewDialog(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val disguised = LocalDisguiseActive.current
    LaunchedEffect(disguised) {
        if (disguised) onDismiss()
    }
    if (disguised) return
    val p = LocalTheaterPalette.current
    TheaterFullScreenDialog(
        onDismissRequest = onDismiss,
        dismissOnBackPress = true,
    ) {
        Box(
            modifier = Modifier.fillMaxSize().twoFingerSwipeDownDisguise(),
            contentAlignment = Alignment.Center,
        ) {
            Spacer(
                modifier = Modifier
                    .matchParentSize()
                    .background(p.scrim(0.56f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClickLabel = "关闭预览",
                        onClick = onDismiss,
                    ),
            )
            Box(
                modifier = Modifier
                    .safeDrawingPadding()
                    .padding(horizontal = 20.dp, vertical = 16.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
            ) { content() }
        }
    }
}

@Composable
private fun QuotePreview(row: SavedQuote, busy: Boolean, onDismiss: () -> Unit, onExport: () -> Unit) {
    val p = LocalTheaterPalette.current
    TreasurePreviewDialog(onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 420.dp)
                .aspectRatio(3f / 4f)
                .glassPanelSurface(
                    shape = RoundedCornerShape(24.dp),
                    fill = p.sheetBg,
                    borderColor = p.cardBorderActive.copy(alpha = 0.45f),
                    topGlint = p.topGlint,
                    glintInset = 22.dp,
                )
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlassBadge("精装书摘 · 3:4", strong = true)
                AccessibleGlassIconButton(
                    icon = Icons.Rounded.Close,
                    contentDescription = "关闭预览",
                    onClick = onDismiss,
                    showCircleBackdrop = true,
                    iconSize = 18.dp,
                    visualSize = 32.dp,
                )
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                Text(
                    text = row.quote.text,
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    color = p.ink,
                    fontFamily = TheaterFonts.serif,
                    fontSize = 18.sp,
                    lineHeight = 30.sp,
                    fontStyle = FontStyle.Normal,
                )
            }
            Text(
                text = "— ${row.quote.speaker.ifBlank { "书摘" }}《${row.title}》",
                color = p.inkSecondary,
                fontSize = 13.sp,
                fontStyle = FontStyle.Normal,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                GlassPill("合上", onDismiss, tone = GlassPillTone.Subtle)
                GlassPill(if (busy) "保存中…" else "存书摘图", onExport, enabled = !busy, tone = GlassPillTone.Accent)
            }
        }
    }
}

@Composable
internal fun HomeTreasureBookPickerSheet(
    visible: Boolean,
    books: List<NovelSummary>,
    lastProjectId: String,
    onDismiss: () -> Unit,
    onSelect: (NovelSummary) -> Unit,
) {
    TheaterActionSheet(
        visible = visible,
        title = "选择要添加图片的书目",
        subtitle = "导入后可随时设为该书底图、女主头像或我的头像",
        onDismiss = onDismiss,
    ) {
        TheaterSheetActionGroup(
            title = "书架藏书",
            actions = books.map { book ->
                val isRecent = book.id == lastProjectId
                TheaterSheetAction(
                    icon = Icons.AutoMirrored.Rounded.MenuBook,
                    label = book.title.ifBlank { book.name },
                    subtitle = book.heroineName.takeIf(String::isNotBlank)?.let { "主角 · $it" }.orEmpty(),
                    trailing = if (isRecent) "最近阅读" else null,
                    tone = if (isRecent) SheetActionTone.Accent else SheetActionTone.Default,
                    onClick = { onSelect(book) },
                )
            },
        )
    }
}
