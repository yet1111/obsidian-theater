package com.ye.zhijiantheater.ui

import com.ye.zhijiantheater.data.RepoSource
import com.ye.zhijiantheater.data.model.BootstrapResponse
import com.ye.zhijiantheater.data.model.TheaterResponse

internal fun SessionState.busyForModeSwitch(streamSlotBusy: Boolean) =
    isStreaming || swipeBusyMsgId != null || streamSlotBusy

internal object TheaterLoadLogic {
    fun backToBookshelf(state: TheaterUiState) = state.copy(
        route = AppRoute.BOOKSHELF,
        pairingReturnRoute = null,
        reader = state.reader.copy(
            showActionDock = false, isPeekMode = false,
            sheet = SheetState.None, sheetBackStack = emptyList(),
            longPressedMessage = null, textSelectorMessage = null, lightboxItems = emptyList(),
        ),
        session = state.session.copy(returnRecap = null),
    )

    fun applyBootstrap(state: TheaterUiState, response: BootstrapResponse, offline: Boolean, streamSlotBusy: Boolean): TheaterUiState {
        if (!offline && state.connection.standaloneMode && state.session.busyForModeSwitch(streamSlotBusy)) {
            if (state.route != AppRoute.PAIRING) return state.copy(isLoading = false)
            return state.copy(route = state.pairingReturnRoute ?: AppRoute.BOOKSHELF, pairingReturnRoute = null,
                isLoading = false, errorMessage = null,
                connection = state.connection.copy(pendingPairUrl = null, pendingPairKey = null))
        }
        return state.copy(
            route = AppRoute.BOOKSHELF,
            pairingReturnRoute = null,
            isLoading = false,
            connection = state.connection.copy(
                isOfflineCache = offline, standaloneMode = offline && state.connection.standaloneMode,
                macPower = response.macPower,
                caffeinate = response.caffeinate,
                models = response.models,
                novels = response.novels,
            ),
            relay = state.relay.copy(relays = response.relays),
        )
    }

    fun keepVisibleTheater(
        silent: Boolean, fromCache: Boolean, overrideLimit: Int?, current: TheaterResponse?,
        projectId: String, activeSessionId: String, source: RepoSource = RepoSource.ResponseCache,
    ): Boolean = silent && fromCache && (source == RepoSource.ResponseCache || overrideLimit == null) &&
        current != null && current.project.id == projectId && current.activeSessionId == activeSessionId

    fun clearLoading(state: TheaterUiState): TheaterUiState =
        state.copy(isLoading = false, isRefreshing = false, isLoadingOlder = false)

    fun finish(state: TheaterUiState, sequence: Long, currentSequence: Long): TheaterUiState =
        if (sequence == currentSequence) clearLoading(state) else state

    fun sessionChanged(desired: String?, actual: String): Boolean =
        desired != null && actual.isNotBlank() && desired != actual
}
