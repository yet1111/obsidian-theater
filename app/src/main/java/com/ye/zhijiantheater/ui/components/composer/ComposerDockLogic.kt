package com.ye.zhijiantheater.ui.components.composer

enum class ComposerBannerKind { NONE, EDITING, DIRECTOR_NOTES }

enum class ComposerTrailingMode { STOP, SEND, TOOLS }

object ComposerDockLogic {
    fun bannerKind(editing: Boolean, activeDirectorNoteCount: Int): ComposerBannerKind = when {
        editing -> ComposerBannerKind.EDITING
        activeDirectorNoteCount > 0 -> ComposerBannerKind.DIRECTOR_NOTES
        else -> ComposerBannerKind.NONE
    }

    fun trailingMode(isStreaming: Boolean, text: String): ComposerTrailingMode = when {
        isStreaming -> ComposerTrailingMode.STOP
        text.isNotBlank() -> ComposerTrailingMode.SEND
        else -> ComposerTrailingMode.TOOLS
    }
}
