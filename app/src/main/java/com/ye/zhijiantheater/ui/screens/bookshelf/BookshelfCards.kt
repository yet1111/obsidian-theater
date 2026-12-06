package com.ye.zhijiantheater.ui.screens.bookshelf

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CollectionsBookmark
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.size.Scale
import com.ye.zhijiantheater.data.model.NovelSummary
import com.ye.zhijiantheater.ui.components.*
import com.ye.zhijiantheater.ui.designsystem.glass.*
import com.ye.zhijiantheater.ui.screens.home.*
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.TheaterFonts
import com.ye.zhijiantheater.ui.theme.TheaterUiColors

/**
 * 影院级续读 Hero 卡片：
 * 去除冗余描边药丸，让 2K 封面完整呼吸；底部柔和暗部渐变承接思源宋体大书名与唯一强调操作。
 */
@Composable
internal fun ContinueReadingCard(novel: NovelSummary, resolveUrl: (String) -> String, onContinue: () -> Unit) {
    val p = LocalTheaterPalette.current
    val ratio = if (LocalConfiguration.current.screenHeightDp < 720) 1.95f else 1.72f
    val shape = RoundedCornerShape(22.dp)
    val hasArtwork = novel.coverBgUrl.isNotBlank() || novel.heroineAvatarUrl.isNotBlank()
    val titleColor = if (hasArtwork) TheaterUiColors.lightboxInk else p.ink
    val subColor = if (hasArtwork) TheaterUiColors.lightboxMuted else p.inkSecondary
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(ratio)
            .pressScale(onClick = onContinue, pressedScale = 0.985f)
            .clip(shape)
            .background(p.card),
    ) {
        CoverArtwork(novel, resolveUrl, Modifier.matchParentSize(), hero = true)
        Row(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = novel.title.ifBlank { novel.name },
                    style = TextStyle(
                        color = titleColor,
                        fontFamily = TheaterFonts.serif,
                        fontSize = 22.sp,
                        lineHeight = 28.sp,
                        fontWeight = FontWeight.Bold,
                        fontStyle = FontStyle.Normal,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val chapter = novel.suggestedChapterTitle.ifBlank { novel.stageLabel }
                if (chapter.isNotBlank()) {
                    Text(
                        text = chapter,
                        color = subColor,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        fontStyle = FontStyle.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (novel.stopPoint.isNotBlank()) {
                    Text(
                        text = novel.stopPoint,
                        color = subColor.copy(alpha = 0.90f),
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                        fontStyle = FontStyle.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            val btnFill = if (hasArtwork) TheaterUiColors.lightboxInk else p.accent
            val btnInk = if (hasArtwork) TheaterUiColors.lightboxBg else p.inkOnAccent
            Row(
                modifier = Modifier
                    .heightIn(min = 38.dp)
                    .clip(CircleShape)
                    .background(btnFill, CircleShape)
                    .padding(start = 15.dp, end = 11.dp, top = 7.dp, bottom = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = "继续",
                    color = btnInk,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontStyle = FontStyle.Normal,
                )
                Icon(Icons.Rounded.PlayArrow, null, Modifier.size(16.dp), tint = btnInk)
            }
        }
    }
}

@Composable
private fun CoverArtwork(novel: NovelSummary, resolveUrl: (String) -> String, modifier: Modifier, hero: Boolean = false) {
    val p = LocalTheaterPalette.current
    val path = novel.coverBgUrl.ifBlank { novel.heroineAvatarUrl }
    Box(
        modifier
            .background(Brush.verticalGradient(listOf(p.elev, p.card, p.bgBottom)))
            .drawWithCache {
                val veil = if (hero && path.isNotBlank()) {
                    Brush.verticalGradient(
                        0f to p.scrim(0.06f),
                        0.45f to p.scrim(0.32f),
                        0.78f to p.scrim(0.68f),
                        1f to p.scrim(0.84f),
                    )
                } else if (path.isNotBlank()) {
                    Brush.verticalGradient(0f to p.scrim(0.04f), 0.72f to p.scrim(0.02f), 1f to p.scrim(0.18f))
                } else {
                    Brush.verticalGradient(listOf(p.card, p.card))
                }
                onDrawWithContent {
                    drawContent()
                    drawRect(veil)
                }
            },
    ) {
        if (path.isNotBlank()) {
            val width = if (hero) 2160 else displayPixelSize().width / 3
            val target = DisplayImageQualityLogic.shelfCoverDecodeSize(width)
            val preview = cinemaPreviewArtwork()
            AsyncImage(
                model = displayImageRequest(resolveUrl(path), target, Scale.FILL, 220),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                placeholder = preview,
                error = preview,
                contentScale = ContentScale.Crop,
            )
        }
    }
}

internal data class BookMenuActions(
    val pin: () -> Unit,
    val treasure: () -> Unit,
    val export: () -> Unit,
    val delete: () -> Unit,
    val rename: (() -> Unit)? = null,
)

internal data class BookRowEntry(
    val novel: NovelSummary,
    val badge: ShelfBadgeKind?,
    val pinned: Boolean,
    val onClick: () -> Unit,
    val menu: BookMenuActions,
)

/** 列表模式采用 iOS Dark Grouped Inset 单容器分组，去除逐行硬白外框，以缩进发丝线隔开。 */
@Composable
internal fun NovelBookGroupedList(
    entries: List<BookRowEntry>,
    resolveUrl: (String) -> String,
    header: String,
) {
    GroupedInsetSection(header = header, cornerRadius = 20.dp) {
        entries.forEachIndexed { index, entry ->
            NovelBookListRow(entry, resolveUrl)
            if (index < entries.lastIndex) {
                GroupedInsetDivider(startInset = 82.dp, endInset = 14.dp)
            }
        }
    }
}

@Composable
private fun NovelBookListRow(entry: BookRowEntry, resolveUrl: (String) -> String) {
    val p = LocalTheaterPalette.current
    val novel = entry.novel
    var expanded by remember(novel.id) { mutableStateOf(false) }
    val title = novel.title.ifBlank { novel.name }
    val subtitle = novel.suggestedChapterTitle.ifBlank { novel.stageLabel }.ifBlank { novel.stopPoint }
    val thumbShape = RoundedCornerShape(10.dp)

    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pressScale(
                    onClick = entry.onClick,
                    pressedScale = 0.985f,
                    pressedAlpha = 0.90f,
                    onLongClick = { expanded = true },
                    onLongClickLabel = "书目操作",
                )
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(54.dp, 74.dp)
                    .clip(thumbShape)
                    .border(0.5.dp, p.hairline.copy(alpha = 0.55f), thumbShape),
            ) {
                CoverArtwork(novel, resolveUrl, Modifier.matchParentSize())
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = title,
                        modifier = Modifier.weight(1f),
                        color = p.ink,
                        fontFamily = TheaterFonts.serif,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontStyle = FontStyle.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (entry.badge != null) {
                        Spacer(Modifier.width(8.dp))
                        ShelfCoverBadge(entry.badge)
                    }
                }
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        color = p.dialogue,
                        fontSize = 12.5.sp,
                        fontStyle = FontStyle.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = novel.stopPoint.ifBlank { "点击推门进入剧场" },
                    color = p.inkSecondary,
                    fontSize = 12.5.sp,
                    fontStyle = FontStyle.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(Icons.Rounded.ChevronRight, null, Modifier.size(18.dp), tint = p.muted.copy(alpha = 0.72f))
        }
        BookContextSheet(expanded, title, subtitle, entry.pinned, entry.menu) { expanded = false }
    }
}

/** 网格封面书卡（柔和圆角与克制轮廓，徽章严守 >= 11sp 下限）。 */
@Composable
internal fun NovelBookGridCard(
    entry: BookRowEntry,
    resolveUrl: (String) -> String,
) {
    val p = LocalTheaterPalette.current
    val novel = entry.novel
    var expanded by remember(novel.id) { mutableStateOf(false) }
    val title = novel.title.ifBlank { novel.name }
    val subtitle = novel.suggestedChapterTitle.ifBlank { novel.stageLabel }.ifBlank { novel.stopPoint }
    val coverShape = RoundedCornerShape(14.dp)

    Box {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .pressScale(
                    onClick = entry.onClick,
                    pressedScale = 0.975f,
                    pressedAlpha = 0.90f,
                    onLongClick = { expanded = true },
                    onLongClickLabel = "书目操作",
                ),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(3f / 4.15f)
                    .clip(coverShape)
                    .background(p.card),
            ) {
                CoverArtwork(novel, resolveUrl, Modifier.matchParentSize())
                if (entry.badge != null) {
                    ShelfCoverBadge(entry.badge, Modifier.align(Alignment.TopEnd).padding(6.dp))
                }
            }
            Text(
                text = title,
                color = p.ink,
                fontFamily = TheaterFonts.serif,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                fontStyle = FontStyle.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle.ifBlank { "点击继续阅读" },
                color = p.muted,
                fontSize = 11.5.sp,
                fontStyle = FontStyle.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        BookContextSheet(expanded, title, subtitle, entry.pinned, entry.menu) { expanded = false }
    }
}

@Composable
private fun BookContextSheet(
    visible: Boolean,
    title: String,
    subtitle: String,
    pinned: Boolean,
    menu: BookMenuActions,
    onDismiss: () -> Unit,
) {
    TheaterActionSheet(
        visible = visible,
        title = title,
        subtitle = subtitle.ifBlank { "书目操作" },
        onDismiss = onDismiss,
    ) {
        fun take(action: () -> Unit) {
            onDismiss()
            action()
        }
        TheaterSheetActionGroup(
            title = "书目操作",
            actions = buildList {
                menu.rename?.let { onRename ->
                    add(
                        TheaterSheetAction(
                            icon = Icons.Rounded.Edit,
                            label = "修改书名",
                            subtitle = "修改书架、阅读顶栏与珍藏显示的书名",
                            onClick = { take(onRename) },
                        ),
                    )
                }
                add(
                    TheaterSheetAction(
                        icon = Icons.Rounded.PushPin,
                        label = if (pinned) "取消置顶" else "置顶书目",
                        subtitle = if (pinned) "恢复默认排序位置" else "在置顶优先排序下靠前展示",
                        onClick = { take(menu.pin) },
                    ),
                )
                add(
                    TheaterSheetAction(
                        icon = Icons.Rounded.CollectionsBookmark,
                        label = "查看珍藏",
                        subtitle = "浏览已收藏的摘句、剧照与封卷卡",
                        onClick = { take(menu.treasure) },
                    ),
                )
                add(
                    TheaterSheetAction(
                        icon = Icons.Rounded.IosShare,
                        label = "备份与导出",
                        subtitle = "打包书目数据或导出手稿",
                        onClick = { take(menu.export) },
                    ),
                )
            },
        )
        TheaterSheetActionGroup(
            actions = listOf(
                TheaterSheetAction(
                    icon = Icons.Rounded.DeleteOutline,
                    label = "删除书目",
                    subtitle = "移除本机书目、章节与关联珍藏",
                    tone = SheetActionTone.Danger,
                    onClick = { take(menu.delete) },
                ),
            ),
        )
    }
}

@Composable
private fun ShelfCoverBadge(badge: ShelfBadgeKind, modifier: Modifier = Modifier) {
    val p = LocalTheaterPalette.current
    val shape = RoundedCornerShape(7.dp)
    val bg = if (badge.accented) p.accent.copy(alpha = 0.92f) else p.bgAlpha(0.80f)
    val fg = if (badge.accented) p.inkOnAccent else p.inkSecondary
    Text(
        text = badge.label,
        color = fg,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        fontStyle = FontStyle.Normal,
        maxLines = 1,
        modifier = modifier
            .background(bg, shape)
            .then(if (badge.accented) Modifier else Modifier.border(0.5.dp, p.barBorder, shape))
            .padding(horizontal = 6.dp, vertical = 2.5.dp),
    )
}
