package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.relay.DirectImageClient
import com.ye.zhijiantheater.data.relay.DirectImageLogic
import com.ye.zhijiantheater.data.relay.DirectImageRequest
import com.ye.zhijiantheater.data.relay.ExtractedImagePayload
import com.ye.zhijiantheater.data.relay.LocalImagePresets
import com.ye.zhijiantheater.data.relay.LocalImageProtocol
import com.ye.zhijiantheater.data.relay.LocalImageRefPayload
import com.ye.zhijiantheater.ui.components.originBindingKey
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.CRC32
import java.util.zip.Deflater
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

internal fun buildMinimalValidPng(seed: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val dos = DataOutputStream(out)
    dos.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
    fun chunk(type: String, data: ByteArray) {
        dos.writeInt(data.size)
        val typeBytes = type.toByteArray(Charsets.US_ASCII)
        dos.write(typeBytes)
        dos.write(data)
        val crc = CRC32().apply { update(typeBytes); update(data) }.value
        dos.writeInt(crc.toInt())
    }
    val ihdr = ByteArrayOutputStream().apply {
        DataOutputStream(this).apply {
            writeInt(1); writeInt(1); writeByte(8); writeByte(2); writeByte(0); writeByte(0); writeByte(0)
        }
    }.toByteArray()
    chunk("IHDR", ihdr)
    val rawPixel = byteArrayOf(0, (seed and 0xFF).toByte(), ((seed * 3) and 0xFF).toByte(), 0x7F)
    val deflater = Deflater()
    deflater.setInput(rawPixel)
    deflater.finish()
    val buf = ByteArray(64)
    val len = deflater.deflate(buf)
    deflater.end()
    chunk("IDAT", buf.copyOf(len))
    chunk("IEND", ByteArray(0))
    return out.toByteArray()
}

internal val truncatedPng = byteArrayOf(
    0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
)


class DirectImageProtocolTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val validPng = buildMinimalValidPng(seed = 1)
    private val validPngB64 = Base64.getEncoder().encodeToString(validPng)

    @Test fun urlBuildingProtocolsSizingPayloadAndSsrfGuards() {
        assertEquals("gpt-image-2", LocalImagePresets.defaultModelFor(LocalImageProtocol.OPENAI_IMAGES))
        assertTrue(DirectImageLogic.validateImageRelayUrl("https://api.example.com/v1", true).isSuccess)
        assertTrue(DirectImageLogic.validateImageRelayUrl("http://127.0.0.1:8080/v1", true).isFailure)
        assertTrue(DirectImageLogic.validateImageRelayUrl("http://127.0.0.1:8080/v1", false).isSuccess)
        assertTrue(DirectImageLogic.validateImageRelayUrl("http://remote.example.com/v1", false).isFailure)

        val genUrl = DirectImageLogic.buildImageEndpointUrl(
            LocalImageProtocol.OPENAI_IMAGES,
            "https://api.example.com/v1/images/edits",
            useEdits = false,
        )
        assertEquals("https://api.example.com/v1/images/generations", genUrl)
        val editsUrl = DirectImageLogic.buildImageEndpointUrl(
            LocalImageProtocol.OPENAI_IMAGES,
            "https://api.example.com",
            useEdits = true,
        )
        assertEquals("https://api.example.com/v1/images/edits", editsUrl)
        val gemUrl = DirectImageLogic.buildImageEndpointUrl(
            LocalImageProtocol.GEMINI_NATIVE,
            "https://generativelanguage.googleapis.com",
            modelId = "models/gemini-2.5-flash-image",
        )
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash-image:generateContent",
            gemUrl,
        )
        val chatUrl = DirectImageLogic.buildImageEndpointUrl(
            LocalImageProtocol.OPENAI_CHAT,
            "https://relay.example.com/v1/chat/completions",
        )
        assertEquals("https://relay.example.com/v1/chat/completions", chatUrl)

        assertFalse(DirectImageLogic.shouldUseEditsEndpoint("dall-e-3", true))
        assertFalse(DirectImageLogic.shouldUseEditsEndpoint("Kwai-Kolors/Kolors", true))
        assertTrue(DirectImageLogic.shouldUseEditsEndpoint("gpt-image-2", true))
        assertEquals("1792x1024", DirectImageLogic.resolveOpenAiImageSize("dall-e-3", "landscape", false))
        assertEquals("1280x960", DirectImageLogic.resolveOpenAiImageSize("Kwai-Kolors/Kolors", "landscape", true))
        assertEquals("1024x1536", DirectImageLogic.resolveOpenAiImageSize("gpt-image-2", "portrait", false))

        assertNotNull(DirectImageLogic.validateImagePayload(validPng))
        assertNull(DirectImageLogic.validateImagePayload(truncatedPng))

        assertEquals(
            originBindingKey("openai_images", "https://api.example.com/v1"),
            originBindingKey("openai_images", "https://API.EXAMPLE.COM:443/v2"),
        )
        assertFalse(
            originBindingKey("openai_images", "https://a.example.com") ==
                originBindingKey("openai_images", "https://b.example.com"),
        )
        assertFalse(
            originBindingKey("openai_images", "https://a.example.com") ==
                originBindingKey("gemini_native", "https://a.example.com"),
        )

        assertTrue(DirectImageLogic.validateImageDownloadUrl("https://cdn.example.com/out/still.png").isSuccess)
        val blockedUrls = listOf(
            "http://cdn.example.com/still.png",
            "https://localhost/still.png",
            "https://127.0.0.1/still.png",
            "https://10.0.0.1/still.png",
            "https://192.168.1.9/still.png",
            "https://169.254.169.254/latest/meta-data",
            "https://100.64.0.1/internal.png",
            "https://198.18.0.1/bench.png",
            "https://192.0.2.1/test.png",
            "https://203.0.113.1/test.png",
            "https://[::1]/still.png",
            "https://[::ffff:127.0.0.1]/still.png",
            "https://[2001:db8::1]/still.png",
            "https://[fc00::1]/still.png",
            "https://user:pass@cdn.example.com/still.png",
        )
        blockedUrls.forEach { bad ->
            assertTrue("Should block $bad", DirectImageLogic.validateImageDownloadUrl(bad).isFailure)
        }
    }

    @Test fun responseParsersAndErrorRedactionBeforeTruncation() {
        val sfJson = """{"images":[{"b64_json":"data:image/png;base64,$validPngB64"}]}"""
        val sfRes = DirectImageLogic.parseImageResponse(LocalImageProtocol.OPENAI_IMAGES, sfJson, json).getOrThrow()
        assertTrue(sfRes is ExtractedImagePayload.InlineBytes)
        assertEquals(validPng.size, (sfRes as ExtractedImagePayload.InlineBytes).bytes.size)

        val gemJson = """{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"image/png","data":"$validPngB64"}}]}}]}"""
        val gemRes = DirectImageLogic.parseImageResponse(LocalImageProtocol.GEMINI_NATIVE, gemJson, json).getOrThrow()
        assertTrue(gemRes is ExtractedImagePayload.InlineBytes)

        val gemBlocked = """{"candidates":[{"finishReason":"SAFETY"}]}"""
        assertTrue(DirectImageLogic.parseImageResponse(LocalImageProtocol.GEMINI_NATIVE, gemBlocked, json).isFailure)

        val chatJson = """{"choices":[{"message":{"content":"已生成：\n![scene](data:image/png;base64,$validPngB64)"}}]}"""
        val chatRes = DirectImageLogic.parseImageResponse(LocalImageProtocol.OPENAI_CHAT, chatJson, json).getOrThrow()
        assertTrue(chatRes is ExtractedImagePayload.InlineBytes)

        val chatUrlJson = """{"choices":[{"message":{"images":[{"image_url":{"url":"https://cdn.example.com/img.png"}}]}}]}"""
        val chatUrlRes = DirectImageLogic.parseImageResponse(LocalImageProtocol.OPENAI_CHAT, chatUrlJson, json).getOrThrow()
        assertEquals("https://cdn.example.com/img.png", (chatUrlRes as ExtractedImagePayload.RemoteUrl).url)

        val customKey = "custom_relay_key_crossing_boundary_987654321"
        val nonJsonBody = "x".repeat(170) + customKey + " tail"
        val nonJsonMsg = DirectImageLogic.extractApiErrorMessage(nonJsonBody, 502, customKey, json)
        assertEquals("生图接口返回 HTTP 502", nonJsonMsg)
        assertFalse(nonJsonMsg.contains("custom_relay"))

        val jsonErr = """{"error":{"message":"${"a".repeat(170)}$customKey rejected"}}"""
        val jsonMsg = DirectImageLogic.extractApiErrorMessage(jsonErr, 401, customKey, json)
        assertFalse(jsonMsg.contains("custom_relay"))
    }

    @Test fun directImageClientHandlesFallbackOneShot503SiliconFlowOpenRouterAndSafeDownload() = runBlocking {
        val seenPaths = mutableListOf<String>()
        val seenBodies = mutableListOf<String>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            seenPaths += req.url.encodedPath
            val bodyBuf = Buffer()
            req.body?.writeTo(bodyBuf)
            seenBodies += bodyBuf.readUtf8()
            when {
                req.url.encodedPath.endsWith("/images/edits") ->
                    okResponse(req, 404, """{"error":{"message":"not found"}}""")
                req.url.encodedPath.endsWith("/images/generations") -> {
                    assertEquals("Bearer sk-test-key-12345678", req.header("Authorization"))
                    okResponse(req, 200, """{"data":[{"url":"https://cdn.example.com/first"}]}""")
                }
                req.url.toString() == "https://cdn.example.com/first" -> {
                    assertNull(req.header("Authorization"))
                    Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(302).message("Found")
                        .header("Location", "https://cdn.example.com/final.png")
                        .body(ByteArray(0).toResponseBody("text/plain".toMediaType()))
                        .build()
                }
                req.url.toString() == "https://cdn.example.com/final.png" -> {
                    assertNull(req.header("Authorization"))
                    Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .body(validPng.toResponseBody("image/png".toMediaType()))
                        .build()
                }
                req.url.encodedPath.endsWith(":generateContent") -> {
                    assertEquals("AIzaTestGeminiKey123456", req.header("x-goog-api-key"))
                    val body = """{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"image/png","data":"$validPngB64"}}]}}]}"""
                    okResponse(req, 200, body)
                }
                req.url.encodedPath.endsWith("/chat/completions") ->
                    okResponse(req, 200, """{"choices":[{"message":{"content":"![](data:image/png;base64,$validPngB64)"}}]}""")
                else -> okResponse(req, 500, """{"error":{"message":"unexpected"}}""")
            }
        }.build()

        val client = DirectImageClient(http, json, enforcePublicDownloadDns = false)
        val ref = LocalImageRefPayload("heroine", "heroine_ref.png", "image/png", validPng)
        val openAiRes = client.generateImage(
            DirectImageRequest(
                protocol = LocalImageProtocol.OPENAI_IMAGES,
                baseUrl = "https://relay.example.com",
                apiKey = "sk-test-key-12345678",
                model = "gpt-image-2",
                promptWithRefs = "WITH_REFS",
                promptWithoutRefs = "WITHOUT_REFS",
                aspect = "landscape",
                refs = listOf(ref),
            ),
        )
        assertEquals("image/png", openAiRes.mime)
        assertEquals(listOf("/v1/images/edits", "/v1/images/generations", "/first", "/final.png"), seenPaths)
        assertTrue(seenBodies[1].contains("WITHOUT_REFS"))
        assertFalse(seenBodies[1].contains("WITH_REFS"))

        val sfRes = client.generateImage(
            DirectImageRequest(
                protocol = LocalImageProtocol.OPENAI_IMAGES,
                baseUrl = "https://api.siliconflow.cn/v1",
                apiKey = "sk-test-key-12345678",
                model = "Kwai-Kolors/Kolors",
                promptWithRefs = "SF_WITH_REF",
                promptWithoutRefs = "SF_NO_REF",
                aspect = "landscape",
                refs = listOf(ref),
            ),
        )
        assertEquals("image/png", sfRes.mime)
        val sfBody = seenBodies.last { it.isNotEmpty() }
        assertTrue(sfBody.contains(""""image":"data:image/png;base64,"""))
        assertTrue(sfBody.contains(""""image_size":"1280x960""""))

        val gemRes = client.generateImage(
            DirectImageRequest(
                protocol = LocalImageProtocol.GEMINI_NATIVE,
                baseUrl = "https://generativelanguage.googleapis.com",
                apiKey = "AIzaTestGeminiKey123456",
                model = "gemini-2.5-flash-image",
                promptWithRefs = "GEM_PROMPT",
                promptWithoutRefs = "GEM_PROMPT",
                aspect = "portrait",
                refs = listOf(ref),
            ),
        )
        assertEquals(".png", gemRes.ext)

        val chatRes = client.generateImage(
            DirectImageRequest(
                protocol = LocalImageProtocol.OPENAI_CHAT,
                baseUrl = "https://openrouter.ai/api/v1",
                apiKey = "sk-test-key-12345678",
                model = "google/gemini-2.5-flash-image",
                promptWithRefs = "CHAT_PROMPT",
                promptWithoutRefs = "CHAT_PROMPT",
                aspect = "square",
            ),
        )
        assertEquals("image/png", chatRes.mime)
        assertTrue(seenBodies.last().contains(""""modalities":["image","text"]"""))

        // 503 with Retry-After: 0 MUST NOT replay a billing POST (OneShotRequestBody)
        val callsOn503 = AtomicInteger(0)
        val noRetryHttp = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            assertTrue(req.body?.isOneShot() == true)
            callsOn503.incrementAndGet()
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(503).message("Unavailable")
                .header("Retry-After", "0")
                .body("""{"error":{"message":"busy sk-secret999999"}}""".toResponseBody("application/json".toMediaType()))
                .build()
        }.build()
        val strictClient = DirectImageClient(noRetryHttp, json, enforcePublicDownloadDns = false)
        val err = runCatching {
            strictClient.generateImage(
                DirectImageRequest(
                    protocol = LocalImageProtocol.OPENAI_IMAGES,
                    baseUrl = "https://relay.example.com/v1",
                    apiKey = "sk-secret999999",
                    model = "gpt-image-2",
                    promptWithRefs = "P",
                    promptWithoutRefs = "P",
                    aspect = "landscape",
                    refs = listOf(ref),
                ),
            )
        }.exceptionOrNull()
        assertTrue(err is IOException)
        assertEquals(1, callsOn503.get())
        assertFalse(err?.message.orEmpty().contains("sk-secret999999"))
    }

    private fun okResponse(req: Request, code: Int, body: String): Response =
        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code).message("OK")
            .body(body.toResponseBody("application/json".toMediaType())).build()

}
