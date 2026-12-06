package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.local.VaultLoreEntryEntity
import com.ye.zhijiantheater.data.local.VaultTurnDraftEntity
import com.ye.zhijiantheater.data.network.ChatStreamEvent
import com.ye.zhijiantheater.data.vault.VaultTransactionRunner
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

internal class StandalonePromptTransactionTest : LocalPromptReplayFixture() {
    @Test fun archiveCommittedAfterPrepareSuppliesBothStageAndArchiveTextToTheSameTurn() = runBlocking {
        val dao = ChapterDao("book1", "local:test")
        seedBook(dao)
        val replay = MemoryPromptReplayDao()
        var updated = false
        var inTransaction = false
        val runner = VaultTransactionRunner { block ->
            if (!updated) {
                seedBook(dao, "rev2", "新停点", 2)
                dao.upsertLoreEntries(listOf(VaultLoreEntryEntity("book1", "stage2", title = "二阶段设定", content = "门内有铜铃",
                    keywordsJson = """["开门"]""", minStage = 2, maxStage = 2)))
                updated = true
            }
            inTransaction = true
            try { block() } finally { inTransaction = false }
        }
        val (http, requests) = httpClient { _, _ ->
            check(!inTransaction)
            sseBody("门开了")
        }
        val (engine, creds) = createEngine(dao, replay, http, txRunner = runner)
        val sid = requireNotNull(engine.createLocalSession("p1", "阶段检查", relayModel(creds), "").session).id
        val events = engine.streamLocalTurn("p1", sid, "开门", requestId = "turn").toList()
        assertTrue(events.last() is ChatStreamEvent.Done)
        val messages = requests.single().getValue("messages").jsonArray
        assertTrue(messages[0].jsonObject.getValue("content").jsonPrimitive.content.contains("新停点"))
        assertTrue(messages[1].jsonObject.getValue("content").jsonPrimitive.content.contains("二阶段设定"))
        assertEquals("rev2", replay.findPromptSession("local:test", "book1", sid)?.frozenArchiveRev)
    }

    @Test fun cancellingAsInsertionOrClaimReturnsAlwaysInterruptsTheOwnedAttempt() = runBlocking {
        val dao = ChapterDao("book1", "local:test")
        seedBook(dao)
        val replay = MemoryPromptReplayDao()
        lateinit var collector: Job
        suspend fun cancelAtWriteBoundary() {
            collector.cancel()
            currentCoroutineContext().ensureActive()
        }
        val drafts = object : MemoryCardDraftDao(dao, "local:test") {
            override suspend fun beginDraft(draft: VaultTurnDraftEntity): Boolean {
                val inserted = super.beginDraft(draft)
                if (inserted) cancelAtWriteBoundary()
                return inserted
            }

            override suspend fun claimDraftAttempt(ownerKey: String, bookId: String, sessionId: String, requestId: String,
                attempt: Int, retry: Boolean, nowMs: Long): Int {
                val changed = super.claimDraftAttempt(ownerKey, bookId, sessionId, requestId, attempt, retry, nowMs)
                if (changed == 1) cancelAtWriteBoundary()
                return changed
            }
        }
        val (http, requests) = httpClient { _, _ -> sseBody("正文") }
        val (engine, creds) = createEngine(dao, replay, http, draftDao = drafts)
        val sid = requireNotNull(engine.createLocalSession("p1", "取消检查", relayModel(creds), "").session).id
        for (attempt in 1..2) {
            collector = launch(start = CoroutineStart.LAZY) {
                if (attempt == 1) engine.streamLocalTurn("p1", sid, "继续", requestId = "cancel").toList()
                else engine.continueInterruptedDraft("p1", sid, "cancel").toList()
            }
            collector.start()
            withTimeout(5_000) { collector.join() }
            assertTrue(collector.isCancelled)
            val row = requireNotNull(drafts.findDraft("local:test", "book1", sid, "cancel"))
            assertEquals(attempt, row.attempt)
            assertEquals("INTERRUPTED", row.status)
            assertNotNull(replay.findDraftSnapshot("local:test", "book1", sid, "cancel"))
        }
        assertTrue(requests.isEmpty())
    }
}
