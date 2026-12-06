package com.ye.zhijiantheater.ui.screens.reader

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal object ReaderEdgeFadeLogic {
    data class TopEdge(val clear: Dp, val fadeBand: Dp, val listPadding: Dp)

    fun topEdge(topVisible: Boolean, statusBarTop: Dp, measuredTop: Dp): TopEdge {
        if (!topVisible) return TopEdge(statusBarTop, 12.dp, statusBarTop + 14.dp)
        val clear = (measuredTop - 6.dp).coerceAtLeast(statusBarTop)
        return TopEdge(clear, 18.dp, clear + 18.dp)
    }

    // The gradient clamps beyond these stops. Their alphas are 0, 1, 1, 0 respectively.
    data class Stops(
        val topFadeStart: Float,
        val topFadeEnd: Float,
        val bottomFadeStart: Float,
        val bottomFadeEnd: Float,
    )

    fun stops(
        viewportHeightPx: Float,
        topClearPx: Float,
        topFadeBandPx: Float,
        bottomClearPx: Float,
        bottomFadeBandPx: Float,
    ): Stops? {
        if (viewportHeightPx <= 0f) return null
        val topStart = topClearPx / viewportHeightPx
        val topEnd = (topClearPx + topFadeBandPx) / viewportHeightPx
        val bottomEdge = viewportHeightPx - bottomClearPx
        val bottomStart = (bottomEdge - bottomFadeBandPx) / viewportHeightPx
        val bottomEnd = bottomEdge / viewportHeightPx
        val valid = 0f <= topStart && topStart < topEnd &&
            topEnd < bottomStart && bottomStart < bottomEnd && bottomEnd <= 1f
        return if (valid) Stops(topStart, topEnd, bottomStart, bottomEnd) else null
    }
}

/**
 * 零离屏 FBO 的轻量顶缘护栏渐隐：
 * 避免全屏 `CompositingStrategy.Offscreen` 每帧占用 18MB+ 离屏纹理；
 * 仅在顶部状态栏/顶栏窄带绘制硬件渐变（底栏由独立底槽渐变与后续 Haze 滚边承接），
 * 且在 `drawWithCache` 中缓存 `Brush`，重组不重复分配。
 */
internal fun Modifier.readerViewportEdgeFade(
    topEdge: ReaderEdgeFadeLogic.TopEdge,
    edgeColor: Color,
    hasBg: Boolean,
    clippedTopOffset: Dp = 0.dp,
): Modifier = if (hasBg) {
    this
} else {
    drawWithCache {
        val visibleClear = (topEdge.clear - clippedTopOffset).coerceAtLeast(0.dp)
        val totalHeightPx = (visibleClear + topEdge.fadeBand).toPx().coerceIn(0f, size.height)
        val clearRatio = if (totalHeightPx > 0f) (visibleClear.toPx() / totalHeightPx).coerceIn(0f, 1f) else 0f
        val brush = if (totalHeightPx > 0f) {
            Brush.verticalGradient(
                0f to edgeColor.copy(alpha = 0.94f),
                clearRatio to edgeColor.copy(alpha = 0.78f),
                1f to Color.Transparent,
                startY = 0f,
                endY = totalHeightPx,
            )
        } else null
        onDrawWithContent {
            drawContent()
            if (brush != null) {
                drawRect(brush = brush, topLeft = Offset.Zero, size = Size(size.width, totalHeightPx))
            }
        }
    }
}
