package com.ye.zhijiantheater.ui.components.composer

data class ComposerDockState(
    val isStreaming: Boolean,
    val suggestLoading: Boolean,
    val showActionDock: Boolean,
    val hasBg: Boolean,
    val activeModelLabel: String,
    val activeDirectorNoteCount: Int = 0,
    val totalLoreCount: Int = 0,
    val isFocusMode: Boolean = false,
    val customActionPhrases: List<String> = emptyList(),
    val showTypingToolbar: Boolean = false,
    val isLocalWorkspace: Boolean = false,
    val editing: Boolean = false,
    val autoFocusTick: Int = 0,
)

sealed interface ComposerAction {
    data class TextChanged(val text: String) : ComposerAction
    data object Send : ComposerAction
    data object Cancel : ComposerAction
    data object ToggleDock : ComposerAction
    data object OpenModels : ComposerAction
    data object OpenDirectorNotes : ComposerAction
    data object OpenLorebook : ComposerAction
    data object ToggleFocusMode : ComposerAction
    data object OpenSuggest : ComposerAction
    data object TogglePeek : ComposerAction
    data object OpenRehearse : ComposerAction
    data object OpenSceneStudio : ComposerAction
    data object InsertDirectorNote : ComposerAction
    data object DirectContinue : ComposerAction
    data object QuickSave : ComposerAction
    data object OpenNewSession : ComposerAction
    data object RewriteLastTurn : ComposerAction
    data object OpenTreasury : ComposerAction
    data class AddCustomPhrase(val phrase: String) : ComposerAction
    data class RemoveCustomPhrase(val phrase: String) : ComposerAction
}
