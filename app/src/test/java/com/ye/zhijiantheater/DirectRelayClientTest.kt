package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.data.model.TokenUsage
import com.ye.zhijiantheater.data.relay.*
import com.ye.zhijiantheater.data.relay.DirectRelayProtocol.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.toList
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class DirectRelayClientTest {
    private val key = "unit-fixture-credential"
    private val base = "https://relay.example:8123/proxy"
    private val turns = listOf(DirectRelayTurn("user", "一"), DirectRelayTurn("assistant", "二"), DirectRelayTurn("user", "三"))

    private fun request(protocol: DirectRelayProtocol, model: String = "model", effort: String = "auto") =
        DirectRelayRequest(RelayProfile(protocol = protocol.wire, baseUrl = base, reasoningEffort = effort),
            model, "设定", turns)

    private fun response(req: Request, body: ResponseBody, code: Int = 200): Response =
        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code).message("fixture")
            .header("Content-Type", body.contentType().toString()).body(body).build()

    private fun client(payload: String, type: String = "application/json", code: Int = 200, chunk: Long = 8192,
        inspect: (Request) -> Unit = {}): DirectRelayClient {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            inspect(req)
            val source = object : ForwardingSource(Buffer().writeUtf8(payload)) {
                override fun read(sink: Buffer, byteCount: Long) = super.read(sink, minOf(chunk, byteCount))
            }
            response(req, source.buffer().asResponseBody(type.toMediaType()), code)
        }.build()
        return DirectRelayClient(http)
    }

    private fun frames(vararg payloads: String) = payloads.joinToString("") { "data: $it\r\n\r\n" }
    private fun JsonObject.obj(key: String) = getValue(key).jsonObject
    private fun JsonObject.array(key: String) = getValue(key).jsonArray
    private fun JsonObject.str(key: String) = getValue(key).jsonPrimitive.content

    @Test fun idsUrlsAndProtocolValidation() {
        assertEquals("rp_A-1." to "vendor/@m:+a=b", parseRelayModelId(" relay:rp_A-1.:vendor/@m:+a=b "))
        for (bad in listOf("relay::a", "relay:p:", "relay:a/b:m", "relay:p:m?", "Relay:p:m",
            "relay:${"a".repeat(65)}:b", "relay:a:${"m".repeat(121)}")) assertNull(parseRelayModelId(bad))
        assertEquals(OPENAI, DirectRelayProtocol.fromWire(" OpenAI "))
        assertNull(DirectRelayProtocol.fromWireOrNull("other"))
        assertThrows(IllegalArgumentException::class.java) { DirectRelayProtocol.fromWire("other") }
        assertEquals(base, normalizeBaseUrl("  $base////  "))
        assertEquals("http://[::1]/v1", normalizeBaseUrl("http://[::1]:80/v1/"))
        for (bad in listOf("ftp://a", "https:///bad", "https://a?","https://a#", "https://u:p@a",
            "https://@a", "https://a\n/b", "https://a\r/b", "https://a/\u0000", "$base/${"x".repeat(500)}")) {
            assertNull(normalizeBaseUrl(bad))
        }
        assertEquals("$base/v1/chat/completions", buildEndpointUrl(OPENAI, "$base/MODELS/"))
        assertEquals("$base/openai/models", buildEndpointUrl(OPENAI, "$base/openai/CHAT/COMPLETIONS", "models"))
        assertEquals("$base/v2beta/models", buildEndpointUrl(ANTHROPIC, "$base/v2beta/Messages", "models"))
        assertEquals("$base/v1/messages", buildEndpointUrl(ANTHROPIC, "$base/models"))
        assertEquals("$base/v1/messages", buildEndpointUrl(ANTHROPIC, "$base/MODELS/MESSAGES"))
        assertEquals("$base/v1beta/models", buildEndpointUrl(GEMINI, "$base/models/old", "models"))
        assertEquals("$base/v2alpha/models/a%2Fb%2B%3A%40%3D:streamGenerateContent?alt=sse",
            buildEndpointUrl(GEMINI, "$base/v2alpha/models/old", modelId = "models/a/b+:@="))
    }

    @Test fun authHeadersAndWireRequest() = runBlocking {
        for (protocol in DirectRelayProtocol.entries) {
            val req = request(protocol)
            val headers = buildAuthHeaders(protocol, key)
            assertFalse(headers.toString().contains(key))
            val keyHeader = when (protocol) {
                OPENAI -> "Authorization"
                ANTHROPIC -> "x-api-key"
                GEMINI -> "x-goog-api-key"
            }
            val wireKey = if (protocol == OPENAI) "Bearer $key" else key
            client("{}") { outbound ->
                assertEquals("POST", outbound.method)
                assertEquals(buildEndpointUrl(protocol, base, modelId = req.modelId), outbound.url.toString())
                assertFalse(outbound.url.toString().contains(key))
                assertEquals(wireKey, outbound.header(keyHeader))
                assertEquals(if (protocol == ANTHROPIC) "2023-06-01" else null, outbound.header("anthropic-version"))
                assertEquals("identity", outbound.header("Accept-Encoding"))
                assertEquals("text/event-stream, application/json", outbound.header("Accept"))
                assertEquals("application/json", outbound.header("Content-Type"))
                val buffer = Buffer()
                requireNotNull(outbound.body).writeTo(buffer)
                assertEquals(buildRequestBody(req), Json.parseToJsonElement(buffer.readUtf8()))
            }.completeText(req, key)
        }
        assertFalse(ResolvedRelayCredential(request(OPENAI).profile, key).toString().contains(key))
    }

    @Test fun bodiesKeepRolesCacheBreakpointsAndOverrides() {
        val ant = request(ANTHROPIC)
        fun assertCached(blocks: JsonArray, expected: String) {
            val block = blocks.single().jsonObject
            assertEquals("text", block.str("type"))
            assertEquals(expected, block.str("text"))
            assertEquals("ephemeral", block.obj("cache_control").str("type"))
        }
        val body = buildRequestBody(ant)
        assertEquals("4096", body.str("max_tokens"))
        assertCached(body.array("system"), "设定")
        val messages = body.array("messages").map { it.jsonObject }
        assertEquals("一", messages.first().str("content"))
        assertCached(messages[1].array("content"), "二")
        assertEquals("三", messages.last().str("content"))
        for (size in 0..2) {
            val short = buildRequestBody(ant.copy(turns = turns.take(size)))
            assertTrue(short.array("messages").all { it.jsonObject["content"] is JsonPrimitive })
        }
        val open = buildRequestBody(request(OPENAI))
        assertEquals(listOf("system", "user", "assistant", "user"), open.array("messages").map { it.jsonObject.str("role") })
        assertEquals("true", open.obj("stream_options").str("include_usage"))
        val gem = request(GEMINI)
        val gemBody = buildRequestBody(gem)
        assertFalse("generationConfig" in gemBody)
        assertEquals("设定", gemBody.obj("systemInstruction").array("parts").single().jsonObject.str("text"))
        assertEquals(listOf("user", "model", "user"), gemBody.array("contents").map { it.jsonObject.str("role") })
        val custom = gem.copy(profile = gem.profile.copy(maxTokens = 80, temperature = 0.4), maxTokensOverride = 99)
        assertEquals("99", buildRequestBody(custom).obj("generationConfig").str("maxOutputTokens"))
        assertEquals("0.4", buildRequestBody(custom).obj("generationConfig").str("temperature"))
    }

    @Test fun thinkingLeavesRoomForProseWithSmallConfiguredLimits() {
        fun body(protocol: DirectRelayProtocol, model: String, effort: String) =
            buildRequestBody(request(protocol, model, effort).copy(maxTokensOverride = 128))
        assertEquals("12288", body(GEMINI, "gemini-2.5-pro", "medium").obj("generationConfig").str("maxOutputTokens"))
        assertEquals("8192", body(GEMINI, "gemini-3-pro", "high").obj("generationConfig").str("maxOutputTokens"))
        for (effort in listOf("high", "xhigh")) assertEquals("128", body(OPENAI, "model", effort).str("max_tokens"))
        assertEquals("128", body(OPENAI, "model", "off").str("max_tokens"))
    }

    @Test fun sixReasoningSettingsAcrossModelGenerations() {
        val efforts = listOf("auto", "off", "low", "medium", "high", "xhigh")
        val anthropicBudgets = listOf(0, 0, 2048, 6144, 12288, 24576)
        val geminiBudgets = listOf(0, 0, 2048, 8192, 16384, 24576)
        val levels = listOf("", "MINIMAL", "LOW", "MEDIUM", "HIGH", "HIGH")
        for ((i, effort) in efforts.withIndex()) {
            val open = buildRequestBody(request(OPENAI, effort = effort))
            assertEquals(listOf(null, "none", "low", "medium", "high", "xhigh")[i], open["reasoning_effort"]?.jsonPrimitive?.content)
            val req = request(ANTHROPIC, effort = "high")
            val ant = buildRequestBody(req.copy(profile = req.profile.copy(temperature = 0.3, maxTokens = 40000),
                reasoningEffortOverride = effort, maxTokensOverride = 7000))
            assertEquals(i <= 1, "temperature" in ant)
            assertEquals(if (i <= 1) 7000 else maxOf(7000, anthropicBudgets[i] + 4096), ant.str("max_tokens").toInt())
            when (i) {
                0 -> assertFalse("thinking" in ant)
                1 -> assertEquals("disabled", ant.obj("thinking").str("type"))
                else -> {
                    assertEquals("enabled", ant.obj("thinking").str("type"))
                    assertEquals(anthropicBudgets[i], ant.obj("thinking").str("budget_tokens").toInt())
                }
            }
            for (model in listOf("gemini-2.5-pro", "vendor/Gemini-3-pro", "gemini-10-fast")) {
                val config = buildRequestBody(request(GEMINI, model, effort))["generationConfig"]?.jsonObject
                if (i == 0) assertNull(config) else {
                    val thinking = requireNotNull(config).obj("thinkingConfig")
                    if (model.startsWith("gemini-2.")) assertEquals(geminiBudgets[i], thinking.str("thinkingBudget").toInt())
                    else assertEquals(levels[i], thinking.str("thinkingLevel"))
                    assertEquals(if (i > 1) JsonPrimitive(true) else null, thinking["includeThoughts"])
                }
            }
        }
    }

    @Test fun thinkFilterAcrossEverySplitAndAtEof() {
        val wire = "前<think>密</think><think>隐</think>后<thi"
        for (split in wire.indices) {
            val output = StringBuilder()
            var thoughts = 0
            val filter = ThinkTagFilter({ output.append(it) }, { thoughts++ })
            filter.push(wire.take(split))
            filter.push(wire.drop(split))
            assertEquals("前后", output.toString())
            filter.flush()
            assertEquals("前后<thi", output.toString())
            assertTrue(thoughts > 0)
        }
        val output = StringBuilder()
        val filter = ThinkTagFilter({ output.append(it) }, {})
        "甲<think>隐藏</thi".forEach { filter.push(it.toString()) }
        filter.flush()
        assertEquals("甲", output.toString())
    }

    @Test fun openAiFragmentedMultilineSseReadsUsageAfterFinish() = runBlocking {
        val wire = ": keepalive\r\n\r\ndata: {\"choices\":\r\ndata: [{\"delta\":{\"reasoning_content\":\"机密\",\"content\":\"<th\"}}]}\r\n\r\n" +
            frames("invalid json", """{"choices":[{"delta":{"content":"ink>隐</thi"}}]}""",
                """{"choices":[{"delta":{"content":"nk>正文<"},"finish_reason":"length"}]}""",
                """{"choices":[],"usage":{"prompt_tokens":13,"prompt_cache_hit_tokens":3,"completion_tokens":8,"output_tokens_details":{"reasoning_tokens":5}}}""",
                "[DONE]", """{"error":"must not be read"}""")
        val events = client(wire, "text/event-stream", chunk = 1).streamChat(request(OPENAI), key).toList()
        assertEquals(DirectRelayEvent.Thinking, events.first())
        assertEquals("正文<", events.filterIsInstance<DirectRelayEvent.Delta>().joinToString("") { it.text })
        assertEquals(DirectRelayEvent.Done(TokenUsage(10, 8, 5, 3, 21), "length"), events.last())
    }

    @Test fun anthropicSplitUsageAndExplicitStop() = runBlocking {
        val wire = frames("""{"type":"message_start","message":{"usage":{"input_tokens":6,"cache_creation_input_tokens":3,"cache_read_input_tokens":7}}}""",
            """{"type":"content_block_delta","delta":{"type":"thinking_delta","thinking":"隐藏"}}""",
            """{"type":"content_block_delta","delta":{"type":"text_delta","text":"答复"}}""",
            """{"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":5}}""",
            """{"type":"message_stop"}""", """{"error":"late"}""")
        val result = client(wire, "text/event-stream", chunk = 2).completeText(request(ANTHROPIC), key)
        assertEquals(DirectRelayCompletionResult("答复", TokenUsage(9, 5, 0, 7, 21), "stop"), result)
    }

    @Test fun geminiSseFlushesUnterminatedFinalFrame() = runBlocking {
        val payload = """{"candidates":[{"content":{"parts":[{"thought":true,"text":"隐藏"},{"text":"正文"}]},"finishReason":"MAX_TOKENS"}],"usageMetadata":{"promptTokenCount":8,"cachedContentTokenCount":3,"candidatesTokenCount":4,"thoughtsTokenCount":2}}"""
        val events = client("data: $payload", "text/event-stream", chunk = 3).streamChat(request(GEMINI), key).toList()
        assertEquals(listOf(DirectRelayEvent.Thinking, DirectRelayEvent.Delta("正文"),
            DirectRelayEvent.Done(TokenUsage(5, 4, 2, 3, 14), "length")), events)
    }

    @Test fun plainJsonForAllProtocols() = runBlocking {
        val open = """{"choices":[{"message":{"content":"<think>密</think>正文"},"finish_reason":"stop"}],"usage":{"prompt_tokens":3,"prompt_tokens_details":{"cached_tokens":6},"completion_tokens":4,"completion_tokens_details":{"reasoning_tokens":2},"total_tokens":12}}"""
        val ant = """{"content":[{"type":"thinking","text":"密"},{"type":"text","text":"正文"}],"stop_reason":"max_tokens","usage":{"input_tokens":3,"cache_creation_input_tokens":2,"cache_read_input_tokens":4,"output_tokens":5}}"""
        val gem = """{"candidates":[{"content":{"parts":[{"thought":true,"text":"密"},{"text":"正文"}]},"finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":5,"cachedContentTokenCount":8,"candidatesTokenCount":2,"thoughtsTokenCount":3,"totalTokenCount":14}}"""
        assertEquals(DirectRelayCompletionResult("正文", TokenUsage(0, 4, 2, 6, 12), "stop"), client(open).completeText(request(OPENAI), key))
        assertEquals(DirectRelayCompletionResult("正文", TokenUsage(5, 5, 0, 4, 14), "length"), client(ant).completeText(request(ANTHROPIC), key))
        assertEquals(DirectRelayCompletionResult("正文", TokenUsage(0, 2, 3, 8, 14), "stop"), client(gem).completeText(request(GEMINI), key))
    }

    private fun failure(client: DirectRelayClient, apiKey: String = key, req: DirectRelayRequest = request(OPENAI)): IOException =
        assertThrows(IOException::class.java) { runBlocking { client.completeText(req, apiKey) } }

    @Test fun redirectAndAllErrorChannelsProtectCredentials() {
        val count = AtomicInteger()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            count.incrementAndGet()
            response(chain.request(), Buffer().writeUtf8(key).asResponseBody(null), 307)
                .newBuilder().header("Location", "https://elsewhere.example/$key").build()
        }.build()
        assertEquals("中转站返回重定向（HTTP 307），已拒绝转发密钥，请核对最终地址", failure(DirectRelayClient(http)).message)
        assertEquals(1, count.get())
        val bad = """{"error":{"message":"invalid $key or Bearer another-token"}}"""
        val transport = DirectRelayClient(OkHttpClient.Builder().addInterceptor { throw IOException("transport $key") }.build())
        for (fixture in listOf(client(bad), client(bad, code = 403), client(frames(bad), "text/event-stream"),
            client("${"a".repeat(215)}$key", code = 401), transport)) {
            val err = failure(fixture)
            val fullTrace = generateSequence<Throwable>(err) { it.cause }.joinToString("\n") { it.message.orEmpty() }
            assertFalse(fullTrace.contains(key))
            assertFalse(fullTrace.contains("unit-"))
            assertFalse(fullTrace.contains("another-token"))
        }
        assertFalse(failure(client("{}"), "$key\nInjected").message.orEmpty().contains(key))
        assertEquals("[REDACTED] [REDACTED]", redactSecret("abc sk-other-key", "abc"))
        assertEquals("解析中转站 JSON 失败", failure(client("broken $key")).message)
    }

    @Test fun boundedJsonSseFramesAndVisibleOutput() = runBlocking {
        val prose = "文".repeat(MAX_OUTPUT_CHARS + 1)
        val result = client("""{"choices":[{"message":{"content":"$prose"}}]}""").completeText(request(OPENAI), key)
        assertEquals(MAX_OUTPUT_CHARS, result.text.length)
        assertEquals("length", result.finishReason)
        val full = "a".repeat(MAX_OUTPUT_CHARS)
        val capped = frames("""{"choices":[{"delta":{"content":"$full"},"finish_reason":"stop"}]}""",
            """{"error":{"message":"must not read past output limit"}}""")
        assertEquals("length", client(capped, "text/event-stream").completeText(request(OPENAI), key).finishReason)
        for (code in listOf(200, 400)) {
            assertTrue(failure(client(" ".repeat(MAX_HTTP_JSON_BYTES + 1), code = code)).message.orEmpty().contains("过大"))
        }
        for (wire in listOf("data: " + "a".repeat(MAX_SSE_EVENT_BYTES), "data: x\n".repeat(MAX_SSE_EVENT_LINES + 1))) {
            assertTrue(failure(client(wire, "text/event-stream")).message.orEmpty().contains("上限"))
        }
    }

    /** Block after the first event until OkHttp receives cancel(), simulating a stalled socket read. */
    private class StalledResponse {
        val cancelled = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val client = DirectRelayClient(OkHttpClient.Builder().eventListener(object : EventListener() {
            override fun canceled(call: Call) { cancelled.countDown() }
        }).addInterceptor { chain ->
            val firstFrame = Buffer().writeUtf8("data: {\"choices\":[{\"delta\":{\"content\":\"live\"}}]}\n\n")
            val source = object : ForwardingSource(firstFrame) {
                override fun read(sink: Buffer, byteCount: Long): Long {
                    if (!firstFrame.exhausted()) return super.read(sink, byteCount)
                    if (!cancelled.await(5, TimeUnit.SECONDS)) throw IOException("call.cancel() missing")
                    throw IOException("socket closed")
                }
                override fun close() {
                    super.close()
                    closed.countDown()
                }
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(source.buffer().asResponseBody("text/event-stream".toMediaType())).build()
        }.build())
    }

    @Test fun timeoutCancelsBlockedBodyAndReportsRelayTimeout() {
        val stalled = StalledResponse()
        val err = failure(stalled.client, req = request(OPENAI).copy(timeoutMs = 1000))
        assertEquals("中转站续写超时，已自动终止", err.message)
        assertEquals(0L, stalled.cancelled.count)
        assertEquals(0L, stalled.closed.count)
    }

    @Test fun collectorCancellationReachesCallAfterLiveDelta() = runBlocking {
        val stalled = StalledResponse()
        val first = CompletableDeferred<String>()
        val collector = launch {
            stalled.client.streamChat(request(OPENAI), key).collect {
                if (it is DirectRelayEvent.Delta) first.complete(it.text)
            }
        }
        assertEquals("live", withTimeout(3000) { first.await() })
        withTimeout(2000) { collector.cancelAndJoin() }
        assertEquals(0L, stalled.cancelled.count)
        assertEquals(0L, stalled.closed.count)
    }
}
