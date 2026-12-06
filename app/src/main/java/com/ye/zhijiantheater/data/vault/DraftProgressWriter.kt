package com.ye.zhijiantheater.data.vault

import com.ye.zhijiantheater.data.local.VaultM2Dao
import com.ye.zhijiantheater.data.local.VaultTurnDraftEntity
import com.ye.zhijiantheater.data.network.ChatStreamEvent
import com.ye.zhijiantheater.data.relay.DirectRelayFailureCategory
import com.ye.zhijiantheater.data.relay.DirectRelayFailureException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.IOException

/** A single relay collector owns this writer. Unresolved credential prefixes stay exclusively in memory. */
internal class DraftProgressWriter(
    initial: VaultTurnDraftEntity,
    private val dao: VaultM2Dao,
    private val secret: String,
    private val clock: () -> Long,
    private val emit: suspend (ChatStreamEvent) -> Unit,
    private val replaceOnFirstOutput: Boolean = false,
    private val activeModel: String = initial.model,
) {
    var row = initial
        private set
    private val filter = CredentialPrefixLogic(secret, if (replaceOnFirstOutput) "" else initial.partialText)
    private val batch = StringBuilder()
    private var hasFreshOutput = !replaceOnFirstOutput
    var hasNewNonBlankOutput = false
        private set
    val pending get() = batch.isNotEmpty()
    val flushable get() = batch.isNotEmpty() && (!replaceOnFirstOutput || hasFreshOutput || batch.isNotBlank())
    val currentText get() = if (hasFreshOutput) row.partialText + batch else batch.toString()
    val outputBody get() = if (hasFreshOutput) row.partialText else ""
    private var firstBatchMs = 0L
    val waitMs get() = if (!flushable) 350L else (350 - (monotonicMs() - firstBatchMs)).coerceAtLeast(0)
    private fun monotonicMs() = System.nanoTime() / 1_000_000

    suspend fun append(piece: String) {
        val wasFlushable = flushable
        val safe = filter.accept(piece)
        if (safe.isEmpty()) return
        batch.append(safe)
        if (!flushable) return
        if (!wasFlushable) firstBatchMs = monotonicMs()
        if (row.seq == 0 || batch.length >= 48 || waitMs == 0L) flush()
    }

    suspend fun flush() {
        if (!flushable) return
        val delta = batch.toString()
        val nextBody = if (hasFreshOutput) row.partialText + delta else delta
        ensureNoJoinedSecret(nextBody)
        val producesNonBlank = delta.isNotBlank()
        val nextModel = if ((producesNonBlank || hasNewNonBlankOutput) && activeModel.isNotBlank()) activeModel else row.model
        withContext(NonCancellable) {
            persistLocked(nextBody, "STREAMING", "", nextModel)
            hasFreshOutput = true
            if (producesNonBlank) hasNewNonBlankOutput = true
            batch.clear()
        }
        emit(ChatStreamEvent.Delta(delta))
    }

    suspend fun interrupt(reason: String = "直连生成中断") {
        val clean = reason.trim().take(220).ifEmpty { "直连生成中断" }
        val holdsOnlyRetryWhitespace = replaceOnFirstOutput && !hasFreshOutput && batch.isBlank()
        val candidate = when {
            holdsOnlyRetryWhitespace -> row.partialText
            hasFreshOutput -> row.partialText + batch
            batch.isNotEmpty() -> batch.toString()
            else -> row.partialText
        }
        val secretHit = containsSecret(candidate)
        val persisted = if (secretHit) row.partialText else candidate
        val hasEffectiveNew = !secretHit && !holdsOnlyRetryWhitespace && (hasNewNonBlankOutput || batch.isNotBlank())
        val nextModel = if (hasEffectiveNew && activeModel.isNotBlank()) activeModel else row.model
        withContext(NonCancellable) {
            persistLocked(persisted, "INTERRUPTED", clean, nextModel)
            batch.clear()
        }
    }

    suspend fun complete() {
        val tail = filter.finish()
        if (tail.isNotEmpty()) batch.append(tail)
        flush()
    }

    suspend fun conflict() = withContext(NonCancellable) {
        persistLocked(row.partialText, "CONFLICT", "会话分支已变化", row.model)
    }

    private fun containsSecret(text: String): Boolean = secret.isNotEmpty() && text.contains(secret)

    private fun ensureNoJoinedSecret(candidate: String) {
        if (containsSecret(candidate)) {
            batch.clear()
            throw DirectRelayFailureException(DirectRelayFailureCategory.INVALID_CONFIG, -1, "响应包含敏感凭据")
        }
    }

    private suspend fun persistLocked(body: String, status: String, reason: String, model: String) {
        val next = row.copy(
            seq = row.seq + 1, partialText = body, status = status, errorReason = reason,
            model = model, updatedAtMs = clock(),
        )
        if (dao.updateDraftProgressAndModel(
                row.ownerKey, row.bookId, row.sessionId, row.requestId, row.attempt,
                next.seq, next.partialText, status, reason, next.model, next.updatedAtMs,
            ) != 1
        ) throw IOException("草稿已被另一回合接管")
        row = next
    }
}
