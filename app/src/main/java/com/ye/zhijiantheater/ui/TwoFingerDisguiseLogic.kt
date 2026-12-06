package com.ye.zhijiantheater.ui

import kotlin.math.abs

data class FingerTravel(val dx: Float, val dy: Float)

object TwoFingerDisguiseLogic {
    fun triggers(enabled: Boolean, travel: List<FingerTravel>, spanChange: Float, threshold: Float, elapsedMs: Long): Boolean {
        if (!enabled || travel.size != 2 || elapsedMs !in 0..300 || threshold <= 0f) return false
        return travel.all { it.dy >= threshold && abs(it.dx) <= threshold * 0.45f } &&
            abs(spanChange) <= threshold * 0.35f && abs(travel[0].dy - travel[1].dy) <= threshold * 0.45f
    }
}
