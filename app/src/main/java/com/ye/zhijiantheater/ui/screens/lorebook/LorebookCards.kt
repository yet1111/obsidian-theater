package com.ye.zhijiantheater.ui.screens.lorebook

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.model.LocalLoreEntry
import com.ye.zhijiantheater.data.model.LoreCardItem
import com.ye.zhijiantheater.ui.designsystem.glass.*
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.theaterOpticalGlass

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NativeLoreCard(
    card: LoreCardItem,
    isPinnedForNext: Boolean,
    onClick: () -> Unit,
    onTogglePin: () -> Unit,
) {
    val palette = LocalTheaterPalette.current
    val isGuard = card.category.equals("guard", ignoreCase = true)
    val isHit = card.lastHitTurn != null

    val borderColor = when {
        isPinnedForNext -> palette.cardBorderActive
        isHit -> palette.ok.copy(alpha = 0.48f)
        else -> palette.cardBorder
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(role = Role.Button, onClick = onClick)
            .theaterOpticalGlass(
                shape = RoundedCornerShape(18.dp),
                fill = if (isPinnedForNext) palette.cardFillActive else palette.cardFill,
                borderColor = borderColor,
                topGlint = palette.topGlint,
                glintInset = 14.dp,
            )
            .padding(14.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // Responsive FlowRow badges prevent crowding/clipping on narrow or large-font screens
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                GlassBadge(text = if (isGuard) "防线" else "背景", tint = if (isGuard) palette.hot else palette.dialogue)
                GlassBadge(text = "S${card.minStage}–S${card.maxStage}", tint = if (card.inStage) palette.inkSecondary else palette.muted)
                when {
                    isHit -> {
                        val hitLabel = if (card.cooldownLeft > 0) {
                            "第${card.lastHitTurn}轮命中 · 冷却${card.cooldownLeft}轮"
                        } else {
                            "第${card.lastHitTurn}轮命中"
                        }
                        GlassBadge(text = hitLabel, tint = palette.ok)
                    }
                    card.inStage -> {
                        GlassBadge(text = "待命监听", tint = palette.inkSecondary.copy(alpha = 0.85f))
                    }
                    else -> {
                        GlassBadge(text = "未到阶段", tint = palette.muted)
                    }
                }
            }

            Text(
                text = card.title.ifBlank { card.id },
                color = if (card.inStage || isHit) palette.ink else palette.inkSecondary,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                fontStyle = FontStyle.Normal,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            if (card.reminder.isNotBlank()) {
                Text(
                    text = card.reminder,
                    color = palette.inkSecondary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    fontStyle = FontStyle.Normal,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (!card.enabled) GlassBadge("停用") else if (card.constant) GlassBadge("常驻")
            if (card.keywords.isNotEmpty() || card.regexCount > 0) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    card.keywords.take(5).forEach { kw ->
                        GlassBadge(text = kw)
                    }
                    val hiddenKw = (card.keywords.size - 5).coerceAtLeast(0)
                    if (hiddenKw > 0) {
                        GlassBadge(text = "+$hiddenKw 词")
                    }
                    if (card.regexCount > 0) {
                        GlassBadge(text = "${card.regexCount} 条正则")
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${formatLoreSize(card.sizeBytes)} · 点击读全文",
                    color = palette.muted,
                    fontSize = 11.sp,
                    fontStyle = FontStyle.Normal,
                    modifier = Modifier.weight(1f),
                )
                Row(
                    modifier = Modifier
                        .pressScale(role = Role.Button, onClick = onTogglePin)
                        .clip(CircleShape)
                        .background(if (isPinnedForNext) palette.cardFillActive else palette.ink.copy(alpha = 0.09f))
                        .border(
                            0.7.dp,
                            if (isPinnedForNext) palette.cardBorderActive else palette.cardBorder,
                            CircleShape,
                        )
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PushPin,
                        contentDescription = null,
                        tint = if (isPinnedForNext) palette.dialogue else palette.inkSecondary,
                        modifier = Modifier.size(12.5.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = if (isPinnedForNext) "已点名下轮" else "下轮点名",
                        color = if (isPinnedForNext) palette.dialogue else palette.inkSecondary,
                        fontSize = 11.5.sp,
                        fontWeight = if (isPinnedForNext) FontWeight.SemiBold else FontWeight.Normal,
                        fontStyle = FontStyle.Normal,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LocalLoreEntryCard(
    entry: LocalLoreEntry,
    onToggle: () -> Unit,
    onEdit: () -> Unit,
    onDeleteClick: () -> Unit,
) {
    val palette = LocalTheaterPalette.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .theaterOpticalGlass(
                shape = RoundedCornerShape(18.dp),
                fill = if (entry.enabled) palette.cardFill else palette.surface.copy(alpha = 0.55f),
                borderColor = if (entry.enabled) palette.cardBorderActive.copy(alpha = 0.45f) else palette.cardBorder,
                topGlint = palette.topGlint,
                glintInset = 14.dp,
            )
            .padding(14.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        GlassBadge(text = if (entry.alwaysActive) "常驻生效" else "关键词触发", tint = if (entry.alwaysActive) palette.dialogue else palette.ok)
                        if (!entry.enabled) {
                            GlassBadge(text = "已暂停", tint = palette.muted)
                        }
                    }
                    Spacer(Modifier.height(5.dp))
                    Text(
                        text = entry.title.ifBlank { "未命名补充设定" },
                        color = if (entry.enabled) palette.ink else palette.muted,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontStyle = FontStyle.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val toggleDesc = "启用词条 ${entry.title.ifBlank { "未命名补充设定" }}"
                GlassToggleRow(
                    title = "", subtitle = "", checked = entry.enabled,
                    onCheckedChange = { onToggle() },
                    modifier = Modifier
                        .width(52.dp)
                        .semantics { contentDescription = toggleDesc },
                )
            }

            Text(
                text = entry.content,
                color = if (entry.enabled) palette.narration else palette.muted,
                fontSize = 13.sp,
                lineHeight = 20.sp,
                fontStyle = FontStyle.Normal,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )

            if (entry.keywords.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    entry.keywords.take(6).forEach { kw ->
                        GlassBadge(text = kw)
                    }
                    if (entry.keywords.size > 6) {
                        GlassBadge(text = "+${entry.keywords.size - 6}")
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = onEdit,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Edit,
                        contentDescription = null,
                        tint = palette.inkSecondary,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "编辑",
                        color = palette.inkSecondary,
                        fontSize = 12.sp,
                        fontStyle = FontStyle.Normal,
                    )
                }
                Spacer(Modifier.width(4.dp))
                TextButton(
                    onClick = onDeleteClick,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = null,
                        tint = palette.muted,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "删除",
                        color = palette.muted,
                        fontSize = 12.sp,
                        fontStyle = FontStyle.Normal,
                    )
                }
            }
        }
    }
}
