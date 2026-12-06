package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.cardimport.CardImageSanitizer
import com.ye.zhijiantheater.data.local.VaultAssetEntity
import com.ye.zhijiantheater.data.local.VaultGalleryDao
import com.ye.zhijiantheater.data.local.VaultMessageEntity
import com.ye.zhijiantheater.data.local.VaultNovelEntity
import com.ye.zhijiantheater.data.local.VaultSessionEntity
import com.ye.zhijiantheater.data.model.SceneItem
import com.ye.zhijiantheater.data.model.StoryMoment
import com.ye.zhijiantheater.data.model.TheaterMessage
import com.ye.zhijiantheater.data.relay.DirectImageRequest
import com.ye.zhijiantheater.data.relay.DirectImageResult
import com.ye.zhijiantheater.data.relay.SceneMetaCodec
import com.ye.zhijiantheater.data.relay.ScenePromptLogic
import com.ye.zhijiantheater.data.vault.LocalSceneGenerateParams
import com.ye.zhijiantheater.data.vault.LocalSceneGenerator
import com.ye.zhijiantheater.data.vault.VaultAesGcmCodec
import com.ye.zhijiantheater.data.vault.VaultBlobMutationLock
import com.ye.zhijiantheater.data.vault.VaultBlobStore
import com.ye.zhijiantheater.data.vault.VaultImageRelayStore
import com.ye.zhijiantheater.data.vault.VaultReadModelMapper
import com.ye.zhijiantheater.data.vault.VaultSecretKeyProvider
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import javax.crypto.KeyGenerator
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalImageEngineTest {
    @get:Rule val temp = TemporaryFolder()
    private val json = Json { ignoreUnknownKeys = true }
    private fun testCodec(): VaultAesGcmCodec {
        val aes = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        return VaultAesGcmCodec(object : VaultSecretKeyProvider {
            override fun getOrCreateAesKey() = aes
            override fun deleteKey() = Unit
        })
    }

    @Test fun encryptedImageRelayStoreIsolatesOwnersGuardsOriginAndRecoversCorruption() = runBlocking {
        val file = temp.root.resolve("image_relay.enc.json")
        val store = VaultImageRelayStore(file, testCodec(), json, requireHttps = { true })

        assertFalse(store.getPublicStatus("local:a").configured)
        val httpAttempt = runCatching {
            store.save("local:a", "openai_images", "http://insecure.example.com", "dummy-token-1234567890", "gpt-image-2")
        }
        assertTrue(httpAttempt.isFailure)

        val saved = store.save(
            "local:a",
            "gemini_native",
            "https://generativelanguage.googleapis.com",
            "AIza1234567890abcdef",
            "gemini-2.5-flash-image",
        )
        assertTrue(saved.configured)
        assertEquals("gemini_native", saved.protocol)
        assertEquals("AIza…cdef", saved.keyMask)
        assertFalse(file.readText().contains("AIza1234567890abcdef"))
        assertFalse(store.getPublicStatus("local:b").configured)

        // Same-origin update with blank key keeps original key
        val updated = store.save(
            "local:a",
            "gemini_native",
            "https://generativelanguage.googleapis.com/v1beta",
            "",
            "gemini-3-pro-image-preview",
        )
        assertEquals("gemini-3-pro-image-preview", updated.model)
        assertEquals("AIza1234567890abcdef", store.resolve("local:a")?.apiKey)

        // Different origin with blank key MUST fail
        val diffOrigin = runCatching {
            store.save("local:a", "openai_images", "https://evil.example.com/v1", "", "gpt-image-2")
        }
        assertTrue(diffOrigin.isFailure)

        // Corrupted store must NOT crash status read, and allows self-recovery via save(newKey) or clear()
        file.writeText("{not valid json")
        assertFalse(store.getPublicStatus("local:a").configured)
        assertTrue(
            runCatching {
                store.save("local:a", "openai_images", "https://api.example.com/v1", "", "gpt-image-2")
            }.isFailure,
        )
        val recovered = store.save(
            "local:a",
            "openai_images",
            "https://api.example.com/v1",
            "dummy-recovered-12345678",
            "gpt-image-2",
        )
        assertTrue(recovered.configured)
        assertEquals("dummy-recovered-12345678", store.resolve("local:a")?.apiKey)

        file.writeText("{corrupted again")
        val cleared = store.clear("local:a")
        assertFalse(cleared.configured)
        assertFalse(file.exists())
    }

    @Test fun localSceneGeneratorSingleFlightCrossChapterRegenTruncatedRejectAndLruCap() = runBlocking {
        val blobsDir = temp.newFolder("blobs")
        val stagingDir = temp.newFolder("staging")
        val blobs = VaultBlobStore(blobsDir)
        val relayStore = VaultImageRelayStore(
            temp.root.resolve("img_relays.enc.json"),
            testCodec(),
            json,
            requireHttps = { true },
        )
        relayStore.save("local:default", "openai_images", "https://api.example.com/v1", "dummy-token-1234567890", "gpt-image-2")

        val heroineBytes = buildMinimalValidPng(seed = 11)
        val playerBytes = buildMinimalValidPng(seed = 22)
        val heroineSha = sha256(heroineBytes)
        val playerSha = sha256(playerBytes)
        blobs.writeVerifiedBlob(heroineSha, ByteArrayInputStream(heroineBytes), 1024 * 1024)
        blobs.writeVerifiedBlob(playerSha, ByteArrayInputStream(playerBytes), 1024 * 1024)

        val dao = InMemorySceneGalleryDao(
            owner = "local:default",
            novel = VaultNovelEntity(
                bookId = "book_1",
                legacyProjectId = "book_1",
                title = "晚风来信",
                heroineName = "林晚",
                playerName = "陈屿",
                heroineAvatarAssetKey = "avatar:heroine",
                playerAvatarAssetKey = "avatar:player",
            ),
            sessions = listOf(
                VaultSessionEntity("book_1", "s_1", source = "local", updatedAtMs = 1000L, headMsgId = "m_2"),
                VaultSessionEntity("book_1", "s_2", source = "local", updatedAtMs = 2000L, headMsgId = "m_3"),
            ),
            messages = listOf(
                VaultMessageEntity("book_1", "s_1", "m_1", 0, "", "user", "雨停了吗？"),
                VaultMessageEntity("book_1", "s_1", "m_2", 1, "m_1", "assistant", "她推开窗，湿润的晚风吹过发梢。"),
                VaultMessageEntity("book_1", "s_2", "m_3", 0, "", "assistant", "第二天清晨阳光落满桌面。"),
            ),
        )
        dao.upsertAsset(VaultAssetEntity("book_1", "avatar:heroine", "avatar", "h.png", sha256 = heroineSha, localReady = true))
        dao.upsertAsset(VaultAssetEntity("book_1", "avatar:player", "avatar", "p.png", sha256 = playerSha, localReady = true))

        val copySanitizer = CardImageSanitizer { src, dst, _, _ -> src.copyTo(dst, overwrite = true) }
        val gate = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        val captured = mutableListOf<DirectImageRequest>()
        var returnTruncated = false
        var tick = 1_700_000_000_000L
        var tagSeq = 0
        val generator = LocalSceneGenerator(
            dao = dao,
            blobs = blobs,
            relayStore = relayStore,
            mutationLock = VaultBlobMutationLock(),
            json = json,
            refStagingDir = stagingDir,
            invalidateIndex = {},
            caller = { req ->
                captured += req
                if (!started.isCompleted) started.complete(Unit)
                gate.await()
                val outBytes = if (returnTruncated) truncatedPng else buildMinimalValidPng(seed = tagSeq + 50)
                DirectImageResult(outBytes, "image/png", ".png")
            },
            sanitizer = copySanitizer,
            clock = { tick += 1000L; tick },
            randomTag = { String.format("%06x", ++tagSeq) },
        )

        // Single-flight guard prevents concurrent double billing
        val firstJob = async {
            generator.generate(
                LocalSceneGenerateParams(
                    projectId = "book_1",
                    ownerKey = "local:default",
                    sessionId = "s_1",
                    framing = "duo",
                    style = "film",
                    aspect = "portrait",
                ),
            )
        }
        started.await()
        val busyRes = generator.generate(LocalSceneGenerateParams("book_1", "local:default", sessionId = "s_1"))
        assertFalse(busyRes.ok)
        assertTrue(busyRes.error.orEmpty().contains("正在绘制"))
        gate.complete(Unit)

        val firstRes = firstJob.await()
        assertTrue(firstRes.ok)
        val firstScene = requireNotNull(firstRes.scene)
        assertEquals("m_2", firstScene.msgId)
        assertEquals("film", firstScene.style)
        assertEquals("duo", firstScene.framing)
        assertEquals("portrait", firstScene.aspect)
        assertEquals(listOf("heroine", "player"), captured.first().refs.map { it.role })

        // Cross-chapter regenerate: even while viewing s_2, regenerating s_1's scene succeeds using recorded sourceSessionId
        val crossRegen = generator.generate(
            LocalSceneGenerateParams(
                projectId = "book_1",
                ownerKey = "local:default",
                sessionId = "s_2",
                regenerateOfSceneId = firstScene.id,
                framing = "heroine",
            ),
        )
        assertTrue(crossRegen.ok)
        assertEquals("m_2", crossRegen.scene?.msgId)
        assertEquals(listOf("heroine"), captured.last().refs.map { it.role })

        // Invalid explicit sessionId & missing msgId / sceneId fail fast WITHOUT calling upstream
        val beforeCalls = captured.size
        assertFalse(
            generator.generate(LocalSceneGenerateParams("book_1", "local:default", sessionId = "deleted_s")).ok,
        )
        assertFalse(
            generator.generate(LocalSceneGenerateParams("book_1", "local:default", sessionId = "s_1", msgId = "missing")).ok,
        )
        assertFalse(
            generator.generate(LocalSceneGenerateParams("book_1", "local:default", sessionId = "s_1", regenerateOfSceneId = "sc_bad")).ok,
        )
        assertEquals(beforeCalls, captured.size)

        // Truncated PNG returned by upstream is rejected BEFORE persistence or eviction
        returnTruncated = true
        val badImgRes = generator.generate(LocalSceneGenerateParams("book_1", "local:default", sessionId = "s_1", framing = "scenery"))
        assertFalse(badImgRes.ok)
        assertEquals(2, dao.listAssets("book_1").count { it.kind == "scene" })
        returnTruncated = false

        val sceneryRes = generator.generate(LocalSceneGenerateParams("book_1", "local:default", sessionId = "s_1", framing = "scenery"))
        assertTrue(sceneryRes.ok)
        assertTrue(captured.last().refs.isEmpty())

        val theater = VaultReadModelMapper.toOfflineTheater(
            novel = dao.novel,
            loreEntries = emptyList(),
            sessions = dao.sessions,
            requestedSessionId = "s_1",
            requestedSource = "local",
            messagesLoader = { sid -> dao.messages.filter { it.sessionId == sid } },
            assets = dao.listAssets("book_1"),
            json = json,
            limit = 50,
            standaloneMode = true,
        )
        assertEquals(3, theater.scenes.size)
        assertEquals(sceneryRes.scene?.id, theater.scenes.first().id)

        // Pin oldest scene as cover backdrop, then exceed 60-scene cap -> evictedSceneIds returned & pinned survives
        val pinnedKey = "scene:${firstScene.id}"
        dao.novel = dao.novel.copy(coverBgAssetKey = pinnedKey)
        var lastEvicted: List<String> = emptyList()
        repeat(59) {
            val res = generator.generate(LocalSceneGenerateParams("book_1", "local:default", sessionId = "s_1", framing = "scenery"))
            assertTrue(res.ok)
            if (res.evictedSceneIds.isNotEmpty()) lastEvicted = res.evictedSceneIds
        }
        val finalScenes = dao.listAssets("book_1").filter { it.kind == "scene" }
        assertEquals(60, finalScenes.size)
        assertNotNull(finalScenes.find { it.assetKey == pinnedKey })
        assertNull(finalScenes.find { it.sceneId == crossRegen.scene?.id })
        assertTrue(lastEvicted.isNotEmpty())
    }

    @Test fun promptTargetResolutionAndMetaCodecRoundtrip() {
        val meta = SceneMetaCodec.decode(SceneMetaCodec.encode("anime", "solo", "portrait", 123456L, "sess_9"))
        assertEquals("illustration", meta.style)
        assertEquals("heroine", meta.framing)
        assertEquals("portrait", meta.aspect)
        assertEquals(123456L, meta.createdAt)
        assertEquals("sess_9", meta.sessionId)

        val msgs = listOf(
            TheaterMessage(id = "u1", role = "user", text = "晚安"),
            TheaterMessage(id = "a1", role = "assistant", text = "灯光落下来。"),
            TheaterMessage(id = "o1", role = "assistant", text = "((存档))", isOoc = true),
        )
        val picked = ScenePromptLogic.resolveTargetMessage(msgs, emptyList(), StoryMoment(stopPoint = "走廊"), "", "")
        assertEquals("a1", picked.effectiveMsgId)
        assertEquals("灯光落下来。", picked.targetText)
        assertEquals("晚安", picked.prevText)

        val regen = ScenePromptLogic.resolveTargetMessage(
            msgs,
            listOf(SceneItem(id = "sc_1", msgId = "a1")),
            null,
            "",
            "sc_1",
        )
        assertEquals("a1", regen.effectiveMsgId)
        assertNull(regen.error)
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }


}

internal class InMemorySceneGalleryDao(
    private val owner: String,
    var novel: VaultNovelEntity,
    val sessions: List<VaultSessionEntity>,
    val messages: List<VaultMessageEntity>,
) : VaultGalleryDao {
    private val assets = linkedMapOf<String, VaultAssetEntity>()

    override suspend fun findOwnedNovel(projectId: String, owner: String): VaultNovelEntity? =
        if (owner == this.owner && (novel.bookId == projectId || novel.legacyProjectId == projectId)) novel else null

    override suspend fun listAssets(bookId: String): List<VaultAssetEntity> =
        assets.values.filter { it.bookId == bookId }.sortedBy { it.assetKey }

    override suspend fun findAssetByFileParam(bookId: String, fileParam: String): VaultAssetEntity? =
        assets.values.firstOrNull { it.bookId == bookId && it.fileParam == fileParam }

    override suspend fun findAssetBySceneId(bookId: String, sceneId: String): VaultAssetEntity? =
        assets.values.firstOrNull { it.bookId == bookId && it.sceneId == sceneId }

    override suspend fun upsertAsset(asset: VaultAssetEntity) {
        assets["${asset.bookId}::${asset.assetKey}"] = asset
    }

    override suspend fun updateAssetLabel(bookId: String, assetKey: String, label: String, caption: String): Int {
        val k = "$bookId::$assetKey"
        val cur = assets[k] ?: return 0
        assets[k] = cur.copy(label = label, caption = caption)
        return 1
    }

    override suspend fun deleteAssets(bookId: String, assetKeys: List<String>): Int {
        var n = 0
        assetKeys.forEach { if (assets.remove("$bookId::$it") != null) n++ }
        return n
    }

    override suspend fun updateNovelMedia(
        bookId: String,
        coverBgAssetKey: String,
        bgEnabled: Boolean,
        heroineAvatarAssetKey: String,
        playerAvatarAssetKey: String,
        prefsJson: String,
        updatedAtMs: Long,
    ) {
        if (novel.bookId == bookId) {
            novel = novel.copy(
                coverBgAssetKey = coverBgAssetKey,
                bgEnabled = bgEnabled,
                heroineAvatarAssetKey = heroineAvatarAssetKey,
                playerAvatarAssetKey = playerAvatarAssetKey,
                prefsJson = prefsJson,
                lastUpdatedMs = updatedAtMs,
            )
        }
    }

    override suspend fun referencedHashes(): List<String> = assets.values.map { it.sha256 }.distinct()

    override suspend fun listSessions(bookId: String): List<VaultSessionEntity> =
        sessions.filter { it.bookId == bookId }

    override suspend fun listMessages(bookId: String, sessionId: String): List<VaultMessageEntity> =
        messages.filter { it.bookId == bookId && it.sessionId == sessionId }
}
