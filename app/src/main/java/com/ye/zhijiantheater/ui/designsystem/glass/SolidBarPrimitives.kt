package com.ye.zhijiantheater.ui.designsystem.glass

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

@Composable
fun SolidTopBar(
    title: String,
    dot: Color? = null,
    leading: @Composable () -> Unit = {},
    content: @Composable () -> Unit = {},
) {
    val p = LocalTheaterPalette.current
    Column(Modifier.fillMaxWidth().background(p.bar).statusBarsPadding()) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leading()
            Text(
                text = title,
                color = p.ink,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                fontStyle = FontStyle.Normal,
                letterSpacing = 0.5.sp,
            )
            if (dot != null) {
                Box(
                    modifier = Modifier
                        .padding(start = 8.dp)
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(dot)
                        .border(1.dp, p.bar, CircleShape),
                )
            }
            Spacer(Modifier.weight(1f))
            content()
        }
        OpticalBarHairline(p.barBorder, p.topGlint.copy(alpha = p.topGlint.alpha * 0.55f))
    }
}

@Composable
fun SolidSubpageTopBar(title: String, back: () -> Unit) {
    val p = LocalTheaterPalette.current
    SolidTopBar(
        title = title,
        leading = {
            Box(
                modifier = Modifier
                    .pressScale(onClick = back, pressedScale = 0.90f)
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(p.ink.copy(alpha = 0.06f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回", Modifier.size(19.dp), tint = p.ink)
            }
            Spacer(Modifier.width(10.dp))
        },
    )
}

@Composable
fun <T> SolidBottomNavBar(
    items: List<T>,
    selected: T,
    label: (T) -> String,
    icon: (T) -> ImageVector,
    dotColor: (T) -> Color? = { null },
    select: (T) -> Unit,
) {
    val p = LocalTheaterPalette.current
    Column(Modifier.fillMaxWidth().background(p.bar).navigationBarsPadding()) {
        OpticalBarHairline(p.barBorder, p.topGlint.copy(alpha = p.topGlint.alpha * 0.72f))
        SolidBottomNavItems(items, selected, label, icon, dotColor, select)
    }
}

@Composable
fun <T> SolidBottomNavItems(
    items: List<T>,
    selected: T?,
    label: (T) -> String,
    icon: (T) -> ImageVector,
    dotColor: (T) -> Color? = { null },
    select: (T) -> Unit,
) {
    val p = LocalTheaterPalette.current
    Row(Modifier.fillMaxWidth().selectableGroup().padding(horizontal = 8.dp, vertical = 5.dp)) {
        items.forEach { item ->
            val active = item == selected
            val dot = dotColor(item)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .selectable(active, role = Role.Tab, onClick = { select(item) })
                    .padding(vertical = 3.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp, 28.dp)
                        .clip(CircleShape)
                        .background(if (active) p.accentSoft else Color.Transparent, CircleShape)
                        .then(
                            if (active) Modifier.border(0.65.dp, p.cardBorderActive.copy(alpha = 0.45f), CircleShape)
                            else Modifier,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon(item), null, Modifier.size(20.dp), tint = if (active) p.accent else p.inkSecondary)
                    if (dot != null) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 3.dp, end = 8.dp)
                                .size(7.dp)
                                .background(dot, CircleShape)
                                .border(1.2.dp, p.bar, CircleShape),
                        )
                    }
                }
                Spacer(Modifier.height(2.5.dp))
                Text(
                    text = label(item),
                    color = if (active) p.accent else p.inkSecondary,
                    fontSize = 11.5.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    fontStyle = FontStyle.Normal,
                )
            }
        }
    }
}

@Composable
fun <T> SolidSegmentBar(items: List<T>, selected: T, label: (T) -> String, select: (T) -> Unit) {
    val p = LocalTheaterPalette.current
    val outer = RoundedCornerShape(13.dp)
    val itemShape = RoundedCornerShape(10.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectableGroup()
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .clip(outer)
            .background(p.card, outer)
            .border(0.75.dp, p.cardBorder, outer)
            .padding(3.dp),
    ) {
        items.forEach { item ->
            val active = item == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 38.dp)
                    .clip(itemShape)
                    .background(if (active) p.elev else Color.Transparent, itemShape)
                    .then(
                        if (active) Modifier.border(0.65.dp, p.cardBorderActive.copy(alpha = 0.48f), itemShape)
                        else Modifier,
                    )
                    .selectable(active, role = Role.Tab, onClick = { select(item) }),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label(item),
                    color = if (active) p.ink else p.inkSecondary,
                    fontSize = 13.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    fontStyle = FontStyle.Normal,
                )
            }
        }
    }
}

@Composable
private fun OpticalBarHairline(baseColor: Color, glintColor: Color) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .drawWithCache {
                val inset = 24.dp.toPx().coerceAtMost(size.width * 0.2f)
                val sheen = Brush.horizontalGradient(
                    0f to Color.Transparent,
                    0.22f to glintColor,
                    0.78f to glintColor,
                    1f to Color.Transparent,
                    startX = inset,
                    endX = size.width - inset,
                )
                onDrawBehind {
                    drawLine(baseColor, Offset(0f, 0.5.dp.toPx()), Offset(size.width, 0.5.dp.toPx()), 0.7.dp.toPx())
                    if (glintColor.alpha > 0.001f) {
                        drawLine(
                            brush = sheen,
                            start = Offset(inset, 0.5.dp.toPx()),
                            end = Offset(size.width - inset, 0.5.dp.toPx()),
                            strokeWidth = 0.9.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                    }
                }
            },
    )
}
