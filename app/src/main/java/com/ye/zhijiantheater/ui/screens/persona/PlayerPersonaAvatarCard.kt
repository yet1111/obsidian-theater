package com.ye.zhijiantheater.ui.screens.persona

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.ye.zhijiantheater.data.cardforge.ForgeImageStyle
import com.ye.zhijiantheater.data.model.ImageRelayStatus
import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.data.persona.PlayerPersonaImagePaths
import com.ye.zhijiantheater.ui.LocalImageRelayController
import com.ye.zhijiantheater.ui.PersonaEditorState
import com.ye.zhijiantheater.ui.components.ImageRelayEditorActions
import com.ye.zhijiantheater.ui.components.ImageRelayEditorCard
import com.ye.zhijiantheater.ui.components.ImageRelayEditorState
import com.ye.zhijiantheater.ui.components.PortraitAvatar
import com.ye.zhijiantheater.ui.designsystem.glass.GlassBadge
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillSize
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillTone
import com.ye.zhijiantheater.ui.designsystem.glass.GlassRowDivider
import com.ye.zhijiantheater.ui.designsystem.glass.glassCardSurface
import com.ye.zhijiantheater.ui.designsystem.glass.pressScale
import com.ye.zhijiantheater.ui.designsystem.glass.theaterOutlinedTextFieldColors
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import java.io.File

internal data class PersonaAvatarStudioDeps(
    val scopeKey: String,
    val textRelays: List<RelayProfile>,
    val imageRelay: LocalImageRelayController,
)

internal data class PersonaAvatarActions(
    val onGenerateAvatar: () -> Unit,
    val onPickAvatar: () -> Unit,
    val onRemoveAvatar: () -> Unit,
    val onSelectStyle: (ForgeImageStyle) -> Unit,
    val onUpdatePrompt: (String) -> Unit,
)

@Composable
internal fun PersonaAvatarStudioCard(
    editor: PersonaEditorState,
    style: ForgeImageStyle,
    busy: Boolean,
    deps: PersonaAvatarStudioDeps,
    actions: PersonaAvatarActions,
) {
    val status by deps.imageRelay.status.collectAsStateWithLifecycle()
    var showPromptEditor by rememberSaveable(editor.creationId.toString()) { mutableStateOf(false) }
    var showRelayConfig by rememberSaveable { mutableStateOf(false) }
    val hasAvatar = editor.avatarPreview != null || editor.avatarSha256.isNotBlank()
    val savedUrl = remember(editor.personaId, editor.avatarSha256) {
        val id = editor.personaId
        if (!id.isNullOrBlank() && editor.avatarSha256.isNotBlank()) {
            PlayerPersonaImagePaths.path(id, editor.avatarSha256)
        } else {
            ""
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .glassCardSurface(shape = RoundedCornerShape(18.dp), glintInset = 18.dp)
            .animateContentSize()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PersonaAvatarHeader(
            previewFile = editor.avatarPreview,
            savedUrl = savedUrl,
            label = editor.draft.displayName.ifBlank { "我" },
            configured = status.configured,
        )
        PersonaAvatarButtons(
            configured = status.configured,
            hasAvatar = hasAvatar,
            hasPrompt = editor.draft.avatarPrompt.isNotBlank(),
            busy = busy,
            showRelayConfig = showRelayConfig,
            onToggleRelayConfig = { showRelayConfig = !showRelayConfig },
            actions = actions,
        )
        PersonaRelayConfigPanel(
            visible = showRelayConfig && !status.configured,
            status = status,
            deps = deps,
            onSaved = { showRelayConfig = false },
        )
        GlassRowDivider()
        PersonaAvatarPromptSection(
            prompt = editor.draft.avatarPrompt,
            style = style,
            expanded = showPromptEditor,
            enabled = !busy,
            onToggle = { showPromptEditor = !showPromptEditor },
            onSelectStyle = actions.onSelectStyle,
            onUpdatePrompt = actions.onUpdatePrompt,
        )
    }
}

@Composable
private fun PersonaAvatarHeader(
    previewFile: File?,
    savedUrl: String,
    label: String,
    configured: Boolean,
) {
    val p = LocalTheaterPalette.current
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        PersonaAvatarPreviewCircle(previewFile = previewFile, savedUrl = savedUrl, label = label)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = "主控头像（可选）",
                color = p.ink,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                fontStyle = FontStyle.Normal,
            )
            Text(
                text = "阅读页顶栏、玩家气泡与双人剧照均自动联动",
                color = p.muted,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                fontStyle = FontStyle.Normal,
            )
        }
        Spacer(Modifier.width(8.dp))
        GlassBadge(
            text = if (configured) "生图就绪" else "相册可用",
            tint = if (configured) p.ok else p.muted,
            strong = configured,
        )
    }
}

@Composable
private fun PersonaAvatarPreviewCircle(previewFile: File?, savedUrl: String, label: String) {
    val p = LocalTheaterPalette.current
    val context = LocalContext.current
    if (previewFile != null) {
        val rim = Brush.sweepGradient(listOf(p.dialogue, p.accent, p.dialogue))
        val request = remember(previewFile.absolutePath, previewFile.lastModified()) {
            ImageRequest.Builder(context).data(previewFile).crossfade(180).build()
        }
        Box(
            modifier = Modifier
                .size(58.dp)
                .clip(CircleShape)
                .background(p.bg)
                .border(1.2.dp, rim, CircleShape)
                .padding(2.4.dp)
                .clip(CircleShape),
        ) {
            AsyncImage(
                model = request,
                contentDescription = label,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
    } else {
        PortraitAvatar(imageUrl = savedUrl, contentDescription = label, size = 58.dp, accentRim = true)
    }
}

@Composable
private fun PersonaAvatarButtons(
    configured: Boolean,
    hasAvatar: Boolean,
    hasPrompt: Boolean,
    busy: Boolean,
    showRelayConfig: Boolean,
    onToggleRelayConfig: () -> Unit,
    actions: PersonaAvatarActions,
) {
    val enabled = !busy
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (configured) {
            GlassPill(
                label = if (hasAvatar) "AI 重绘头像" else "AI 生成头像",
                onClick = actions.onGenerateAvatar,
                modifier = Modifier.weight(1.15f),
                enabled = enabled && hasPrompt,
                tone = GlassPillTone.Accent,
                size = GlassPillSize.Regular,
                leadingIcon = Icons.Rounded.AutoAwesome,
            )
        } else {
            GlassPill(
                label = if (showRelayConfig) "收起生图配置" else "配置 AI 生图",
                onClick = onToggleRelayConfig,
                modifier = Modifier.weight(1.15f),
                enabled = enabled,
                size = GlassPillSize.Regular,
                leadingIcon = Icons.Rounded.Settings,
            )
        }
        GlassPill(
            label = "相册选图",
            onClick = actions.onPickAvatar,
            modifier = Modifier.weight(0.95f),
            enabled = enabled,
            size = GlassPillSize.Regular,
            leadingIcon = Icons.Rounded.PhotoLibrary,
        )
        if (hasAvatar) {
            GlassPill(
                label = "移除",
                onClick = actions.onRemoveAvatar,
                enabled = enabled,
                tone = GlassPillTone.Danger,
                size = GlassPillSize.Regular,
                leadingIcon = Icons.Rounded.DeleteOutline,
            )
        }
    }
}

@Composable
private fun PersonaRelayConfigPanel(
    visible: Boolean,
    status: ImageRelayStatus,
    deps: PersonaAvatarStudioDeps,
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
private fun PersonaAvatarPromptSection(
    prompt: String,
    style: ForgeImageStyle,
    expanded: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit,
    onSelectStyle: (ForgeImageStyle) -> Unit,
    onUpdatePrompt: (String) -> Unit,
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
            text = "头像画风与画面描述（${style.label}）",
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
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                ForgeImageStyle.entries.forEach { item ->
                    GlassPill(
                        label = item.label,
                        onClick = { onSelectStyle(item) },
                        modifier = Modifier.weight(1f),
                        selected = item == style,
                        enabled = enabled,
                        size = GlassPillSize.Compact,
                    )
                }
            }
            OutlinedTextField(
                value = prompt,
                onValueChange = onUpdatePrompt,
                enabled = enabled,
                label = { Text("AI 头像画面描述（选填，1:1 肖像）", fontSize = 12.sp, fontStyle = FontStyle.Normal) },
                placeholder = { Text("描述脸部特征、发型、衣着与光线氛围…", fontSize = 12.5.sp, fontStyle = FontStyle.Normal) },
                minLines = 2,
                maxLines = 4,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
                colors = theaterOutlinedTextFieldColors(),
            )
        }
    }
}
