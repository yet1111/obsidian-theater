package com.ye.zhijiantheater.ui.components.relay

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.ui.components.RelayModelFormatLogic
import com.ye.zhijiantheater.ui.components.models.ModelAccordionCard
import com.ye.zhijiantheater.ui.components.models.ModelChoiceChip
import com.ye.zhijiantheater.ui.components.models.rememberExpandedModelGroup
import com.ye.zhijiantheater.ui.designsystem.glass.GlassEmptyState
import com.ye.zhijiantheater.ui.designsystem.glass.glassCardSurface
import com.ye.zhijiantheater.ui.designsystem.glass.pressScale
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

internal fun RelayProfile.pickerModels(): List<String> =
    (listOf(defaultModel) + models).map { it.trim() }.filter { it.isNotEmpty() }.distinct()

internal fun relayLatencyLabel(ms: Int?): String = ms?.let { "$it ms" } ?: "未测速"

internal fun RelayProfile.pickerSubtitle(modelCount: Int): String {
    val availability = if (enabled) "" else "已停用 · "
    val protocolLabel = RelayModelFormatLogic.protocolLabel(protocol)
    return "$availability$protocolLabel · ${relayLatencyLabel(lastLatencyMs)} · $modelCount 个模型"
}

@Composable
fun RelayQuickPickerList(
    relays: List<RelayProfile>,
    selectedModelId: String,
    onSelectModel: (RelayProfile, String) -> Unit,
    onOpenManage: () -> Unit,
    modifier: Modifier = Modifier,
    horizontalInset: Dp = 16.dp,
    manageLabel: String = "管理中转站与调参",
) {
    val stations = remember(relays) {
        relays.filter { it.enabled }.mapNotNull { profile ->
            val models = profile.pickerModels()
            if (models.isEmpty()) null else profile to models
        }
    }
    val selected = remember(selectedModelId) { RelayModelFormatLogic.parse(selectedModelId) }
    val stationIds = remember(stations) { stations.map { it.first.id } }
    var expandedProfileId by rememberExpandedModelGroup(stationIds, selected?.first)
    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(start = horizontalInset, end = horizontalInset, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (stations.isEmpty()) {
            item(key = "relay_empty") { GlassEmptyState("暂无可选中转模型", "") }
        }
        items(stations, key = { "relay_site_${it.first.id}" }) { (profile, models) ->
            val selectedModel = selected?.takeIf { it.first == profile.id }?.second
            ModelAccordionCard(
                title = profile.name,
                subtitle = profile.pickerSubtitle(models.size),
                active = selectedModel != null,
                expanded = expandedProfileId == profile.id,
                onToggle = { expandedProfileId = if (expandedProfileId == profile.id) null else profile.id },
                modifier = Modifier.animateItem(),
            ) {
                RelayModelChoices(models, selectedModel, enabled = true) { onSelectModel(profile, it) }
            }
        }
        item(key = "relay_manage") { RelayManageEntry(manageLabel, onOpenManage) }
    }
}

@Composable
internal fun RelayModelChoices(models: List<String>, selectedModel: String?, enabled: Boolean, onSelect: (String) -> Unit) {
    models.forEach { model ->
        key(model) {
            ModelChoiceChip(
                label = model,
                selected = model == selectedModel,
                onClick = { onSelect(model) },
                enabled = enabled,
                showCheck = true,
            )
        }
    }
}

@Composable
private fun RelayManageEntry(label: String, onOpenManage: () -> Unit) {
    val p = LocalTheaterPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(onClick = onOpenManage, pressedScale = 0.985f)
            .glassCardSurface(shape = RoundedCornerShape(14.dp))
            .heightIn(min = 48.dp)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Rounded.Tune, contentDescription = null, tint = p.muted, modifier = Modifier.size(18.dp))
        Text(
            label, modifier = Modifier.weight(1f), color = p.inkSecondary, fontSize = 14.sp,
            fontStyle = FontStyle.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = p.muted.copy(alpha = 0.6f), modifier = Modifier.size(18.dp))
    }
}

@Composable
fun ModelBreadcrumbBar(
    parentLabel: String,
    currentTitle: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalTheaterPalette.current
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val parentMaxWidth = maxWidth * 0.48f
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.widthIn(max = parentMaxWidth).pressScale(onClick = onBack).heightIn(min = 40.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = p.muted, modifier = Modifier.size(16.dp))
                    Text(
                        parentLabel, color = p.muted, fontSize = 13.sp, fontStyle = FontStyle.Normal,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                Text("·", color = p.muted, fontStyle = FontStyle.Normal)
                Text(
                    currentTitle, modifier = Modifier.weight(1f).semantics { heading() },
                    color = p.ink, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, fontStyle = FontStyle.Normal,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            HorizontalDivider(thickness = 0.5.dp, color = p.hairline)
        }
    }
}
