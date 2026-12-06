package com.ye.zhijiantheater.data.vault

import com.ye.zhijiantheater.data.cardimport.CardPostHistoryLogic
import com.ye.zhijiantheater.data.persona.EffectivePlayerIdentity
import com.ye.zhijiantheater.data.persona.PlayerPersonaPromptLogic
import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.relay.DirectRelayTurn
import com.ye.zhijiantheater.data.relay.DirectSystemPromptMode
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest

internal data class ReplayHistoryItem(
    val anchorMsgId: String,
    val role: String,
    val content: String,
    val loreIds: List<String>,
    val coveredArchiveRev: String,
    val memory: List<EpisodeRef> = emptyList(),
    val coreHash: String = "",
)

internal data class ReplayWindow(
    val turns: List<DirectRelayTurn>,
    val activeLoreIds: Set<String>,
    val trimAnchorMsgId: String,
    val retainedCoveredArchiveRev: String,
    val branchCoveredArchiveRev: String,
    val branchLastHitTurns: Map<String, Int>,
    val hasLegacyUserPrefix: Boolean,
    val activeMemory: Set<EpisodeRef> = emptySet(),
    val memoryHits: Map<EpisodeRef, Int> = emptyMap(),
    val retainedCoreStateHash: String = "",
) {
    fun lastHitTurns(legacy: Map<String, Int>): Map<String, Int> =
        if (hasLegacyUserPrefix) legacy + branchLastHitTurns else branchLastHitTurns
}

internal data class ResolvedTurnPrompt(
    val systemPrompt: String,
    val layoutMode: String,
    val promptVersion: Int,
    val staticGeminiSha256: String,
    val frozenArchiveRev: String,
    val turns: List<DirectRelayTurn>,
    val renderedUserText: String,
    val injectedLoreIds: List<String>,
    val trimAnchorMsgId: String,
    val coveredArchiveRev: String,
    val matchedLoreCount: Int,
    val effectiveLastHits: Map<String, Int>,
    val appliedNotesCount: Int,
    val memoryRefs: List<EpisodeRef> = emptyList(),
    val coreHash: String = "", val partsJson: String = "",
) {
    fun toDraftSnapshot(
        ownerKey: String,
        bookId: String,
        sessionId: String,
        requestId: String,
        parentUserMsgId: String,
        json: Json,
        nowMs: Long,
    ): VaultPromptDraftSnapshotEntity = VaultPromptDraftSnapshotEntity(
        ownerKey = ownerKey,
        bookId = bookId,
        sessionId = sessionId,
        requestId = requestId,
        promptVersion = promptVersion,
        layoutMode = layoutMode,
        frozenSystemPrompt = systemPrompt,
        staticGeminiSha256 = staticGeminiSha256,
        frozenArchiveRev = frozenArchiveRev,
        parentUserMsgId = parentUserMsgId,
        renderedUserText = renderedUserText,
        injectedLoreIdsJson = json.encodeToString(injectedLoreIds),
        injectedMemoryRefsJson = json.encodeToString(memoryRefs),
        injectedCoreStateHash = coreHash, renderedPromptPartsJson = partsJson,
        trimAnchorMsgId = trimAnchorMsgId,
        coveredArchiveRev = coveredArchiveRev,
        updatedAtMs = nowMs,
        appliedNotesCount = appliedNotesCount,
    )

    fun toPromptSession(
        ownerKey: String,
        bookId: String,
        sessionId: String,
        nowMs: Long,
    ): VaultPromptSessionEntity = VaultPromptSessionEntity(
        ownerKey = ownerKey,
        bookId = bookId,
        sessionId = sessionId,
        promptVersion = promptVersion,
        layoutMode = layoutMode,
        frozenSystemPrompt = systemPrompt,
        staticGeminiSha256 = staticGeminiSha256,
        frozenArchiveRev = frozenArchiveRev,
        updatedAtMs = nowMs,
    )

    fun toTurnSnapshot(
        ownerKey: String,
        bookId: String,
        sessionId: String,
        assistantMsgId: String,
        parentUserMsgId: String,
        json: Json,
        nowMs: Long,
    ): VaultPromptTurnSnapshotEntity = VaultPromptTurnSnapshotEntity(
        ownerKey = ownerKey,
        bookId = bookId,
        sessionId = sessionId,
        assistantMsgId = assistantMsgId,
        parentUserMsgId = parentUserMsgId,
        promptVersion = promptVersion,
        renderedUserText = renderedUserText,
        injectedLoreIdsJson = json.encodeToString(injectedLoreIds),
        injectedMemoryRefsJson = json.encodeToString(memoryRefs),
        injectedCoreStateHash = coreHash, renderedPromptPartsJson = partsJson,
        trimAnchorMsgId = trimAnchorMsgId,
        coveredArchiveRev = coveredArchiveRev,
        updatedAtMs = nowMs,
    )
}

internal object LocalPromptCacheLogic {
    private data class VerifiedUserReplay(
        val assistantMsgId: String,
        val renderedUserText: String,
        val loreIds: List<String>,
        val coveredArchiveRev: String,
        val memory: List<EpisodeRef>, val coreHash: String,
    )

    fun sha256Hex(text: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return buildString(bytes.size * 2) {
            for (b in bytes) append("%02x".format(b.toInt() and 0xFF))
        }
    }

    internal fun decodeLoreIds(raw: String, json: Json): List<String> = try {
        json.decodeFromString<List<String>>(raw).filter(String::isNotBlank)
    } catch (invalid: IllegalArgumentException) {
        emptyList()
    }

    internal fun buildArchiveDeltaBlock(files: Map<String, String>, json: Json): String {
        val state = LocalPromptAssembler.stateObject(files, json)
        val record = files["record.md"].orEmpty().trim()
        val parts = buildList {
            if (state != null) add(LocalPromptAssembler.formatStateSnapshot(state, "### 关系状态更新"))
            if (record.isNotEmpty()) add("### 最新剧情记录\n$record")
        }
        if (parts.isEmpty()) return ""
        return "[最新剧情存档更新，请自然承接此停点与最新关系状态，严禁复述本提示]\n" + parts.joinToString("\n\n")
    }

    fun buildReplayWindow(
        prior: List<VaultMessageEntity>,
        snapshots: List<VaultPromptTurnSnapshotEntity>,
        json: Json, includeMemoryBlocks: Boolean = true,
    ): ReplayWindow {
        val story = prior.filter { it.isStoryNode() && it.text.isNotBlank() }
        val safe = if (includeMemoryBlocks) snapshots else snapshots.mapNotNull { PromptTurnPartsLogic.clean(it, true) }
        val byAssistant = safe.associateBy { it.assistantMsgId }
        val userReplays = mutableMapOf<String, VerifiedUserReplay>()
        val branchHits = mutableMapOf<String, Int>()
        val memoryHits = mutableMapOf<EpisodeRef, Int>()
        var branchAnchor = ""
        var branchCoveredRev = ""
        var userTurnCount = 0

        for (i in story.indices) {
            val node = story[i]
            if (node.role != "user") continue
            userTurnCount++
            val next = story.getOrNull(i + 1)
            val snap = if (next != null && next.role == "assistant" && next.parentId == node.msgId) {
                byAssistant[next.msgId]?.takeIf { it.parentUserMsgId == node.msgId }
            } else null
            if (snap != null) {
                val loreIds = decodeLoreIds(snap.injectedLoreIdsJson, json)
                val refs = decodeMemoryRefs(snap.injectedMemoryRefsJson, json)
                refs.forEach { memoryHits[it] = userTurnCount }
                userReplays[node.msgId] = VerifiedUserReplay(
                    assistantMsgId = snap.assistantMsgId,
                    renderedUserText = snap.renderedUserText,
                    loreIds = loreIds,
                    coveredArchiveRev = snap.coveredArchiveRev,
                    memory = refs, coreHash = snap.injectedCoreStateHash,
                )
                loreIds.forEach { branchHits[it] = userTurnCount }
                if (snap.trimAnchorMsgId.isNotBlank()) branchAnchor = snap.trimAnchorMsgId
                if (snap.coveredArchiveRev.isNotBlank()) branchCoveredRev = snap.coveredArchiveRev
            }
        }

        val merged = ArrayDeque<ReplayHistoryItem>()
        val root = story.firstOrNull()
        if (root?.role == "assistant" && root.kind == CARD_GREETING_KIND) {
            merged.addLast(ReplayHistoryItem(root.msgId, "user", "请呈现本书开场。", emptyList(), ""))
        }
        for (node in story) {
            val replay = if (node.role == "user") userReplays[node.msgId] else null
            val text = when {
                replay != null -> replay.renderedUserText
                node.role == "assistant" && userReplays[node.parentId]?.assistantMsgId == node.msgId -> node.text
                else -> node.text.trim()
            }
            val loreIds = replay?.loreIds.orEmpty()
            val rev = replay?.coveredArchiveRev.orEmpty()
            if (merged.lastOrNull()?.role == node.role) {
                val prev = merged.removeLast()
                merged.addLast(
                    prev.copy(
                        content = prev.content + "\n\n" + text,
                        loreIds = prev.loreIds + loreIds,
                        memory = prev.memory + replay?.memory.orEmpty(),
                        coreHash = replay?.coreHash.orEmpty().ifEmpty { prev.coreHash },
                        coveredArchiveRev = rev.ifBlank { prev.coveredArchiveRev },
                    ),
                )
            } else {
                merged.addLast(ReplayHistoryItem(node.msgId, node.role, text, loreIds, rev, replay?.memory.orEmpty(),
                    replay?.coreHash.orEmpty()))
            }
        }
        while (merged.firstOrNull()?.role == "assistant") merged.removeFirst()

        val items = merged.toList()
        val retained = trimHistoryWindow(items, branchAnchor)
        return ReplayWindow(
            retainedCoreStateHash = retained.lastOrNull { it.coreHash.isNotBlank() }?.coreHash.orEmpty(),
            turns = retained.map { DirectRelayTurn(it.role, it.content) },
            activeMemory = retained.flatMapTo(hashSetOf()) { it.memory },
            memoryHits = memoryHits,
            activeLoreIds = retained.flatMapTo(linkedSetOf()) { it.loreIds },
            trimAnchorMsgId = retained.firstOrNull()?.anchorMsgId.orEmpty(),
            retainedCoveredArchiveRev = retained.lastOrNull { it.coveredArchiveRev.isNotBlank() }?.coveredArchiveRev.orEmpty(),
            branchCoveredArchiveRev = branchCoveredRev,
            branchLastHitTurns = branchHits,
            hasLegacyUserPrefix = story.firstOrNull { it.role == "user" }?.let { it.msgId !in userReplays } == true,
        )
    }

    private fun trimHistoryWindow(items: List<ReplayHistoryItem>, anchorMsgId: String): List<ReplayHistoryItem> {
        if (items.isEmpty()) return emptyList()
        val anchorIdx = if (anchorMsgId.isNotBlank()) items.indexOfFirst { it.anchorMsgId == anchorMsgId } else -1
        if (anchorIdx >= 0) {
            val slice = items.drop(anchorIdx)
            var start = 0
            var chars = slice.sumOf { it.content.length.toLong() }
            val overBudget = chars > LocalPromptAssembler.MAX_HISTORY_CHARS
            if (slice.size > LocalPromptAssembler.MAX_HISTORY_TURNS || overBudget) {
                while (slice.size - start > 2 &&
                    (slice.size - start > LocalPromptAssembler.MAX_HISTORY_TURNS ||
                        (overBudget && chars > LocalPromptAssembler.TARGET_HISTORY_CHARS))
                ) {
                    val drop = minOf(LocalPromptAssembler.CHUNK_STEP_TURNS, (slice.size - start - 1) / 2 * 2)
                    if (drop <= 0) break
                    repeat(drop) { chars -= slice[start++].content.length }
                }
                while (slice.size - start > 1 && slice[start].role != "user") {
                    chars -= slice[start++].content.length
                }
            }
            return slice.drop(start)
        }
        var start = 0
        var chars = 0L
        for (end in items.indices) {
            chars += items[end].content.length
            val overBudget = chars > LocalPromptAssembler.MAX_HISTORY_CHARS
            while (end - start + 1 > LocalPromptAssembler.MAX_HISTORY_TURNS ||
                (overBudget && chars > LocalPromptAssembler.TARGET_HISTORY_CHARS)
            ) {
                val drop = minOf(LocalPromptAssembler.CHUNK_STEP_TURNS, (end - start - 1) / 2 * 2)
                if (drop <= 0) break
                repeat(drop) { chars -= items[start++].content.length }
            }
        }
        return items.drop(start)
    }

    fun resolveFreshTurn(
        novel: VaultNovelEntity,
        files: Map<String, String>,
        currentArchiveRev: String,
        prior: List<VaultMessageEntity>,
        currentUserMsgId: String,
        userMessage: String,
        recapSnapshot: String,
        loreEntries: List<VaultLoreEntryEntity>,
        legacyLastHitTurns: Map<String, Int>,
        directorNotes: List<String>,
        requestedLayoutMode: String,
        sessionSnapshot: VaultPromptSessionEntity?,
        turnSnapshots: List<VaultPromptTurnSnapshotEntity>,
        json: Json,
        effectiveIdentity: EffectivePlayerIdentity? = null,
        memory: EpisodeDelivery = EpisodeDelivery(),
        window: ReplayWindow = buildReplayWindow(prior, turnSnapshots, json),
        coreBlock: String = "", recordParts: Boolean = false,
    ): ResolvedTurnPrompt {
        val effectiveGemini = PlayerPersonaPromptLogic.applyToGeminiMd(novel.geminiMd.orEmpty(), effectiveIdentity).trim()
        val (mainGemini, postHistory) = CardPostHistoryLogic.split(effectiveGemini)
        val staticSha = sha256Hex(mainGemini)
        val layoutMode = DirectSystemPromptMode.fromWireOrDefault(requestedLayoutMode).wire
        val latestDeliveredRev = window.branchCoveredArchiveRev.ifBlank { sessionSnapshot?.frozenArchiveRev.orEmpty() }
        val retainedVisibleRev = window.retainedCoveredArchiveRev.ifBlank { sessionSnapshot?.frozenArchiveRev.orEmpty() }
        val archiveDeltaEvicted = sessionSnapshot != null &&
            currentArchiveRev.isNotBlank() &&
            currentArchiveRev != sessionSnapshot.frozenArchiveRev &&
            latestDeliveredRev == currentArchiveRev &&
            retainedVisibleRev != currentArchiveRev
        val canReuseSession = sessionSnapshot != null &&
            sessionSnapshot.staticGeminiSha256 == staticSha &&
            sessionSnapshot.layoutMode == layoutMode &&
            !archiveDeltaEvicted

        val promptVersion: Int
        val frozenSystemPrompt: String
        val frozenArchiveRev: String
        if (canReuseSession) {
            promptVersion = sessionSnapshot.promptVersion
            frozenSystemPrompt = sessionSnapshot.frozenSystemPrompt
            frozenArchiveRev = sessionSnapshot.frozenArchiveRev
        } else {
            promptVersion = (sessionSnapshot?.promptVersion ?: 0) + 1
            frozenSystemPrompt = LocalPromptAssembler.systemPrefix(novel, files, json, effectiveIdentity)
            frozenArchiveRev = currentArchiveRev
        }

        val effectiveCoveredSoFar = if (canReuseSession) retainedVisibleRev.ifBlank { frozenArchiveRev } else frozenArchiveRev
        val needsArchiveDelta = canReuseSession &&
            currentArchiveRev.isNotBlank() &&
            currentArchiveRev != effectiveCoveredSoFar
        val archiveDelta = if (needsArchiveDelta) buildArchiveDeltaBlock(files, json) else ""
        val nextCoveredRev = if (needsArchiveDelta && archiveDelta.isNotBlank()) currentArchiveRev else ""

        val turnNumber = prior.count { it.isStoryNode() && it.role == "user" } + 1
        val effectiveLastHits = window.lastHitTurns(legacyLastHitTurns)
        val previousAssistant = window.turns.lastOrNull { it.role == "assistant" }?.content.orEmpty()
        val freshLore = LocalLorebookEngine.match(
            loreEntries.filterNot { it.entryId in window.activeLoreIds }, listOf(userMessage, previousAssistant.takeLast(500)),
            novel.stage, turnNumber, effectiveLastHits, json,
        )
        val parts = LocalPromptAssembler.parts(
            includeRecap = window.turns.isEmpty(),
            recapSnapshot = recapSnapshot,
            message = userMessage,
            matchedLore = freshLore,
            directorNotes = directorNotes,
            archiveDelta = archiveDelta,
            postHistoryInstructions = postHistory,
            memoryDelta = memory.text, coreBlock = coreBlock,
        )
        val renderedUserText = parts.render()
        val turns = appendUserTurn(window.turns, renderedUserText)
        val nextAnchor = window.trimAnchorMsgId.ifBlank { currentUserMsgId }
        return ResolvedTurnPrompt(
            systemPrompt = frozenSystemPrompt,
            layoutMode = layoutMode,
            promptVersion = promptVersion,
            staticGeminiSha256 = staticSha,
            frozenArchiveRev = frozenArchiveRev,
            turns = turns,
            renderedUserText = renderedUserText,
            memoryRefs = memory.refs, partsJson = if (recordParts || coreBlock.isNotEmpty()) json.encodeToString(parts) else "",
            coreHash = coreBlock.takeIf(String::isNotEmpty)?.let(::sha256Hex).orEmpty(),
            injectedLoreIds = freshLore.map { it.entryId },
            trimAnchorMsgId = nextAnchor,
            coveredArchiveRev = nextCoveredRev,
            matchedLoreCount = freshLore.size,
            effectiveLastHits = effectiveLastHits,
            appliedNotesCount = directorNotes.size,
        )
    }

    fun resolveRecoveredTurn(
        prior: List<VaultMessageEntity>,
        draftSnapshot: VaultPromptDraftSnapshotEntity,
        turnSnapshots: List<VaultPromptTurnSnapshotEntity>,
        legacyLastHitTurns: Map<String, Int>,
        json: Json,
        requestedLayoutMode: String? = null,
    ): ResolvedTurnPrompt {
        val window = buildReplayWindow(prior, turnSnapshots, json)
        val turns = appendUserTurn(window.turns, draftSnapshot.renderedUserText)
        val loreIds = decodeLoreIds(draftSnapshot.injectedLoreIdsJson, json)
        val frozenLayout = DirectSystemPromptMode.fromWireOrDefault(draftSnapshot.layoutMode).wire
        val targetLayout = requestedLayoutMode?.takeIf(String::isNotBlank)
            ?.let { DirectSystemPromptMode.fromWireOrDefault(it).wire }
            ?: frozenLayout
        val promptVersion = if (targetLayout == frozenLayout) draftSnapshot.promptVersion else draftSnapshot.promptVersion + 1
        return ResolvedTurnPrompt(
            systemPrompt = draftSnapshot.frozenSystemPrompt,
            layoutMode = targetLayout,
            promptVersion = promptVersion,
            staticGeminiSha256 = draftSnapshot.staticGeminiSha256,
            frozenArchiveRev = draftSnapshot.frozenArchiveRev,
            turns = turns,
            renderedUserText = draftSnapshot.renderedUserText,
            injectedLoreIds = loreIds,
            memoryRefs = decodeMemoryRefs(draftSnapshot.injectedMemoryRefsJson, json),
            coreHash = draftSnapshot.injectedCoreStateHash, partsJson = draftSnapshot.renderedPromptPartsJson,
            trimAnchorMsgId = draftSnapshot.trimAnchorMsgId.ifBlank { window.trimAnchorMsgId },
            coveredArchiveRev = draftSnapshot.coveredArchiveRev,
            matchedLoreCount = loreIds.size,
            effectiveLastHits = window.lastHitTurns(legacyLastHitTurns),
            appliedNotesCount = draftSnapshot.appliedNotesCount,
        )
    }

    private fun decodeMemoryRefs(raw: String, json: Json): List<EpisodeRef> = try {
        if (raw.isBlank()) emptyList() else json.decodeFromString(raw)
    } catch (invalid: IllegalArgumentException) {
        emptyList()
    }

    private fun appendUserTurn(priorTurns: List<DirectRelayTurn>, renderedUserText: String): List<DirectRelayTurn> {
        val result = priorTurns.toMutableList()
        if (result.lastOrNull()?.role == "user") {
            val prev = result.removeAt(result.lastIndex)
            result.add(prev.copy(content = prev.content + "\n\n" + renderedUserText))
        } else {
            result.add(DirectRelayTurn("user", renderedUserText))
        }
        return result
    }
}
