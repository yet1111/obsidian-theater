package com.ye.zhijiantheater.ui.screens.cardforge

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.model.ModelOption
import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.ui.CardForgeLogic
import com.ye.zhijiantheater.ui.components.LocalDisguiseActive
import com.ye.zhijiantheater.ui.components.relay.RelayQuickPickerList
import com.ye.zhijiantheater.ui.designsystem.glass.GlassBadge
import com.ye.zhijiantheater.ui.designsystem.glass.GlassEmptyState
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillSize
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillTone
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterActionSheet
import com.ye.zhijiantheater.ui.designsystem.glass.glassCardSurface
import com.ye.zhijiantheater.ui.designsystem.glass.pressScale
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

@Composable
internal fun ForgeModelStrip(
    activeModel: ModelOption?,
    isOverride: Boolean,
    busy: Boolean,
    onOpenPicker: () -> Unit,
) {
    val p = LocalTheaterPalette.current
    val (station, modelName) = remember(activeModel) { CardForgeLogic.formatModelStationAndName(activeModel) }
    val titleText = if (station.isNotBlank()) "$station · $modelName" else modelName
    val cardShape = RoundedCornerShape(14.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(onClick = onOpenPicker, enabled = !busy, pressedScale = 0.985f)
            .clip(cardShape)
            .background(p.card, cardShape)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.AutoAwesome,
            contentDescription = null,
            tint = if (activeModel == null) p.danger else p.inkSecondary,
            modifier = Modifier.size(18.dp),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = titleText,
                color = if (activeModel == null) p.danger else p.ink,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                fontStyle = FontStyle.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = when {
                    activeModel == null -> "请先接入至少一条中转模型通道"
                    isOverride -> "本次临时模型 · 不影响阅读主力"
                    else -> "跟随主力模型"
                },
                color = p.muted,
                fontSize = 11.5.sp,
                fontStyle = FontStyle.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = if (activeModel == null) "接入" else "切换",
                color = if (activeModel == null) p.danger else p.accent,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                fontStyle = FontStyle.Normal,
            )
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = if (activeModel == null) p.danger else p.muted,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
internal fun ForgeModelPickerSheet(
    visible: Boolean,
    relays: List<RelayProfile>,
    activeModel: ModelOption?,
    hasOverride: Boolean,
    onDismiss: () -> Unit,
    onSelectOverride: (String?) -> Unit,
    onOpenByokWizard: () -> Unit,
) {
    if (!visible) return
    val disguised = LocalDisguiseActive.current
    LaunchedEffect(disguised) {
        if (disguised) onDismiss()
    }
    if (disguised) return
    val p = LocalTheaterPalette.current
    var query by rememberSaveable { mutableStateOf("") }
    val totalModels = remember(relays) { CardForgeLogic.availableModels(relays).size }
    val filteredRelays = remember(relays, query) { CardForgeLogic.filterRelaysByQuery(relays, query) }

    TheaterActionSheet(
        visible = true,
        title = "选择本次制卡模型",
        subtitle = "仅用于当前人设卡工坊，不会更改你的全局阅读对话模型",
        onDismiss = onDismiss,
        scrollable = false,
        imeAware = true,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().fillMaxHeight(0.76f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (hasOverride) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "当前已临时覆盖工坊模型",
                        color = p.inkSecondary,
                        fontSize = 12.sp,
                        fontStyle = FontStyle.Normal,
                    )
                    GlassPill(
                        label = "恢复跟随全局",
                        onClick = { onSelectOverride(null) },
                        leadingIcon = Icons.Rounded.Refresh,
                        size = GlassPillSize.Compact,
                        tone = GlassPillTone.Subtle,
                    )
                }
            }
            if (totalModels > 5) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("按通道名或模型名筛选…", fontSize = 13.sp, fontStyle = FontStyle.Normal) },
                    leadingIcon = { Icon(Icons.Rounded.Search, null, tint = p.muted, modifier = Modifier.size(18.dp)) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Rounded.Close, "清空搜索", tint = p.muted, modifier = Modifier.size(16.dp))
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = p.accent,
                        unfocusedBorderColor = p.hairline,
                        focusedTextColor = p.ink,
                        unfocusedTextColor = p.ink,
                        focusedPlaceholderColor = p.muted,
                        unfocusedPlaceholderColor = p.muted,
                    ),
                )
            }
            if (filteredRelays.isEmpty() && query.isNotBlank()) {
                Column(modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 18.dp, vertical = 12.dp)) {
                    GlassEmptyState("没有匹配的模型", "试试更换关键字，或清空搜索查看全部通道。")
                }
            } else {
                RelayQuickPickerList(
                    relays = filteredRelays,
                    selectedModelId = activeModel?.id.orEmpty(),
                    onSelectModel = { profile, model -> onSelectOverride("relay:${profile.id}:$model") },
                    onOpenManage = onOpenByokWizard,
                    modifier = Modifier.weight(1f),
                    horizontalInset = 18.dp,
                    manageLabel = "添加或管理中转模型（返回保留草稿）",
                )
            }
        }
    }
}
