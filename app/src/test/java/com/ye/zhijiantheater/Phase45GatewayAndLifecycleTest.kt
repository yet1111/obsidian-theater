package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.*
import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.model.*
import com.ye.zhijiantheater.data.network.*
import com.ye.zhijiantheater.ui.*
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.Executors
import kotlinx.coroutines.*
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class Phase45GatewayAndLifecycleTest {
    private fun source(path: String): String = File(
        System.getProperty("phase45.sourceRoot", "src/main/java/com/ye/zhijiantheater"), path,
    ).readText()

    @Test fun probesNeverPersistIdentity() {
        val transport = source("data/network/GatewayTransport.kt")
        val probe = transport.substringAfter("private suspend fun probe(").substringBefore("suspend fun resolveConnection(")
        val resolve = transport.substringAfter("private suspend fun resolveConnectionNow(")
        assertFalse(probe.contains("prefs.setGatewayId"))
        assertFalse(resolve.contains("prefs.setGatewayId"))
        assertFalse(source("data/network/GatewayClient.kt").contains("prefs.setGatewayId"))
    }

    @Test fun runtimeCredentialUpdatesUseTheConnectionLock() {
        val transport = source("data/network/GatewayTransport.kt")
        assertTrue(transport.contains("suspend fun updateRuntimeCredentials"))
        assertFalse(transport.contains("fun setRuntimeCredentials"))
        val update = transport.substringAfter("suspend fun updateRuntimeCredentials").substringBefore("suspend fun commitPairing")
        assertTrue(update.contains("connectionMutex.withLock"))
        val install = transport.substringAfter("private fun replaceAuthSnapshot").substringBefore("suspend fun updateRuntimeCredentials")
        assertTrue(install.contains("lastProbeFinishedNs = 0L"))
        assertTrue(install.contains("lastProbeError = null"))
    }

    @Test fun repositoryUsesInjectedIoAndCachedBootstrapEntryPoint() {
        val repository = source("data/TheaterRepository.kt")
        assertTrue(repository.contains("ioDispatcher: CoroutineDispatcher = Dispatchers.IO"))
        assertTrue(repository.contains("suspend fun readCachedBootstrap"))
        assertFalse(repository.contains("old" + "!".repeat(2)))
    }

    @Test fun everyPinnedCandidateRequiresAnExactNonemptyIdentity() {
        for (candidate in listOf("", " ", "another", "pinned ")) {
            assertFalse(GatewayIdentityLogic.matches("pinned", candidate))
        }
        assertTrue(GatewayIdentityLogic.matches("pinned", "pinned"))
        assertFalse(GatewayIdentityLogic.matches("", "stranger"))
        assertFalse(GatewayIdentityLogic.matches("", ""))
    }

    @Test fun loopbackUsesParsedHostInsteadOfSubstrings() {
        assertTrue(GatewayIdentityLogic.isLoopback("http://127.0.0.1:8788"))
        assertTrue(GatewayIdentityLogic.isLoopback("https://LOCALHOST:8789"))
        for (url in listOf(
            "https://127.0.0.1.evil.example", "https://evil.example/127.0.0.1",
            "https://127.0.0.1@evil.example", "https://evil.example?q=localhost", "garbage",
        )) assertFalse(GatewayIdentityLogic.isLoopback(url))
    }

    @Test fun legacyMigrationRequiresCredentialsMissingPinAndConfiguredOrigin() {
        val credential = UUID.randomUUID().toString()
        assertTrue(GatewayIdentityLogic.canMigrate(credential, "", "gateway", true))
        assertFalse(GatewayIdentityLogic.canMigrate(credential, "", "gateway", false))
        assertFalse(GatewayIdentityLogic.canMigrate(credential, "pinned", "gateway", true))
        assertFalse(GatewayIdentityLogic.canMigrate(credential, "", "", true))
        assertFalse(GatewayIdentityLogic.canMigrate("", "", "gateway", true))
    }

    @Test fun successfulPairingValidatesWithTemporaryCredentialsBeforeCommit() = runBlocking {
        val events = mutableListOf<String>()
        val credential = UUID.randomUUID().toString()
        var committed: VerifiedPairing? = null
        val pairing = PairingCoordinator(
            probe = {
                events += "ping"
                ping()
            },
            bootstrap = { url, key ->
                assertEquals("http://127.0.0.1:8788", url)
                assertTrue(key == credential)
                assertNull(committed)
                events += "online bootstrap"
                BootstrapResponse(ok = true, gatewayId = "gateway")
            },
            commit = { verified, _ ->
                events += "commit"
                committed = verified
            },
        )
        val result = pairing.pair("http://127.0.0.1:8788/", credential) { true }
        assertNotNull(result)
        assertTrue(committed?.accessKey == credential)
        assertEquals(listOf("ping", "online bootstrap", "commit"), events)
    }

    @Test fun failedUnauthorizedOrChangedIdentityPairingPreservesExistingCredentials() = runBlocking {
        val oldCredential = UUID.randomUUID().toString()
        val newCredential = UUID.randomUUID().toString()
        for (failure in listOf("unauthorized", "offline", "not ok", "changed id", "missing id", "malformed")) {
            var stored = oldCredential
            val pairing = PairingCoordinator(
                probe = { ping() },
                bootstrap = { _, _ ->
                    when (failure) {
                        "unauthorized" -> throw GatewayAuthException("unauthorized")
                        "offline" -> throw IOException("offline")
                        "not ok" -> BootstrapResponse(ok = false)
                        "changed id" -> BootstrapResponse(ok = true, gatewayId = "other")
                        "malformed" -> throw SerializationException("malformed")
                        else -> BootstrapResponse(ok = true)
                    }
                },
                commit = { verified, _ -> stored = verified.accessKey },
            )
            try {
                pairing.pair("http://localhost:8788", newCredential) { true }
                fail("Pairing should fail")
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (err: Exception) {
                assertTrue(stored == oldCredential)
            }
        }
    }

    @Test fun cancelledOrObsoletePairingNeverCommits() = runBlocking {
        var commits = 0
        val credential = UUID.randomUUID().toString()
        val obsolete = PairingCoordinator(
            { ping() }, { _, _ -> BootstrapResponse(ok = true, gatewayId = "gateway") }, { _, _ -> commits++ },
        )
        assertNull(obsolete.pair("http://localhost:8788", credential) { false })
        val entered = CompletableDeferred<Unit>()
        val cancelled = PairingCoordinator(
            { ping() }, { _, _ ->
                entered.complete(Unit)
                awaitCancellation()
            }, { _, _ -> commits++ },
        )
        val job = launch { cancelled.pair("http://localhost:8788", credential) { true } }
        entered.await()
        job.cancelAndJoin()
        assertEquals(0, commits)
    }

    @Test fun deepLinksAlwaysPrefillWithoutReplacingStoredConfig() {
        val credential = UUID.randomUUID().toString()
        for (route in AppRoute.entries) {
            for (url in listOf("http://127.0.0.1:8788", "https://new.example:8789")) {
                val previous = TheaterUiState(route = route, connection = ConnectionState(
                    config = ConnectionConfig(accessKey = credential),
                ))
                val pending = PairingScreenLogic.prefill(previous, url, UUID.randomUUID().toString())
                assertEquals(AppRoute.PAIRING, pending.route)
                assertTrue(previous.connection.config === pending.connection.config)
                assertEquals(url, pending.connection.pendingPairUrl)
                assertFalse(pending.isLoading)
            }
        }
        val empty = PairingScreenLogic.prefill(TheaterUiState(), null, null)
        assertEquals(AppRoute.PAIRING, empty.route)
        assertEquals("http://127.0.0.1:8788", empty.connection.pendingPairUrl)
    }

    @Test fun loadingFinallyClearsAllFlagsOnlyForTheOwningSequence() {
        val state = TheaterUiState(isLoading = true, isRefreshing = true, isLoadingOlder = true)
        val finished = TheaterLoadLogic.finish(state, 2, 2)
        assertFalse(finished.isLoading)
        assertFalse(finished.isRefreshing)
        assertFalse(finished.isLoadingOlder)
        assertSame(state, TheaterLoadLogic.finish(state, 1, 2))
        val source = source("ui/TheaterLoadCoordinator.kt")
        assertTrue(source.substringAfter("finally {").contains("TheaterLoadLogic.finish"))
        assertTrue(source.contains("host.desiredSessionId = response.activeSessionId"))
        assertTrue(source.contains("host.desiredSource = response.activeSource"))
        assertTrue(TheaterLoadLogic.sessionChanged("deleted", "latest"))
        assertFalse(TheaterLoadLogic.sessionChanged("same", "same"))
        assertFalse(TheaterLoadLogic.sessionChanged(null, "latest"))
        assertFalse(TheaterLoadLogic.sessionChanged("deleted", ""))
    }

    @Test fun historyAndConfigurationRestorationDoNotConsumeLaunchAgain() {
        assertTrue(IntentLaunchLogic.shouldConsume(false, 0))
        assertFalse(IntentLaunchLogic.shouldConsume(true, 0))
        assertFalse(IntentLaunchLogic.shouldConsume(false, 0x00100000))
        assertFalse(IntentLaunchLogic.shouldConsume(true, 0x00100000))
    }

    @Test fun refreshRateNeverRequestsHigherResolutionOrMoreThan120Hz() {
        data class Mode(val width: Int, val height: Int, val hz: Float)
        val modes = listOf(Mode(1080, 2400, 60f), Mode(1080, 2400, 120f), Mode(1080, 2400, 144f),
            Mode(1080, 2400, 165f), Mode(1440, 3200, 120f))
        fun best(items: List<Mode>) = IntentLaunchLogic.bestRefreshMode(
            items, 1080, 2400, { it.width to it.height }, { it.hz },
        )
        assertEquals(120f, best(modes)?.hz)
        assertEquals(60f, best(modes.filter { it.hz != 120f })?.hz)
        assertNull(best(modes.filter { it.hz > 120.5f }))
        assertEquals(120.5f, best(listOf(Mode(1080, 2400, 120.5f)))?.hz)
    }

    @Test fun gatewayImageKeysReusePathAndQueryAcrossUsbAndWifi() {
        val path = "/__app_api/image?project=a%2Fb&file=portrait.png&rev=2"
        assertEquals("gw:2:gw:$path", GatewayImageCacheLogic.relativeKey("http://127.0.0.1:8788$path", "gw"))
        assertEquals("gw:2:gw:$path", GatewayImageCacheLogic.relativeKey("https://lan.example:8789$path#fragment", "gw"))
        assertNotEquals(GatewayImageCacheLogic.relativeKey("https://a$path"),
            GatewayImageCacheLogic.relativeKey("https://a${path.replace("rev=2", "rev=3")}"))
        assertNull(GatewayImageCacheLogic.relativeKey("file:///__app_api/image"))
        assertNull(GatewayImageCacheLogic.relativeKey("https://example.com/image"))
    }

    @Test fun mergeBoundsSnapshotsAndKeepsAuthoritativeEditsAndDeletes() {
        val old = theater((0..449).map { TheaterMessage(id = "$it", text = "old") })
        val latest = theater((440..500).filter { it != 445 }.map { TheaterMessage(id = "$it", text = "new") }, true)
        val merged = TheaterCacheLogic.merge(old, latest)
        assertEquals(400, merged.messages.size)
        assertEquals("500", merged.messages.last().id)
        assertFalse(merged.messages.any { it.id == "445" })
        assertEquals("new", merged.messages.first { it.id == "440" }.text)
        assertTrue(merged.hasMore)
        val replacement = latest.copy(hasMore = false)
        assertEquals(replacement, TheaterCacheLogic.merge(old, replacement))
        assertEquals(latest, TheaterCacheLogic.merge(old.copy(activeSessionId = "other"), latest))
    }

    @Test fun onlyConnectionFailuresPermitOfflineFallback() {
        assertTrue(TheaterCacheLogic.isOfflineFailure(IOException("offline")))
        assertTrue(TheaterCacheLogic.isOfflineFailure(SocketTimeoutException("timeout")))
        for (error in listOf(GatewayHttpException("404"), GatewayHttpException("500"),
            GatewayAuthException("401"), SerializationException("protocol"), IllegalStateException("invalid"))) {
            assertFalse(TheaterCacheLogic.isOfflineFailure(error))
        }
    }

    @Test fun resolverPreservesProtocolAndHttpErrorsInsteadOfConvertingThemToOffline() {
        assertNull(GatewayIdentityLogic.nonConnectionFailure(IOException("offline")))
        for (error in listOf(GatewayHttpException("500"), GatewayAuthException("401"), SerializationException("bad"))) {
            assertSame(error, GatewayIdentityLogic.nonConnectionFailure(error))
        }
        val transport = source("data/network/GatewayTransport.kt")
        assertTrue(transport.contains("probeError?.let { throw it }"))
        assertTrue(transport.contains("lastProbeError: Exception?"))
    }

    @Test fun cacheJsonAndRoomOperationsRunOnInjectedIoDispatcher() = runBlocking {
        var ioThread: Thread? = null
        Executors.newSingleThreadExecutor {
            Thread(it, "cache-io").also { thread -> ioThread = thread }
        }.asCoroutineDispatcher().use { io ->
            val dao = MemoryDao { assertSame(ioThread, Thread.currentThread()) }
            val serializer = object : KSerializer<String> {
                override val descriptor = String.serializer().descriptor
                override fun serialize(encoder: Encoder, value: String) {
                    assertSame(ioThread, Thread.currentThread())
                    encoder.encodeString(value)
                }
                override fun deserialize(decoder: Decoder): String {
                    assertSame(ioThread, Thread.currentThread())
                    return decoder.decodeString()
                }
            }
            val cache = TheaterCacheStore(dao.cacheDao, dao.localDao, Json, io)
            cache.write("payload", serializer, "cached")
            assertEquals("cached", cache.read("payload", serializer))
            cache.writeState("state", serializer, "local")
            assertEquals("local", cache.readState("state", serializer, ""))
            cache.deleteState("state")
            assertEquals("", cache.readState("state", serializer, ""))
        }
    }

    @Test fun cacheLoadRejectsHttpAndProtocolFailuresEvenWhenCacheExists() = runBlocking {
        val dao = MemoryDao()
        val cache = TheaterCacheStore(dao.cacheDao, dao.localDao, Json, Dispatchers.Unconfined)
        cache.write("bootstrap", String.serializer(), "old")
        val offline = cache.load("bootstrap", String.serializer(), { true }) { throw IOException("offline") }
        assertTrue(offline.fromCache)
        assertEquals("old", offline.data)
        for (error in listOf(GatewayHttpException("404"), GatewayAuthException("401"), SerializationException("bad"))) {
            val reads = dao.reads
            try {
                cache.load("bootstrap", String.serializer(), { true }) { throw error }
                fail("Expected original failure")
            } catch (actual: Exception) {
                assertSame(error, actual)
            }
            assertEquals(reads, dao.reads)
        }
        val online = cache.load("bootstrap", String.serializer(), { it.isNotBlank() }) { "new" }
        assertFalse(online.fromCache)
        assertEquals("new", cache.read("bootstrap", String.serializer()))
    }

    @Test fun snapshotWritesAreBoundedAndExplicitOfflineRequestsNeverUseAnotherChapter() = runBlocking {
        val dao = MemoryDao()
        val cache = TheaterCacheStore(dao.cacheDao, dao.localDao, Json, Dispatchers.Unconfined)
        val response = theater((0..500).map { TheaterMessage(id = "$it") })
        cache.writeTheater(response, "")
        assertEquals(3, dao.payloads.size)
        assertEquals(400, cache.readTheater("project", "session", "app")?.messages?.size)
        assertNull(cache.readTheater("project", "deleted", "app"))
        assertNull(cache.readTheater("project", "session", "desktop"))
        assertNull(cache.readTheater("another", null, null))
    }

    @Test fun bookshelfPublishesCacheBeforeStartingSlowOnlineRefresh() {
        val source = source("ui/ConnectionCoordinator.kt").substringAfter("fun loadBookshelf(")
        assertTrue(source.indexOf("repo.readCachedBootstrap()") < source.indexOf("repo.loadBootstrap("))
        assertTrue(source.indexOf("applyBootstrap(it, cached, offline = true)") < source.indexOf("repo.loadBootstrap("))
        val pairing = source("data/network/GatewayTransport.kt").substringAfter("suspend fun bootstrapWithCredentials")
            .substringBefore("private suspend fun <T> executeWithFailover")
        assertTrue(pairing.contains("pairingBootstrapClient.newCall(request)"))
        assertTrue(pairing.contains("no-cache, no-store"))
        assertFalse(pairing.contains("resolveConnection("))
        val transport = source("data/network/GatewayTransport.kt")
        assertTrue(transport.contains("private val pairingBootstrapClient"))
        assertTrue(transport.contains("readTimeout(30, TimeUnit.SECONDS)"))
        assertTrue(transport.contains("catch (_: SerializationException)"))
        val failoverCatch = transport.substringAfter("resolveConnection(lastMdnsUrl)\n            } catch (ce:")
        assertTrue(failoverCatch.substringBefore("val sameBaseRetryable").contains("throw io"))
    }

    @Test fun runtimeCredentialsWaitForTheSameLockAsConnectionResolution() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val preferences = MemoryConnectionPreferences {
            entered.complete(Unit)
            awaitCancellation()
        }
        val transport = GatewayTransport(preferences)
        val resolver = launch { transport.resolveConnection() }
        entered.await()
        val update = async { transport.updateRuntimeCredentials("https://new.example", "", UUID.randomUUID().toString()) }
        yield()
        assertFalse(update.isCompleted)
        resolver.cancelAndJoin()
        update.await()
        assertEquals("https://new.example", transport.activeBaseUrl.value)
    }

    @Test fun pairingDiskCommitAndRuntimeUpdateCannotInterleave() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val preferences = MemoryConnectionPreferences(onSave = {
            entered.complete(Unit)
            release.await()
        })
        val transport = GatewayTransport(preferences)
        val verified = VerifiedPairing(
            "https://paired.example", "", UUID.randomUUID().toString(), "gateway", BootstrapResponse(ok = true),
        )
        val commit = launch { transport.commitPairing(verified) }
        entered.await()
        val update = async { transport.updateRuntimeCredentials("https://new.example", "", UUID.randomUUID().toString()) }
        yield()
        assertFalse(update.isCompleted)
        release.complete(Unit)
        commit.join()
        update.await()
        assertEquals("gateway", transport.pinnedGatewayId.value)
        assertEquals("https://paired.example", preferences.config.primaryUrl)
        assertEquals("https://new.example", transport.activeBaseUrl.value)
    }

    @Test fun foreignAbsoluteImageUrlsCannotEnterThePinnedCache() = runBlocking {
        val prefs = MemoryConnectionPreferences()
        val transport = GatewayTransport(prefs)
        val credential = UUID.randomUUID().toString()
        transport.commitPairing(VerifiedPairing("http://127.0.0.1:8788", "https://lan-a:8789",
            credential, "gw-a", BootstrapResponse(ok = true)))
        val path = "/__app_api/image?project=p"
        assertTrue(transport.isPinnedImageOrigin("https://lan-a:8789$path", "gw-a"))
        assertTrue(transport.isPinnedImageOrigin("http://127.0.0.1:8788$path", "gw-a"))
        transport.commitPairing(VerifiedPairing("https://lan-b:8789", "", credential, "gw-b", BootstrapResponse(ok = true)))
        assertFalse(transport.isPinnedImageOrigin("https://lan-a:8789$path", "gw-b"))
        assertFalse(transport.isPinnedImageOrigin("http://127.0.0.1:8788$path", "gw-b"))
        assertFalse(transport.isPinnedImageOrigin("https://lan-b:8789$path", "gw-a"))
        assertTrue(transport.isPinnedImageOrigin("https://lan-b:8789$path", "gw-b"))
    }

    @Test fun queuedAndInFlightCoilCallsCannotFillAnEarlierGatewayKey() = runBlocking {
        val transport = GatewayTransport(MemoryConnectionPreferences())
        val base = "http://127.0.0.1:8788"
        suspend fun pair(id: String) {
            transport.commitPairing(VerifiedPairing(base, "", UUID.randomUUID().toString(), id, BootstrapResponse(ok = true)))
        }
        val request = okhttp3.Request.Builder().url("$base/__app_api/image")
            .tag(ImageGatewayRequest::class.java, ImageGatewayRequest("gw-a", true)).build()
        var dispatched = 0
        val client = transport.httpClient.newBuilder().addInterceptor { chain ->
            dispatched++
            runBlocking { pair("gw-b"); pair("gw-a") }
            okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                .code(200).message("OK").body("image".toResponseBody()).build()
        }.build()
        pair("gw-b")
        assertThrows(IOException::class.java) { client.newCall(request).execute().close() }
        assertEquals(0, dispatched)
        pair("gw-a")
        assertThrows(IOException::class.java) { client.newCall(request).execute().close() }
        assertEquals(1, dispatched)
    }

    @Test fun obsoletePairingWaitingOnConnectionLockDoesNotWritePreferences() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val preferences = MemoryConnectionPreferences {
            entered.complete(Unit)
            awaitCancellation()
        }
        val transport = GatewayTransport(preferences)
        val resolver = launch { transport.resolveConnection() }
        entered.await()
        var current = true
        val pairing = launch {
            transport.commitPairing(
                VerifiedPairing("https://obsolete.example", "", UUID.randomUUID().toString(), "gateway", BootstrapResponse()),
            ) { current }
        }
        yield()
        current = false
        resolver.cancelAndJoin()
        pairing.join()
        assertTrue(pairing.isCancelled)
        assertTrue(preferences.config.accessKey.isEmpty())
    }

    @Test fun resolverThrottleRetainsProtocolFailureInsteadOfReturningAnActiveUrl() = runBlocking {
        var reads = 0
        val failure = SerializationException("incompatible protocol")
        val transport = GatewayTransport(MemoryConnectionPreferences {
            reads++
            throw failure
        })
        repeat(2) {
            try {
                transport.resolveConnection()
                fail("Protocol failure must remain visible")
            } catch (actual: SerializationException) {
                assertSame(failure, actual)
            }
        }
        assertEquals(1, reads)
    }

    @Test fun legacyMigrationRequiresAuthenticatedMatchingIdentityBeforePinning() = runBlocking {
        val prefs = MemoryConnectionPreferences()
        val oldKey = UUID.randomUUID().toString()
        val newKey = UUID.randomUUID().toString()
        val server = java.net.ServerSocket(0, 16, java.net.InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val url = "http://127.0.0.1:$port"
        val pingId = java.util.concurrent.atomic.AtomicReference("b")
        val bootId = java.util.concurrent.atomic.AtomicReference("b")
        val bootOk = java.util.concurrent.atomic.AtomicBoolean(true)
        val accepted = java.util.concurrent.atomic.AtomicReference(newKey)
        val queries = java.util.concurrent.ConcurrentLinkedQueue<String>()
        val running = java.util.concurrent.atomic.AtomicBoolean(true)
        val worker = Thread {
            while (running.get()) {
                val socket = try { server.accept() } catch (_: IOException) { break }
                socket.use { s ->
                    val reader = s.getInputStream().bufferedReader(Charsets.UTF_8)
                    val target = reader.readLine()?.split(" ")?.getOrNull(1) ?: return@use
                    var keyHeader: String? = null
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        if (line.startsWith("X-Agy-App-Key:", ignoreCase = true)) {
                            keyHeader = line.substringAfter(':').trim()
                        }
                    }
                    val path = target.substringBefore('?')
                    val query = target.substringAfter('?', "")
                    val isPing = path.endsWith("/ping")
                    val authorized = isPing || (!path.startsWith("/reject/") && keyHeader == accepted.get())
                    if (!isPing) queries.add(query)
                    val json = if (isPing) """{"ok":true,"app":"zhijian-theater","gatewayId":"${pingId.get()}"}"""
                        else """{"ok":${authorized && bootOk.get()},"gatewayId":"${bootId.get()}"}"""
                    val body = json.toByteArray(Charsets.UTF_8)
                    val status = if (authorized) "200 OK" else "401 Unauthorized"
                    val header = "HTTP/1.1 $status\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                    val out = s.getOutputStream()
                    out.write(header.toByteArray(Charsets.UTF_8))
                    out.write(body)
                    out.flush()
                }
            }
        }.apply { isDaemon = true; start() }
        try {
            val old = ConnectionConfig(primaryUrl = url, lanUrl = "", accessKey = oldKey)
            prefs.config = old
            val transport = GatewayTransport(prefs)
            transport.migrateLegacyIdentity(port)
            assertEquals("", prefs.config.gatewayId)
            assertEquals("", transport.pinnedGatewayId.value)
            val dao = MemoryDao()
            val cache = TheaterCacheStore(dao.cacheDao, dao.localDao, Json, Dispatchers.Unconfined)
            cache.writeState("draft", String.serializer(), "A's draft")
            val pairing = PairingCoordinator(transport::probePairing, { u, k -> transport.bootstrapWithCredentials(u, k) },
                { p, isCur -> transport.commitPairing(p, false, isCur) })
            pairing.pair(url, newKey, aroundCommit = { candidate, _ ->
                cache.commitVerifiedPairing(transport.pinnedGatewayId.value, old, candidate) { seal ->
                    transport.commitPairing(candidate, seal) { true }
                }
            }) { true }
            assertEquals("b", prefs.config.gatewayId)
            assertEquals("", cache.readState("draft", String.serializer(), "", "b"))

            prefs.config = old
            accepted.set(oldKey)
            pingId.set("a")
            transport.migrateLegacyIdentity(port)
            assertEquals("", prefs.config.gatewayId)
            bootId.set("a")
            bootOk.set(false)
            transport.migrateLegacyIdentity(port)
            assertEquals("", prefs.config.gatewayId)
            bootOk.set(true)
            prefs.config = old.copy(primaryUrl = "$url/reject", lanUrl = url)
            transport.migrateLegacyIdentity(port)
            assertEquals("a", prefs.config.gatewayId)
            assertEquals("a", transport.pinnedGatewayId.value)
            assertTrue(transport.isPinnedImageOrigin(url, "a"))
            assertEquals(listOf(0, 1, 0, 0, 0, 0).map { "refreshModels=$it" }, queries.toList())
        } finally {
            running.set(false)
            runCatching { server.close() }
            worker.join(1000)
        }
    }

    private fun ping() = PingResponse(ok = true, app = "zhijian-theater", gatewayId = "gateway")

    private fun theater(messages: List<TheaterMessage>, hasMore: Boolean = false) = TheaterResponse(
        ok = true, project = ProjectMeta(id = "project"), activeSessionId = "session", activeSource = "app",
        messages = messages, hasMore = hasMore,
    )

    private class MemoryConnectionPreferences(
        private val onSave: suspend () -> Unit = {},
        private val onRead: suspend () -> Unit = {},
    ) : GatewayConnectionPreferences {
        var config = ConnectionConfig()
        override suspend fun current(): ConnectionConfig {
            onRead()
            return config
        }
        override suspend fun saveConnection(
            primaryUrl: String, lanUrl: String, accessKey: String, gatewayId: String, legacySealRequired: Boolean,
        ) {
            onSave()
            config = config.copy(
                primaryUrl = primaryUrl, lanUrl = lanUrl, accessKey = accessKey, gatewayId = gatewayId,
                legacySealRequired = if (legacySealRequired) true else config.legacySealRequired,
            )
        }
        override suspend fun setGatewayId(gatewayId: String) {
            config = config.copy(gatewayId = gatewayId)
        }
        override suspend fun updateLanUrl(lanUrl: String) {
            config = config.copy(lanUrl = lanUrl)
        }
    }

}
