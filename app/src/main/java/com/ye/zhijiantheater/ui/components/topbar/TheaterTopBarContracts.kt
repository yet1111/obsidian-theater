package com.ye.zhijiantheater.ui.components.topbar

data class TheaterTopBarState(
    val heroineName: String,
    val heroineAvatarUrl: String,
    val playerAvatarUrl: String,
    val stageShort: String,
    val storyDate: String,
    val hasBg: Boolean,
    val healthLevel: String? = null,
    val isSearchActive: Boolean = false,
    val searchQuery: String = "",
    val searchMatchCount: Int = 0,
    val searchMatchCursor: Int = 0,
    val totalLoreCount: Int = 0,
    val waterlineRatio: Float = 0f,
    val waterlineLevel: String = "hidden",
    val bookTitle: String = heroineName,
    val turns: Int? = null,
)

sealed interface TopBarAction {
    data object Back : TopBarAction
    data object OpenDossier : TopBarAction
    data object OpenTreasury : TopBarAction
    data object OpenBookMenu : TopBarAction
    data object CloseSearch : TopBarAction
    data class SearchQueryChanged(val query: String) : TopBarAction
    data object PrevSearchMatch : TopBarAction
    data object NextSearchMatch : TopBarAction
    data object OpenTypography : TopBarAction
}
