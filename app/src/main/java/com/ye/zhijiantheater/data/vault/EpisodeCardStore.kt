package com.ye.zhijiantheater.data.vault

import com.ye.zhijiantheater.data.local.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

internal class EpisodeCardStore(
    private val episodes: VaultEpisodeDao, private val books: VaultDao, private val replay: VaultPromptReplayDao,
    private val tx: VaultTransactionRunner, private val core: CoreMemoryStore? = null,
    private val gate: SessionExecutionGate = SessionExecutionGate(),
) {
    suspend fun write(card: VaultEpisodeEntity, payload: EpisodePayload?) {
        val row = card.copy(payloadJson = payload?.let { Json.encodeToString(it) })
        check(episodes.update(row) == 1)
        replaceKeywords(row, payload)
    }

    // Called by the worker after verifying the frozen inputs, inside its settlement transaction.
    suspend fun publish(k: SessionScopeKey, claim: VaultEpisodeEntity, output: CoreExtraction, input: CoreInput): Boolean {
        val count = episodes.settle(k.owner, k.book, k.session, claim.cardId, claim.revision, claim.sourceHash,
            requireNotNull(claim.claimToken), EpisodeStatus.READY, Json.encodeToString(output.episode), System.currentTimeMillis())
        if (count != 1) return false
        val published = requireNotNull(episodes.find(k.owner, k.book, k.session, claim.cardId)).copy(extractRevision = claim.revision)
        check(episodes.update(published) == 1)
        replaceKeywords(published, output.episode)
        core?.publish(k, published, output.operations, input)
        return true
    }

    suspend fun replaceKeywords(card: VaultEpisodeEntity, payload: EpisodePayload?) {
        episodes.clearKeywords(card.ownerKey, card.bookId, card.sessionId, card.cardId)
        if (card.status == EpisodeStatus.READY && payload != null) {
            episodes.insertKeywords(payload.keywords.map {
                VaultEpisodeKeywordEntity(card.ownerKey, card.bookId, card.sessionId, card.cardId, it)
            })
        }
    }

    suspend fun resolveBookId(owner: String, projectIdOrBookId: String): String? =
        books.findOwnedNovel(projectIdOrBookId, owner)?.bookId

    fun payloadOrNull(card: VaultEpisodeEntity): EpisodePayload? = card.payloadJson?.let { raw ->
        try {
            Json.decodeFromString<EpisodePayload>(raw)
        } catch (invalid: IllegalArgumentException) {
            null
        }
    }

    fun payload(card: VaultEpisodeEntity): EpisodePayload =
        Json.decodeFromString(requireNotNull(card.payloadJson))

    suspend fun evidence(owner: String, book: String, session: String, id: String): Map<String, List<String>> = tx.run {
        require(books.findOwnedNovel(book, owner)?.bookId == book)
        val card = requireNotNull(episodes.find(owner, book, session, id))
        val nodes = EpisodeTree.chain(books.listMessages(book, session), card.endAssistantId)
        val section = EpisodeTree.segment(nodes, card.startUserId, card.endAssistantId)
        if (card.status != EpisodeStatus.READY || EpisodeTree.hash(nodes) != card.sourceHash) return@run emptyMap()
        val payload = EpisodeContent.parse(requireNotNull(card.payloadJson), section)
        payload.evidence.groupBy({ section[it.floor - 1].msgId }, EpisodeEvidence::quote)
    }

    suspend fun list(owner: String, book: String, session: String): List<VaultEpisodeEntity> {
        require(books.findOwnedNovel(book, owner)?.bookId == book)
        return episodes.list(owner, book, session)
    }

    suspend fun chapterView(owner: String, projectIdOrBookId: String, session: String): EpisodeMemoryChapterView {
        val novel = requireNotNull(books.findOwnedNovel(projectIdOrBookId, owner)) { "找不到当前本机书目" }
        val bookId = novel.bookId
        val chapter = books.findSession(bookId, session)
        val rows = episodes.list(owner, bookId, session)
        val messages = if (chapter != null) books.listMessages(bookId, session) else emptyList()
        return EpisodeCardFormLogic.projectChapter(
            bookId = bookId,
            rows = rows,
            messages = messages,
            headMsgId = chapter?.headMsgId.orEmpty(),
            decodePayload = ::payloadOrNull,
        )
    }

    suspend fun modify(owner: String, book: String, sessionId: String, id: String, revision: Long, payload: EpisodePayload?) =
        if (payload == null) deleteCard(owner, book, sessionId, id, revision)
        else modifyBody(owner, book, sessionId, id, revision, payload)

    suspend fun modifyBody(owner: String, book: String, session: String, id: String, revision: Long, payload: EpisodePayload) =
        change(SessionScopeKey(owner, book, session), id, revision, payload, false)

    suspend fun deleteCard(owner: String, book: String, session: String, id: String, revision: Long) =
        change(SessionScopeKey(owner, book, session), id, revision, null, false)

    suspend fun updateKeywordsOnly(owner: String, book: String, session: String, id: String, revision: Long, payload: EpisodePayload) =
        change(SessionScopeKey(owner, book, session), id, revision, payload, true)

    private suspend fun change(k: SessionScopeKey, id: String, revision: Long, payload: EpisodePayload?, keywordsOnly: Boolean) {
        val action = suspend { changeInTransaction(k, id, revision, payload, keywordsOnly) }
        if (keywordsOnly) gate.edit(k, action) else gate.revise(k, action)
    }

    private suspend fun changeInTransaction(
        k: SessionScopeKey, id: String, revision: Long, payload: EpisodePayload?, keywordsOnly: Boolean,
    ) = tx.run {
        val (owner, book, sessionId) = k
        val current = list(owner, book, sessionId).single { it.cardId == id }
        require(current.revision == revision && current.status != EpisodeStatus.USER_DELETED)
        val session = requireNotNull(books.findSession(book, sessionId))
        require(session.source == "local")
        val nodes = EpisodeTree.chain(books.listMessages(book, sessionId), current.endAssistantId)
        val checked = payload?.let {
            require(current.status == EpisodeStatus.READY && EpisodeTree.hash(nodes) == current.sourceHash)
            EpisodeContent.parse(Json.encodeToString(it), EpisodeTree.segment(nodes, current.startUserId, current.endAssistantId))
        }
        if (keywordsOnly) {
            val old = this@EpisodeCardStore.payload(current)
            require(checked != null && checked.copy(keywords = old.keywords) == old)
            write(current.copy(revision = Math.addExact(revision, 1L), humanEdited = true,
                updatedAtMs = System.currentTimeMillis()), checked)
            return@run
        }
        core?.revokeCard(k, id)
        val status = if (checked == null) EpisodeStatus.USER_DELETED else EpisodeStatus.READY
        write(current.copy(revision = revision + 1, humanEdited = true, updatedAtMs = System.currentTimeMillis(),
            status = status, claimToken = null, leaseUntilMs = null, extractRevision = 0), checked)
        books.upsertSession(session.copy(historyEpoch = session.historyEpoch + 1))
        PromptTurnPartsLogic.revoke(replay, k, true)
    }

    // Called inside the branch mutation's transaction. Walk descendants, including inactive swipe siblings.
    suspend fun invalidate(owner: String, book: String, session: String, rows: List<VaultMessageEntity>, changed: String) {
        val children = rows.groupBy { it.parentId }
        val pending = ArrayDeque(listOf(changed))
        val affected = hashSetOf<String>()
        while (pending.isNotEmpty()) {
            val id = pending.removeFirst()
            if (affected.add(id)) children[id].orEmpty().forEach { pending.addLast(it.msgId) }
        }
        core?.invalidateAnchors(SessionScopeKey(owner, book, session), affected)
        for (card in episodes.list(owner, book, session)) {
            if (card.endAssistantId !in affected || card.status == EpisodeStatus.USER_DELETED) continue
            val status = if (card.status == EpisodeStatus.DISPATCHED) EpisodeStatus.FAILED else EpisodeStatus.STALE
            val keepBody = card.humanEdited && card.extractRevision == 0L
            check(episodes.update(card.copy(status = status, revision = Math.addExact(card.revision, 1L),
                extractRevision = 0, humanEdited = keepBody, payloadJson = card.payloadJson.takeIf { keepBody },
                claimToken = null, leaseUntilMs = null)) == 1)
            episodes.clearKeywords(owner, book, session, card.cardId)
        }
    }

    suspend fun fork(owner: String, book: String, sourceSession: String, source: List<VaultMessageEntity>,
        plan: ForkSessionPlan): Map<String, String> {
        val mapping = mutableMapOf<String, String>()
        val cloned = plan.clonedMessages
        val hashes = EpisodeTree.hashes(cloned)
        val original = EpisodeTree.chain(source, plan.messageIdMap.keys.last())
        require(original.filter { it.kind != "save" }.map { it.msgId } == plan.messageIdMap.keys.toList())
        val originalHashes = EpisodeTree.hashes(original)
        for (card in episodes.list(owner, book, sourceSession)) {
            val first = plan.messageIdMap[card.startUserId] ?: continue
            val last = plan.messageIdMap[card.endAssistantId] ?: continue
            if (card.status != EpisodeStatus.USER_DELETED &&
                (card.status != EpisodeStatus.READY || originalHashes[card.endAssistantId] != card.sourceHash)) continue
            val nodes = EpisodeTree.segment(cloned, first, last)
            if (nodes.isEmpty()) continue
            val payload = card.payloadJson?.let { EpisodeContent.parse(it, nodes) }
            val copy = card.copy(sessionId = plan.newSession.sessionId, cardId = UUID.randomUUID().toString(), startUserId = first,
                endAssistantId = last, sourceHash = hashes.getValue(last), claimToken = null, leaseUntilMs = null)
            check(episodes.occupy(copy) != -1L)
            write(copy, payload)
            mapping[card.cardId] = copy.cardId
        }
        core?.fork(SessionScopeKey(owner, book, sourceSession), plan, mapping)
        return mapping
    }
}
