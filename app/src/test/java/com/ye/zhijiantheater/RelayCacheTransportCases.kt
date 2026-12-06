package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.relay.*
import com.ye.zhijiantheater.util.TheaterLog
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.SocketFactory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Headers
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test

internal abstract class RelayCacheTransportCases : RelayCacheFixture() {
    @Test fun relayPreferencesProduceTheExpectedHeadersAndBodyOnAllThreeProtocols() = runBlocking {
        val officialHosts = mapOf(
            DirectRelayProtocol.OPENAI to "API.OPENAI.COM",
            DirectRelayProtocol.GEMINI to "GENERATIVELANGUAGE.GOOGLEAPIS.COM",
            DirectRelayProtocol.ANTHROPIC to "API.ANTHROPIC.COM",
        )
        val ctx = context.copy(explicitOptionalFields = null)
        for ((protocol, officialHost) in officialHosts) {
            for (host in listOf(officialHost, "$officialHost.relay.example")) {
                val p = profile.copy(protocol = protocol.wire, baseUrl = "https://$host")
                val chat = request(p).copy(cacheContext = ctx)
                val baseline = buildRequestBody(chat)
                val caps = InMemoryRelayCapabilityStore()
                var expectedBody = baseline
                var expectedHeader: String? = null
                val client = DirectRelayClient(http { wire, body ->
                    assertSessionHeaders(wire, expectedHeader)
                    assertEquals("$protocol $host", expectedBody, body)
                    httpResponse(wire, 200, protocolReply(protocol))
                }, json, caps)
                // Exercise AUTO before and after learning that this route accepts forced headers.
                for (pref in listOf(RelayCacheHintPref.AUTO, RelayCacheHintPref.ENABLED, RelayCacheHintPref.AUTO,
                    RelayCacheHintPref.DISABLED)) {
                    caps.setPreferences(target(p).channel, pref)
                    val sticky = pref != RelayCacheHintPref.DISABLED
                    expectedHeader = ctx.stickyRoutingKey.takeIf { sticky && (host != officialHost || pref == RelayCacheHintPref.ENABLED) }
                    expectedBody = buildJsonObject {
                        baseline.forEach { (name, value) -> put(name, value) }
                        if (sticky && protocol == DirectRelayProtocol.OPENAI) {
                            put("prompt_cache_key", ctx.stickyRoutingKey)
                            put("user", ctx.stickyUserKey)
                        }
                        if (sticky && protocol == DirectRelayProtocol.ANTHROPIC) {
                            putJsonObject("metadata") { put("user_id", ctx.stickyUserKey) }
                        }
                    }
                    assertEquals("ZJABCD", client.completeText(chat, key).text)
                }
                caps.setPreferences(target(p).channel, RelayCacheHintPref.ENABLED)
                client.completeText(chat.copy(cacheContext = ctx.copy(explicitOptionalFields = emptySet())), key)
            }
        }
    }

    @Test fun onlySafeSessionKeysReachTheWireAndCapabilityStore() = runBlocking {
        val p = profile.copy(protocol = "gemini")
        for (value in listOf("", " ", "a b", "a\nb", "a\r\nb", "a\n", "x:y", "书名", "a".repeat(129), "A._-9", "a".repeat(128))) {
            val expected = value.takeIf { it == "A._-9" || it.length == 128 }
            val caps = InMemoryRelayCapabilityStore()
            val client = DirectRelayClient(http { wire, _ ->
                assertSessionHeaders(wire, expected)
                httpResponse(wire, 200, protocolReply(DirectRelayProtocol.GEMINI))
            }, json, caps)
            client.completeText(request(p).copy(cacheContext = context.copy(stickyRoutingKey = value)), key)
            assertEquals(if (expected == null) emptySet() else setOf(headers), caps.snapshot(target(p)).verifiedFields)
        }
    }

    @Test fun anthropicAndGeminiRememberExactlyTheRejectedWireField() = runBlocking {
        for (protocol in listOf(DirectRelayProtocol.ANTHROPIC, DirectRelayProtocol.GEMINI)) {
            val p = profile.copy(protocol = protocol.wire)
            val chat = request(p).copy(cacheContext = context.copy(explicitOptionalFields = null))
            val rejected = if (protocol == DirectRelayProtocol.ANTHROPIC) metadata else headers
            val caps = InMemoryRelayCapabilityStore()
            var posts = 0
            val client = DirectRelayClient(http { wire, body ->
                posts++
                assertSessionHeaders(wire, context.stickyRoutingKey.takeIf { posts == 1 || rejected != headers })
                assertEquals(posts == 1 && rejected == metadata, "metadata" in body)
                when {
                    posts > 1 -> httpResponse(wire, 200, protocolReply(protocol))
                    rejected == metadata -> httpResponse(wire, 400,
                        """{"error":{"message":"metadata.user_id: Extra inputs are not permitted"}}""")
                    else -> httpResponse(wire, 422, """{"detail":[{"loc":["header","session_id"],"type":"extra_forbidden"}]}""")
                }
            }, json, caps)
            assertEquals("ZJABCD", client.completeText(chat, key).text)
            assertEquals(2, posts)
            caps.setPreferences(target(p).channel, RelayCacheHintPref.ENABLED)
            assertEquals("ZJABCD", client.completeText(chat, key).text)
            assertEquals(3, posts)
            val snapshot = caps.snapshot(target(p))
            assertEquals(setOf(rejected), snapshot.rejectedFields)
            assertEquals(if (rejected == metadata) setOf(headers) else emptySet(), snapshot.verifiedFields)
        }
    }

    @Test fun onlyExplicitHeaderOrMetadataRejectionsAreAttributed() {
        fun detect(message: String, sent: Set<DirectRelayOptionalField> = setOf(headers, metadata)) =
            DirectRelayCachePolicy.detectRejectedOptionalFields(400, message, sent, json)
        for (name in listOf("X-Session-Id", "session_id", "conversation_id")) {
            assertEquals(setOf(headers), detect("Unsupported request header: '$name'"))
            assertEquals(setOf(headers), detect("The $name header is not supported"))
            assertEquals(setOf(headers), detect("""{"loc":["headers","$name"],"msg":"Unknown header"}"""))
            assertEquals(setOf(headers), detect("""{"param":"$name","code":"unsupported_header"}"""))
            assertEquals(emptySet<DirectRelayOptionalField>(), detect("Unsupported header: '$name'", setOf(metadata)))
            for (msg in listOf("Invalid session for $name", "Unknown field 'body.$name'", "Unexpected header '$name-extra'",
                "Unknown field 'model'. $name is present", "$name is not supported for this disabled account")) {
                assertEquals(msg, emptySet<DirectRelayOptionalField>(), detect(msg))
            }
        }
        for (name in listOf("metadata", "metadata.user_id", "body['metadata']['user_id']")) {
            assertEquals(setOf(metadata), detect("Unknown field '$name'"))
        }
        assertTrue(detect("Unknown field 'metadata.other'").isEmpty())
        assertTrue(detect("metadata.user_id belongs to another account").isEmpty())
    }

    @Test fun thirdAttributedRejectionIsRememberedWithoutAFourthPost() = runBlocking {
        val caps = InMemoryRelayCapabilityStore()
        val rejectedNames = listOf("prompt_cache_key", "user", "X-Session-Id")
        var posts = 0
        val client = DirectRelayClient(http { wire, _ -> httpResponse(wire, 400, unknown(rejectedNames[posts++])) }, json, caps)
        assertThrows(IOException::class.java) { runBlocking { client.completeText(request(), key) } }
        assertEquals(3, posts)
        assertEquals(setOf(routing, stickyUser, headers), caps.snapshot(target()).rejectedFields)
    }

    @Test fun mixedCredentialsCannotReachTransportLogsOrPersistentEvidence() = runBlocking {
        val file = temp.newFolder().resolve("capabilities.json")
        val caps = FileRelayCapabilityStore(file, json)
        val posts = AtomicInteger()
        val client = DirectRelayClient(http { req, body ->
            posts.incrementAndGet()
            if ("prompt_cache_key" in body) httpResponse(req, 400, unknown("prompt_cache_key"))
            else httpResponse(req, 200, reply())
        }, json, caps, FilePromptHmacKeyProvider(temp.newFolder().resolve("installation.key")))
        val probe = DirectRelayCacheProbe(client, sentinelGenerator = { "ZJABCD" })
        val model = "PrivateRouteModel"
        val p = profile.copy(baseUrl = "https://private-route-fixture.invalid/Upper", defaultModel = model)
        val valid = requireNotNull(probe.run(p, key, model, ownerKey = context.ownerKey).summary)
        val before = posts.get()
        val secrets = listOf("ordinaryArbitrarySecret654321", "AIzaSyntheticCredential654321")
        for (secret in secrets) {
            for (bad in listOf(p.copy(defaultModel = "model-$secret"), p.copy(baseUrl = p.baseUrl + "/$secret"))) {
                val result = probe.run(bad, secret, bad.defaultModel)
                assertFalse(result.ok)
                assertFalse(result.errorMessage.contains(secret))
                val err = assertThrows(IOException::class.java) { runBlocking { client.completeText(request(bad), secret) } }
                assertFalse(err.message.orEmpty().contains(secret))
                val forged = valid.copy(modelId = bad.defaultModel)
                assertThrows(IOException::class.java) {
                    runBlocking { caps.saveProbeSummary(target(bad), secret, forged) }
                }
            }
            assertFalse(file.readText().contains(secret))
            assertFalse(TheaterLog.exportText().contains(secret))
        }
        val embeddedProviderKey = probe.run(p, secrets.first(), "model-" + secrets.last())
        assertFalse(embeddedProviderKey.ok)
        assertFalse(TheaterLog.exportText().contains(secrets.last()))
        assertFalse(file.readText().contains(secrets.last()))
        assertEquals(before, posts.get())
        val lines = TheaterLog.exportText().lines()
        for (event in listOf("preflight_fingerprint", "optional_field_downgraded", "cache_probe_completed")) {
            val line = lines.last { event in it }
            assertTrue(line, "modelTag=" in line && "endpointTag=" in line)
            assertFalse(line.contains(model))
            assertFalse(line.contains("private-route-fixture"))
        }
    }

    @Test fun validationErrorsKeepTheirOwnPathsAndOnlyRejectActualArrays() {
        val wire = RelayWireFields.from(buildRequestBody(request(), fields), DirectRelayProtocol.OPENAI, Headers.Builder().build())
        assertEquals(setOf(0), wire.cacheControlMessageIndices)
        fun detect(body: String) = RelayFieldRejectionLogic.detect(422, body, wire, json)
        fun message(msg: String) = JsonObject(mapOf("message" to JsonPrimitive(msg))).toString()
        for (word in listOf("quota", "balance", "credit", "billing", "account", "disabled", "rate limit", "role")) {
            assertEquals(emptySet<DirectRelayOptionalField>(), detect("""{"param":"user","code":"invalid_parameter","message":"$word"}"""))
        }
        for (path in listOf("user", "body.user", "body['user']", "body[\"user\"]")) {
            assertEquals(setOf(stickyUser), detect(message("Unknown parameter: '$path'.")))
            assertEquals(setOf(stickyUser), detect(JsonObject(mapOf("param" to JsonPrimitive(path),
                "code" to JsonPrimitive("unsupported_parameter"))).toString()))
        }
        for (text in listOf("Unknown field 'user.name'", "Unknown field body['user']['name']", "We support prompt_cache_key",
            "Unknown field 'model'. This provider supports prompt_cache_key.", "messages[1].content must be a string")) {
            assertEquals(text, emptySet<DirectRelayOptionalField>(), detect(message(text)))
        }
        assertTrue(detect("""{"error":"Unknown field 'user'","param":"user","type":"account_disabled"}""").isEmpty())
        assertTrue(detect("""{"code":"insufficient_quota","error":{"param":"user","message":"Unknown field 'user'"}}""").isEmpty())
        val detail = """{"detail":[{"loc":["body","messages",0,"content"],"type":"too_short","msg":"content too short"},""" +
            """{"loc":["body","model"],"type":"string_type","msg":"Input should be a valid string"}]}"""
        assertTrue(detect(detail).isEmpty())
        assertTrue(detect(message("messages[0].content is short. model must be a string")).isEmpty())
        assertEquals(setOf(routing), detect(message("This route does not support the field prompt_cache_key")))
        assertEquals(setOf(routing), detect(message("Unrecognized request argument supplied: prompt_cache_key")))
        assertTrue(detect("""{"error":{"param":"prompt_cache_key","message":"This field is supported"}}""").isEmpty())
        assertEquals(setOf(control), detect("""{"detail":[{"loc":["body","messages",0,"content"],"type":"string_type"}]}"""))
        assertEquals(setOf(control), detect(message("Unsupported field: messages[0].content[0].cache_control")))
        assertEquals(setOf(routing), detect(message("prompt_cache_key is not supported")))
    }

    @Test fun earlierHttpSuccessCannotReenableAFieldRejectedByALaterRequest() = runBlocking {
        val caps = InMemoryRelayCapabilityStore()
        val entered = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val posts = AtomicInteger()
        val client = DirectRelayClient(http { req, body ->
            when (posts.incrementAndGet()) {
                1 -> {
                    entered.complete(Unit)
                    check(release.await(4, TimeUnit.SECONDS))
                    httpResponse(req, 200, reply())
                }
                2 -> httpResponse(req, 422, unknown("user"))
                else -> {
                    assertFalse("user" in body)
                    httpResponse(req, 200, reply())
                }
            }
        }, json, caps)
        val old = async(Dispatchers.Default) { client.completeText(request(), key) }
        try {
            withTimeout(2500) { entered.await() }
            client.completeText(request(), key)
        } finally {
            release.countDown()
        }
        old.await()
        assertEquals(setOf(stickyUser), caps.snapshot(target()).rejectedFields)
        client.completeText(request(), key)
        assertEquals(4, posts.get())
    }

    @Test fun normalTerminationRemembersOnlySentFieldsBeforeCollectorStops() = runBlocking {
        val caps = InMemoryRelayCapabilityStore()
        val client = DirectRelayClient(http { req, _ -> httpResponse(req, 200, reply()) }, json, caps)
        val noArray = request().copy(systemPrompt = "")
        repeat(12) {
            client.streamChat(noArray, key).first { it is DirectRelayEvent.Done }
            assertEquals(setOf(routing, stickyUser, headers), caps.snapshot(target()).verifiedFields)
        }
        val interrupted = InMemoryRelayCapabilityStore()
        val partial = DirectRelayClient(http { req, _ ->
            httpResponse(req, 200, "data: {\"choices\":[{\"delta\":{\"content\":\"partial\"}}]}\n\n", "text/event-stream")
        }, json, interrupted)
        val events = partial.streamChat(request(), key).toList()
        assertTrue(events.last() is DirectRelayEvent.Interrupted)
        assertTrue(interrupted.snapshot(target()).verifiedFields.isEmpty())
    }

    @Test fun slowCapabilityFlushCannotTurnDoneIntoATimeout() = runBlocking {
        val storage = InMemoryRelayCapabilityStore()
        val count = AtomicInteger()
        val slow = object : RelayCapabilityMemory by storage {
            override suspend fun flush() {
                delay(320)
                storage.flush()
                count.incrementAndGet()
            }
        }
        val client = DirectRelayClient(http { req, _ -> httpResponse(req, 200, reply("complete")) }, json, slow)
        val events = client.streamChat(request().copy(timeoutMs = 200), key).toList()
        assertEquals(listOf(DirectRelayEvent.Delta("complete"), DirectRelayEvent.Done(null, "stop")), events)
        assertEquals(1, count.get())
    }

    @Test fun httpServerReceivesOnlyExplicitPostsAcross503AndAttributed400() = runBlocking {
        for ((statuses, expected) in listOf(listOf(503, 400, 200) to 1, listOf(400, 503, 200) to 2, listOf(400, 200) to 2)) {
            val server = HttpPeer(statuses, unknown("user"), reply())
            val http = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).socketFactory(server).build()
            val client = DirectRelayClient(http, json)
            val req = request(profile.copy(baseUrl = "http://127.0.0.1"))
            if (503 in statuses) {
                val error = assertThrows(IOException::class.java) { runBlocking { client.completeText(req, key) } }
                assertTrue(error.message.orEmpty().contains("503"))
            } else assertEquals("ZJABCD", client.completeText(req, key).text)
            val posts = server.received.map { it.toString("UTF-8") }
            assertEquals(expected, posts.size)
            assertTrue(posts.all { it.startsWith("POST /v1/chat/completions HTTP/1.1\r\n") })
            if (expected == 2) {
                assertTrue(posts.first().substringAfter("\r\n\r\n").contains("\"user\":\"sticky-user\""))
                assertFalse(posts.last().substringAfter("\r\n\r\n").contains("\"user\":\"sticky-user\""))
            }
        }
    }

    // HTTP/1 peer on byte streams. OkHttp's network exchange and RetryAndFollowUpInterceptor both run.
    private class HttpPeer(private val statuses: List<Int>, private val rejected: String, private val success: String) : SocketFactory() {
        val received = mutableListOf<ByteArrayOutputStream>()
        override fun createSocket(): Socket {
            val status = statuses[received.size]
            val output = ByteArrayOutputStream().also(received::add)
            val body = when (status) {
                400 -> rejected
                200 -> success
                else -> "{}"
            }
            val headers = "HTTP/1.1 $status Result\r\nRetry-After: 0\r\nConnection: close\r\nContent-Type: application/json\r\n" +
                "Content-Length: ${body.toByteArray().size}\r\n\r\n"
            val input = (headers + body).byteInputStream()
            return object : Socket() {
                override fun connect(endpoint: SocketAddress, timeout: Int) = Unit
                override fun setSoTimeout(timeout: Int) = Unit
                override fun getSoTimeout() = 0
                override fun getInputStream() = input
                override fun getOutputStream() = output
            }
        }
        override fun createSocket(host: String, port: Int): Socket = error("Unexpected socket overload")
        override fun createSocket(host: String, port: Int, local: InetAddress, localPort: Int): Socket = error("Unexpected socket overload")
        override fun createSocket(host: InetAddress, port: Int): Socket = error("Unexpected socket overload")
        override fun createSocket(host: InetAddress, port: Int, local: InetAddress, localPort: Int): Socket = error("Unexpected overload")
    }
}
