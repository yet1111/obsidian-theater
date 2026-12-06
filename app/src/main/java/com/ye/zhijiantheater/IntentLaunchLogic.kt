package com.ye.zhijiantheater

internal object IntentLaunchLogic {
    private const val LAUNCHED_FROM_HISTORY = 0x00100000

    fun shouldConsume(hasSavedState: Boolean, flags: Int): Boolean =
        !hasSavedState && flags and LAUNCHED_FROM_HISTORY == 0

    fun <T> bestRefreshMode(
        modes: List<T>,
        width: Int,
        height: Int,
        dimensions: (T) -> Pair<Int, Int>,
        refreshRate: (T) -> Float,
    ): T? = modes.filter {
        dimensions(it) == (width to height) && refreshRate(it) <= 120.5f
    }.maxByOrNull(refreshRate)
}
