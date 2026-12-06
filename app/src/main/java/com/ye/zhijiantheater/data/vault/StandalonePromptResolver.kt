package com.ye.zhijiantheater.data.vault

import com.ye.zhijiantheater.data.persona.PlayerIdentityResolver
import com.ye.zhijiantheater.data.local.*
import kotlinx.serialization.json.Json
import java.io.IOException

internal data class TurnPromptResolution(
    val prompt: ResolvedTurnPrompt,
    val newSnapshot: VaultPromptDraftSnapshotEntity?,
    val legacyLastHits: Map<String, Int>,
)

internal class StandalonePromptResolver(
    private val store: StandaloneVaultStore,
    private val replay: VaultPromptReplayDao?,
    private val txRunner: VaultTransactionRunner,
    private val json: Json,
    val identity: PlayerIdentityResolver,
    private val memory: EpisodeMemoryEngine? = null,
) {
    private data class Inputs(
        val novel: VaultNovelEntity,
        val head: VaultArchiveSnapshotEntity?,
        val lore: List<VaultLoreEntryEntity>,
        val lastHits: Map<String, Int>,
        val session: VaultPromptSessionEntity?,
        val turns: List<VaultPromptTurnSnapshotEntity>,
        val draft: VaultPromptDraftSnapshotEntity?, val window: ReplayWindow, val delivery: EpisodeDelivery, val coreBlock: String,
    )

    suspend fun resolveTurnPrompt(
        row: VaultTurnDraftEntity, prior: List<VaultMessageEntity>, recap: String, layout: String,
        notes: List<String>, recovering: Boolean, story: Boolean = true,
    ): TurnPromptResolution {
        val inputs = txRunner.run {
            if (store.session(row.bookId, row.sessionId)?.historyEpoch != row.expectedHistoryEpoch) throw IOException("历史已修订")
            val proof = if (memory != null) StrictChainProofLogic.verify(
                store.messages(row.bookId, row.sessionId), row.expectedHeadMsgId, prior) else ChainProof.ValidEmpty
            if (recovering && proof is ChainProof.Corrupted) throw IOException("会话分支状态异常，无法恢复续传，请重新发送")
            val allow = story && proof !is ChainProof.Corrupted
            val turns = replay?.listTurnSnapshots(row.ownerKey, row.bookId, row.sessionId).orEmpty()
            val draft = replay?.findDraftSnapshot(row.ownerKey, row.bookId, row.sessionId, row.requestId)
            val safeTurns = when {
                proof is ChainProof.Corrupted -> turns.filterNot(PromptTurnPartsLogic::hasMemory)
                !story && memory != null -> turns.mapNotNull { PromptTurnPartsLogic.clean(it, true) }
                else -> turns
            }
            val window = LocalPromptCacheLogic.buildReplayWindow(prior, safeTurns, json)
            val usableDraft = draft?.takeIf { allow || it.injectedCoreStateHash.isEmpty() && it.injectedMemoryRefsJson == "[]" }
            val fresh = allow && !(recovering && usableDraft != null)
            val k = SessionScopeKey(row.ownerKey, row.bookId, row.sessionId)
            val state = if (fresh && proof is ChainProof.ValidPrefix) {
                memory?.core?.snapshot(k, proof.priorPath, proof.hashes) ?: CoreMemorySnapshot()
            } else CoreMemorySnapshot()
            val block = if (fresh && memory?.core != null) state.delivery(window.retainedCoreStateHash) else ""
            val limit = minOf(1600, 1800 - block.length - if (block.isEmpty()) 0 else 2)
            val delivery = if (fresh) memory?.recall(row, prior, window, limit, state.suppressedThreads(), proof) else null
            Inputs(
                novel = store.novel(row.bookId, row.ownerKey)?.takeIf { it.bookId == row.bookId }
                    ?: throw IOException("找不到当前网关的本地书目"),
                head = store.archiveHead(row.bookId),
                lore = store.lore(row.bookId),
                lastHits = store.loreLastHitTurns(row.bookId, row.sessionId),
                session = replay?.findPromptSession(row.ownerKey, row.bookId, row.sessionId),
                turns = safeTurns, draft = usableDraft, window = window, coreBlock = block, delivery = delivery ?: EpisodeDelivery(),
            )
        }
        if (recovering && inputs.draft != null) {
            val prompt = LocalPromptCacheLogic.resolveRecoveredTurn(
                prior, inputs.draft, inputs.turns, inputs.lastHits, json, requestedLayoutMode = layout,
            )
            return TurnPromptResolution(prompt, null, inputs.lastHits)
        }
        val files = inputs.head?.let { json.decodeFromString<Map<String, String>>(it.filesJson) }.orEmpty()
        val prompt = LocalPromptCacheLogic.resolveFreshTurn(
            inputs.novel, files, inputs.head?.rev.orEmpty(), prior, row.preallocUserMsgId, row.userText, recap,
            inputs.lore, inputs.lastHits, notes, layout, inputs.session, inputs.turns, json,
            effectiveIdentity = identity(row.ownerKey, inputs.novel),
            memory = inputs.delivery, window = inputs.window, coreBlock = inputs.coreBlock, recordParts = memory != null,
        )
        val snapshot = replay?.let {
            prompt.toDraftSnapshot(row.ownerKey, row.bookId, row.sessionId, row.requestId, row.preallocUserMsgId, json, row.updatedAtMs)
        }
        return TurnPromptResolution(prompt, snapshot, inputs.lastHits)
    }
}
