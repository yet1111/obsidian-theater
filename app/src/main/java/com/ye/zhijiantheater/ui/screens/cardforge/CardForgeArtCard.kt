package com.ye.zhijiantheater.ui.screens.cardforge

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FaceRetouchingNatural
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ye.zhijiantheater.data.cardforge.ForgeCardDraft
import com.ye.zhijiantheater.data.cardforge.ForgeImageStyle
import com.ye.zhijiantheater.data.cardimport.CardImageRole
import com.ye.zhijiantheater.data.model.ImageRelayStatus
import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.ui.CardForgeUiState
import com.ye.zhijiantheater.ui.LocalImageRelayController
import com.ye.zhijiantheater.ui.components.ImageRelayEditorActions
import com.ye.zhijiantheater.ui.components.ImageRelayEditorCard
import com.ye.zhijiantheater.ui.components.ImageRelayEditorState
import com.ye.zhijiantheater.ui.designsystem.glass.GlassBadge
import com.ye.zhijiantheater.ui.designsystem.glass.GlassIconTile
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillSize
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillTone
import com.ye.zhijiantheater.ui.designsystem.glass.GlassRowDivider
import com.ye.zhijiantheater.ui.designsystem.glass.GlassToggleRow
import com.ye.zhijiantheater.ui.designsystem.glass.glassCardSurface
import com.ye.zhijiantheater.ui.designsystem.glass.pressScale
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

private val ArtCardShape: Shape = RoundedCornerShape(18.dp)

internal data class ForgeImageStudioDeps(
    val scopeKey: String,
    val textRelays: List<RelayProfile>,
    val imageRelay: LocalImageRelayController,
)

internal data class ForgeArtActions(
    val onGenerateImage: (CardImageRole) -> Unit,
    val onPickImage: (CardImageRole) -> Unit,
    val onRemoveImage: (CardImageRole) -> Unit,
    val onSelectStyle: (ForgeImageStyle) -> Unit,
    val onToggleSyncAvatar: (Boolean) -> Unit,
    val onUpdateDraft: ((ForgeCardDraft) -> ForgeCardDraft) -> Unit,
)

@Composable
internal fun CardForgeArtStudioCard(
    state: CardForgeUiState,
    draft: ForgeCardDraft,
    deps: ForgeImageStudioDeps,
    actions: ForgeArtActions,
) {
    val status by deps.imageRelay.status.collectAsStateWithLifecycle()
    var showPromptEditor by rememberSaveable(draft.draftId) { mutableStateOf(false) }
    var showRelayConfig by rememberSaveable { mutableStateOf(false) }
    val enabled = !state.isBusy

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .glassCardSurface(shape = ArtCardShape)
            .animateContentSize()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ArtStudioHeader(configured = status.configured)
        ArtActionControls(
            state = state,
            configured = status.configured,
            showRelayConfig = showRelayConfig,
            onToggleRelayConfig = { showRelayConfig = !showRelayConfig },
            actions = actions,
        )
        ArtRelayConfigSection(
            visible = showRelayConfig && !status.configured,
            status = status,
            deps = deps,
            onSaved = { showRelayConfig = false },
        )
        GlassRowDivider()
        ArtPromptEditorSection(
            draft = draft,
            style = state.imageStyle,
            expanded = showPromptEditor,
            enabled = enabled,
            onToggle = { showPromptEditor = !showPromptEditor },
            onSelectStyle = actions.onSelectStyle,
            onUpdateDraft = actions.onUpdateDraft,
        )
    }
}

@Composable
private fun ArtStudioHeader(configured: Boolean) {
    val p = LocalTheaterPalette.current
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        GlassIconTile(Icons.Rounded.Image, active = configured)
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "封面与头像装帧（可选）",
                color = p.ink,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                fontStyle = FontStyle.Normal,
            )
            Text(
                text = if (configured) "已接入直连生图 · 支持一键绘制或相册自选" else "可从相册自选，或直接无图入架开玩",
                color = p.muted,
                fontSize = 11.5.sp,
                fontStyle = FontStyle.Normal,
            )
        }
        GlassBadge(
            text = if (configured) "生图就绪" else "未配生图",
            tint = if (configured) p.ok else p.muted,
            strong = configured,
        )
    }
}

@Composable
private fun ArtActionControls(
    state: CardForgeUiState,
    configured: Boolean,
    showRelayConfig: Boolean,
    onToggleRelayConfig: () -> Unit,
    actions: ForgeArtActions,
) {
    val enabled = !state.isBusy
    val hasCover = CardImageRole.COVER in state.assets
    val hasAvatar = CardImageRole.AVATAR in state.assets

    if (configured) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassPill(
                label = if (hasCover) "重绘封面" else "AI 生成封面",
                onClick = { actions.onGenerateImage(CardImageRole.COVER) },
                modifier = Modifier.weight(1.2f),
                enabled = enabled,
                tone = GlassPillTone.Accent,
                size = GlassPillSize.Regular,
                leadingIcon = Icons.Rounded.AutoAwesome,
            )
            GlassPill(
                label = if (hasAvatar) "重绘头像" else "单绘头像",
                onClick = { actions.onGenerateImage(CardImageRole.AVATAR) },
                modifier = Modifier.weight(1f),
                enabled = enabled,
                size = GlassPillSize.Regular,
                leadingIcon = Icons.Rounded.FaceRetouchingNatural,
            )
        }
    }

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GlassPill(
            label = "相册选封面",
            onClick = { actions.onPickImage(CardImageRole.COVER) },
            modifier = Modifier.weight(1f),
            enabled = enabled,
            size = GlassPillSize.Compact,
            leadingIcon = Icons.Rounded.PhotoLibrary,
        )
        GlassPill(
            label = "相册选头像",
            onClick = { actions.onPickImage(CardImageRole.AVATAR) },
            modifier = Modifier.weight(1f),
            enabled = enabled,
            size = GlassPillSize.Compact,
            leadingIcon = Icons.Rounded.PhotoLibrary,
        )
        if (!configured) {
            GlassPill(
                label = if (showRelayConfig) "收起配置" else "配置生图",
                onClick = onToggleRelayConfig,
                tone = GlassPillTone.Accent,
                size = GlassPillSize.Compact,
                leadingIcon = Icons.Rounded.Settings,
            )
        }
    }

    GlassToggleRow(
        title = "封面同步裁作头像",
        subtitle = "AI 生成或从相册选封面时自动同步裁出 1:1 头像；关闭则单独保留已选头像",
        checked = state.syncAvatarFromCover,
        onCheckedChange = { if (enabled) actions.onToggleSyncAvatar(it) },
    )

    if (hasCover || hasAvatar) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (hasCover) {
                GlassPill(
                    label = "移除封面",
                    onClick = { actions.onRemoveImage(CardImageRole.COVER) },
                    enabled = enabled,
                    tone = GlassPillTone.Subtle,
                    size = GlassPillSize.Compact,
                    leadingIcon = Icons.Rounded.DeleteOutline,
                )
            }
            if (hasAvatar) {
                GlassPill(
                    label = "移除头像",
                    onClick = { actions.onRemoveImage(CardImageRole.AVATAR) },
                    enabled = enabled,
                    tone = GlassPillTone.Subtle,
                    size = GlassPillSize.Compact,
                    leadingIcon = Icons.Rounded.DeleteOutline,
                )
            }
        }
    }
}

@Composable
private fun ArtRelayConfigSection(
    visible: Boolean,
    status: ImageRelayStatus,
    deps: ForgeImageStudioDeps,
    onSaved: () -> Unit,
) {
    val saving by deps.imageRelay.saving.collectAsStateWithLifecycle()
    val testState by deps.imageRelay.testState.collectAsStateWithLifecycle()
    AnimatedVisibility(visible = visible) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassRowDivider()
            ImageRelayEditorCard(
                state = ImageRelayEditorState(
                    scopeKey = deps.scopeKey,
                    status = status,
                    isLocalWorkspace = true,
                    saving = saving,
                    testState = testState,
                    textRelays = deps.textRelays,
                    collapsible = false,
                ),
                actions = ImageRelayEditorActions(
                    onSave = { relayDraft, onDone ->
                        deps.imageRelay.save(relayDraft) {
                            onSaved()
                            onDone()
                        }
                    },
                    onTest = deps.imageRelay::test,
                    onClear = deps.imageRelay::clear,
                    onClearTest = deps.imageRelay::clearTest,
                ),
            )
        }
    }
}

@Composable
private fun ArtPromptEditorSection(
    draft: ForgeCardDraft,
    style: ForgeImageStyle,
    expanded: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit,
    onSelectStyle: (ForgeImageStyle) -> Unit,
    onUpdateDraft: ((ForgeCardDraft) -> ForgeCardDraft) -> Unit,
) {
    val p = LocalTheaterPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(onClick = onToggle, pressedScale = 0.985f)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "画风与生图画面描述（${style.label}）",
            color = p.inkSecondary,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            fontStyle = FontStyle.Normal,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
            contentDescription = null,
            tint = p.muted,
            modifier = Modifier.size(18.dp),
        )
    }
    AnimatedVisibility(visible = expanded) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                ForgeImageStyle.entries.forEach { item ->
                    GlassPill(
                        label = item.label,
                        onClick = { onSelectStyle(item) },
                        modifier = Modifier.weight(1f),
                        selected = style == item,
                        enabled = enabled,
                        size = GlassPillSize.Compact,
                    )
                }
            }
            ForgeTextField(
                label = "封面画面描述（2:3 竖封）",
                value = draft.coverImagePrompt,
                onValueChange = { text -> onUpdateDraft { it.copy(coverImagePrompt = text) } },
                placeholder = "描述角色神态、故事场景、光影与关键物件…",
                minLines = 2,
                maxLines = 4,
                enabled = enabled,
            )
            ForgeTextField(
                label = "头像画面描述（1:1 肖像）",
                value = draft.avatarImagePrompt,
                onValueChange = { text -> onUpdateDraft { it.copy(avatarImagePrompt = text) } },
                placeholder = "描述角色脸部特征、发型、衣料与光线…",
                minLines = 2,
                maxLines = 3,
                enabled = enabled,
            )
        }
    }
}
