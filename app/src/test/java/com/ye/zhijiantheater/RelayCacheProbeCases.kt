package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.network.GatewaySyncClient
import com.ye.zhijiantheater.data.relay.*
import com.ye.zhijiantheater.data.vault.*
import com.ye.zhijiantheater.ui.RelayCacheDiagnosticsLogic
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test

internal abstract class RelayCacheProbeCases : RelayCacheFixture() {
    @Test fun geminiAndAnthropicProbesKeepTheSameSessionAcrossWarmAndMeasuredPosts() = runBlocking {
        for (protocol in listOf(DirectRelayProtocol.GEMINI, DirectRelayProtocol.ANTHROPIC)) {
            val p = profile.copy(protocol = protocol.wire)
            for (pref in listOf(RelayCacheHintPref.AUTO, RelayCacheHintPref.DISABLED)) {
                val caps = InMemoryRelayCapabilityStore()
                caps.setPreferences(target(p).channel, pref)
                val sticky = pref != RelayCacheHintPref.DISABLED
                var posts = 0
                val client = DirectRelayClient(http { wire, body ->
                    assertSessionHeaders(wire, "zj_pk_probe_zjabcd".takeIf { sticky })
                    val userId = (body["metadata"] as? JsonObject)?.get("user_id")?.jsonPrimitive?.content
                    assertEquals("zj_u_probe_zjabcd".takeIf { sticky && protocol == DirectRelayProtocol.ANTHROPIC }, userId)
                    posts++
                    val hit = if (posts == 2 && sticky) 75 else 0
                    val response = if (protocol == DirectRelayProtocol.GEMINI) {
                        """{"candidates":[{"content":{"parts":[{"text":"ZJABCD"}]}}],""" +
                            """"usageMetadata":{"promptTokenCount":100,"cachedContentTokenCount":$hit}}"""
                    } else {
                        """{"content":[{"type":"text","text":"ZJABCD"}],""" +
                            """"usage":{"input_tokens":${100 - hit},"cache_read_input_tokens":$hit}}"""
                    }
                    httpResponse(wire, 200, response)
                }, json, caps)
                val probe = DirectRelayCacheProbe(client, sentinelGenerator = { "ZJABCD" })
                val summary = requireNotNull(probe.run(p, key, p.defaultModel, ownerKey = context.ownerKey).summary)
                assertEquals(2, posts)
                assertEquals(if (sticky) 75 else 0, summary.cacheHitPct)
                val expectedFields = when {
                    !sticky -> emptySet()
                    protocol == DirectRelayProtocol.ANTHROPIC -> setOf(headers, metadata)
                    else -> setOf(headers)
                }
                assertEquals(expectedFields.map { it.wire }.sorted(), summary.acceptedOptionalFields)
                assertEquals(expectedFields, caps.snapshot(target(p)).verifiedFields)
            }
        }
    }

    @Test fun forcedProbeKeepsEvidenceWhenFirstCallFailsOrIsCancelled() = runBlocking {
        val caps = InMemoryRelayCapabilityStore()
        val id = target()
        val lease = caps.beginRequest(id, key, emptySet())
        caps.recordAccepted(lease, setOf(routing))
        caps.recordRejected(lease, setOf(control))
        caps.endRequest(lease)
        val before = caps.snapshot(id)
        for (code in listOf(401, 500)) {
            val count = AtomicInteger()
            var offered = emptySet<DirectRelayOptionalField>()
            val client = DirectRelayClient(http { req, body ->
                count.incrementAndGet()
                offered = RelayWireFields.from(body, DirectRelayProtocol.OPENAI, req.headers).sent
                httpResponse(req, code, "{}")
            }, json, caps)
            assertFalse(DirectRelayCacheProbe(client).run(profile, key, id.modelId, ownerKey = context.ownerKey).ok)
            assertEquals(1, count.get())
            assertEquals(fields, offered)
            assertEquals(before, caps.snapshot(id))
        }
        val started = CompletableDeferred<Unit>()
        val released = CountDownLatch(1)
        val blocked = http { req, _ ->
            started.complete(Unit)
            check(released.await(3, TimeUnit.SECONDS))
            httpResponse(req, 200, reply())
        }.newBuilder().eventListener(object : EventListener() {
            override fun canceled(call: Call) = released.countDown()
        }).build()
        val job = launch(Dispatchers.Default) {
            DirectRelayCacheProbe(DirectRelayClient(blocked, json, caps)).run(profile, key, id.modelId, ownerKey = context.ownerKey)
        }
        withTimeout(2500) {
            started.await()
            job.cancelAndJoin()
        }
        assertEquals(before, caps.snapshot(id))
    }

    @Test fun ordinaryFailureOnTheDowngradedAttemptEndsTheProbeImmediately() = runBlocking {
        val count = AtomicInteger()
        val client = DirectRelayClient(http { req, _ ->
            when (count.incrementAndGet()) {
                1 -> httpResponse(req, 422, unknown("prompt_cache_key"))
                2 -> httpResponse(req, 500, "{}")
                else -> error("Probe retried a server error")
            }
        }, json)
        val outcome = DirectRelayCacheProbe(client).run(profile, key, profile.defaultModel, ownerKey = context.ownerKey)
        assertFalse(outcome.ok)
        assertEquals(2, count.get())
        assertEquals(setOf(routing), client.capabilities.snapshot(target()).rejectedFields)
        assertNull(client.capabilities.snapshot(target()).lastProbe)
    }

    @Test fun probeStopsAfterThreeNamedRejectionsDuringTheSameWarmup() = runBlocking {
        var posts = 0
        val names = listOf("prompt_cache_key", "user", "X-Session-Id")
        val client = DirectRelayClient(http { wire, _ -> httpResponse(wire, 400, unknown(names[posts++])) }, json)
        val outcome = DirectRelayCacheProbe(client).run(profile, key, profile.defaultModel, ownerKey = context.ownerKey)
        assertFalse(outcome.ok)
        assertEquals(3, posts)
        assertEquals(setOf(routing, stickyUser, headers), client.capabilities.snapshot(target()).rejectedFields)
    }

    @Test fun fourRejectionsAcrossProbePhasesKeepChangedPrefixesIncomparableWithinBudget() = runBlocking {
        var posts = 0
        val client = DirectRelayClient(http { wire, _ ->
            when (++posts) {
                1 -> httpResponse(wire, 400, unknown("prompt_cache_key"))
                2 -> httpResponse(wire, 400, unknown("user"))
                3 -> httpResponse(wire, 200, reply("swallowed system"))
                4 -> httpResponse(wire, 422, unknown("X-Session-Id"))
                6 -> httpResponse(wire, 400, unknown("cache_control"))
                else -> httpResponse(wire, 200, reply(usage = """{"prompt_tokens":100,"prompt_cache_hit_tokens":80}"""))
            }
        }, json)
        val probe = DirectRelayCacheProbe(client, sentinelGenerator = { "ZJABCD" })
        val outcome = probe.run(profile, key, profile.defaultModel, ownerKey = context.ownerKey)
        val summary = requireNotNull(outcome.summary)
        assertEquals(7, posts)
        assertEquals(CacheHitProbeStatus.INCOMPARABLE.wire, summary.cacheStatus)
        assertNull(summary.cacheHitPct)
        assertEquals(fields.map { it.wire }.sorted(), summary.rejectedOptionalFields)
    }

    @Test fun measurementDowngradeRewarmsTheConvergedPrefixAndOnlyReportsFinalCounters() = runBlocking {
        val bodies = mutableListOf<JsonObject>()
        val caps = InMemoryRelayCapabilityStore()
        val http = http { req, body ->
            bodies += body
            val messages = body.getValue("messages").jsonArray
            if (messages.size == 4 && messages[2].jsonObject["content"] is JsonArray) {
                httpResponse(req, 422, """{"detail":[{"loc":["body","messages",2,"content"],"type":"string_type"}]}""")
            } else {
                val count = if (bodies.size == 5) 67 else 99
                httpResponse(req, 200, reply(usage = """{"prompt_tokens":100,"prompt_tokens_details":{"cached_tokens":$count}}"""))
            }
        }
        val probe = DirectRelayCacheProbe(DirectRelayClient(http, json, caps), sentinelGenerator = { "ZJABCD" })
        val summary = requireNotNull(probe.run(profile, key, profile.defaultModel, ownerKey = context.ownerKey).summary)
        assertEquals(5, bodies.size)
        assertEquals(67, summary.cacheHitPct)
        assertEquals(listOf("cache_control"), summary.rejectedOptionalFields)
        assertEquals(listOf("prompt_cache_key", "session_headers", "user"), summary.acceptedOptionalFields)
        val warm = bodies[3].getValue("messages").jsonArray
        assertEquals(warm, JsonArray(bodies[4].getValue("messages").jsonArray.take(warm.size)))
        assertEquals(setOf(control), caps.snapshot(target()).rejectedFields)
        assertNull(caps.snapshot(target(model = "another-model")).lastProbe)
    }

    @Test fun allCallsConvergeWithinAdvertisedBoundIncludingFirstTurnInjection() = runBlocking {
        val bodies = mutableListOf<JsonObject>()
        val http = http { req, body ->
            bodies += body
            val messages = body.getValue("messages").jsonArray
            val normal = messages.first().jsonObject["role"]?.jsonPrimitive?.content == "system"
            when {
                normal && "prompt_cache_key" in body -> httpResponse(req, 400, unknown("prompt_cache_key"))
                !normal && "user" in body -> httpResponse(req, 400, unknown("user"))
                messages.size == 5 && messages[3].jsonObject["content"] is JsonArray ->
                    httpResponse(req, 400, """{"message":"messages[3].content must be a string"}""")
                else -> httpResponse(req, 200, reply(if (normal) "I will not output ZJABCD123" else " zjAbcd \n"))
            }
        }
        val result = DirectRelayCacheProbe(DirectRelayClient(http, json), sentinelGenerator = { "ZJABCD" })
            .run(profile, key, profile.defaultModel)
        val summary = requireNotNull(result.summary)
        assertEquals(8, bodies.size)
        assertTrue(RelayCacheDiagnosticsLogic.probeCost.contains("2～8"))
        assertEquals(SystemPromptProbeStatus.SWALLOWED.wire, summary.systemStatus)
        assertEquals(listOf("session_headers"), summary.acceptedOptionalFields)
        assertEquals(listOf("cache_control", "prompt_cache_key", "user"), summary.rejectedOptionalFields)
        assertEquals(bodies[6]["messages"], JsonArray(bodies[7].getValue("messages").jsonArray.take(3)))
        assertEquals(CacheHitProbeStatus.NO_USAGE.wire, summary.cacheStatus)
        assertNull(summary.cacheHitPct)
        for (bad in listOf("", "  ", "\"ZJABCD\"", "I will not output ZJABCD123", "ZJABCD123", "ZJABCD.")) {
            assertFalse(DirectRelayCacheProbe.matchesSentinel(bad, "ZJABCD"))
        }
        assertTrue(DirectRelayCacheProbe.matchesSentinel("\nzjabcd  ", "ZJABCD"))
        val advice = RelayCacheDiagnosticsLogic.recommendation(summary, "system")
        assertTrue(advice.contains("建议切换"))
        assertFalse(RelayCacheDiagnosticsLogic.recommendation(summary, "user_turn").contains("建议"))
        assertTrue(RelayCacheDiagnosticsLogic.scopeNotice(false).orEmpty().contains("仅本机直连 / 离线金库生效"))
        assertNull(RelayCacheDiagnosticsLogic.scopeNotice(true))
    }

    @Test fun missingAndZeroCacheCountersStayDistinctAcrossProtocolsAndSplitFrames() = runBlocking {
        for (protocol in DirectRelayProtocol.entries) {
            val p = profile.copy(protocol = protocol.wire)
            val counters = when (protocol) {
                DirectRelayProtocol.OPENAI -> listOf(""" "prompt_tokens_details":{"cached_tokens":0} """,
                    """ "input_tokens_details":{"cached_tokens":0} """,
                    """"prompt_cache_hit_tokens":0""", """"cache_read_input_tokens":0""")
                DirectRelayProtocol.ANTHROPIC -> listOf(""""cache_read_input_tokens":0""")
                DirectRelayProtocol.GEMINI -> listOf(""""cachedContentTokenCount":0""")
            }
            for (counter in listOf("") + counters) {
                val usage = if (counter.isBlank()) "{}" else "{$counter}"
                val wire = when (protocol) {
                    DirectRelayProtocol.OPENAI -> reply(usage = usage)
                    DirectRelayProtocol.ANTHROPIC -> """{"content":[{"type":"text","text":"ZJABCD"}],"usage":$usage}"""
                    DirectRelayProtocol.GEMINI -> """{"candidates":[{"content":{"parts":[{"text":"ZJABCD"}]}}],"usageMetadata":$usage}"""
                }
                val probe = DirectRelayCacheProbe(DirectRelayClient(http { req, _ -> httpResponse(req, 200, wire) }, json),
                    sentinelGenerator = { "ZJABCD" })
                val summary = requireNotNull(probe.run(p, key, p.defaultModel).summary)
                val expect = if (counter.isBlank()) CacheHitProbeStatus.NO_USAGE else CacheHitProbeStatus.NO_HIT
                assertEquals(expect.wire, summary.cacheStatus)
            }
        }
        val usageOnly = "data: {\"usage\":{\"prompt_cache_hit_tokens\":0}}\n\ndata: {\"usage\":{\"prompt_tokens\":5}}\n\ndata: [DONE]\n\n"
        var metric = false
        val stream = DirectRelayClient(http { req, _ -> httpResponse(req, 200, usageOnly, "text/event-stream") }, json)
        stream.completeText(request(), key, object : DirectRelayAttemptObserver {
            override fun onAccepted(hasCacheReadMetric: Boolean) { metric = hasCacheReadMetric }
        })
        assertTrue(metric)
        val ordinary = DirectRelayCacheProbe(DirectRelayClient(http { req, _ ->
            httpResponse(req, 200, reply(usage = """{"prompt_tokens":400,"completion_tokens":7}"""))
        }, json), sentinelGenerator = { "ZJABCD" }).run(profile, key, profile.defaultModel)
        assertEquals(CacheHitProbeStatus.NO_USAGE.wire, ordinary.summary?.cacheStatus)
    }

    @Test fun macProbeRequiresMatchingFinalEndpointAndSendsOnlyToBoundCredential() = runBlocking {
        val owner = "mac-fixture"
        val credentials = VaultRelayCredentialStore(temp.newFolder().resolve("credentials"), testCodec(), json)
        val saved = credentials.upsertLocalProfile(owner, null, "Mac", "openai", "https://relay.invalid/Old/v1", key,
            profile.defaultModel, listOf(profile.defaultModel), "auto", null, null, true)
        val endpoints = mutableListOf<String>()
        val relay = DirectRelayClient(http { req, _ ->
            assertEquals("Bearer $key", req.header("Authorization"))
            endpoints += req.url.toString()
            httpResponse(req, 200, reply())
        }, json)
        val dao = ChapterDao()
        val blobs = VaultBlobStore(temp.newFolder())
        val mac = GatewaySyncClient(MutableStateFlow("https://unused.invalid"), MutableStateFlow(owner), OkHttpClient(), json)
        val sync = VaultSyncEngine(mac, RoomVaultStore(dao), blobs, credentials, json)
        val vault = VaultRepository(dao, blobs, credentials, sync, json, { owner }, directRelayClient = relay)
        for (url in listOf("", "https://relay.invalid/New/v1", "https://relay.invalid/old/v1", "https://other.invalid/Old/v1")) {
            val outcome = vault.probeLocalRelayCache(saved.copy(baseUrl = url))
            assertFalse(outcome.ok)
            assertTrue(outcome.errorMessage.contains("导出密钥"))
        }
        assertTrue(endpoints.isEmpty())
        assertTrue(vault.probeLocalRelayCache(saved.copy(baseUrl = "HTTPS://RELAY.INVALID:443/Old/v1/chat/completions/")).ok)
        assertTrue(endpoints.isNotEmpty() && endpoints.all { it == "https://relay.invalid/Old/v1/chat/completions" })
        assertNotNull(vault.readRelayCacheSnapshot(target(saved, owner)).lastProbe)
    }

    @Test fun forcedReprobeStillTestsRemainingPreviouslyRejectedFieldOnSecondRound() = runBlocking {
        val caps = InMemoryRelayCapabilityStore()
        val id = target()
        val lease = caps.beginRequest(id, key, emptySet())
        caps.recordRejected(lease, fields)
        caps.endRequest(lease)
        assertEquals(fields, caps.snapshot(id).rejectedFields)
        val http = http { req, body ->
            when {
                "prompt_cache_key" in body -> httpResponse(req, 400, unknown("prompt_cache_key"))
                "user" in body -> httpResponse(req, 400, unknown("user"))
                else -> httpResponse(req, 200, reply("ZJABCD"))
            }
        }
        val probe = DirectRelayCacheProbe(DirectRelayClient(http, json, caps), sentinelGenerator = { "ZJABCD" })
        val summary = requireNotNull(probe.run(profile, key, id.modelId, ownerKey = context.ownerKey).summary)
        assertEquals(listOf("cache_control", "session_headers"), summary.acceptedOptionalFields)
        assertEquals(listOf("prompt_cache_key", "user"), summary.rejectedOptionalFields)
        assertEquals(setOf(control, headers), caps.snapshot(id).verifiedFields)
    }
}
