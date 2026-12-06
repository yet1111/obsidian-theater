package com.ye.zhijiantheater.ui.screens.lorebook

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.model.LoreOverview
import com.ye.zhijiantheater.ui.designsystem.glass.*
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.theaterOpticalGlass

@Composable
internal fun LoreRadarSummaryStrip(
    lore: LoreOverview?,
    customTotal: Int,
    customEnabled: Int,
) {
    val palette = LocalTheaterPalette.current
    val hitCount = lore?.hitCount ?: 0
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .theaterOpticalGlass(
                shape = RoundedCornerShape(18.dp),
                fill = palette.cardFill,
                borderColor = palette.cardBorder,
                topGlint = palette.topGlint,
                glintInset = 14.dp,
            )
            .padding(horizontal = 12.dp, vertical = 11.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LoreStatCell(
                label = "原生条目",
                value = "${lore?.totalCount ?: 0}",
                sub = "本阶生效 ${lore?.inStageCount ?: 0}",
                valueColor = palette.ink,
                modifier = Modifier.weight(1f),
            )
            LoreStatCell(
                label = "本局命中",
                value = "$hitCount",
                sub = "第 ${lore?.turnCount ?: 0} 轮",
                valueColor = if (hitCount > 0) palette.ok else palette.dialogue,
                modifier = Modifier.weight(1f),
            )
            LoreStatCell(
                label = "手机补充",
                value = "$customTotal",
                sub = "已启用 $customEnabled",
                valueColor = if (customEnabled > 0) palette.dialogue else palette.inkSecondary,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun LoreStatCell(
    label: String,
    value: String,
    sub: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
) {
    val palette = LocalTheaterPalette.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(palette.bg.copy(alpha = 0.42f))
            .border(0.6.dp, palette.hairline, RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Text(
            text = label,
            color = palette.muted,
            fontSize = 10.5.sp,
            fontStyle = FontStyle.Normal,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = value,
            color = valueColor,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            fontStyle = FontStyle.Normal,
            maxLines = 1,
        )
        Text(
            text = sub,
            color = palette.inkSecondary.copy(alpha = 0.8f),
            fontSize = 10.5.sp,
            fontStyle = FontStyle.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
