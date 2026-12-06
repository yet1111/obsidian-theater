package com.ye.zhijiantheater.ui.screens.reader

import kotlin.math.roundToInt

internal object ReaderProgressLogic {
    fun ordinal(fraction: Float, count: Int): Int {
        if (count <= 0) return -1
        val safe = fraction.takeIf(Float::isFinite)?.coerceIn(0f, 1f) ?: 0f
        return (safe * (count - 1)).roundToInt()
    }

    fun fraction(ordinal: Int, count: Int): Float =
        if (count <= 1) 0f else ordinal.coerceIn(0, count - 1).toFloat() / (count - 1)

    fun visibleOrdinal(rows: List<Int>, firstVisible: Int): Int {
        if (rows.isEmpty()) return -1
        val index = rows.binarySearch(firstVisible)
        return if (index >= 0) index else (-index - 2).coerceAtLeast(0)
    }
}
