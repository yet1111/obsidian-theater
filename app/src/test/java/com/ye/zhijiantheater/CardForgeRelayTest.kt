package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.cardforge.CardForgeException
import com.ye.zhijiantheater.data.cardforge.forgeImageExecutor
import com.ye.zhijiantheater.data.cardforge.forgeTextExecutor
import com.ye.zhijiantheater.data.relay.DirectImageClient
import com.ye.zhijiantheater.data.relay.DirectRelayClient
import com.ye.zhijiantheater.data.relay.DirectRelayFailureCategory
import com.ye.zhijiantheater.data.relay.LocalImageProtocol
import com.ye.zhijiantheater.data.vault.VaultAesGcmCodec
import com.ye.zhijiantheater.data.vault.VaultImageRelayStore
import com.ye.zhijiantheater.data.vault.VaultRelayCredentialStore
import com.ye.zhijiantheater.data.vault.VaultSecretKeyProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.Base64
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

internal class CardForgeRelayTest : LocalPromptReplayFixture() {
    private val owner = "local:forge"
    private val baseUrl = "https://forge.example/v1"
    private val textFile get() = temp.root.resolve("text.enc")
    private val imageFile get() = temp.root.resolve("image.enc")

    private fun credentials(codec: VaultAesGcmCodec = testCodec()) = VaultRelayCredentialStore(textFile, codec, json)
    private fun images(codec: VaultAesGcmCodec = testCodec()) = VaultImageRelayStore(imageFile, codec, json) { true }

    private suspend fun saveProfile(store: VaultRelayCredentialStore) = store.upsertLocalProfile(
        owner, null, "工坊用例", "openai", baseUrl, secretKey, "chat", listOf("chat"), "high", null, null, true,
    ).id

    private fun assertForgeError(category: DirectRelayFailureCategory, action: suspend () -> Unit): CardForgeException {
        val failure = assertThrows(CardForgeException::class.java) { runBlocking { action() } }
        assertEquals(category, failure.category)
        assertFalse(failure.message.orEmpty().contains(secretKey))
        assertNull(failure.cause)
        return failure
    }

    @Test fun textExecutorSendsOwnerModelPromptsAndPerRequestEffort() = runBlocking {
        val store = credentials()
        val selection = "relay:${saveProfile(store)}:chat"
        val (http, bodies) = httpClient { _, _ -> sseBody("响应") }
        val executor = forgeTextExecutor(store, DirectRelayClient(http))
        assertEquals("响应", executor.complete(owner, selection, "系统约束", "大纲", 2048, "low"))
        assertEquals("响应", executor.complete(owner, selection, "系统约束", "成卡", 8192, null))

        assertEquals(listOf("low", "high"), bodies.map { it.getValue("reasoning_effort").jsonPrimitive.content })
        assertEquals(listOf(2048, 8192), bodies.map { it.getValue("max_tokens").jsonPrimitive.int })
        for ((body, expected) in bodies.zip(listOf("大纲", "成卡"))) {
            assertEquals("chat", body.getValue("model").jsonPrimitive.content)
            assertFalse(body.containsKey("prompt_cache_key"))
            val messages = body.getValue("messages").jsonArray
            assertEquals(listOf("system", "user"), messages.map { it.jsonObject.getValue("role").jsonPrimitive.content })
            assertEquals(listOf("系统约束", expected), messages.map { it.jsonObject.getValue("content").jsonPrimitive.content })
        }
    }

    @Test fun invalidSelectionWrongOwnerAndSensitiveModelNeverReachTransport() = runBlocking {
        val store = credentials()
        val id = saveProfile(store)
        val (http, bodies) = httpClient { _, _ -> sseBody("意外请求") }
        val executor = forgeTextExecutor(store, DirectRelayClient(http))
        for ((candidateOwner, selection) in listOf(
            owner to "invalid/$secretKey",
            "local:other" to "relay:$id:chat",
            owner to "relay:$id:$secretKey",
        )) {
            assertForgeError(DirectRelayFailureCategory.INVALID_CONFIG) {
                executor.complete(candidateOwner, selection, "system", "user", 2048, "low")
            }
        }
        assertTrue(bodies.isEmpty())
    }

    @Test fun imageRelayUsesSavedOwnerConfigurationForReferenceFreePortrait() = runBlocking {
        val store = images()
        store.save(owner, LocalImageProtocol.OPENAI_IMAGES.wire, baseUrl, secretKey, "image")
        val pixel = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jRZkAAAAASUVORK5CYII="
        val (http, bodies) = httpClient { _, _ ->
            """{"data":[{"b64_json":"$pixel"}]}""".toResponseBody("application/json".toMediaType())
        }
        val bytes = forgeImageExecutor(store, DirectImageClient(http)).generate(owner, "车站等候室", "portrait")
        assertArrayEquals(Base64.getDecoder().decode(pixel), bytes)
        val body = bodies.single()
        assertEquals("image", body.getValue("model").jsonPrimitive.content)
        assertEquals("车站等候室", body.getValue("prompt").jsonPrimitive.content)
        assertEquals("1024x1536", body.getValue("size").jsonPrimitive.content)
        assertFalse(body.containsKey("image"))
    }

    @Test fun absentUnreadableImageConfigurationAndTransportErrorsStaySafe() = runBlocking {
        val failingHttp = OkHttpClient.Builder().addInterceptor { throw IOException("fixture failure $secretKey") }.build()
        val client = DirectImageClient(failingHttp)
        val store = images()
        store.save(owner, LocalImageProtocol.OPENAI_IMAGES.wire, baseUrl, secretKey, "image")
        val brokenCodec = codecWithKey { throw IllegalStateException("fixture error $secretKey") }
        val wrongKey = codecWithKey { SecretKeySpec(ByteArray(32) { 12 }, "AES") }
        val unavailable = listOf(null to owner, store to "local:other", images(wrongKey) to owner, images(brokenCodec) to owner)
        for ((candidateStore, candidateOwner) in unavailable) {
            val error = assertForgeError(DirectRelayFailureCategory.INVALID_CONFIG) {
                forgeImageExecutor(candidateStore, client).generate(candidateOwner, "画像", "square")
            }
            assertEquals("尚未配置本机直连生图通道", error.message)
        }
        assertForgeError(DirectRelayFailureCategory.NETWORK_IO) {
            forgeImageExecutor(store, client).generate(owner, "画像", "square")
        }
        val textStore = credentials()
        val selection = "relay:${saveProfile(textStore)}:chat"
        assertForgeError(DirectRelayFailureCategory.INVALID_CONFIG) {
            forgeTextExecutor(credentials(brokenCodec), DirectRelayClient(failingHttp)).complete(owner, selection, "", "", 8192, null)
        }
        assertForgeError(DirectRelayFailureCategory.NETWORK_IO) {
            forgeTextExecutor(textStore, DirectRelayClient(failingHttp)).complete(owner, selection, "system", "user", 8192, null)
        }
        Unit
    }

    @Test fun cancellationWhileReadingEitherRelayCredentialPropagates() = runBlocking {
        val id = saveProfile(credentials())
        images().save(owner, LocalImageProtocol.OPENAI_IMAGES.wire, baseUrl, secretKey, "image")
        val cancelled = codecWithKey { throw CancellationException("工坊已关闭") }
        assertThrows(CancellationException::class.java) {
            runBlocking {
                forgeTextExecutor(credentials(cancelled), DirectRelayClient()).complete(owner, "relay:$id:chat", "", "", 8192, null)
            }
        }
        assertThrows(CancellationException::class.java) {
            runBlocking { forgeImageExecutor(images(cancelled), DirectImageClient()).generate(owner, "头像", "square") }
        }
        Unit
    }

    private fun codecWithKey(key: () -> SecretKey) = VaultAesGcmCodec(object : VaultSecretKeyProvider {
        override fun getOrCreateAesKey() = key()
        override fun deleteKey() = Unit
    })
}
