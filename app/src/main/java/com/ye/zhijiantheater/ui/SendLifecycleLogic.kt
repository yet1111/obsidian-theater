package com.ye.zhijiantheater.ui

import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.data.relay.parseRelayModelId
import com.ye.zhijiantheater.data.model.HighlightItem
import com.ye.zhijiantheater.data.model.SendReceipt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

internal fun standaloneModel(selected: String, relays: List<RelayProfile>): String? {
    parseRelayModelId(selected)?.let { (profile, model) ->
        if (relays.any { it.enabled && it.id == profile && (model == it.defaultModel || model in it.models) }) return selected
    }
    return relays.asSequence().filter { it.enabled }.flatMap { relay ->
        (listOf(relay.defaultModel) + relay.models).asSequence().map { "relay:${relay.id}:$it" }
    }.firstOrNull { parseRelayModelId(it) != null }
}

internal fun SendReceipt.belongsToMode(standalone: Boolean): Boolean =
    sessionId.isBlank() || sessionId.startsWith("local_") == standalone

internal object SessionNavigationLogic {
    data class Selection(val sessionId: String, val source: String)

    fun createdSession(sendNavigation: Long, currentNavigation: Long, sendProject: String,
        activeProject: String, sessionId: String, source: String = "app"): Selection? =
        if (sendNavigation == currentNavigation && sendProject == activeProject)
            Selection(sessionId, source.ifBlank { "app" }) else null
}

/** Main-thread reservation held continuously across local reads, binding and stream handoff. */
internal class StreamSlotLogic {
    var requestId: String? = null
        private set

    fun acquire(requestId: String, isStreaming: Boolean, swipeBusyMsgId: String?): Boolean {
        if (isStreaming || swipeBusyMsgId != null || this.requestId != null) return false
        this.requestId = requestId
        return true
    }

    fun owns(requestId: String): Boolean = this.requestId == requestId

    fun release(requestId: String): Boolean {
        if (!owns(requestId)) return false
        this.requestId = null
        return true
    }
}

internal object TheaterUiDerivedLogic {
    fun highlightedMsgIds(highlights: List<HighlightItem>?): Set<String> =
        highlights?.mapNotNull { it.msgId.takeIf(String::isNotBlank) }?.toSet().orEmpty()

    fun visibleSessionReceipts(projectId: String?, sessionId: String?, receipts: Map<String, SendReceipt>): List<SendReceipt> =
        if (projectId == null || sessionId == null) emptyList()
        else receipts.values.filter { it.projectId == projectId && (it.sessionId == sessionId || it.sessionId.isBlank()) }

    fun highlightedMsgIdsFlow(state: StateFlow<TheaterUiState>, scope: CoroutineScope): StateFlow<Set<String>> =
        state.map { it.session.theater?.highlights }.distinctUntilChanged()
            .map(::highlightedMsgIds).distinctUntilChanged()
            .stateIn(scope, SharingStarted.Eagerly, state.value.highlightedMsgIds)

    fun visibleSessionReceiptsFlow(state: StateFlow<TheaterUiState>, scope: CoroutineScope): StateFlow<List<SendReceipt>> =
        state.map { Triple(it.session.theater?.project?.id, it.session.theater?.activeSessionId, it.session.pendingReceipts) }
            .distinctUntilChanged()
            .map { (projectId, sessionId, receipts) -> visibleSessionReceipts(projectId, sessionId, receipts) }
            .distinctUntilChanged()
            .stateIn(scope, SharingStarted.Eagerly, state.value.visibleSessionReceipts)
}
