package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.cardimport.*
import com.ye.zhijiantheater.data.savecore.PortableRegexLint
import com.ye.zhijiantheater.data.vault.*
import com.ye.zhijiantheater.data.model.SyncManifestResponse
import java.lang.reflect.Proxy
import com.ye.zhijiantheater.data.workspace.Workspace
import kotlinx.coroutines.*
import kotlinx.serialization.json.Json
import java.io.*
import java.util.Base64
import java.util.zip.*
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.Assert.*
import org.junit.Test

class CharacterCardImportTest {
    @get:Rule val folder = TemporaryFolder()
    private val chapters = ChapterDao()
    private val dao = MemoryCardDraftDao(chapters)
    private val blobs by lazy { VaultBlobStore(folder.newFolder()) }
    private val lock = VaultBlobMutationLock()
    private var workspace: Workspace = Workspace.Local("test")
    private val clean = CardImageSanitizer { _, out, _, _ -> out.writeText("sanitized") }
    private fun importer(limits: CardImportLimits = CardImportLimits()) =
        CharacterCardImporter(dao, blobs, lock, { workspace }, clean, limits)
    private val data = """{"name":"荷","description":"{{char}}，初遇{{user}}","first_mes":"推开门","alternate_greetings":["向窗外望"],"creator":"夏","tags":["雨"]}"""
    private fun json(version: Int, body: String = data) =
        """{"spec":"chara_card_v$version","spec_version":"$version.0","data":$body}"""
    private fun png(vararg meta: Pair<String,ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        val writer = DataOutputStream(out)
        writer.write(PngCardChunkParser.signature)
        fun chunk(name: String, bytes: ByteArray) {
            val type = name.toByteArray()
            writer.writeInt(bytes.size)
            writer.write(type)
            writer.write(bytes)
            writer.writeInt(CRC32().apply { update(type); update(bytes) }.value.toInt())
        }
        chunk("IHDR", byteArrayOf(0,0,0,1,0,0,0,1,8,2,0,0,0))
        meta.forEach { chunk(it.first, it.second) }
        chunk("IDAT", byteArrayOf(1))
        chunk("IEND", byteArrayOf())
        return out.toByteArray()
    }
    private fun metadata(key: String, value: String, compressed: Boolean = false): Pair<String,ByteArray> {
        val encoded = Base64.getEncoder().encode(value.toByteArray())
        val prefix = key.toByteArray() + byteArrayOf(0)
        if (!compressed) return "tEXt" to prefix + encoded
        val bytes = ByteArrayOutputStream()
        DeflaterOutputStream(bytes).use { it.write(encoded) }
        return "iTXt" to prefix + byteArrayOf(1,0,0,0) + bytes.toByteArray()
    }
    private fun archive(vararg entries: Pair<String,ByteArray>): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip -> entries.forEach { (name, content) ->
            zip.putNextEntry(ZipEntry(name))
            zip.write(content)
            zip.closeEntry()
        } }
        return bytes.toByteArray()
    }
    @Test fun pngCandidatesAndFatalContainerErrors() {
        val v2 = metadata("chara",json(2))
        val v3 = metadata("ccv3",json(3),true)
        fun parse(bytes: ByteArray, limits: CardImportLimits = CardImportLimits()) =
            PngCardChunkParser.parse(bytes.inputStream(), limits)
        assertEquals("3.0", parse(png(v3,v2)).specVersion)
        assertEquals("2.0", parse(png(v2,metadata("ccv3","broken"))).specVersion)
        for (bad in listOf(png(v3,v2).dropLast(1).toByteArray(), png(v3,v2) + byteArrayOf(1),
                png(v3,metadata("ccv3",json(2)),v2), png(v3,v2).also { it[it.lastIndex] = 0 })) {
            assertThrows(CardImportException::class.java) { parse(bad) }
        }
        assertThrows(CardImportException::class.java) { parse(png(v2,metadata("ccv3","x".repeat(2000),true)), CardImportLimits(jsonBytes = 256)) }
    }
    @Test fun threeContainersCommitIdenticalFirstTurnsAndCleanTheirPrivateStaging() = runBlocking {
        val stage = folder.newFolder()
        val plain = json(3)
        val formats = listOf("png" to png(metadata("ccv3",plain,true)), "json" to plain.toByteArray(),
            "charx" to archive("card.json" to plain.toByteArray()))
        val prompts = formats.map { (extension, input) ->
            val import = importer()
            val preview = import.inspect({ input.inputStream() }, "荷.$extension", stage)
            val book = import.commit(preview, workspace.ownerKey, 1)
            val session = chapters.listSessions(book.bookId).single()
            val root = chapters.listMessages(book.bookId,session.sessionId).single()
            assertEquals(root.msgId,session.headMsgId)
            assertEquals(CARD_GREETING_KIND,root.kind)
            assertEquals("向窗外望",root.text)
            assertEquals(0,session.turns)
            assertEquals(preview.card.archiveRev,book.archiveRev)
            assertEquals(preview.card.fingerprint,dao.findCard(book.bookId)?.cardFingerprint)
            assertTrue(stage.listFiles().orEmpty().isEmpty())
            LocalPromptAssembler.assemble(book, preview.card.files, listOf(root), "你好", "", emptyList(), emptyList(), Json)
        }
        assertEquals(1,prompts.distinct().size)
        val empty = importer()
        val noOpening = empty.commit(empty.inspect({ """{"name":"独白"}""".byteInputStream() },"card.json",stage),workspace.ownerKey)
        val session = chapters.listSessions(noOpening.bookId).single()
        assertEquals("",session.headMsgId)
        assertTrue(chapters.listMessages(noOpening.bookId,session.sessionId).isEmpty())
        assertTrue(chapters.listAssets(noOpening.bookId).isEmpty())
    }
    @Test fun charxReadsOnlyReferencedAssetsAndCountsActualDecompression() = runBlocking {
        val stage = folder.newFolder()
        val content = json(3,data.dropLast(1) + ""","assets":[{"type":"icon","name":"main","uri":"embeded://images/p.png"}]}""")
        val card = "card.json" to content.toByteArray()
        val img = "images/p.png" to byteArrayOf(5,4,3)
        val data = archive(img,"unused.bin" to ByteArray(10),card)
        val preview = importer().inspect({ data.inputStream() },"x.charx",stage)
        assertEquals(setOf(CardImageRole.AVATAR, CardImageRole.COVER), preview.assets.map { it.role }.toSet())
        val book = importer().commit(preview,workspace.ownerKey)
        val assets = chapters.listAssets(book.bookId)
        assertEquals(setOf("avatar", "background"), assets.map { it.kind }.toSet())
        assertTrue(book.bgEnabled)
        val bookPrefs = Json.decodeFromString<com.ye.zhijiantheater.data.model.TheaterPrefs>(book.prefsJson)
        assertEquals("bubble", bookPrefs.layoutMode)
        assertEquals("crystal", bookPrefs.bubbleStyle)
        assertEquals("sans", bookPrefs.fontFamily)
        assets.forEach { assertEquals("sanitized", blobs.resolveBlobFile(it.sha256)?.readText()) }
        for (entry in listOf("../invalid","/absolute","C:/invalid","back\\slash","./images/p.png")) {
            val bad = archive(card,img,entry to byteArrayOf(0))
            assertThrows(CardImportException::class.java) { runBlocking { importer().inspect({ bad.inputStream() },"x.charx",stage) } }
        }
        for (limits in listOf(CardImportLimits(zipEntries = 1), CardImportLimits(zipBytes = 12), CardImportLimits(imageBytes = 2))) {
            assertThrows(CardImportException::class.java) { runBlocking { importer(limits).inspect({ data.inputStream() },"x.charx",stage) } }
        }
        val fresh = importer().inspect({ data.inputStream() },"x.charx",stage)
        workspace = Workspace.Mac("gateway")
        assertThrows(IllegalArgumentException::class.java) { runBlocking { importer().commit(fresh,"local:test") } }
        assertTrue(stage.listFiles().orEmpty().isEmpty())
    }
    @Test fun gcSnapshotCannotDeleteAnImportPublishedDuringSweep() = runBlocking {
        val stage = folder.newFolder()
        val bytes = png(metadata("ccv3",json(3)))
        val import = importer()
        val preview = import.inspect({ bytes.inputStream() },"x.png",stage)
        val hashes = preview.assets.map { it.sha256 }.toSet()
        assertEquals(setOf(CardImageRole.AVATAR, CardImageRole.COVER), preview.assets.map { it.role }.toSet())
        val hash = hashes.single()
        val snapshotRead = CompletableDeferred<Unit>()
        val sweep = CompletableDeferred<Unit>()
        val store = object : VaultStorePort by RoomVaultStore(chapters) {
            override suspend fun ownedBooks(gatewayId: String) = emptyList<String>()
            override suspend fun referencedSha256s(): Set<String> {
                val refs = chapters.listOwnedNovels(workspace.ownerKey).flatMap { chapters.listAssets(it.bookId) }.map { it.sha256 }.toSet()
                snapshotRead.complete(Unit)
                sweep.await()
                return refs
            }
        }
        val remote = Proxy.newProxyInstance(VaultSyncPort::class.java.classLoader, arrayOf(VaultSyncPort::class.java)) { _, method, _ ->
            when (method.name) {
                "currentGatewayId" -> "gw"
                "fetchManifest" -> SyncManifestResponse(true,1,"gw",0, emptyList(), emptyList())
                else -> error("unexpected sync call")
            }
        } as VaultSyncPort
        val credentials = VaultRelayCredentialStore(folder.newFile(), VaultAesGcmCodec(AndroidKeyStoreSecretKeyProvider()), Json)
        val engine = VaultSyncEngine(remote, store, blobs, credentials, Json, lock)
        val gc = async { engine.syncAll() }
        snapshotRead.await()
        val commit = async(start = CoroutineStart.UNDISPATCHED) { import.commit(preview,workspace.ownerKey) }
        assertFalse(blobs.hasBlob(hash))
        sweep.complete(Unit)
        gc.await()
        val novel = commit.await()
        assertEquals(setOf(hash), chapters.listAssets(novel.bookId).map { it.sha256 }.toSet())
        assertTrue(novel.bgEnabled)
        assertTrue(blobs.hasBlob(hash))
    }
    @Test fun jsonSingleExpansionAndUnrestrictedLore() {
        val raw = """{"spec":"chara_card_v2","spec_version":"2.0","data":{"name":"{{user}}","first_mes":"{{char}} 对 {{user}}","alternate_greetings":["再见"],"character_book":{"entries":[{"keys":["门"],"content":"锁"}]}}}"""
        val card = CharacterCardNormalizer.normalize(raw)
        assertEquals("{{user}} 对 我", card.firstGreeting)
        assertEquals(listOf("再见"), card.alternateGreetings)
        assertEquals(99, card.lore.single().entry.maxStage)
    }

    @Test fun nonPngGalleryImagesFailWithActionableMessage() = runBlocking {
        val stage = folder.newFolder()
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 16, 0x4A, 0x46)
        val webp = "RIFF1234WEBP".toByteArray()
        for (bytes in listOf(jpeg, webp)) {
            val err = assertThrows(CardImportException::class.java) {
                runBlocking { importer().inspect({ bytes.inputStream() }, "picker_1001", stage) }
            }
            assertTrue(err.message.orEmpty().contains("PNG"))
        }
        assertTrue(stage.listFiles().orEmpty().isEmpty())
    }

    @Test fun cardNormalizerAndRegexLintPatternsAvoidUnescapedIcuBraces() {
        val expanded = CharacterCardNormalizer.normalize(
            """{"spec":"chara_card_v3","spec_version":"3.0","data":{"name":"闻舟","first_mes":"{{CHAR}} 与 {{User}}"}}""",
        )
        assertEquals("闻舟 与 我", expanded.firstGreeting)
        assertTrue(PortableRegexLint.validate("a{1,3}").valid)
        assertFalse(PortableRegexLint.validate("a{200}").valid)
        assertNoBareIcuClosingBrace(reflectRegexPattern(CharacterCardNormalizer, "macros"))
        assertNoBareIcuClosingBrace(reflectRegexPattern(PortableRegexLint, "bounds"))
    }

    private fun reflectRegexPattern(owner: Any, fieldName: String): String {
        val field = owner.javaClass.getDeclaredField(fieldName).apply { isAccessible = true }
        return (field.get(owner) as Regex).pattern
    }

    private fun assertNoBareIcuClosingBrace(pattern: String) {
        var i = 0
        var inClass = false
        while (i < pattern.length) {
            when (val ch = pattern[i]) {
                '\\' -> i += 2
                '[' -> { inClass = true; i++ }
                ']' -> { inClass = false; i++ }
                '{' -> if (inClass) i++ else {
                    val q = Regex("""\{[0-9]+(?:,[0-9]*)?\}""").matchAt(pattern, i)
                    assertNotNull("Android ICU forbids unescaped '{' in: $pattern", q)
                    i = (q?.range?.last ?: i) + 1
                }
                '}' -> {
                    assertTrue("Android ICU forbids unescaped '}' at index $i in: $pattern", inClass)
                    i++
                }
                else -> i++
            }
        }
    }
}
