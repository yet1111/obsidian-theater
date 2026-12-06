package com.ye.zhijiantheater.ui.components.composer

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.input.TextFieldValue

internal data class ComposerEditorState(
    val valueProvider: () -> TextFieldValue,
    val isStreaming: Boolean,
    val suggestLoading: Boolean,
    val showActionDock: Boolean,
    val hasBg: Boolean,
    val focused: Boolean,
    val fieldSource: MutableInteractionSource,
    val focusRequester: FocusRequester,
    val onValueChange: (TextFieldValue) -> Unit,
    val onSend: () -> Unit,
    val onCancel: () -> Unit,
    val onToggleDock: () -> Unit,
    val onOpenSuggest: (() -> Unit)?,
    val onTogglePeek: () -> Unit,
)
