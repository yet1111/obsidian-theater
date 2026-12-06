package com.ye.zhijiantheater.ui.screens.reader

import kotlin.math.abs
import kotlin.math.min

/**
 * 微信同款 120fps 对称键盘升降、零抢滚跳帧与零上漂几何引擎。
 *
 * 核心不变量：
 * 1. 底部输入坞全程通过 Placement 期 `Modifier.offset` 1:1 贴合键盘顶沿，停稳不切 `padding`，零重排抖动；
 * 2. 升起期间锁定 `settledImePx = 0`，正文由 GPU 层按 `-max(0, imeLiftPx - effectiveGapPx)` 平移，触底才推、短屏不动；
 * 3. 停稳瞬间由 `pendingCommitLiftPx` 锁住视觉坐标，待底垫布局生效后用同步 `dispatchRawDelta` 落账并同帧清零，流式跟随全程让路；
 * 4. 收起首帧同步执行反向回退（`retractRequestPx`），折算 `effectiveGapAfterRetractPx` 复用同一连续曲线滑落，反复开合累计漂移恒为 0。
 */
internal object ReaderImeLiftLogic {
    fun netImeLiftPx(imeBottomPx: Int, navBottomPx: Int): Int =
        (imeBottomPx - navBottomPx).coerceAtLeast(0)

    fun isImeAnimating(imeBottomPx: Int, imeTargetBottomPx: Int): Boolean =
        imeBottomPx != imeTargetBottomPx

    fun nextSettledImePx(
        currentSettledPx: Int,
        imeLiftPx: Int,
        imeTargetLiftPx: Int,
        animating: Boolean,
    ): Int = when {
        !animating -> imeLiftPx
        imeTargetLiftPx < currentSettledPx -> imeTargetLiftPx.coerceAtLeast(0)
        else -> currentSettledPx
    }

    /** 底部悬浮输入坞在 Placement 阶段的纵向像素偏移（向上为负，全程紧贴键盘）。 */
    fun dockOffsetYPx(imeLiftPx: Int, maxLiftPx: Int = Int.MAX_VALUE): Int =
        -imeLiftPx.coerceAtLeast(0).coerceAtMost(maxLiftPx.coerceAtLeast(0))

    /** 键盘高于 `settledImePx` 时需要推起正文的精确像素量。 */
    fun contentLiftAmountPx(
        imeLiftPx: Int,
        settledImePx: Int,
        effectiveGapPx: Float,
    ): Float {
        val extraLift = (imeLiftPx - settledImePx).coerceAtLeast(0).toFloat()
        if (extraLift <= 0f) return 0f
        return (extraLift - effectiveGapPx.coerceAtLeast(0f)).coerceAtLeast(0f)
    }

    /**
     * 键盘收起时需同步反向回滚的像素量：
     * - 历史阅读态（`Detached`）：完整回退键盘抬升量，彻底根治「收起再弹开文字逐轮上移」；
     * - 贴底跟随态（`Attached`）：扣除刚追加在底部的未显露新气泡余量 `attachedOverflowPx`，使发送后新回合恰好贴底。
     */
    fun retractRequestPx(
        previousSettledPx: Int,
        nextSettledPx: Int,
        followMode: FollowMode,
        attachedOverflowPx: Float = 0f,
    ): Float {
        val removed = (previousSettledPx - nextSettledPx).coerceAtLeast(0).toFloat()
        if (removed <= 0.5f) return 0f
        return if (followMode == FollowMode.Attached) {
            (removed - attachedOverflowPx.coerceAtLeast(0f)).coerceAtLeast(0f)
        } else {
            removed
        }
    }

    /** 收起完成同步回滚 `actualRetractedPx` 后，折算等效底部留白以无缝衔接滑落曲线。 */
    fun effectiveGapAfterRetractPx(removedSettledPx: Int, actualRetractedPx: Float): Float =
        (removedSettledPx.toFloat() - actualRetractedPx.coerceAtLeast(0f)).coerceAtLeast(0f)

    /** 输入辅助栏或 `+` 面板展开/收起时的正负对称滚动补偿量。 */
    fun dockHeightScrollDeltaPx(
        previousDockPx: Int,
        currentDockPx: Int,
        gapBelowContentPx: Float,
        overlayOpen: Boolean,
        dragging: Boolean,
        shouldFollowUpward: Boolean,
    ): Float {
        if (overlayOpen || dragging || previousDockPx <= 0 || currentDockPx <= 0) return 0f
        val rawDelta = (currentDockPx - previousDockPx).toFloat()
        if (rawDelta == 0f) return 0f
        return if (rawDelta > 0f) {
            if (!shouldFollowUpward) 0f
            else (rawDelta - gapBelowContentPx.coerceAtLeast(0f)).coerceAtLeast(0f)
        } else {
            rawDelta
        }
    }

    /** 键盘升降动画或停稳交接挂起期间暂停流式 `followFrame`，杜绝思考态抢滚跳帧。 */
    fun shouldPauseStreamingFollow(
        imeAnimating: Boolean,
        pendingCommitLiftPx: Float,
        pendingDockScrollPx: Float,
    ): Boolean = imeAnimating || pendingCommitLiftPx > 0.5f || abs(pendingDockScrollPx) > 0.5f

    /** 正文列表在 Draw 阶段的纯 GPU 纵向偏移（向上为负），覆盖升起、半途折返、停稳交接与收起滑落。 */
    fun contentTranslationYPx(
        imeLiftPx: Int,
        settledImePx: Int,
        effectiveGapPx: Float,
        pendingCommitLiftPx: Float,
        preRetractAvailablePx: Float,
        overlayOpen: Boolean,
        dragging: Boolean,
    ): Float {
        if (overlayOpen || dragging) return 0f
        val extraAboveSettled = if (imeLiftPx > settledImePx) {
            contentLiftAmountPx(imeLiftPx, settledImePx, effectiveGapPx)
        } else {
            0f
        }
        if (pendingCommitLiftPx > 0.5f) {
            return -(pendingCommitLiftPx + extraAboveSettled)
        }
        if (settledImePx > 0 && imeLiftPx < settledImePx) {
            val dropStep = (settledImePx - imeLiftPx).toFloat()
            return min(preRetractAvailablePx.coerceAtLeast(0f), dropStep)
        }
        return -extraAboveSettled
    }
}
