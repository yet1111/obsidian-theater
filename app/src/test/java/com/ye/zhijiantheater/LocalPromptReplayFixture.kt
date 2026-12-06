package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.relay.DirectRelayClient
import com.ye.zhijiantheater.data.vault.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.spec.SecretKeySpec

internal abstract class LocalPromptReplayFixture {
    @get:Rule val temp = TemporaryFolder()
    protected val json = Json { ignoreUnknownKeys = true }
    protected val secretKey = UUID.randomUUID().toString()

    protected fun testCodec() = VaultAesGcmCodec(object : VaultSecretKeyProvider {
        override fun getOrCreateAesKey() = SecretKeySpec(ByteArray(32) { 7 }, "AES")
        override fun deleteKey() = Unit
    })

    protected fun sseBody(vararg chunks: String): ResponseBody {
        val wire = chunks.joinToString("") {
            """data: {"choices":[{"delta":{"content":${JsonPrimitive(it)}}}]}""" + "\n\n"
        } + "data: [DONE]\n\n"
        return wire.toResponseBody("text/event-stream".toMediaType())
    }

    protected fun httpClient(bodyProvider: (Int, JsonObject) -> ResponseBody): Pair<OkHttpClient, MutableList<JsonObject>> {
        val captured = mutableListOf<JsonObject>()
        val counter = AtomicInteger(0)
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val buf = Buffer()
            requireNotNull(chain.request().body).writeTo(buf)
            val payload = json.parseToJsonElement(buf.readUtf8()).jsonObject
            captured += payload
            val body = bodyProvider(counter.incrementAndGet(), payload)
            Response.Builder().request(chain.request()).code(200).protocol(Protocol.HTTP_1_1)
                .message("ok").body(body).build()
        }.build()
        return http to captured
    }

    protected suspend fun createEngine(
        dao: ChapterDao,
        replayDao: MemoryPromptReplayDao,
        http: OkHttpClient,
        systemPromptMode: String = "system",
        draftDao: MemoryCardDraftDao = MemoryCardDraftDao(dao, "local:test"),
        txRunner: VaultTransactionRunner = VaultTransactionRunner.DIRECT,
        telemetry: PromptCacheTelemetry = PromptCacheTelemetry(),
    ): Triple<StandaloneVaultEngine, VaultRelayCredentialStore, MemoryCardDraftDao> {
        val creds = VaultRelayCredentialStore(temp.newFolder().resolve("relays.enc.json"), testCodec(), json)
        creds.upsertLocalProfile(
            "local:test", null, "测试中转", "openai", "https://relay.example.com/v1",
            secretKey, "gemini-4-hydrogen-high", listOf("gemini-4-hydrogen-high"),
            "auto", null, null, true, systemPromptMode,
        )
        val seq = AtomicInteger(0)
        val engine = StandaloneVaultEngine(
            RoomStandaloneVaultStore(dao, json),
            creds,
            DirectRelayClient(http, json),
            json,
            currentGateway = { "local:test" },
            drafts = draftDao,
            clock = { 1_000L },
            idGenerator = { "id${seq.incrementAndGet()}" },
            promptReplay = replayDao,
            txRunner = txRunner,
            cacheTelemetry = telemetry,
        )
        return Triple(engine, creds, draftDao)
    }

    protected suspend fun seedBook(dao: ChapterDao, rev: String = "rev1", record: String = "初始停点", stage: Int = 1) {
        val files = mapOf(
            "record.md" to record,
            "state.json" to """{"state_version":$stage,"story_date":"第${stage}日","stage":$stage,"stage_label":"阶段$stage"}""",
        )
        dao.book = VaultNovelEntity(
            bookId = "book1", legacyProjectId = "p1", archetype = "modern_duo",
            name = "青屿", title = "青屿", heroineName = "林清晏", playerName = "我",
            stage = stage, stageLabel = "阶段$stage", version = stage,
            stopPoint = record, archiveRev = rev,
            geminiMd = "固定人设头部\n@[剧情记录](record.md)\n固定人设尾部",
        )
        dao.putVaultState(LocalStateEntity("vault.owner.book1", "local:test", 1L))
        dao.putArchiveSnapshotAsHead(VaultArchiveSnapshotEntity("book1", rev, true, stage, json.encodeToString(files)))
        dao.upsertLoreEntries(
            listOf(
                VaultLoreEntryEntity(
                    bookId = "book1", entryId = "lore_rain", title = "雨夜档案室",
                    keywordsJson = """["雨夜"]""", content = "档案室的窗扣坏了，雨夜总漏风。",
                    minStage = 1, maxStage = 5,
                ),
                VaultLoreEntryEntity(
                    bookId = "book1", entryId = "lore_lamp", title = "台灯",
                    keywordsJson = """["台灯"]""", content = "黄铜台灯的灯罩有一道旧裂纹。",
                    minStage = 1, maxStage = 5,
                ),
            ),
        )
    }

    protected fun interruptedBody() =
        ("""data: {"choices":[{"delta":{"content":"半截正文"}}]}""" + "\n\n").toResponseBody("text/event-stream".toMediaType())

    protected suspend fun relayModel(creds: VaultRelayCredentialStore): String {
        val profile = creds.listMaskedProfiles("local:test").single()
        return "relay:${profile.id}:${profile.defaultModel}"
    }
}
