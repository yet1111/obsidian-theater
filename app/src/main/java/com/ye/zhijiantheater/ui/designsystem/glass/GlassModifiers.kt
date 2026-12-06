package com.ye.zhijiantheater.ui.designsystem.glass

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.rememberTheaterPressScale
import com.ye.zhijiantheater.ui.theme.theaterOpticalGlass

/**
 * 指尖剧场统一按压反馈：弹簧缩放 + 微降不透明度，无灰色水波纹。
 *
 * - 缩放与透明度均在 draw 阶段（graphicsLayer lambda）读取动画值，按压过程不触发重组；
 * - 透明度由缩放进度线性推导，只跑一条弹簧动画；
 * - 长按触感沿用 combinedClickable 内建的克制 LongPress 反馈，不重复震动。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.pressScale(
    onClick: () -> Unit,
    enabled: Boolean = true,
    pressedScale: Float = 0.96f,
    pressedAlpha: Float = 0.88f,
    role: Role = Role.Button,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
): Modifier {
    val source = remember { MutableInteractionSource() }
    val scaleState = rememberTheaterPressScale(source, pressedScale)
    val span = 1f - pressedScale
    val alphaDrop = 1f - pressedAlpha
    return this
        .graphicsLayer {
            val s = scaleState.value
            scaleX = s
            scaleY = s
            if (span > 0.0001f && alphaDrop > 0f) {
                val progress = ((1f - s) / span).coerceIn(0f, 1f)
                alpha = 1f - progress * alphaDrop
            }
        }
        .combinedClickable(
            interactionSource = source,
            indication = null,
            enabled = enabled,
            role = role,
            onLongClickLabel = onLongClickLabel,
            onLongClick = onLongClick,
            onClick = onClick,
        )
}

/**
 * 标准光学玻璃卡片面：暖黑半透明底 + 极细暖白描边 + 顶边克制高光。
 * `active` 时切换为暖琥珀通透底与暖金描边。
 */
@Composable
fun Modifier.glassCardSurface(
    shape: Shape = RoundedCornerShape(16.dp),
    active: Boolean = false,
    glintInset: Dp = 14.dp,
    borderWidth: Dp = 0.dp,
): Modifier {
    val palette = LocalTheaterPalette.current
    return if (active) {
        theaterOpticalGlass(
            shape = shape,
            fill = palette.cardFillActive,
            borderColor = palette.cardBorderActive,
            topGlint = Color.Transparent,
            glintInset = glintInset,
            borderWidth = if (borderWidth > 0.dp) borderWidth else 0.8.dp,
        )
    } else {
        theaterOpticalGlass(
            shape = shape,
            fill = palette.cardFill,
            borderColor = palette.cardBorder,
            topGlint = Color.Transparent,
            glintInset = glintInset,
            borderWidth = borderWidth,
        )
    }
}

/**
 * 悬浮面板极简表面：纯面或半透明磨砂，无多余泛雾高光。
 */
@Composable
fun Modifier.glassPanelSurface(
    shape: Shape = RoundedCornerShape(20.dp),
    fill: Color? = null,
    borderColor: Color? = null,
    topGlint: Color? = null,
    glintInset: Dp = 18.dp,
    borderWidth: Dp = 0.dp,
): Modifier {
    val palette = LocalTheaterPalette.current
    return theaterOpticalGlass(
        shape = shape,
        fill = fill ?: palette.surfaceGlass,
        borderColor = borderColor ?: palette.hairline,
        topGlint = topGlint ?: Color.Transparent,
        glintInset = glintInset,
        borderWidth = borderWidth,
    )
}
