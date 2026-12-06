package com.ye.zhijiantheater.ui.components

import kotlin.math.roundToInt

data class TargetPixelSize(val width: Int, val height: Int)

object DisplayImageQualityLogic {
    private val fallback = TargetPixelSize(1440, 2560)

    // Preserve aspect ratio while allowing 1:1 native 2K (e.g. 1440x3200) sharpness.
    @Suppress("UNUSED_PARAMETER")
    fun backdropDecodeSize(screenWidthPx: Int, screenHeightPx: Int, isCover: Boolean): TargetPixelSize =
        boundedSize(screenWidthPx, screenHeightPx, 1.0, 3200)

    fun lightboxDecodeSize(screenWidthPx: Int, screenHeightPx: Int): TargetPixelSize =
        boundedSize(screenWidthPx, screenHeightPx, 1.5, 3600)

    fun shelfCoverDecodeSize(screenWidthPx: Int): TargetPixelSize {
        val width = (screenWidthPx.takeIf { it > 0 } ?: fallback.width).coerceAtMost(2160)
        return TargetPixelSize(width, (width * 9.0 / 16).roundToInt().coerceAtLeast(1))
    }

    private fun boundedSize(width: Int, height: Int, scale: Double, limit: Int): TargetPixelSize {
        if (width <= 0 || height <= 0) return fallback
        val longest = maxOf(width, height).toDouble()
        val factor = minOf(scale, limit.toDouble() / longest)
        return TargetPixelSize(
            (width * factor).roundToInt().coerceAtLeast(1),
            (height * factor).roundToInt().coerceAtLeast(1),
        )
    }
}
