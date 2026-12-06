package com.ye.zhijiantheater.ui.screens.lorebook

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ye.zhijiantheater.data.model.LocalLoreEntry
import com.ye.zhijiantheater.ui.designsystem.glass.SheetActionTone
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterConfirmDialog

@Composable
internal fun LorebookSheetContent(
    state: LorebookSheetState,
    actions: LorebookAction,
) {
    val projectId = state.projectId
    if (projectId.isBlank()) return
    val lore = state.lore

    // Bind transient editor & delete confirmation states strictly to current projectId
    var showEditorDialog by remember(projectId) { mutableStateOf(false) }
    var editingEntry by remember(projectId) { mutableStateOf<LocalLoreEntry?>(null) }
    var pendingDeleteEntry by remember(projectId) { mutableStateOf<LocalLoreEntry?>(null) }

    // System back inside detail view returns cleanly to overview list before closing the sheet
    BackHandler(enabled = state.selectedCardId != null && !showEditorDialog && pendingDeleteEntry == null) {
        actions.closeLoreEntryDetail()
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 650.dp)
            .imePadding()
    ) {
        AnimatedContent(
            targetState = state.selectedCardId != null,
            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
            label = "lorebookViewSwap",
        ) { inDetail ->
            if (inDetail) {
                val summaryCard = lore?.cards?.firstOrNull { it.id == state.selectedCardId }
                LorebookDetailView(
                    state = LorebookDetailState(projectId, state.selectedCardId, state.pinnedLoreCardIds, state.detail),
                    summaryCard = summaryCard,
                    onBack = actions.closeLoreEntryDetail,
                    onRetry = { summaryCard?.let(actions.openLoreEntryDetail) },
                    onTogglePin = { summaryCard?.let(actions.togglePinNativeLoreForNextTurn) },
                    onToast = actions.showToast,
                )
            } else {
                LoreOverviewRadarView(
                    state = state,
                    actions = actions,
                    onOpenAddCustom = {
                        editingEntry = null
                        showEditorDialog = true
                    },
                    onEditCustom = { entry ->
                        editingEntry = entry
                        showEditorDialog = true
                    },
                    onRequestDeleteCustom = { entry ->
                        pendingDeleteEntry = entry
                    },
                )
            }
        }
    }

    if (showEditorDialog) {
        val capturedProjectId = projectId
        LocalLoreEditorDialog(
            projectId = capturedProjectId,
            editing = editingEntry,
            onDismiss = {
                showEditorDialog = false
                editingEntry = null
            },
            onSave = { draft ->
                if (state.projectId == capturedProjectId) {
                    val cur = editingEntry
                    if (cur == null) {
                        actions.addLocalLoreEntry(draft)
                    } else {
                        actions.updateLocalLoreEntry(cur.id, draft)
                    }
                }
                showEditorDialog = false
                editingEntry = null
            },
        )
    }

    pendingDeleteEntry?.let { target ->
        TheaterConfirmDialog(
            title = "删除手机补充世界书",
            message = "确认删除「${target.title.ifBlank { "未命名补充设定" }}」吗？删除后仅移除本机补充条目，不影响电脑项目文件。",
            confirmLabel = "确认删除",
            onConfirm = {
                actions.deleteLocalLoreEntry(target.id)
                pendingDeleteEntry = null
            },
            onDismiss = { pendingDeleteEntry = null },
            tone = SheetActionTone.Danger,
        )
    }
}
