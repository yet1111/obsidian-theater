package com.ye.zhijiantheater.ui.screens.cardforge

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
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import com.ye.zhijiantheater.ui.theme.TheaterFonts
import com.ye.zhijiantheater.ui.theme.TheaterUiColors
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ye.zhijiantheater.data.cardforge.ForgeCardDraft
import com.ye.zhijiantheater.data.cardimport.CardImageRole
import com.ye.zhijiantheater.ui.CardForgeLogic
import com.ye.zhijiantheater.ui.CardForgeUiState
import com.ye.zhijiantheater.ui.designsystem.glass.GlassBadge
import com.ye.zhijiantheater.ui.designsystem.glass.GlassIconCircleButton
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillSize
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillTone
import com.ye.zhijiantheater.ui.designsystem.glass.glassCardSurface
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import java.io.File

private val FrameShape: Shape = RoundedCornerShape(24.dp)
private val CoverShape: Shape = RoundedCornerShape(18.dp)
private val PanelShape: Shape = RoundedCornerShape(18.dp)
private val CoverHeight = 192.dp
private val FaceFocus = BiasAlignment(0f, -0.45f)
private const val COLLAPSED_GREETING_LINES = 8

internal data class ForgePreviewActions(
    val art: ForgeArtActions,
    val onSelectGreeting: (Int) -> Unit,
    val onUpdateDraft: ((ForgeCardDraft) -> ForgeCardDraft) -> Unit,
    val onReviseCard: (String) -> Unit,
)

@Composable
internal fun CardForgePreviewStep(
    state: CardForgeUiState,
    draft: ForgeCardDraft,
    imageDeps: ForgeImageStudioDeps,
    actions: ForgePreviewActions,
) {
    var revisionNote by rememberSaveable(draft.draftId) { mutableStateOf("") }
    val greetings = remember(draft.firstGreeting, draft.alternateGreetings) {
        CardForgeLogic.availableGreetings(draft)
    }
    val activeGreeting = CardForgeLogic.clampGreetingIndex(draft, state.selectedGreetingIndex)
    val coverFile = state.assets[CardImageRole.COVER]?.sanitized
    val avatarFile = state.assets[CardImageRole.AVATAR]?.sanitized

    val commitValidationError = remember(
        draft.heroineName,
        draft.playerName,
        draft.playerPersona,
        draft.firstGreeting,
        draft.alternateGreetings,
    ) {
        CardForgeLogic.draftCommitValidationError(draft)
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ForgeCoverDisplayCard(draft = draft, cover = coverFile, avatar = avatarFile)
        if (commitValidationError != null) {
            ForgeErrorBanner(message = commitValidationError)
        }
        CardForgeArtStudioCard(state = state, draft = draft, deps = imageDeps, actions = actions.art)
        if (greetings.isNotEmpty()) {
            ForgeGreetingCard(
                draft = draft,
                greetings = greetings,
                index = activeGreeting,
                enabled = !state.isBusy,
                onSelect = actions.onSelectGreeting,
                onEditText = { idx, text ->
                    actions.onUpdateDraft { CardForgeLogic.updateGreetingText(it, idx, text) }
                },
            )
        }
        ForgePersonaAndLoreCard(
            draft = draft,
            enabled = !state.isBusy,
            onUpdateDraft = actions.onUpdateDraft,
        )
        ForgeRevisionBar(
            title = "需要微调这张人设卡？",
            value = revisionNote,
            placeholder = "例如：把角色性格改松弛一点，或补一条关于旧物的世界书…",
            actionLabel = "微调重铸",
            enabled = !state.isBusy,
            onValueChange = { revisionNote = it },
            onSubmit = {
                val note = revisionNote.trim()
                if (note.isNotEmpty()) {
                    revisionNote = ""
                    actions.onReviseCard(note)
                }
            },
        )
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun ForgeCoverDisplayCard(draft: ForgeCardDraft, cover: File?, avatar: File?) {
    val p = LocalTheaterPalette.current
    val tags = remember(draft.tags) { draft.tags.filter(String::isNotBlank) }
    val vignette = Brush.verticalGradient(0.24f to Color.Transparent, 1f to p.scrim(0.82f))
    val roleLine = buildString {
        append("角色 · ${draft.heroineName}")
        val player = draft.playerName.trim()
        if (player.isNotEmpty() && player != "我") append("  /  你 · $player")
    }
    Column(modifier = Modifier.fillMaxWidth().clip(FrameShape).background(p.card, FrameShape).padding(8.dp)) {
        Box(modifier = Modifier.fillMaxWidth().height(CoverHeight).clip(CoverShape)) {
            ForgeCoverBackdrop(cover)
            Box(modifier = Modifier.matchParentSize().background(vignette))
            Row(
                modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(14.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                ForgeCardAvatar(avatar)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f).padding(bottom = 2.dp)) {
                    Text(
                        text = draft.bookTitle.ifBlank { draft.heroineName },
                        color = TheaterUiColors.lightboxInk,
                        fontSize = 20.sp,
                        fontFamily = TheaterFonts.serif,
                        fontWeight = FontWeight.SemiBold,
                        fontStyle = FontStyle.Normal,
                        letterSpacing = 0.4.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = roleLine,
                        color = TheaterUiColors.lightboxMuted,
                        fontSize = 12.sp,
                        fontStyle = FontStyle.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (draft.tagline.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = draft.tagline,
                            color = TheaterUiColors.lightboxInk.copy(alpha = 0.88f),
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            fontStyle = FontStyle.Normal,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        if (tags.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(start = 6.dp, end = 6.dp, top = 9.dp, bottom = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                tags.forEach { GlassBadge(it) }
            }
        }
    }
}

@Composable
private fun BoxScope.ForgeCoverBackdrop(cover: File?) {
    val p = LocalTheaterPalette.current
    val paper = Brush.linearGradient(listOf(lerp(p.surface, p.accent, 0.28f), p.surface, p.bgBottom))
    Box(modifier = Modifier.matchParentSize().background(paper)) {
        if (cover != null) {
            AsyncImage(
                model = cover,
                contentDescription = "封面预览",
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
                modifier = Modifier.align(Alignment.Center).offset(y = (-20).dp).size(72.dp),
            )
        }
    }
}

@Composable
private fun ForgeCardAvatar(avatar: File?) {
    val p = LocalTheaterPalette.current
    Box(
        modifier = Modifier
            .size(62.dp)
            .clip(CircleShape)
            .background(p.bg)
            .border(1.2.dp, p.dialogue.copy(alpha = 0.82f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (avatar != null) {
            AsyncImage(
                model = avatar,
                contentDescription = "头像预览",
                modifier = Modifier.matchParentSize(),
                alignment = FaceFocus,
                contentScale = ContentScale.Crop,
            )
        } else {
            Icon(Icons.Rounded.Person, contentDescription = null, tint = p.accent, modifier = Modifier.size(26.dp))
        }
    }
}

@Composable
private fun ForgeGreetingCard(
    draft: ForgeCardDraft,
    greetings: List<String>,
    index: Int,
    enabled: Boolean,
    onSelect: (Int) -> Unit,
    onEditText: (Int, String) -> Unit,
) {
    val p = LocalTheaterPalette.current
    val total = greetings.size
    val text = greetings[index]
    val displayText = remember(text, draft.heroineName, draft.playerName, draft.playerPersona) {
        CardForgeLogic.renderGreetingPreview(text, draft)
    }
    var expanded by rememberSaveable(draft.draftId, index) { mutableStateOf(false) }
    var editing by rememberSaveable(draft.draftId, index) { mutableStateOf(false) }
    var overflowing by remember(draft.draftId, index, displayText) { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxWidth().glassCardSurface(shape = PanelShape).animateContentSize().padding(15.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassBadge("开场白 ${index + 1} / $total", strong = true)
            Spacer(Modifier.weight(1f))
            GlassPill(
                label = if (editing) "完成编辑" else "微调",
                onClick = { editing = !editing },
                enabled = enabled,
                tone = if (editing) GlassPillTone.Accent else GlassPillTone.Subtle,
                size = GlassPillSize.Compact,
                leadingIcon = Icons.Rounded.Edit,
            )
            if (total > 1) {
                GlassIconCircleButton(
                    icon = Icons.Rounded.ChevronLeft,
                    contentDescription = "上一版开场白",
                    onClick = { onSelect((index - 1 + total) % total) },
                    size = 30.dp,
                    enabled = enabled,
                )
                GlassIconCircleButton(
                    icon = Icons.Rounded.ChevronRight,
                    contentDescription = "下一版开场白",
                    onClick = { onSelect((index + 1) % total) },
                    size = 30.dp,
                    enabled = enabled,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        if (editing) {
            ForgeTextField(
                label = "",
                value = text,
                onValueChange = { onEditText(index, it) },
                placeholder = "直接编辑开卷第一页正文（支持 {{user}} 占位符）…",
                minLines = 5,
                maxLines = 14,
                serif = true,
                enabled = enabled,
            )
        } else {
            Text(
                text = displayText.ifBlank { "此版开场白为空，可点击右上微调补充" },
                color = if (displayText.isBlank()) p.muted else p.narration,
                fontSize = 14.5.sp,
                lineHeight = 25.sp,
                fontFamily = TheaterFonts.serif,
                fontStyle = FontStyle.Normal,
                maxLines = if (expanded) Int.MAX_VALUE else COLLAPSED_GREETING_LINES,
                overflow = TextOverflow.Ellipsis,
                onTextLayout = { overflowing = it.hasVisualOverflow },
            )
            if (overflowing || expanded || total > 1) {
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (total > 1) "当前选中版本将作为开卷第一页" else "",
                        color = p.muted,
                        fontSize = 11.5.sp,
                        fontStyle = FontStyle.Normal,
                        modifier = Modifier.weight(1f),
                    )
                    if (overflowing || expanded) {
                        GlassPill(
                            label = if (expanded) "收起" else "展开全文",
                            onClick = { expanded = !expanded },
                            tone = GlassPillTone.Subtle,
                            size = GlassPillSize.Compact,
                        )
                    }
                }
            }
        }
    }
}
