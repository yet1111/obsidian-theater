package com.ye.zhijiantheater.data.vault

import com.ye.zhijiantheater.data.local.LocalStateEntity
import com.ye.zhijiantheater.data.local.VaultM2Dao
import com.ye.zhijiantheater.data.local.VaultMessageEntity
import com.ye.zhijiantheater.data.local.VaultPromptReplayDao
import com.ye.zhijiantheater.data.local.VaultSessionEntity
import com.ye.zhijiantheater.data.local.VaultTurnDraftEntity
import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.data.network.ChatStreamEvent
import com.ye.zhijiantheater.data.relay.DirectRelayErrorLogic
import com.ye.zhijiantheater.data.relay.DirectRelayEvent
import com.ye.zhijiantheater.data.relay.DirectRelayFailureException
import com.ye.zhijiantheater.data.relay.DirectRelayFailureInfo
import com.ye.zhijiantheater.data.relay.parseRelayModelId
import com.ye.zhijiantheater.util.TheaterLog
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json

internal object StandaloneTurnErrorLogic {
    fun recordDiagnostics(telemetry: PromptCacheTelemetry, handle: PromptCacheTelemetry.PreflightHandle,
        usage: com.ye.zhijiantheater.data.model.TokenUsage?, head: String?, preserveStory: Boolean) {
        try {
            telemetry.recordTurnOutcome(handle, usage, head, preserveStory)
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (failure: Exception) {
            TheaterLog.w("PromptCache", "turn_diagnostics_failed")
        }
    }

    suspend fun claimRecovery(
        drafts: VaultM2Dao, replay: VaultPromptReplayDao?, tx: VaultTransactionRunner,
        row: VaultTurnDraftEntity, session: VaultSessionEntity, now: Long,
    ): VaultTurnDraftEntity = tx.run {
        val live = drafts.session(row.bookId, row.sessionId)
        if (live?.historyEpoch != session.historyEpoch || drafts.owner(row.bookId) != row.ownerKey) throw IOException("会话已变化")
        if (row.status == "CONFLICT" && row.expectedHeadMsgId != session.headMsgId) throw IOException("会话分支已变化")
        val legacy = row.expectedHistoryEpoch == -1L
        if (!legacy && row.expectedHistoryEpoch != live.historyEpoch) throw IOException("历史已修订，请重新发送")
        if (drafts.claimDraftAttempt(row.ownerKey, row.bookId, row.sessionId, row.requestId, row.attempt, legacy, now) != 1) {
            throw IOException("草稿已被接管")
        }
        val next = row.copy(attempt = row.attempt + 1, seq = 0, status = "STREAMING", errorReason = "", updatedAtMs = now)
        if (!legacy) return@run next
        replay?.deleteDraftSnapshot(row.ownerKey, row.bookId, row.sessionId, row.requestId)
        next.copy(expectedHistoryEpoch = live.historyEpoch, partialText = "").also { drafts.upsertDraft(it) }
    }

    fun shouldDiscardEmptyDraft(claimed: Boolean, failure: Throwable, currentText: String): Boolean =
        !claimed && failure !is CancellationException && currentText.isBlank()

    fun toInterruptedEvent(error: Throwable, apiKey: String): DirectRelayEvent.Interrupted? = when (error) {
        is DirectRelayFailureException ->
            DirectRelayEvent.Interrupted(error.message.orEmpty(), error.category, error.httpStatus)
        is IOException -> {
            val info = DirectRelayErrorLogic.classify(error, error.message, apiKey)
            DirectRelayEvent.Interrupted(info.safeMessage, info.category, info.httpStatus)
        }
        else -> null
    }

    fun isConfiguredEnabledModel(candidate: String, usableProfiles: List<RelayProfile>): Boolean {
        val parsed = parseRelayModelId(candidate) ?: return false
        return usableProfiles.any {
            it.enabled && it.id == parsed.first && (parsed.second == it.defaultModel || parsed.second in it.models)
        }
    }

    fun resolveRecoveryModel(
        explicitOverride: String?,
        sessionModel: String,
        draftModel: String,
        usableProfiles: List<RelayProfile>,
    ): String {
        val candidates = listOfNotNull(explicitOverride, sessionModel, draftModel)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        candidates.firstOrNull { isConfiguredEnabledModel(it, usableProfiles) }?.let { return it }
        usableProfiles.asSequence()
            .filter { it.enabled }
            .flatMap { r -> (listOf(r.defaultModel) + r.models).asSequence().map { "relay:${r.id}:$it" } }
            .firstOrNull { parseRelayModelId(it) != null }
            ?.let { return it }
        return ""
    }

    fun capSaveEffort(raw: String): String = when (raw.trim().lowercase()) {
        "medium", "high", "xhigh" -> "low"
        "off", "low", "auto" -> raw.trim().lowercase()
        else -> "auto"
    }

    fun logTurnFailure(
        projectId: String,
        sessionId: String,
        requestId: String,
        error: Throwable,
        classified: DirectRelayFailureInfo,
        interruptedDraft: Boolean,
    ) {
        TheaterLog.w("StandaloneVault", "turn_failed", error, fields = buildMap {
            put("projectId", projectId)
            put("sessionId", sessionId)
            put("requestId", requestId)
            put("category", classified.category.wire)
            if (classified.httpStatus > 0) put("httpStatus", classified.httpStatus)
            put("interruptedDraft", interruptedDraft)
        })
    }

    suspend fun settleFailedDraft(
        drafts: VaultM2Dao,
        promptReplay: VaultPromptReplayDao?,
        txRunner: VaultTransactionRunner,
        row: VaultTurnDraftEntity?,
        writer: DraftProgressWriter?,
        apiKey: String,
        clock: () -> Long,
        emit: suspend (ChatStreamEvent) -> Unit,
        claimed: Boolean,
        failure: Throwable,
        safeRawMessage: String?,
    ) {
        if (row == null) return
        try {
            val currentText = writer?.currentText ?: row.partialText
            if (shouldDiscardEmptyDraft(claimed, failure, currentText)) {
                txRunner.run {
                    if (drafts.deleteOwnedStreamingDraft(row.ownerKey, row.bookId, row.sessionId, row.requestId, row.attempt) == 1) {
                        promptReplay?.deleteDraftSnapshot(row.ownerKey, row.bookId, row.sessionId, row.requestId)
                    }
                }
                return
            }
            val latest = drafts.findDraft(row.ownerKey, row.bookId, row.sessionId, row.requestId)
            if (latest?.attempt == row.attempt && latest.status == "STREAMING") {
                val classified = DirectRelayErrorLogic.classify(failure, safeRawMessage, apiKey)
                (writer ?: DraftProgressWriter(row, drafts, apiKey, clock, emit)).interrupt(classified.safeMessage)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (settleErr: Exception) {
            // Preserve the original failure (including CancellationException) and let status verification settle any stranded row.
            failure.addSuppressed(settleErr)
            TheaterLog.w("StandaloneVault", "draft_settle_failed", settleErr, fields = mapOf("requestId" to row.requestId))
        }
    }

    suspend fun settleStrandedStreamingDraft(
        drafts: VaultM2Dao,
        row: VaultTurnDraftEntity,
        nowMs: Long,
        isStillActive: () -> Boolean,
    ): Boolean {
        if (row.status != "STREAMING") return row.status in setOf("INTERRUPTED", "CONFLICT")
        if (isStillActive()) return false
        val updated = drafts.interruptOwnedDraftAtSeq(
            row.ownerKey, row.bookId, row.sessionId, row.requestId, row.attempt, row.seq, "生成结算未完成", nowMs,
        )
        if (updated == 1) return true
        return drafts.findDraft(row.ownerKey, row.bookId, row.sessionId, row.requestId)?.status in setOf("INTERRUPTED", "CONFLICT")
    }

    suspend fun findAndPruneActiveDraft(
        drafts: VaultM2Dao,
        promptReplay: VaultPromptReplayDao?,
        txRunner: VaultTransactionRunner,
        store: StandaloneVaultStore,
        owner: String,
        bookId: String,
        sessionId: String,
    ): VaultTurnDraftEntity? = txRunner.run {
        val liveHead = store.session(bookId, sessionId)?.headMsgId
        if (liveHead != null) {
            val staleIds = LinkedHashSet(drafts.listStaleEmptyDraftRequestIds(owner, bookId, sessionId, liveHead))
            for (row in drafts.listSessionRecoverableDrafts(owner, bookId, sessionId)) {
                if (row.expectedHeadMsgId != liveHead && row.partialText.isBlank()) staleIds += row.requestId
            }
            if (staleIds.isNotEmpty()) {
                drafts.deleteStaleEmptyDrafts(owner, bookId, sessionId, liveHead)
                for (reqId in staleIds) {
                    drafts.deleteDraft(owner, bookId, sessionId, reqId)
                    promptReplay?.deleteDraftSnapshot(owner, bookId, sessionId, reqId)
                }
            }
            drafts.findActiveDraftPreferHead(owner, bookId, sessionId, liveHead)
        } else {
            drafts.findActiveDraft(owner, bookId, sessionId)
        }
    }

    suspend fun deleteDraftWithSnapshot(
        drafts: VaultM2Dao,
        promptReplay: VaultPromptReplayDao?,
        txRunner: VaultTransactionRunner,
        owner: String,
        bookId: String,
        sessionId: String,
        requestId: String,
    ): Boolean = txRunner.run {
        val deleted = drafts.deleteDraft(owner, bookId, sessionId, requestId) == 1
        if (deleted) promptReplay?.deleteDraftSnapshot(owner, bookId, sessionId, requestId)
        deleted
    }

    suspend fun commitDraftWithReplay(
        drafts: VaultM2Dao,
        promptReplay: VaultPromptReplayDao?,
        txRunner: VaultTransactionRunner,
        row: VaultTurnDraftEntity,
        expectedSession: VaultSessionEntity,
        nextSession: VaultSessionEntity,
        additions: List<VaultMessageEntity>,
        radarState: LocalStateEntity?,
        resolved: ResolvedTurnPrompt,
        userMsgId: String,
        assistantMsgId: String,
        isOoc: Boolean,
        json: Json,
        nowMs: Long,
    ): Boolean = txRunner.run {
        val supersededIds = LinkedHashSet(
            drafts.listSupersededSessionDraftIds(
                row.ownerKey, row.bookId, row.sessionId, row.requestId, row.expectedHeadMsgId,
            ),
        )
        for (item in drafts.listSessionRecoverableDrafts(row.ownerKey, row.bookId, row.sessionId)) {
            if (item.requestId != row.requestId && (item.expectedHeadMsgId == row.expectedHeadMsgId || item.partialText.isBlank())) {
                supersededIds += item.requestId
            }
        }
        if (!drafts.commitDraft(row, expectedSession, nextSession, additions, radarState)) return@run false
        for (oldId in supersededIds) {
            drafts.deleteDraft(row.ownerKey, row.bookId, row.sessionId, oldId)
            promptReplay?.deleteDraftSnapshot(row.ownerKey, row.bookId, row.sessionId, oldId)
        }
        if (promptReplay != null) {
            if (!isOoc) {
                promptReplay.upsertPromptSession(resolved.toPromptSession(row.ownerKey, row.bookId, row.sessionId, nowMs))
                promptReplay.upsertTurnSnapshot(
                    resolved.toTurnSnapshot(row.ownerKey, row.bookId, row.sessionId, assistantMsgId, userMsgId, json, nowMs),
                )
            }
            promptReplay.deleteDraftSnapshot(row.ownerKey, row.bookId, row.sessionId, row.requestId)
        }
        true
    }
}
