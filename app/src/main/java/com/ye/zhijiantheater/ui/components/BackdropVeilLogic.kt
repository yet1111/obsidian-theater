package com.ye.zhijiantheater.ui.components

internal data class BackdropVeilStops(val top: Float, val body: Float, val bottom: Float)

internal object BackdropVeilLogic {
    const val MIN_OPACITY = 0.10f
    const val MAX_OPACITY = 0.85f
    const val DEFAULT_OPACITY = 0.42f
    private const val BRIGHT_LUMINANCE_START = 0.34f

    fun clampOpacity(opacity: Float): Float =
        if (opacity.isFinite()) opacity.coerceIn(MIN_OPACITY, MAX_OPACITY) else DEFAULT_OPACITY

    fun computeStops(opacity: Float, nightDim: Boolean): BackdropVeilStops =
        computeAdaptiveStops(opacity, nightDim, backdropLuminance = 0f)

    /**
     * 按底图感知亮度自适应抬升遮罩下限：
     * 暗图（luminance <= 0.34）保持原本通透曲线；
     * 亮图（如雪景/白裙/晴空）平滑抬升正文与顶底遮罩，防止文字对比度跌破 4.5:1。
     */
    fun computeAdaptiveStops(
        opacity: Float,
        nightDim: Boolean,
        backdropLuminance: Float,
    ): BackdropVeilStops {
        val clarity = if (opacity.isFinite()) opacity.coerceIn(0.08f, 0.88f) else DEFAULT_OPACITY
        val lum = if (backdropLuminance.isFinite()) backdropLuminance.coerceIn(0f, 1f) else 0f
        val brightBoost = ((lum - BRIGHT_LUMINANCE_START) / (1f - BRIGHT_LUMINANCE_START))
            .coerceIn(0f, 1f)
        val nightTop = if (nightDim) 0.07f else 0f
        val nightBody = if (nightDim) 0.07f else 0f
        val nightBottom = if (nightDim) 0.05f else 0f
        val topCap = if (brightBoost > 0f) 0.72f else 0.52f
        val bodyCap = if (brightBoost > 0f) 0.86f else 0.78f
        val bottomCap = if (brightBoost > 0f) 0.90f else 0.86f
        val top = (0.42f - clarity * 0.28f + nightTop + brightBoost * 0.22f).coerceIn(0.14f, topCap)
        val rawBody = (0.76f - clarity * 0.50f + nightBody + brightBoost * 0.34f).coerceIn(0.26f, bodyCap)
        val body = maxOf(rawBody, top + 0.08f).coerceAtMost(bodyCap)
        val rawBottom = (0.83f - clarity * 0.38f + nightBottom + brightBoost * 0.16f).coerceIn(0.42f, bottomCap)
        val bottom = maxOf(rawBottom, body + 0.08f).coerceAtMost(bottomCap)
        return BackdropVeilStops(top = top, body = body, bottom = bottom)
    }

    /** 书页模式有底图时的暖墨纸面底托透明度，保证极端亮图下正文仍 >= 6.5:1。 */
    fun bookPaperAlpha(opacity: Float, nightDim: Boolean, backdropLuminance: Float): Float {
        val clarity = clampOpacity(opacity)
        val lum = if (backdropLuminance.isFinite()) backdropLuminance.coerceIn(0f, 1f) else 0f
        val brightBoost = ((lum - BRIGHT_LUMINANCE_START) / (1f - BRIGHT_LUMINANCE_START))
            .coerceIn(0f, 1f)
        val base = 0.62f - (clarity - DEFAULT_OPACITY) * 0.14f + (if (nightDim) 0.06f else 0f)
        return (base + brightBoost * 0.16f).coerceIn(0.56f, 0.80f)
    }
}
