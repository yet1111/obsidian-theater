package com.ye.zhijiantheater.ui

import com.ye.zhijiantheater.data.local.ConnectionConfig
import com.ye.zhijiantheater.data.model.VaultLocalSummary
import com.ye.zhijiantheater.data.network.GatewayIdentityLogic
import com.ye.zhijiantheater.data.network.SavedKeyGatewayMismatchException

internal data class PairingDraft(val url: String, val key: String, val keyFromSavedConfig: Boolean = false) {
    fun withManualKey(value: String) = copy(key = value, keyFromSavedConfig = false)
}

internal object PairingFormLogic {
    fun initialDraft(config: ConnectionConfig, url: String, pendingKey: String?): PairingDraft {
        val key = pendingKey ?: savedKey(config, url)
        return PairingDraft(url, key, pendingKey == null && key.isNotBlank())
    }

    fun changeUrl(config: ConnectionConfig, draft: PairingDraft, url: String): PairingDraft {
        val origin = GatewayIdentityLogic.canonicalOrigin(url) ?: return PairingDraft(url, "")
        if (origin == GatewayIdentityLogic.canonicalOrigin(draft.url)) return draft.copy(url = url)
        if (!GatewayIdentityLogic.isSavedOrigin(draft.url, config.primaryUrl, config.lanUrl)) return PairingDraft(url, "")
        return initialDraft(config, url, null)
    }

    private fun savedKey(config: ConnectionConfig, url: String): String =
        if (GatewayIdentityLogic.isSavedOrigin(url, config.primaryUrl, config.lanUrl)) config.accessKey else ""

    fun encodeSavedDraft(source: List<String>, draft: PairingDraft): List<String> =
        source + listOf(draft.url, draft.key, draft.keyFromSavedConfig.toString())

    /** Non-null stateSavers must never return null; mutableStateSaver wraps null into MutableState<T>. */
    fun restoreSavedDraft(source: List<String>, values: List<String>, fallback: PairingDraft): PairingDraft {
        if (values.size != source.size + 3 || values.take(source.size) != source) return fallback
        val fromSaved = values.last().toBooleanStrictOrNull() ?: return fallback
        return PairingDraft(values[source.size], values[source.size + 1], fromSaved)
    }

    fun canSubmit(url: String, key: String): Boolean = url.isNotBlank() && key.isNotBlank()
}

internal object PairingScreenLogic {
    fun open(state: TheaterUiState): TheaterUiState = TheaterLoadLogic.clearLoading(state).copy(
        route = AppRoute.PAIRING,
        pairingReturnRoute = when (state.route) {
            AppRoute.THEATER -> if (state.session.theater != null) AppRoute.THEATER else AppRoute.BOOKSHELF
            AppRoute.BOOKSHELF -> AppRoute.BOOKSHELF
            AppRoute.PAIRING -> state.pairingReturnRoute
            AppRoute.SPLASH -> null
        },
        reader = state.reader.let(SheetStackLogic::dismiss),
        errorMessage = null,
    )

    fun close(state: TheaterUiState, route: AppRoute): TheaterUiState = TheaterLoadLogic.clearLoading(state).copy(
        route = route,
        pairingReturnRoute = null,
        errorMessage = null,
        connection = state.connection.copy(pendingPairUrl = null, pendingPairKey = null),
    )

    fun afterFailure(state: TheaterUiState, url: String, accessKey: String, keyFromSavedConfig: Boolean, error: Exception): TheaterUiState {
        val next = when {
            error is SavedKeyGatewayMismatchException -> prefill(state, url, "")
            keyFromSavedConfig -> setDraftSource(state, url, null)
            else -> prefill(state, url, accessKey)
        }
        return next.copy(errorMessage = error.message ?: "配对失败")
    }

    fun prefill(state: TheaterUiState, url: String?, key: String?): TheaterUiState =
        setDraftSource(state, url, key?.trim().orEmpty())

    private fun setDraftSource(state: TheaterUiState, url: String?, key: String?): TheaterUiState = open(state).copy(
        errorMessage = if (key.isNullOrBlank()) "配对链接缺少密钥，请手动核对后连接" else null,
        connection = state.connection.copy(
            pendingPairUrl = url?.trim()?.trimEnd('/')?.ifBlank { null } ?: "http://127.0.0.1:8788",
            pendingPairKey = key,
            pairingRevision = state.connection.pairingRevision + 1,
        ),
    )
}

internal fun TheaterUiState.afterGatewaySwitch() = copy(
    session = SessionState(),
    director = DirectorState(),
    relay = RelayState(),
    reader = ReaderState(isFocusMode = reader.isFocusMode, isDisguised = reader.isDisguised,
        customActionPhrases = reader.customActionPhrases, nightClockHour = reader.nightClockHour),
    connection = connection.copy(isOfflineCache = false, standaloneMode = false, vaultSummary = VaultLocalSummary(), quotaState = Async.Idle, novels = emptyList(), models = emptyList()),
)
