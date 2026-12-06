package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.relay.*
import java.net.*
import java.util.UUID
import javax.net.ssl.SSLHandshakeException
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class ByokCatalogAndErrorTranslatorTest {
    private val key = UUID.randomUUID().toString()

    @Test fun catalogDetectsPrefixesAndPrefersCompatibleChatModels() {
        val catalog = ByokProviderCatalog
        assertEquals(listOf("deepseek", "siliconflow", "custom", "gemini", "openrouter", "anthropic", "openai"),
            catalog.presets.map { it.id })
        for ((prefix, id) in mapOf("AIza" to "gemini", "sk-ant-" to "anthropic", "sk-or-v1-" to "openrouter",
            "sk-or-" to "openrouter", "sk-proj-" to "openai"))
            assertEquals(KeyDetectionResult.Matched(id), catalog.detectFromKey(prefix + key))
        assertEquals(KeyDetectionResult.Ambiguous(listOf("deepseek", "siliconflow", "custom", "openai")),
            catalog.detectFromKey("sk-" + key))
        assertEquals(KeyDetectionResult.Ambiguous(listOf("custom", "deepseek", "siliconflow")), catalog.detectFromKey(key))
        assertEquals(KeyDetectionResult.Empty, catalog.detectFromKey(""))
        assertEquals(KeyDetectionResult.Empty, catalog.detectFromKey("\r\n  "))
        assertEquals(KeyDetectionResult.Matched("openai"), catalog.detectFromKey("\n sk-proj-" + key + "\r\n"))
        for (invalid in listOf("短", "sk-proj-\n" + key, "tiny", key + "\u007f")) assertTrue(catalog.detectFromKey(invalid) is KeyDetectionResult.Invalid)
        assertTrue(catalog.validateBaseUrl("http://localhost", true).isFailure)
        assertTrue(catalog.validateBaseUrl("https://user@host", false).isFailure)
        assertEquals("http://localhost", catalog.validateBaseUrl("http://localhost/", false).getOrThrow())
        val preset = catalog.presets.first()
        assertEquals("host/deepseek-chat", catalog.pickRecommendedModel(preset, listOf("other", "deepseek-reasoner", "host/deepseek-chat")))
        assertEquals("chat", catalog.pickRecommendedModel(preset, listOf("embedding", "tts", "whisper", "moderation", "chat")))
        assertEquals("deepseek-chat", catalog.pickRecommendedModel(preset, emptyList()))
    }

    @Test fun diagnosticsDistinguishRecoveryAndNeverEchoCredentials() {
        fun http(code: Int, body: String = "", probe: Boolean = true): ByokDiagnostic {
            val result = ByokErrorTranslator.translateHttp(code, body + " " + key, key, probe)
            assertFalse(result.toString().contains(key))
            return result
        }
        assertEquals(ByokRecoveryAction.OPEN_ADVANCED, http(302).action)
        assertEquals(ByokRecoveryAction.REPASTE_KEY, http(401).action)
        assertEquals(ByokRecoveryAction.SWITCH_FREE_OR_DOMESTIC, http(402).action)
        for (word in listOf("region", "country", "territory", "location"))
            assertNotEquals(http(403).action, http(403, word).action)
        for (code in listOf(404, 405, 501)) {
            assertEquals(ByokRecoveryAction.MANUAL_MODEL_ID, http(code).action)
            assertTrue(http(code).allowManualModelSave)
            assertFalse(http(code, probe = false).allowManualModelSave)
        }
        assertNotEquals(http(429, "rate limit").action, http(429, "insufficient_quota").action)
        assertEquals(ByokRecoveryAction.RETRY, http(503).action)
        val failures = listOf(SSLHandshakeException(key), UnknownHostException(key), ConnectException(key), SocketTimeoutException(key))
        val diagnostics = failures.map { ByokErrorTranslator.translateException(it, key) }
        assertEquals(4, diagnostics.map { it.title }.distinct().size)
        assertTrue(diagnostics.none { it.toString().contains(key) })
    }

    @Test fun probeRejectsMalformedResponsesAndSuppressesEchoedSecrets() = runBlocking {
        var response = """{"models":[{"name":"models/chat","supportedGenerationMethods":["generateContent"]},
            {"name":"models/audio","supportedGenerationMethods":["embedContent"]},{"name":"models/$key"}]}"""
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            check(request.method == "GET" && request.url.encodedPath == "/v1beta/models")
            check(request.header("x-goog-api-key") == key)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(response.toResponseBody()).build()
        }.build()
        val client = DirectRelayClient(http)
        suspend fun probe() = client.testConnection(DirectRelayProtocol.GEMINI, "https://example.invalid", key)
        val valid = probe()
        assertTrue(valid.ok)
        assertTrue(valid.models == listOf("chat"))
        response = "{"
        val malformed = probe()
        assertFalse(malformed.ok)
        assertNotNull(malformed.diagnostic)
        assertFalse(malformed.toString().contains(key))
    }

    @Test fun modelsProbeUsesProtocolAuthAndRefusesRedirects() = runBlocking {
        suspend fun probe(protocol: DirectRelayProtocol, status: Int, body: String): DirectRelayTestResult = coroutineScope {
            ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
                server.soTimeout = 3000
                val base = "http://127.0.0.1:" + server.localPort
                val reply = async(Dispatchers.IO) {
                    server.accept().use { socket ->
                        socket.soTimeout = 3000
                        val reader = socket.getInputStream().bufferedReader()
                        val path = if (protocol == DirectRelayProtocol.GEMINI) "/v1beta/models" else "/v1/models"
                        assertEquals("GET $path HTTP/1.1", reader.readLine())
                        val headers = generateSequence(reader::readLine).takeWhile { it.isNotEmpty() }.toList()
                        val expected = when (protocol) {
                            DirectRelayProtocol.OPENAI -> "Authorization: Bearer $key"
                            DirectRelayProtocol.ANTHROPIC -> "x-api-key: $key"
                            DirectRelayProtocol.GEMINI -> "x-goog-api-key: $key"
                        }
                        assertTrue(headers.any { it.equals(expected, true) })
                        val bytes = body.toByteArray()
                        val header = "HTTP/1.1 $status Result\r\nLocation: $base/redirect\r\nRetry-After: 0\r\n" +
                            "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                        socket.getOutputStream().apply { write(header.toByteArray()); write(bytes); flush() }
                    }
                }
                val result = DirectRelayClient().testConnection(protocol, base, key, 2000)
                reply.await()
                assertEquals(status, result.statusCode)
                assertFalse(result.toString().contains(key))
                result
            }
        }
        for (protocol in listOf(DirectRelayProtocol.OPENAI, DirectRelayProtocol.ANTHROPIC)) {
            val result = probe(protocol, 200, """{"data":[{"id":"chat"}]}""")
            assertTrue(result.ok)
            assertEquals(listOf("chat"), result.models)
        }
        val gemini = probe(DirectRelayProtocol.GEMINI, 200,
            """{"models":[{"name":"models/chat"},{"name":"models/embedding-1"},{"name":"models/imagen"},{"name":"models/aqa"}]}""")
        assertEquals(listOf("chat"), gemini.models)
        assertEquals(true, probe(DirectRelayProtocol.OPENAI, 404, "").diagnostic?.allowManualModelSave)
        assertEquals(ByokRecoveryAction.OPEN_ADVANCED, probe(DirectRelayProtocol.OPENAI, 302, "").diagnostic?.action)
        assertEquals(ByokRecoveryAction.RETRY, probe(DirectRelayProtocol.OPENAI, 503, "").diagnostic?.action)
        assertEquals(ByokRecoveryAction.REPASTE_KEY, probe(DirectRelayProtocol.OPENAI, 401, key).diagnostic?.action)
    }
}
