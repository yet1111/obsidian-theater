package com.ye.zhijiantheater.ui.screens.lorebook

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.model.LocalLoreEntry
import com.ye.zhijiantheater.ui.LorebookLogic
import com.ye.zhijiantheater.ui.designsystem.glass.*
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

@Composable
internal fun LocalLoreEditorDialog(
    projectId: String,
    editing: LocalLoreEntry?,
    onDismiss: () -> Unit,
    onSave: (LoreDraft) -> Unit,
) {
    val palette = LocalTheaterPalette.current
    val key = "$projectId:${editing?.id ?: "__new__"}"
    var title by rememberSaveable(key) { mutableStateOf(editing?.title.orEmpty()) }
    var keywordsRaw by rememberSaveable(key) { mutableStateOf(editing?.keywords?.joinToString("，").orEmpty()) }
    var content by rememberSaveable(key) { mutableStateOf(editing?.content.orEmpty()) }
    var alwaysActive by rememberSaveable(key) { mutableStateOf(editing?.alwaysActive ?: false) }

    val parsedPreviewCount = remember(keywordsRaw) { LorebookLogic.parseKeywords(keywordsRaw).size }
    val needsKeywordsHint = !alwaysActive && parsedPreviewCount == 0
    val fieldColors = theaterOutlinedTextFieldColors()

    TheaterGlassDialog(
        title = if (editing == null) "新增手机补充世界书" else "编辑补充世界书",
        onDismiss = onDismiss,
        imeAware = true,
        footer = {
            GlassPill("取消", onDismiss, tone = GlassPillTone.Subtle)
            GlassPill(
                label = "保存条目",
                onClick = { onSave(LoreDraft(title.trim(), keywordsRaw, content.trim(), alwaysActive)) },
                enabled = content.trim().isNotEmpty() && (alwaysActive || parsedPreviewCount > 0),
                tone = GlassPillTone.Accent,
            )
        },
    ) {
        OutlinedTextField(
            value = title,
            onValueChange = { if (it.length <= 40) title = it },
            label = { Text("设定标题", fontStyle = FontStyle.Normal) },
            placeholder = { Text("如：九寨沟酒店约定 / 角色口癖", fontStyle = FontStyle.Normal) },
            singleLine = true,
            colors = fieldColors,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
        )
        GlassToggleRow(
            title = "每轮常驻生效",
            subtitle = if (alwaysActive) "无需命中关键词，每轮自动融入背景" else "仅当你发消息命中下方关键词时触发",
            checked = alwaysActive,
            onCheckedChange = { alwaysActive = it },
        )
        if (!alwaysActive) {
            OutlinedTextField(
                value = keywordsRaw,
                onValueChange = { keywordsRaw = it },
                label = { Text("触发关键词（逗号或顿号分隔）", fontStyle = FontStyle.Normal) },
                placeholder = { Text("如：九寨沟，酒店，窗景，行李", fontStyle = FontStyle.Normal) },
                supportingText = {
                    Text(
                        text = if (needsKeywordsHint) {
                            "请至少填写 1 个关键词，或打开上方「每轮常驻生效」"
                        } else {
                            "已识别 $parsedPreviewCount 个触发关键词"
                        },
                        color = if (needsKeywordsHint) palette.warn else palette.muted,
                        fontSize = 11.sp,
                        fontStyle = FontStyle.Normal,
                    )
                },
                singleLine = true,
                colors = fieldColors,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        OutlinedTextField(
            value = content,
            onValueChange = { if (it.length <= 800) content = it },
            label = { Text("设定正文（${content.length}/800）", fontStyle = FontStyle.Normal) },
            placeholder = { Text("写清事实、约定、人物反应细节或环境锚点…", fontStyle = FontStyle.Normal) },
            minLines = 4,
            maxLines = 8,
            colors = fieldColors,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
