package com.ye.zhijiantheater.ui

import com.ye.zhijiantheater.util.TheaterLog
import com.ye.zhijiantheater.data.TheaterRepository
import com.ye.zhijiantheater.data.model.ActiveStreamCursor
import com.ye.zhijiantheater.data.model.StreamingLiveState
import com.ye.zhijiantheater.data.model.TheaterMessage
import com.ye.zhijiantheater.data.model.TheaterResponse
import com.ye.zhijiantheater.data.network.ChatStreamEvent
import com.ye.zhijiantheater.data.network.GatewayAuthException
import com.ye.zhijiantheater.data.network.StreamJobNotFoundException
import com.ye.zhijiantheater.data.network.SseFrameLimitException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.withContext
import java.io.IOException

/** Pure reducer: every delta is published immediately. Animation belongs to the bubble. */
object StreamCursorReducer {
    fun sequence(event: ChatStreamEvent): Int = when (event) {
        is ChatStreamEvent.Session -> event.seq
        is ChatStreamEvent.Status -> event.seq
        is ChatStreamEvent.Delta -> event.seq
        is ChatStreamEvent.Snapshot -> event.seq
        is ChatStreamEvent.Done -> event.seq
        is ChatStreamEvent.Cancelled -> event.seq
        is ChatStreamEvent.Error -> event.seq
    }

    fun accepts(state: StreamingLiveState, event: ChatStreamEvent): Boolean =
        if (event is ChatStreamEvent.Snapshot) event.seq >= state.lastSeq
        else sequence(event) <= 0 || sequence(event) > state.lastSeq

    fun reduce(state: StreamingLiveState, event: ChatStreamEvent): StreamingLiveState {
        if (!accepts(state, event)) return state
        val next = state.copy(lastSeq = maxOf(state.lastSeq, sequence(event)), isResuming = false)
        return when (event) {
            is ChatStreamEvent.Session -> next.copy(
                active = true,
                sessionId = event.sessionId.ifBlank { state.sessionId },
                taskId = event.taskId.ifBlank { state.taskId },
                mode = event.mode.ifBlank { state.mode.ifBlank { "normal" } },
                targetMsgId = event.targetMsgId.ifBlank { state.targetMsgId },
            )
            is ChatStreamEvent.Snapshot -> next.copy(
                replaceVersion = state.replaceVersion + 1,
                active = true,
                taskId = event.taskId.ifBlank { state.taskId },
                sessionId = event.sessionId.ifBlank { state.sessionId },
                text = event.text.replace("\r", ""),
                status = event.statusLabel,
                mode = event.mode.ifBlank { state.mode.ifBlank { "normal" } },
            )
            is ChatStreamEvent.Delta -> next.copy(text = state.text + event.text.replace("\r", ""), status = "")
            is ChatStreamEvent.Status -> next.copy(status = event.label)
            is ChatStreamEvent.Done -> next.copy(
                active = false,
                text = event.text.replace("\r", "").ifBlank { state.text },
                status = "",
            )
            is ChatStreamEvent.Cancelled -> next.copy(
                active = false,
                text = event.partialText.replace("\r", "").ifBlank { state.text },
                status = "",
            )
            is ChatStreamEvent.Error -> next.copy(active = false, status = event.message)
        }
    }
}

/** Resolve the final editable story turn from the current session. */
object TurnEditEligibility {
    fun lastAssistant(theater: TheaterResponse?): TheaterMessage? = theater
        ?.takeIf { (it.activeSource == "app" || it.activeSource == "local") && it.activeSessionId.isNotBlank() }
        ?.messages?.lastOrNull { it.role == "assistant" && !it.isOoc && !DirectorNoteComposer.isOoc(it.text) }

    fun canEditLastUser(theater: TheaterResponse?, message: TheaterMessage): Boolean =
        theater != null && (theater.activeSource == "app" || theater.activeSource == "local") && theater.activeSessionId.isNotBlank() &&
            theater.messages.lastOrNull { it.role == "user" && !it.isOoc && !DirectorNoteComposer.isOoc(it.text) }
                ?.id == message.id

    fun pairedAssistantAfter(theater: TheaterResponse?, userMsgId: String?): TheaterMessage? {
        if (theater == null || userMsgId.isNullOrBlank()) return null
        val msgs = theater.messages
        val uIdx = msgs.indexOfFirst { it.id == userMsgId && it.role == "user" }
        if (uIdx < 0) return null
        for (i in uIdx + 1 until msgs.size) {
            val m = msgs[i]
            if (m.isOoc || DirectorNoteComposer.isOoc(m.text)) continue
            if (m.role == "user") break
            if (m.role == "assistant") return m
        }
        return null
    }
}

/** Apply terminal text atomically, replacing the original turn for swipe/edit instead of appending it. */
object StreamMessageReducer {
    fun apply(
        theater: TheaterResponse,
        event: ChatStreamEvent,
        answer: String,
        fallbackModel: String,
        mode: String,
        targetMsgId: String,
        requestId: String,
        now: Long = System.currentTimeMillis(),
    ): TheaterResponse {
        val done = event as? ChatStreamEvent.Done
        val resolvedMode = done?.mode?.takeIf { it != "normal" } ?: mode
        val target = when (resolvedMode) {
            "swipe" -> targetMsgId.ifBlank { TurnEditEligibility.lastAssistant(theater)?.id.orEmpty() }
            "edit_last" -> theater.messages.firstOrNull { it.id == done?.msgId }?.id
                ?: TurnEditEligibility.lastAssistant(theater)?.id.orEmpty()
            else -> done?.msgId.orEmpty()
        }
        val existing = theater.messages.firstOrNull { it.id == target }
        val base = existing ?: TheaterMessage(
            id = done?.msgId?.ifBlank { "cancel_$requestId" } ?: "cancel_$requestId",
            time = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(now)),
            tsMs = now,
            requestId = requestId,
        )
        val message = base.copy(
            text = answer,
            model = done?.model?.ifBlank { fallbackModel } ?: fallbackModel,
            usage = done?.usage,
            activeVariantId = done?.activeVariantId.orEmpty(),
            variants = done?.variants.orEmpty(),
        )
        var messages = if (existing != null) theater.messages.map { if (it.id == target) message else it }
            else theater.messages + message
        val activeVariant = done?.variants?.firstOrNull { it.id == done.activeVariantId }
        if (resolvedMode == "edit_last" && activeVariant != null && activeVariant.userText.isNotBlank()) {
            val assistantIndex = messages.indexOfFirst { it.id == message.id }
            val userIndex = (assistantIndex - 1 downTo 0).firstOrNull { messages[it].role == "user" && !messages[it].isOoc }
            if (userIndex != null) messages = messages.mapIndexed { index, msg ->
                if (index == userIndex) msg.copy(text = activeVariant.userText) else msg
            }
        }
        return theater.copy(messages = messages, isGenerating = false, activeTaskId = "")
    }
}

class StreamingCoordinator internal constructor(
    private val saveCursor: suspend (ActiveStreamCursor) -> Unit,
    private val clearSavedCursor: suspend (String) -> Unit,
    private val readCursor: suspend (String) -> ActiveStreamCursor?,
    private val resumeStream: (String, String, String, Int) -> Flow<ChatStreamEvent>,
    private val resolveConnection: suspend () -> Unit,
    private val onActivityChanged: (ActiveStreamMeta) -> Unit = {},
) {
    constructor(repo: TheaterRepository, onActivityChanged: (ActiveStreamMeta) -> Unit = {}) : this(
        saveCursor = { repo.saveActiveStreamCursor(it) },
        clearSavedCursor = { repo.clearActiveStreamCursor(it) },
        readCursor = { repo.getActiveStreamCursor(it) },
        resumeStream = { task, session, request, seq -> repo.resumeStream(task, session, request, seq) },
        resolveConnection = { repo.gateway.resolveConnection(repo.lastMdnsUrl) },
        onActivityChanged = onActivityChanged,
    )

    private companion object {
        const val MAX_TOTAL_RETRIES = 8
        val RESUME_BACKOFF_MS = longArrayOf(600L, 1500L, 3000L, 6000L, 10000L)
    }

    private val _liveState = MutableStateFlow(StreamingLiveState())
    val liveState: StateFlow<StreamingLiveState> = _liveState.asStateFlow()
    private var collecting = false
    private var requestId = ""
    private var lastPersistedNs = 0L

    private var lastActivity = ActiveStreamMeta()

    private fun publishLive(next: StreamingLiveState) {
        _liveState.value = next
        val meta = ActiveStreamMeta(next.active, next.projectId, next.sessionId)
        if (meta != lastActivity) {
            lastActivity = meta
            onActivityChanged(meta)
        }
    }

    private fun StreamingLiveState.matchesTask(projectId: String, sessionId: String, taskId: String): Boolean =
        taskId.isNotBlank() && this.taskId == taskId && this.projectId == projectId && this.sessionId == sessionId

    fun reserve(projectId: String = "", sessionId: String = "", preserveBuffer: Boolean = false, taskId: String = "") {
        val cur = _liveState.value
        publishLive(if (preserveBuffer && cur.matchesTask(projectId, sessionId, taskId))
            cur.copy(active = true, isResuming = true)
        else StreamingLiveState(active = true, projectId = projectId, sessionId = sessionId))
    }

    fun prepare(projectId: String, sessionId: String, status: String = "", taskId: String = "", preserveBuffer: Boolean = false) {
        val cur = _liveState.value
        publishLive(if (preserveBuffer && cur.matchesTask(projectId, sessionId, taskId))
            cur.copy(active = true, status = cur.status.ifBlank { status }, isResuming = true)
        else StreamingLiveState(active = true, projectId = projectId, sessionId = sessionId, status = status))
    }

    fun deactivatePreservingBuffer() {
        val cur = _liveState.value
        if (cur.taskId.isBlank()) reset() else publishLive(cur.copy(active = false, isResuming = false))
    }

    suspend fun clearSettledCursorIfMatches(sessionId: String, requestId: String) {
        if (sessionId.isBlank() || requestId.isBlank()) return
        val saved = try {
            readCursor(sessionId)
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Exception) {
            TheaterLog.w("StreamingCoordinator", "settled_cursor_read_failed", err)
            null
        }
        if (saved?.requestId == requestId) {
            try {
                clearSavedCursor(sessionId)
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                TheaterLog.w("StreamingCoordinator", "settled_cursor_clear_failed", err)
                // Best-effort cleanup of settled cursor.
            }
        }
        val cur = _liveState.value
        if (!collecting && !cur.active && this.requestId == requestId && cur.sessionId == sessionId) {
            reset()
        }
    }

    fun updateSessionId(sessionId: String) {
        publishLive(_liveState.value.copy(sessionId = sessionId))
    }

    fun updateStatus(status: String) {
        publishLive(_liveState.value.copy(status = status))
    }

    fun reset() {
        publishLive(StreamingLiveState())
    }

    private suspend fun persist() {
        val state = _liveState.value
        if (state.taskId.isBlank() || state.sessionId.isBlank()) return
        try {
            saveCursor(ActiveStreamCursor(state.projectId, state.sessionId, state.taskId,
                requestId, state.lastSeq, state.mode, state.targetMsgId, System.currentTimeMillis()))
            lastPersistedNs = System.nanoTime()
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Exception) {
            TheaterLog.w("StreamingCoordinator", "cursor_save_failed", err)
            // Disk failure must never abort a live generation.
        }
    }

    private suspend fun clearCursor() {
        try {
            clearSavedCursor(_liveState.value.sessionId)
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Exception) {
            TheaterLog.w("StreamingCoordinator", "cursor_clear_failed", err)
            // The next theater refresh can reconcile an old cursor.
        }
    }

    suspend fun collect(
        projectId: String,
        sessionId: String,
        requestId: String,
        source: Flow<ChatStreamEvent>,
        mode: String = "normal",
        targetMsgId: String = "",
        taskId: String = "",
        afterSeq: Int = 0,
        initialStatus: String = "",
        keepActiveOnComplete: Boolean = false,
        onEvent: suspend (ChatStreamEvent) -> Unit,
    ) {
        check(!collecting) { "A stream is already attached" }
        collecting = true
        this.requestId = requestId
        val previous = _liveState.value
        val retainBuffer = previous.matchesTask(projectId, sessionId, taskId)
        val initial = StreamingLiveState(
            active = true,
            projectId = projectId,
            sessionId = sessionId,
            taskId = taskId,
            lastSeq = if (retainBuffer) afterSeq else 0,
            mode = mode,
            targetMsgId = targetMsgId,
            text = if (retainBuffer) previous.text else "",
            status = if (retainBuffer) previous.status else initialStatus,
            isResuming = taskId.isNotBlank(),
        )
        publishLive(initial)
        var consecutiveRetries = 0
        var recovering = taskId.isNotBlank()
        var terminal = false
        var completedWithDone = false
        var completedNormally = false
        try {
            // Retrying this wrapper switches to GET resume. The original POST is never replayed.
            flow {
                if (recovering) {
                    val live = _liveState.value
                    TheaterLog.i("Streaming", "resume_stream", mapOf("requestId" to this@StreamingCoordinator.requestId))
                    emitAll(resumeStream(live.taskId, live.sessionId, this@StreamingCoordinator.requestId, live.lastSeq))
                } else emitAll(source)
                if (!terminal) throw IOException("流式连接提前结束")
            }.retryWhen { cause, totalRetries ->
                val retry = !terminal && totalRetries < MAX_TOTAL_RETRIES && cause is IOException && cause !is GatewayAuthException &&
                    cause !is StreamJobNotFoundException && cause !is SseFrameLimitException &&
                    _liveState.value.taskId.isNotBlank() && consecutiveRetries < RESUME_BACKOFF_MS.size
                if (retry) {
                    val waitMs = RESUME_BACKOFF_MS[consecutiveRetries++]
                    TheaterLog.w("Streaming", "retry_backoff", cause, mapOf("retry" to totalRetries + 1, "delayMs" to waitMs))
                    recovering = true
                    publishLive(_liveState.value.copy(isResuming = true, status = "连接恢复中…"))
                    delay(waitMs)
                    try {
                        resolveConnection()
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: IOException) {
                        // Resume may still reach the current origin.
                    }
                }
                retry
            }.catch { cause ->
                // Only upstream close errors are harmless after an accepted terminal frame.
                if (!terminal || cause !is IOException) throw cause
            }.collect { event ->
                if (terminal || !StreamCursorReducer.accepts(_liveState.value, event)) return@collect
                consecutiveRetries = 0
                val reduced = StreamCursorReducer.reduce(_liveState.value, event)
                publishLive(if (keepActiveOnComplete && event is ChatStreamEvent.Done)
                    reduced.copy(active = true) else reduced)
                if (event is ChatStreamEvent.Session && event.requestId.isNotBlank()) this.requestId = event.requestId
                if (event is ChatStreamEvent.Snapshot && event.requestId.isNotBlank()) this.requestId = event.requestId
                terminal = event is ChatStreamEvent.Done || event is ChatStreamEvent.Cancelled || event is ChatStreamEvent.Error
                if (terminal) {
                    completedWithDone = event is ChatStreamEvent.Done
                    val status = when (event) {
                        is ChatStreamEvent.Done -> "done"
                        is ChatStreamEvent.Cancelled -> "cancelled"
                        is ChatStreamEvent.Error -> "error"
                        else -> "other"
                    }
                    TheaterLog.i("Streaming", "stream_terminal", mapOf("requestId" to this.requestId, "status" to status))
                    clearCursor()
                } else if (event is ChatStreamEvent.Session || System.nanoTime() - lastPersistedNs >= 400_000_000L) persist()
                onEvent(event)
            }
            if (!terminal) throw IOException("流式连接提前结束")
            completedNormally = keepActiveOnComplete && completedWithDone
        } catch (ce: CancellationException) {
            throw ce
        } catch (missing: StreamJobNotFoundException) {
            terminal = true
            clearCursor()
            throw missing
        } finally {
            try {
                withContext(NonCancellable) { if (!terminal) persist() }
            } finally {
                publishLive(_liveState.value.copy(active = completedNormally, isResuming = false))
                collecting = false
            }
        }
    }

    /** Returns false when another collector already owns the task. Replays from zero after process death
     * because a persisted sequence without its text buffer cannot reconstruct missed deltas. */
    suspend fun resumeTaskIfNeeded(
        projectId: String, sessionId: String, taskId: String = "", afterSeq: Int = 0, requestId: String = "",
        onEvent: suspend (ChatStreamEvent) -> Unit,
    ): Boolean {
        if (collecting || sessionId.isBlank()) return false
        val saved = readCursor(sessionId)?.takeIf {
            it.projectId == projectId && (requestId.isBlank() || it.requestId.isBlank() || it.requestId == requestId)
        }
        if (collecting) return false
        val task = taskId.ifBlank { saved?.taskId.orEmpty() }
        val request = requestId.ifBlank { saved?.requestId.orEmpty() }
        if (task.isBlank() && request.isBlank()) return false
        val sameTask = saved?.taskId == task
        val live = _liveState.value
        val liveSameTask = live.matchesTask(projectId, sessionId, task)
        collect(
            projectId, sessionId, request,
            source = if (task.isBlank()) resumeStream("", sessionId, request, 0) else emptyFlow(),
            taskId = task,
            afterSeq = if (liveSameTask) maxOf(afterSeq, live.lastSeq) else 0,
            mode = if (liveSameTask) live.mode else if (sameTask) saved?.mode ?: "normal" else "normal",
            targetMsgId = if (liveSameTask) live.targetMsgId else if (sameTask) saved?.targetMsgId.orEmpty() else "",
            initialStatus = _liveState.value.status,
            onEvent = onEvent,
        )
        return true
    }
}
