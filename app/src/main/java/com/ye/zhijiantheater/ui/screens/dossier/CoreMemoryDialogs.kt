package com.ye.zhijiantheater.ui.screens.dossier

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.local.CoreFactCategory
import com.ye.zhijiantheater.data.vault.CoreEditContext
import com.ye.zhijiantheater.data.vault.CoreEventPayload
import com.ye.zhijiantheater.data.vault.CoreFact
import com.ye.zhijiantheater.data.vault.CoreFactDraft
import com.ye.zhijiantheater.data.vault.CoreFormCheck
import com.ye.zhijiantheater.data.vault.CoreMemoryFormLogic
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillSize
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillTone
import com.ye.zhijiantheater.ui.designsystem.glass.SheetActionTone
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterConfirmDialog
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterGlassDialog
import com.ye.zhijiantheater.ui.designsystem.glass.theaterOutlinedTextFieldColors
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

internal data class CoreEditorTarget(
    val ctx: CoreEditContext,
    val category: CoreFactCategory,
    val existing: CoreFact?,
    val initialDraft: CoreFactDraft,
    val manualLocked: Boolean,
)

internal data class CoreEditorCallbacks(
    val onDismiss: () -> Unit,
    val onSave: (CoreEventPayload) -> Unit,
    val onReleaseAuto: () -> Unit,
    val onRequestDelete: () -> Unit,
)

@Composable
internal fun CoreMemoryEditorDialog(
    target: CoreEditorTarget,
    busy: Boolean,
    callbacks: CoreEditorCallbacks,
) {
    val p = LocalTheaterPalette.current
    val key = "${target.ctx.factKey}:${target.ctx.expectedSeq}:${target.ctx.historyEpoch}"
    var text by rememberSaveable(key) { mutableStateOf(target.initialDraft.text) }
    var name by rememberSaveable(key) { mutableStateOf(target.initialDraft.name) }
    var role by rememberSaveable(key) { mutableStateOf(target.initialDraft.role) }
    var relation by rememberSaveable(key) { mutableStateOf(target.initialDraft.relation) }
    var title by rememberSaveable(key) { mutableStateOf(target.initialDraft.title) }
    var detail by rememberSaveable(key) { mutableStateOf(target.initialDraft.detail) }
    var actor by rememberSaveable(key) { mutableStateOf(target.initialDraft.actor) }
    var kind by rememberSaveable(key) { mutableStateOf(target.initialDraft.kind) }

    val draft = CoreFactDraft(target.category, text, name, role, relation, title, detail, actor, kind)
    val check = remember(draft) { CoreMemoryFormLogic.buildPayload(draft) }
    val catLabel = CoreMemoryFormLogic.categoryLabel(target.category)
    val fieldColors = theaterOutlinedTextFieldColors()
    val fieldShape = RoundedCornerShape(14.dp)

    TheaterGlassDialog(
        title = if (target.existing == null) "新增$catLabel" else "编辑$catLabel",
        subtitle = "保存后下一轮对话自动按最新活体档案承接",
        onDismiss = { if (!busy) callbacks.onDismiss() },
        imeAware = true,
        footer = {
            if (target.existing != null) {
                GlassPill(
                    label = "删除",
                    onClick = callbacks.onRequestDelete,
                    enabled = !busy,
                    tone = GlassPillTone.Danger,
                    size = GlassPillSize.Compact,
                )
                Spacer(Modifier.weight(1f))
            }
            GlassPill("取消", callbacks.onDismiss, enabled = !busy, tone = GlassPillTone.Subtle)
            GlassPill(
                label = if (busy) "保存中…" else "保存",
                onClick = { if (check is CoreFormCheck.Valid) callbacks.onSave(check.payload) },
                enabled = !busy && check is CoreFormCheck.Valid,
                tone = GlassPillTone.Accent,
            )
        },
    ) {
        if (target.manualLocked && target.existing != null) {
            ManualLockStrip(busy = busy, onRelease = callbacks.onReleaseAuto)
        }
        when (target.category) {
            CoreFactCategory.STOP_POINT, CoreFactCategory.RELATION, CoreFactCategory.ARRANGEMENT -> {
                val count = CoreMemoryFormLogic.codePoints(text.trim())
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = {
                        Text(
                            text = "$catLabel（$count/${CoreMemoryFormLogic.MAX_TEXT}）",
                            color = if (count > CoreMemoryFormLogic.MAX_TEXT) p.danger else p.inkSecondary,
                            fontStyle = FontStyle.Normal,
                        )
                    },
                    placeholder = {
                        val hint = when (target.category) {
                            CoreFactCategory.STOP_POINT -> "例如：雨夜码头告别，约定明早再去旧书店"
                            CoreFactCategory.RELATION -> "例如：破冰回暖，嘴硬但已经开始护着对方"
                            else -> "例如：周五晚一起去旧码头核对账本"
                        }
                        Text(hint, fontStyle = FontStyle.Normal)
                    },
                    minLines = 2,
                    maxLines = 5,
                    colors = fieldColors,
                    shape = fieldShape,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            CoreFactCategory.CAST -> {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = {
                        val count = CoreMemoryFormLogic.codePoints(name.trim())
                        Text("人物姓名（$count/${CoreMemoryFormLogic.MAX_NAME}）", fontStyle = FontStyle.Normal)
                    },
                    singleLine = true,
                    colors = fieldColors,
                    shape = fieldShape,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = role,
                    onValueChange = { role = it },
                    label = {
                        val count = CoreMemoryFormLogic.codePoints(role.trim())
                        Text("身份定位（选填，$count/${CoreMemoryFormLogic.MAX_ROLE}）", fontStyle = FontStyle.Normal)
                    },
                    placeholder = { Text("例如：旧码头老船工 / 主角发小", fontStyle = FontStyle.Normal) },
                    singleLine = true,
                    colors = fieldColors,
                    shape = fieldShape,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = relation,
                    onValueChange = { relation = it },
                    label = {
                        val count = CoreMemoryFormLogic.codePoints(relation.trim())
                        Text("关系与近况（选填，$count/${CoreMemoryFormLogic.MAX_RELATION}）", fontStyle = FontStyle.Normal)
                    },
                    placeholder = { Text("例如：表面冷淡，私下帮主角藏过信件", fontStyle = FontStyle.Normal) },
                    minLines = 2,
                    maxLines = 4,
                    colors = fieldColors,
                    shape = fieldShape,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            CoreFactCategory.ECHO -> {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = {
                        val count = CoreMemoryFormLogic.codePoints(title.trim())
                        Text("伏笔标题（$count/${CoreMemoryFormLogic.MAX_TITLE}）", fontStyle = FontStyle.Normal)
                    },
                    placeholder = { Text("例如：生锈的黄铜钥匙", fontStyle = FontStyle.Normal) },
                    singleLine = true,
                    colors = fieldColors,
                    shape = fieldShape,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = detail,
                    onValueChange = { detail = it },
                    label = {
                        val count = CoreMemoryFormLogic.codePoints(detail.trim())
                        Text("细节说明（选填，$count/${CoreMemoryFormLogic.MAX_DETAIL}）", fontStyle = FontStyle.Normal)
                    },
                    placeholder = { Text("记录悬念来由或尚未揭晓的关键点", fontStyle = FontStyle.Normal) },
                    minLines = 2,
                    maxLines = 5,
                    colors = fieldColors,
                    shape = fieldShape,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            CoreFactCategory.KNOWLEDGE -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    GlassPill(
                        label = "已知信息",
                        onClick = { kind = "KNOWN" },
                        selected = kind != "BLIND_SPOT",
                        size = GlassPillSize.Compact,
                        modifier = Modifier.weight(1f),
                    )
                    GlassPill(
                        label = "信息盲区",
                        onClick = { kind = "BLIND_SPOT" },
                        selected = kind == "BLIND_SPOT",
                        size = GlassPillSize.Compact,
                        modifier = Modifier.weight(1f),
                    )
                }
                OutlinedTextField(
                    value = actor,
                    onValueChange = { actor = it },
                    label = {
                        val count = CoreMemoryFormLogic.codePoints(actor.trim())
                        Text("对象姓名（$count/${CoreMemoryFormLogic.MAX_NAME}）", fontStyle = FontStyle.Normal)
                    },
                    placeholder = { Text("例如：主角名或配角名", fontStyle = FontStyle.Normal) },
                    singleLine = true,
                    colors = fieldColors,
                    shape = fieldShape,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = {
                        val count = CoreMemoryFormLogic.codePoints(text.trim())
                        val fieldName = if (kind == "BLIND_SPOT") "尚不知情的事" else "已确认知晓的事"
                        Text("$fieldName（$count/${CoreMemoryFormLogic.MAX_TEXT}）", fontStyle = FontStyle.Normal)
                    },
                    placeholder = { Text("例如：并不知道玩家昨晚去过档案室", fontStyle = FontStyle.Normal) },
                    minLines = 2,
                    maxLines = 4,
                    colors = fieldColors,
                    shape = fieldShape,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        if (check is CoreFormCheck.Invalid) {
            Text(text = check.reason, color = p.warn, fontSize = 11.5.sp, fontStyle = FontStyle.Normal)
        }
    }
}

@Composable
private fun ManualLockStrip(busy: Boolean, onRelease: () -> Unit) {
    val p = LocalTheaterPalette.current
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(p.card, shape)
            .border(0.5.dp, p.hairline.copy(alpha = 0.55f), shape)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "已人工锁定，AI 不会自动覆写此条",
            color = p.muted,
            fontSize = 12.sp,
            fontWeight = FontWeight.Normal,
            fontStyle = FontStyle.Normal,
            modifier = Modifier.weight(1f),
        )
        GlassPill(
            label = "交回自动",
            onClick = onRelease,
            enabled = !busy,
            size = GlassPillSize.Compact,
            tone = GlassPillTone.Subtle,
        )
    }
}

@Composable
internal fun CoreMemoryDeleteDialog(
    target: CoreEditorTarget,
    deleting: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val label = CoreMemoryFormLogic.categoryLabel(target.category)
    val preview = target.existing?.value?.let { v ->
        v.name.ifBlank { v.title }.ifBlank { v.text }.take(28)
    }.orEmpty()
    val detail = if (preview.isBlank()) "这条$label" else "「$preview」"
    TheaterConfirmDialog(
        title = "删除$label？",
        message = "确认删除${detail}吗？删除后将从后续对话彻底撤回，且 AI 不会再自动恢复这条记录。",
        confirmLabel = if (deleting) "删除中…" else "确认删除",
        onConfirm = { if (!deleting) onConfirm() },
        onDismiss = { if (!deleting) onDismiss() },
        tone = SheetActionTone.Danger,
    )
}
