package com.ye.zhijiantheater.ui.components

/** 纯 JVM 动作微光动效数学：零 Android/Compose 依赖，确保 120Hz 视口跟随与流式侧光可单测。 */
internal object ProseMotionLogic {
    private const val FocusTopRatio = 0.28f
    private const val FocusBottomRatio = 0.66f
    private const val FalloffSpanRatio = 0.28f

    /**
     * 计算段落与屏幕中央阅读带 `[28%, 66%]` 的贴近度（`0f..1f`）。
     * 段落只要与阅读带重叠即取 `1f`，向上/向下滑离阅读带时平滑衰减至 `0f`。
     */
    fun viewportFocusFactor(itemTopPx: Float, itemBottomPx: Float, viewportHeightPx: Float): Float {
        if (!itemTopPx.isFinite() || !itemBottomPx.isFinite() || !viewportHeightPx.isFinite()) return 0f
        if (viewportHeightPx <= 0f || itemBottomPx <= itemTopPx) return 0f
        if (itemBottomPx <= 0f || itemTopPx >= viewportHeightPx) return 0f
        val bandTop = viewportHeightPx * FocusTopRatio
        val bandBottom = viewportHeightPx * FocusBottomRatio
        val distance = when {
            itemBottomPx < bandTop -> bandTop - itemBottomPx
            itemTopPx > bandBottom -> itemTopPx - bandBottom
            else -> 0f
        }
        val falloff = viewportHeightPx * FalloffSpanRatio
        if (falloff <= 0f) return if (distance <= 0f) 1f else 0f
        val linear = (1f - distance / falloff).coerceIn(0f, 1f)
        // Smoothstep: 进出阅读带两端零折角
        return linear * linear * (3f - 2f * linear)
    }

    /** 旁白左缘细线透明度：无动效取清晰静态基线；开动效后随滚动目光与流式笔锋丝滑提亮。 */
    fun quoteBarAlpha(isBookMode: Boolean, motionEnabled: Boolean, focusFactor: Float, streamBoost: Float): Float {
        if (!motionEnabled) return if (isBookMode) 0.36f else 0.45f
        val f = focusFactor.coerceIn(0f, 1f)
        val s = streamBoost.coerceIn(0f, 1f)
        val base = if (isBookMode) 0.30f + 0.34f * f else 0.38f + 0.40f * f
        val peak = if (isBookMode) 0.80f else 0.92f
        return (base + (peak - base) * s).coerceIn(0f, 1f)
    }

    /** 气泡模式左侧向右消散的渐变底色强度：2K 亮/暖壁纸上也保住干净层次。 */
    fun quoteWashAlpha(motionEnabled: Boolean, focusFactor: Float, streamBoost: Float): Float {
        if (!motionEnabled) return 0.26f
        val f = focusFactor.coerceIn(0f, 1f)
        val s = streamBoost.coerceIn(0f, 1f)
        val base = 0.22f + 0.08f * f
        return (base + (0.34f - base) * s).coerceIn(0f, 1f)
    }

    /** 左线向右侧轻洒的舞台侧光晕透明度（滚动聚焦微亮 + 流式写入显著亮起）。 */
    fun quoteSideGlowAlpha(motionEnabled: Boolean, focusFactor: Float, streamBoost: Float): Float {
        if (!motionEnabled) return 0f
        val f = focusFactor.coerceIn(0f, 1f)
        val s = streamBoost.coerceIn(0f, 1f)
        return (0.20f * f + 0.16f * s).coerceIn(0f, 0.36f)
    }

    /** 一次性「落笔拂光」横向柔光带（progress 0..1 → 左、中、右归一化坐标与透明度）。 */
    fun sweepLightBand(progress: Float): SweepBand {
        val p = progress.coerceIn(0f, 1f)
        if (p <= 0f || p >= 1f) return SweepBand(0f, 0f, 0f, 0f)
        val center = -0.25f + 1.50f * p
        val halfWidth = 0.24f
        // 头尾柔和淡入淡出，避免边缘突然出现或截断
        val envelope = kotlin.math.sin(p * kotlin.math.PI).toFloat().coerceIn(0f, 1f)
        return SweepBand(
            start = (center - halfWidth).coerceIn(0f, 1f),
            center = center.coerceIn(0f, 1f),
            end = (center + halfWidth).coerceIn(0f, 1f),
            alpha = 0.18f * envelope,
        )
    }

    /** 滚动视线沿灯柱游动的柔光珠归一化纵坐标（`0.16f..0.84f`），手势滑动时产生水波般的流光层次。 */
    fun focusBeadPosition(itemTopPx: Float, itemBottomPx: Float, viewportHeightPx: Float): Float {
        if (!itemTopPx.isFinite() || !itemBottomPx.isFinite() || !viewportHeightPx.isFinite()) return 0.45f
        val itemHeight = itemBottomPx - itemTopPx
        if (viewportHeightPx <= 0f || itemHeight <= 0f) return 0.45f
        val gazeY = viewportHeightPx * 0.46f
        val ratio = (gazeY - itemTopPx) / itemHeight
        return ratio.coerceIn(0.16f, 0.84f)
    }
}

internal data class SweepBand(val start: Float, val center: Float, val end: Float, val alpha: Float)
