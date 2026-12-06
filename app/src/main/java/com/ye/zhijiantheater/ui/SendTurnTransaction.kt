package com.ye.zhijiantheater.ui

import com.ye.zhijiantheater.util.TheaterLog
import com.ye.zhijiantheater.data.workspace.AppEdition
import com.ye.zhijiantheater.data.StreamSendOptions
import com.ye.zhijiantheater.data.model.*
import com.ye.zhijiantheater.data.network.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.update
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** All POST variants differ only in this immutable transaction specification. */
internal data class StreamTurnSpec(
    val receipt: SendReceipt,
    val notes: List<String> = emptyList(),
    val clearDraft: Boolean = false,
    val mode: String = "normal",
    val targetMsgId: String? = null,
    val targetUserMsgId: String? = null,
    val modelOverride: String? = null,
    val reservedRequestId: String? = null,
    val initialStatus: String = "",
    val statusPrefix: String = "",
    val keepActiveOnDone: Boolean = false,
    val applyAnswerToTheater: Boolean = true,
    val createSessionIfBlank: Boolean = true,
    val showOptimisticBubble: Boolean = true,
)

internal sealed interface StreamTurnOutcome {
    data class Completed(
        val receipt: SendReceipt,
        val doneText: String,
        val archiveUpdated: Boolean?,
        val archiveVersion: Int?,
        val cancelled: Boolean,
    ) : StreamTurnOutcome

    data class Failed(val receipt: SendReceipt, val message: String) : StreamTurnOutcome
    data object Rejected : StreamTurnOutcome
}

/** One instance owns the reservation, optimistic changes and settlement of a single POST. */
internal class SendTurnTransaction(
    host: TheaterCoordinatorHost,
    private val repo: SendGatewayPort,
    private val streaming: StreamingCoordinator,
    private val receipts: ReceiptSyncCoordinator,
    private val spec: StreamTurnSpec,
) : TheaterCoordinatorHost by host {
    private val useMacMonitor = state.value.connection.let {
        AppEdition.allowMacGateway && !it.standaloneMode && !it.isLocalWorkspace && !spec.receipt.sessionId.startsWith("local_")
    }
    private val sendNav = navigationId
    private val draftAtSend = composerText.value
    private val draftRevision = draftVersion
    private val original = state.value.session.theater
    private val heroine = original?.heroineName.orEmpty()
    private val status = spec.initialStatus.ifBlank { "${heroine.ifBlank { "她" }}正在构思…" }
    private val model = spec.modelOverride ?: effectiveModel()
    private val consumedPins = receipts.receiptLorePins[spec.receipt.requestId]
        ?.takeIf { it.first == sendNav && activeProjectId == spec.receipt.projectId }
        ?.let { state.value.director.pinnedLoreCardIds.intersect(it.second) }.orEmpty()
    private var clearedDraftRevision: Long? = null
    private var receipt = spec.receipt.copy(status = SendReceiptStatus.SENDING, errorDetail = "")
    private var serverAcked = false
    private var terminalEvent: ChatStreamEvent? = null
    private val serverTerminal get() = terminalEvent != null
    private var outcome: StreamTurnOutcome = StreamTurnOutcome.Rejected
    private val localSettled get() = outcome is StreamTurnOutcome.Completed

    suspend fun execute(afterDone: (suspend (StreamTurnOutcome.Completed) -> Unit)?): StreamTurnOutcome {
        try {
            prepare()
            collect()
            val completed = outcome as? StreamTurnOutcome.Completed
            if (completed != null && !completed.cancelled) afterDone?.invoke(completed)
        } catch (ce: CancellationException) {
            withContext(NonCancellable) {
                finishGeneration(receipt.projectId, receipt.sessionId)
                if (!serverTerminal || !localSettled && terminalEvent !is ChatStreamEvent.Error) {
                    receipts.markForVerification(receipt.requestId, "连接已中止，请核验服务端状态")
                }
            }
            throw ce
        } catch (duplicate: DuplicateChatRequestException) {
            handleDuplicate(duplicate)
        } catch (failure: Exception) {
            handleFailure(failure)
        } finally {
            try {
                if (spec.mode == "edit_last" && receipt.status != SendReceiptStatus.FAILED_RETRYABLE) {
                    state.update { cur ->
                        if (cur.session.editingLastUserMsgId == spec.targetUserMsgId) {
                            cur.copy(session = cur.session.copy(editingLastUserMsgId = null))
                        } else cur
                    }
                }
                val refresh = terminalEvent is ChatStreamEvent.Cancelled ||
                    terminalEvent is ChatStreamEvent.Done && spec.applyAnswerToTheater
                if (refresh && isSessionVisible(receipt.projectId, receipt.sessionId)) {
                    refreshSettledSession()
                }
            } finally {
                try {
                    if (useMacMonitor) stopMonitor(receipt.sessionId)
                } finally {
                    receipts.control.resetStream(receipt.requestId, preserveBuffer = !serverTerminal)
                    recomputeSearch()
                }
            }
        }
        return outcome
    }

    private suspend fun refreshSettledSession() {
        try {
            val source = if (receipt.sessionId.startsWith("local_")) "local" else "app"
            loadTheaterInternal(receipt.projectId, receipt.sessionId, source, silent = true)
        } catch (ce: CancellationException) {
            throw ce
        } catch (failure: Exception) {
            emitEffect(TheaterEffect.ShowToast("章节刷新失败：${failure.message}"))
        }
    }

    private suspend fun prepare() {
        receipts.recordReceiptMeta(receipt)
        state.update {
            it.copy(
                session = it.session.copy(isCancelling = false),
                director = it.director.copy(pinnedLoreCardIds = it.director.pinnedLoreCardIds - consumedPins),
            )
        }
        emitEffect(TheaterEffect.CloseActionDock)
        streaming.prepare(receipt.projectId, receipt.sessionId, status)
        localWrite {
            repo.saveSendDirectorNotes(receipt.projectId, receipt.requestId, spec.notes)
            val options = StreamSendOptions(spec.mode, spec.targetMsgId, spec.targetUserMsgId, model)
            repo.saveSendOptions(receipt.projectId, receipt.requestId, options)
        }
        receipts.storeReceipt(receipt)
        if (receipt.sessionId.isBlank() && spec.createSessionIfBlank) createFirstSession()
        if (spec.clearDraft && isViewingTurn() && composerText.value == draftAtSend && draftVersion == draftRevision) {
            updateComposerText("")
            clearedDraftRevision = draftVersion
        }
        if (spec.showOptimisticBubble && isViewingTurn()) showOptimisticBubble()
        if (spec.clearDraft && activeProjectId == receipt.projectId) persistVisibleProject()
        recomputeSearch()
        if (useMacMonitor) startMonitor(heroine, receipt.sessionId)
    }

    private suspend fun createFirstSession() {
        val created = repo.createSession(receipt.projectId, model = model)
        val session = created.session
        if (!created.ok || session == null) throw IOException(created.error ?: "开启新局失败")
        receipt = receipt.copy(sessionId = session.id)
        receipts.storeReceipt(receipt)
        streaming.updateSessionId(session.id)
        val selection = SessionNavigationLogic.createdSession(
            sendNav, navigationId, receipt.projectId, activeProjectId, session.id, source = session.source,
        ) ?: return
        desiredSessionId = selection.sessionId
        desiredSource = selection.source
        state.update { it.copy(session = it.session.copy(loadedMessageLimit = 80)) }
        loadTheaterInternal(receipt.projectId, selection.sessionId, selection.source, silent = true)
    }

    private fun isViewingTurn() = sendNav == navigationId && isSessionVisible(receipt.projectId, receipt.sessionId)

    private fun showOptimisticBubble() {
        if (spec.mode == "swipe") return
        state.update { cur ->
            val th = cur.session.theater ?: return@update cur
            val messages = if (spec.mode == "edit_last") {
                th.messages.map { if (it.id == spec.targetUserMsgId) it.copy(text = receipt.text) else it }
            } else {
                val now = System.currentTimeMillis()
                val bubble = TheaterMessage(
                    receipt.localMsgId, "user", receipt.text, SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(now)),
                    now, isOoc = DirectorNoteComposer.isOoc(receipt.text), requestId = receipt.requestId,
                )
                th.messages.filterNot { it.id == receipt.localMsgId || it.requestId == receipt.requestId } + bubble
            }
            cur.copy(session = cur.session.copy(theater = th.copy(messages = messages)))
        }
    }

    private suspend fun collect() {
        val replaceId = spec.targetMsgId?.takeIf(String::isNotBlank)
            ?: if (spec.mode == "edit_last") TurnEditEligibility.pairedAssistantAfter(original, spec.targetUserMsgId)?.id.orEmpty() else ""
        val source = repo.streamChat(
            receipt.projectId, receipt.sessionId, receipt.text, model, receipt.requestId,
            spec.notes, spec.mode, spec.targetMsgId, spec.targetUserMsgId,
        ).onCompletion { cause ->
            if (cause == null && !serverTerminal) throw UnconfirmedSendIOException("流式连接提前结束")
        }
        streaming.collect(
            receipt.projectId, receipt.sessionId, receipt.requestId, source, spec.mode, replaceId,
            initialStatus = status, keepActiveOnComplete = spec.keepActiveOnDone,
        ) { event ->
            when (event) {
                is ChatStreamEvent.Session -> acknowledge(event.requestId, event.sessionId, event.userMsgId, event.directorNotesCount > 0)
                is ChatStreamEvent.Snapshot -> acknowledge(event.requestId, event.sessionId, null, true)
                is ChatStreamEvent.Status -> streaming.updateStatus(spec.statusPrefix + event.label)
                is ChatStreamEvent.Delta -> Unit
                is ChatStreamEvent.Done, is ChatStreamEvent.Cancelled -> {
                    terminalEvent = event
                    outcome = completeTurn(event)
                    notifyCompletion(event)
                }
                is ChatStreamEvent.Error -> {
                    terminalEvent = event
                    finishGeneration(receipt.projectId, receipt.sessionId)
                    receipt = SendReceiptStateMachine.afterError(receipt, event)
                    if (event.interruptedDraft) {
                        if (isViewingTurn()) removeOptimisticBubble()
                        receipts.settleInterruptedReceipt(receipt)
                    } else {
                        receipts.storeReceipt(receipt)
                        if (event.rolledBack) restoreTurn() else verifyUncertainSend()
                    }
                    outcome = StreamTurnOutcome.Failed(receipt, event.message)
                    emitEffect(TheaterEffect.ShowToast(event.message))
                }
            }
        }
        if (!serverTerminal) throw UnconfirmedSendIOException("流式连接提前结束")
    }

    private suspend fun acknowledge(eventId: String, sessionId: String, userMsgId: String?, notesAccepted: Boolean) {
        if (eventId.isNotBlank() && eventId != receipt.requestId) throw UnconfirmedSendIOException("服务端请求回执不匹配")
        serverAcked = true
        val oldSid = receipt.sessionId
        receipt = receipt.copy(sessionId = sessionId.ifBlank { oldSid }, status = SendReceiptStatus.ACCEPTED)
        state.update { cur ->
            val th = cur.session.theater
            val editing = cur.session.editingLastUserMsgId.takeUnless { spec.mode == "edit_last" && it == spec.targetUserMsgId }
            val updated = if (th != null && isSessionVisible(receipt.projectId, oldSid)) {
                val messages = if (userMsgId != null && spec.mode == "normal") {
                    th.messages.map { if (it.id == receipt.localMsgId) it.copy(id = userMsgId.ifBlank { it.id }) else it }
                } else th.messages
                th.copy(activeSessionId = receipt.sessionId, messages = messages)
            } else th
            cur.copy(session = cur.session.copy(editingLastUserMsgId = editing, theater = updated))
        }
        receipts.storeReceipt(receipt)
        if (notesAccepted || receipt.attachedOneShotNote.isBlank()) receipt = consumeOneShot(receipt)
    }

    private suspend fun completeTurn(event: ChatStreamEvent): StreamTurnOutcome.Completed {
        val done = event as? ChatStreamEvent.Done
        val answer = (done?.text ?: (event as ChatStreamEvent.Cancelled).partialText).ifBlank { streaming.liveState.value.text }
        if (spec.applyAnswerToTheater && isSessionVisible(receipt.projectId, receipt.sessionId) &&
            answer.isNotBlank() && (done != null || spec.mode == "normal")
        ) {
            receipts.control.applyStreamAnswer(
                receipt.projectId, receipt.sessionId, receipt.requestId, event, answer, model, spec.mode,
                spec.targetMsgId ?: TurnEditEligibility.lastAssistant(original)?.id.orEmpty(),
            )
        }
        finishGeneration(receipt.projectId, receipt.sessionId)
        receipt = consumeOneShot(receipt)
        receipts.removeReceipt(receipt)
        return StreamTurnOutcome.Completed(receipt, answer.trim(), done?.archiveUpdated, done?.archiveVersion, done == null)
    }

    private fun notifyCompletion(event: ChatStreamEvent) {
        if (event !is ChatStreamEvent.Done) {
            emitEffect(TheaterEffect.ShowToast(if (spec.applyAnswerToTheater) "已停止生成" else "已取消存档与开新局"))
            return
        }
        if (!spec.applyAnswerToTheater) return
        if (isAppForeground() && state.value.connection.config.vibrateDone) emitEffect(TheaterEffect.TriggerLightHaptic)
        when (event.archiveUpdated) {
            true -> emitEffect(TheaterEffect.ShowToast("已同步写入存档${event.archiveVersion?.let { "（v$it）" }.orEmpty()}"))
            false -> emitEffect(TheaterEffect.ShowToast("提醒：存档文件未发生更新，请查看回复说明"))
            null -> Unit
        }
        if (!state.value.connection.standaloneMode) {
            refreshQuota(false)
            refreshUsageLedger()
        }
    }

    private suspend fun handleDuplicate(duplicate: DuplicateChatRequestException) {
        receipt = SendReceiptStateMachine.afterDuplicate(receipt, duplicate)
        try {
            receipts.storeReceipt(receipt)
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Exception) {
            TheaterLog.w("SendTurnTransaction", "duplicate_receipt_write_failed", err)
            emitEffect(TheaterEffect.ShowToast("发送记录暂未写入本地，正在核验服务端状态"))
        }
        if (duplicate.code == "IN_PROGRESS") {
            try {
                receipt = consumeOneShot(receipt)
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                TheaterLog.w("SendTurnTransaction", "duplicate_note_cleanup_failed", err)
                // Keep verification running even if local note cleanup fails.
            }
            emitEffect(TheaterEffect.ShowToast("该条消息已受理，后台仍在续写中"))
        }
        verifyUncertainSend()
        outcome = StreamTurnOutcome.Failed(receipt, duplicate.message.orEmpty())
    }

    private fun verifyUncertainSend() {
        receipts.verifyPendingSend(receipt.requestId)
        receipts.scheduleAutoVerify(receipt.requestId)
    }

    private suspend fun handleFailure(failure: Exception) {
        if (serverTerminal) {
            if (!localSettled) receipts.markForVerification(receipt.requestId, "本地发送记录待同步")
            val message = when {
                !spec.applyAnswerToTheater -> "存完档再开新局未完成：${failure.message}"
                !localSettled -> "本地发送记录待同步，将自动核验"
                else -> "回复已完成，后续同步失败：${failure.message}"
            }
            emitEffect(TheaterEffect.ShowToast(message))
        } else {
            receipt = SendReceiptStateMachine.afterException(receipt, serverAcked || failure is SseFrameLimitException, failure)
            if (receipt.status == SendReceiptStatus.FAILED_RETRYABLE) restoreTurn()
            try {
                receipts.storeReceipt(receipt)
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                TheaterLog.w("SendTurnTransaction", "failure_receipt_write_failed", err)
                emitEffect(TheaterEffect.ShowToast("发送记录暂未写入本地，请保留当前页面"))
            }
            if (failure is GatewayAuthException) {
                state.update { it.copy(route = AppRoute.PAIRING, pairingReturnRoute = null, errorMessage = failure.message) }
            }
            if (receipt.status == SendReceiptStatus.NEEDS_VERIFICATION) {
                verifyUncertainSend()
                emitEffect(TheaterEffect.ShowToast("连接曾中断，正在核验服务端状态防重发…"))
            } else {
                emitEffect(TheaterEffect.ShowToast("未送达：${failure.message ?: "请检查连接后重试"}"))
            }
        }
        val pending = state.value.session.pendingReceipts[receipt.requestId] ?: receipt
        outcome = StreamTurnOutcome.Failed(pending, failure.message.orEmpty())
    }

    private fun restoreTurn() {
        if (navigationId == sendNav && activeProjectId == receipt.projectId) {
            state.update {
                val pins = (consumedPins + it.director.pinnedLoreCardIds).take(3).toSet()
                it.copy(director = it.director.copy(pinnedLoreCardIds = pins))
            }
        }
        if (!isViewingTurn()) return
        if (spec.clearDraft && clearedDraftRevision == draftVersion && composerText.value.isBlank()) updateComposerText(draftAtSend)
        removeOptimisticBubble()
        persistVisibleProject()
    }

    private fun removeOptimisticBubble() {
        if (spec.showOptimisticBubble) {
            state.update { cur ->
                val th = cur.session.theater ?: return@update cur
                val messages = if (spec.mode == "normal") th.messages.filterNot { it.requestId == receipt.requestId }
                    else original?.messages ?: th.messages
                cur.copy(session = cur.session.copy(
                    theater = th.copy(messages = messages),
                    editingLastUserMsgId = if (spec.mode == "edit_last") spec.targetUserMsgId else cur.session.editingLastUserMsgId,
                ))
            }
        }
    }
}
