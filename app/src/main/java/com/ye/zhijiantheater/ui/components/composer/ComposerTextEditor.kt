package com.ye.zhijiantheater.ui.components.composer

import kotlinx.coroutines.flow.StateFlow
import com.ye.zhijiantheater.ui.ComposerSyncSignal
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

internal class ComposerTextEditor(initialText: String) {
    var value by mutableStateOf(TextFieldValue(initialText, TextRange(initialText.length)))
    val pendingEchoes = ArrayDeque<String>()
    var onTextChange: (String) -> Unit = {}
    var versionedSync = false

    fun applyFieldValue(next: TextFieldValue) {
        val textChanged = next.text != value.text
        value = next
        if (textChanged) {
            if (!versionedSync) {
                pendingEchoes.addLast(next.text)
                while (pendingEchoes.size > 32) pendingEchoes.removeFirst()
            }
            onTextChange(next.text)
        }
    }

    fun insertPaired(left: String, right: String) {
        val start = value.selection.min.coerceIn(0, value.text.length)
        val end = value.selection.max.coerceIn(0, value.text.length)
        val wrapped = left + value.text.substring(start, end) + right
        val cursor = if (end > start) start + wrapped.length else start + left.length
        applyFieldValue(TextFieldValue(value.text.replaceRange(start, end, wrapped), TextRange(cursor)))
    }

    fun insertPhrase(phrase: String) {
        val clean = phrase.trim()
        if (clean.isEmpty()) return
        val start = value.selection.min.coerceIn(0, value.text.length)
        val end = value.selection.max.coerceIn(0, value.text.length)
        val token = "（$clean）"
        applyFieldValue(TextFieldValue(value.text.replaceRange(start, end, token), TextRange(start + token.length)))
    }
}

@Composable
internal fun rememberComposerTextEditor(
    composerTextFlow: StateFlow<String>,
    composerSyncFlow: StateFlow<ComposerSyncSignal>?,
    onTextChange: (String) -> Unit,
): ComposerTextEditor {
    val editor = remember { ComposerTextEditor(composerTextFlow.value) }
    editor.onTextChange = onTextChange
    editor.versionedSync = composerSyncFlow != null
    val initialSyncVersion = remember(composerSyncFlow) { composerSyncFlow?.value?.version ?: 0L }
    LaunchedEffect(composerSyncFlow) {
        val sync = composerSyncFlow ?: return@LaunchedEffect
        var lastAppliedVersion = initialSyncVersion
        sync.collect { signal ->
            if (signal.version > lastAppliedVersion) {
                lastAppliedVersion = signal.version
                editor.value = TextFieldValue(signal.text, TextRange(signal.text.length))
            }
        }
    }
    LaunchedEffect(composerTextFlow, composerSyncFlow) {
        if (composerSyncFlow != null) return@LaunchedEffect
        composerTextFlow.collect { incoming ->
            val echoIdx = editor.pendingEchoes.lastIndexOf(incoming)
            if (echoIdx >= 0) {
                repeat(echoIdx + 1) { editor.pendingEchoes.removeFirst() }
                return@collect
            }
            if (incoming == editor.value.text) return@collect
            editor.pendingEchoes.clear()
            editor.value = TextFieldValue(incoming, TextRange(incoming.length))
        }
    }
    return editor
}
