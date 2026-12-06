package com.ye.zhijiantheater.ui.screens.reader

data class TopBarAutoHideLogic(val visible: Boolean = true, val distance: Float = 0f) {
    fun scroll(delta: Float, threshold: Float, pinned: Boolean, search: Boolean): TopBarAutoHideLogic {
        if (pinned || search) return show()
        val total = if (delta * distance < 0) delta else distance + delta
        return when {
            total >= threshold -> TopBarAutoHideLogic(false)
            total <= -threshold -> show()
            else -> copy(distance = total)
        }
    }

    fun show() = TopBarAutoHideLogic()
}
