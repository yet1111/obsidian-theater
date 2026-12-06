package com.ye.zhijiantheater.ui.screens.lorebook

import com.ye.zhijiantheater.ui.theme.TheaterUiColors
import com.ye.zhijiantheater.data.model.LocalLoreEntry
import com.ye.zhijiantheater.data.model.LoreCardItem
import com.ye.zhijiantheater.data.model.LoreEntryDetailResponse
import com.ye.zhijiantheater.data.model.LoreOverview
import com.ye.zhijiantheater.ui.Async
import java.util.Locale

data class LorebookSheetState(
    val projectId: String,
    val novelTitle: String,
    val localLoreEntries: List<LocalLoreEntry>,
    val pinnedLoreCardIds: Set<String>,
    val searchQuery: String,
    val filter: String,
    val selectedCardId: String?,
    val detail: Async<LoreEntryDetailResponse>,
    val activeCustomLoreCount: Int,
    val lore: LoreOverview?,
)

data class LoreDraft(val title: String, val keywords: String, val content: String, val alwaysActive: Boolean)

data class LorebookAction(
    val closeLoreEntryDetail: () -> Unit,
    val openLoreEntryDetail: (LoreCardItem) -> Unit,
    val togglePinNativeLoreForNextTurn: (LoreCardItem) -> Unit,
    val showToast: (String) -> Unit,
    val updateLoreSearchQuery: (String) -> Unit,
    val setLoreFilter: (String) -> Unit,
    val toggleLocalLoreEntry: (String) -> Unit,
    val addLocalLoreEntry: (LoreDraft) -> Unit,
    val updateLocalLoreEntry: (String, LoreDraft) -> Unit,
    val deleteLocalLoreEntry: (String) -> Unit,
)

data class LorebookDetailState(
    val projectId: String,
    val selectedCardId: String?,
    val pinnedCardIds: Set<String>,
    val detail: Async<LoreEntryDetailResponse>,
)

internal val LoreInkOnAmber = TheaterUiColors.loreInkOnAmber

internal fun formatLoreSize(sizeBytes: Long): String {
    if (sizeBytes <= 0L) return "0 KB"
    val kb = sizeBytes / 1024.0
    return if (kb < 10.0) {
        String.format(Locale.US, "%.1f KB", kb)
    } else {
        "${kb.toInt()} KB"
    }
}
