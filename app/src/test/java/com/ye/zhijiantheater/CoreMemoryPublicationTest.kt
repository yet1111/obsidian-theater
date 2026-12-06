package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.relay.DirectRelayClient
import com.ye.zhijiantheater.data.vault.*
import com.ye.zhijiantheater.data.workspace.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

internal class CoreMemoryPublicationTest : LocalPromptReplayFixture() {
    private enum class Action { PUBLISH, EDIT_INPUT, INPUT_FINGERPRINT, DELETE_SOURCE, REPLACE, FAIL_INSERT, BEFORE_POST }

    @Test fun publicationUsesFrozenInputsAndRollsBackCardKeywordsLinksAndEventsTogether() = runBlocking {
        for (action in Action.entries) exercise(action)
    }

    @Test fun backgroundPostsAreCappedUnstickyAndDisableThinkingOnAllSupportedProtocols() = runBlocking {
        for ((protocol, model) in listOf("openai" to "gpt-4o", "anthropic" to "claude-sonnet", "gemini" to "gemini-2.5-flash")) {
            val owner = "local:test"
            val books = ChapterDao("book1", owner)
            seedBook(books)
            books.nodes.addAll(episodeStory(10).map { if (it.msgId == "u1") it.copy(text = "门".repeat(23_910)) else it })
            books.upsertSession(VaultSessionEntity("book1", "s", "local", headMsgId = "a10"))
            val (http, sent) = httpClient { _, _ -> sseBody("无效响应") }
            val creds = VaultRelayCredentialStore(temp.newFolder().resolve("relay"), testCodec(), json)
            val profile = creds.upsertLocalProfile(owner, null, "测试", protocol, "https://relay.example.com/v1",
                secretKey, model, listOf(model), "auto", null, null, true, "system")
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                val cards = MemoryEpisodeDao()
                val engine = EpisodeMemoryEngine(cards, books, MemoryPromptReplayDao(), VaultTransactionRunner.DIRECT,
                    WorkspaceHolder(Workspace.Local("test")), scope, creds, DirectRelayClient(http, json), MemoryCoreDao())
                requireNotNull(engine.schedule(owner, "book1", "s", "relay:${profile.id}:$model")).join()
                val body = sent.single()
                assertFalse("prompt_cache_key" in body || "metadata" in body)
                val user = if (protocol == "gemini") {
                    val parts = body.getValue("contents").jsonArray.last().jsonObject.getValue("parts").jsonArray
                    parts.last().jsonObject.getValue("text").jsonPrimitive.content
                } else {
                    val content = body.getValue("messages").jsonArray.last().jsonObject.getValue("content")
                    if (content is JsonPrimitive) content.content
                    else content.jsonArray.last().jsonObject.getValue("text").jsonPrimitive.content
                }
                assertTrue(user.startsWith("1 [user] ") && user.length in 23_910..24_000)
                val cfg = body["generationConfig"]?.jsonObject ?: body
                assertEquals(1024, (cfg["max_tokens"] ?: cfg.getValue("maxOutputTokens")).jsonPrimitive.int)
                when (protocol) {
                    "openai" -> assertEquals("none", body.getValue("reasoning_effort").jsonPrimitive.content)
                    "anthropic" -> assertEquals("disabled", body.getValue("thinking").jsonObject.getValue("type").jsonPrimitive.content)
                    else -> assertEquals(0, cfg.getValue("thinkingConfig").jsonObject.getValue("thinkingBudget").jsonPrimitive.int)
                }
                assertEquals(EpisodeStatus.FAILED, cards.rows.single().status)
                cards.rows.clear()
                books.nodes[0] = books.nodes[0].copy(text = "门".repeat(24_000))
                requireNotNull(engine.schedule(owner, "book1", "s", "relay:${profile.id}:$model")).join()
                assertTrue(cards.rows.isEmpty() && sent.size == 1)
            } finally { scope.cancel() }
        }
    }

    private suspend fun exercise(action: Action) {
        val ws = WorkspaceHolder(Workspace.Local("test"))
        val k = SessionScopeKey(ws.ownerKey(), "book1", "s")
        val books = ChapterDao(k.book, k.owner)
        seedBook(books)
        books.nodes.addAll(episodeStory(20))
        books.upsertSession(VaultSessionEntity(k.book, k.session, "local", headMsgId = "a20"))
        val cards = MemoryEpisodeDao()
        val replay = MemoryPromptReplayDao()
        val eventDao = object : MemoryCoreDao() {
            override suspend fun insert(events: List<VaultCoreEventEntity>) {
                if (action == Action.FAIL_INSERT && events.size > 1) {
                    super.insert(events.take(1))
                    error("模拟第二条事件约束失败")
                }
                super.insert(events)
            }
        }
        val old = EpisodePayload("卡", null, null, "上段", listOf("门"), emptyList(), listOf(EpisodeEvidence(1, "沈舟")))
        val hashes = EpisodeTree.hashes(books.nodes)
        cards.occupy(VaultEpisodeEntity(k.owner, k.book, k.session, "parent", "u1", "a10", hashes.getValue("a10"), 1,
            EpisodeStatus.READY, 1, payloadJson = Json.encodeToString(old), extractRevision = 1))
        eventDao.insert(listOf(VaultCoreEventEntity(k.owner, k.book, k.session, "parentEvent", "a10", "parent", 1,
            hashes.getValue("a10"), 1, 0, CoreFactCategory.RELATION, "relation", CoreEventOp.UPSERT, CoreEventOrigin.AUTO,
            CoreEventStatus.ACTIVE, Json.encodeToString(CoreEventPayload(text = "唯一输入哨兵", floor = 1, quote = "沈舟")), 1, 1)))
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val output = Json.encodeToString(old).dropLast(1) + ""","coreOps":[{"category":"RELATION","op":"UPSERT","floor":1,""" +
            """"quote":"沈舟","text":"新关系"},{"category":"STOP_POINT","op":"UPSERT","floor":1,"quote":"开门","text":"门口"}]}"""
        val (http, sent) = httpClient { _, _ ->
            entered.countDown()
            check(release.await(10, TimeUnit.SECONDS))
            sseBody(output)
        }
        val (_, creds) = createEngine(books, replay, http)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val mutex = Mutex()
        var crossed = false
        val tx = VaultTransactionRunner { block ->
            mutex.withLock {
                val oldCards = cards.rows.toList()
                val words = cards.words.toList()
                val events = eventDao.rows.toList()
                val links = eventDao.links.toList()
                try {
                    block()
                    if (action == Action.BEFORE_POST && !crossed && cards.rows.any { it.status == EpisodeStatus.DISPATCHED }) {
                        crossed = true
                        ws.invalidate(k.owner)
                    }
                } catch (failure: Exception) {
                    cards.rows.apply { clear(); addAll(oldCards) }
                    cards.words.apply { clear(); addAll(words) }
                    eventDao.rows.apply { clear(); addAll(events) }
                    eventDao.links.apply { clear(); addAll(links) }
                    throw failure
                }
            }
        }
        try {
            val engine = EpisodeMemoryEngine(cards, books, replay, tx, ws, scope, creds, DirectRelayClient(http, json), eventDao)
            val job = requireNotNull(engine.schedule(k.owner, k.book, k.session, relayModel(creds)))
            if (action != Action.BEFORE_POST) {
                assertTrue(entered.await(10, TimeUnit.SECONDS))
                when (action) {
                    Action.EDIT_INPUT -> requireNotNull(engine.core).let {
                        it.edit(it.editContext(k, "relation"), CoreFactCategory.RELATION, CoreEventOp.UPSERT, CoreEventPayload("纠偏"))
                    }
                    Action.INPUT_FINGERPRINT -> {
                        val original = eventDao.rows.single()
                        eventDao.update(original.copy(payloadJson = Json.encodeToString(CoreEventPayload(text = "输入已变化"))))
                    }
                    Action.DELETE_SOURCE -> engine.cards.deleteCard(k.owner, k.book, k.session, "parent", 1)
                    Action.REPLACE -> ws.invalidate(k.owner)
                    else -> Unit
                }
            }
            release.countDown()
            job.join()
            val card = cards.rows.single { it.cardId != "parent" }
            assertEquals(if (action == Action.BEFORE_POST) 0 else 1, sent.size)
            if (sent.isNotEmpty()) assertTrue("唯一输入哨兵" in sent.single().toString())
            if (action == Action.PUBLISH) {
                assertEquals(EpisodeStatus.READY, card.status)
                assertEquals(2, eventDao.rows.count { it.episodeCardId == card.cardId })
                assertEquals("parentEvent", eventDao.links.single().sourceEventId)
                assertFalse("coreOps" in requireNotNull(card.payloadJson))
            } else {
                assertEquals(action.name, EpisodeStatus.FAILED, card.status)
                assertNull(card.payloadJson)
                assertTrue(cards.words.none { it.cardId == card.cardId } && eventDao.rows.none { it.episodeCardId == card.cardId })
                assertTrue(eventDao.links.isEmpty())
                requireNotNull(engine.schedule(k.owner, k.book, k.session, relayModel(creds))).join()
                assertEquals(if (action == Action.BEFORE_POST) 0 else 1, sent.size)
            }
        } finally { release.countDown(); scope.cancel() }
    }
}
