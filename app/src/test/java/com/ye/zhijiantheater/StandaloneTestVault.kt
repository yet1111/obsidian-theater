package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.model.ExportedRelayCredential
import com.ye.zhijiantheater.data.relay.DirectRelayClient
import com.ye.zhijiantheater.data.vault.*
import kotlinx.serialization.json.*
import com.ye.zhijiantheater.data.prologue.*
import java.io.InputStream
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.rules.TemporaryFolder
import java.lang.reflect.Proxy
import javax.crypto.spec.SecretKeySpec

internal suspend fun standaloneTestVault(folder: TemporaryFolder, dao: ChapterDao, remotePort: VaultSyncPort? = null,
    export: Boolean = true, owner: String = "gw", assetOpener: (String) -> InputStream? = { null },
    inspectPrompt: (JsonArray) -> Unit = {}, beforeReply: () -> Unit = {}) =
    standaloneDraftTestVault(folder, dao, remotePort, export, owner, assetOpener, MemoryCardDraftDao(dao, owner),
        inspectPrompt = inspectPrompt, beforeReply = beforeReply)

internal suspend fun standaloneDraftTestVault(folder: TemporaryFolder, dao: ChapterDao, remotePort: VaultSyncPort? = null,
    export: Boolean = true, owner: String = "gw", assetOpener: (String) -> InputStream? = { null },
    draftDao: MemoryCardDraftDao, response: (() -> ResponseBody)? = null,
    inspectPrompt: (JsonArray) -> Unit = {}, beforeReply: () -> Unit = {}): VaultRepository {
    val json = Json { ignoreUnknownKeys = true }
    val blob = VaultBlobStore(folder.newFolder())
    val codec = VaultAesGcmCodec(object : VaultSecretKeyProvider {
        override fun getOrCreateAesKey() = SecretKeySpec(ByteArray(32), "AES")
        override fun deleteKey() = Unit
    })
    val credentials = VaultRelayCredentialStore(folder.newFolder().resolve("keys"), codec, json)
    if (export) credentials.saveExportedCredentials(listOf(ExportedRelayCredential("fixture", "fixture", "openai",
        "https://relay.invalid", java.util.UUID.randomUUID().toString(), "story", listOf("story"), "off", enabled = true)), owner)
    val http = OkHttpClient.Builder().addInterceptor { chain ->
        beforeReply()
        val buffer = Buffer()
        requireNotNull(chain.request().body).writeTo(buffer)
        val messages = json.parseToJsonElement(buffer.readUtf8()).jsonObject.getValue("messages").jsonArray
        inspectPrompt(messages)
        val prompt = messages.last().jsonObject.getValue("content").jsonPrimitive.content
        val body = response?.invoke() ?: if (prompt.contains("SaveProposalEnvelope")) {
            val proposal = prompt.lineSequence().first { it.startsWith("{") }
            val reply = """{"choices":[{"message":{"content":${JsonPrimitive(proposal)}},"finish_reason":"stop"}]}"""
            reply.toResponseBody("application/json".toMediaType())
        } else {
            val frames = listOf("第一", "幕").joinToString("") {
                """data: {"choices":[{"delta":{"content":"$it"}}]}""" + "\n\n"
            }
            (frames + "data: [DONE]\n\n").toResponseBody("text/event-stream".toMediaType())
        }
        Response.Builder().request(chain.request()).code(200).protocol(Protocol.HTTP_1_1).message("ok").body(body).build()
    }.build()
    val remote = remotePort ?: Proxy.newProxyInstance(VaultSyncPort::class.java.classLoader, arrayOf(VaultSyncPort::class.java)) { _, method, _ ->
        error("Unexpected Mac call ${method.name}")
    } as VaultSyncPort
    val engine = StandaloneVaultEngine(RoomStandaloneVaultStore(dao, json), credentials, DirectRelayClient(http), json, { owner }, draftDao)
    return VaultRepository(dao, blob, credentials, VaultSyncEngine(remote, RoomVaultStore(dao), blob, credentials, json),
        json, { owner }, engine, prologueSeeder = LocalPrologueSeeder(dao, blob, json, assetOpener),
        prologueEngine = ProloguePlaybackEngine(dao, json, { owner }))
}
