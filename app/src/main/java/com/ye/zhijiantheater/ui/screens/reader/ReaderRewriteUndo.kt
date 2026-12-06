package com.ye.zhijiantheater.ui.screens.reader

import com.ye.zhijiantheater.ui.TheaterViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

internal suspend fun restoreReaderRewrite(vm: TheaterViewModel, bookId: String, sessionId: String, undo: RewriteUndoSnapshot) {
    var superseded = false
    val settled = withTimeoutOrNull(10_000L) {
        val ok = ReaderRewriteLogic.awaitSettlement(
            vm.streamingLiveState, bookId, sessionId, undo, vm::activeStreamRequestId, vm::cancelStreaming,
        )
        if (!ok) {
            superseded = true
            return@withTimeoutOrNull null
        }
        vm.state.first { state ->
            val theater = state.session.theater
            theater?.project?.id != bookId || theater.activeSessionId != sessionId ||
                (!state.session.isStreaming && !state.session.isCancelling && !theater.isGenerating && state.session.swipeBusyMsgId == null)
        }
    }
    if (superseded) return
    // A disconnected task can retain an inactive cursor. Inspect its last settled chapter on timeout.
    val session = (settled ?: vm.state.value).session
    val theater = session.theater ?: return
    if (theater.project.id != bookId || theater.activeSessionId != sessionId) return
    if (session.isStreaming || session.isCancelling || theater.isGenerating || session.swipeBusyMsgId != null) {
        vm.showToast("重写尚未停止，请稍后在版本栏选择原段")
        return
    }
    val msg = theater.messages.firstOrNull { it.id == undo.msgId }
    val previous = msg?.let { ReaderRewriteLogic.previousVariant(it, undo) }
    when {
        msg != null && previous != null && previous != msg.activeVariantId -> vm.selectMessageVariant(msg, previous)
        msg?.text == undo.previousText -> vm.showToast(if (msg.variants.size < 2) "原段已保留，暂无其他变体" else "已保留原段")
        else -> vm.showToast("没有可切回的旧变体，无法恢复原段")
    }
}
