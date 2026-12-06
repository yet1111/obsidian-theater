package com.ye.zhijiantheater.ui.components.composer

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.ui.designsystem.glass.GlassIconCircleButton
import com.ye.zhijiantheater.ui.designsystem.glass.LiquidGlassVariant
import com.ye.zhijiantheater.ui.designsystem.glass.liquidGlassSurface
import com.ye.zhijiantheater.ui.designsystem.glass.pressScale
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

@Composable
internal fun DirectorGlassPanel(state: ComposerDockState, actions: List<DockAction>, onAction: (ComposerAction) -> Unit) {
    val palette = LocalTheaterPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlassSurface(
                shape = RoundedCornerShape(22.dp),
                variant = LiquidGlassVariant.REGULAR,
                borderWidth = 0.5.dp,
            )
            .padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ModelPill(
                label = state.activeModelLabel,
                onClick = { onAction(ComposerAction.OpenModels) },
                modifier = Modifier.weight(1f, fill = false),
            )
            Row(
                modifier = Modifier.padding(start = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("导演台", color = palette.muted, fontSize = 11.sp, fontStyle = FontStyle.Normal)
                GlassIconCircleButton(
                    icon = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "收起导演面板",
                    onClick = { onAction(ComposerAction.ToggleDock) },
                    size = 28.dp,
                )
            }
        }
        HorizontalDivider(
            modifier = Modifier.padding(top = 10.dp, bottom = 6.dp),
            thickness = 0.6.dp,
            color = palette.hairline,
        )
        actions.chunked(4).forEachIndexed { index, row ->
            if (index > 0) Spacer(Modifier.height(2.dp))
            Row(modifier = Modifier.fillMaxWidth()) {
                row.forEach { action ->
                    DockTile(action = action, modifier = Modifier.weight(1f))
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun ModelPill(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val palette = LocalTheaterPalette.current
    Row(
        modifier = modifier
            .pressScale(onClick, pressedScale = 0.96f)
            .height(32.dp)
            .clip(RoundedCornerShape(50))
            .background(palette.ink.copy(alpha = 0.08f))
            .padding(start = 10.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .size(12.dp)
                    .background(palette.ok.copy(alpha = 0.18f), CircleShape)
            )
            Box(
                Modifier
                    .size(6.dp)
                    .background(palette.ok, CircleShape)
            )
        }
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            color = palette.ink,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            fontStyle = FontStyle.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Spacer(Modifier.width(2.dp))
        Icon(
            imageVector = Icons.Rounded.KeyboardArrowDown,
            contentDescription = "切换模型",
            tint = palette.dialogue.copy(alpha = 0.85f),
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
private fun DockTile(
    action: DockAction,
    modifier: Modifier = Modifier,
) {
    val palette = LocalTheaterPalette.current
    val badgeCount = action.badgeCount
    val seat by animateColorAsState(
        targetValue = if (badgeCount > 0) palette.accent.copy(alpha = 0.14f) else palette.ink.copy(alpha = 0.07f),
        animationSpec = tween(140),
        label = "tileSeat",
    )
    Column(
        modifier = modifier
            .pressScale(onClick = action.onClick, pressedScale = 0.92f, pressedAlpha = 0.85f)
            .clip(RoundedCornerShape(14.dp))
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(contentAlignment = Alignment.TopEnd) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(seat),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = action.icon,
                    contentDescription = null,
                    tint = palette.ink,
                    modifier = Modifier.size(21.dp),
                )
            }
            if (badgeCount > 0) {
                Box(
                    modifier = Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(palette.accent),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = badgeCount.coerceAtMost(9).toString(),
                        color = palette.inkOnAccent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        fontStyle = FontStyle.Normal,
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = action.label,
            color = palette.ink.copy(alpha = 0.90f),
            fontSize = 11.5.sp,
            fontStyle = FontStyle.Normal,
            lineHeight = 14.sp,
            letterSpacing = 0.2.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
