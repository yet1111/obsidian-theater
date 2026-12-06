package com.ye.zhijiantheater.ui.screens

/** Adaptive per-frame character reveal step for smooth streaming prose display. */
internal object StreamingRevealLogic {
    fun nextStep(backlogChars: Int): Int = when {
        backlogChars <= 0 -> 0
        backlogChars > 220 -> 14
        backlogChars > 120 -> 8
        backlogChars > 60 -> 5
        backlogChars > 24 -> 3
        backlogChars > 8 -> 2
        else -> 1
    }
}

