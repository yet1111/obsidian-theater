package com.ye.zhijiantheater.ui.screens.cardforge

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.cardforge.ForgeOutline
import com.ye.zhijiantheater.ui.CardForgeLogic
import com.ye.zhijiantheater.ui.designsystem.glass.GlassBadge
import com.ye.zhijiantheater.ui.designsystem.glass.glassCardSurface
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

private val CardShape: Shape = RoundedCornerShape(18.dp)

@Composable
internal fun CardForgeOutlineStep(
    outline: ForgeOutline,
    outlineRevision: Long,
    busy: Boolean,
    onUpdateOutline: ((ForgeOutline) -> ForgeOutline) -> Unit,
    onReviseOutline: (String) -> Unit,
) {
    val p = LocalTheaterPalette.current
    var revisionNote by rememberSaveable(outlineRevision) { mutableStateOf("") }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "骨架已拟定，你可以直接手改任意一项，或在底部用一句话让 AI 微调后再铸卡。",
            color = p.muted,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            fontStyle = FontStyle.Normal,
        )
        OutlineArchiveCard(
            outline = outline,
            outlineRevision = outlineRevision,
            enabled = !busy,
            onUpdateOutline = onUpdateOutline,
        )
        OutlineSkeletonCard(
            outline = outline,
            enabled = !busy,
            onUpdateOutline = onUpdateOutline,
        )
        ForgeRevisionBar(
            title = "让 AI 按你的意见微调大纲",
            value = revisionNote,
            placeholder = "例如：把防线收温和一点，或调整我的身份与初遇地点…",
            actionLabel = "微调大纲",
            enabled = !busy,
            onValueChange = { revisionNote = it },
            onSubmit = {
                val note = revisionNote.trim()
                if (note.isNotEmpty()) {
                    revisionNote = ""
                    onReviseOutline(note)
                }
            },
        )
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun OutlineArchiveCard(
    outline: ForgeOutline,
    outlineRevision: Long,
    enabled: Boolean,
    onUpdateOutline: ((ForgeOutline) -> ForgeOutline) -> Unit,
) {
    val p = LocalTheaterPalette.current
    var tagsRaw by rememberSaveable(outlineRevision) {
        mutableStateOf(outline.tags.joinToString("、"))
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .glassCardSurface(shape = CardShape, glintInset = 18.dp)
            .padding(15.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("书目档案", color = p.dialogue, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, fontStyle = FontStyle.Normal)
        ForgeTextField(
            label = "书名",
            value = outline.bookTitle,
            onValueChange = { text -> onUpdateOutline { it.copy(bookTitle = text) } },
            placeholder = "书名",
            serif = true,
            enabled = enabled,
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ForgeTextField(
                label = "角色姓名",
                value = outline.heroineName,
                onValueChange = { text -> onUpdateOutline { it.copy(heroineName = text) } },
                placeholder = "主角姓名",
                modifier = Modifier.weight(1f),
                enabled = enabled,
            )
            ForgeTextField(
                label = "我的称呼",
                value = outline.playerName,
                onValueChange = { text -> onUpdateOutline { it.copy(playerName = text) } },
                placeholder = "我",
                modifier = Modifier.weight(0.75f),
                enabled = enabled,
            )
        }
        ForgeTextField(
            label = "我的人设定位（清空即改为自由留白）",
            value = outline.playerPersonaSummary,
            onValueChange = { text -> onUpdateOutline { it.copy(playerPersonaSummary = text) } },
            placeholder = "留空代表客观留白、开玩后自由塑造自己",
            minLines = 2,
            maxLines = 3,
            enabled = enabled,
        )
        ForgeTextField(
            label = "一句话悬念钩子",
            value = outline.tagline,
            onValueChange = { text -> onUpdateOutline { it.copy(tagline = text) } },
            placeholder = "一句话引人入场的情境悬念",
            minLines = 2,
            maxLines = 3,
            serif = true,
            enabled = enabled,
        )
        ForgeTextField(
            label = "标签（逗号或顿号分隔）",
            value = tagsRaw,
            onValueChange = { text ->
                tagsRaw = text
                onUpdateOutline { it.copy(tags = CardForgeLogic.parseTagsInput(text)) }
            },
            placeholder = "如：现代现实、慢热、老街修书",
            enabled = enabled,
        )
        if (outline.tags.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                outline.tags.forEach { GlassBadge(it) }
            }
        }
    }
}

@Composable
private fun OutlineSkeletonCard(
    outline: ForgeOutline,
    enabled: Boolean,
    onUpdateOutline: ((ForgeOutline) -> ForgeOutline) -> Unit,
) {
    val p = LocalTheaterPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .glassCardSurface(shape = CardShape)
            .padding(15.dp),
        verticalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        Text("人物与剧情骨架", color = p.dialogue, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, fontStyle = FontStyle.Normal)
        ForgeTextField(
            label = "时代与日常舞台",
            value = outline.settingSummary,
            onValueChange = { text -> onUpdateOutline { it.copy(settingSummary = text) } },
            placeholder = "时间地点、双方的生活节奏与日常交集",
            minLines = 2,
            maxLines = 5,
            enabled = enabled,
        )
        ForgeTextField(
            label = "角色底色与温度对比",
            value = outline.personaCore,
            onValueChange = { text -> onUpdateOutline { it.copy(personaCore = text) } },
            placeholder = "角色的手艺、生活需求、真实小缺点以及对熟人与生人的分寸差",
            minLines = 3,
            maxLines = 6,
            enabled = enabled,
        )
        ForgeTextField(
            label = "边界防线与软化迹象",
            value = outline.challengeDesign,
            onValueChange = { text -> onUpdateOutline { it.copy(challengeDesign = text) } },
            placeholder = "越界时会如何制止，懂得分寸时又会从哪件小事松口",
            minLines = 2,
            maxLines = 5,
            enabled = enabled,
        )
        ForgeTextField(
            label = "初遇开场设想",
            value = outline.openingHook,
            onValueChange = { text -> onUpdateOutline { it.copy(openingHook = text) } },
            placeholder = "开卷瞬间角色正在做的具体事，以及留给你的自然话头",
            minLines = 2,
            maxLines = 5,
            serif = true,
            enabled = enabled,
        )
    }
}
