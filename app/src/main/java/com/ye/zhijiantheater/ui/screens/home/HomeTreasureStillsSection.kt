package com.ye.zhijiantheater.ui.screens.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ye.zhijiantheater.data.vault.SavedStill
import com.ye.zhijiantheater.ui.designsystem.glass.AccessibleGlassIconButton
import com.ye.zhijiantheater.ui.designsystem.glass.GlassEmptyState
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillSize
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillTone
import com.ye.zhijiantheater.ui.designsystem.glass.pressScale
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.TheaterFonts

internal data class StillGroupActions(
    val resolveUrl: (String) -> String,
    val onPreview: (SavedStill) -> Unit,
    val onOpenEdit: (SavedStill) -> Unit,
    val onToggleGroup: (String) -> Unit,
    val onToggleAll: (Boolean) -> Unit,
    val onImportGeneral: (() -> Unit)?,
    val onImportForBook: ((String) -> Unit)?,
    val onOpenCard: ((String) -> Unit)? = null,
)

internal fun LazyListScope.homeStillGroupsContent(
    groups: List<StillBookGroup>,
    expandedKeys: Set<String>,
    galleryBusy: Boolean,
    actions: StillGroupActions,
) {
    if (actions.onImportGeneral != null) {
        item(key = "home-still-import") {
            GlassPill(
                label = if (galleryBusy) "导入中…" else "添加图片",
                leadingIcon = Icons.Rounded.AddPhotoAlternate,
                onClick = actions.onImportGeneral,
                enabled = !galleryBusy,
                tone = GlassPillTone.Accent,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
    if (groups.isEmpty()) {
        item(key = "home-still-empty") {
            val hint = if (actions.onImportGeneral != null) {
                "点上方「添加图片」从手机相册导入立绘或底图，支持设为底图与头像。"
            } else {
                "书封与收藏的剧照会在这里按书归纳相聚。"
            }
            GlassEmptyState("等一幕值得回望的风景", hint)
        }
        return
    }
    if (groups.size > 1) {
        val totalCount = groups.sumOf { it.stills.size }
        val allExpanded = HomeShelfLogic.allStillGroupsExpanded(groups, expandedKeys)
        item(key = "home-still-summary") {
            HomeStillGroupSummaryBar(
                bookCount = groups.size,
                photoCount = totalCount,
                allExpanded = allExpanded,
                onToggleAll = { actions.onToggleAll(!allExpanded) },
            )
        }
    }
    groups.forEach { group ->
        val expanded = group.groupKey in expandedKeys
        val thumbStill = group.stills.firstOrNull { it.isBackdrop } ?: group.stills.firstOrNull()
        val quickImport = actions.onImportForBook?.takeIf { group.projectId.isNotBlank() && !galleryBusy }
        val openCard = actions.onOpenCard?.takeIf { group.projectId.isNotBlank() }
        item(key = "still-group-header:${group.groupKey}") {
            HomeStillBookHeader(
                title = group.title,
                count = group.stills.size,
                thumbUrl = thumbStill?.let { actions.resolveUrl(it.path) }.orEmpty(),
                expanded = expanded,
                onToggle = { actions.onToggleGroup(group.groupKey) },
                onOpenCard = openCard?.let { fn -> { fn(group.projectId) } },
                onAddPhoto = quickImport?.let { fn -> { fn(group.projectId) } },
            )
        }
        if (expanded) {
            if (group.stills.isEmpty()) {
                item(key = "still-empty:${group.groupKey}") {
                    HomeStillBookEmptyHint(
                        hasImport = quickImport != null,
                        onOpenCard = openCard?.let { fn -> { fn(group.projectId) } },
                        onAddPhoto = quickImport?.let { fn -> { fn(group.projectId) } },
                    )
                }
            } else {
                val pairs = group.stills.chunked(2)
                items(
                    items = pairs,
                    key = { pair -> "still-row:${group.groupKey}:${pair.joinToString("|") { it.path }}" },
                ) { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        pair.forEach { row ->
                            HomeStillGridCard(
                                row = row,
                                resolvedUrl = actions.resolveUrl(row.path),
                                onPreview = { actions.onPreview(row) },
                                onOpenEdit = { actions.onOpenEdit(row) },
                                modifier = Modifier.weight(1f),
                                showBookTitle = false,
                            )
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeStillGroupSummaryBar(
    bookCount: Int,
    photoCount: Int,
    allExpanded: Boolean,
    onToggleAll: () -> Unit,
) {
    val p = LocalTheaterPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "按书归纳 · $bookCount 本 · 共 $photoCount 张",
            color = p.muted,
            fontSize = 12.sp,
            fontStyle = FontStyle.Normal,
        )
        GlassPill(
            label = if (allExpanded) "全部收起" else "全部展开",
            onClick = onToggleAll,
            size = GlassPillSize.Compact,
            tone = GlassPillTone.Subtle,
        )
    }
}

@Composable
private fun HomeStillBookHeader(
    title: String,
    count: Int,
    thumbUrl: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    onOpenCard: (() -> Unit)?,
    onAddPhoto: (() -> Unit)?,
) {
    val p = LocalTheaterPalette.current
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(200),
        label = "stillGroupChevron",
    )
    val headerShape = RoundedCornerShape(18.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(onClick = onToggle, pressedScale = 0.985f)
            .clip(headerShape)
            .background(if (expanded) p.cardFillActive else p.card, headerShape)
            .border(
                width = 0.5.dp,
                color = if (expanded) p.cardBorderActive.copy(alpha = 0.55f) else p.hairline.copy(alpha = 0.45f),
                shape = headerShape,
            )
            .padding(start = 12.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (thumbUrl.isNotBlank()) {
            AsyncImage(
                model = thumbUrl,
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(p.surface)
                    .border(0.5.dp, p.hairline.copy(alpha = 0.5f), RoundedCornerShape(10.dp)),
            )
        } else {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(p.surface)
                    .border(0.5.dp, p.hairline.copy(alpha = 0.5f), RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.AutoMirrored.Rounded.MenuBook, null, tint = p.muted, modifier = Modifier.size(18.dp))
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "《$title》",
                color = p.ink,
                fontFamily = TheaterFonts.serif,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                fontStyle = FontStyle.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "$count 张图片 · " + if (expanded) "点此收起" else "点此展开",
                color = p.muted,
                fontSize = 11.5.sp,
                fontStyle = FontStyle.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (onOpenCard != null) {
            GlassPill(
                label = "人设卡",
                onClick = onOpenCard,
                leadingIcon = Icons.Rounded.Description,
                size = GlassPillSize.Compact,
                tone = GlassPillTone.Subtle,
            )
        }
        if (onAddPhoto != null) {
            AccessibleGlassIconButton(
                icon = Icons.Rounded.Add,
                contentDescription = "向《$title》添加图片",
                onClick = onAddPhoto,
                showCircleBackdrop = true,
                iconSize = 17.dp,
                touchSize = 44.dp,
                visualSize = 30.dp,
            )
        }
        Icon(
            imageVector = Icons.Rounded.ExpandMore,
            contentDescription = if (expanded) "收起" else "展开",
            tint = if (expanded) p.accent else p.muted,
            modifier = Modifier
                .size(20.dp)
                .graphicsLayer { rotationZ = rotation },
        )
    }
}

@Composable
private fun HomeStillBookEmptyHint(
    hasImport: Boolean,
    onOpenCard: (() -> Unit)?,
    onAddPhoto: (() -> Unit)?,
) {
    val p = LocalTheaterPalette.current
    val hintShape = RoundedCornerShape(16.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(hintShape)
            .background(p.card, hintShape)
            .border(0.5.dp, p.hairline.copy(alpha = 0.45f), hintShape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = if (hasImport) "这本书还没有配图，可随时添图或直接查看人设卡。" else "这本书暂无配图，可直接查看人设卡设定。",
            color = p.muted,
            fontSize = 12.sp,
            fontStyle = FontStyle.Normal,
            modifier = Modifier.weight(1f),
        )
        if (onOpenCard != null) {
            GlassPill("看人设", onOpenCard, size = GlassPillSize.Compact, tone = GlassPillTone.Accent)
        } else if (onAddPhoto != null) {
            GlassPill("添图", onAddPhoto, size = GlassPillSize.Compact, tone = GlassPillTone.Accent)
        }
    }
}
