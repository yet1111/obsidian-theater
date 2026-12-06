package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.data.network.ChatStreamEvent
import com.ye.zhijiantheater.data.relay.*
import com.ye.zhijiantheater.data.vault.PromptCacheTelemetry
import com.ye.zhijiantheater.data.vault.RoomStandaloneVaultStore
import com.ye.zhijiantheater.data.vault.StandaloneVaultEngine
import com.ye.zhijiantheater.data.vault.VaultRelayCredentialStore
import com.ye.zhijiantheater.util.TheaterLog
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

@org.junit.runner.RunWith(org.junit.experimental.runners.Enclosed::class)
internal class DirectRelayCacheBehaviorTest {
    class WireRequests : RelayCacheWireCases()
    class Transport : RelayCacheTransportCases()
    class Persistence : RelayCacheStorageCases()
    class Probe : RelayCacheProbeCases()
    class Telemetry : RelayCacheTelemetryCases()
    class Diagnostics : RelayCacheCoordinatorCases()
}

internal abstract class RelayCacheWireCases : RelayCacheFixture() {
    @Test fun openRouterAutoUsesUserAndSessionHeadersAndAddsBreakpointsOnlyForClaude() {
        val ctx = context.copy(explicitOptionalFields = null)
        val endpoint = "https://OPENROUTER.AI/api/v1/chat/completions"
        fun defaults(model: String) = DirectRelayCachePolicy.resolveOptionalFields(
            DirectRelayProtocol.OPENAI, endpoint, model, ctx, null, null,
        )
        assertEquals(setOf(stickyUser, headers), defaults("openai/gpt-fixture"))
        assertEquals(setOf(stickyUser, headers, control), defaults("anthropic/claude-fixture"))
    }

    @Test fun openAiBodyEmitsStickyKeysAndClaudeCacheControlBreakpoints() {
        val turns = listOf(
            DirectRelayTurn("user", "首句"),
            DirectRelayTurn("assistant", "首答"),
            DirectRelayTurn("user", "次句"),
        )
        val ctx = DirectRelayCacheContext("zj_pk_1111", "zj_u_2222")
        val allFields = DirectRelayOptionalField.entries.toSet()

        val claudeSystem = buildRequestBody(
            DirectRelayRequest(
                RelayProfile(protocol = "openai", baseUrl = "https://openrouter.ai/api/v1", systemPromptMode = "system"),
                "anthropic/claude-sonnet-4", "固定人设", turns, cacheContext = ctx,
            ),
            activeOptionalFields = allFields,
        )
        assertEquals("zj_pk_1111", claudeSystem.getValue("prompt_cache_key").jsonPrimitive.content)
        assertEquals("zj_u_2222", claudeSystem.getValue("user").jsonPrimitive.content)
        val sysMsgs = claudeSystem.getValue("messages").jsonArray
        assertEquals("ephemeral", sysMsgs[0].jsonObject.getValue("content").jsonArray[0].jsonObject
            .getValue("cache_control").jsonObject.getValue("type").jsonPrimitive.content)
        assertTrue(sysMsgs[1].jsonObject.getValue("content") is JsonPrimitive)
        assertEquals("ephemeral", sysMsgs[2].jsonObject.getValue("content").jsonArray[0].jsonObject
            .getValue("cache_control").jsonObject.getValue("type").jsonPrimitive.content)
        assertTrue(sysMsgs[3].jsonObject.getValue("content") is JsonPrimitive)

        val claudeUserTurn = buildRequestBody(
            DirectRelayRequest(
                RelayProfile(protocol = "openai", baseUrl = "https://openrouter.ai/api/v1", systemPromptMode = "user_turn"),
                "claude-opus-5-5", "固定人设", turns, cacheContext = ctx,
            ),
            activeOptionalFields = setOf(DirectRelayOptionalField.OPENAI_CACHE_CONTROL),
        )
        assertNull(claudeUserTurn["prompt_cache_key"])
        assertNull(claudeUserTurn["user"])
        val utMsgs = claudeUserTurn.getValue("messages").jsonArray
        assertEquals(5, utMsgs.size)
        assertEquals("ephemeral", utMsgs[0].jsonObject.getValue("content").jsonArray[0].jsonObject
            .getValue("cache_control").jsonObject.getValue("type").jsonPrimitive.content)
        assertTrue(utMsgs[1].jsonObject.getValue("content") is JsonPrimitive)
        assertEquals("ephemeral", utMsgs[3].jsonObject.getValue("content").jsonArray[0].jsonObject
            .getValue("cache_control").jsonObject.getValue("type").jsonPrimitive.content)

        // Non-Claude model never receives cache_control blocks even if present in activeOptionalFields.
        val gptBody = buildRequestBody(
            DirectRelayRequest(
                RelayProfile(protocol = "openai", baseUrl = "https://api.openai.com/v1"),
                "gpt-4.1", "固定人设", turns, cacheContext = ctx,
            ),
            activeOptionalFields = allFields,
        )
        assertTrue(gptBody.getValue("messages").jsonArray.all { it.jsonObject.getValue("content") is JsonPrimitive })
    }

    @Test fun detectRejectedOptionalFieldsEnforcesStrictAttribution() {
        val all = DirectRelayOptionalField.entries.toSet()
        assertEquals(
            setOf(DirectRelayOptionalField.PROMPT_CACHE_KEY),
            DirectRelayCachePolicy.detectRejectedOptionalFields(
                400, """{"error":{"message":"Unknown parameter: 'prompt_cache_key'.","param":"prompt_cache_key"}}""", all, json,
            ),
        )
        val pydantic422 = """{"detail":[""" +
            """{"type":"extra_forbidden","loc":["body","prompt_cache_key"],"msg":"Extra inputs are not permitted"},""" +
            """{"type":"extra_forbidden","loc":["body","user"],"msg":"Extra inputs are not permitted"}]}"""
        assertEquals(
            setOf(DirectRelayOptionalField.PROMPT_CACHE_KEY, DirectRelayOptionalField.STICKY_USER),
            DirectRelayCachePolicy.detectRejectedOptionalFields(422, pydantic422, all, json),
        )
        assertEquals(
            setOf(DirectRelayOptionalField.STICKY_USER),
            DirectRelayCachePolicy.detectRejectedOptionalFields(
                400, """{"error":{"message":"json: unknown field \"user\""}}""", all, json,
            ),
        )
        assertEquals(
            setOf(DirectRelayOptionalField.OPENAI_CACHE_CONTROL),
            DirectRelayCachePolicy.detectRejectedOptionalFields(
                400, """{"error":{"message":"messages[0].content must be a string"}}""", all, json, cacheControlMessageIndices = setOf(0),
            ),
        )
        assertEquals(
            emptySet<DirectRelayOptionalField>(),
            DirectRelayCachePolicy.detectRejectedOptionalFields(
                400, """{"error":{"message":"messages[0].content must be a string"}}""",
                setOf(DirectRelayOptionalField.PROMPT_CACHE_KEY, DirectRelayOptionalField.STICKY_USER), json,
            ),
        )
        // False-positive traps MUST NEVER trigger downgrade or retry.
        for (unrelated in listOf(
            """{"error":{"message":"User quota exceeded for this account."}}""",
            """{"error":{"message":"Invalid user role sequence: expected assistant after user"}}""",
            """{"error":{"message":"This model's maximum context length is 128000 tokens."}}""",
            """{"error":{"message":"The model gpt-99 does not exist."}}""",
        )) {
            assertEquals("Unexpected match for $unrelated", emptySet<DirectRelayOptionalField>(),
                DirectRelayCachePolicy.detectRejectedOptionalFields(400, unrelated, all, json))
        }
        assertEquals(
            emptySet<DirectRelayOptionalField>(),
            DirectRelayCachePolicy.detectRejectedOptionalFields(
                401, """{"error":{"message":"Unknown parameter: 'prompt_cache_key'.","param":"prompt_cache_key"}}""", all, json,
            ),
        )
    }

    @Test fun preOutput400StripsOnlyRejectedFieldsAcrossRetriesAndPersistsCapabilities() = runBlocking {
        val storeFile = temp.newFolder().resolve("caps.json")
        val caps = FileRelayCapabilityStore(storeFile, json)
        val bodies = mutableListOf<JsonObject>()
        val mode = AtomicInteger(0)
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val body = readRequestJson(req)
            bodies += body
            when (mode.get()) {
                0 -> if ("prompt_cache_key" in body) {
                    val errJson = """{"error":{"message":"Unknown parameter: 'prompt_cache_key' ($key)",""" +
                        """"param":"prompt_cache_key"}}"""
                    httpResponse(req, 400, errJson)
                } else {
                    httpResponse(req, 200, """{"choices":[{"message":{"content":"降级后成功"},"finish_reason":"stop"}]}""")
                }
                1 -> if ("user" in body) {
                    val errJson = """{"detail":[{"type":"extra_forbidden","loc":["body","user"],""" +
                        """"msg":"Extra inputs are not permitted"}]}"""
                    httpResponse(req, 422, errJson)
                } else {
                    httpResponse(req, 200, """{"choices":[{"message":{"content":"完全降级成功"},"finish_reason":"stop"}]}""")
                }
                else -> httpResponse(req, 400, """{"error":{"message":"This model's maximum context length is 128000 tokens."}}""")
            }
        }.build()

        val client = DirectRelayClient(http, json, caps)
        val req = DirectRelayRequest(
            RelayProfile(id = "r1", protocol = "openai", baseUrl = "https://api.openai.com/v1"),
            "gpt-4.1", "系统设定", listOf(DirectRelayTurn("user", "测试")),
            cacheContext = DirectRelayCacheContext("zj_pk_test1", "zj_u_test1"),
        )
        val res1 = client.completeText(req, key)
        assertEquals("降级后成功", res1.text)
        assertEquals(2, bodies.size)
        assertTrue("prompt_cache_key" in bodies[0] && "user" in bodies[0])
        assertFalse("prompt_cache_key" in bodies[1])
        assertTrue("user" in bodies[1])

        // Second call uses persisted capability memory and succeeds in a single attempt.
        val reloadedClient = DirectRelayClient(http, json, FileRelayCapabilityStore(storeFile, json))
        val res2 = reloadedClient.completeText(req, key)
        assertEquals("降级后成功", res2.text)
        assertEquals(3, bodies.size)
        assertFalse("prompt_cache_key" in bodies[2])
        assertTrue("user" in bodies[2])

        val strictFile = temp.newFolder().resolve("caps.json")
        val strictCaps = FileRelayCapabilityStore(strictFile, json)
        val attempts = mutableListOf<Set<String>>()
        val strictHttp = http { wire, body ->
            assertSessionHeaders(wire, req.cacheContext?.stickyRoutingKey)
            attempts += body.keys.intersect(setOf("prompt_cache_key", "user"))
            when {
                "prompt_cache_key" in body -> httpResponse(wire, 400, unknown("prompt_cache_key"))
                "user" in body -> httpResponse(wire, 400, unknown("user"))
                else -> httpResponse(wire, 200, reply("第三轮直通"))
            }
        }
        val strictReq = req.copy(profile = req.profile.copy(baseUrl = profile.baseUrl))
        val strictClient = DirectRelayClient(strictHttp, json, strictCaps)
        assertEquals("第三轮直通", strictClient.completeText(strictReq, key).text)
        assertEquals(listOf(setOf("prompt_cache_key", "user"), setOf("user"), emptySet()), attempts)
        val coldFile = strictFile.copyTo(temp.newFolder().resolve("caps.json"))
        val cold = DirectRelayClient(strictHttp, json, FileRelayCapabilityStore(coldFile, json))
        assertEquals("第三轮直通", cold.completeText(strictReq, key).text)
        assertEquals(4, attempts.size)
        assertTrue(attempts.last().isEmpty())

        // Unrelated 400 never retries.
        mode.set(2)
        val before = bodies.size
        assertThrows(IOException::class.java) { runBlocking { reloadedClient.completeText(req, key) } }
        assertEquals(before + 1, bodies.size)
    }

    @Test fun hmacStickyKeysBlockFingerprintsAndTheaterLogRedaction() = runBlocking {
        val keyFile = temp.newFolder().resolve("hmac.key")
        val providerA = FilePromptHmacKeyProvider(keyFile)
        val providerB = FilePromptHmacKeyProvider(keyFile)
        assertArrayEquals(providerA.secretKey(), providerB.secretKey())

        val sticky1 = PromptPrefixFingerprintLogic.deriveStickyCacheContext(
            providerA.secretKey(), "local:owner-secret", "book-secret-id", "sess-secret-id", 1, "user_turn",
        )
        val sticky2 = PromptPrefixFingerprintLogic.deriveStickyCacheContext(
            providerB.secretKey(), "local:owner-secret", "book-secret-id", "sess-secret-id", 1, "user_turn",
        )
        val nextVersion = PromptPrefixFingerprintLogic.deriveStickyCacheContext(
            providerA.secretKey(), "local:owner-secret", "book-secret-id", "sess-secret-id", 2, "user_turn",
        )
        assertEquals(sticky1, sticky2)
        assertNotEquals(sticky1.stickyRoutingKey, nextVersion.stickyRoutingKey)
        assertTrue(sticky1.stickyRoutingKey.startsWith("zj_pk_") && sticky1.stickyRoutingKey.length <= 64)
        assertTrue(sticky1.stickyUserKey.startsWith("zj_u_") && sticky1.stickyUserKey.length <= 64)
        for (raw in listOf("owner-secret", "book-secret-id", "sess-secret-id")) {
            assertFalse(sticky1.stickyRoutingKey.contains(raw))
            assertFalse(sticky1.stickyUserKey.contains(raw))
        }

        val dao = ChapterDao("book1", "local:test")
        seedBook(dao)
        val replayDao = MemoryPromptReplayDao()
        val traceFile = temp.newFolder().resolve("traces.json")
        val telemetry = PromptCacheTelemetry(providerA, traceFile, json)
        val (http, _) = httpClient { idx, _ -> sseBody("第${idx}幕绝对机密正文TOKEN_PROSE_$idx") }
        val creds = VaultRelayCredentialStore(temp.newFolder().resolve("c.enc"), testCodec(), json)
        val profile = creds.upsertLocalProfile(
            "local:test", null, "OpenAI", "openai", "https://api.openai.com/v1",
            secretKey, "gpt-4.1", listOf("gpt-4.1"), "auto", null, null, true, "user_turn",
        )
        val draftDao = MemoryCardDraftDao(dao, "local:test")
        val engine = StandaloneVaultEngine(
            RoomStandaloneVaultStore(dao, json), creds, DirectRelayClient(http, json), json, { "local:test" }, draftDao,
            promptReplay = replayDao, cacheTelemetry = telemetry,
        )
        val model = "relay:${profile.id}:gpt-4.1"
        val sid = engine.createLocalSession("p1", "指纹章", model, "绝密开场前情").session?.id.orEmpty()

        val done1 = engine.streamLocalTurn("p1", sid, "玩家绝密输入ALPHA", model, "req_fp_1")
            .toList().filterIsInstance<ChatStreamEvent.Done>().single()
        val done2 = engine.streamLocalTurn("p1", sid, "玩家绝密输入BETA", model, "req_fp_2")
            .toList().filterIsInstance<ChatStreamEvent.Done>().single()
        // Swipe turn 2: system + turn 1 remain identical, divergence starts at tail user block (index 4 in user_turn).
        engine.streamLocalTurn("p1", sid, "", model, "req_fp_3", mode = "swipe", targetMsgId = done2.msgId)
            .toList().filterIsInstance<ChatStreamEvent.Done>().single()
        // Edit GEMINI.md: system prefix changes -> divergence at block 0.
        dao.book = dao.book.copy(geminiMd = "改写后的全新长设定")
        engine.streamLocalTurn("p1", sid, "玩家绝密输入GAMMA", model, "req_fp_4")
            .toList().filterIsInstance<ChatStreamEvent.Done>().single()

        assertTrue(done1.msgId.isNotBlank())
        val dump = TheaterLog.exportText()
        val fpLines = dump.lines().filter { "PromptCache preflight_fingerprint" in it }
        assertTrue("Expected at least 4 preflight lines, got ${fpLines.size}", fpLines.size >= 4)
        val lastFour = fpLines.takeLast(4)
        assertTrue(lastFour[0].contains("prefixState=baseline") && lastFour[0].contains("firstDivergedIndex=-1"))
        assertTrue(lastFour[1].contains("prefixState=append_only") && lastFour[1].contains("firstDivergedIndex=-1"))
        assertTrue(lastFour[2].contains("prefixState=prefix_diverged") && lastFour[2].contains("firstDivergedIndex=4"))
        assertTrue(lastFour[3].contains("prefixState=prefix_diverged") && lastFour[3].contains("firstDivergedIndex=0"))
        // Redaction check: zero raw prose, prompt text, or secrets in TheaterLog.
        for (secret in listOf("玩家绝密输入", "TOKEN_PROSE_", "绝密开场前情", secretKey, "改写后的全新长设定")) {
            assertFalse("Log leaked $secret", dump.contains(secret))
        }
    }

    @Test fun cacheProbeDetectsNormalAndSwallowedSystemAndMeasuresCacheHit() = runBlocking {
        // Case A: normal system works, prompt_cache_key rejected -> auto-downgraded to user, Call 2 hits 78% cache.
        val capsA = InMemoryRelayCapabilityStore()
        val callsA = mutableListOf<JsonObject>()
        val httpA = OkHttpClient.Builder().addInterceptor { chain ->
            val body = readRequestJson(chain.request())
            callsA += body
            if ("prompt_cache_key" in body) {
                val errJson = """{"error":{"message":"Unknown parameter: 'prompt_cache_key'","param":"prompt_cache_key"}}"""
                httpResponse(chain.request(), 400, errJson)
            } else {
                val msgs = body.getValue("messages").jsonArray
                val sysText = msgs[0].jsonObject.getValue("content").jsonPrimitive.content
                val sentinel = Regex("ZJ[A-Z0-9]{4}").find(sysText)?.value.orEmpty()
                val cached = if (msgs.size > 2) 2184 else 0
                val okJson = """{"choices":[{"message":{"content":"$sentinel"},"finish_reason":"stop"}],""" +
                    """"usage":{"prompt_tokens":2800,"prompt_tokens_details":{"cached_tokens":$cached},"completion_tokens":8}}"""
                httpResponse(chain.request(), 200, okJson)
            }
        }.build()
        val sentinelsA = ArrayDeque(listOf("ZJ1111", "ZJ2222"))
        val probeA = DirectRelayCacheProbe(DirectRelayClient(httpA, json, capsA), sentinelGenerator = { sentinelsA.removeFirst() })
        val profileA = RelayProfile(id = "pa", protocol = "openai", baseUrl = "https://relay-a.example/v1", defaultModel = "gpt-4.1")
        val outcomeA = probeA.run(profileA, key, "gpt-4.1", requireHttps = true)
        assertTrue(outcomeA.ok)
        val sumA = requireNotNull(outcomeA.summary)
        assertEquals(SystemPromptProbeStatus.SUPPORTED.wire, sumA.systemStatus)
        assertEquals(CacheHitProbeStatus.HIT.wire, sumA.cacheStatus)
        assertEquals(78, sumA.cacheHitPct)
        assertEquals(2184, sumA.cacheReadTokens)
        assertEquals(listOf("session_headers", "user"), sumA.acceptedOptionalFields)
        assertEquals(listOf("prompt_cache_key"), sumA.rejectedOptionalFields)
        assertEquals(3, callsA.size) // 400 + retry warm + cache hit check
        assertEquals(sumA, capsA.snapshot(target(profileA, owner = "")).lastProbe)

        // Case B: reverse proxy swallows role="system" -> probe detects SWALLOWED, verifies user_turn, hits 75% cache.
        val capsB = InMemoryRelayCapabilityStore()
        val callsB = mutableListOf<JsonObject>()
        val httpB = OkHttpClient.Builder().addInterceptor { chain ->
            val body = readRequestJson(chain.request())
            callsB += body
            val msgs = body.getValue("messages").jsonArray
            val firstMsg = msgs[0].jsonObject
            val reply = if (firstMsg.getValue("role").jsonPrimitive.content == "system") {
                "你好，请问有什么可以帮你？"
            } else {
                Regex("ZJ[A-Z0-9]{4}").find(firstMsg.getValue("content").jsonPrimitive.content)?.value ?: "无"
            }
            val cached = if (msgs.size >= 5) 2100 else 0
            val okJson = """{"choices":[{"message":{"content":"$reply"},"finish_reason":"stop"}],""" +
                """"usage":{"prompt_tokens":2800,"prompt_tokens_details":{"cached_tokens":$cached},"completion_tokens":8}}"""
            httpResponse(chain.request(), 200, okJson)
        }.build()
        val sentinelsB = ArrayDeque(listOf("ZJAAAA", "ZJBBBB", "ZJCCCC"))
        val probeB = DirectRelayCacheProbe(DirectRelayClient(httpB, json, capsB), sentinelGenerator = { sentinelsB.removeFirst() })
        val profileB = RelayProfile(id = "pb", protocol = "openai", baseUrl = "https://swallow.example/v1", systemPromptMode = "system")
        val outcomeB = probeB.run(profileB, key, "gemini-4-hydrogen-high", requireHttps = true)
        assertTrue(outcomeB.ok)
        val sumB = requireNotNull(outcomeB.summary)
        assertEquals(SystemPromptProbeStatus.SWALLOWED.wire, sumB.systemStatus)
        assertTrue(sumB.userTurnVerified)
        assertEquals("user_turn", sumB.testedMode)
        assertEquals(75, sumB.cacheHitPct)
        assertTrue(com.ye.zhijiantheater.ui.RelayCacheDiagnosticsLogic.recommendation(sumB, "system").contains("首轮对话注入"))
        assertEquals(3, callsB.size) // Call 1 (system) + Call 1b (user_turn) + Call 2 (cache hit)
        // Verify Call 1b and Call 2 shared byte-identical user_turn prefix and sticky keys.
        assertEquals(callsB[1].getValue("messages").jsonArray.take(3), callsB[2].getValue("messages").jsonArray.take(3))
        assertEquals(callsB[1]["user"], callsB[2]["user"])

        // Case C: public HTTPS guard rejects cleartext HTTP without touching network.
        val httpGuard = OkHttpClient.Builder().addInterceptor { error("Must not connect over HTTP") }.build()
        val guardOutcome = DirectRelayCacheProbe(DirectRelayClient(httpGuard, json)).run(
            RelayProfile(id = "pc", protocol = "openai", baseUrl = "http://insecure.example/v1"),
            key, "gpt-4.1", requireHttps = true,
        )
        assertFalse(guardOutcome.ok)
        assertTrue(guardOutcome.errorMessage.contains("HTTPS"))

        // Case D: 401 aborts on first call and redacts secret.
        val authCalls = AtomicInteger(0)
        val httpAuth = OkHttpClient.Builder().addInterceptor { chain ->
            authCalls.incrementAndGet()
            httpResponse(chain.request(), 401, """{"error":{"message":"invalid api key $key"}}""")
        }.build()
        val authOutcome = DirectRelayCacheProbe(DirectRelayClient(httpAuth, json)).run(
            profileA, key, "gpt-4.1", requireHttps = true,
        )
        assertFalse(authOutcome.ok)
        assertEquals(1, authCalls.get())
        assertFalse(authOutcome.errorMessage.contains(key))
    }
}
