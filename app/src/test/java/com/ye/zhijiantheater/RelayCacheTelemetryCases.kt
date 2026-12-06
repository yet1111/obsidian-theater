package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.network.ChatStreamEvent
import com.ye.zhijiantheater.data.relay.*
import com.ye.zhijiantheater.data.vault.PromptCacheTelemetry
import com.ye.zhijiantheater.util.TheaterLog
import com.ye.zhijiantheater.util.TheaterLogRedactor
import java.io.IOException
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.MediaType.Companion.toMediaType
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import org.junit.Assert.*
import org.junit.Test

internal abstract class RelayCacheTelemetryCases : RelayCacheFixture() {
    private val secret = ByteArray(32) { 17 }
    private fun trace(req: DirectRelayRequest, body: JsonObject = buildRequestBody(req, fields), version: Int = 1) =
        PromptPrefixFingerprintLogic.buildTrace(secret, req, body, version)
    private fun compare(previous: PromptPrefixTrace?, current: PromptPrefixTrace) = PromptPrefixFingerprintLogic.compare(previous, current)

    @Test fun fingerprintsFollowMovingBreakpointsWireRolesAndActualSystemBlockCount() {
        val req = request().copy(turns = request().turns + listOf(DirectRelayTurn("assistant", "A"), DirectRelayTurn("user", "U")))
        val first = trace(req)
        val next = trace(req.copy(turns = req.turns + listOf(DirectRelayTurn("assistant", "B"), DirectRelayTurn("user", "V"))))
        assertEquals(2, compare(first, next).firstDivergedIndex)
        assertEquals(0, compare(first, trace(req, buildRequestBody(req, emptySet()))).firstDivergedIndex)
        for (protocol in DirectRelayProtocol.entries) {
            val empty = request(profile.copy(protocol = protocol.wire, systemPromptMode = "user_turn")).copy(systemPrompt = "")
            assertEquals(trace(empty).systemHmac, trace(empty.copy(turns = listOf(DirectRelayTurn("user", "changed")))).systemHmac)
            val boot = empty.copy(systemPrompt = "settings")
            assertNotEquals(trace(boot).systemHmac, trace(empty).systemHmac)
            assertEquals(trace(boot).systemHmac, trace(boot.copy(turns = emptyList())).systemHmac)
        }
        val gemini = request(profile.copy(protocol = "gemini")).copy(turns = listOf(DirectRelayTurn("model", "same")))
        val actualUser = gemini.copy(turns = listOf(DirectRelayTurn("user", "same")))
        assertEquals(trace(actualUser), trace(gemini))
        assertEquals("user", trace(gemini).blocks.last().role)
        val zeroBody = JsonObject(buildRequestBody(gemini).filterKeys { it != "systemInstruction" })
        val edited = JsonObject(buildRequestBody(actualUser.copy(turns = listOf(DirectRelayTurn("user", "else"))))
            .filterKeys { it != "systemInstruction" })
        assertEquals(trace(gemini, zeroBody).systemHmac, trace(actualUser, edited).systemHmac)
    }

    @Test fun configurationChangesStayVisibleIndependentlyOfBlockDivergence() {
        val req = request()
        val first = trace(req)
        val version = compare(first, trace(req, version = 2))
        assertEquals(setOf(PromptConfigChange.VERSION), version.configChanges)
        assertEquals(-1, version.firstDivergedIndex)
        val endpoint = compare(first, trace(req.copy(profile = profile.copy(baseUrl = "https://other.invalid/v1"))))
        assertEquals(setOf(PromptConfigChange.ENDPOINT), endpoint.configChanges)
        assertEquals(PrefixDivergenceState.CONFIG_CHANGED, endpoint.state)
        val next = req.copy(profile = profile.copy(protocol = "gemini", baseUrl = "https://new.invalid/v1", systemPromptMode = "user_turn"),
            modelId = "updated")
        val changed = compare(first, trace(next, version = 3))
        assertEquals(PromptConfigChange.entries.toSet(), changed.configChanges)
        assertEquals(0, changed.firstDivergedIndex)
    }

    @Test fun retryLogsAndCommitsItsOwnWireTraceAgainstTheLastSuccess() = runBlocking {
        val bodies = mutableListOf<JsonObject>()
        val http = http { req, body ->
            bodies += body
            if (bodies.size == 2) httpResponse(req, 400, unknown("cache_control")) else httpResponse(req, 200, reply())
        }
        val provider = InMemoryPromptHmacKeyProvider(secret)
        val telemetry = PromptCacheTelemetry(provider)
        val client = DirectRelayClient(http, json, keyProvider = provider)
        fun handle(requestId: String, head: String) = telemetry.preparePreflight("owner", "book", "sess", "project", requestId, head)
        val req = request()
        val warm = handle("fp-warm", "")
        client.completeText(req, key, warm)
        telemetry.recordTurnOutcome(warm, null, "head-A")
        val retry = handle("fp-explicit-retry", "head-A")
        client.completeText(req, key, retry)
        telemetry.recordTurnOutcome(retry, null, "head-B")
        val requestTag = TheaterLogRedactor.fingerprint("fp-explicit-retry")
        val lines = TheaterLog.exportText().lines().filter { "requestId=$requestTag" in it && "preflight_fingerprint" in it }
        assertEquals(2, lines.size)
        for ((index, line) in lines.withIndex()) {
            val expected = trace(req, bodies[index + 1]).prefixHmac
            assertTrue(line, "attempt=${index + 1}" in line && "isRetry=${index == 1}" in line && "prefixHmac=$expected" in line)
        }
        assertTrue("firstDivergedIndex=0" in lines.last())
        assertEquals(trace(req, bodies.last()).prefixHmac, handle("after-retry", "head-B").previousTrace?.prefixHmac)
    }

    @Test fun preflightLogReportsConfigurationAndBlockChangesTogether() = runBlocking {
        val provider = InMemoryPromptHmacKeyProvider(secret)
        val recorder = PromptCacheTelemetry(provider)
        val client = DirectRelayClient(http { req, _ -> httpResponse(req, 200, reply()) }, json, keyProvider = provider)
        val warm = recorder.preparePreflight("owner", "book", "s", "p", "warm-config", "")
        client.completeText(request(), key, warm)
        recorder.recordTurnOutcome(warm, null, "head")
        val changed = request(profile.copy(protocol = "gemini", baseUrl = "https://next.invalid", systemPromptMode = "user_turn"))
            .copy(modelId = "another-model", cacheContext = context.copy(promptVersion = 3))
        val next = recorder.preparePreflight("owner", "book", "s", "p", "config-changes", "head")
        client.completeText(changed, key, next)
        val tag = TheaterLogRedactor.fingerprint("config-changes")
        val line = TheaterLog.exportText().lines().last { "requestId=$tag " in it && "preflight_fingerprint" in it }
        assertTrue(line, "configChanges=endpoint,protocol,model,version,layout " in line)
        assertTrue(line, "firstDivergedIndex=0 " in line)
    }

    @Test fun recoveryAndOocBecomeOutboundBaselinesWhileFailedStoryKeepsLastCommit() = runBlocking {
        val dao = ChapterDao("book1", "local:test")
        seedBook(dao)
        val (http, bodies) = httpClient { n, _ -> if (n == 1 || n == 6) interruptedBody() else sseBody("reply$n") }
        val (engine, creds) = createEngine(dao, MemoryPromptReplayDao(), http)
        val model = relayModel(creds)
        val sid = requireNotNull(engine.createLocalSession("p1", "diagnostics", model, "").session).id
        suspend fun turn(text: String, id: String) = engine.streamLocalTurn("p1", sid, text, model, id).toList()
        assertTrue(turn("first", "fp-interrupted").last() is ChatStreamEvent.Error)
        assertTrue(engine.continueInterruptedDraft("p1", sid, "fp-interrupted").toList().last() is ChatStreamEvent.Done)
        assertTrue(turn("story", "fp-after-resume").last() is ChatStreamEvent.Done)
        assertTrue(turn("((out of character))", "fp-ooc").last() is ChatStreamEvent.Done)
        assertTrue(turn("resume story", "fp-after-ooc").last() is ChatStreamEvent.Done)
        assertTrue(turn("rolled back", "fp-failure").last() is ChatStreamEvent.Error)
        assertTrue(engine.dismissInterruptedDraft("p1", sid, "fp-failure"))
        assertTrue(turn("next", "fp-after-failure").last() is ChatStreamEvent.Done)
        fun checkPrevious(call: Int, prior: Int, id: String): Int {
            val old = bodies[prior].getValue("messages").jsonArray
            val current = bodies[call].getValue("messages").jsonArray
            val diff = old.indices.firstOrNull { old[it] != current.getOrNull(it) } ?: -1
            val tag = TheaterLogRedactor.fingerprint(id)
            val line = TheaterLog.exportText().lines().last { "preflight_fingerprint" in it && "requestId=$tag " in it }
            assertTrue(line, "firstDivergedIndex=$diff " in line)
            assertTrue(line, "prevBlocks=${old.size} " in line)
            return diff
        }
        assertEquals(2, checkPrevious(2, 1, "fp-after-resume"))
        assertTrue(checkPrevious(4, 3, "fp-after-ooc") >= 0)
        assertEquals(-1, checkPrevious(6, 4, "fp-after-failure"))
    }

    @Test fun traceInstancesShareCommitsAndColdRecoveryChecksRoomHeadAndOwner() = runBlocking {
        val dir = temp.newFolder()
        val file = dir.resolve("traces.json")
        val provider = InMemoryPromptHmacKeyProvider(secret)
        val first = PromptCacheTelemetry(provider, file, json)
        val second = PromptCacheTelemetry(provider, dir.resolve("./traces.json"), json)
        val wire = trace(request())
        (0 until 12).map { index -> async(Dispatchers.IO) {
            val telemetry = if (index % 2 == 0) first else second
            val handle = telemetry.preparePreflight("owner", "book", "s$index", "p", "r", "")
            handle.onFingerprint(wire, compare(null, wire))
            telemetry.recordTurnOutcome(handle, null, "head$index")
        } }.awaitAll()
        val cold = PromptCacheTelemetry(provider, file.copyTo(temp.newFolder().resolve("traces.json")), json)
        for (index in 0 until 12) {
            fun head(owner: String, current: String) = cold.preparePreflight(owner, "book", "s$index", "p", "r", current).previousTrace
            assertEquals(wire.prefixHmac, head("owner", "head$index")?.prefixHmac)
            assertNull(head("owner", "advanced-before-trace-write"))
            assertNull(head("another-owner", "head$index"))
        }
        assertEquals(PosixFilePermissions.fromString("rw-------"), Files.getPosixFilePermissions(file.toPath()))
        assertFalse(file.readText().contains(profile.defaultModel))
        // Auxiliary archive save advances headMsgId without overwriting the story prefix trace.
        val saveHandle = cold.preparePreflight("owner", "book", "s0", "p", "save-op", "head0", compareAgainstStory = false)
        assertNull(saveHandle.previousTrace)
        cold.recordTurnOutcome(saveHandle, null, "head0-after-save", preserveStoryBaseline = true)
        val afterSave = cold.preparePreflight("owner", "book", "s0", "p", "next", "head0-after-save")
        assertEquals(wire.prefixHmac, afterSave.previousTrace?.prefixHmac)
    }

    @Test fun postCommitDiagnosticExceptionsAndTempCleanupPreserveCommittedTerminal() = runBlocking {
        val out = temp.newFolder().resolve("trace")
        PrivateRelayFile.replace(out, "written".toByteArray()) { throw IOException("cleanup unavailable") }
        assertEquals("written", out.readText())

        val attempts = AtomicInteger()
        val diag = PromptCacheTelemetry(clock = {
            attempts.incrementAndGet()
            throw IOException("post-commit diagnostics unavailable")
        })
        val dao = ChapterDao("book1", "local:test")
        seedBook(dao)
        val releaseTail = CountDownLatch(1)
        val (http, _) = httpClient { n, _ ->
            if (n == 1) sseBody("committed") else {
                val frame = "data: {\"choices\":[{\"delta\":{\"content\":\"partial prose\"}}]}\n\n"
                val source = object : ForwardingSource(Buffer().writeUtf8(frame)) {
                    override fun read(sink: Buffer, byteCount: Long): Long {
                        val n = super.read(sink, byteCount)
                        if (n < 0) check(releaseTail.await(4, TimeUnit.SECONDS))
                        return n
                    }
                }
                source.buffer().asResponseBody("text/event-stream".toMediaType())
            }
        }
        val paused = http.newBuilder().eventListener(object : EventListener() {
            override fun canceled(call: Call) = releaseTail.countDown()
        }).build()
        val (engine, creds) = createEngine(dao, MemoryPromptReplayDao(), paused, telemetry = diag)
        val model = relayModel(creds)
        val sid = requireNotNull(engine.createLocalSession("p1", "commit", model, "").session).id
        val done = engine.streamLocalTurn("p1", sid, "one", model, "done").toList().last() as ChatStreamEvent.Done
        assertEquals(done.msgId, dao.findSession("book1", sid)?.headMsgId)
        assertEquals(1, attempts.get())
        var terminal: ChatStreamEvent? = null
        engine.streamLocalTurn("p1", sid, "two", model, "cancel").collect {
            if (it is ChatStreamEvent.Delta) engine.cancelLocalStream(sid)
            terminal = it
        }
        assertTrue(terminal is ChatStreamEvent.Cancelled)
        val partial = (terminal as ChatStreamEvent.Cancelled).partialText
        assertTrue(partial.isNotBlank() && "partial prose".startsWith(partial))
        assertEquals(partial, dao.listMessages("book1", sid).last().text)
        assertEquals(1, attempts.get())
    }
}
