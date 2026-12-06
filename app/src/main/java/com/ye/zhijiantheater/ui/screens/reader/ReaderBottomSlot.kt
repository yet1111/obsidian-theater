package com.ye.zhijiantheater.ui.screens.reader

import android.os.SystemClock
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.ui.components.rememberProseMotionEnabled
import com.ye.zhijiantheater.ui.designsystem.glass.AccessibleGlassIconButton
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillSize
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillTone
import com.ye.zhijiantheater.ui.designsystem.glass.LiquidGlassVariant
import com.ye.zhijiantheater.ui.designsystem.glass.glassCardSurface
import com.ye.zhijiantheater.ui.designsystem.glass.liquidGlassSurface
import com.ye.zhijiantheater.ui.designsystem.glass.pressScale
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.rememberTheaterPressScale
import kotlinx.coroutines.delay

@Composable
internal fun ReaderBottomSlot(
    slot: ReaderBottomSlotState,
    undo: () -> Unit,
    primaryDock: @Composable () -> Unit,
    settings: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    hasBg: Boolean = false,
) {
    val palette = LocalTheaterPalette.current
    val duration = if (rememberProseMotionEnabled()) 200 else 0
    val solidSurface = slot.mode == ReaderBottomMode.SETTINGS
    Column(
        modifier
            .fillMaxWidth()
            .then(
                if (solidSurface) {
                    Modifier.liquidGlassSurface(
                        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                        variant = LiquidGlassVariant.REGULAR,
                        borderWidth = 0.5.dp,
                    )
                } else if (hasBg) {
                    Modifier.background(
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            0.55f to palette.backdropVeil(0.16f),
                            1f to palette.backdropVeil(0.34f),
                        ),
                    )
                } else {
                    Modifier.background(
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            0.48f to palette.bgAlpha(0.45f),
                            1f to palette.bgAlpha(0.78f),
                        ),
                    )
                },
            )
            .navigationBarsPadding(),
    ) {
        slot.rewriteUndo?.let { RewriteUndoBar(it, undo) }
        AnimatedContent(
            targetState = solidSurface,
            label = "readerBottomSurface",
            transitionSpec = {
                (fadeIn(tween(duration)) togetherWith fadeOut(tween(duration))).using(
                    SizeTransform { _, _ -> tween(duration) },
                )
            },
        ) { inSettings ->
            if (inSettings) settings() else primaryDock()
        }
    }
}

@Composable
private fun RewriteUndoBar(snapshot: RewriteUndoSnapshot, undo: () -> Unit) {
    val p = LocalTheaterPalette.current
    var seconds by remember(snapshot) { mutableIntStateOf(5) }
    LaunchedEffect(snapshot) {
        while (true) {
            val remaining = snapshot.expiresAtMs - SystemClock.uptimeMillis()
            if (remaining <= 0) break
            seconds = ((remaining + 999) / 1000).toInt()
            delay((remaining - (seconds - 1) * 1000L).coerceAtLeast(1L))
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .glassCardSurface(shape = RoundedCornerShape(16.dp), active = true, glintInset = 14.dp)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).background(p.accent, CircleShape))
        Text(
            "已请求重写末段", Modifier.weight(1f), color = p.inkSecondary, fontSize = 13.sp,
            fontStyle = FontStyle.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        GlassPill("撤销 · ${seconds}s", undo, size = GlassPillSize.Compact, tone = GlassPillTone.Accent)
    }
}

/** 离线只读态轻盈浮光提示胶囊。 */
@Composable
internal fun ReaderReadOnlyCapsule(
    hint: String,
    hasBg: Boolean,
    onTapBody: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val p = LocalTheaterPalette.current
    val variant = if (hasBg) LiquidGlassVariant.CLEAR else LiquidGlassVariant.REGULAR
    Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .liquidGlassSurface(
                    shape = RoundedCornerShape(26.dp),
                    variant = variant,
                    glintInset = 22.dp,
                    borderWidth = 0.65.dp,
                )
                .padding(start = 7.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onTapBody,
                    )
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    text = hint,
                    color = p.muted.copy(alpha = 0.86f),
                    fontSize = 14.sp,
                    lineHeight = 22.sp,
                    fontStyle = FontStyle.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            AccessibleGlassIconButton(
                icon = Icons.Rounded.Tune,
                contentDescription = "阅读设置",
                onClick = onOpenSettings,
                tint = p.inkSecondary,
                iconSize = 20.dp,
                touchSize = 44.dp,
                visualSize = 36.dp,
            )
        }
    }
}

private enum class ReaderNavItem(val tab: ReaderSettingsTab, val label: String, val icon: ImageVector) {
    Contents(ReaderSettingsTab.TOC, "目录", Icons.AutoMirrored.Rounded.List),
    Dossier(ReaderSettingsTab.DOSSIER, "档案", Icons.Rounded.Description),
    Typography(ReaderSettingsTab.TYPOGRAPHY, "排版", Icons.Rounded.TextFields),
    Mood(ReaderSettingsTab.MOOD, "外观", Icons.Rounded.Palette),
}

@Composable
internal fun ReaderSettingsNav(selected: ReaderSettingsTab?, toggle: (ReaderSettingsTab) -> Unit, compose: () -> Unit) {
    val p = LocalTheaterPalette.current
    Column {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(Modifier.weight(1f).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                ReaderNavItem.entries.forEach { item ->
                    ReaderSettingsTabKey(item, item.tab == selected, { toggle(item.tab) }, Modifier.weight(1f))
                }
            }
            Row(
                modifier = Modifier
                    .pressScale(onClick = compose)
                    .heightIn(min = 48.dp)
                    .clip(CircleShape)
                    .background(p.accent, CircleShape)
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(18.dp), tint = p.inkOnAccent)
                Text("执笔", color = p.inkOnAccent, fontSize = 13.sp, fontStyle = FontStyle.Normal, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun ReaderSettingsTabKey(item: ReaderNavItem, active: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val p = LocalTheaterPalette.current
    val tint = if (active) p.accent else p.inkSecondary
    // 让选择语义与按压动效共用一个交互源，每次点击只切换一次面板。
    val source = remember { MutableInteractionSource() }
    val pressScale = rememberTheaterPressScale(source, pressedScale = 0.96f)
    Column(
        modifier = modifier.heightIn(min = 48.dp)
            .graphicsLayer {
                scaleX = pressScale.value
                scaleY = pressScale.value
            }
            .then(
                if (active) {
                    val tabShape = RoundedCornerShape(14.dp)
                    Modifier.clip(tabShape).background(p.ink.copy(alpha = 0.12f), tabShape)
                } else {
                    Modifier.clip(RoundedCornerShape(14.dp))
                },
            )
            .selectable(selected = active, interactionSource = source, indication = null, role = Role.Tab, onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
    ) {
        Icon(item.icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = tint)
        Text(
            item.label, color = tint, fontSize = 11.5.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            fontStyle = FontStyle.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}
