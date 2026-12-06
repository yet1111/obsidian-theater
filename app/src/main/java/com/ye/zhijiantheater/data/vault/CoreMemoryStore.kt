package com.ye.zhijiantheater.data.vault

import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.workspace.Workspace
import com.ye.zhijiantheater.data.workspace.WorkspaceHolder
import java.util.UUID
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal class CoreMemoryStore(
    private val dao: VaultCoreEventDao, private val books: VaultDao, private val episodes: VaultEpisodeDao,
    private val replay: VaultPromptReplayDao, private val tx: VaultTransactionRunner, private val workspace: WorkspaceHolder,
    private val gate: SessionExecutionGate,
) {
    private suspend fun chapter(k: SessionScopeKey): VaultSessionEntity {
        require(Workspace.isLocalOwnerKey(k.owner) && workspace.ownerKey() == k.owner)
        require(books.findOwnedNovel(k.book, k.owner)?.bookId == k.book)
        return requireNotNull(books.findSession(k.book, k.session)?.takeIf { it.source == "local" })
    }
    private suspend fun events(k: SessionScopeKey) = dao.events(k.owner, k.book, k.session)
    private suspend fun cards(k: SessionScopeKey) = episodes.list(k.owner, k.book, k.session)
    internal suspend fun snapshot(k: SessionScopeKey, path: List<VaultMessageEntity>,
        hashes: Map<String, String> = EpisodeTree.hashes(path)): CoreMemorySnapshot {
        chapter(k)
        return CoreMemoryFoldLogic.fold(path, events(k), cards(k), hashes)
    }
    suspend fun resolveBookId(owner: String, projectIdOrBookId: String): String? =
        books.findOwnedNovel(projectIdOrBookId, owner)?.bookId

    suspend fun dossier(k: SessionScopeKey): CoreDossierState = tx.run {
        val session = chapter(k)
        val path = EpisodeTree.chain(books.listMessages(k.book, k.session), session.headMsgId)
        if (session.headMsgId.isNotBlank() && path.isEmpty()) return@run CoreDossierState.InvalidBranch
        val all = events(k)
        val anchors = path.mapTo(hashSetOf()) { it.msgId }
        if (all.none { it.anchorMsgId in anchors }) CoreDossierState.BaselineFallback
        else CoreDossierState.Live(CoreMemoryFoldLogic.fold(path, all, cards(k)))
    }

    suspend fun dossierView(owner: String, projectIdOrBookId: String, sessionId: String): CoreDossierView = tx.run {
        val novel = requireNotNull(books.findOwnedNovel(projectIdOrBookId, owner)) { "找不到当前本机书目" }
        val k = SessionScopeKey(owner, novel.bookId, sessionId)
        val session = chapter(k)
        val rows = books.listMessages(k.book, k.session)
        val path = EpisodeTree.chain(rows, session.headMsgId)
        val invalid = session.headMsgId.isNotBlank() && path.isEmpty()
        val hashes = if (invalid) emptyMap() else EpisodeTree.hashes(path)
        val headHash = hashes[session.headMsgId].orEmpty()
        val scope = CoreDossierScope(owner, k.book, sessionId, session.headMsgId, headHash, session.historyEpoch)
        val all = events(k)
        val staleManual = all.filter {
            it.origin == CoreEventOrigin.MANUAL && it.status == CoreEventStatus.STALE && it.payloadJson != null
        }.mapNotNull { row ->
            val decoded = try {
                Json.decodeFromString<CoreEventPayload>(requireNotNull(row.payloadJson))
            } catch (bad: IllegalArgumentException) {
                null
            }
            decoded?.let { CoreStaleManualItem(row, it) }
        }
        val state = when {
            invalid -> CoreDossierState.InvalidBranch
            path.isEmpty() -> CoreDossierState.BaselineFallback
            all.none { it.anchorMsgId in hashes } -> CoreDossierState.BaselineFallback
            else -> CoreDossierState.Live(CoreMemoryFoldLogic.fold(path, all, cards(k), hashes))
        }
        CoreDossierView(
            scope = scope,
            state = state,
            canEdit = !invalid && path.isNotEmpty() && !session.archived,
            emptySession = session.headMsgId.isBlank(),
            archived = session.archived,
            staleManualItems = staleManual,
        )
    }
    suspend fun editContext(k: SessionScopeKey, key: String): CoreEditContext = tx.run {
        val ticket = workspace.ticket()
        val session = chapter(k)
        val path = EpisodeTree.chain(books.listMessages(k.book, k.session), session.headMsgId)
        require(path.isNotEmpty() && !session.archived && workspace.ticket() == ticket)
        CoreEditContext(ticket, k, session.headMsgId, EpisodeTree.hash(path), session.historyEpoch,
            key, snapshot(k, path).versions[key] ?: 0)
    }

    suspend fun edit(
        ctx: CoreEditContext, category: CoreFactCategory, op: CoreEventOp, payload: CoreEventPayload?,
    ) = gate.revise(ctx.scope) {
        tx.run {
            val k = ctx.scope
            val session = chapter(k)
            val rows = books.listMessages(k.book, k.session)
            val path = EpisodeTree.chain(rows, session.headMsgId)
            require(!session.archived && path.isNotEmpty() && session.headMsgId == ctx.headMsgId && EpisodeTree.hash(path) == ctx.headHash)
            val state = snapshot(k, path)
            require(workspace.ticket() == ctx.ticket && session.historyEpoch == ctx.historyEpoch)
            require((state.versions[ctx.factKey] ?: 0) == ctx.expectedSeq && CoreKeys.valid(category, ctx.factKey))
            val prior = state.facts[ctx.factKey]
            require(op == CoreEventOp.UPSERT || prior != null && payload == null)
            if (op == CoreEventOp.RELEASE_AUTO) require(ctx.factKey in state.manualLocked)
            if (op == CoreEventOp.RESOLVE) {
                require(prior != null && !prior.removed && !prior.resolved)
                require(category in setOf(CoreFactCategory.ARRANGEMENT, CoreFactCategory.ECHO))
            }
            val value = when (op) {
                CoreEventOp.UPSERT -> requireNotNull(payload).checked(category)
                CoreEventOp.RESOLVE -> requireNotNull(prior?.value).copy(floor = null, quote = null)
                CoreEventOp.REMOVE -> prior?.value?.threadHashes()?.takeIf { it.isNotEmpty() }?.let {
                    CoreEventPayload(removedThreadHashes = it)
                }
                CoreEventOp.RELEASE_AUTO -> null
            }
            require(payload?.floor == null && payload?.quote == null)
            val seq = Math.addExact(dao.lastSeq(k.owner, k.book, k.session), 1L)
            val now = System.currentTimeMillis()
            val next = VaultCoreEventEntity(k.owner, k.book, k.session, UUID.randomUUID().toString(), ctx.headMsgId, null, null,
                ctx.headHash, seq, 0, category, ctx.factKey, op, CoreEventOrigin.MANUAL, CoreEventStatus.ACTIVE,
                value?.let { Json.encodeToString(it) }, now, now)
            var changedCards = false
            if (prior != null && op != CoreEventOp.RELEASE_AUTO) {
                val descendants = descendants(rows, prior.event.anchorMsgId)
                val lineage = path.mapTo(hashSetOf()) { it.msgId } + descendants(rows, ctx.headMsgId)
                val shared = descendants.any { it !in lineage }
                if (!shared) retire(prior.event, CoreEventStatus.USER_DELETED)
                changedCards = revokeConsumers(k, listOf(prior.event.eventId), if (shared) lineage else null)
            }
            dao.insert(listOf(next))
            books.upsertSession(session.copy(historyEpoch = Math.addExact(session.historyEpoch, 1L)))
            PromptTurnPartsLogic.revoke(replay, k, changedCards)
            check(workspace.ticket() == ctx.ticket)
        }
    }

    private fun descendants(rows: List<VaultMessageEntity>, anchor: String): Set<String> {
        val children = rows.filterNot { it.tombstone }.groupBy { it.parentId }
        val pending = ArrayDeque(listOf(anchor))
        val ids = hashSetOf<String>()
        while (pending.isNotEmpty()) {
            val id = pending.removeFirst()
            if (ids.add(id)) children[id].orEmpty().forEach { pending.addLast(it.msgId) }
        }
        return ids
    }
    private suspend fun retire(e: VaultCoreEventEntity, status: CoreEventStatus) {
        val keep = status == CoreEventStatus.STALE && e.origin == CoreEventOrigin.MANUAL
        check(dao.update(e.copy(status = status, payloadJson = e.payloadJson.takeIf { keep },
            updatedAtMs = System.currentTimeMillis())) == 1)
    }

    internal suspend fun invalidateAnchors(k: SessionScopeKey, affected: Set<String>) {
        chapter(k)
        val cards = cards(k).associateBy { it.cardId }
        for (e in events(k).filter { it.anchorMsgId in affected }) {
            val card = cards[e.episodeCardId]
            val losesParent = e.status == CoreEventStatus.USER_DELETED && card != null && card.status != EpisodeStatus.USER_DELETED &&
                !(card.humanEdited && card.extractRevision == 0L)
            if (e.status == CoreEventStatus.ACTIVE || losesParent) retire(e, CoreEventStatus.STALE)
        }
    }

    internal suspend fun revokeCard(k: SessionScopeKey, cardId: String) {
        chapter(k)
        val fromCard = events(k).filter { it.episodeCardId == cardId && it.origin == CoreEventOrigin.AUTO }
        fromCard.forEach { retire(it, CoreEventStatus.USER_DELETED) }
        revokeConsumers(k, fromCard.map { it.eventId }, null)
        dao.unlink(k.owner, k.book, k.session, cardId)
    }

    private suspend fun revokeConsumers(k: SessionScopeKey, roots: List<String>, lineage: Set<String>?): Boolean {
        val links = dao.inputs(k.owner, k.book, k.session).groupBy { it.sourceEventId }
        val derived = events(k).filter { it.origin == CoreEventOrigin.AUTO }.groupBy { it.episodeCardId }
        val byId = cards(k).associateBy { it.cardId }
        val processed = hashSetOf<String>()
        val pending = ArrayDeque(roots)
        while (pending.isNotEmpty()) {
            for (edge in links[pending.removeFirst()].orEmpty()) {
                val card = byId.getValue(edge.consumerCardId)
                if (card.status != EpisodeStatus.READY || card.humanEdited && card.extractRevision == 0L) continue
                if (lineage != null && card.endAssistantId !in lineage) continue
                if (!processed.add(card.cardId)) continue
                check(episodes.update(card.copy(status = EpisodeStatus.STALE, revision = Math.addExact(card.revision, 1L),
                    payloadJson = null, extractRevision = 0, humanEdited = false, claimToken = null, leaseUntilMs = null)) == 1)
                episodes.clearKeywords(k.owner, k.book, k.session, card.cardId)
                dao.unlink(k.owner, k.book, k.session, card.cardId)
                for (event in derived[card.cardId].orEmpty()) {
                    retire(event, CoreEventStatus.STALE)
                    pending.addLast(event.eventId)
                }
            }
        }
        return processed.isNotEmpty()
    }

    internal suspend fun publish(k: SessionScopeKey, card: VaultEpisodeEntity, operations: List<CoreOperation>, input: CoreInput) {
        chapter(k)
        val published = requireNotNull(episodes.find(k.owner, k.book, k.session, card.cardId))
        check(published.status == EpisodeStatus.READY && published.extractRevision == card.revision)
        val last = dao.lastSeq(k.owner, k.book, k.session)
        val now = System.currentTimeMillis()
        dao.insert(operations.mapIndexed { i, item ->
            VaultCoreEventEntity(k.owner, k.book, k.session, UUID.randomUUID().toString(), card.endAssistantId, card.cardId,
                card.revision, card.sourceHash, Math.addExact(last, i + 1L), item.index, item.category, item.key, item.op,
                CoreEventOrigin.AUTO, CoreEventStatus.ACTIVE, Json.encodeToString(item.payload), now, now)
        })
        dao.unlink(k.owner, k.book, k.session, card.cardId)
        dao.link(input.eventIds.map { VaultEpisodeCoreInputEntity(k.owner, k.book, k.session, card.cardId, it) })
    }

    internal suspend fun fork(k: SessionScopeKey, plan: ForkSessionPlan, cardIds: Map<String, String>) {
        chapter(k)
        val anchors = plan.messageIdMap
        val sourceRows = books.listMessages(k.book, k.session)
        val originals = EpisodeTree.hashes(EpisodeTree.chain(sourceRows, anchors.keys.last()))
        val hashes = EpisodeTree.hashes(plan.clonedMessages)
        val ids = mutableMapOf<String, String>()
        val sources = cards(k).associateBy { it.cardId }
        val copies = events(k).mapNotNull { e ->
            val anchor = anchors[e.anchorMsgId] ?: return@mapNotNull null
            if (e.status == CoreEventStatus.STALE && e.origin == CoreEventOrigin.AUTO) return@mapNotNull null
            if (e.status == CoreEventStatus.ACTIVE) require(originals[e.anchorMsgId] == e.sourceHash)
            if (e.origin == CoreEventOrigin.AUTO && e.status == CoreEventStatus.ACTIVE) {
                val source = requireNotNull(sources[e.episodeCardId])
                require(source.status == EpisodeStatus.READY && source.extractRevision == e.episodeRevision &&
                    source.endAssistantId == e.anchorMsgId && source.sourceHash == e.sourceHash)
            }
            val card = e.episodeCardId?.let { id ->
                cardIds[id] ?: if (e.status == CoreEventStatus.ACTIVE) error("分叉缺失来源卡") else return@mapNotNull null
            }
            val id = UUID.randomUUID().toString()
            ids[e.eventId] = id
            e.copy(sessionId = plan.newSession.sessionId, eventId = id, anchorMsgId = anchor, episodeCardId = card,
                sourceHash = if (e.status == CoreEventStatus.ACTIVE) hashes.getValue(anchor) else e.sourceHash)
        }
        dao.insert(copies)
        dao.link(dao.inputs(k.owner, k.book, k.session).mapNotNull { edge ->
            val card = cardIds[edge.consumerCardId] ?: return@mapNotNull null
            edge.copy(sessionId = plan.newSession.sessionId, consumerCardId = card, sourceEventId = ids.getValue(edge.sourceEventId))
        })
    }
}
