package com.ye.zhijiantheater.ui.screens.persona

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.local.VaultPlayerPersonaEntity
import com.ye.zhijiantheater.data.persona.BookPersonaBindingMode
import com.ye.zhijiantheater.data.persona.EffectivePersonaSource
import com.ye.zhijiantheater.data.persona.EffectivePlayerIdentity
import com.ye.zhijiantheater.data.persona.PersonaForgePreset
import com.ye.zhijiantheater.data.persona.PlayerPersonaImagePaths
import com.ye.zhijiantheater.ui.PlayerPersonaUiState
import com.ye.zhijiantheater.ui.components.PortraitAvatar
import com.ye.zhijiantheater.ui.designsystem.glass.GlassBadge
import com.ye.zhijiantheater.ui.designsystem.glass.GlassIconCircleButton
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillSize
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillTone
import com.ye.zhijiantheater.ui.designsystem.glass.GlassSectionHeader
import com.ye.zhijiantheater.ui.designsystem.glass.glassCardSurface
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

internal data class PersonaLibraryActions(
    val onStartNew: () -> Unit,
    val onStartPreset: (PersonaForgePreset) -> Unit,
    val onEdit: (String) -> Unit,
    val onRequestDelete: (VaultPlayerPersonaEntity) -> Unit,
    val onSetDefault: (String) -> Unit,
    val onClearDefault: () -> Unit,
    val onBindMode: (BookPersonaBindingMode, String?) -> Unit,
)

@Composable
internal fun PlayerPersonaLibraryBody(
    state: PlayerPersonaUiState,
    actions: PersonaLibraryActions,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.activeBookId != null) {
            BookBindingStatusCard(
                effective = state.effectiveIdentity,
                bindingMode = BookPersonaBindingMode.fromWire(state.activeBookBinding?.mode),
                busy = state.isBusy,
                onBindMode = { mode -> actions.onBindMode(mode, null) },
            )
        }
        if (state.personas.isEmpty()) {
            EmptyPersonaLibraryCard(
                busy = state.isBusy,
                onStartPreset = actions.onStartPreset,
                onStartNew = actions.onStartNew,
            )
        } else {
            GlassSectionHeader("已收藏的身份面具（${state.personas.size}）")
            state.personas.forEach { persona ->
                val isSpecificBound = state.activeBookId != null &&
                    state.activeBookBinding?.mode == BookPersonaBindingMode.SPECIFIC.wire &&
                    state.activeBookBinding.personaId == persona.personaId
                val isActiveForBook = state.activeBookId != null &&
                    state.effectiveIdentity?.personaId == persona.personaId
                PersonaLibraryCard(
                    persona = persona,
                    boundCount = state.boundBookCounts[persona.personaId] ?: 0,
                    hasActiveBook = state.activeBookId != null,
                    isSpecificBound = isSpecificBound,
                    isActiveForBook = isActiveForBook,
                    busy = state.isBusy,
                    actions = actions,
                )
            }
        }
    }
}

@Composable
private fun BookBindingStatusCard(
    effective: EffectivePlayerIdentity?,
    bindingMode: BookPersonaBindingMode,
    busy: Boolean,
    onBindMode: (BookPersonaBindingMode) -> Unit,
) {
    val p = LocalTheaterPalette.current
    val sourceBadge = when (effective?.source) {
        EffectivePersonaSource.BOOK_SPECIFIC -> "本书专属面具"
        EffectivePersonaSource.GLOBAL_DEFAULT -> "跟随全局默认"
        EffectivePersonaSource.BOOK_NATIVE, null -> "本书原设"
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .glassCardSurface(shape = RoundedCornerShape(18.dp), active = true, glintInset = 18.dp)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            PortraitAvatar(
                imageUrl = effective?.avatarUrl.orEmpty(),
                contentDescription = effective?.playerName?.ifBlank { "我" } ?: "我",
                size = 42.dp,
                accentRim = effective?.source != EffectivePersonaSource.BOOK_NATIVE,
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "本书当前生效：${effective?.playerName?.ifBlank { "我" } ?: "我"}",
                    color = p.ink,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontStyle = FontStyle.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = effective?.personaText?.takeIf(String::isNotBlank)
                        ?: "当前未附加额外主控设定，按本书原设自由扮演",
                    color = p.muted,
                    fontSize = 11.5.sp,
                    fontStyle = FontStyle.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            GlassBadge(sourceBadge, strong = effective?.source != EffectivePersonaSource.BOOK_NATIVE)
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassPill(
                label = "跟随全局默认",
                onClick = { onBindMode(BookPersonaBindingMode.FOLLOW_DEFAULT) },
                modifier = Modifier.weight(1f),
                selected = bindingMode == BookPersonaBindingMode.FOLLOW_DEFAULT,
                enabled = !busy,
                size = GlassPillSize.Compact,
            )
            GlassPill(
                label = "仅用本书原设",
                onClick = { onBindMode(BookPersonaBindingMode.BOOK_NATIVE) },
                modifier = Modifier.weight(1f),
                selected = bindingMode == BookPersonaBindingMode.BOOK_NATIVE,
                enabled = !busy,
                size = GlassPillSize.Compact,
            )
        }
        Text(
            text = "也可点下方任意面具卡片的「挂载本书」单独指定，切换后下一轮对话自动同步。",
            color = p.muted,
            fontSize = 11.sp,
            lineHeight = 15.5.sp,
            fontStyle = FontStyle.Normal,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmptyPersonaLibraryCard(
    busy: Boolean,
    onStartPreset: (PersonaForgePreset) -> Unit,
    onStartNew: () -> Unit,
) {
    val p = LocalTheaterPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .glassCardSurface(shape = RoundedCornerShape(18.dp), glintInset = 18.dp)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.Rounded.AutoAwesome, null, tint = p.accent, modifier = Modifier.size(16.dp))
            Text(
                text = "建一套属于你的「我」",
                color = p.dialogue,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                fontStyle = FontStyle.Normal,
            )
        }
        Text(
            text = "存好你的称呼、人称、背景与头像，就能在任意书目一键切换身份，也能在 AI 人设卡工坊直接套用。" +
                "挑个灵感起手和导演共创，或点下方空白手写新建。",
            color = p.inkSecondary,
            fontSize = 12.5.sp,
            lineHeight = 19.sp,
            fontStyle = FontStyle.Normal,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            PersonaForgePreset.presets.forEach { preset ->
                GlassPill(
                    label = preset.title,
                    onClick = { onStartPreset(preset) },
                    enabled = !busy,
                    size = GlassPillSize.Compact,
                )
            }
        }
        GlassPill(
            label = "空白手写新建",
            onClick = onStartNew,
            enabled = !busy,
            tone = GlassPillTone.Subtle,
            size = GlassPillSize.Compact,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PersonaLibraryCard(
    persona: VaultPlayerPersonaEntity,
    boundCount: Int,
    hasActiveBook: Boolean,
    isSpecificBound: Boolean,
    isActiveForBook: Boolean,
    busy: Boolean,
    actions: PersonaLibraryActions,
) {
    val p = LocalTheaterPalette.current
    val avatarUrl = remember(persona.personaId, persona.avatarSha256) {
        if (persona.avatarSha256.isNotBlank()) PlayerPersonaImagePaths.path(persona.personaId, persona.avatarSha256) else ""
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .glassCardSurface(
                shape = RoundedCornerShape(18.dp),
                active = persona.isDefault || isActiveForBook,
                glintInset = 18.dp,
            )
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            PortraitAvatar(
                imageUrl = avatarUrl,
                contentDescription = persona.displayName,
                size = 50.dp,
                accentRim = persona.isDefault || isActiveForBook,
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = persona.displayName,
                        color = p.ink,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontStyle = FontStyle.Normal,
                    )
                    if (persona.pronouns.isNotBlank()) GlassBadge(persona.pronouns)
                    if (persona.isDefault) GlassBadge("全局默认", strong = true)
                    if (isActiveForBook) GlassBadge("本书生效", tint = p.ok, strong = true)
                }
                if (persona.tagline.isNotBlank()) {
                    Text(
                        text = persona.tagline,
                        color = p.dialogue,
                        fontSize = 12.sp,
                        fontStyle = FontStyle.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (persona.personaText.isNotBlank()) {
                    Text(
                        text = persona.personaText,
                        color = p.inkSecondary,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        fontStyle = FontStyle.Normal,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (boundCount > 0) {
                    Text(
                        text = "已单独挂载 $boundCount 部书目",
                        color = p.muted,
                        fontSize = 11.sp,
                        fontStyle = FontStyle.Normal,
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            if (hasActiveBook) {
                GlassPill(
                    label = if (isSpecificBound) "已挂载本书" else "挂载本书",
                    onClick = { actions.onBindMode(BookPersonaBindingMode.SPECIFIC, persona.personaId) },
                    selected = isSpecificBound,
                    enabled = !busy && !isSpecificBound,
                    tone = if (isSpecificBound) GlassPillTone.Accent else GlassPillTone.Neutral,
                    size = GlassPillSize.Compact,
                    leadingIcon = Icons.Rounded.CheckCircle,
                )
            }
            GlassPill(
                label = if (persona.isDefault) "取消默认" else "设为默认",
                onClick = { if (persona.isDefault) actions.onClearDefault() else actions.onSetDefault(persona.personaId) },
                selected = persona.isDefault,
                enabled = !busy,
                size = GlassPillSize.Compact,
                leadingIcon = if (persona.isDefault) Icons.Rounded.Star else Icons.Rounded.StarOutline,
            )
            GlassPill(
                label = "编辑",
                onClick = { actions.onEdit(persona.personaId) },
                enabled = !busy,
                size = GlassPillSize.Compact,
                leadingIcon = Icons.Rounded.Edit,
            )
            Spacer(Modifier.weight(1f))
            GlassIconCircleButton(
                icon = Icons.Rounded.DeleteOutline,
                contentDescription = "删除面具",
                onClick = { actions.onRequestDelete(persona) },
                size = 30.dp,
                enabled = !busy,
                tint = p.danger,
            )
        }
    }
}
