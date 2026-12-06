package com.ye.zhijiantheater.ui

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

object SheetStackLogic {
    fun open(reader: ReaderState, next: SheetState): ReaderState {
        if (next == SheetState.None) return dismiss(reader)
        if (next == reader.sheet) return reader
        val parent = reader.sheet
        val nested = when (parent) {
            SheetState.BookMenu -> next is SheetState.Treasury || next is SheetState.Models ||
                next == SheetState.Sessions || next is SheetState.PlayerPersonas
            is SheetState.BookDossier -> next is SheetState.PlayerPersonas
            SheetState.StudySettings -> next is SheetState.Models || next == SheetState.BackupRestore || next == SheetState.ByokWizard
            SheetState.CardForge -> next == SheetState.ByokWizard || next is SheetState.Models || next is SheetState.PlayerPersonas
            is SheetState.PlayerPersonas -> next == SheetState.ByokWizard || next is SheetState.Models
            is SheetState.Models -> next == SheetState.ByokWizard
            else -> false
        }
        return reader.copy(sheet = next, sheetBackStack = if (nested) reader.sheetBackStack + parent else emptyList(),
            showActionDock = false)
    }

    fun back(reader: ReaderState): ReaderState {
        val parent = reader.sheetBackStack.lastOrNull() ?: return dismiss(reader)
        return reader.copy(sheet = parent, sheetBackStack = reader.sheetBackStack.dropLast(1))
    }

    fun isLaunchedFromCardForge(reader: ReaderState): Boolean =
        SheetState.CardForge in reader.sheetBackStack

    fun afterByokSaved(reader: ReaderState): ReaderState =
        if (reader.sheetBackStack.any { it == SheetState.CardForge || it is SheetState.PlayerPersonas }) back(reader) else dismiss(reader)

    fun dismiss(reader: ReaderState) = reader.copy(sheet = SheetState.None, sheetBackStack = emptyList())
}

class SheetStackController internal constructor(
    private val state: MutableStateFlow<TheaterUiState>,
    private val leaving: (SheetState) -> Unit,
) {
    fun back() {
        leaving(state.value.reader.sheet)
        state.update { it.copy(reader = SheetStackLogic.back(it.reader)) }
    }
}
