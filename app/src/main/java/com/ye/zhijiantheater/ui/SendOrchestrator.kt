package com.ye.zhijiantheater.ui

import com.ye.zhijiantheater.data.model.*
import com.ye.zhijiantheater.data.network.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.util.UUID

internal class SendOrchestrator(
    private val host: TheaterCoordinatorHost,
    private val repo: SendGatewayPort,
    private val streamingCoordinator: StreamingCoordinator,
    private val receipts: ReceiptSyncCoordinator,
    createBlankSession: (Boolean, String) -> Unit = { _, _ -> },
) : TheaterCoordinatorHost by host, StreamTurnControl by receipts.control {
    override val currentStreamRequestId: String? get() = receipts.control.currentStreamRequestId
    private val volumeSeal = VolumeSealCoordinator(host, repo, streamingCoordinator, createBlankSession, ::launchTurn, receipts.control)

    private fun launchTurn(
        spec: StreamTurnSpec,
        afterDone: (suspend (StreamTurnOutcome.Completed) -> Unit)? = null,
    ): Boolean {
        val id = spec.receipt.requestId
        if (spec.reservedRequestId != null) {
            if (spec.reservedRequestId != id || currentStreamRequestId != id) return false
        } else if (!reserveStream(id)) return false
        // Enter before returning so immediate cancellation cannot strand the reservation.
        streamJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            executeStreamTurn(spec.copy(reservedRequestId = id), afterDone)
        }
        return true
    }

    internal suspend fun executeStreamTurn(
        spec: StreamTurnSpec,
        onDoneBeforeCleanup: (suspend (StreamTurnOutcome.Completed) -> Unit)? = null,
    ): StreamTurnOutcome {
        val id = spec.receipt.requestId
        if (spec.reservedRequestId != null) {
            if (spec.reservedRequestId != id || currentStreamRequestId != id) return StreamTurnOutcome.Rejected
        } else if (!reserveStream(id)) {
            return StreamTurnOutcome.Rejected
        }
        return SendTurnTransaction(host, repo, streamingCoordinator, receipts, spec).execute(onDoneBeforeCleanup)
    }

    fun sendMessage(overrideText: String? = null) {
        val st = state.value
        val th = st.session.theater ?: return
        if (st.session.isStreaming || st.session.swipeBusyMsgId != null || currentStreamRequestId != null) {
            emitEffect(TheaterEffect.ShowToast("当前正在处理上一轮，请稍候"))
            return
        }
        val text = (overrideText ?: composerText.value).trim()
        if (text.isEmpty()) return
        val editId = st.session.editingLastUserMsgId.takeIf { overrideText == null }
        if (editId != null) {
            val edited = th.messages.firstOrNull { it.id == editId }
            if (edited == null || !TurnEditEligibility.canEditLastUser(th, edited)) {
                cancelEditLastUserMessage()
                emitEffect(TheaterEffect.ShowToast("只能编辑当前 App 章节最后一条发言"))
                return
            }
        }
        val sessionIdForCheck = if (th.canSend || editId != null) th.activeSessionId else ""
        val existingPending = st.session.pendingReceipts.values.firstOrNull {
            it.projectId == th.project.id && it.belongsToMode(st.connection.standaloneMode) &&
                (it.sessionId == sessionIdForCheck || it.sessionId.isBlank()) &&
                it.text == text
        }
        if (existingPending != null) {
            when (existingPending.status) {
                SendReceiptStatus.FAILED_RETRYABLE -> {
                    retryPendingSend(existingPending.requestId)
                }
                SendReceiptStatus.NEEDS_VERIFICATION -> {
                    val detail = if (st.connection.standaloneMode) "该条消息结果待确认，正在核验本地状态以防重复推进…"
                        else "该条消息结果待确认，正在向 Mac 核验以防重复推进…"
                    emitEffect(TheaterEffect.ShowToast(detail))
                    receipts.verifyPendingSend(existingPending.requestId)
                }
                else -> emitEffect(TheaterEffect.ShowToast("该条消息正在处理中，请稍候"))
            }
            return
        }
        val isOoc = DirectorNoteComposer.isOoc(text)
        val pinnedCards = th.lore?.cards.orEmpty().filter { it.id in st.director.pinnedLoreCardIds }
        val matchedCustom = LorebookLogic.matchLocalLore(st.director.localLoreEntries, text)
        val notes = if (isOoc) emptyList() else LorebookLogic.buildCombinedDirectorNotes(
            st.director.oneShotDirectorNote, st.director.memoryPins, pinnedCards, matchedCustom,
        )
        val requestId = newSendRequestId()
        val receipt = SendReceipt(
            requestId = requestId,
            projectId = th.project.id,
            sessionId = sessionIdForCheck,
            localMsgId = "local_$requestId",
            text = text,
            status = SendReceiptStatus.SENDING,
            attachedOneShotNote = if (isOoc) "" else st.director.oneShotDirectorNote,
        )
        if (!isOoc) receipts.recordReceiptMeta(receipt, state.value.director.pinnedLoreCardIds)
        launchTurn(
            StreamTurnSpec(
                receipt, notes, clearDraft = overrideText == null,
                mode = if (editId != null) "edit_last" else "normal", targetUserMsgId = editId,
            ),
        )
    }

    fun retryPendingSend(requestId: String) {
        val receipt = state.value.session.pendingReceipts[requestId] ?: return
        if (!receipt.belongsToMode(state.value.connection.standaloneMode)) return
        if (!SendReceiptStateMachine.canRetry(receipt.status)) {
            receipts.verifyPendingSend(requestId)
            return
        }
        if (!reserveStream(requestId)) return
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var handedOff = false
            try {
                val notes = repo.getSendDirectorNotes(receipt.projectId, requestId)
                val options = repo.getSendOptions(receipt.projectId, requestId)
                handedOff = launchTurn(
                    StreamTurnSpec(
                        SendReceiptStateMachine.retry(receipt), notes,
                        clearDraft = activeProjectId == receipt.projectId && composerText.value.trim() == receipt.text,
                        mode = options.mode, targetMsgId = options.targetMsgId, targetUserMsgId = options.targetUserMsgId,
                        modelOverride = options.model.ifBlank { null }, reservedRequestId = requestId,
                    ),
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (failure: Exception) {
                emitEffect(TheaterEffect.ShowToast("无法读取重试记录：${failure.message}"))
            } finally {
                if (!handedOff) resetStream(requestId)
            }
        }
    }

    fun cancelStreaming() {
        val sid = state.value.session.streamingSessionId
        if (sid.isBlank()) return
        if (state.value.session.isCancelling) return
        val cancelReqId = currentStreamRequestId ?: return
        streamingCoordinator.updateStatus("正在停止生成…")
        state.update { it.copy(session = it.session.copy(isCancelling = true)) }
        scope.launch {
            try {
                val res = repo.cancelChat(sid)
                if (!res.ok) {
                    state.update { it.copy(session = it.session.copy(isCancelling = false)) }
                    emitEffect(TheaterEffect.ShowToast(res.error ?: "停止请求失败，请重试"))
                    return@launch
                }
                delay(1800)
                val session = state.value.session
                if (session.isStreaming && session.streamingSessionId == sid && currentStreamRequestId == cancelReqId) {
                    streamJob?.cancelAndJoin()
                    resetStream(cancelReqId)
                    refreshTheater(silent = true)
                    state.value.session.pendingReceipts.values.filter {
                        it.sessionId == sid && it.status == SendReceiptStatus.NEEDS_VERIFICATION
                    }.forEach { receipts.verifyPendingSend(it.requestId) }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Exception) {
                state.update { it.copy(session = it.session.copy(isCancelling = false)) }
                emitEffect(TheaterEffect.ShowToast(t.message ?: "停止失败，请检查网络连接"))
            }
        }
    }

    fun sendQuickSave() {
        sendMessage("((存档))")
    }

    fun rewriteLastTurn() = swipeRegenerateLastTurn(null)

    fun swipeRegenerateLastTurn(modelOverride: String? = null) {
        val st = state.value
        val th = st.session.theater ?: return
        if (st.session.isStreaming || st.session.swipeBusyMsgId != null || th.isGenerating || currentStreamRequestId != null) return
        if (st.connection.standaloneMode && !th.canSend) return
        val last = TurnEditEligibility.lastAssistant(th) ?: run {
            emitEffect(TheaterEffect.ShowToast("还没有可重写的上一轮正文"))
            return
        }
        val requestId = newSendRequestId()
        val receipt = SendReceipt(requestId, th.project.id, th.activeSessionId, "local_$requestId", "", SendReceiptStatus.SENDING)
        launchTurn(StreamTurnSpec(receipt, mode = "swipe", targetMsgId = last.id, modelOverride = modelOverride))
    }

    fun selectMessageVariant(msg: TheaterMessage, variantId: String) {
        val st = state.value
        val th = st.session.theater ?: return
        if (st.connection.standaloneMode && !th.canSend) return
        val current = th.messages.firstOrNull { it.id == msg.id } ?: return
        if (st.session.isStreaming || th.isGenerating || st.session.swipeBusyMsgId != null || (th.activeSource != "app" && th.activeSource != "local") ||
            current.role != "assistant" || variantId == current.activeVariantId || current.variants.none { it.id == variantId }) return
        val nav = navigationId
        state.update { it.copy(session = it.session.copy(swipeBusyMsgId = msg.id)) }
        scope.launch {
            try {
                val response = repo.selectSwipeVariant(th.activeSessionId, msg.id, variantId)
                if (!response.ok) throw IOException(response.error ?: "切换版本失败")
                if ((response.sessionId.isNotBlank() && response.sessionId != th.activeSessionId) ||
                    (response.msgId.isNotBlank() && response.msgId != msg.id)) throw IOException("版本响应与当前消息不匹配")
                if (nav != navigationId || state.value.session.theater?.activeSessionId != th.activeSessionId) return@launch
                state.update { cur ->
                    val theater = cur.session.theater ?: return@update cur
                    val messages = theater.messages.map {
                        when (it.id) {
                            msg.id -> it.copy(
                                text = response.text,
                                model = response.model,
                                activeVariantId = response.activeVariantId,
                                variants = response.variants,
                            )
                            response.pairedUserMsgId -> it.copy(text = response.pairedUserText)
                            else -> it
                        }
                    }
                    cur.copy(session = cur.session.copy(theater = theater.copy(messages = messages)))
                }
                recomputeSearch()
                refreshTheater(true)
            } catch (ce: CancellationException) {
                throw ce
            } catch (failure: Exception) {
                emitEffect(TheaterEffect.ShowToast(failure.message ?: "切换版本失败"))
            } finally {
                state.update {
                    if (it.session.swipeBusyMsgId == msg.id) it.copy(session = it.session.copy(swipeBusyMsgId = null)) else it
                }
            }
        }
    }

    fun startEditLastUserMessage(msg: TheaterMessage) {
        val st = state.value
        if (st.session.isStreaming || st.session.swipeBusyMsgId != null || st.session.theater?.isGenerating == true) return
        if (st.connection.standaloneMode && st.session.theater?.canSend != true) return
        if (!TurnEditEligibility.canEditLastUser(st.session.theater, msg)) return
        val current = st.session.theater?.messages?.firstOrNull { it.id == msg.id } ?: return
        updateComposerText(current.text)
        state.update { it.copy(session = it.session.copy(editingLastUserMsgId = current.id)) }
        persistVisibleProject()
    }

    fun cancelEditLastUserMessage() {
        state.update { it.copy(session = it.session.copy(editingLastUserMsgId = null)) }
    }

    fun openRetryWithChannel(requestId: String) {
        if (state.value.session.pendingReceipts[requestId] == null) return
        emitEffect(TheaterEffect.OpenModelsSheet(state.value.relay.relays.isNotEmpty(), requestId))
    }

    fun cancelRetryWithChannel() {
        emitEffect(TheaterEffect.ClearModelsRetrySheet)
    }

    fun retryPendingSendWithModel(requestId: String, modelId: String) {
        val receipt = state.value.session.pendingReceipts[requestId] ?: return
        if (!receipt.belongsToMode(state.value.connection.standaloneMode)) return
        if (!reserveStream(requestId)) return
        if (!receipts.beginVerification(requestId)) {
            resetStream(requestId)
            return
        }
        emitEffect(TheaterEffect.CloseModelsSheet)
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var handedOff = false
            try {
                val status = repo.getRequestStatus(receipt.sessionId, receipt.requestId)
                if (!status.ok) throw IOException(status.error ?: "核验失败")
                if (status.requestId.isNotBlank() && status.requestId != requestId) throw IOException("核验请求不匹配")
                when (status.status) {
                    "running" -> {
                        handedOff = receipts.handleAcceptedStatus(consumeOneShot(receipt), status,
                            silent = false, reservedRequestId = requestId)
                    }
                    "interrupted" -> receipts.settleInterruptedReceipt(receipt)
                    "completed" -> {
                        receipts.removeReceipt(consumeOneShot(receipt))
                        if (activeProjectId == receipt.projectId) refreshTheater(true)
                    }
                    "unknown", "not_found", "failed", "rolled_back" -> {
                        val options = repo.getSendOptions(receipt.projectId, receipt.requestId)
                        val notes = repo.getSendDirectorNotes(receipt.projectId, receipt.requestId)
                        prefsMutex.withLock { bindModel(receipt.projectId, receipt.sessionId, modelId) }
                        val retry = receipt.copy(status = SendReceiptStatus.SENDING, errorDetail = "")
                        handedOff = launchTurn(
                            StreamTurnSpec(
                                retry, notes, mode = options.mode, targetMsgId = options.targetMsgId,
                                targetUserMsgId = options.targetUserMsgId, modelOverride = modelId, reservedRequestId = requestId,
                            ),
                        )
                    }
                    else -> {
                        val detail = if (status.status == "accepted_incomplete") "已受理，回复尚未完整落盘" else null
                        if (status.status == "accepted_incomplete") consumeOneShot(receipt)
                        if (receipts.updateExistingReceipt(requestId) { cur ->
                            cur.copy(status = SendReceiptStatus.NEEDS_VERIFICATION, errorDetail = detail ?: cur.errorDetail)
                        }) {
                            receipts.scheduleAutoVerify(requestId)
                            emitEffect(TheaterEffect.ShowToast("该条消息已受理或状态未明，请稍后核验，已阻止重复发送"))
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (failure: Exception) {
                emitEffect(TheaterEffect.ShowToast("无法重试：${failure.message}"))
            } finally {
                if (!handedOff) {
                    resetStream(requestId)
                    if (state.value.session.pendingReceipts[requestId]?.status == SendReceiptStatus.NEEDS_VERIFICATION) {
                        receipts.scheduleAutoVerify(requestId)
                    }
                }
                receipts.endVerification(requestId)
            }
        }
    }

    fun extractLastStoryTurn(th: TheaterResponse): String = volumeSeal.extractLastStoryTurn(th)

    fun saveArchiveAndStartNewSession(archiveOld: Boolean = true) = volumeSeal.start(archiveOld)
}

internal fun newSendRequestId(): String = "req_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(12)}"
