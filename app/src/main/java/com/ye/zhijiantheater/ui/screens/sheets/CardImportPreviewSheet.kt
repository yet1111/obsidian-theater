package com.ye.zhijiantheater.ui.screens.sheets

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import com.ye.zhijiantheater.ui.theme.TheaterFonts
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.ye.zhijiantheater.data.cardimport.CardImageRole
import com.ye.zhijiantheater.data.cardimport.CardImportDestination
import com.ye.zhijiantheater.data.cardimport.CardImportPreview
import com.ye.zhijiantheater.data.cardimport.CardImportWarning
import com.ye.zhijiantheater.ui.StudyVaultController
import com.ye.zhijiantheater.ui.designsystem.glass.GlassBadge
import com.ye.zhijiantheater.ui.designsystem.glass.GlassEmptyState
import com.ye.zhijiantheater.ui.designsystem.glass.GlassIconCircleButton
import com.ye.zhijiantheater.ui.designsystem.glass.GlassIconTile
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillSize
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillTone
import com.ye.zhijiantheater.ui.designsystem.glass.GlassRowDivider
import com.ye.zhijiantheater.ui.designsystem.glass.GlassSheetScaffold
import com.ye.zhijiantheater.ui.designsystem.glass.SheetActionTone
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterActionSheet
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterSheetAction
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterSheetActionGroup
import com.ye.zhijiantheater.ui.designsystem.glass.glassCardSurface
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import java.io.File

private val FrameShape: Shape = RoundedCornerShape(26.dp)
private val CoverShape: Shape = RoundedCornerShape(20.dp)
private val PanelShape: Shape = RoundedCornerShape(18.dp)
private val NoticeShape: Shape = RoundedCornerShape(16.dp)
private val CoverHeight = 196.dp
private val FaceFocus = BiasAlignment(0f, -0.45f)
private const val COLLAPSED_GREETING_LINES = 9

@Composable
internal fun CardImportPreviewSheet(controller: StudyVaultController, destination: CardImportDestination) {
    val state by controller.preview.collectAsStateWithLifecycle()
    val preview = state.dataOrNull
    var selected by rememberSaveable(preview?.card?.fingerprint) { mutableIntStateOf(0) }
    val greetings = remember(preview?.card) {
        preview?.card?.let { listOf(it.firstGreeting) + it.alternateGreetings }.orEmpty()
    }
    val activeGreeting = if (greetings.isEmpty()) 0 else selected.coerceIn(0, greetings.lastIndex)
    val busy = state.isLoading
    GlassSheetScaffold("角色卡装帧预览", subtitle = "入架之前，先翻一翻这本书", footer = {
        if (preview != null) {
            ImportFooter(
                busy = busy,
                onShelve = { controller.commitCard(activeGreeting, false) },
                onRead = { controller.commitCard(activeGreeting, true) },
            )
        }
    }) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            state.errorOrNull?.let { GlassEmptyState("导入失败", it, icon = Icons.Rounded.ErrorOutline) }
            if (preview == null) {
                if (busy) BindingLoadingCard()
            } else {
                val card = preview.card
                if (destination != CardImportDestination.LOCAL_ONLY) ImportDestinationNotice(destination)
                BindingCoverCard(preview)
                GreetingCard(greetings, activeGreeting, !busy) { selected = it }
                LoreSummaryCard(card.lore.size, preview.warnings)
            }
        }
    }
}

/** 作者版从 Mac 书架触发导入时的去向说明。 */
@Composable
private fun ImportDestinationNotice(destination: CardImportDestination) {
    val p = LocalTheaterPalette.current
    val macOnline = destination == CardImportDestination.MAC_ONLINE
    val title = if (macOnline) "收入 Mac 书架" else "暂存本机书架"
    val body = if (macOnline) {
        "将同步建书至 Mac，保持 Mac 联动、agy 模型与剧照通道在线"
    } else {
        "当前未连上 Mac，将先导入本机书架；连上后可在书架一键切回 Mac"
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .glassCardSurface(shape = NoticeShape, active = true)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlassIconTile(Icons.Rounded.Save, active = true)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = p.dialogue, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, fontStyle = FontStyle.Normal)
            Spacer(Modifier.height(3.dp))
            Text(
                text = body,
                color = p.ink,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                fontStyle = FontStyle.Normal,
            )
        }
    }
}

/** 典藏装帧卡：玻璃展框内嵌电影封面，左下叠放头像，下方陈列标签。 */
@Composable
private fun BindingCoverCard(preview: CardImportPreview) {
    val p = LocalTheaterPalette.current
    val card = preview.card
    val cover = preview.assets.firstOrNull { it.role == CardImageRole.COVER }?.sanitized
    val avatar = preview.assets.firstOrNull { it.role == CardImageRole.AVATAR }?.sanitized
    val tags = remember(card) { card.tags.filter { it.isNotBlank() } }
    val vignette = Brush.verticalGradient(0.28f to Color.Transparent, 1f to p.bgAlpha(0.94f))
    Column(modifier = Modifier.fillMaxWidth().glassCardSurface(shape = FrameShape, glintInset = 26.dp).padding(8.dp)) {
        Box(modifier = Modifier.fillMaxWidth().height(CoverHeight).clip(CoverShape).border(0.8.dp, p.cardBorder, CoverShape)) {
            CoverBackdrop(cover)
            Box(modifier = Modifier.matchParentSize().background(vignette))
            Row(
                modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(14.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                CardAvatar(avatar)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f).padding(bottom = 2.dp)) {
                    Text(
                        text = card.name,
                        color = p.ink,
                        fontSize = 21.sp,
                        fontFamily = TheaterFonts.serif,
                        fontWeight = FontWeight.SemiBold,
                        fontStyle = FontStyle.Normal,
                        letterSpacing = 0.6.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = TextStyle(shadow = p.textShadow),
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        GlassBadge("${preview.sourceFormat} · V${card.specVersion}", strong = true)
                        if (card.creator.isNotBlank()) {
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "创作者 · ${card.creator}",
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
        }
        if (tags.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(start = 6.dp, end = 6.dp, top = 10.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                tags.forEach { GlassBadge(it) }
            }
        }
    }
}

/** 封面底：始终铺一层渐变书封纸；有图叠图，无图（纯 JSON 卡）则露出书脊线与徽记骨架。 */
@Composable
private fun BoxScope.CoverBackdrop(cover: File?) {
    val p = LocalTheaterPalette.current
    val paper = Brush.linearGradient(listOf(lerp(p.surface, p.accent, 0.28f), p.surface, p.bgBottom))
    Box(modifier = Modifier.matchParentSize().background(paper)) {
        if (cover != null) {
            AsyncImage(
                model = cover,
                contentDescription = "封面",
                modifier = Modifier.matchParentSize(),
                alignment = FaceFocus,
                contentScale = ContentScale.Crop,
            )
        } else {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 20.dp)
                    .fillMaxHeight()
                    .width(0.8.dp)
                    .background(p.cardBorderActive),
            )
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.MenuBook,
                contentDescription = null,
                tint = p.accent.copy(alpha = 0.20f),
                modifier = Modifier.align(Alignment.Center).offset(y = (-22).dp).size(76.dp),
            )
        }
    }
}

@Composable
private fun CardAvatar(avatar: File?) {
    val p = LocalTheaterPalette.current
    Box(
        modifier = Modifier
            .size(64.dp)
            .clip(CircleShape)
            .background(p.bg)
            .border(1.2.dp, p.dialogue.copy(alpha = 0.82f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (avatar != null) {
            AsyncImage(
                model = avatar,
                contentDescription = "头像",
                modifier = Modifier.matchParentSize(),
                alignment = FaceFocus,
                contentScale = ContentScale.Crop,
            )
        } else {
            Icon(Icons.Rounded.Person, contentDescription = null, tint = p.accent, modifier = Modifier.size(28.dp))
        }
    }
}

@Composable
private fun BindingLoadingCard() {
    val p = LocalTheaterPalette.current
    Column(modifier = Modifier.fillMaxWidth().glassCardSurface(shape = FrameShape, glintInset = 26.dp).padding(8.dp)) {
        Box(modifier = Modifier.fillMaxWidth().height(CoverHeight).clip(CoverShape).border(0.8.dp, p.cardBorder, CoverShape)) {
            CoverBackdrop(null)
            Row(
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 26.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(
                    color = p.accent,
                    trackColor = p.accentSoft,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text("正在整理角色卡…", color = p.inkSecondary, fontSize = 13.sp, fontStyle = FontStyle.Normal)
            }
        }
    }
}

@Composable
private fun GreetingCard(greetings: List<String>, index: Int, enabled: Boolean, onSelect: (Int) -> Unit) {
    val p = LocalTheaterPalette.current
    val total = greetings.size
    val text = greetings[index]
    var expanded by rememberSaveable(index) { mutableStateOf(false) }
    var overflowing by remember(index) { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxWidth().glassCardSurface(shape = PanelShape).animateContentSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GlassBadge("开场白 ${index + 1} / $total", strong = true)
            Spacer(Modifier.weight(1f))
            if (total > 1) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassIconCircleButton(
                        icon = Icons.Rounded.ChevronLeft,
                        contentDescription = "上一版开场白",
                        onClick = { onSelect((index - 1 + total) % total) },
                        size = 32.dp,
                        enabled = enabled,
                    )
                    GlassIconCircleButton(
                        icon = Icons.Rounded.ChevronRight,
                        contentDescription = "下一版开场白",
                        onClick = { onSelect((index + 1) % total) },
                        size = 32.dp,
                        enabled = enabled,
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = text.ifBlank { "此卡没有预设开场白" },
            color = if (text.isBlank()) p.muted else p.narration,
            fontSize = 14.5.sp,
            lineHeight = 25.sp,
            fontFamily = TheaterFonts.serif,
            fontStyle = FontStyle.Normal,
            maxLines = if (expanded) Int.MAX_VALUE else COLLAPSED_GREETING_LINES,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { overflowing = it.hasVisualOverflow },
        )
        if (overflowing || expanded || total > 1) {
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (total > 1) "当前这一版将作为开卷第一页" else "",
                    color = p.muted,
                    fontSize = 11.5.sp,
                    fontStyle = FontStyle.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (overflowing || expanded) {
                    GlassPill(if (expanded) "收起" else "展开全文", { expanded = !expanded },
                        tone = GlassPillTone.Subtle, size = GlassPillSize.Compact)
                }
            }
        }
    }
}

@Composable
private fun LoreSummaryCard(loreCount: Int, warnings: List<CardImportWarning>) {
    val p = LocalTheaterPalette.current
    Column(modifier = Modifier.fillMaxWidth().glassCardSurface(shape = PanelShape)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlassIconTile(Icons.AutoMirrored.Rounded.MenuBook)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("世界书", color = p.ink, fontSize = 14.5.sp, fontWeight = FontWeight.Medium, fontStyle = FontStyle.Normal)
                Spacer(Modifier.height(2.dp))
                Text(
                    text = if (loreCount > 0) "设定条目随卡一并入架" else "此卡未附带世界书",
                    color = p.muted,
                    fontSize = 11.5.sp,
                    fontStyle = FontStyle.Normal,
                )
            }
            GlassBadge("$loreCount 条", strong = loreCount > 0)
        }
        GlassRowDivider()
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (warnings.isEmpty()) {
                CompatLine(Icons.Rounded.CheckCircle, p.ok, "卡片字段兼容，已准备好入架")
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("兼容提示", color = p.inkSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium, fontStyle = FontStyle.Normal)
                    Spacer(Modifier.width(8.dp))
                    GlassBadge("${warnings.size} 项", tint = p.warn)
                }
                warnings.forEach { CompatLine(Icons.Rounded.WarningAmber, p.warn, "${it.field} · ${it.message}") }
            }
        }
    }
}

@Composable
private fun CompatLine(icon: ImageVector, tint: Color, text: String) {
    val p = LocalTheaterPalette.current
    Row(modifier = Modifier.fillMaxWidth()) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.padding(top = 2.dp).size(15.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            text = text,
            color = p.inkSecondary,
            fontSize = 12.5.sp,
            lineHeight = 19.sp,
            fontStyle = FontStyle.Normal,
            modifier = Modifier.weight(1f),
        )
    }
}

/** 固定底栏：入架中显示细进度线并锁定两枚按钮。 */
@Composable
private fun ImportFooter(busy: Boolean, onShelve: () -> Unit, onRead: () -> Unit) {
    val p = LocalTheaterPalette.current
    Column(modifier = Modifier.fillMaxWidth()) {
        AnimatedVisibility(visible = busy) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp).height(2.dp).clip(CircleShape),
                color = p.accent,
                trackColor = p.accentSoft,
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GlassPill("仅入架", onShelve, modifier = Modifier.weight(1f), enabled = !busy,
                size = GlassPillSize.Prominent, leadingIcon = Icons.Rounded.Inventory2)
            GlassPill(if (busy) "正在入架…" else "入架并开读", onRead, modifier = Modifier.weight(1.35f), enabled = !busy,
                tone = GlassPillTone.Accent, size = GlassPillSize.Prominent, leadingIcon = Icons.Rounded.AutoStories)
        }
    }
}

@Composable
internal fun CardImportSourceSheet(
    visible: Boolean,
    onDismiss: () -> Unit,
    onPickPhoto: () -> Unit,
    onPickFile: () -> Unit,
    onOpenCardForge: (() -> Unit)? = null,
) {
    TheaterActionSheet(
        visible = visible,
        title = "新增角色卡",
        subtitle = "AI 现场创作人设卡，或导入 PNG / CHARX / JSON 角色卡",
        onDismiss = onDismiss,
    ) {
        if (onOpenCardForge != null) {
            TheaterSheetActionGroup(
                title = "AI 创作",
                actions = listOf(
                    TheaterSheetAction(
                        icon = Icons.Rounded.AutoAwesome,
                        label = "AI 人设卡工坊",
                        subtitle = "一句灵感一键成卡，也可按大纲与世界书细细打磨",
                        tone = SheetActionTone.Accent,
                        onClick = onOpenCardForge,
                    ),
                ),
            )
        }
        TheaterSheetActionGroup(
            title = "从本机导入",
            actions = listOf(
                TheaterSheetAction(
                    icon = Icons.Rounded.PhotoLibrary,
                    label = "从相册选 PNG 角色卡",
                    subtitle = "直接打开手机相册挑选内嵌设定的 PNG 角色图",
                    tone = if (onOpenCardForge == null) SheetActionTone.Accent else SheetActionTone.Default,
                    onClick = onPickPhoto,
                ),
                TheaterSheetAction(
                    icon = Icons.Rounded.FolderOpen,
                    label = "从本机文件导入",
                    subtitle = "支持 .charx（带独立封面头像）、.png 与 .json",
                    onClick = onPickFile,
                ),
            ),
        )
    }
}
