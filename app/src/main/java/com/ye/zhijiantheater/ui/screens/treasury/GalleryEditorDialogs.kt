package com.ye.zhijiantheater.ui.screens.treasury

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Face
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ye.zhijiantheater.ui.designsystem.glass.GlassBadge
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillSize
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillTone
import com.ye.zhijiantheater.ui.designsystem.glass.SheetActionTone
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterActionSheet
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterConfirmDialog
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterGlassDialog
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterSheetAction
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterSheetActionGroup
import com.ye.zhijiantheater.ui.designsystem.glass.glassPanelSurface
import com.ye.zhijiantheater.ui.designsystem.glass.theaterOutlinedTextFieldColors
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

data class GalleryEditableItem(
    val projectId: String,
    val fullUrl: String,
    val thumbUrl: String,
    val title: String,
    val subtitle: String = "",
    val fileParam: String? = null,
    val sceneId: String? = null,
    val isBackdrop: Boolean = false,
    val isHeroineAvatar: Boolean = false,
    val isPlayerAvatar: Boolean = false,
) {
    val canMutate: Boolean get() = !fileParam.isNullOrBlank() || !sceneId.isNullOrBlank()
    val stableId: String get() = sceneId?.takeIf(String::isNotBlank)?.let { "sc:$it" }
        ?: fileParam?.takeIf(String::isNotBlank)?.let { "file:$it" }
        ?: "url:$fullUrl"
}

data class GalleryEditCallbacks(
    val onSetBackdrop: () -> Unit,
    val onSetHeroineAvatar: () -> Unit,
    val onSetPlayerAvatar: () -> Unit,
    val onRename: () -> Unit,
    val onSaveAlbum: () -> Unit,
    val onDelete: () -> Unit,
    val onRegenerate: (() -> Unit)? = null,
)

@Composable
internal fun GalleryImageEditSheet(
    item: GalleryEditableItem,
    resolvedThumbUrl: String,
    callbacks: GalleryEditCallbacks,
    onDismiss: () -> Unit,
) {
    val p = LocalTheaterPalette.current
    fun take(block: () -> Unit) {
        onDismiss()
        block()
    }
    TheaterActionSheet(
        visible = true,
        title = item.title.ifBlank { "编辑图片" },
        subtitle = item.subtitle.ifBlank { "设置用途、编辑名称或管理图库" },
        onDismiss = onDismiss,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .glassPanelSurface(
                    shape = RoundedCornerShape(16.dp),
                    fill = p.cardFill,
                    borderColor = p.cardBorder,
                    topGlint = Color.Transparent,
                )
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AsyncImage(
                model = resolvedThumbUrl,
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(58.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(p.bg)
                    .border(0.6.dp, p.hairline, RoundedCornerShape(11.dp)),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    text = item.title.ifBlank { "未命名图片" },
                    color = p.ink,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontStyle = FontStyle.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (item.isBackdrop) GlassBadge("当前底图", strong = true)
                    if (item.isHeroineAvatar) GlassBadge("女主头像", strong = true)
                    if (item.isPlayerAvatar) GlassBadge("我的头像", strong = true)
                    if (!item.isBackdrop && !item.isHeroineAvatar && !item.isPlayerAvatar) {
                        Text(
                            text = if (item.sceneId != null) "剧照素材" else "画廊原图",
                            color = p.muted,
                            fontSize = 12.sp,
                            fontStyle = FontStyle.Normal,
                        )
                    }
                }
            }
        }
        if (item.canMutate) {
            TheaterSheetActionGroup(
                title = "设为",
                actions = listOf(
                    TheaterSheetAction(
                        icon = Icons.Rounded.Wallpaper,
                        label = if (item.isBackdrop) "已设为剧场底图" else "设为剧场底图",
                        subtitle = "同步更新本书电影底图并开启全屏沉浸展示",
                        tone = if (item.isBackdrop) SheetActionTone.Accent else SheetActionTone.Default,
                        onClick = { take(callbacks.onSetBackdrop) },
                    ),
                    TheaterSheetAction(
                        icon = Icons.Rounded.Face,
                        label = if (item.isHeroineAvatar) "已设为女主头像" else "设为女主头像",
                        subtitle = "应用于气泡头像与书架人物立绘",
                        tone = if (item.isHeroineAvatar) SheetActionTone.Accent else SheetActionTone.Default,
                        onClick = { take(callbacks.onSetHeroineAvatar) },
                    ),
                    TheaterSheetAction(
                        icon = Icons.Rounded.Person,
                        label = if (item.isPlayerAvatar) "已设为我的头像" else "设为我的头像",
                        subtitle = "应用于玩家对话气泡头像",
                        tone = if (item.isPlayerAvatar) SheetActionTone.Accent else SheetActionTone.Default,
                        onClick = { take(callbacks.onSetPlayerAvatar) },
                    ),
                ),
            )
        }
        TheaterSheetActionGroup(
            title = "编辑与管理",
            actions = buildList {
                if (item.canMutate) {
                    add(
                        TheaterSheetAction(
                            icon = Icons.Rounded.Edit,
                            label = "修改名称 / 备注",
                            subtitle = "自定义这张图片在图库中的展示标题",
                            onClick = { take(callbacks.onRename) },
                        ),
                    )
                }
                add(
                    TheaterSheetAction(
                        icon = Icons.Rounded.Download,
                        label = "保存高清原图到手机相册",
                        subtitle = "导出至系统相册 Pictures/指尖剧场",
                        onClick = { take(callbacks.onSaveAlbum) },
                    ),
                )
                callbacks.onRegenerate?.let { regen ->
                    add(
                        TheaterSheetAction(
                            icon = Icons.Rounded.Refresh,
                            label = "重画这一幕",
                            subtitle = "沿用本幕上下文重新绘制一张剧照",
                            onClick = { take(regen) },
                        ),
                    )
                }
            },
        )
        if (item.canMutate) {
            TheaterSheetActionGroup(
                actions = listOf(
                    TheaterSheetAction(
                        icon = Icons.Rounded.DeleteOutline,
                        label = "删除这张图片",
                        subtitle = "若正在用作底图或头像，将自动安全清空引用",
                        tone = SheetActionTone.Danger,
                        onClick = { take(callbacks.onDelete) },
                    ),
                ),
            )
        }
    }
}

@Composable
internal fun GalleryRenameDialog(
    initialTitle: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var draft by remember(initialTitle) { mutableStateOf(initialTitle) }
    TheaterGlassDialog(
        title = "修改图片名称",
        subtitle = "最多 60 字，将显示在图库卡片与预览顶部",
        onDismiss = onDismiss,
        imeAware = true,
        footer = {
            GlassPill("取消", onDismiss, tone = GlassPillTone.Subtle, size = GlassPillSize.Compact)
            GlassPill(
                label = "保存",
                onClick = { onConfirm(draft.trim()) },
                enabled = draft.trim().isNotBlank(),
                tone = GlassPillTone.Accent,
                size = GlassPillSize.Compact,
            )
        },
    ) {
        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it.take(60) },
            placeholder = { Text("例如：雨夜窗边、雪天合影…", fontSize = 13.sp, fontStyle = FontStyle.Normal) },
            textStyle = LocalTextStyle.current.copy(fontStyle = FontStyle.Normal),
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            colors = theaterOutlinedTextFieldColors(),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(2.dp))
    }
}

@Composable
internal fun GalleryDeleteConfirmDialog(
    count: Int,
    singleTitle: String = "",
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val title = if (count > 1) "确认删除选中的 $count 张图片？" else "确认删除这张图片？"
    val body = if (count > 1) {
        "所选图片将从图库移除；如果包含当前底图或头像，会自动安全回退，不影响剧情与存档。"
    } else {
        val name = singleTitle.ifBlank { "这张图片" }
        "「$name」将从图库移除（Mac 角色画廊原图会安全移至回收站）；若正在用作底图或头像，将自动清空引用。"
    }
    TheaterConfirmDialog(
        title = title,
        message = body,
        confirmLabel = if (count > 1) "删除 $count 张" else "确认删除",
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        dismissLabel = "保留",
        tone = SheetActionTone.Danger,
    )
}
