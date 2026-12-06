package com.ye.zhijiantheater.ui.screens.dossier

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.vault.CoreDossierView
import com.ye.zhijiantheater.data.vault.CoreMemoryFormLogic
import com.ye.zhijiantheater.ui.designsystem.glass.GlassBadge
import com.ye.zhijiantheater.ui.designsystem.glass.GroupedInsetDivider
import com.ye.zhijiantheater.ui.designsystem.glass.GroupedInsetSection
import com.ye.zhijiantheater.ui.designsystem.glass.pressScale
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

@Composable
internal fun CoreSectionHeaderRow(title: String, canAdd: Boolean, addLabel: String, onAdd: () -> Unit) {
    val p = LocalTheaterPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            color = p.muted,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            fontStyle = FontStyle.Normal,
            modifier = Modifier.weight(1f),
        )
        if (canAdd) {
            Row(
                modifier = Modifier
                    .pressScale(onClick = onAdd, pressedScale = 0.95f)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Icon(Icons.Rounded.Add, contentDescription = addLabel, tint = p.accent, modifier = Modifier.size(15.dp))
                Text(addLabel, color = p.accent, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, fontStyle = FontStyle.Normal)
            }
        }
    }
}

@Composable
internal fun CoreSingletonRow(
    label: String,
    body: String,
    placeholder: Boolean,
    locked: Boolean,
    canEdit: Boolean,
    onClick: () -> Unit,
) {
    val p = LocalTheaterPalette.current
    val mod = if (canEdit) Modifier.pressScale(onClick = onClick, pressedScale = 0.985f) else Modifier
    Row(
        modifier = mod.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(label, color = p.muted, fontSize = 12.sp, fontWeight = FontWeight.Medium, fontStyle = FontStyle.Normal)
                if (locked) LockedChip()
            }
            Text(
                text = body,
                color = if (placeholder) p.muted else p.ink,
                fontSize = 14.5.sp,
                lineHeight = 21.sp,
                fontStyle = FontStyle.Normal,
            )
        }
        if (canEdit) {
            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = p.muted.copy(alpha = 0.7f), modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
internal fun CoreCheckableRow(
    title: String,
    subtitle: String?,
    resolved: Boolean,
    locked: Boolean,
    canEdit: Boolean,
    onToggle: () -> Unit,
    onEdit: () -> Unit,
) {
    val p = LocalTheaterPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(end = 14.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .clickable(enabled = canEdit, onClick = onToggle),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(if (resolved) p.ok else p.card, CircleShape)
                    .border(1.4.dp, if (resolved) p.ok else p.muted.copy(alpha = 0.65f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (resolved) {
                    Icon(Icons.Rounded.Check, contentDescription = "已兑现", tint = p.toastInk, modifier = Modifier.size(14.dp))
                }
            }
        }
        Row(
            modifier = Modifier
                .weight(1f)
                .then(if (canEdit) Modifier.pressScale(onClick = onEdit, pressedScale = 0.985f) else Modifier)
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = title,
                        color = if (resolved) p.muted else p.ink,
                        fontSize = 14.5.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Medium,
                        fontStyle = FontStyle.Normal,
                        textDecoration = if (resolved) TextDecoration.LineThrough else TextDecoration.None,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (locked) LockedChip()
                }
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        color = if (resolved) p.muted.copy(alpha = 0.78f) else p.inkSecondary,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        fontStyle = FontStyle.Normal,
                    )
                }
            }
            if (canEdit) {
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = p.muted.copy(alpha = 0.7f),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
internal fun CoreCastRow(
    name: String,
    role: String,
    relation: String,
    locked: Boolean,
    canEdit: Boolean,
    onClick: () -> Unit,
) {
    val p = LocalTheaterPalette.current
    val mod = if (canEdit) Modifier.pressScale(onClick = onClick, pressedScale = 0.985f) else Modifier
    Row(
        modifier = mod.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(name, color = p.ink, fontSize = 15.sp, fontWeight = FontWeight.Medium, fontStyle = FontStyle.Normal)
                if (role.isNotBlank()) {
                    Text(role, color = p.muted, fontSize = 12.5.sp, fontStyle = FontStyle.Normal)
                }
                if (locked) LockedChip()
            }
            Text(
                text = relation.ifBlank { "已入场人物" },
                color = p.inkSecondary,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                fontStyle = FontStyle.Normal,
            )
        }
        if (canEdit) {
            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = p.muted.copy(alpha = 0.7f), modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
internal fun CoreKnowledgeRow(
    actor: String,
    blindSpot: Boolean,
    text: String,
    locked: Boolean,
    canEdit: Boolean,
    onClick: () -> Unit,
) {
    val p = LocalTheaterPalette.current
    val mod = if (canEdit) Modifier.pressScale(onClick = onClick, pressedScale = 0.985f) else Modifier
    Row(
        modifier = mod.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Text(actor, color = p.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium, fontStyle = FontStyle.Normal)
                Text(
                    text = if (blindSpot) "未知" else "已知",
                    color = if (blindSpot) p.warn else p.ok,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    fontStyle = FontStyle.Normal,
                )
                if (locked) LockedChip()
            }
            Text(text = text, color = p.inkSecondary, fontSize = 13.5.sp, lineHeight = 19.sp, fontStyle = FontStyle.Normal)
        }
        if (canEdit) {
            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = p.muted.copy(alpha = 0.7f), modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
internal fun CoreBaselineRow(title: String, subtitle: String? = null, canEdit: Boolean, onClick: () -> Unit) {
    val p = LocalTheaterPalette.current
    val mod = if (canEdit) Modifier.pressScale(onClick = onClick, pressedScale = 0.985f) else Modifier
    Row(
        modifier = mod.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = p.ink, fontSize = 14.sp, lineHeight = 20.sp, fontStyle = FontStyle.Normal)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, color = p.inkSecondary, fontSize = 12.5.sp, lineHeight = 18.sp, fontStyle = FontStyle.Normal)
            }
        }
        if (canEdit) {
            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = p.muted.copy(alpha = 0.7f), modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
internal fun CoreEmptyRow(message: String) {
    Text(
        text = message,
        color = LocalTheaterPalette.current.muted,
        fontSize = 13.sp,
        lineHeight = 19.sp,
        fontStyle = FontStyle.Normal,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 15.dp),
    )
}

@Composable
private fun LockedChip() {
    val p = LocalTheaterPalette.current
    Icon(
        imageVector = Icons.Rounded.Lock,
        contentDescription = "已固定",
        tint = p.muted.copy(alpha = 0.72f),
        modifier = Modifier.size(12.dp),
    )
}

@Composable
internal fun StaleManualSection(view: CoreDossierView) {
    val p = LocalTheaterPalette.current
    var expanded by remember(view.scope) { mutableStateOf(false) }
    GroupedInsetSection {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pressScale(onClick = { expanded = !expanded }, pressedScale = 0.985f)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "因修改历史已停用的手工记录（${view.staleManualItems.size}）",
                color = p.muted,
                fontSize = 12.5.sp,
                fontStyle = FontStyle.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(6.dp))
            Icon(
                imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = null,
                tint = p.muted,
                modifier = Modifier.size(18.dp),
            )
        }
        if (expanded) {
            view.staleManualItems.forEach { item ->
                GroupedInsetDivider(startInset = 16.dp)
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Text(
                        text = CoreMemoryFormLogic.categoryLabel(item.event.category),
                        color = p.muted,
                        fontSize = 11.sp,
                        fontStyle = FontStyle.Normal,
                    )
                    Text(
                        text = item.payload.display().ifBlank { "已移除项" },
                        color = p.muted,
                        fontSize = 13.sp,
                        fontStyle = FontStyle.Normal,
                    )
                }
            }
        }
    }
}
