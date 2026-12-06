package com.ye.zhijiantheater.ui.screens.reader

enum class SceneStripMode { EMPTY, CINEMA_SINGLE, DUO_GRID, HORIZONTAL_RAIL }

object SceneStripLayoutLogic {
    fun resolveMode(count: Int): SceneStripMode = when {
        count <= 0 -> SceneStripMode.EMPTY
        count == 1 -> SceneStripMode.CINEMA_SINGLE
        count == 2 -> SceneStripMode.DUO_GRID
        else -> SceneStripMode.HORIZONTAL_RAIL
    }
}
