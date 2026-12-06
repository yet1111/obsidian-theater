package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.backup.*
import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.vault.*
import com.ye.zhijiantheater.data.workspace.*
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

internal class CoreMemoryBackupTest {
    @get:Rule val temp = TemporaryFolder()
    private val source = Workspace.Local("source")
    private val target = Workspace.Local("target")
    private val dao = MemoryBackupDao()
    private val core = MemoryCoreDao()
    private val cards = MemoryEpisodeDao()
    private val blobs by lazy { VaultBlobStore(temp.newFolder()) }
    private val store by lazy { RoomBackupStore(dao, blobs, episodeDao = cards, coreDao = core) }
    private val kdf = BackupKdf { _, salt, password, out ->
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(salt)
        digest.digest(password).copyInto(out)
    }
    private val archive = BackupArchive(kdf) { Long.MAX_VALUE }
    private val story = episodeStory(2)
    private val hashes = EpisodeTree.hashes(story)
    private suspend fun seed() {
        dao.insertNovel(listOf(VaultNovelEntity("book1", momentJson = null)))
        dao.insertStates(listOf(LocalStateEntity("vault.owner.book1", source.ownerKey, 1)))
        dao.insertSession(listOf(VaultSessionEntity("book1", "s", "local", headMsgId = "a2")))
        dao.insertMessage(story)
        val event = VaultCoreEventEntity(source.ownerKey, "book1", "s", "e", "a1", null, null, hashes.getValue("a1"), 1, 0,
            CoreFactCategory.RELATION, "relation", CoreEventOp.UPSERT, CoreEventOrigin.MANUAL, CoreEventStatus.ACTIVE,
            Json.encodeToString(CoreEventPayload(text = "手改关系")), 1, 1)
        core.insert(listOf(event,
            event.copy(eventId = "stale", seq = 2, status = CoreEventStatus.STALE, sourceHash = "0".repeat(64)),
            event.copy(eventId = "deleted", seq = 3, status = CoreEventStatus.USER_DELETED, payloadJson = null)))
    }
    private suspend fun data(payload: BackupPayload): ByteArray {
        val buffer = ByteArrayOutputStream()
        archive.write(buffer, temp.newFolder(), "pass".toByteArray(), BackupKdfProfile.COMPAT, payload) { error("unexpected blob") }
        return buffer.toByteArray()
    }

    @Test fun encryptedLegacyFixturesRestoreAcrossOwnersInBothEditions() = runBlocking {
        val legacy = BackupArchive(Argon2idBackupKdf()) { Long.MAX_VALUE }
        for (version in 1..2) {
            val stream = requireNotNull(javaClass.getResourceAsStream("/memory-compat/legacy-$version.zjvault"))
            val bytes = stream.use { it.readBytes() }
            val payload = legacy.stage(bytes.inputStream(), temp.newFolder(), "password".toByteArray(), false).payload
            assertEquals(version, payload.requiredFormatVersion())
            assertTrue(payload.books.single().coreEvents.isEmpty())
            val manager = VaultBackupManager(dao, blobs, VaultBlobMutationLock(), temp.newFolder(), {},
                episodeDao = cards, coreDao = core)
            manager.restoreBackup(target, bytes.inputStream(), "password".toByteArray(), null, BackupRestoreMode.MERGE)
            val restored = store.snapshot(target).books.last()
            assertEquals("formal", restored.novel.archiveRev)
            assertEquals(if (version == 2) 2 else 0, restored.episodes.size)
        }
    }

    @Test fun manualOnlyEncryptedArchiveIsPortableInBothEditionsAndNullCoreDaoRejectsBeforeWriting() = runBlocking {
        seed()
        val payload = store.snapshot(source)
        assertEquals(3, payload.requiredFormatVersion())
        val bytes = data(payload)
        val withoutCore = VaultBackupManager(dao, blobs, VaultBlobMutationLock(), temp.newFolder(), {}, kdf,
            episodeDao = cards, coreDao = null)
        val before = dao.contents()
        val rejected = runCatching {
            withoutCore.restoreBackup(target, bytes.inputStream(), "pass".toByteArray(), null, BackupRestoreMode.MERGE)
        }
        assertTrue(rejected.isFailure)
        assertEquals(before, dao.contents())
        assertTrue(core.rows.none { it.ownerKey == target.ownerKey })

        val manager = VaultBackupManager(dao, blobs, VaultBlobMutationLock(), temp.newFolder(), {}, kdf,
            episodeDao = cards, coreDao = core)
        manager.restoreBackup(target, bytes.inputStream(), "pass".toByteArray(), null, BackupRestoreMode.MERGE)
        assertEquals(payload.books.single().coreEvents, store.snapshot(target).books.single().coreEvents)
        assertNotEquals("book1", dao.ownedBookIds(target.ownerKey).single())
    }

    @Test fun activeAutoEvidenceAndInputEdgesSurviveRemapAndInvalidGraphsFailBeforeReplace() = runBlocking {
        seed()
        val episode = EpisodePayload("标题", null, null, "摘要", listOf("门"), emptyList(), listOf(EpisodeEvidence(1, "沈舟")))
        cards.occupy(VaultEpisodeEntity(source.ownerKey, "book1", "s", "card", "u2", "a2", hashes.getValue("a2"), 5,
            EpisodeStatus.READY, 7, extractRevision = 3, payloadJson = Json.encodeToString(episode)))
        core.insert(listOf(core.rows.first().copy(eventId = "auto", seq = 4, origin = CoreEventOrigin.AUTO, episodeCardId = "card",
            episodeRevision = 3, anchorMsgId = "a2", sourceHash = hashes.getValue("a2"),
            payloadJson = Json.encodeToString(CoreEventPayload(text = "和好", floor = 1, quote = "沈舟")))))
        core.link(listOf(VaultEpisodeCoreInputEntity(source.ownerKey, "book1", "s", "card", "e")))
        val payload = store.snapshot(source)
        val encrypted = data(payload)
        val portable = archive.stage(encrypted.inputStream(), temp.newFolder(), "pass".toByteArray(), false).payload
        store.restore(target, portable, BackupRestoreMode.MERGE) {}
        val restored = store.snapshot(target).books.single()
        val book = portable.books.single()
        assertEquals(book.coreEvents, restored.coreEvents)
        assertEquals(book.episodeCoreInputs, restored.episodeCoreInputs)
        assertEquals(3L, restored.episodes.single().extractRevision)
        val auto = book.coreEvents.last()
        val before = dao.contents()
        suspend fun reject(bad: BackupBook) {
            assertTrue(runCatching { store.replace(target, payload.copy(books = listOf(bad))) {} }.isFailure)
            assertEquals(before, dao.contents())
        }
        for (wrong in listOf(auto.copy(seq = 1), auto.copy(sourceHash = "0".repeat(64)), auto.copy(anchorMsgId = "a1"),
            auto.copy(factKey = "arr:正文"), auto.copy(episodeRevision = 4), auto.copy(sessionId = "foreign"),
            auto.copy(status = CoreEventStatus.STALE), auto.copy(payload = auto.payload?.copy(quote = "不存在")))) {
            reject(book.copy(coreEvents = book.coreEvents.dropLast(1) + wrong))
        }
        reject(book.copy(episodeCoreInputs = listOf(book.episodeCoreInputs.single().copy(sourceEventId = "auto"))))
        val oversize = payload.copy(books = listOf(book.copy(coreEvents = List(MAX_ROWS) { auto })))
        val v3 = BackupManifest("bundle", 3, 1, 1, 0, "0".repeat(64), 1, emptyList())
        assertTrue(runCatching { oversize.validate(v3) }.isFailure)
        val manifest = BackupManifest("bundle", 2, 1, 1, 0, "0".repeat(64), 1, emptyList())
        assertTrue(runCatching { payload.validate(manifest) }.isFailure)
        assertTrue(runCatching { archive.stage(encrypted.inputStream(), temp.newFolder(), "bad".toByteArray(), false) }.isFailure)
    }
}
