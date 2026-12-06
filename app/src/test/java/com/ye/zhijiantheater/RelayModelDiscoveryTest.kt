package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.relay.DirectRelayClient
import com.ye.zhijiantheater.data.relay.DirectRelayProtocol
import com.ye.zhijiantheater.data.relay.RelayModelListFilter
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

internal fun jsonHttp(code: Int, body: String, contentType: String = "application/json"): OkHttpClient =
    OkHttpClient.Builder().addInterceptor { chain ->
        Response.Builder()
            .request(chain.request())
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code in 200..299) "OK" else "Error")
            .body(body.toResponseBody(contentType.toMediaType()))
            .build()
    }.build()


class RelayModelDiscoveryTest {
    @Test
    fun modelFilterCoversVersionDotChatImageModalitiesFtSuffixAndGeminiStreamEndpoint() = runBlocking {
        val openAiRaw = """
            {
              "data": [
                {"id": "gemini-2.5-flash-image", "supported_endpoint_types": ["/v1/chat/completions"]},
                {"id": "ft:gpt-4o-mini:org:image-generation:123", "supported_endpoint_types": ["openai"]},
                {"id": "gemini-3.1-flash-image", "architecture": {"output_modalities": ["text", "image"]}}
              ]
            }
        """.trimIndent()
        val openAiClient = DirectRelayClient(jsonHttp(200, openAiRaw))
        val chatImg = openAiClient.testConnection(
            DirectRelayProtocol.OPENAI, "https://relay.example.com", "sk-test",
            modelFilter = RelayModelListFilter.IMAGE_OPENAI_CHAT,
        )
        assertEquals(listOf("gemini-2.5-flash-image", "gemini-3.1-flash-image"), chatImg.models)
        val genImg = openAiClient.testConnection(
            DirectRelayProtocol.OPENAI, "https://relay.example.com", "sk-test",
            modelFilter = RelayModelListFilter.IMAGE_OPENAI_IMAGES,
        )
        assertEquals(emptyList<String>(), genImg.models)

        val geminiRaw = """
            {
              "models": [
                {
                  "name": "models/gemini-2.5-pro",
                  "supportedGenerationMethods": [],
                  "supported_endpoint_types": ["/v1beta/models/gemini-2.5-pro:streamGenerateContent"]
                },
                {
                  "name": "models/gemini-non-stream",
                  "supportedGenerationMethods": ["generateContent"],
                  "supported_endpoint_types": ["gemini", "/v1beta/models/gemini-non-stream:generateContent"]
                },
                {
                  "name": "models/gemini-count-only-image",
                  "supported_endpoint_types": ["gemini", "/v1beta/models/gemini-count-only-image:countTokens"]
                },
                {
                  "name": "models/gemini-bare-non-stream",
                  "supported_endpoint_types": ["gemini", "generateContent"]
                },
                {
                  "name": "models/gemini-bare-stream-image",
                  "supported_endpoint_types": ["gemini", "streamGenerateContent"]
                }
              ]
            }
        """.trimIndent()
        val geminiClient = DirectRelayClient(jsonHttp(200, geminiRaw))
        val geminiChat = geminiClient.testConnection(
            DirectRelayProtocol.GEMINI, "https://relay.example.com", "sk-test",
            modelFilter = RelayModelListFilter.CHAT,
        )
        assertEquals(listOf("gemini-2.5-pro"), geminiChat.models)
        val geminiNativeImg = geminiClient.testConnection(
            DirectRelayProtocol.GEMINI, "https://relay.example.com", "sk-test",
            modelFilter = RelayModelListFilter.IMAGE_GEMINI_NATIVE,
        )
        assertEquals(emptyList<String>(), geminiNativeImg.models)
    }

    @Test
    fun openAiModelListFiltersNonChatResponsesOnlyAndNormalizesPathsAndFlags() = runBlocking {
        val raw = """
            {
              "data": [
                {"id": "gpt-4o", "supported_endpoint_types": ["/v1/chat/completions"]},
                {"id": "claude-sonnet-4-5", "supported_endpoint_types": ["openai", "anthropic"]},
                {"id": "Qwen/Qwen2.5-72B-Instruct"},
                {"id": "perplexity/sonar-deep-research"},
                {"id": "ft:gpt-4o-mini:org:image:123", "architecture": {"output_modalities": ["text"]}},
                {"id": "gpt-5-pro"},
                {"id": "rerank-v3.5"},
                {"id": "gemini-live-2.5-flash-preview"},
                {"id": "CogVideoX-5b"},
                {"id": "Llama-Guard-3-8B"},
                {"id": "o3-pro"},
                {"id": "text-embedding-3-large"},
                {"id": "whisper-1"},
                {"id": "tts-1-hd"},
                {"id": "dall-e-3"},
                {"id": "gemini-2.5-flash-image"},
                {"id": "only-anthropic", "supported_endpoint_types": ["/v1/messages"]},
                {"id": "empty-endpoints", "supported_endpoint_types": []},
                {"id": "disabled-zero", "enabled": 0},
                {"id": "公告: 余额不足请充值"}
              ]
            }
        """.trimIndent()
        val client = DirectRelayClient(jsonHttp(200, raw))
        val result = client.testConnection(DirectRelayProtocol.OPENAI, "https://relay.example.com", "sk-test-token")
        assertTrue(result.ok)
        assertEquals(
            listOf(
                "gpt-4o",
                "claude-sonnet-4-5",
                "Qwen/Qwen2.5-72B-Instruct",
                "perplexity/sonar-deep-research",
                "ft:gpt-4o-mini:org:image:123",
            ),
            result.models,
        )
        assertEquals(15, result.filteredOutCount)
    }

    @Test
    fun imageFiltersStrictlyMatchProtocolCapabilitiesAndRejectEmptyGeminiMethods() = runBlocking {
        val geminiRaw = """
            {
              "models": [
                {"name": "models/gemini-2.5-pro", "supported_endpoint_types": ["/v1beta/models/gemini-2.5-pro:streamGenerateContent"]},
                {
                  "name": "models/gemini-2.5-flash-image",
                  "supported_endpoint_types": ["/v1beta/models/gemini-2.5-flash-image:generateContent"]
                },
                {"name": "models/imagen-3.0-generate-002", "supportedGenerationMethods": ["predict"]},
                {"name": "models/empty-methods-chat", "supportedGenerationMethods": []},
                {"name": "models/text-embedding-004", "supportedGenerationMethods": ["embedContent"]}
              ]
            }
        """.trimIndent()
        val geminiClient = DirectRelayClient(jsonHttp(200, geminiRaw))
        val geminiChat = geminiClient.testConnection(
            DirectRelayProtocol.GEMINI, "https://relay.example.com", "sk-test",
            modelFilter = RelayModelListFilter.CHAT,
        )
        assertEquals(listOf("gemini-2.5-pro"), geminiChat.models)

        val geminiNativeImg = geminiClient.testConnection(
            DirectRelayProtocol.GEMINI, "https://relay.example.com", "sk-test",
            modelFilter = RelayModelListFilter.IMAGE_GEMINI_NATIVE,
        )
        assertEquals(listOf("gemini-2.5-flash-image"), geminiNativeImg.models)

        val openAiRaw = """
            {
              "data": [
                {"id": "gpt-4o", "supported_endpoint_types": ["openai"]},
                {"id": "gpt-image-1"},
                {"id": "edits-only-img", "supported_endpoint_types": ["/v1/images/edits"]},
                {
                  "id": "gemini-2.5-flash-image",
                  "supported_endpoint_types": ["openai"],
                  "architecture": {"output_modalities": ["image", "text"]}
                },
                {"id": "text-embedding-3-large"}
              ]
            }
        """.trimIndent()
        val openAiClient = DirectRelayClient(jsonHttp(200, openAiRaw))
        val openAiImages = openAiClient.testConnection(
            DirectRelayProtocol.OPENAI, "https://relay.example.com", "sk-test",
            modelFilter = RelayModelListFilter.IMAGE_OPENAI_IMAGES,
        )
        assertEquals(listOf("gpt-image-1"), openAiImages.models)

        val openAiChatImg = openAiClient.testConnection(
            DirectRelayProtocol.OPENAI, "https://relay.example.com", "sk-test",
            modelFilter = RelayModelListFilter.IMAGE_OPENAI_CHAT,
        )
        assertEquals(listOf("gemini-2.5-flash-image"), openAiChatImg.models)
    }

}
