package com.ye.zhijiantheater.ui.designsystem.glass

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import com.ye.zhijiantheater.ui.theme.TheaterFonts
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

private val HeroShape: Shape = RoundedCornerShape(22.dp)
private val GroupShape: Shape = RoundedCornerShape(18.dp)
private val IconTileShape: Shape = RoundedCornerShape(11.dp)
private val RowInset = 14.dp
private val IconTileSize = 36.dp
private val IconTextGap = 12.dp

/** 抽屉置顶锚点大卡：暖琥珀高亮玻璃 + 圆形图标徽章 + 衬线主标题 + 右侧导引箭头。 */
@Composable
fun GlassHeroCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badge: String? = null,
) {
    val p = LocalTheaterPalette.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .pressScale(onClick = onClick, pressedScale = 0.975f)
            .background(p.card, HeroShape)
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .background(p.accentSoft, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = p.accent, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            if (badge != null) {
                Text(
                    text = badge,
                    color = p.muted,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    fontStyle = FontStyle.Normal,
                )
                Spacer(Modifier.height(3.dp))
            }
            Text(
                text = title,
                color = p.ink,
                fontSize = 17.sp,
                fontFamily = TheaterFonts.serif,
                fontWeight = FontWeight.SemiBold,
                fontStyle = FontStyle.Normal,
                letterSpacing = 0.3.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = subtitle,
                color = p.muted,
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
                fontStyle = FontStyle.Normal,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = p.muted.copy(alpha = 0.65f),
            modifier = Modifier.size(18.dp),
        )
    }
}

/** 统一玻璃分组容器：内部用 [GlassMenuRow] + [GlassRowDivider] 收纳同类入口。 */
@Composable
fun GlassMenuGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalTheaterPalette.current
    Column(modifier = modifier.fillMaxWidth().background(p.card, GroupShape), content = content)
}

/** 分组内的入口行：图标底托 + 标题 + 一行说明，右侧为状态胶囊和/或导引箭头。 */
@Composable
fun GlassMenuRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    badge: String? = null,
    chevron: Boolean = true,
) {
    val p = LocalTheaterPalette.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .pressScale(onClick = onClick, pressedScale = 0.98f, pressedAlpha = 0.8f)
            .padding(horizontal = RowInset, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlassIconTile(icon, active = active)
        Spacer(Modifier.width(IconTextGap))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = p.ink,
                fontSize = 15.sp,
                fontWeight = FontWeight.Normal,
                fontStyle = FontStyle.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    color = p.muted,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    fontStyle = FontStyle.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!badge.isNullOrBlank()) {
            Spacer(Modifier.width(10.dp))
            Text(
                text = badge,
                color = if (active) p.ink else p.muted,
                fontSize = 13.5.sp,
                fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                fontStyle = FontStyle.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (chevron) {
            Spacer(Modifier.width(4.dp))
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = p.muted.copy(alpha = 0.55f),
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/** 行首图标底托：柔和主题色圆角方块，激活态转为暖亮对白色。 */
@Composable
fun GlassIconTile(icon: ImageVector, modifier: Modifier = Modifier, active: Boolean = false) {
    val p = LocalTheaterPalette.current
    val tint = if (active) p.ink else p.inkSecondary
    Box(
        modifier = modifier
            .size(IconTileSize)
            .background(p.ink.copy(alpha = if (active) 0.10f else 0.06f), IconTileShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(19.dp))
    }
}

/** 分组内细发丝分割线，默认与行内文字左缘对齐。 */
@Composable
fun GlassRowDivider(
    modifier: Modifier = Modifier,
    startInset: Dp = RowInset + IconTileSize + IconTextGap,
    endInset: Dp = RowInset,
) {
    HorizontalDivider(
        modifier = modifier.padding(start = startInset, end = endInset),
        thickness = 0.6.dp,
        color = LocalTheaterPalette.current.hairline,
    )
}
