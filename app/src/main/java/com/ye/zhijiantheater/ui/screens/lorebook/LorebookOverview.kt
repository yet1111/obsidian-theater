package com.ye.zhijiantheater.ui.screens.lorebook

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.model.LocalLoreEntry
import com.ye.zhijiantheater.data.workspace.AppEdition
import com.ye.zhijiantheater.ui.LorebookLogic
import com.ye.zhijiantheater.ui.designsystem.glass.*
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.theaterOpticalGlass

@Composable
internal fun LoreOverviewRadarView(
    state: LorebookSheetState,
    actions: LorebookAction,
    onOpenAddCustom: () -> Unit,
    onEditCustom: (LocalLoreEntry) -> Unit,
    onRequestDeleteCustom: (LocalLoreEntry) -> Unit,
) {
    val palette = LocalTheaterPalette.current
    val lore = state.lore
    val nativeCards = lore?.cards.orEmpty()
    val filteredNative = remember(nativeCards, state.filter, state.searchQuery) {
        LorebookLogic.filterNativeCards(nativeCards, state.filter, state.searchQuery)
    }
    val filteredCustom = remember(state.localLoreEntries, state.searchQuery) {
        LorebookLogic.filterCustomEntries(state.localLoreEntries, state.searchQuery)
    }
    val showCustomSection = state.filter == "custom" ||
        (state.filter == "all" && filteredCustom.isNotEmpty())
    val showNativeSection = state.filter != "custom"

    GlassSheetScaffold(
        title = "世界书 · 设定与雷达", subtitle = state.novelTitle,
        headerTrailing = {
            GlassPill(label = "新增条目", leadingIcon = Icons.Rounded.Add,
                tone = GlassPillTone.Accent, onClick = onOpenAddCustom)
        },
    ) {
        // Unified Scrollable Content (radar + search + filters + cards scroll cleanly even when IME opens)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            LoreRadarSummaryStrip(
                lore = lore,
                customTotal = state.localLoreEntries.size,
                customEnabled = state.activeCustomLoreCount,
            )

            AnimatedVisibility(
                visible = state.pinnedLoreCardIds.isNotEmpty(),
                enter = fadeIn(tween(160)) + expandVertically(),
                exit = fadeOut(tween(140)) + shrinkVertically(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .theaterOpticalGlass(
                            shape = RoundedCornerShape(14.dp),
                            fill = palette.cardFillActive,
                            borderColor = palette.cardBorderActive,
                            topGlint = palette.topGlint,
                            glintInset = 12.dp,
                        )
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PushPin,
                        contentDescription = null,
                        tint = palette.dialogue,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = "已点名 ${state.pinnedLoreCardIds.size} 张设定卡，将在下一轮回复中重点参考",
                        color = palette.dialogue,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        fontStyle = FontStyle.Normal,
                    )
                }
            }

            LoreSearchBar(query = state.searchQuery, onQueryChange = actions.updateLoreSearchQuery)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                GlassPill(label = "全部", selected = state.filter == "all", onClick = { actions.setLoreFilter("all") })
                GlassPill(label = "已触发 (${lore?.hitCount ?: 0})", selected = state.filter == "hit", onClick = { actions.setLoreFilter("hit") })
                GlassPill(label = "防线规则", selected = state.filter == "guard", onClick = { actions.setLoreFilter("guard") })
                GlassPill(label = "世界背景", selected = state.filter == "background", onClick = { actions.setLoreFilter("background") })
                GlassPill(label = "手机补充 (${state.localLoreEntries.size})", selected = state.filter == "custom", onClick = { actions.setLoreFilter("custom") })
            }

            if (showCustomSection) {
                val customSub = if (AppEdition.isPublicEdition) {
                    "仅存本机 · 按关键词或常驻静默生效"
                } else {
                    "仅存本机 · 按关键词或常驻静默生效，不改动电脑项目目录"
                }
                GlassSectionHeader(title = "手机端补充世界书", subtitle = customSub)
                if (filteredCustom.isEmpty()) {
                    val emptyTitle = if (state.searchQuery.isBlank()) "还没有手机端补充条目" else "未找到匹配的补充条目"
                    val emptyBody = if (state.searchQuery.isBlank()) {
                        "适合随时记下新约定、人物习惯或地点细节；设好触发关键词（或开启常驻），发消息时自动融入上下文。"
                    } else {
                        "换个关键词试试，或直接新增一条补充世界书。"
                    }
                    GlassEmptyState(
                        icon = Icons.AutoMirrored.Rounded.MenuBook,
                        title = emptyTitle,
                        body = emptyBody,
                        actionLabel = "新增首条补充世界书",
                        onAction = onOpenAddCustom,
                    )
                } else {
                    filteredCustom.forEach { entry ->
                        LocalLoreEntryCard(
                            entry = entry,
                            onToggle = { actions.toggleLocalLoreEntry(entry.id) },
                            onEdit = { onEditCustom(entry) },
                            onDeleteClick = { onRequestDeleteCustom(entry) },
                        )
                    }
                }
            }

            if (showNativeSection) {
                if (showCustomSection) {
                    Spacer(Modifier.height(4.dp))
                }
                val nativeTitle = if (AppEdition.isPublicEdition) "作品内置世界书" else "项目原生世界书"
                val nativeSub = when {
                    lore != null && lore.totalCount > 0 && AppEdition.isPublicEdition ->
                        "按剧情阶段与关键词自动触发注入 · 冷却 ${lore.cooldownTurns} 轮"
                    lore != null && lore.totalCount > 0 ->
                        "由 .agents 钩子自动按阶段与关键词按需注入 · 冷却 ${lore.cooldownTurns} 轮"
                    AppEdition.isPublicEdition -> "随角色卡导入的内置世界书设定"
                    else -> "只读镜像电脑端「世界书/」目录"
                }
                GlassSectionHeader(title = nativeTitle, subtitle = nativeSub)
                when {
                    lore == null || nativeCards.isEmpty() -> {
                        val noLoreTitle = if (AppEdition.isPublicEdition) {
                            "当前作品尚未内置世界书设定"
                        } else {
                            "当前小说尚未配置原生世界书目录"
                        }
                        val noLoreBody = if (AppEdition.isPublicEdition) {
                            "你可以点上方「+ 新增条目」在手机端添加关键词触发或常驻世界书，立刻生效。"
                        } else {
                            "这部作品目前没有「世界书/index.json」设定卡。你可以点右上角「+ 新增条目」在手机端添加关键词触发或常驻世界书，一样立刻生效。"
                        }
                        GlassEmptyState(
                            icon = Icons.Rounded.AutoStories,
                            title = noLoreTitle,
                            body = noLoreBody,
                            actionLabel = "添加手机补充世界书",
                            onAction = onOpenAddCustom,
                        )
                    }
                    filteredNative.isEmpty() -> {
                        GlassEmptyState(icon = Icons.Rounded.Search, title = "当前筛选下暂无匹配设定卡", body = if (state.filter == "hit") {
                                "本局目前尚未命中任何世界书卡片；聊到对应场景或防线关键词时会自动点亮，也可切回「全部」手动点名参考。"
                            } else {
                                "尝试清空搜索词或切换其他分类查看全部设定卡。"
                            }, actionLabel = if (state.filter != "all" || state.searchQuery.isNotBlank()) "查看全部设定卡" else null, onAction = {
                                actions.updateLoreSearchQuery("")
                                actions.setLoreFilter("all")
                            })
                    }
                    else -> {
                        filteredNative.forEach { card ->
                            NativeLoreCard(
                                card = card,
                                isPinnedForNext = card.id in state.pinnedLoreCardIds,
                                onClick = { actions.openLoreEntryDetail(card) },
                                onTogglePin = { actions.togglePinNativeLoreForNextTurn(card) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LoreSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
) {
    val palette = LocalTheaterPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 42.dp)
            .theaterOpticalGlass(
                shape = RoundedCornerShape(14.dp),
                fill = palette.cardFill,
                borderColor = if (query.isNotBlank()) palette.cardBorderActive else palette.cardBorder,
                topGlint = palette.topGlint,
                glintInset = 12.dp,
            )
            .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Rounded.Search,
            contentDescription = null,
            tint = palette.accent,
            modifier = Modifier.size(17.dp),
        )
        Spacer(Modifier.width(8.dp))
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            singleLine = true,
            textStyle = TextStyle(
                color = palette.ink,
                fontSize = 13.5.sp,
                fontStyle = FontStyle.Normal,
            ),
            cursorBrush = SolidColor(palette.accent),
            modifier = Modifier.weight(1f),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text(
                            text = "搜设定标题、触发关键词或内容…",
                            color = palette.muted,
                            fontSize = 13.sp,
                            fontStyle = FontStyle.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    inner()
                }
            },
        )
        if (query.isNotEmpty()) {
            IconButton(
                onClick = { onQueryChange("") },
                modifier = Modifier.size(32.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "清空搜索",
                    tint = palette.muted,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}
