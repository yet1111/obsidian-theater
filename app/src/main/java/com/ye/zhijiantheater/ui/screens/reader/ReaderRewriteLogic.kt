package com.ye.zhijiantheater.ui.screens.reader

import com.ye.zhijiantheater.data.model.StreamingLiveState
import com.ye.zhijiantheater.data.model.TheaterMessage

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

internal object ReaderRewriteLogic {
    suspend fun awaitSettlement(
        stream: StateFlow<StreamingLiveState>,
        bookId: String,
        sessionId: String,
        undo: RewriteUndoSnapshot,
        currentRequestId: () -> String? = { null },
        stop: () -> Unit,
    ): Boolean {
        if (isSuperseded(undo, currentRequestId)) return false
        // prepare() initially publishes activity without a replacement target.
        val live = stream.first {
            !it.active || it.projectId != bookId || it.sessionId != sessionId || it.targetMsgId.isNotBlank() || it.taskId.isNotBlank()
        }
        if (isSuperseded(undo, currentRequestId)) return false
        if (!belongsToRewrite(live, bookId, sessionId, undo, currentRequestId)) return true
        if (live.active) stop()
        // The terminal frame precedes the persisted variants and chapter refresh. The owner resets the cursor after both.
        stream.first { !belongsToRewrite(it, bookId, sessionId, undo, currentRequestId) }
        return !isSuperseded(undo, currentRequestId)
    }

    private fun isSuperseded(undo: RewriteUndoSnapshot, currentRequestId: () -> String?): Boolean {
        if (undo.requestId.isBlank()) return false
        val active = currentRequestId()
        return active != null && active != undo.requestId
    }

    private fun belongsToRewrite(
        live: StreamingLiveState,
        bookId: String,
        sessionId: String,
        undo: RewriteUndoSnapshot,
        currentRequestId: () -> String?,
    ): Boolean = !isSuperseded(undo, currentRequestId) && live.projectId == bookId && live.sessionId == sessionId &&
        live.mode == "swipe" && live.targetMsgId == undo.msgId

    fun previousVariant(msg: TheaterMessage, undo: RewriteUndoSnapshot): String? {
        if (msg.id != undo.msgId) return null
        val variants = msg.variants
        return variants.firstOrNull { undo.previousVariantId.isNotBlank() && it.id == undo.previousVariantId }?.id
            ?: variants.firstOrNull { it.text == undo.previousText }?.id?.takeIf(String::isNotBlank)
    }
}
