package com.ye.zhijiantheater.data.prologue

import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.network.ChatStreamEvent
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

class ProloguePlaybackEngine(private val dao: VaultDao, private val json: Json,
    private val currentOwner: (() -> String)? = null, private val clock: () -> Long = System::currentTimeMillis) {
    private enum class Playback { Playing, Cancelled, Committing }
    private val active = ConcurrentHashMap<String, AtomicReference<Playback>>()
    fun cancel(sessionId: String) = active[sessionId]?.compareAndSet(Playback.Playing, Playback.Cancelled) == true

    suspend fun status(ownerKey: String, bookId: String, sessionId: String, hasUsableModel: Boolean): PrologueStatus? {
        val book = PrologueCatalog.find(bookId) ?: return null
        val novel = dao.findOwnedNovel(bookId, ownerKey) ?: return null
        dao.findSession(novel.bookId, sessionId) ?: return null
        val row = dao.vaultState(prologueProgressKey(ownerKey, bookId, sessionId)) ?: return null
        val progress = json.decodeFromString<PrologueProgress>(row.json)
        return PrologueStatus(bookId, sessionId, progress.nodeId, book.nodes[progress.nodeId]?.choices.orEmpty(),
            progress.completed, progress.handedOff, hasUsableModel)
    }

    suspend fun markHandedOff(ownerKey: String, bookId: String, sessionId: String) {
        val id = dao.findOwnedNovel(bookId, ownerKey)?.bookId ?: return
        val row = dao.vaultState(prologueProgressKey(ownerKey, bookId, sessionId)) ?: return
        val progress = json.decodeFromString<PrologueProgress>(row.json)
        if (!progress.handedOff) dao.handOffPrologue(ownerKey, id, sessionId, row,
            row.copy(json = json.encodeToString(progress.copy(handedOff = true)), updatedAt = clock()))
    }

    fun playChoice(ownerKey: String, bookId: String, sessionId: String, choiceId: String, requestId: String,
        chunkDelayMs: Long = 32L): Flow<ChatStreamEvent> = flow {
        require(requestId.isNotBlank() && chunkDelayMs >= 0)
        val playback = AtomicReference(Playback.Playing)
        check(active.putIfAbsent(sessionId, playback) == null) { "序章正在回放" }
        try {
            val book = requireNotNull(PrologueCatalog.find(bookId))
            val id = requireNotNull(dao.findOwnedNovel(bookId, ownerKey)).bookId
            val session = requireNotNull(dao.findSession(id, sessionId)?.takeIf { it.source == "local" })
            val row = requireNotNull(dao.vaultState(prologueProgressKey(ownerKey, bookId, sessionId)))
            val progress = json.decodeFromString<PrologueProgress>(row.json)
            check(!progress.completed && !progress.handedOff) { "这一段序章已经落定" }
            val choice = requireNotNull(book.nodes[progress.nodeId]?.choices?.find { it.id == choiceId }) { "选项已变化，请重新选择" }
            val start = clock()
            val userId = "u_$requestId"
            emit(ChatStreamEvent.Session(sessionId, "", userId, "prologue", requestId))
            var offset = 0
            for (chunk in ProloguePlaybackLogic.frames(choice.replyText)) {
                if (playback.get() != Playback.Playing) break
                emit(ChatStreamEvent.Delta(chunk))
                offset += chunk.length
                delay(if (ProloguePlaybackLogic.endsSentence(chunk)) chunkDelayMs * 2 else chunkDelayMs)
            }
            currentCoroutineContext().ensureActive()
            if (!playback.compareAndSet(Playback.Playing, Playback.Committing)) {
                emit(ChatStreamEvent.Cancelled(sessionId, choice.replyText.take(offset)))
                return@flow
            }
            check(currentOwner == null || currentOwner.invoke() == ownerKey) { "工作区已切换" }
            val now = clock()
            val user = VaultMessageEntity(id, sessionId, userId, session.messageCount, session.headMsgId, "user",
                choice.playerText, tsMs = now, model = "prologue", sourceDevice = "android", requestId = requestId)
            val reply = user.copy(msgId = "a_$requestId", parentId = userId, orderIndex = user.orderIndex + 1,
                role = "assistant", text = choice.replyText)
            val next = choice.nextNodeId.orEmpty()
            val after = PrologueProgress(next, completed = book.nodes[next]?.choices.isNullOrEmpty())
            dao.advancePrologue(ownerKey, session, session.copy(headMsgId = reply.msgId, updatedAtMs = now,
                messageCount = session.messageCount + 2, turns = session.turns + 1), listOf(user, reply), row,
                row.copy(json = json.encodeToString(after), updatedAt = now))
            emit(ChatStreamEvent.Done(sessionId, "", reply.msgId, reply.text, "prologue", now - start, null))
        } finally {
            active.remove(sessionId, playback)
        }
    }
}
