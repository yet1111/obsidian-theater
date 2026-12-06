package com.ye.zhijiantheater.ui

import com.ye.zhijiantheater.data.local.VaultTurnDraftEntity
import com.ye.zhijiantheater.data.network.ChatStreamEvent
import com.ye.zhijiantheater.data.relay.parseRelayModelId
import com.ye.zhijiantheater.data.vault.VaultRepository
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

enum class DraftAction { CONTINUE, RETRY, DISMISS }

class InterruptedDraftController internal constructor(
    private val vault: VaultRepository,
    private val host: TheaterCoordinatorHost,
    private val streaming: StreamingCoordinator,
    private val control: StreamTurnControl,
) {
    private val active = MutableStateFlow<Async<VaultTurnDraftEntity?>>(Async.Idle)
    val draft = active.asStateFlow()
    private var query: Job? = null

    private var visibleProject = ""
    private var visibleSession = ""
    internal fun matches(project: String?, session: String?) = project == visibleProject && session == visibleSession

    internal fun observeStreamCompletion() {
        host.scope.launch {
            host.state.map { it.session.isStreaming }.distinctUntilChanged().collect { live ->
                if (live) {
                    query?.cancel()
                    active.value = Async.Idle
                } else {
                    refresh(host.activeProjectId, host.state.value.session.theater?.activeSessionId.orEmpty())
                }
            }
        }
    }

    fun refresh(project: String, session: String) {
        query?.cancel()
        val owner = host.state.value.connection.workspace.ownerKey
        val previous = active.value.dataOrNull?.takeIf { matches(project, session) && it.ownerKey == owner }
        visibleProject = project
        visibleSession = session
        val current = host.state.value
        if (!current.connection.standaloneMode || current.session.isStreaming || !host.isSessionVisible(project, session)) {
            active.value = Async.Idle
            return
        }
        active.value = Async.Loading(previous)
        query = host.scope.launch {
            try {
                val result = vault.findActiveDraft(project, session)?.takeIf { it.ownerKey == owner }
                ensureActive()
                if (host.isSessionVisible(project, session) &&
                    host.state.value.connection.workspace.ownerKey == owner) {
                    active.value = Async.Success(result)
                } else {
                    active.value = Async.Idle
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { active.value = Async.Error("读取断流草稿失败", previous) }
        }
    }

    fun apply(action: DraftAction, row: VaultTurnDraftEntity) {
        val project = host.activeProjectId
        val session = row.sessionId
        val request = row.requestId
        if (row != active.value.dataOrNull || !matches(project, session) || !host.isSessionVisible(project, session) ||
            host.state.value.connection.workspace.ownerKey != row.ownerKey) return
        if (!control.reserveStream(request, project, session)) return
        control.streamJob = host.scope.launch(start = CoroutineStart.ATOMIC) {
            try {
                if (action == DraftAction.DISMISS) {
                    vault.dismissInterruptedDraft(project, session, request)
                } else {
                    val st = host.state.value
                    val explicit = st.connection.config.selectedModel.trim()
                    val preferredModel = explicit.takeIf { candidate ->
                        val parsed = parseRelayModelId(candidate)
                        parsed != null && st.relay.relays.any {
                            it.enabled && it.id == parsed.first && (parsed.second == it.defaultModel || parsed.second in it.models)
                        }
                    }
                    val source = if (action == DraftAction.CONTINUE) {
                        vault.continueInterruptedDraft(project, session, request, preferredModel)
                    } else {
                        vault.retryInterruptedDraft(project, session, request, preferredModel)
                    }
                    streaming.collect(project, session, request, source, row.mode, row.targetMsgId, keepActiveOnComplete = true) { event ->
                        when (event) {
                            is ChatStreamEvent.Done -> if (host.isSessionVisible(project, session)) {
                                host.loadTheaterInternal(project, session, "local", silent = true)
                            }
                            is ChatStreamEvent.Cancelled -> if (event.partialText.isNotBlank() && host.isSessionVisible(project, session)) {
                                host.loadTheaterInternal(project, session, "local", silent = true)
                            }
                            is ChatStreamEvent.Error -> host.showToast(event.message)
                            else -> Unit
                        }
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { host.showToast(error.message ?: "草稿操作失败") }
            finally {
                control.resetStream(request)
                refresh(host.activeProjectId, host.state.value.session.theater?.activeSessionId.orEmpty())
            }
        }
    }
}
