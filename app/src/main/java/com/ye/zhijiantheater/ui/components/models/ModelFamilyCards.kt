package com.ye.zhijiantheater.ui.components.models

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected as semanticsSelected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.model.ModelOption
import com.ye.zhijiantheater.ui.designsystem.glass.GlassIconCircleButton
import com.ye.zhijiantheater.ui.designsystem.glass.glassCardSurface
import com.ye.zhijiantheater.ui.designsystem.glass.pressScale
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

@Composable
internal fun GmpSearchField(query: String, onQueryChange: (String) -> Unit, modifier: Modifier = Modifier) {
    val p = LocalTheaterPalette.current
    val focus = LocalFocusManager.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    BasicTextField(
        value = query, onValueChange = onQueryChange, singleLine = true,
        textStyle = TextStyle(color = p.ink, fontSize = 14.sp, fontStyle = FontStyle.Normal), cursorBrush = SolidColor(p.accent),
        interactionSource = interaction,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        modifier = modifier.fillMaxWidth().height(44.dp),
        decorationBox = { inner ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .glassCardSurface(shape = CircleShape, active = focused)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Search, contentDescription = null, tint = p.muted, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(10.dp))
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) Text("搜索模型或档位", color = p.muted, fontSize = 13.5.sp, fontStyle = FontStyle.Normal)
                    inner()
                }
                if (query.isNotEmpty()) {
                    GlassIconCircleButton(Icons.Rounded.Close, "清空搜索", { onQueryChange("") }, size = 28.dp)
                }
            }
        },
    )
}

@Composable
internal fun GmpFamilyCard(
    family: GmpFamily,
    selectedModelId: String,
    featured: Boolean,
    expanded: Boolean,
    onToggle: (() -> Unit)?,
    onSelectModel: (ModelOption) -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeVariant = family.variants.firstOrNull { it.option.id == selectedModelId }
    val haptic = LocalHapticFeedback.current
    ModelAccordionCard(
        title = family.name,
        subtitle = "${activeVariant?.let { "当前：${it.cn}" } ?: family.meta.badge} · ${family.meta.subtitle}",
        active = activeVariant != null,
        featured = featured,
        expanded = expanded,
        onToggle = onToggle,
        modifier = modifier,
    ) {
        family.variants.forEach { variant ->
            key(variant.option.id) {
                ModelChoiceChip(
                    label = if (variant.short.isNotEmpty()) "${variant.cn} ${variant.short}" else variant.cn,
                    selected = variant == activeVariant,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSelectModel(variant.option)
                    },
                )
            }
        }
    }
}

@Composable
internal fun rememberExpandedModelGroup(keys: List<String>, selectedKey: String?): MutableState<String?> {
    val activeKey = selectedKey?.takeIf { it in keys }
    val initialKey = activeKey ?: keys.firstOrNull()
    val expanded = rememberSaveable(activeKey, keys.isEmpty()) { mutableStateOf(initialKey) }
    LaunchedEffect(keys, initialKey) {
        val current = expanded.value
        if (current != null && current !in keys) expanded.value = initialKey
    }
    return expanded
}

@Composable
internal fun ModelAccordionCard(
    title: String,
    subtitle: String,
    active: Boolean,
    expanded: Boolean,
    onToggle: (() -> Unit)?,
    modifier: Modifier = Modifier,
    featured: Boolean = false,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    val header = if (onToggle != null) {
        Modifier.pressScale(onClick = onToggle, pressedScale = 0.985f).clip(shape)
    } else Modifier
    Column(modifier.fillMaxWidth().glassCardSurface(shape = shape, active = active, glintInset = 14.dp)) {
        ModelPickerSummaryRow(
            title = title,
            subtitle = subtitle,
            active = active,
            featured = featured,
            trailingIcon = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
            modifier = header.semantics(mergeDescendants = true) { stateDescription = if (expanded) "已展开" else "已收起" },
        )
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            ModelChoiceFlow(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp), content)
        }
    }
}

@Composable
internal fun ModelPickerSummaryRow(
    title: String,
    subtitle: String,
    active: Boolean,
    trailingIcon: ImageVector,
    modifier: Modifier = Modifier,
    featured: Boolean = false,
    minHeight: Dp = 52.dp,
) {
    val p = LocalTheaterPalette.current
    val marker = when {
        active -> p.accent
        featured -> p.dialogue.copy(alpha = 0.55f)
        else -> p.muted.copy(alpha = 0.28f)
    }
    Row(
        modifier.fillMaxWidth().heightIn(min = minHeight).padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Spacer(Modifier.size(width = 3.dp, height = 20.dp).background(marker, RoundedCornerShape(2.dp)))
        Column(Modifier.weight(1f)) {
            Text(
                title, color = p.ink, fontSize = 15.sp, lineHeight = 20.sp,
                fontWeight = FontWeight.Medium, fontStyle = FontStyle.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                subtitle, color = p.muted, fontSize = 12.sp, lineHeight = 16.sp,
                fontStyle = FontStyle.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (active) {
            Spacer(Modifier.size(6.dp).background(p.ok, CircleShape).semantics { contentDescription = "当前选用" })
        }
        Icon(trailingIcon, contentDescription = null, tint = p.muted.copy(alpha = 0.6f), modifier = Modifier.size(18.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ModelChoiceFlow(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    FlowRow(
        modifier = modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) { content() }
}

@Composable
internal fun ModelChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    enabled: Boolean = true,
    showCheck: Boolean = false,
) {
    val p = LocalTheaterPalette.current
    val shape = RoundedCornerShape(8.dp)
    val ink = if (selected) p.dialogue else p.inkSecondary
    Row(
        modifier = Modifier
            .heightIn(min = 32.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .semantics { semanticsSelected = selected }
            .pressScale(onClick = onClick, enabled = enabled, role = Role.RadioButton)
            .clip(shape)
            .background(if (selected) p.accent.copy(alpha = 0.20f) else p.ink.copy(alpha = 0.06f))
            .then(if (selected) Modifier.border(0.9.dp, p.accent, shape) else Modifier)
            .padding(horizontal = 10.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (selected && showCheck) {
            Icon(Icons.Rounded.Check, contentDescription = null, tint = ink, modifier = Modifier.size(14.dp))
        }
        Text(
            label, color = ink, fontSize = 12.5.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium,
            fontStyle = FontStyle.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}
