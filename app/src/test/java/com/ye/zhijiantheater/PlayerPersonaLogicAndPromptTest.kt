package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.cardforge.*
import com.ye.zhijiantheater.data.cardimport.CardImageRole
import com.ye.zhijiantheater.data.cardimport.CardImageSanitizer
import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.persona.*
import com.ye.zhijiantheater.data.vault.*
import com.ye.zhijiantheater.data.relay.DirectImageRequest
import com.ye.zhijiantheater.data.relay.DirectImageResult
import com.ye.zhijiantheater.ui.ReaderState
import com.ye.zhijiantheater.ui.SheetStackLogic
import com.ye.zhijiantheater.ui.SheetState
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PlayerPersonaLogicAndPromptTest {
    @get:Rule val temp = TemporaryFolder()
    private val baked = "<!-- zj:player-identity:start -->旧面具<!-- zj:player-identity:end -->"
    private val book = VaultNovelEntity("book", playerName = "书内称呼", geminiMd = " 世界观\n$baked  ")
    private val asset = VaultAssetEntity("book", "player", fileParam = "book.jpg", downloadPath = "/book", sha256 = "b".repeat(64))
    private val mask = VaultPlayerPersonaEntity("面具+ /?", "owner", "星", "电台", "TA", "倾听", "", "深夜电台", true, 1, 2)
    private fun bound(mode: BookPersonaBindingMode) = VaultBookPersonaBindingEntity("book", "owner", mode.wire, mask.personaId, 1)

    @Test fun resolvesNativeSpecificMissingTargetAndDefaultWithPortraitFallback() {
        val logic = PlayerPersonaPromptLogic
        val native = logic.resolve(book, asset, bound(BookPersonaBindingMode.BOOK_NATIVE), mask, mask)
        assertEquals(EffectivePersonaSource.BOOK_NATIVE, native.source)
        assertEquals(book.playerName, native.playerName)
        assertEquals(book.geminiMd, logic.applyToGeminiMd(book.geminiMd.orEmpty(), native))
        val default = logic.resolve(book, asset, null, null, mask)
        assertEquals(EffectivePersonaSource.GLOBAL_DEFAULT, default.source)
        assertEquals(asset.fileParam, default.avatarFileParam)
        val missing = logic.resolve(book, asset, bound(BookPersonaBindingMode.SPECIFIC), null, mask.copy(personaId = "fallback"))
        assertEquals(EffectivePersonaSource.GLOBAL_DEFAULT, missing.source)
        assertEquals(EffectivePersonaSource.BOOK_NATIVE, logic.resolve(book, asset, null, null, null).source)
        val specific = logic.resolve(book, asset, bound(BookPersonaBindingMode.SPECIFIC), mask.copy(avatarSha256 = asset.sha256), null)
        assertEquals(EffectivePersonaSource.BOOK_SPECIFIC, specific.source)
        assertEquals("", specific.avatarFileParam)
        assertEquals(mask.personaId to asset.sha256, PlayerPersonaImagePaths.parseQuery(specific.avatarUrl))
    }

    @Test fun bakedSectionsAreReplacedDeterministicallyAndOptionalPronounsStayBlank() {
        val effective = PlayerPersonaPromptLogic.resolve(book, asset, null, null, mask.copy(pronouns = "", personaText = ""))
        val prefix = PlayerPersonaPromptLogic.applyToGeminiMd("正文\n$baked\n$baked", effective)
        assertFalse(prefix.contains("旧面具"))
        assertFalse(prefix.contains("玩家人称："))
        assertTrue(prefix.contains("客观留白"))
        assertTrue(prefix.contains("禁止替玩家说话"))
        assertEquals(prefix, PlayerPersonaPromptLogic.applyToGeminiMd(prefix, effective))
    }

    @Test fun frozenPrefixReusedUntilIdentityChangesAndNativePreservesLegacyHash() {
        fun turn(row: VaultPlayerPersonaEntity?, previous: VaultPromptSessionEntity?) = LocalPromptCacheLogic.resolveFreshTurn(
            book, emptyMap(), "rev", emptyList(), "user", "继续", "", emptyList(), emptyMap(), emptyList(),
            "system", previous, emptyList(), Json, PlayerPersonaPromptLogic.resolve(book, asset, null, null, row),
        )
        val first = turn(mask, null)
        val snapshot = first.toPromptSession("owner", "book", "session", 1)
        val stable = turn(mask.copy(updatedAtMs = 10), snapshot)
        assertEquals(first.promptVersion, stable.promptVersion)
        assertEquals(first.systemPrompt, stable.systemPrompt)
        for (edited in listOf(mask.copy(displayName = "新称呼"), mask.copy(personaId = "同名面具"), mask.copy(avatarPrompt = "另一幅画"))) {
            val changed = turn(edited, snapshot)
            assertEquals(first.promptVersion + 1, changed.promptVersion)
            assertNotEquals(first.systemPrompt, changed.systemPrompt)
        }
        val legacy = turn(null, null)
        assertEquals(LocalPromptCacheLogic.sha256Hex(book.geminiMd.orEmpty().trim()), legacy.staticGeminiSha256)
        assertEquals(legacy.promptVersion, turn(null, legacy.toPromptSession("owner", "book", "session", 2)).promptVersion)
    }

    @Test fun avatarPathsRejectAmbiguousFieldsForeignOwnersAndStaleHashes() = runBlocking {
        val row = mask.copy(avatarSha256 = asset.sha256)
        val path = PlayerPersonaImagePaths.path(row.personaId, row.avatarSha256)
        val request = requireNotNull(PlayerPersonaImagePaths.parseQuery("https://example.invalid$path"))
        assertEquals(row.personaId to row.avatarSha256, request)
        for (invalid in listOf("$path&id=other", "$path&sha=x", path.replace(asset.sha256, "B".repeat(64)),
            path.replace(asset.sha256, "1234"), path.replace("/persona_avatar", "/image"),
            "/__app_api/persona_avatar?id=&sha=${row.avatarSha256}")) {
            assertNull(PlayerPersonaImagePaths.parseQuery(invalid))
        }
        assertNull(PlayerPersonaImagePaths.authorizedHash("other", request) { _, _ -> row })
        assertNull(PlayerPersonaImagePaths.authorizedHash(row.ownerKey, request.copy(second = "a".repeat(64))) { _, _ -> row })
        assertEquals(row.avatarSha256, PlayerPersonaImagePaths.authorizedHash(row.ownerKey, request) { _, _ -> row })
    }

    @Test fun generationParsesFencedJsonAndRejectsMalformedOrOversizeFields() {
        val parsed = PlayerPersonaPromptLogic.parsePersona("模型回复\n```json\n{\"displayName\":\"南枝\",\"pronouns\":\"佢\"}\n```")
        assertEquals("佢", parsed.pronouns)
        val fields = PersonaForgeResult("名".repeat(42), "简".repeat(60), "称".repeat(16), "设".repeat(1024), "图".repeat(400))
        fields.validated()
        for (bad in listOf(fields.copy(displayName = fields.displayName + "名"), fields.copy(tagline = fields.tagline + "X"),
            fields.copy(pronouns = fields.pronouns + "X"), fields.copy(personaText = fields.personaText + "X"),
            fields.copy(avatarPrompt = fields.avatarPrompt + "X"))) {
            assertThrows(IllegalArgumentException::class.java) { bad.validated() }
        }
        for (raw in listOf("没有 JSON", "{\"displayName\":false}", "{\"displayName\":\"  \"}")) {
            assertThrows(IllegalArgumentException::class.java) { PlayerPersonaPromptLogic.parsePersona(raw) }
        }
    }

    @Test fun librarySheetBackStackAndForgeDraftDetachPreserveUserChoice() {
        val library = SheetState.PlayerPersonas("book")
        for (entry in listOf(SheetState.BookMenu, SheetState.BookDossier(), SheetState.CardForge)) {
            val open = SheetStackLogic.open(ReaderState(sheet = entry), library)
            assertEquals(entry, SheetStackLogic.back(open).sheet)
            for (nested in listOf(SheetState.ByokWizard, SheetState.Models())) {
                assertEquals(library, SheetStackLogic.back(SheetStackLogic.open(open, nested)).sheet)
            }
        }
        val brief = ForgeBrief(playerName = "星", boundPersonaId = mask.personaId)
        assertNull(brief.copy(playerPersona = "换人设").detachIfEdited(brief).boundPersonaId)
        assertEquals(mask.personaId, brief.copy(premise = "新故事").detachIfEdited(brief).boundPersonaId)
    }

    @Test fun duoUsesGlobalPortraitThenFallsBackToBookImageWhenBlobMissing() = runBlocking {
        val owner = "local:test"
        val blobs = VaultBlobStore(temp.newFolder())
        val codec = VaultAesGcmCodec(object : VaultSecretKeyProvider {
            override fun getOrCreateAesKey() = SecretKeySpec(ByteArray(32) { 3 }, "AES")
            override fun deleteKey() = Unit
        })
        val relays = VaultImageRelayStore(temp.root.resolve("relay"), codec, Json) { true }
        relays.save(owner, "openai_images", "https://example.invalid/v1", "test-credential", "image-test")
        val native = buildMinimalValidPng(1)
        val global = buildMinimalValidPng(2)
        val bookHash = blobs.writeBlob(native.inputStream()).first
        val maskHash = blobs.writeBlob(global.inputStream()).first
        val novel = book.copy(playerAvatarAssetKey = asset.assetKey)
        val dao = InMemorySceneGalleryDao(owner, novel, emptyList(), emptyList())
        dao.upsertAsset(asset.copy(sha256 = bookHash))
        val requests = mutableListOf<DirectImageRequest>()
        var portrait = maskHash
        val generator = LocalSceneGenerator(dao, blobs, relays, VaultBlobMutationLock(), Json, temp.newFolder(), {},
            caller = { req ->
                requests += req
                DirectImageResult(buildMinimalValidPng(3), "image/png", ".png")
            },
            sanitizer = CardImageSanitizer { src, dst, _, _ -> src.copyTo(dst, overwrite = true) },
            effectiveIdentityResolver = { actor, target ->
                assertEquals(owner, actor)
                PlayerPersonaPromptLogic.resolve(target, asset, null, null, mask.copy(avatarSha256 = portrait))
            },
        )
        suspend fun render(expected: ByteArray) {
            val result = generator.generate(LocalSceneGenerateParams(novel.bookId, owner, framing = "duo", customNote = "两个人站在窗边"))
            assertTrue(result.error, result.ok)
            val request = requests.last()
            assertTrue(request.promptWithRefs.contains(mask.displayName))
            assertArrayEquals(expected, request.refs.single { it.role == "player" }.bytes)
        }
        render(global)
        portrait = "e".repeat(64)
        render(native)
    }

    @Test fun interviewKeepsAllThreeQuestionsAndRejectsMissingChoices() {
        val row = """{"question":"喜欢哪种节奏？","options":[{"label":"慢"}]}"""
        val raw = """{"reply":"聊聊你的偏好","questions":[$row,$row,$row]}"""
        val questions = PlayerPersonaPromptLogic.parseInterview(raw).questions
        assertEquals(3, questions.size)
        assertEquals(3, questions.map { it.id }.distinct().size)
        assertTrue(questions.all { it.allowCustom })
        assertThrows(IllegalArgumentException::class.java) {
            PlayerPersonaPromptLogic.parseInterview("""{"questions":[{"question":"?"}]}""")
        }
        val ready = PlayerPersonaPromptLogic.parseInterview("""{"reply":"设定已经丰满","readyToForge":true,"questions":[]}""")
        assertTrue(ready.readyToForge)
        assertTrue(ready.questions.isEmpty())
        assertEquals("设定已经丰满", ready.reply)
    }

    @Test fun relayBudgetsSquareArtAndStagedPortraitSurviveInterveningGc() = runBlocking {
        val blobs = VaultBlobStore(temp.newFolder())
        val art = byteArrayOf(1, 3, 5)
        val engine = PlayerPersonaEngine(
            ForgeTextExecutor { _, _, _, body, tokens, effort ->
                assertTrue(body.contains("电台"))
                assertEquals(2560, tokens)
                assertEquals("low", effort)
                """{"displayName":"夜航","pronouns":"TA"}"""
            },
            ForgeChatExecutor { _, _, _, turns, tokens, effort ->
                assertEquals("听众", turns.last().content)
                assertEquals(1536, tokens)
                assertEquals("low", effort)
                """{"reply":"选一种","questions":[{"question":"节目风格？","options":[{"label":"轻快"}]}]}"""
            },
            ForgeImageExecutor { _, _, aspect -> assertEquals("square", aspect); art },
            blobs, VaultBlobMutationLock(), temp.newFolder(),
            CardImageSanitizer { source, output, role, _ ->
                assertEquals(CardImageRole.AVATAR, role)
                source.copyTo(output, overwrite = true)
            },
        )
        assertEquals("夜航", engine.generatePersona("o", "m", "电台", emptyList()).displayName)
        assertEquals("轻快", engine.runInterviewTurn("o", "m", "电台", emptyList(), "听众").questions.single().options.single().label)
        lateinit var staged: PersonaAvatarDraft
        val hash = engine.generateAvatar("o", "电台头像") { staged = it }
        staged.use {
            assertEquals(0, blobs.pruneUnreferenced(setOf(hash)))
            assertEquals(1, blobs.pruneUnreferenced(emptySet()))
            assertThrows(IllegalArgumentException::class.java) { it.publish("other", hash, blobs) }
            it.publish("o", hash, blobs)
            assertArrayEquals(art, blobs.resolveBlobFile(hash)?.readBytes())
        }
    }
}
