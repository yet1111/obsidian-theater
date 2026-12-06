package com.ye.zhijiantheater.ui

import com.ye.zhijiantheater.util.TheaterLog
import com.ye.zhijiantheater.data.model.*
import com.ye.zhijiantheater.data.network.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.update
import java.io.IOException

internal class ReceiptSyncCoordinator(
    private val host: TheaterCoordinatorHost,
    private val repo: SendGatewayPort,
    private val streamingCoordinator: StreamingCoordinator,
    private val readCursor: suspend (String) -> ActiveStreamCursor? = { null },
) : TheaterCoordinatorHost by host {
    private companion object {
        const val AUTO_VERIFY_MAX_POLLS = 36
        const val NOT_FOUND_DEGRADE_THRESHOLD = 12
    }

    val control: StreamTurnControl = DefaultStreamTurnControl(host, streamingCoordinator)
    private val verifying = mutableSetOf<String>()
    private val autoVerifyJobs = mutableMapOf<String, Job>()
    val receiptNoteVersions = mutableMapOf<String, Long>()
    val receiptLorePins = mutableMapOf<String, Pair<Long, Set<String>>>()
    private var lastResumeAttemptNs = 0L
    private var lastResumeSessionId = ""

    fun beginVerification(requestId: String): Boolean = verifying.add(requestId)

    fun endVerification(requestId: String) {
        verifying.remove(requestId)
    }

    fun recordReceiptMeta(receipt: SendReceipt, pins: Set<String>? = null) {
        receiptNoteVersions.putIfAbsent(receipt.requestId, noteVersionFor(receipt.projectId))
        if (pins != null) receiptLorePins[receipt.requestId] = navigationId to pins.toSet()
    }

    fun clearAllAutoVerifyJobs() {
        autoVerifyJobs.values.forEach { it.cancel() }
        autoVerifyJobs.clear()
    }

    fun verifyAllNeedsVerification(projectId: String? = null) {
        val pending = state.value.session.pendingReceipts.values.filter {
            it.status == SendReceiptStatus.NEEDS_VERIFICATION && canVerify(it) &&
                (projectId == null || it.projectId == projectId)
        }
        for (receipt in pending) {
            scope.launch { runVerification(receipt.requestId, silent = true) }
            scheduleAutoVerify(receipt.requestId)
        }
    }

    suspend fun settleReceipts(requestIds: Set<String>) {
        for (id in requestIds) {
            val receipt = state.value.session.pendingReceipts[id] ?: continue
            removeReceipt(consumeOneShot(receipt))
        }
    }

    fun resumeVisibleTask() {
        if (state.value.connection.standaloneMode) return
        val th = state.value.session.theater ?: return
        if (th.activeSource != "app" || state.value.session.isStreaming || control.streamJob?.isActive == true) return
        if (lastResumeSessionId == th.activeSessionId && System.nanoTime() - lastResumeAttemptNs < 5_000_000_000L) return
        val nav = navigationId
        scope.launch {
            val cursor = try {
                readCursor(th.activeSessionId)
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                TheaterLog.w("ReceiptSyncCoordinator", "cursor_read_failed", err)
                null
            }
            if (nav != navigationId || !isSessionVisible(th.project.id, th.activeSessionId)) return@launch
            if (th.activeTaskId.isNotBlank() || cursor?.projectId == th.project.id) {
                attachTask(
                    th.project.id,
                    th.activeSessionId,
                    th.activeTaskId.ifBlank { cursor?.taskId.orEmpty() },
                    cursor?.requestId.orEmpty(),
                )
            }
        }
    }

    fun attachTask(
        projectId: String,
        sessionId: String,
        taskId: String,
        requestId: String = "",
        reservedRequestId: String? = null,
    ): Boolean {
        if (state.value.connection.isLocalWorkspace || state.value.connection.standaloneMode || sessionId.startsWith("local_")) return false
        val slotId = reservedRequestId ?: requestId.ifBlank { "attach_${taskId.ifBlank { sessionId }}" }
        if (reservedRequestId != null) {
            if (reservedRequestId != requestId || control.currentStreamRequestId != slotId) return false
        } else if (!control.reserveStream(slotId, projectId, sessionId, preserveBuffer = true, taskId = taskId)) {
            return false
        }
        lastResumeAttemptNs = System.nanoTime()
        lastResumeSessionId = sessionId
        streamingCoordinator.prepare(projectId, sessionId, "正在续接 Mac 后台生成…", taskId, preserveBuffer = true)
        control.streamJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var resumedRequest = requestId
            var terminal = false
            try {
                startMonitor(state.value.session.theater?.heroineName.orEmpty(), sessionId)
                streamingCoordinator.resumeTaskIfNeeded(projectId, sessionId, taskId, requestId = requestId) { event ->
                    when (event) {
                        is ChatStreamEvent.Session, is ChatStreamEvent.Snapshot -> {
                            val id = if (event is ChatStreamEvent.Session) event.requestId
                                else (event as ChatStreamEvent.Snapshot).requestId
                            resumedRequest = id.ifBlank { resumedRequest }
                            state.value.session.pendingReceipts[resumedRequest]?.let { consumeOneShot(it) }
                        }
                        is ChatStreamEvent.Delta -> Unit
                        is ChatStreamEvent.Status -> streamingCoordinator.updateStatus(event.label)
                        is ChatStreamEvent.Done, is ChatStreamEvent.Cancelled -> {
                            terminal = true
                            val live = streamingCoordinator.liveState.value
                            if (isSessionVisible(projectId, sessionId) &&
                                live.text.isNotBlank() &&
                                (event is ChatStreamEvent.Done || live.mode == "normal")
                            ) {
                                control.applyStreamAnswer(
                                    projectId, sessionId, resumedRequest, event, live.text,
                                    (event as? ChatStreamEvent.Done)?.model.orEmpty(), live.mode, live.targetMsgId,
                                )
                            }
                            finishGeneration(projectId, sessionId)
                            settleReceipts(setOf(resumedRequest))
                            if (event is ChatStreamEvent.Done) {
                                refreshQuota(false)
                                refreshUsageLedger()
                                if (isAppForeground() && state.value.connection.config.vibrateDone) triggerLightHaptic()
                            }
                        }
                        is ChatStreamEvent.Error -> {
                            terminal = true
                            val status = if (event.rolledBack) SendReceiptStatus.FAILED_RETRYABLE else SendReceiptStatus.NEEDS_VERIFICATION
                            val exists = updateExistingReceipt(resumedRequest) { it.copy(status = status, errorDetail = event.message) }
                            if (exists && !event.rolledBack) scheduleAutoVerify(resumedRequest)
                            showToast(event.message)
                        }
                    }
                }
            } catch (ce: CancellationException) {
                if (!terminal || resumedRequest in state.value.session.pendingReceipts) {
                    withContext(NonCancellable) {
                        markForVerification(resumedRequest, "续接已中止，请核验服务端状态")
                    }
                }
                throw ce
            } catch (missing: StreamJobNotFoundException) {
                terminal = true
                finishGeneration(projectId, sessionId)
                markForVerification(resumedRequest, missing.message.orEmpty())
            } catch (failure: Exception) {
                markForVerification(resumedRequest, failure.message.orEmpty())
                showToast(if (terminal) "本地发送记录待同步" else "暂时无法续接：${failure.message}")
            } finally {
                try {
                    stopMonitor(sessionId)
                } finally {
                    control.resetStream(slotId, preserveBuffer = !terminal)
                    if (terminal && isSessionVisible(projectId, sessionId)) refreshTheater(true)
                }
            }
        }
        return true
    }

    internal suspend fun markForVerification(requestId: String, detail: String) {
        try {
            updateExistingReceipt(requestId) { it.copy(status = SendReceiptStatus.NEEDS_VERIFICATION, errorDetail = detail) }
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Exception) {
            TheaterLog.w("ReceiptSyncCoordinator", "verification_write_failed", err)
            // updateExistingReceipt publishes the recoverable status before attempting persistence.
        }
        if (state.value.session.pendingReceipts[requestId]?.status == SendReceiptStatus.NEEDS_VERIFICATION) {
            scheduleAutoVerify(requestId)
        }
    }

    fun verifyPendingSend(requestId: String) {
        scope.launch { runVerification(requestId, silent = false) }
    }

    private fun usesLocalStatus(receipt: SendReceipt) =
        state.value.connection.isLocalWorkspace || state.value.connection.standaloneMode || receipt.sessionId.startsWith("local_")

    private fun canVerify(receipt: SendReceipt): Boolean {
        if (!usesLocalStatus(receipt)) return true
        return receipt.projectId == activeProjectId && (receipt.sessionId.isBlank() || receipt.sessionId.startsWith("local_"))
    }

    private fun hasActiveStream(requestId: String) =
        control.currentStreamRequestId == requestId && state.value.session.isStreaming

    private suspend fun runVerification(requestId: String, silent: Boolean): String? {
        val receipt = state.value.session.pendingReceipts[requestId] ?: return null
        if (!canVerify(receipt)) return null
        val local = usesLocalStatus(receipt)
        if (hasActiveStream(requestId) && (silent || receipt.status != SendReceiptStatus.NEEDS_VERIFICATION)) return null
        if (!beginVerification(requestId)) return null
        try {
            val result = repo.getRequestStatus(receipt.sessionId, receipt.requestId)
            if (!canVerify(receipt) || local != usesLocalStatus(receipt)) return null
            if (!result.ok) throw IOException(result.error ?: "核验失败")
            if (result.requestId.isNotBlank() && result.requestId != requestId) throw IOException("核验请求不匹配")
            if (silent && hasActiveStream(requestId)) return null
            val status = result.status.takeIf { it in verificationStatuses } ?: "unknown"
            TheaterLog.i("Receipt", "verification_result", mapOf("requestId" to requestId, "status" to status, "automatic" to silent))
            when {
                result.status == "interrupted" -> settleInterruptedReceipt(receipt)
                result.status == "completed" -> {
                    removeReceipt(consumeOneShot(receipt))
                    if (isSessionVisible(receipt.projectId, receipt.sessionId)) refreshTheater(true)
                }
                SendReceiptStateMachine.afterStatus(result.status) == SendReceiptStatus.FAILED_RETRYABLE -> {
                    cancelOtherAutoVerifyJob(requestId, currentCoroutineContext()[Job])
                    val detail = result.error?.takeIf { it.isNotBlank() } ?: "上次发送未成功，可重新发送"
                    val exists = updateExistingReceipt(requestId) {
                        it.copy(status = SendReceiptStatus.FAILED_RETRYABLE, errorDetail = detail)
                    }
                    if (exists && !silent) showToast(detail)
                }
                result.status == "running" || result.status == "accepted_incomplete" -> {
                    handleAcceptedStatus(consumeOneShot(receipt), result, silent)
                }
                else -> {
                    val exists = updateExistingReceipt(requestId) {
                        it.copy(status = SendReceiptStatus.NEEDS_VERIFICATION, errorDetail = "暂未查到结果，可稍后核验")
                    }
                    if (exists) {
                        scheduleAutoVerify(requestId)
                        if (!silent) showToast("暂未查到结果，请稍后刷新")
                    }
                }
            }
            return result.status
        } catch (ce: CancellationException) {
            throw ce
        } catch (failure: Exception) {
            TheaterLog.w("Receipt", "verification_failed", failure, mapOf("requestId" to requestId))
            markForVerification(requestId, failure.message.orEmpty())
            if (!silent && requestId in state.value.session.pendingReceipts) showToast("暂时无法核验，请稍后重试")
            return null
        } finally {
            endVerification(requestId)
        }
    }

    internal suspend fun settleInterruptedReceipt(receipt: SendReceipt) {
        // The durable draft now owns explicit continue/retry. Release the ordinary send receipt.
        if (updateExistingReceipt(receipt.requestId) { it.copy(status = SendReceiptStatus.ACCEPTED) }) {
            removeReceipt(consumeOneShot(receipt))
        }
    }

    internal suspend fun handleAcceptedStatus(receipt: SendReceipt, result: RequestStatusResponse, silent: Boolean,
        reservedRequestId: String? = null): Boolean {
        val running = result.status == "running"
        val detail = when {
            !running -> "已受理，回复尚未完整落盘"
            usesLocalStatus(receipt) -> "本机仍在续写，完成后自动同步"
            else -> "Mac 后台仍在续写，完成后自动同步"
        }
        val exists = updateExistingReceipt(receipt.requestId) {
            it.copy(status = SendReceiptStatus.NEEDS_VERIFICATION, errorDetail = detail)
        }
        if (!exists) return false
        val attach = running && !usesLocalStatus(receipt)
        if (attach) {
            state.update { cur ->
                val theater = cur.session.theater
                val matches = theater?.project?.id == receipt.projectId && theater.activeSessionId == receipt.sessionId
                val novels = cur.connection.novels.map { if (it.id == receipt.projectId) it.copy(isGenerating = true) else it }
                cur.copy(
                    session = cur.session.copy(theater = if (matches) theater?.copy(isGenerating = true) else theater),
                    connection = cur.connection.copy(novels = novels),
                )
            }
        }
        scheduleAutoVerify(receipt.requestId)
        if (!silent) showToast(detail)
        return attach && (reservedRequestId != null || !state.value.session.isStreaming) &&
            attachTask(receipt.projectId, receipt.sessionId, result.taskId, receipt.requestId, reservedRequestId)
    }

    fun scheduleAutoVerify(requestId: String) {
        if (autoVerifyJobs[requestId]?.isActive == true) return
        autoVerifyJobs[requestId] = scope.launch {
            try {
                var consecutiveNotFound = 0
                repeat(AUTO_VERIFY_MAX_POLLS) {
                    delay(2_500)
                    if (!needsPolling(requestId)) return@launch
                    val status = runVerification(requestId, silent = true)
                    if (!needsPolling(requestId)) return@launch
                    if (status != null) {
                        consecutiveNotFound = if (SendReceiptStateMachine.isNotFoundStatus(status)) consecutiveNotFound + 1 else 0
                    }
                    if (consecutiveNotFound >= NOT_FOUND_DEGRADE_THRESHOLD) {
                        updateExistingReceiptBestEffort(requestId) { latest ->
                            if (needsPolling(requestId)) {
                                latest.copy(
                                    status = SendReceiptStatus.FAILED_RETRYABLE,
                                    errorDetail = "多次核验未查到服务端记录，可重新发送",
                                )
                            } else latest
                        }
                        return@launch
                    }
                }
                updateExistingReceiptBestEffort(requestId) { latest ->
                    if (needsPolling(requestId)) {
                        latest.copy(errorDetail = "自动核验已暂停，请点击手动核验或刷新")
                    } else latest
                }
            } finally {
                val self = currentCoroutineContext()[Job]
                if (autoVerifyJobs[requestId] === self) autoVerifyJobs.remove(requestId)
            }
        }
    }

    private suspend fun updateExistingReceiptBestEffort(
        requestId: String,
        transform: (SendReceipt) -> SendReceipt,
    ) {
        try {
            updateExistingReceipt(requestId, transform)
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Exception) {
            TheaterLog.w("ReceiptSyncCoordinator", "receipt_update_failed", err)
            // In-memory state is already updated before persistence.
        }
    }

    private fun needsPolling(requestId: String): Boolean =
        !hasActiveStream(requestId) && state.value.session.pendingReceipts[requestId]?.let {
            it.status == SendReceiptStatus.NEEDS_VERIFICATION && canVerify(it)
        } == true

    private fun cancelOtherAutoVerifyJob(requestId: String, currentJob: Job?) {
        val existing = autoVerifyJobs[requestId] ?: return
        if (existing !== currentJob) {
            autoVerifyJobs.remove(requestId)
            existing.cancel()
        }
    }

    fun dismissPendingSend(requestId: String) {
        val receipt = state.value.session.pendingReceipts[requestId] ?: return
        if (receipt.status == SendReceiptStatus.SENDING || receipt.status == SendReceiptStatus.ACCEPTED || requestId in verifying) return
        autoVerifyJobs.remove(requestId)?.cancel()
        scope.launch {
            try {
                removeReceipt(receipt)
            } catch (ce: CancellationException) {
                throw ce
            } catch (failure: Exception) {
                showToast("发送记录清理失败：${failure.message}")
            }
        }
    }

    internal suspend fun updateExistingReceipt(requestId: String, transform: (SendReceipt) -> SendReceipt): Boolean {
        if (requestId.isBlank()) return false
        return writeReceipt(requestId) { current -> current?.let(transform) }
    }

    suspend fun storeReceipt(receipt: SendReceipt) {
        writeReceipt(receipt.requestId) { receipt }
    }

    private suspend fun writeReceipt(requestId: String, edit: (SendReceipt?) -> SendReceipt?): Boolean {
        var updated = false
        localWrite {
            val receipt = edit(state.value.session.pendingReceipts[requestId]) ?: return@localWrite
            state.update { cur ->
                val pending = cur.session.pendingReceipts + (requestId to receipt)
                cur.copy(session = cur.session.copy(pendingReceipts = pending))
            }
            val projectReceipts = state.value.session.pendingReceipts.values.filter { it.projectId == receipt.projectId }
            repo.savePendingReceipts(receipt.projectId, projectReceipts)
            TheaterLog.i("Receipt", "receipt_saved", mapOf("requestId" to requestId, "status" to receipt.status.name))
            updated = true
        }
        return updated
    }

    suspend fun removeReceipt(receipt: SendReceipt) {
        val id = receipt.requestId
        val job = currentCoroutineContext()[Job]
        localWrite {
            val remaining = state.value.session.pendingReceipts.values.filter { it.projectId == receipt.projectId && it.requestId != id }
            // Remove the durable reconciliation record last so a partial cleanup survives a restart.
            repo.deleteSendDirectorNotes(receipt.projectId, id)
            repo.deleteSendOptions(receipt.projectId, id)
            repo.savePendingReceipts(receipt.projectId, remaining)
            TheaterLog.i("Receipt", "receipt_cleared", mapOf("requestId" to id))
            state.update { it.copy(session = it.session.copy(pendingReceipts = it.session.pendingReceipts - id)) }
            cancelOtherAutoVerifyJob(id, job)
            receiptNoteVersions.remove(id)
            receiptLorePins.remove(id)
            streamingCoordinator.clearSettledCursorIfMatches(receipt.sessionId, id)
        }
    }
}

private val verificationStatuses = setOf("completed", "interrupted", "failed", "rolled_back", "running", "accepted_incomplete", "not_found", "unknown")
