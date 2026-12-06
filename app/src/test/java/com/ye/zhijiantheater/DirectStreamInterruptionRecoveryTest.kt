package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.relay.*
import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.network.ChatStreamEvent
import com.ye.zhijiantheater.data.vault.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.toList
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlinx.serialization.json.Json
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import okhttp3.ResponseBody.Companion.asResponseBody
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class DirectStreamInterruptionRecoveryTest {
    @get:Rule val folder = TemporaryFolder()
    private val chapters = ChapterDao()
    private val drafts = MemoryCardDraftDao(chapters)
    private val selection = "relay:fixture:story"
    private var response = ""
    private var prompt = ""
    private suspend fun engine() = standaloneDraftTestVault(folder,chapters,draftDao = drafts,
        inspectPrompt = { prompt = it.toString() }, response = { response.toResponseBody("text/event-stream".toMediaType()) })
    private fun frame(text: String) = "data: " + """{"choices":[{"delta":{"content":"$text"}}]}""" + "\n\n"
    @Test fun durableBatchPrecedesDeltaAndRestartContinuesPreallocatedNodesOnlyOnce() = runBlocking {
        val vault = engine()
        val session = requireNotNull(vault.createLocalSession("p","读书",selection,"").session).id
        val prefix = "断流之前".repeat(18)
        response = frame(prefix)
        var error: ChatStreamEvent.Error? = null
        vault.streamLocalTurn("p",session,"开门",selection,"request",emptyList(),"normal",null,null).collect { event ->
            if (event is ChatStreamEvent.Delta) assertEquals(prefix,drafts.findActiveDraft("gw","p",session)?.partialText)
            if (event is ChatStreamEvent.Error) error = event
        }
        val old = requireNotNull(drafts.findDraft("gw","p",session,"request"))
        assertEquals("INTERRUPTED",old.status)
        assertTrue(error?.interruptedDraft == true)
        assertEquals("",chapters.findSession("p",session)?.headMsgId)
        assertTrue(chapters.listMessages("p",session).isEmpty())
        drafts.upsertDraft(old.copy(status = "STREAMING"))
        val restored = engine()
        restored.recoverInterruptedDrafts("gw")
        assertEquals("interrupted",restored.localRequestStatus("p",session,"request").status)
        response = frame("续文") + "data: [DONE]\n\n"
        val results = supervisorScope { listOf(async { restored.continueInterruptedDraft("p",session,"request").toList() },
            async { restored.continueInterruptedDraft("p",session,"request").toList() }).map {
            try { it.await() } catch (duplicate: com.ye.zhijiantheater.data.network.DuplicateChatRequestException) { emptyList() }
        } }
        assertEquals(1,results.flatten().count { it is ChatStreamEvent.Done })
        assertTrue(prompt.contains(prefix))
        val messages = chapters.listMessages("p",session)
        assertEquals(listOf(old.preallocUserMsgId,old.preallocAssistantMsgId),messages.map { it.msgId })
        assertEquals(listOf("开门",prefix + "续文"),messages.map { it.text })
        assertTrue(messages.all { it.turnId == old.turnId })
        assertEquals(old.preallocAssistantMsgId,chapters.findSession("p",session)?.headMsgId)
        assertEquals("completed",restored.localRequestStatus("p",session,"request").status)
        assertEquals(0,drafts.updateDraftProgress("gw","p",session,"request",1,99,"旧帧","STREAMING","",0))
    }
    @Test fun retryDiscardsPrefixAndConflictNeverAdvancesHead() = runBlocking {
        val vault = engine()
        val session = requireNotNull(vault.createLocalSession("p","读书",selection,"").session).id
        suspend fun interrupt(request: String) {
            response = frame("旧正文")
            assertTrue(vault.streamLocalTurn("p",session,"出发",selection,request,emptyList(),"normal",null,null)
                .toList().last() is ChatStreamEvent.Error)
        }
        interrupt("r1")
        val row = requireNotNull(drafts.findActiveDraft("gw","p",session))
        response = frame("新正文") + "data: [DONE]\n\n"
        val result = vault.retryInterruptedDraft("p",session,"r1").toList().last() as ChatStreamEvent.Done
        assertEquals("新正文",result.text)
        assertFalse(prompt.contains("旧正文"))
        assertEquals(row.preallocAssistantMsgId,chapters.findSession("p",session)?.headMsgId)
        interrupt("r2")
        val active = requireNotNull(chapters.findSession("p",session))
        chapters.upsertSession(active.copy(headMsgId = row.preallocUserMsgId))
        assertTrue(vault.continueInterruptedDraft("p",session,"r2").toList().last() is ChatStreamEvent.Error)
        assertEquals("CONFLICT", drafts.findDraft("gw","p",session,"r2")?.status)
        assertEquals(row.preallocUserMsgId,chapters.findSession("p",session)?.headMsgId)
        assertEquals(2,chapters.listMessages("p",session).size)
        assertTrue(vault.dismissInterruptedDraft("p",session,"r2"))
        assertEquals("failed",vault.localRequestStatus("p",session,"r2").status)
    }
    @Test fun retryProtectsThePrefixUntilTheConflictingBranchIsRestored() = runBlocking {
        val vault = engine()
        val session = requireNotNull(vault.createLocalSession("p", "读书", selection, "").session).id
        response = frame("保留的段落")
        vault.streamLocalTurn("p", session, "开门", selection, "r", emptyList(), "normal", null, null).toList()
        val original = requireNotNull(chapters.findSession("p", session))
        chapters.upsertSession(original.copy(headMsgId = "new-head"))
        assertTrue(vault.retryInterruptedDraft("p", session, "r").toList().last() is ChatStreamEvent.Error)
        val conflict = requireNotNull(vault.findActiveDraft("p", session))
        assertEquals("CONFLICT", conflict.status)
        assertEquals("保留的段落", conflict.partialText)
        chapters.upsertSession(original)
        response = frame("重写的段落") + "data: [DONE]\n\n"
        assertTrue(vault.retryInterruptedDraft("p", session, "r").toList().last() is ChatStreamEvent.Done)
        assertEquals("重写的段落", chapters.listMessages("p", session).last().text)
    }
    @Test fun brokenSocketKeepsDurableTextOutsideStoryHistory() = runBlocking {
        val piece = "安全正文".repeat(20)
        val buffer = Buffer().writeUtf8(frame(piece))
        val vault = standaloneDraftTestVault(folder,chapters,draftDao = drafts,response = {
            object : Source {
                override fun read(sink: Buffer, byteCount: Long): Long =
                    if (buffer.size > 0) buffer.read(sink,byteCount) else throw IOException("网络断开")
                override fun timeout() = Timeout.NONE
                override fun close() = Unit
            }.buffer().asResponseBody("text/event-stream".toMediaType(),-1)
        })
        val session = requireNotNull(vault.createLocalSession("p","本地",selection,"").session).id
        val events = vault.streamLocalTurn("p",session,"出发",selection,"network",emptyList(),"normal",null,null).toList()
        assertTrue((events.last() as ChatStreamEvent.Error).interruptedDraft)
        assertEquals(piece,vault.findActiveDraft("p",session)?.partialText)
        assertTrue(chapters.listMessages("p",session).isEmpty())
        assertEquals("",chapters.findSession("p",session)?.headMsgId)
    }
    @Test fun attemptCasHasOnlyOneWinnerAndCommitRechecksLiveHead() = runBlocking {
        val model = VaultSessionEntity("p","local_s","local",headMsgId = "root")
        chapters.upsertSession(model)
        val old = VaultTurnDraftEntity("gw","p","local_s","r","turn",1,1,"normal","","","root",
            "u","a","输入","保留",selection,"INTERRUPTED","",1)
        drafts.upsertDraft(old)
        val winners = listOf(true,false).map { retry -> async(Dispatchers.Default) {
            drafts.claimDraftAttempt("gw","p","local_s","r",1,retry,2)
        } }.awaitAll()
        assertEquals(1,winners.sum())
        val claimed = requireNotNull(drafts.findDraft("gw","p","local_s","r"))
        chapters.upsertSession(model.copy(headMsgId = "another"))
        assertFalse(drafts.commitDraft(claimed,model,model.copy(headMsgId = "a"),emptyList(),null))
        assertEquals("CONFLICT",drafts.findDraft("gw","p","local_s","r")?.status)
        assertEquals("another",chapters.findSession("p","local_s")?.headMsgId)
    }
    @Test fun splitCredentialNeverLeavesWriterAndRepeatedPrefixSurvivesMismatch() {
        val filter = CredentialPrefixLogic("ababc")
        assertEquals("已有正文",filter.accept("已有正文abab"))
        assertEquals("ab",filter.accept("ab"))
        assertThrows(java.io.IOException::class.java) { filter.accept("c") }
        val ordinary = CredentialPrefixLogic("secret")
        assertEquals("",ordinary.accept("sec"))
        assertEquals("section",ordinary.accept("tion"))
    }
    @Test fun eofNeedsProtocolEvidence() = runBlocking {
        for (protocol in DirectRelayProtocol.entries) {
            val events = mutableListOf<DirectRelayEvent>()
            DirectRelayParser(protocol, Json, "test-token", events::add).read(Buffer().writeUtf8("data: {}\n\n"), false)
            assertTrue(protocol.name, events.last() is DirectRelayEvent.Interrupted)
        }
    }

    @Test fun hittingLocalOutputCapTerminatesWithLengthDoneInsteadOfInterrupted() = runBlocking {
        val events = mutableListOf<DirectRelayEvent>()
        val chunk = "a".repeat(150_000)
        val sse = "data: {\"choices\":[{\"delta\":{\"content\":\"$chunk\"}}]}\n\n" +
            "data: {\"choices\":[{\"delta\":{\"content\":\"$chunk\"}}]}\n\n"
        DirectRelayParser(DirectRelayProtocol.OPENAI, Json, "test-token", events::add)
            .read(Buffer().writeUtf8(sse), false)
        val done = events.last() as? DirectRelayEvent.Done
        assertNotNull("Expected Done when output reaches MAX_OUTPUT_CHARS", done)
        assertEquals("length", done?.finishReason)
    }
}
