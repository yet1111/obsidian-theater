package com.ye.zhijiantheater.ui.designsystem.glass

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.ui.components.rememberProseMotionEnabled
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.TheaterMotion

/** 悬浮液态玻璃底栏占用的底部安全留白，各首页滚动列表叠加此值避免末项被遮挡。 */
val LocalFloatingBottomBarInset = compositionLocalOf { 0.dp }

/** 悬浮液态玻璃二级顶栏占用的顶部安全留白（含状态栏高度），二级子页滚动列表叠加此值即可透出背后滚动内容。 */
val LocalFloatingTopBarInset = compositionLocalOf { 0.dp }

/**
 * 悬浮式 iOS 26 风格 Liquid Glass 胶囊底栏：
 * 轻悬于全屏滚动内容之上，仅浮层应用实时硬件毛玻璃；选中项以克制无框微光药丸与主题强调色标识。
 */
@Composable
fun <T> FloatingLiquidTabBar(
    items: List<T>,
    selected: T,
    label: (T) -> String,
    icon: (T) -> ImageVector,
    modifier: Modifier = Modifier,
    dotColor: (T) -> Color? = { null },
    select: (T) -> Unit,
) {
    val p = LocalTheaterPalette.current
    val motionEnabled = rememberProseMotionEnabled()
    val horizontalPad = if (items.size <= 3) 34.dp else 18.dp
    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = horizontalPad, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .liquidGlassSurface(
                    shape = CircleShape,
                    variant = LiquidGlassVariant.REGULAR,
                    borderWidth = 0.5.dp,
                )
                .selectableGroup()
                .padding(horizontal = 6.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            items.forEach { item ->
                val active = item == selected
                val dot = dotColor(item)
                val pillFill by animateColorAsState(
                    targetValue = if (active) p.accentSoft else Color.Transparent,
                    animationSpec = if (motionEnabled) TheaterMotion.chromeSpring() else tween(0),
                    label = "tabPillFill",
                )
                val tint by animateColorAsState(
                    targetValue = if (active) p.accent else p.muted,
                    animationSpec = if (motionEnabled) tween(160) else tween(0),
                    label = "tabTint",
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 52.dp)
                        .clip(CircleShape)
                        .background(pillFill, CircleShape)
                        .selectable(
                            selected = active,
                            role = Role.Tab,
                            onClick = { select(item) },
                        )
                        .padding(vertical = 5.dp, horizontal = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(icon(item), contentDescription = null, modifier = Modifier.size(21.dp), tint = tint)
                        if (dot != null) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .size(7.dp)
                                    .background(dot, CircleShape)
                                    .border(1.dp, p.bar, CircleShape),
                            )
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = label(item),
                        color = tint,
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        fontStyle = FontStyle.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * 悬浮可折叠 iOS Large Title 顶栏：
 * 列表在顶时透明呈现让大标题呼吸；滚动后平滑过渡为 Liquid Glass 材质与 17sp 紧凑标题。
 */
@Composable
fun FloatingCollapsibleTopBar(
    title: String,
    collapsed: Boolean,
    modifier: Modifier = Modifier,
    dot: Color? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val p = LocalTheaterPalette.current
    val motionEnabled = rememberProseMotionEnabled()
    val chromeAlpha by animateFloatAsState(
        targetValue = if (collapsed) 1f else 0f,
        animationSpec = if (motionEnabled) tween(180) else tween(0),
        label = "topBarChromeAlpha",
    )
    Box(modifier = modifier.fillMaxWidth()) {
        if (chromeAlpha > 0.01f) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .graphicsLayer { alpha = chromeAlpha }
                    .liquidGlassSurface(
                        shape = androidx.compose.ui.graphics.RectangleShape,
                        variant = LiquidGlassVariant.REGULAR,
                        edgeFade = LiquidGlassEdgeFade.TOP_TO_BOTTOM,
                        borderWidth = 0.dp,
                    ),
            )
            HorizontalDivider(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .graphicsLayer { alpha = chromeAlpha * 0.7f },
                thickness = 0.5.dp,
                color = p.hairline,
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .heightIn(min = 56.dp)
                .padding(start = 18.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AnimatedVisibility(
                visible = collapsed,
                enter = fadeIn(tween(if (motionEnabled) 160 else 0)),
                exit = fadeOut(tween(if (motionEnabled) 120 else 0)),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = title,
                        color = p.ink,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontStyle = FontStyle.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (dot != null) {
                        Box(
                            modifier = Modifier
                                .padding(start = 7.dp)
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(dot),
                        )
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            actions()
        }
    }
}

/** 将多个无框工具符号聚合成一枚精致毛玻璃胶囊（遵守 Apple HIG `toolbars.md › Actions`）。 */
@Composable
fun FloatingGlassToolCapsule(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = modifier
            .liquidGlassSurface(
                shape = CircleShape,
                variant = LiquidGlassVariant.REGULAR,
                glintInset = 14.dp,
                borderWidth = 0.6.dp,
            )
            .padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/**
 * 悬浮式 iOS 二级子页导航栏：
 * 内容从下方全屏滚过，顶栏以实时硬件液态玻璃承载返回键（48dp 热区）与 17sp 紧凑标题。
 */
@Composable
fun FloatingLiquidSubpageTopBar(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val p = LocalTheaterPalette.current
    Box(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .liquidGlassSurface(
                    shape = androidx.compose.ui.graphics.RectangleShape,
                    variant = LiquidGlassVariant.REGULAR,
                    edgeFade = LiquidGlassEdgeFade.TOP_TO_BOTTOM,
                    borderWidth = 0.dp,
                ),
        )
        HorizontalDivider(
            modifier = Modifier.align(Alignment.BottomCenter),
            thickness = 0.5.dp,
            color = p.hairline.copy(alpha = 0.7f),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .heightIn(min = 56.dp)
                .padding(start = 6.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AccessibleGlassIconButton(
                icon = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "返回",
                onClick = onBack,
                showCircleBackdrop = false,
                iconSize = 21.dp,
                visualSize = 36.dp,
            )
            Text(
                text = title,
                color = p.ink,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                fontStyle = FontStyle.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp),
            )
            actions()
        }
    }
}

/**
 * iOS 风格分组分段切换器（内容层标准材质轨道 + 弹簧选中药丸，克制无多余白框）。
 */
@Composable
fun <T> LiquidSegmentedControl(
    items: List<T>,
    selected: T,
    label: (T) -> String,
    modifier: Modifier = Modifier,
    select: (T) -> Unit,
) {
    val p = LocalTheaterPalette.current
    val motionEnabled = rememberProseMotionEnabled()
    val trackShape = RoundedCornerShape(12.dp)
    val thumbShape = RoundedCornerShape(9.dp)
    val trackBg = p.ink.copy(alpha = if (p.isDark) 0.14f else 0.08f)
    val thumbBg = if (p.isDark) p.elev else p.card
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(trackShape)
            .background(trackBg, trackShape)
            .selectableGroup()
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEach { item ->
            val active = item == selected
            val fill by animateColorAsState(
                targetValue = if (active) thumbBg else Color.Transparent,
                animationSpec = if (motionEnabled) TheaterMotion.chromeSpring() else tween(0),
                label = "segFill",
            )
            val textColor by animateColorAsState(
                targetValue = if (active) p.ink else p.inkSecondary,
                animationSpec = if (motionEnabled) tween(140) else tween(0),
                label = "segText",
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(36.dp)
                    .clip(thumbShape)
                    .background(fill, thumbShape)
                    .selectable(
                        selected = active,
                        role = Role.Tab,
                        onClick = { select(item) },
                    )
                    .padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label(item),
                    color = textColor,
                    fontSize = if (items.size >= 5) 12.5.sp else 13.5.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    fontStyle = FontStyle.Normal,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
