package com.ye.zhijiantheater.ui.designsystem.glass

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

private val CardShape: Shape = RoundedCornerShape(16.dp)
private val MenuRowShape: Shape = RoundedCornerShape(14.dp)
private val MenuIconShape: Shape = RoundedCornerShape(9.dp)

/** 标准暗黑玻璃 BottomSheet 内容骨架：标题栏 + 内容区（可选滚动）+ 固定底栏。 */
@Composable
fun GlassSheetScaffold(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    scrollable: Boolean = true,
    headerTrailing: (@Composable RowScope.() -> Unit)? = null,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = LocalTheaterPalette.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = if (footer == null) 16.dp else 4.dp)
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlassSheetTitle(title, subtitle = subtitle, modifier = Modifier.weight(1f))
            if (headerTrailing != null) headerTrailing()
        }
        val body = Modifier
            .fillMaxWidth()
            .weight(1f, fill = false)
        if (scrollable) {
            Column(body.verticalScroll(rememberScrollState()), content = content)
        } else {
            Column(body, content = content)
        }
        if (footer != null) {
            Column(modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
                HorizontalDivider(thickness = 0.8.dp, color = p.hairline)
                Spacer(Modifier.height(12.dp))
                footer()
                Spacer(Modifier.height(6.dp))
            }
        }
    }
}

@Composable
fun GlassSheetTitle(title: String, modifier: Modifier = Modifier, subtitle: String? = null) {
    val p = LocalTheaterPalette.current
    Column(modifier = modifier) {
        Text(
            text = title,
            color = p.ink,
            fontSize = 17.5.sp,
            fontWeight = FontWeight.SemiBold,
            fontStyle = FontStyle.Normal,
            letterSpacing = 0.2.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (!subtitle.isNullOrBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                color = p.muted,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                fontStyle = FontStyle.Normal,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 整行可点的开关行（Role.Switch 语义，无灰色水波纹）。 */
@Composable
fun GlassToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalTheaterPalette.current
    val source = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .toggleable(
                value = checked,
                interactionSource = source,
                indication = null,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = p.ink, fontSize = 14.sp, fontStyle = FontStyle.Normal)
            if (subtitle.isNotBlank()) {
                Text(subtitle, color = p.muted, fontSize = 11.5.sp, lineHeight = 16.sp, fontStyle = FontStyle.Normal)
            }
        }
        Spacer(Modifier.width(10.dp))
        Switch(
            checked = checked,
            onCheckedChange = null,
            interactionSource = source,
            colors = SwitchDefaults.colors(
                checkedThumbColor = p.toastInk,
                checkedTrackColor = p.ok,
                checkedBorderColor = Color.Transparent,
                uncheckedTrackColor = p.ink.copy(alpha = if (p.isDark) 0.18f else 0.14f),
                uncheckedBorderColor = Color.Transparent,
                uncheckedThumbColor = if (p.isDark) p.ink else p.card,
            ),
        )
    }
}

@Composable
fun GlassInfoCard(title: String, body: String, modifier: Modifier = Modifier) {
    val p = LocalTheaterPalette.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(p.card, CardShape)
            .padding(15.dp),
    ) {
        Text(title, color = p.muted, fontSize = 12.sp, fontWeight = FontWeight.Medium, fontStyle = FontStyle.Normal)
        Spacer(Modifier.height(5.dp))
        Text(body, color = p.ink, fontSize = 14.sp, lineHeight = 21.sp, fontStyle = FontStyle.Normal)
    }
}

@Composable
fun GlassToolCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalTheaterPalette.current
    Column(
        modifier = modifier
            .pressScale(onClick = onClick, pressedScale = 0.97f)
            .glassCardSurface(shape = CardShape, active = active)
            .padding(14.dp),
    ) {
        Icon(icon, contentDescription = null, tint = if (active) p.dialogue else p.accent, modifier = Modifier.size(20.dp))
        Spacer(Modifier.height(8.dp))
        Text(
            text = title,
            color = p.ink,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            fontStyle = FontStyle.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        Text(subtitle, color = p.muted, fontSize = 11.5.sp, fontStyle = FontStyle.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun GlassActionMenuRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color? = null,
) {
    val p = LocalTheaterPalette.current
    val iconTint = tint ?: p.dialogue
    Row(
        modifier = modifier
            .fillMaxWidth()
            .pressScale(onClick = onClick, pressedScale = 0.98f, pressedAlpha = 0.82f)
            .clip(MenuRowShape)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier
                .size(30.dp)
                .background(iconTint.copy(alpha = 0.10f), MenuIconShape)
                .padding(5.dp),
        )
        Spacer(Modifier.width(12.dp))
        Text(label, color = tint ?: p.ink, fontSize = 14.5.sp, fontWeight = FontWeight.Medium, fontStyle = FontStyle.Normal)
    }
}
