package com.ye.zhijiantheater.ui.designsystem.glass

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

private val EmptyCardShape: Shape = RoundedCornerShape(20.dp)
private val TrailingActionShape: Shape = RoundedCornerShape(8.dp)

/** 区块小标题行：琥珀微点 + 克制排印标题，右侧可选琥珀文字动作或计数徽章。 */
@Composable
fun GlassSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailingText: String? = null,
    onTrailingClick: (() -> Unit)? = null,
) {
    val p = LocalTheaterPalette.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = p.muted,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                fontStyle = FontStyle.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = p.muted.copy(alpha = 0.80f),
                    fontSize = 11.5.sp,
                    fontStyle = FontStyle.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!trailingText.isNullOrBlank()) {
            Spacer(Modifier.width(8.dp))
            if (onTrailingClick != null) {
                Text(
                    text = trailingText,
                    color = p.accent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    fontStyle = FontStyle.Normal,
                    maxLines = 1,
                    modifier = Modifier
                        .pressScale(onClick = onTrailingClick)
                        .clip(TrailingActionShape)
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                )
            } else {
                Text(
                    text = trailingText,
                    color = p.muted,
                    fontSize = 12.sp,
                    fontStyle = FontStyle.Normal,
                    maxLines = 1,
                )
            }
        }
    }
}

/** 暗黑光学玻璃空状态卡：居中留白 + 柔光圆底图标 + 标题/正文 + 可选琥珀动作。 */
@Composable
fun GlassEmptyState(
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val p = LocalTheaterPalette.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .glassCardSurface(shape = EmptyCardShape, glintInset = 22.dp)
            .padding(horizontal = 24.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .background(p.accentSoft, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = p.accent, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.height(14.dp))
        }
        Text(
            text = title,
            color = p.ink,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            fontStyle = FontStyle.Normal,
            textAlign = TextAlign.Center,
        )
        if (body.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = body,
                color = p.inkSecondary,
                fontSize = 12.5.sp,
                lineHeight = 19.sp,
                fontStyle = FontStyle.Normal,
                textAlign = TextAlign.Center,
            )
        }
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(16.dp))
            GlassPill(label = actionLabel, onClick = onAction, tone = GlassPillTone.Accent)
        }
    }
}
