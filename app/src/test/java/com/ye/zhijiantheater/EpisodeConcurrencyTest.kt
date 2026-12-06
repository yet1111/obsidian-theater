package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.relay.DirectRelayClient
import com.ye.zhijiantheater.data.vault.*
import com.ye.zhijiantheater.data.workspace.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.toList
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

internal class EpisodeConcurrencyTest : LocalPromptReplayFixture() {
    private val owner = "local:test"
    private val output = """{"title":"码头","time":null,"place":null,"summary":"沈舟开门","keywords":["沈舟"],""" +
        """"openThreads":[],"evidence":[{"floor":1,"quote":"开门"}]}"""

    @Test fun inFlightNarrationCannotRecreateReplayAfterSameHeadHistoryEdit() = runBlocking {
        val dao = ChapterDao("book1", owner)
        seedBook(dao)
        dao.nodes.addAll(episodeStory(2))
        val chapter = VaultSessionEntity("book1", "s", "local", headMsgId = "a2")
        dao.upsertSession(chapter)
        val replay = MemoryPromptReplayDao()
        val (http, posts) = httpClient { _, _ ->
            val plan = LocalStoryBranchLogic.planEditMessage(dao.nodes, chapter, "u1", "改写", 2)
            val edit = (plan as BranchOpResult.Success).value
            dao.rows["s"] = edit.updatedSession
            dao.nodes[0] = edit.updatedMessage
            replay.turns.clear()
            replay.drafts.clear()
            sseBody("旧正文")
        }
        val (engine, creds) = createEngine(dao, replay, http)
        val events = engine.streamLocalTurn("book1", "s", "出门", relayModel(creds), "race").toList()
        assertTrue(events.last() is com.ye.zhijiantheater.data.network.ChatStreamEvent.Error)
        assertEquals(1, posts.size)
        assertEquals(4, dao.nodes.size)
        assertTrue(replay.turns.isEmpty())
        assertEquals("a2", dao.rows.getValue("s").headMsgId)
    }

    @Test fun exactlyOnePostSurvivesAppendButNeverWritesAcrossAnInvalidation() = runBlocking {
        for (action in listOf("append", "edit", "delete", "workspace", "removeCard", "restore", "offline", "malformed")) {
            val dao = ChapterDao("book1", owner)
            seedBook(dao)
            dao.nodes.addAll(episodeStory(10))
            dao.upsertSession(VaultSessionEntity("book1", "s", "local", headMsgId = "a10"))
            val replay = MemoryPromptReplayDao()
            val cards = MemoryEpisodeDao()
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            val (http, captured) = httpClient { _, _ ->
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                if (action == "offline") throw java.io.IOException("offline")
                sseBody(if (action == "malformed") output.replace("开门\"}", "伪证\"}") else output)
            }
            val (_, creds) = createEngine(dao, replay, http)
            val local = Workspace.Local("test")
            val ws = WorkspaceHolder(local)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            fun engine() = EpisodeMemoryEngine(cards, dao, replay, VaultTransactionRunner.DIRECT,
                ws, scope, creds, DirectRelayClient(http, json))
            val memory = engine()
            val model = relayModel(creds)
            try {
                val first = requireNotNull(memory.schedule(owner, "book1", "s", model))
                assertTrue(action, entered.await(5, TimeUnit.SECONDS))
                val original = cards.rows.single()
                val second = if (action in listOf("append", "offline", "malformed")) memory.schedule(owner, "book1", "s", model) else null
                when (action) {
                    "append" -> {
                        dao.nodes.addAll(episodeStory(11).takeLast(2))
                        dao.upsertSession(dao.rows.getValue("s").copy(headMsgId = "a11"))
                    }
                    "edit" -> dao.nodes[8] = dao.nodes[8].copy(text = "改过的第5轮")
                    "delete" -> dao.nodes[8] = dao.nodes[8].copy(tombstone = true)
                    "workspace" -> {
                        ws.set(Workspace.Local("elsewhere"))
                        ws.set(local)
                    }
                    "removeCard" -> memory.cards.modify(owner, "book1", "s", original.cardId, original.revision, null)
                    "restore" -> cards.rows.clear()
                }
                release.countDown()
                first.join()
                second?.join()
                assertEquals(action, 1, captured.size)
                assertEquals("none", captured.single().getValue("reasoning_effort").jsonPrimitive.content)
                assertEquals(1024, captured.single().getValue("max_tokens").jsonPrimitive.int)
                if (action == "append") {
                    assertEquals(EpisodeStatus.READY, cards.rows.single().status)
                    assertEquals("沈舟", cards.words.single().normalizedKeyword)
                } else {
                    assertTrue(action, cards.rows.none { it.status == EpisodeStatus.READY })
                    assertTrue(cards.words.isEmpty())
                }
                if (action == "offline") {
                    cards.update(original)
                    requireNotNull(engine().schedule(owner, "book1", "s", model)).join()
                    assertEquals(1, captured.size)
                    assertEquals(EpisodeStatus.FAILED, cards.rows.single().status)
                }
            } finally {
                release.countDown()
                scope.cancel()
            }
        }
    }
}
