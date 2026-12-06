package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.cardforge.*
import com.ye.zhijiantheater.data.cardimport.*
import com.ye.zhijiantheater.data.relay.DirectRelayFailureCategory
import com.ye.zhijiantheater.data.vault.VaultBlobMutationLock
import com.ye.zhijiantheater.data.vault.VaultBlobStore
import com.ye.zhijiantheater.data.workspace.Workspace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest

class CardForgeBackendTest {
    @get:Rule val folder = TemporaryFolder()
    private val owner = Workspace.Local("forge")
    private val model = "relay:test:writer"
    private val brief = ForgeBrief(premise = "搬迁那天，她还欠读者一本书。")
    private val outlineJson = """{"book_title":"路口的书箱","heroine_name":"江棠"}"""
    private val cardJson = """
        {"book_title":"路口的书箱","heroine_name":"江棠","gemini_md":"靠近江棠的视角",
         "first_greeting":"她把书推过来。","alternate_greetings":["先看借书单？"]}
    """.trimIndent()
    private val draft get() = CardForgeParserLogic.parseCardDraft(cardJson, brief)
    private val root get() = folder.root.resolve("card-forge")

    private fun engine(
        text: ForgeTextExecutor = ForgeTextExecutor { _, _, _, _, _, _ -> error("意外调用文本通道") },
        image: ForgeImageExecutor = ForgeImageExecutor { _, _, _ -> error("意外调用生图通道") },
        commit: ForgeCardCommitter = ForgeCardCommitter { _, _, _ -> error("意外提交") },
        sanitizer: CardImageSanitizer = CardImageSanitizer { source, target, role, limits ->
            val edge = if (role == CardImageRole.COVER) limits.coverEdge else limits.avatarEdge
            target.writeText("$edge-" + source.readText())
        },
        limits: CardImportLimits = CardImportLimits(),
        onCommitted: () -> Unit = {},
    ) = CardForgeEngine(root, text, image, commit, onCommitted, sanitizer, limits)

    private fun sha256(file: File): String = MessageDigest.getInstance("SHA-256").digest(file.readBytes())
        .joinToString("") { "%02x".format(it) }

    @Test fun outlineAndCardForwardOwnerModelPromptsAndGenerationBudgets() = runBlocking {
        val budgets = mutableListOf<Pair<Int, String?>>()
        val forge = engine(text = ForgeTextExecutor { key, selection, system, user, budget, effort ->
            assertEquals(owner.ownerKey, key)
            assertEquals(model, selection)
            assertTrue(system.contains("JSON"))
            assertTrue(user.contains(brief.premise))
            budgets += budget to effort
            if (budgets.size == 1) outlineJson else {
                assertTrue(user.contains("路口的书箱"))
                assertTrue(user.contains("把雨换成晴天"))
                cardJson
            }
        })
        val outline = forge.generateOutline(owner.ownerKey, model, brief)
        val card = forge.generateCard(owner.ownerKey, model, brief, outline, revisionNote = "把雨换成晴天")
        assertEquals(outline.bookTitle, card.bookTitle)
        assertEquals("靠近江棠的视角", card.geminiMd)
        assertEquals(listOf(2048 to "low", 8192 to null), budgets)
    }

    @Test fun emptyPremiseIsRejectedBeforeCallingTextRelay() {
        val forge = engine()
        val empty = brief.copy(premise = " \n ")
        val errors = listOf(
            assertThrows(CardForgeException::class.java) { runBlocking { forge.generateOutline(owner.ownerKey, model, empty) } },
            assertThrows(CardForgeException::class.java) { runBlocking { forge.generateCard(owner.ownerKey, model, empty) } },
        )
        errors.forEach { assertEquals(DirectRelayFailureCategory.INVALID_CONFIG, it.category) }
    }

    @Test fun oneCoverRequestSanitizesBothRolesAndAnAvatarRequestUsesSquare() = runBlocking {
        val aspects = mutableListOf<String>()
        val forge = engine(image = ForgeImageExecutor { key, prompt, aspect ->
            assertEquals(owner.ownerKey, key)
            assertTrue(prompt.contains("窗边"))
            aspects += aspect
            "raw-picture".toByteArray()
        })
        val session = forge.createSessionStagingDir()
        val cover = forge.generateDraftImage(owner.ownerKey, session, CardImageRole.COVER, "窗边", ForgeImageStyle.FILM, true)
        assertEquals(listOf("portrait"), aspects)
        assertEquals(CardImageRole.entries.toSet(), cover.keys)
        assertEquals("1080-raw-picture", cover.getValue(CardImageRole.COVER).sanitized.readText())
        assertEquals("512-raw-picture", cover.getValue(CardImageRole.AVATAR).sanitized.readText())
        val avatar = forge.generateDraftImage(owner.ownerKey, session, CardImageRole.AVATAR, "窗边", ForgeImageStyle.CINEMATIC, true)
        assertEquals(listOf("portrait", "square"), aspects)
        assertEquals(setOf(CardImageRole.AVATAR), avatar.keys)
        val assets = cover.values + avatar.values
        assertEquals(3, assets.map { it.sanitized }.distinct().size)
        assets.forEach { assertEquals(sha256(it.sanitized), it.sha256) }
        assertEquals(assets.map { it.sanitized }.toSet(), session.walk().filter(File::isFile).toSet())
    }

    @Test fun streamImportsAreIsolatedAndAnOversizedInputLeavesNoPartialFiles() = runBlocking {
        val forge = engine(limits = CardImportLimits(imageBytes = 20))
        val session = forge.createSessionStagingDir()
        val imports = listOf("first", "second").map { text ->
            async { forge.importDraftImageFromStream(session, CardImageRole.COVER, { text.byteInputStream() }) }
        }.awaitAll().map { it.getValue(CardImageRole.COVER) }
        assertEquals(listOf("1080-first", "1080-second"), imports.map { it.sanitized.readText() })
        assertNotEquals(imports[0].sanitized.parent, imports[1].sanitized.parent)
        imports.forEach { assertEquals(sha256(it.sanitized), it.sha256) }
        val before = session.walk().toSet()
        assertThrows(CardImportException::class.java) {
            runBlocking { forge.importDraftImageFromStream(session, CardImageRole.AVATAR, { ByteArray(21).inputStream() }) }
        }
        assertEquals(before, session.walk().toSet())
    }

    @Test fun failedCommitCanRetryWithIntactAssetsAndPublishTheChosenOpening() = runBlocking {
        val chapters = ChapterDao()
        val dao = MemoryCardDraftDao(chapters)
        val blobs = VaultBlobStore(folder.newFolder())
        val importer = CharacterCardImporter(dao, blobs, VaultBlobMutationLock(), { owner })
        var invalidations = 0
        val attemptDirs = mutableListOf<File>()
        val forge = engine(commit = ForgeCardCommitter { preview, key, greeting ->
            attemptDirs += requireNotNull(preview.assets.first().sanitized.parentFile)
            if (attemptDirs.size == 1) preview.use { throw IOException("暂时无法写入") }
            importer.commit(preview, key, greeting)
        }, onCommitted = { invalidations++ })
        val session = forge.createSessionStagingDir()
        val assets = forge.importDraftImageFromStream(session, CardImageRole.COVER, { "picture".byteInputStream() }, true)
        val card = draft
        assertThrows(IOException::class.java) { runBlocking { forge.commitDraft(owner.ownerKey, card, assets, 1) } }
        assertEquals(0, invalidations)
        assertFalse(attemptDirs.single().exists())
        assets.values.forEach { assertEquals(it.sha256, sha256(it.sanitized)) }
        val novel = forge.commitDraft(owner.ownerKey, card, assets, 1)
        assertEquals(1, invalidations)
        assertEquals(2, attemptDirs.distinct().size)
        assertTrue(attemptDirs.none(File::exists))
        assets.values.forEach { assertEquals(it.sha256, sha256(it.sanitized)) }
        assertEquals(novel, chapters.findNovel(novel.bookId))
        assertEquals("路口的书箱", novel.title)
        assertEquals("江棠", novel.name)
        assertEquals(novel.name, novel.heroineName)
        assertEquals("FORGE", dao.findCard(novel.bookId)?.sourceFormat)
        val opening = chapters.listSessions(novel.bookId).single()
        assertEquals("先看借书单？", chapters.listMessages(novel.bookId, opening.sessionId).single().text)
        assertEquals(assets.values.map { it.sha256 }.toSet(), chapters.listAssets(novel.bookId).map { it.sha256 }.toSet())
        forge.cleanupStagingDir(session)
        assertFalse(session.exists())
        assets.values.forEach { assertTrue(blobs.hasBlob(it.sha256)) }
    }

    @Test fun importedLegacyCardDefaultsToTheCharacterName() = runBlocking {
        val importer = CharacterCardImporter(MemoryCardDraftDao(), VaultBlobStore(folder.newFolder()), VaultBlobMutationLock(), { owner })
        val preview = importer.inspect({ """{"name":"山桃"}""".byteInputStream() }, "card.json", folder.newFolder())
        assertEquals(preview.card.name, preview.card.bookTitle)
        val novel = importer.commit(preview, owner.ownerKey)
        assertEquals("山桃", novel.name)
        assertEquals(novel.name, novel.title)
        assertEquals(novel.name, novel.heroineName)
    }

    @Test fun stagingCleanupPreservesLiveSessionsAndNeverFollowsLinksOutsideTheCache() = runBlocking {
        val forge = engine()
        val live = forge.createSessionStagingDir()
        val outside = folder.newFolder()
        val original = outside.resolve("keep").apply { writeText("keep") }
        val stale = root.resolve("old").apply { mkdir() }
        Files.createSymbolicLink(stale.resolve("linked").toPath(), outside.toPath())
        Files.createSymbolicLink(live.resolve("linked").toPath(), outside.toPath())
        forge.cleanupAllStaleStaging()
        assertFalse(stale.exists())
        assertTrue(live.exists())
        val role = CardImageRole.AVATAR
        val linked = ImportedCardAsset(role, live.resolve("linked/keep"), sha256(original))
        assertThrows(CardImportException::class.java) { runBlocking { forge.commitDraft(owner.ownerKey, draft, mapOf(role to linked)) } }
        assertThrows(CardImportException::class.java) {
            runBlocking { forge.importDraftImageFromStream(live.resolve("../.."), role, { "bad".byteInputStream() }) }
        }
        forge.cleanupStagingDir(outside)
        forge.cleanupStagingDir(live)
        assertEquals("keep", original.readText())
        assertFalse(live.exists())
    }

    @Test fun cancellationDuringCommitDiscardsTheCopyAndKeepsTheSession() = runBlocking {
        val copied = CompletableDeferred<File>()
        val forge = engine(commit = ForgeCardCommitter { preview, _, _ ->
            copied.complete(preview.assets.single().sanitized)
            awaitCancellation()
        }, onCommitted = { error("取消的提交不能刷新索引") })
        val session = forge.createSessionStagingDir()
        val assets = forge.importDraftImageFromStream(session, CardImageRole.COVER, { "original".byteInputStream() })
        val job = launch { forge.commitDraft(owner.ownerKey, draft, assets) }
        val copy = copied.await()
        assertTrue(copy.isFile)
        job.cancelAndJoin()
        assertFalse(requireNotNull(copy.parentFile).exists())
        val original = assets.getValue(CardImageRole.COVER)
        assertEquals(original.sha256, sha256(original.sanitized))
    }

    @Test fun cancellationPropagatesFromTextImageAndSanitizer() {
        val forge = engine(
            text = ForgeTextExecutor { _, _, _, _, _, _ -> throw CancellationException("文本已取消") },
            image = ForgeImageExecutor { _, _, _ -> throw CancellationException("生图已取消") },
            sanitizer = CardImageSanitizer { _, _, _, _ -> throw CancellationException("导入已取消") },
        )
        val session = forge.createSessionStagingDir()
        assertThrows(CancellationException::class.java) { runBlocking { forge.generateOutline(owner.ownerKey, model, brief) } }
        assertThrows(CancellationException::class.java) { runBlocking { forge.generateCard(owner.ownerKey, model, brief) } }
        assertThrows(CancellationException::class.java) {
            runBlocking { forge.generateDraftImage(owner.ownerKey, session, CardImageRole.COVER, "窗边", ForgeImageStyle.FILM) }
        }
        assertThrows(CancellationException::class.java) {
            runBlocking { forge.importDraftImageFromStream(session, CardImageRole.COVER, { "raw".byteInputStream() }) }
        }
        assertTrue(session.listFiles().orEmpty().isEmpty())
    }
}
