package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.*
import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.model.*
import com.ye.zhijiantheater.util.*
import com.ye.zhijiantheater.ui.*
import java.io.File
import com.ye.zhijiantheater.data.network.ChatStreamEvent
import com.ye.zhijiantheater.data.network.parseSseEvent
import com.ye.zhijiantheater.data.network.parseBusEvent
import com.ye.zhijiantheater.data.network.VerifiedPairing
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlinx.coroutines.*
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class Phase6ObservabilityAndIsolationTest {
    @Test fun malformedFramesLogOnlyMetadata() {
        val marker = "private-frame-body"
        for ((event, parser) in listOf<Pair<String, (String, String) -> Any?>>(
            "delta" to { name, body -> parseSseEvent(name, body) },
            "chat_done" to { name, body -> parseBusEvent(name, body) },
        )) {
            assertNull(parser(event, marker))
            val line = TheaterLog.exportText().lineSequence().last { "frame_parse_failed" in it }
            assertTrue(line.contains("event=$event"))
            assertFalse(line.contains(marker))
        }
    }

    @Test fun malformedOptionalFieldsPreserveDoneAndGenerateOneWarning() {
        val before = TheaterLog.exportText().lineSequence().count { "frame_parse_failed" in it }
        val done = parseSseEvent("done", """{"text":"tail","usage":[],"variants":{}}""")
        assertEquals("tail", (done as ChatStreamEvent.Done).text)
        assertEquals(before + 1, TheaterLog.exportText().lineSequence().count { "frame_parse_failed" in it })
        assertNull(parseSseEvent("error", """{"error":{}}"""))
    }

    @Test fun streamTerminalUsesStableProtocolNames() = runTest {
        val stream = StreamingCoordinator({}, {}, { null }, { _, _, _, _ -> emptyFlow() }, {})
        for (name in listOf("done", "cancelled", "error")) {
            val event = requireNotNull(parseSseEvent(name, "{}"))
            stream.collect("p", "s", "req", flowOf(event)) {}
            val line = TheaterLog.exportText().lineSequence().last { "stream_terminal" in it }
            assertTrue(line, line.endsWith("status=$name"))
        }
    }

    @Test fun criticalTransitionsHaveMetadataOnlyDiagnosticEvents() {
        val main = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val events = mapOf(
            "GatewayTransport" to listOf("pairing_committed", "identity_migrated", "transport_changed"),
            "GatewaySse" to listOf("clean_eof"),
            "StreamingCoordinator" to listOf("resume_stream", "retry_backoff", "stream_terminal"),
            "ReceiptSyncCoordinator" to listOf("receipt_saved", "receipt_cleared", "verification_result"),
        )
        for ((name, expected) in events) {
            val code = main.walkTopDown().single { it.name == "$name.kt" }.readText()
            for (event in expected) assertTrue("$name missing $event", code.contains("\"$event\""))
        }
    }

    @Test fun ringEvictsInOrderAndSupportsConcurrentWriters() {
        val ring = TheaterLogRing(3)
        (1..4).forEach { ring.append(it.toString()) }
        assertEquals(listOf("2", "3", "4"), ring.entries())
        assertEquals("2\n3\n4", ring.formatDump())
        ring.clear()
        assertTrue(ring.entries().isEmpty())

        val shared = TheaterLogRing(400)
        val pool = Executors.newFixedThreadPool(8)
        try {
            val writers = (0 until 8).map { writer ->
                pool.submit { repeat(100) { shared.append("$writer/$it") } }
            }
            writers.forEach { it.get() }
            assertEquals(400, shared.entries().size)
            assertEquals(400, shared.entries().distinct().size)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test fun logsRedactBeforeTruncationAndOmitExceptionBodies() {
        val secret = "private-value"
        for (input in listOf("Bearer $secret", "sk-$secret", "X-Agy-App-Key: $secret",
            "Authorization: Bearer $secret", "accessKey=$secret", "access-key=\"$secret words\"",
            "{\"apiKey\":\"$secret\"}", "api_key=$secret", "secret='$secret'", "password=$secret",
            "https://example/path?key=$secret&access_key=$secret&api_key=$secret&token=$secret")) {
            val redacted = TheaterLogRedactor.redact(input)
            assertFalse(redacted, redacted.contains(secret))
            assertTrue(redacted, redacted.contains("[REDACTED]"))
        }
        assertEquals("password=[REDACTED]", TheaterLogRedactor.redact("password=\"" + "sensitive ".repeat(5000)))
        assertEquals(200, TheaterLogRedactor.field("status", "a".repeat(300)).length)
        TheaterLog.w("Test", "redaction_probe", IllegalStateException("小说正文草稿原文"), mapOf("apiKey" to secret, "requestId" to "小说正文草稿原文"))
        val dump = TheaterLog.exportText(mapOf("accessKey" to secret))
        assertFalse(dump.contains(secret))
        assertFalse(dump.contains("小说正文草稿原文"))
        assertTrue(dump.contains("errorClass=IllegalStateException"))
    }

    @Test fun imageIdentityFollowsPinnedGatewayOrUnpairedOrigin() {
        val path = "/__app_api/image?project=p&file=x"
        val usb = "http://127.0.0.1:8788$path"
        val wifi = "https://lan:8789$path"
        assertEquals("gw:4:gw-a:$path", GatewayImageCacheLogic.relativeKey(usb, "gw-a"))
        assertEquals(GatewayImageCacheLogic.relativeKey(usb, "gw-a"), GatewayImageCacheLogic.relativeKey(wifi, "gw-a"))
        assertNotEquals(GatewayImageCacheLogic.relativeKey(usb, "gw-a"), GatewayImageCacheLogic.relativeKey(usb, "gw-b"))
        assertNotEquals(GatewayImageCacheLogic.requestKey(usb, "gw-a", false), GatewayImageCacheLogic.requestKey(usb, "gw-b", false))
        assertNotEquals(GatewayImageCacheLogic.requestKey(usb, "gw-a", false), GatewayImageCacheLogic.requestKey(usb, "gw-a", true))
        assertNotEquals(GatewayImageCacheLogic.relativeKey(wifi), GatewayImageCacheLogic.relativeKey(usb))
        assertEquals(GatewayImageCacheLogic.relativeKey("https://lan$path"), GatewayImageCacheLogic.relativeKey("https://LAN:443$path"))
    }

    private fun store(dao: MemoryDao) = TheaterCacheStore(dao.cacheDao, dao.localDao, Json, Dispatchers.Unconfined)
    private fun chapter(session: String, source: String, marker: String) = TheaterResponse(
        ok = true, project = ProjectMeta(id = "p"), activeSessionId = session, activeSource = source,
        messages = listOf(TheaterMessage(id = marker)),
    )

    @Test fun crashIsOnDiskBeforeReturningEvenWithAPendingSnapshot() {
        val dir = Files.createTempDirectory("theater-crash").toFile()
        dir.deleteOnExit()
        val file = dir.resolve("theater.log").apply { deleteOnExit() }
        TheaterLog.attachDiskSink(dir)
        TheaterLog.i("Test", "before_crash")
        val error = IOException("private crash body", IllegalStateException("private cause body"))
        val first = StackTraceElement("W1.M1", "a", "privateFile", 11)
        val second = StackTraceElement("T2", "b", "privateFile", 27)
        val third = StackTraceElement("com.ye.zhijiantheater.Example", "run", "privateFile", 30)
        val longClass = "generated." + "Nested".repeat(30)
        val longFrame = StackTraceElement(longClass, "key", "privateFile", 77)
        for ((stack, frames) in listOf(arrayOf(first, second, third) to "W1.M1.a:11 <- T2.b:27 <- com.ye.zhijiantheater.Example.run:30",
            arrayOf(second) to "T2.b:27", arrayOf(longFrame, longFrame) to "$longClass.key:77 <- $longClass.key:77")) {
            error.stackTrace = stack
            TheaterLog.recordUncaughtCrashSync(error)
            for (log in listOf(file.readText(), TheaterLog.exportText())) {
                val last = log.lineSequence().last { "uncaught_crash" in it }
                assertTrue(last, "errorClass=IOException" in last)
                assertTrue(last, "causeClass=IllegalStateException" in last)
                assertTrue(last, last.endsWith("frames=$frames"))
                assertFalse(last.contains("private"))
            }
        }
    }

    @Test fun unpinnedLegacyDataIsSealedOnlyAfterNewMacCredentialsCommit() = runBlocking {
        val a = ConnectionConfig(primaryUrl = "https://mac-a", lanUrl = "https://lan-a", accessKey = "a")
        val b = VerifiedPairing("https://mac-b", "", "b", "mac-b", BootstrapResponse(gatewayId = "mac-b"))
        for (oldId in listOf("", "mac-a")) {
            val dao = MemoryDao()
            val cache = store(dao)
            for (key in listOf("draft", "receipts")) cache.writeState(key, String.serializer(), "old")
            cache.write("bootstrap", BootstrapResponse.serializer(), BootstrapResponse(gatewayId = oldId))
            cache.writeTheater(chapter("s", "app", "private"), "")
            for (failure in listOf(IOException("disk full"), CancellationException("obsolete"))) {
                try {
                    cache.commitVerifiedPairing("", a, b) { throw failure }
                    fail("expected original commit failure")
                } catch (err: Exception) {
                    assertSame(failure, err)
                }
                assertNull(dao.localDao.get("legacy_namespace_owner"))
                assertEquals("old", store(dao).readState("draft", String.serializer(), ""))
            }
            // Simulate process death AFTER atomic DataStore commit (gatewayId=b + legacySealRequired=true)
            // and BEFORE Room sealLegacyNamespace() runs.
            var pendingSeal = false
            try {
                cache.commitVerifiedPairing("", a, b) { sealRequired ->
                    assertTrue(sealRequired)
                    pendingSeal = true
                    throw IOException("simulated crash before room seal")
                }
            } catch (_: IOException) {
            }
            assertNull(dao.localDao.get("legacy_namespace_owner"))
            val crashRestart = TheaterCacheStore(dao.cacheDao, dao.localDao, Json, Dispatchers.Unconfined,
                isLegacySealRequired = { pendingSeal }, clearLegacySealRequired = { pendingSeal = false })
            assertFalse(crashRestart.claimLegacyNamespace(b.gatewayId))
            assertFalse(pendingSeal)
            assertEquals("__sealed_unclaimed__", dao.localDao.get("legacy_namespace_owner")?.json)
            for (key in listOf("draft", "receipts")) assertEquals("", crashRestart.readState(key, String.serializer(), "", b.gatewayId))
            assertNull(crashRestart.read("bootstrap", BootstrapResponse.serializer(), b.gatewayId))
            assertNull(crashRestart.readTheater("p", null, null, b.gatewayId))

            // Also verify normal commit + post-commit cancellation still seals via NonCancellable.
            val dao2 = MemoryDao()
            val cache2 = store(dao2)
            cache2.writeState("draft", String.serializer(), "old")
            val committed = launch {
                cache2.commitVerifiedPairing("", a, b) { sealRequired ->
                    assertTrue(sealRequired)
                    assertNull(dao2.localDao.get("legacy_namespace_owner"))
                    cancel("cancelled after durable commit")
                }
            }
            committed.join()
            assertTrue(committed.isCancelled)
            assertEquals("__sealed_unclaimed__", dao2.localDao.get("legacy_namespace_owner")?.json)
            val restart = store(dao2)
            assertFalse(restart.claimLegacyNamespace(b.gatewayId))
            assertEquals("", restart.readState("draft", String.serializer(), "", b.gatewayId))
        }
        assertFalse(TheaterCacheLogic.shouldSealLegacy("", a, "https://LAN-A:443/path", "a"))
        assertTrue(TheaterCacheLogic.shouldSealLegacy("", a, a.primaryUrl, "b"))
        assertTrue(TheaterCacheLogic.shouldSealLegacy("", a, b.primaryUrl, "a"))
    }

    @Test fun identifiedLegacyBootstrapRejectsForeignClaimWithoutReservingOwner() = runBlocking {
        val dao = MemoryDao()
        dao.cacheDao.put(CachedPayloadEntity("bootstrap", """{"gatewayId":"a","future":true}""", 1))
        val cache = store(dao)
        assertFalse(cache.claimLegacyNamespace("b"))
        assertNull(dao.localDao.get("legacy_namespace_owner"))
        assertTrue(cache.claimLegacyNamespace("a"))
        cache.sealLegacyNamespace()
        assertTrue(store(dao).claimLegacyNamespace("a"))
    }

    @Test fun aTimedOutDrainCannotCommitEvenOnImmediateRetry() = runTest {
        val registry = GatewayWorkRegistry()
        val work = GatewayWorkScope(backgroundScope)
        val release = CompletableDeferred<Unit>()
        work.launch(start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { withContext(NonCancellable) { release.await() } }
        }
        var draft = "last visible"
        registry.register(GatewayWorkOwner(work, {}, {}, { draft = "" }))
        repeat(2) {
            val start = testScheduler.currentTime
            try {
                registry.switch(BootstrapResponse()) { fail("old write still running") }
                fail("missing timeout")
            } catch (err: IOException) {
                assertEquals("旧网关任务收尾超时，请稍后重试", err.message)
            }
            assertEquals(3_000L, testScheduler.currentTime - start)
            assertTrue(work.isActive)
            assertEquals("last visible", draft)
        }
        release.complete(Unit)
        registry.switch(BootstrapResponse()) {}
        assertEquals("", draft)
    }

    @Test fun identicalProjectKeysRemainIndependentAcrossGateways() = runBlocking {
        val cache = store(MemoryDao())
        val text = String.serializer()
        val stateKeys = listOf("draft", "note", "novel_model", "receipts", "stream_cursor").map { TheaterCacheLogic.stateKey(it, "p") }
        for (gw in listOf("gw-a", "gw-b", "")) {
            for (key in stateKeys) {
                assertEquals("", cache.readState(key, text, "", gw))
                cache.writeState(key, text, "local/$gw", gw)
            }
            assertNull(cache.read("bootstrap", BootstrapResponse.serializer(), gw))
            assertNull(cache.readTheater("p", "s", "app", gw))
            cache.write("bootstrap", BootstrapResponse.serializer(), BootstrapResponse(ok = true, gatewayId = gw), gw)
            cache.writeTheater(chapter("s", "app", "turn/$gw"), gw)
        }
        for (gw in listOf("gw-b", "", "gw-a")) {
            for (key in stateKeys) assertEquals("local/$gw", cache.readState(key, text, "", gw))
            assertEquals(gw, cache.read("bootstrap", BootstrapResponse.serializer(), gw)?.gatewayId)
            assertEquals("turn/$gw", cache.readTheater("p", null, null, gw)?.messages?.single()?.id)
        }
        cache.writeState("action_phrases", text, "global", "gw-a")
        assertEquals("global", cache.readState("action_phrases", text, "", "gw-b"))
    }

    @Test fun onlyFirstPinMayReadLegacyDataEvenAfterRestartAndDeletion() = runBlocking {
        val dao = MemoryDao()
        val key = TheaterCacheLogic.stateKey("draft", "p")
        dao.localDao.put(LocalStateEntity(key, "\"old draft\"", 1))
        dao.cacheDao.put(CachedPayloadEntity("bootstrap", "\"old book\"", 1))
        val old = chapter("s", "app", "legacy")
        dao.cacheDao.put(CachedPayloadEntity("theater:p", Json.encodeToString(TheaterResponse.serializer(), old), 1))
        val older = chapter("previous", "desktop", "earlier")
        dao.cacheDao.put(CachedPayloadEntity(TheaterCacheLogic.stateKey("theater_session", "p", "previous", "desktop"),
            Json.encodeToString(TheaterResponse.serializer(), older), 1))
        val cache = store(dao)
        // Before any gateway claims legacy, an offline blank gatewayId can still read and update legacy data
        assertEquals("old draft", cache.readState(key, String.serializer(), "", ""))
        cache.writeState(key, String.serializer(), "offline edit", "")
        assertEquals("offline edit", cache.readState(key, String.serializer(), "", "gw-a"))
        val restart = store(dao)
        assertEquals("", restart.readState(key, String.serializer(), "", ""))
        assertEquals("", restart.readState(key, String.serializer(), "", "gw-b"))
        assertNull(restart.read("bootstrap", String.serializer(), "gw-b"))
        assertNull(restart.readTheater("p", null, null, "gw-b"))
        assertEquals(older, restart.readTheater("p", "previous", null, "gw-a"))
        assertEquals(old, restart.readTheater("p", null, null, "gw-a"))
        assertEquals("old book", restart.read("bootstrap", String.serializer(), "gw-a"))
        restart.writeState(key, String.serializer(), "new draft", "gw-b")
        assertEquals("offline edit", restart.readState(key, String.serializer(), "", "gw-a"))
        restart.deleteState(key, "gw-a")
        assertEquals("", restart.readState(key, String.serializer(), "", "gw-a"))
        assertEquals("new draft", restart.readState(key, String.serializer(), "", "gw-b"))
    }

    @Test fun gatewaySwitchedErrorIsNeitherCancellationNorOffline() {
        val error: Exception = GatewaySwitchedException()
        assertFalse(error is CancellationException)
        assertFalse(TheaterCacheLogic.isOfflineFailure(error))
    }

    @Test fun stalePairingDoesNotCancelRunningWorkAndSlowWritesTimeOut() = runBlocking {
        val parent = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val registry = GatewayWorkRegistry()
            val scope = GatewayWorkScope(parent)
            val active = scope.launch(start = CoroutineStart.UNDISPATCHED) { awaitCancellation() }
            var committed = false
            var draft = "unsaved"
            fun timeouts() = TheaterLog.exportText().lineSequence().count { "W Gateway finish_writes_timeout" in it }
            val before = timeouts()
            registry.register(GatewayWorkOwner(scope, { delay(10_000) }, { error("disk full") }, { draft = "" }))
            try {
                registry.switch(BootstrapResponse(), isCurrent = { false }) { committed = true }
                fail("expected stale pairing cancellation")
            } catch (_: CancellationException) {
            }
            assertTrue(active.isActive)
            assertFalse(committed)
            try {
                registry.switch(BootstrapResponse(), isCurrent = { true }) { committed = true }
                fail("an unsaved draft must abort the switch")
            } catch (err: IllegalStateException) {
                assertEquals("disk full", err.message)
            }
            assertFalse(committed)
            assertEquals(before + 1, timeouts())
            assertEquals("unsaved", draft)
            assertTrue(scope.isActive)
        } finally {
            parent.cancel()
        }
    }

    @Test fun switchingWaitsForOldReceiptCleanupAndResetsProjectState() = runBlocking {
        val parent = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val registry = GatewayWorkRegistry()
            val cache = store(MemoryDao())
            var gw = "gw-a"
            val owners = (1..2).map { window ->
                val scope = GatewayWorkScope(parent)
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        awaitCancellation()
                    } finally {
                        withContext(NonCancellable) {
                            yield()
                            cache.writeState("receipts/$window", String.serializer(), "pending", gw)
                        }
                    }
                }
                GatewayWorkOwner(scope, {}, {}, {}).also(registry::register)
            }
            registry.switch(BootstrapResponse()) { gw = "gw-b" }
            for (window in 1..2) {
                assertEquals("pending", cache.readState("receipts/$window", String.serializer(), "", "gw-a"))
                assertEquals("", cache.readState("receipts/$window", String.serializer(), "", "gw-b"))
                assertTrue(owners[window - 1].scope.isActive)
            }
            val receipt = SendReceipt("r", "p", "s", "", "", SendReceiptStatus.NEEDS_VERIFICATION)
            val previous = TheaterUiState(session = SessionState(pendingReceipts = mapOf("r" to receipt)),
                director = DirectorState(oneShotDirectorNote = "old"))
            assertEquals(SessionState(), previous.afterGatewaySwitch().session)
            assertEquals(DirectorState(), previous.afterGatewaySwitch().director)
        } finally {
            parent.cancel()
        }
    }

    @Test fun switchWaitsForDisposedWindowsAndReopensWindowsCreatedDuringFailure() = runBlocking {
        val registry = GatewayWorkRegistry()
        val parent = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val retiring = GatewayWorkOwner(GatewayWorkScope(parent), {}, {}, {})
            registry.register(retiring)
            val cleaning = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            retiring.scope.launch {
                try { awaitCancellation() } finally {
                    withContext(NonCancellable) { cleaning.complete(Unit); release.await() }
                }
            }
            registry.unregister(retiring)
            cleaning.await()
            val switching = async(start = CoroutineStart.UNDISPATCHED) {
                try {
                    registry.switch(BootstrapResponse()) { throw IOException("disk unavailable") }
                    fail("expected commit failure")
                } catch (ce: CancellationException) { throw ce }
                catch (failure: IOException) { assertEquals("disk unavailable", failure.message) }
            }
            assertFalse(switching.isCompleted)
            val scope = GatewayWorkScope(parent)
            var initialized = false
            registry.register(GatewayWorkOwner(scope, {}, {}, {}, { initialized = scope.isActive }))
            assertFalse(scope.isActive)
            release.complete(Unit)
            switching.await()
            assertTrue(initialized)
        } finally {
            parent.cancel()
        }
    }

    @Test fun racingStoreInstancesAgreeOnOneOwner() = runBlocking {
        val dao = MemoryDao()
        val gate = CompletableDeferred<Unit>()
        val contenders = (1..8).map {
            async(Dispatchers.Default) { gate.await(); store(dao).claimLegacyNamespace("gw-$it") }
        }
        gate.complete(Unit)
        assertEquals(1, contenders.awaitAll().count { it })
    }

    @Test fun snapshotAliasesResolveOnlyOneHopWithinTheirChapterAndNamespace() = runBlocking {
        val dao = MemoryDao()
        val cache = store(dao)
        val first = chapter("one", "app", "x")
        val latest = chapter("two", "desktop", "y")
        cache.writeTheater(first, "gw-a")
        assertEquals(1, dao.payloads.values.count { !it.json.startsWith("@ref:") })
        assertEquals(2, dao.payloads.values.count { it.json.startsWith("@ref:") })
        cache.writeTheater(latest, "gw-a")
        assertEquals(first, cache.readTheater("p", "one", null, "gw-a"))
        assertEquals(first, cache.readTheater("p", "one", "app", "gw-a"))
        assertEquals(first, cache.readTheater("p", null, "app", "gw-a"))
        assertEquals(latest, cache.readTheater("p", null, "desktop", "gw-a"))
        assertEquals(latest, cache.readTheater("p", null, null, "gw-a"))
        assertNull(cache.readTheater("p", "one", "desktop", "gw-a"))
        assertNull(cache.readTheater("p", "missing", null, "gw-a"))
        val index = TheaterCacheLogic.scopedKey("gw-a", "theater:p")
        val canonical = requireNotNull(dao.payloads[index]).json.removePrefix("@ref:")
        cache.writeTheater(latest.copy(activeSource = "app"), "gw-b")
        val foreign = requireNotNull(dao.payloads[TheaterCacheLogic.scopedKey("gw-b", "theater:p")]).json
        dao.cacheDao.put(CachedPayloadEntity(index, foreign, 1))
        assertNull(cache.readTheater("p", null, null, "gw-a"))
        dao.cacheDao.put(CachedPayloadEntity(index, "@ref:$canonical", 1))
        dao.cacheDao.put(CachedPayloadEntity(canonical, "@ref:$index", 1))
        assertNull(cache.readTheater("p", null, null, "gw-a"))
    }

    @Test fun failedBootstrapWriteKeepsOldPayloadsAndReturnsOnlineShelf() = runBlocking {
        val dao = MemoryDao()
        val failing = object : CacheDao by dao.cacheDao {
            override suspend fun put(entity: CachedPayloadEntity) { throw IOException("disk unavailable") }
        }
        dao.cacheDao.put(CachedPayloadEntity("chapter", "{}", 1))
        val cache = TheaterCacheStore(failing, dao.localDao, Json, Dispatchers.Unconfined)
        val result = cache.load("bootstrap", String.serializer(), { true }, "a", afterWrite = {
            fail("pruning before durable bootstrap")
        }) { "online shelf" }
        assertEquals(RepoResult("online shelf"), result)
        assertNotNull(dao.cacheDao.get("chapter"))
    }

    @Test fun pruningKeepsTheExactThirtyDayBoundaryAndEveryLocalState() = runBlocking {
        val dao = MemoryDao()
        val cutoff = 24L * 60 * 60 * 1000
        val now = cutoff + 30L * 24 * 60 * 60 * 1000
        val oldA = TheaterCacheLogic.scopedKey("a", "chapter:old")
        val boundaryA = TheaterCacheLogic.scopedKey("a", "chapter:boundary")
        val oldB = TheaterCacheLogic.scopedKey("b", "chapter:old")
        for (key in listOf("legacy", oldA, oldB)) dao.cacheDao.put(CachedPayloadEntity(key, "{}", 0))
        dao.cacheDao.put(CachedPayloadEntity(boundaryA, "{}", cutoff))
        dao.localDao.put(LocalStateEntity("draft", "{}", 1))
        val shelves = listOf("bootstrap", TheaterCacheLogic.scopedKey("a", "bootstrap"), TheaterCacheLogic.scopedKey("b", "bootstrap"))
        shelves.forEach { dao.cacheDao.put(CachedPayloadEntity(it, "\"offline shelf\"", 1)) }
        val cache = store(dao)
        suspend fun load(fetch: () -> String) = cache.load("bootstrap", String.serializer(), { true }, "a",
            afterWrite = { cache.pruneStaleCache(" a ", now) }) { fetch() }
        assertTrue(load { throw IOException("offline for 31 days") }.fromCache)
        assertNotNull(dao.cacheDao.get(oldA))
        // Non-owner online prune for B must not remove A's chapters or A-owned legacy rows
        val oldB2 = TheaterCacheLogic.scopedKey("b", "chapter:old2")
        dao.cacheDao.put(CachedPayloadEntity(oldB2, "{}", 0))
        cache.pruneStaleCache("b", now)
        assertNull(dao.cacheDao.get(oldB))
        assertNull(dao.cacheDao.get(oldB2))
        assertNotNull(dao.cacheDao.get(oldA))
        assertNotNull(dao.cacheDao.get("legacy"))
        // Restore oldB so we also assert A's online prune never touches B
        dao.cacheDao.put(CachedPayloadEntity(oldB, "{}", 0))
        assertFalse(load { "online shelf" }.fromCache)
        val main = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val code = main.walkTopDown().single { it.name == "TheaterRepository.kt" }.readText().substringAfter("suspend fun loadBootstrap")
        assertTrue(code.substringBefore("suspend fun loadTheater").contains("afterWrite = { cache.pruneStaleCache(gatewayId()) }"))
        assertFalse(main.walkTopDown().single { it.name == "ZhijianApp.kt" }.readText().contains("pruneStaleCache"))
        // A owns legacy namespace so A's online prune cleans oldA and expired legacy while keeping boundaryA, oldB, and all bootstraps
        assertEquals(setOf(boundaryA, oldB) + shelves, dao.payloads.keys)
        assertNotNull(dao.localDao.get("draft"))
    }
}

internal class MemoryDao(private val checkThread: () -> Unit = {}) {
    val payloads = ConcurrentHashMap<String, CachedPayloadEntity>()
    val states = ConcurrentHashMap<String, LocalStateEntity>()
    var reads = 0

    val cacheDao = object : CacheDao {
        override suspend fun get(key: String): CachedPayloadEntity? {
            checkThread()
            reads++
            return payloads[key]
        }
        override suspend fun put(entity: CachedPayloadEntity) {
            checkThread()
            payloads[entity.cacheKey] = entity
        }
        override suspend fun putAll(entities: List<CachedPayloadEntity>) {
            for (row in entities) put(row)
        }
        override suspend fun newestKeys(prefix: String, prefixEnd: String, suffix: String): List<String> =
            payloads.values.filter { it.cacheKey >= prefix && it.cacheKey < prefixEnd && it.cacheKey.endsWith(suffix) }
                .sortedWith(compareByDescending<CachedPayloadEntity> { it.updatedAt }.thenByDescending { it.cacheKey })
                .map { it.cacheKey }

        override suspend fun pruneOlderThanInRange(cutoffMs: Long, prefix: String, prefixEnd: String, bootstrapKey: String) {
            checkThread()
            payloads.entries.removeIf { (key, row) ->
                row.updatedAt < cutoffMs && key >= prefix && key < prefixEnd && key != bootstrapKey
            }
        }
        override suspend fun pruneLegacyOlderThan(cutoffMs: Long) {
            checkThread()
            payloads.entries.removeIf { (key, row) ->
                row.updatedAt < cutoffMs && key != "bootstrap" && !key.startsWith("gw:")
            }
        }
    }
    val localDao = object : LocalStateDao {
        override suspend fun get(key: String): LocalStateEntity? {
            checkThread()
            return states[key]
        }
        override suspend fun put(entity: LocalStateEntity) {
            checkThread()
            states[entity.stateKey] = entity
        }
        override suspend fun putIfAbsent(entity: LocalStateEntity) {
            checkThread()
            states.putIfAbsent(entity.stateKey, entity)
        }
        override suspend fun delete(key: String) {
            checkThread()
            states.remove(key)
        }
    }
}
