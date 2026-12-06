package com.ye.zhijiantheater.data.vault

import com.ye.zhijiantheater.data.persona.PlayerIdentityResolver
import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.model.*
import com.ye.zhijiantheater.data.network.ChatStreamEvent
import com.ye.zhijiantheater.data.network.DuplicateChatRequestException
import com.ye.zhijiantheater.data.relay.*
import com.ye.zhijiantheater.data.savecore.*
import com.ye.zhijiantheater.util.TheaterLog
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.flow.catch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
class StandaloneVaultEngine(
    private val store: StandaloneVaultStore, private val credentials: VaultRelayCredentialStore,
    private val relayClient: DirectRelayClient, private val json: Json, private val currentGateway: () -> String,
    private val drafts: VaultM2Dao,
    private val clock: () -> Long = System::currentTimeMillis,
    private val idGenerator: () -> String = { UUID.randomUUID().toString().replace("-", "") },
    private val promptReplay: VaultPromptReplayDao? = null,
    private val txRunner: VaultTransactionRunner = VaultTransactionRunner.DIRECT,
    private val cacheTelemetry: PromptCacheTelemetry = PromptCacheTelemetry(),
    effectiveIdentityResolver: PlayerIdentityResolver = { _, _ -> null },
    private val memory: EpisodeMemoryEngine? = null,
) {
    private val promptResolver = StandalonePromptResolver(store, promptReplay, txRunner, json, effectiveIdentityResolver, memory)
    private class TurnFailure(message: String) : Exception(message)
    private fun fail(message: String): Nothing = throw TurnFailure(message)
    private fun verifyGateway(gateway: String) {
        if (gateway.isBlank() || currentGateway() != gateway) fail("金库网关身份已变化")
    }

    // Only the relay worker is cancelled. The outer producer owns the partial buffer and its transaction.
    private class Handle(val project: String, val gateway: String, val requestId: String) {
        private val terminal = CompletableDeferred<Boolean>()
        fun cancel() = terminal.complete(true)
        suspend fun seal(): Boolean {
            terminal.complete(false)
            return terminal.await()
        }
        suspend fun <T : Any> read(block: suspend () -> T): T? = supervisorScope {
            if (terminal.isCompleted) return@supervisorScope null
            val worker = async { block() }
            try {
                select {
                    terminal.onAwait { null }
                    worker.onAwait { it }
                }
            } finally {
                worker.cancelAndJoin()
            }
        }
    }

    private val startupLock = kotlinx.coroutines.sync.Mutex()
    private val recoveredOwners = mutableSetOf<String>()
    suspend fun recoverInterruptedDrafts(ownerKey: String) {
        startupLock.lock()
        try {
            if (ownerKey !in recoveredOwners) {
                drafts.markStreamingDraftsInterruptedOnStartup(ownerKey, clock())
                recoveredOwners.add(ownerKey)
            }
        } finally { startupLock.unlock() }
    }

    private val active = ConcurrentHashMap<String, Handle>()
    suspend fun listUsableRelays(): List<RelayProfile> {
        val gateway = currentGateway()
        if (gateway.isBlank()) return emptyList()
        val profiles = credentials.listMaskedProfiles(gateway)
        return if (gateway == currentGateway()) profiles.filter { it.enabled } else emptyList()
    }

    suspend fun hasUsableRelays() = listUsableRelays().isNotEmpty()

    suspend fun createLocalSession(projectId: String, title: String, model: String, recapText: String): CreateSessionResponse {
        val gateway = currentGateway()
        val novel = store.novel(projectId, gateway) ?: return CreateSessionResponse(error = "找不到本地书目")
        val seed = idGenerator()
        val hex = seed.replace("-", "").lowercase().take(12)
        val suffix = if (hex.matches(Regex("[0-9a-f]{12}"))) hex else
            UUID.nameUUIDFromBytes(seed.toByteArray(Charsets.UTF_8)).toString().replace("-", "").take(12)
        val id = "local_" + suffix
        val now = clock()
        val session = VaultSessionEntity(novel.bookId, id, "local", title, model, createdAtMs = now, updatedAtMs = now,
            recapSnapshot = recapText.ifBlank { novel.stopPoint }, recapVersion = novel.version, recapStoryDate = novel.storyDate)
        verifyGateway(gateway)
        store.writeSession(null, session)
        return CreateSessionResponse(true, session = UnifiedSession(id, "local", title = title, model = model,
            lastModifiedMs = now, canSend = true))
    }

    private suspend fun localSession(projectId: String, sessionId: String, gateway: String): VaultSessionEntity? =
        store.novel(projectId, gateway)?.let { store.session(it.bookId, sessionId) }?.takeIf { it.source == "local" }

    suspend fun updateLocalSession(projectId: String, sessionId: String, title: String? = null, archived: Boolean? = null,
        model: String? = null): GenericOkResponse {
        val gateway = currentGateway()
        val novel = store.novel(projectId, gateway) ?: return GenericOkResponse(error = "找不到本地书目")
        verifyGateway(gateway)
        return if (store.updateLocalSessionMeta(novel.bookId, sessionId, title, archived, model, clock())) GenericOkResponse(true)
        else GenericOkResponse(error = "找不到本地会话")
    }

    suspend fun selectLocalSwipeVariant(projectId: String, sessionId: String, msgId: String, variantId: String): SwipeSelectResponse {
        val gateway = currentGateway()
        val session = localSession(projectId, sessionId, gateway) ?: return SwipeSelectResponse(error = "找不到本地会话")
        val all = store.messages(session.bookId, sessionId)
        val choice = StandaloneSessionTreeLogic.resolveVariantSwitch(all, session.headMsgId, msgId, variantId, json)
            ?: return SwipeSelectResponse(error = "当前轮次无法切换到该变体")
        val hits = promptReplay?.let {
            val chain = StandaloneSessionTreeLogic.resolveActiveChain(all, choice.target.msgId)
            val snapshots = it.listTurnSnapshots(gateway, session.bookId, sessionId)
            val window = LocalPromptCacheLogic.buildReplayWindow(chain, snapshots, json)
            if (window.hasLegacyUserPrefix) window.lastHitTurns(store.loreLastHitTurns(session.bookId, sessionId))
            else window.branchLastHitTurns
        }
        verifyGateway(gateway)
        store.writeSession(session, session.copy(headMsgId = choice.target.msgId, updatedAtMs = clock()), lastHitTurns = hits)
        return choice.response
    }
    suspend fun readStandaloneTheater(projectId: String, sessionId: String?, source: String?, limit: Int): TheaterResponse? {
        val gateway = currentGateway().takeIf { it.isNotBlank() } ?: return null
        val novel = store.novel(projectId, gateway) ?: return null
        val sessions = store.sessions(novel.bookId).sortedByDescending { it.updatedAtMs }
        val selected = VaultReadModelMapper.activeSession(sessions, sessionId, source)
        if (!sessionId.isNullOrBlank() && selected == null) return null
        val radar = selected?.takeIf { it.source == "local" }?.let { store.loreLastHitTurns(novel.bookId, it.sessionId) }.orEmpty()
        return VaultReadModelMapper.toOfflineTheater(novel, store.lore(novel.bookId), sessions, sessionId, source,
            { store.messages(novel.bookId, it) }, store.assets(novel.bookId), json, limit, true, radar,
            promptResolver.identity(gateway, novel))
            .takeIf { currentGateway() == gateway }
    }

    fun cancelLocalStream(sessionId: String) = GenericOkResponse(active[sessionId]?.cancel() == true)

    suspend fun getLocalRequestStatus(projectId: String, sessionId: String, requestId: String): RequestStatusResponse {
        val owner = currentGateway()
        recoverInterruptedDrafts(owner)
        val book = store.novel(projectId, owner)
        fun isRunningHere() =
            active[sessionId]?.let { it.gateway == owner && it.requestId == requestId && it.project == projectId } == true
        suspend fun hasCompleted(bookId: String) =
            store.messages(bookId, sessionId).any { !it.tombstone && it.role == "assistant" && it.requestId == requestId }
        val status = when {
            book == null -> "failed"
            hasCompleted(book.bookId) -> "completed"
            isRunningHere() -> "running"
            drafts.findDraft(owner, book.bookId, sessionId, requestId)?.let {
                StandaloneTurnErrorLogic.settleStrandedStreamingDraft(drafts, it, clock(), ::isRunningHere)
            } == true -> "interrupted"
            isRunningHere() -> "running"
            hasCompleted(book.bookId) -> "completed"
            else -> "failed"
        }
        return RequestStatusResponse(ok = true, status = status, sessionId = sessionId, requestId = requestId)
    }

    private class Turn(val gateway: String, val novel: VaultNovelEntity, val session: VaultSessionEntity,
        val all: List<VaultMessageEntity>, val model: String, val requestId: String, val mode: String,
        val credential: ResolvedRelayCredential, val modelId: String, val start: Long) {
        val chain = StandaloneSessionTreeLogic.resolveActiveChain(all, session.headMsgId)
        val bookId get() = novel.bookId
        val sessionId get() = session.sessionId
        fun request(
            system: String,
            turns: List<DirectRelayTurn>,
            systemPromptModeOverride: String? = null,
            cacheContext: DirectRelayCacheContext = DirectRelayCacheContext(ownerKey = gateway, explicitOptionalFields = emptySet()),
        ) = DirectRelayRequest(
            credential.profile, modelId, system, turns,
            systemPromptModeOverride = systemPromptModeOverride,
            cacheContext = cacheContext,
        )
    }

    private suspend fun prepare(
        projectId: String, sessionId: String, gateway: String, model: String?, id: String, mode: String,
        recoveryDraftModel: String? = null,
    ): Turn {
        verifyGateway(gateway)
        val novel = store.novel(projectId, gateway) ?: fail("找不到当前网关的本地书目")
        val session = store.session(novel.bookId, sessionId)?.takeIf { it.source == "local" } ?: fail("需要本地会话")
        val all = store.messages(novel.bookId, sessionId)
        if (all.any { !it.tombstone && it.role == "assistant" && it.requestId == id }) {
            throw DuplicateChatRequestException("ALREADY_PROCESSED", sessionId, id, "请求已处理")
        }
        val profiles = credentials.listMaskedProfiles(gateway)
        val selection = if (recoveryDraftModel != null) {
            StandaloneTurnErrorLogic.resolveRecoveryModel(model, session.model, recoveryDraftModel, profiles)
        } else {
            model?.takeIf(String::isNotBlank) ?: session.model
        }
        val (profileId, modelId) = parseRelayModelId(selection) ?: fail("请选择有效的中转模型")
        val profile = profiles.find { it.id == profileId && it.enabled } ?: fail("中转配置不可用")
        val key = credentials.decryptApiKey(profileId, gateway)?.takeIf(String::isNotBlank) ?: fail("中转凭据不可用")
        requireSafeRelayTarget(modelId, profile.baseUrl, key)
        if (profile !in credentials.listMaskedProfiles(gateway)) fail("中转配置已变化")
        verifyGateway(gateway)
        return Turn(gateway, novel, session, all, selection, id, mode, ResolvedRelayCredential(profile, key), modelId, clock())
    }

    fun streamLocalTurn(projectId: String, sessionId: String, message: String, model: String? = null, requestId: String? = null,
        directorNotes: List<String> = emptyList(), mode: String = "normal", targetMsgId: String? = null,
        targetUserMsgId: String? = null): Flow<ChatStreamEvent> =
        stream(projectId, sessionId, message, model, requestId, directorNotes, mode, targetMsgId, targetUserMsgId, null)

    fun continueInterruptedDraft(projectId: String, sessionId: String, requestId: String, modelOverride: String? = null) =
        stream(projectId, sessionId, "", modelOverride, requestId, emptyList(), "", null, null, Recovery.CONTINUE)
    fun retryInterruptedDraft(projectId: String, sessionId: String, requestId: String, modelOverride: String? = null) =
        stream(projectId, sessionId, "", modelOverride, requestId, emptyList(), "", null, null, Recovery.RETRY)
    suspend fun findActiveDraft(projectId: String, sessionId: String): VaultTurnDraftEntity? {
        val owner = currentGateway()
        val book = store.novel(projectId, owner) ?: return null
        recoverInterruptedDrafts(owner)
        return StandaloneTurnErrorLogic.findAndPruneActiveDraft(drafts, promptReplay, txRunner, store, owner, book.bookId, sessionId)
    }

    suspend fun dismissInterruptedDraft(projectId: String, sessionId: String, requestId: String): Boolean {
        val owner = currentGateway()
        val book = store.novel(projectId, owner) ?: return false
        recoverInterruptedDrafts(owner)
        return deleteInterruptedDraft(owner, book.bookId, sessionId, requestId)
    }

    private suspend fun deleteInterruptedDraft(owner: String, bookId: String, sessionId: String, requestId: String): Boolean =
        StandaloneTurnErrorLogic.deleteDraftWithSnapshot(drafts, promptReplay, txRunner, owner, bookId, sessionId, requestId)
    private enum class Recovery { CONTINUE, RETRY }
    private fun stream(projectId: String, sessionId: String, message: String, model: String?, requestId: String?,
        directorNotes: List<String>, mode: String, targetMsgId: String?, targetUserMsgId: String?, recovery: Recovery?) = channelFlow {

        val ticket = memory?.ticket()
        val handle = Handle(projectId, currentGateway(), requestId?.takeIf(String::isNotBlank) ?: "req_" + idGenerator())
        if (active.putIfAbsent(sessionId, handle) != null) {
            send(ChatStreamEvent.Error("会话已有本地生成任务", rolledBack = true))
            return@channelFlow
        }
        try {
            recoverInterruptedDrafts(handle.gateway)
            val previous = recovery?.let {
                val book = store.novel(projectId, handle.gateway) ?: fail("找不到本地书目")
                drafts.findDraft(handle.gateway, book.bookId, sessionId, handle.requestId)
                    ?.takeIf { row -> row.status == "INTERRUPTED" || row.status == "CONFLICT" } ?: fail("没有可恢复的草稿")
            }
            val turn = prepare(
                projectId, sessionId, handle.gateway, model, handle.requestId, previous?.mode ?: mode, previous?.model,
            )
            val terminal = if (mode == "normal" && LocalSavePromptBuilder.isArchiveCommand(message)) {
                save(turn, handle, message) { send(it) }
            } else {
                val action = suspend { narrate(turn, handle, previous?.userText ?: message, directorNotes,
                    previous?.targetMsgId ?: targetMsgId, previous?.targetUserMsgId ?: targetUserMsgId,
                    previous, recovery, ticket) { send(it) }
                }
                memory?.foreground(SessionScopeKey(turn.gateway, turn.bookId, turn.sessionId), turn.requestId,
                    requireNotNull(ticket), action)
                    ?: action()
            }
            active.remove(sessionId, handle)
            send(terminal)
        } catch (duplicate: DuplicateChatRequestException) {
            throw duplicate
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (err: Exception) {
            val rawMsg = (err as? TurnFailure)?.message ?: (err as? IOException)?.message
            val classified = DirectRelayErrorLogic.classify(err, rawMsg, fallback = "本地生成或提交失败")
            val row = store.novel(projectId, handle.gateway)?.let {
                drafts.findDraft(handle.gateway, it.bookId, sessionId, handle.requestId)
            }
            val interrupted = row?.status in setOf("INTERRUPTED", "CONFLICT")
            val rolledBack = row?.status != "STREAMING"
            StandaloneTurnErrorLogic.logTurnFailure(projectId, sessionId, handle.requestId, err, classified, interrupted)
            send(ChatStreamEvent.Error(classified.safeMessage, rolledBack = rolledBack, interruptedDraft = interrupted))
        } finally {
            active.remove(sessionId, handle)
        }
    }.flowOn(Dispatchers.IO)

    private fun node(turn: Turn, index: Int, parent: String, role: String, text: String, turnId: String,
        kind: String = "", usage: TokenUsage? = null): VaultMessageEntity {
        val now = clock()
        val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(now))
        return VaultMessageEntity(turn.bookId, turn.sessionId, "m_" + idGenerator(), orderIndex = index, parentId = parent,
            role = role, text = text, time = time, tsMs = now, sourceDevice = "android", isOoc = kind == "save" ||
                (role == "user" && turn.mode == "normal" && text.startsWith("((") && text.endsWith("))")), kind = kind,
            requestId = turn.requestId, turnId = turnId, model = turn.model, usageJson = usage?.let { json.encodeToString(it) })
    }

    private data class Draft(val context: List<VaultMessageEntity>, val user: VaultMessageEntity, val newUser: Boolean)
    private fun draft(turn: Turn, message: String, targetMsgId: String?, targetUserMsgId: String?): Draft {
        val index = (turn.all.maxOfOrNull { it.orderIndex } ?: -1) + 1
        when (turn.mode) {
            "swipe" -> {
                val target = StandaloneSessionTreeLogic.resolveSwipeTarget(turn.all, turn.session.headMsgId, targetMsgId.orEmpty())
                    ?: fail("只能重写当前链尾的剧情回复")
                return Draft(target.context, target.pairedUser, false)
            }
            "edit_last" -> {
                val target = StandaloneSessionTreeLogic.resolveEditLastTarget(turn.all, turn.session.headMsgId, targetUserMsgId.orEmpty())
                    ?: fail("只能改写当前轮的玩家末句")
                if (message.isBlank()) fail("末句为空")
                return Draft(target.context, node(turn, index, target.targetUser.parentId, "user", message, target.targetUser.turnId), true)
            }
            "normal" -> {
                if (message.isBlank()) fail("玩家输入为空")
                return Draft(turn.chain, node(turn, index, turn.chain.lastOrNull()?.msgId.orEmpty(), "user", message,
                    "turn_" + idGenerator()), true)
            }
            else -> fail("不支持的本地回合模式")
        }
    }

    private suspend fun narrate(turn: Turn, handle: Handle, message: String, notes: List<String>, targetMsgId: String?,
        targetUserMsgId: String?, previousDraft: VaultTurnDraftEntity?, recovery: Recovery?, ticket: Pair<String, Long>?,
        emit: suspend (ChatStreamEvent) -> Unit): ChatStreamEvent {
        ensureNoCredential(turn, listOf(message, targetMsgId.orEmpty(), targetUserMsgId.orEmpty(), previousDraft?.partialText.orEmpty()))
        var durable: VaultTurnDraftEntity? = null
        var writer: DraftProgressWriter? = null
        try {
            val claimed = previousDraft?.let { previous ->
                withContext(NonCancellable) { claimDraftAttempt(turn, previous).also { durable = it } }
            }
            currentCoroutineContext().ensureActive()
            if (claimed != null && claimed.expectedHeadMsgId != turn.session.headMsgId) {
                DraftProgressWriter(claimed, drafts, turn.credential.apiKey, clock, emit).conflict()
                fail("会话分支已变化")
            }
            val fresh = draft(turn, message, targetMsgId, targetUserMsgId)
            val row = claimed ?: VaultTurnDraftEntity(turn.gateway, turn.bookId, turn.sessionId, turn.requestId,
                fresh.user.turnId, 1, 0, turn.mode, targetMsgId.orEmpty(), targetUserMsgId.orEmpty(), turn.session.headMsgId,
                fresh.user.msgId, "m_" + idGenerator(), fresh.user.text, "", turn.model, "STREAMING", "", clock(),
                expectedHistoryEpoch = turn.session.historyEpoch)
            ensureNoCredential(turn, listOf(row.userText, row.partialText))
            val draft = fresh.copy(user = fresh.user.copy(msgId = row.preallocUserMsgId, turnId = row.turnId))
            val effectiveNotes = if (turn.mode == "swipe") {
                notes + "请换一种更自然细腻的画面节奏与表达重新演绎本轮，不要重复上一稿的句式。"
            } else notes
            val (resolved, snapshot, legacyHits) = promptResolver.resolveTurnPrompt(
                row, draft.context, turn.session.recapSnapshot, turn.credential.profile.systemPromptMode, effectiveNotes, claimed != null,
                story = !draft.user.isOoc,
            )
            ensureNoCredential(turn, listOf(resolved.systemPrompt) + resolved.turns.map { it.content })
            if (claimed == null) {
                withContext(NonCancellable) {
                    if (!beginDraftWithSnapshot(row, snapshot)) fail("请求已存在或会话已变化")
                    durable = row
                }
                currentCoroutineContext().ensureActive()
            } else if (snapshot != null) {
                txRunner.run {
                    val owned = drafts.findDraft(row.ownerKey, row.bookId, row.sessionId, row.requestId)
                    if (owned == null || owned.attempt != row.attempt || owned.status != "STREAMING") fail("草稿已被接管")
                    if (drafts.session(row.bookId, row.sessionId)?.historyEpoch != row.expectedHistoryEpoch) fail("历史已修订")
                    promptReplay?.upsertDraftSnapshot(snapshot)
                }
            }
            val progress = DraftProgressWriter(row, drafts, turn.credential.apiKey, clock, emit, recovery == Recovery.RETRY, turn.model)
            writer = progress
            return generate(turn, handle, draft, resolved, legacyHits, targetMsgId, progress, recovery, ticket, emit)
        } catch (failure: Exception) {
            val rawMsg = (failure as? TurnFailure)?.message ?: (failure as? IOException)?.message
            withContext(NonCancellable) {
                StandaloneTurnErrorLogic.settleFailedDraft(
                    drafts, promptReplay, txRunner, durable, writer, turn.credential.apiKey, clock, emit,
                    previousDraft != null, failure, rawMsg,
                )
            }
            throw failure
        }
    }

    private suspend fun beginDraftWithSnapshot(
        row: VaultTurnDraftEntity, snapshot: VaultPromptDraftSnapshotEntity?,
    ): Boolean = txRunner.run {
        if (!drafts.beginDraft(row)) return@run false
        snapshot?.let { promptReplay?.upsertDraftSnapshot(it) }
        true
    }

    private suspend fun claimDraftAttempt(turn: Turn, row: VaultTurnDraftEntity) =
        StandaloneTurnErrorLogic.claimRecovery(drafts, promptReplay, txRunner, row, turn.session, clock())

    private suspend fun generate(
        turn: Turn, handle: Handle, draft: Draft, resolved: ResolvedTurnPrompt, legacyHits: Map<String, Int>,
        targetMsgId: String?, progress: DraftProgressWriter, recovery: Recovery?, ticket: Pair<String, Long>?,
        emit: suspend (ChatStreamEvent) -> Unit,
    ): ChatStreamEvent {
        val turnNumber = draft.context.count { it.isStoryNode() && it.role == "user" } + 1
        emit(ChatStreamEvent.Session(turn.sessionId, "", draft.user.msgId, turn.model, turn.requestId, resolved.appliedNotesCount,
            mode = turn.mode, targetMsgId = targetMsgId.orEmpty()))
        if (resolved.matchedLoreCount > 0) emit(ChatStreamEvent.Status("tool", "已挂载 ${resolved.matchedLoreCount} 条世界书 · 正在入戏…"))
        val prefix = if (recovery == Recovery.RETRY) "" else progress.row.partialText
        val turns = if (prefix.isEmpty()) resolved.turns else resolved.turns +
            listOf(DirectRelayTurn("assistant", prefix), DirectRelayTurn("user", "请从断点接续正文，不要重复已有段落。"))
        val sticky = cacheTelemetry.stickyContext(turn.gateway, turn.bookId, turn.sessionId, resolved.promptVersion, resolved.layoutMode)
        val wireReq = turn.request(resolved.systemPrompt, turns, resolved.layoutMode, sticky)
        val preflight = preflightFor(turn, handle)
        verifyGateway(turn.gateway)
        memory?.verifyDispatch(progress.row, requireNotNull(ticket))
        val done = handle.read { readNarration(turn, wireReq, preflight, progress, emit) }
        val cancelled = handle.seal()
        if (cancelled) progress.flush() else progress.complete()
        val usage = done?.usage
        val body = progress.outputBody
        val missingProgress = body.isBlank() || (recovery != null && !progress.hasNewNonBlankOutput)
        if (missingProgress) {
            if (cancelled) {
                progress.interrupt("直连生成已中止")
                if (recovery == null) deleteInterruptedDraft(turn.gateway, turn.bookId, turn.sessionId, turn.requestId)
                return ChatStreamEvent.Cancelled(turn.sessionId, "")
            }
            fail("中转站返回空正文")
        }
        val index = (turn.all.maxOfOrNull { it.orderIndex } ?: -1) + if (draft.newUser) 2 else 1
        val assistant = node(turn, index, draft.user.msgId, "assistant", body, draft.user.turnId, usage = usage)
            .copy(msgId = progress.row.preallocAssistantMsgId, isOoc = draft.user.isOoc)
        val additions = if (draft.newUser) listOf(draft.user, assistant) else listOf(assistant)
        val session = advanced(turn, additions, if (draft.user.isOoc) turn.session.turns else turnNumber)
        val radar = when {
            draft.user.isOoc -> null
            promptReplay == null && resolved.injectedLoreIds.isEmpty() -> null
            promptReplay == null -> legacyHits + resolved.injectedLoreIds.associateWith { turnNumber }
            else -> resolved.effectiveLastHits + resolved.injectedLoreIds.associateWith { turnNumber }
        }
        val variants = StandaloneSessionTreeLogic.projectMessagesWithVariants(turn.all + additions, listOf(assistant), json).single().variants
        verifyGateway(turn.gateway)
        val now = clock()
        val radarState = radar?.let { LocalStateEntity("vault.lore." + turn.bookId + "." + turn.sessionId, json.encodeToString(it), now) }
        memory?.verifyDispatch(progress.row, requireNotNull(ticket))
        val committed = StandaloneTurnErrorLogic.commitDraftWithReplay(
            drafts, promptReplay, txRunner, progress.row, turn.session, session, additions, radarState,
            resolved, draft.user.msgId, assistant.msgId, draft.user.isOoc, json, now,
        )
        if (!committed) fail("草稿提交冲突")
        if (!cancelled && !draft.user.isOoc) memory?.schedule(turn.gateway, turn.bookId, turn.sessionId, turn.model)
        recordDiagnostics(preflight, usage, session.headMsgId.takeIf { done != null && !cancelled })
        return if (cancelled) ChatStreamEvent.Cancelled(turn.sessionId, body) else ChatStreamEvent.Done(turn.sessionId,
            "", assistant.msgId, body, turn.model, clock() - turn.start, usage, mode = turn.mode, activeVariantId = assistant.msgId,
            variantCount = variants.size, variants = variants)
    }

    private fun preflightFor(turn: Turn, handle: Handle, compareAgainstStory: Boolean = true) = cacheTelemetry.preparePreflight(
        turn.gateway, turn.bookId, turn.sessionId, handle.project, turn.requestId, turn.session.headMsgId, compareAgainstStory,
    )

    private fun recordDiagnostics(handle: PromptCacheTelemetry.PreflightHandle, usage: TokenUsage?, committedHead: String?,
        preserveStoryBaseline: Boolean = false) =
        StandaloneTurnErrorLogic.recordDiagnostics(cacheTelemetry, handle, usage, committedHead, preserveStoryBaseline)

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun readNarration(
        turn: Turn,
        request: DirectRelayRequest,
        observer: DirectRelayAttemptObserver,
        progress: DraftProgressWriter,
        emit: suspend (ChatStreamEvent) -> Unit,
    ): DirectRelayEvent.Done = coroutineScope {
        ensureNoCredential(turn, listOf(request.systemPrompt) + request.turns.map { it.content })
        val incoming = relayClient.streamChat(request, turn.credential.apiKey, observer)
            .catch { error ->
                val interrupted = StandaloneTurnErrorLogic.toInterruptedEvent(error, turn.credential.apiKey)
                    ?: throw error
                this.emit(interrupted)
            }.produceIn(this)
        try {
            var done: DirectRelayEvent.Done? = null
            while (done == null) {
                select<Unit> {
                    incoming.onReceiveCatching { result ->
                        val event = result.getOrThrow()
                        when (event) {
                            DirectRelayEvent.Thinking -> emit(ChatStreamEvent.Status("thinking", "正在思考…"))
                            is DirectRelayEvent.Delta -> progress.append(event.text)
                            is DirectRelayEvent.Done -> done = event
                            is DirectRelayEvent.Interrupted ->
                                throw DirectRelayFailureException(event.category, event.httpStatus, event.reason)
                        }
                    }
                    if (progress.flushable) onTimeout(progress.waitMs) { progress.flush() }
                }
            }
            requireNotNull(done)
        } finally { incoming.cancel() }
    }

    private fun ensureNoCredential(turn: Turn, texts: List<String>) {
        if ((texts + listOf(turn.model, turn.requestId)).any { it.contains(turn.credential.apiKey) }) fail("响应包含敏感凭据")
    }

    private fun advanced(turn: Turn, nodes: List<VaultMessageEntity>, turns: Int) = turn.session.copy(
        headMsgId = nodes.last().msgId, turns = turns, messageCount = turn.all.size + nodes.size,
        updatedAtMs = clock(), model = turn.model)

    private suspend fun proposal(turn: Turn, head: VaultArchiveSnapshotEntity, covered: List<SaveTurnRef>,
        observer: DirectRelayAttemptObserver, emit: suspend (ChatStreamEvent) -> Unit): SaveApplyResult.Success {
        val files = json.decodeFromString<Map<String, String>>(head.filesJson)
        if (head.rev != turn.novel.archiveRev || head.rev != SaveCore.canonicalRev(files)) fail("存档头修订校验失败")
        val archetype = BookArchetype.entries.find { it.wire == turn.novel.archetype } ?: fail("未知书目类型")
        val playerName = promptResolver.identity(turn.gateway, turn.novel)?.playerName ?: turn.novel.playerName
        val prompt = LocalSavePromptBuilder.buildSaveProposalPrompt(archetype, turn.requestId, head.rev, files, covered,
            playerName, turn.novel.heroineName)
        var instruction = prompt
        val saveEffort = StandaloneTurnErrorLogic.capSaveEffort(turn.credential.profile.reasoningEffort)
        val profile = turn.credential.profile
        val saveMaxTokens = if (profile.protocol.equals("anthropic", ignoreCase = true)) maxOf(profile.maxTokens ?: 4096, 4096) else profile.maxTokens
        repeat(2) { attempt ->
            verifyGateway(turn.gateway)
            emit(ChatStreamEvent.Status("save", if (attempt == 0) "正在生成结构化存档提案…" else "正在按校验结果修正存档提案…"))
            val request = turn.request("仅输出 SaveProposalEnvelope v1 JSON。", listOf(DirectRelayTurn("user", instruction)))
                .copy(reasoningEffortOverride = saveEffort, maxTokensOverride = saveMaxTokens)
            ensureNoCredential(turn, listOf(instruction))
            val result = relayClient.completeText(request, turn.credential.apiKey, observer)
            if (result.finishReason != null && result.finishReason != "stop") {
                fail(if (result.finishReason == "length") SaveCoreErrorCode.TRUNCATED_OUTPUT.userMessage()
                    else "中转站提前结束了存档回复，请重试")
            }
            ensureNoCredential(turn, listOf(result.text))
            emit(ChatStreamEvent.Status("save", "正在校验并写入故事存档…"))
            when (val applied = SaveCore.applySaveProposal(SaveApplyRequest(turn.bookId, archetype, files, covered,
                result.text, playerName, turn.novel.heroineName))) {
                is SaveApplyResult.Success -> {
                    if (applied.opId != turn.requestId) fail(SaveCoreErrorCode.OP_ID_CONFLICT.userMessage())
                    return applied
                }
                is SaveApplyResult.Failure -> {
                    if (attempt != 0 || applied.errorCode !in LocalSavePromptBuilder.repairable) fail(applied.errorCode.userMessage())
                    instruction = prompt + "\n\n" + LocalSavePromptBuilder.buildRepairPrompt(result.text, applied.errorCode, applied.message)
                }
            }
        }
        fail("存档校验失败")
    }

    private suspend fun save(turn: Turn, handle: Handle, command: String, emit: suspend (ChatStreamEvent) -> Unit): ChatStreamEvent {
        val covered = StandaloneSessionTreeLogic.findUnarchivedCoveredTurns(turn.chain, store.archiveSnapshots(turn.bookId))
        if (covered.none { it.role == "user" } || covered.none { it.role == "assistant" }) {
            if (handle.seal()) return ChatStreamEvent.Cancelled(turn.sessionId, "")
            return ChatStreamEvent.Done(turn.sessionId, "", "", "没有新的剧情轮次", turn.model, 0, null, archiveUpdated = false)
        }
        val head = store.archiveHead(turn.bookId) ?: fail("缺少当前头存档")
        emit(ChatStreamEvent.Session(turn.sessionId, "", "", turn.model, turn.requestId, mode = "normal"))
        val preflight = preflightFor(turn, handle, compareAgainstStory = false)
        val applied = handle.read { proposal(turn, head, covered, preflight, emit) }
        if (handle.seal() || applied == null) return ChatStreamEvent.Cancelled(turn.sessionId, "")
        ensureNoCredential(turn, applied.files.values + command + applied.envelopeJson)
        val now = clock()
        val novel = LocalSavePromptBuilder.applyArchiveMetaToNovel(turn.novel, applied.files, applied.newVersion, now, json)
        val snapshot = VaultArchiveSnapshotEntity(turn.bookId, applied.newRev, true, novel.version, json.encodeToString(applied.files),
            applied.saveId, applied.opId, applied.baseRev, covered.last().id, json.encodeToString(covered.map { it.id }), "android", now,
            envelopeJson = applied.envelopeJson, coveredTurnsJson = json.encodeToString(covered.map { SyncPushTurnItem(it.id, it.role, it.text) }))
        val index = (turn.all.maxOfOrNull { it.orderIndex } ?: -1) + 1
        val turnId = "turn_" + idGenerator()
        val user = node(turn, index, turn.chain.last().msgId, "user", command, turnId, "save")
        val summary = "已存档 · v${novel.version}"
        val assistant = node(turn, index + 1, user.msgId, "assistant", summary, turnId, "save").copy(saveSummary = novel.stopPoint)
        val nodes = listOf(user, assistant)
        verifyGateway(turn.gateway)
        if (!store.commitLocalArchiveSave(turn.bookId, applied.baseRev, novel, snapshot, advanced(turn, nodes, turn.session.turns), nodes)) {
            fail(SaveCoreErrorCode.EXTERNAL_CONFLICT.userMessage())
        }
        recordDiagnostics(preflight, null, assistant.msgId, preserveStoryBaseline = true)
        return ChatStreamEvent.Done(turn.sessionId, "", assistant.msgId, summary, turn.model, clock() - turn.start,
            null, archiveUpdated = true, archiveVersion = novel.version)
    }
}
