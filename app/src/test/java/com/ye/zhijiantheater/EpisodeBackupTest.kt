package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.backup.*
import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.vault.*
import com.ye.zhijiantheater.data.workspace.Workspace
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

internal class EpisodeBackupTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun encryptedArchivesKeepHumanRevisionsAndDeletionMarkersAcrossOwnerAndBookRemap() = runBlocking {
        val owner = Workspace.Local("source")
        val target = Workspace.Local("target")
        val stories = MemoryBackupDao()
        val episodes = MemoryEpisodeDao()
        val store = RoomBackupStore(stories, VaultBlobStore(temp.newFolder()), episodeDao = episodes)
        val nodes = episodeStory(2)
        stories.insertNovel(listOf(VaultNovelEntity("book1", archiveRev = "formal")))
        stories.insertStates(listOf(LocalStateEntity("vault.owner.book1", owner.ownerKey, 1)))
        stories.insertSession(listOf(VaultSessionEntity("book1", "s", "local", headMsgId = "a2")))
        stories.insertMessage(nodes)
        val archive = BackupArchive(BackupKdf { _, salt, pass, out ->
            val digest = MessageDigest.getInstance("SHA-256")
            digest.update(salt)
            digest.digest(pass).copyInto(out)
        }) { Long.MAX_VALUE }
        suspend fun roundTrip(): BackupPayload {
            val bytes = ByteArrayOutputStream()
            archive.write(bytes, temp.newFolder(), "password".toByteArray(), BackupKdfProfile.COMPAT, store.snapshot(owner)) {
                error("unexpected blob")
            }
            assertTrue(runCatching {
                archive.stage(bytes.toByteArray().inputStream(), temp.newFolder(), "wrong".toByteArray(), false)
            }.isFailure)
            return archive.stage(bytes.toByteArray().inputStream(), temp.newFolder(), "password".toByteArray(), false).payload
        }
        assertTrue(roundTrip().books.single().episodes.isEmpty())
        val hashes = EpisodeTree.hashes(nodes)
        val ready = VaultEpisodeEntity(owner.ownerKey, "book1", "s", "manual", "u1", "a1", hashes.getValue("a1"), 3,
            EpisodeStatus.READY, 123, humanEdited = true, payloadJson = """{"title":"门","time":null,"place":null,"summary":"手改停点",""" +
                """"keywords":["沈舟"],"openThreads":[],"evidence":[{"floor":1,"quote":"沈舟"}]}""")
        episodes.occupy(ready)
        episodes.occupy(ready.copy(cardId = "removed", startUserId = "u2", endAssistantId = "a2", sourceHash = hashes.getValue("a2"),
            status = EpisodeStatus.USER_DELETED, payloadJson = null))
        val payload = roundTrip()
        store.restore(target, payload, BackupRestoreMode.MERGE) {}
        val restored = stories.ownedNovels(target.ownerKey).single()
        assertNotEquals("book1", restored.bookId)
        assertEquals("formal", restored.archiveRev)
        val rows = episodes.list(target.ownerKey, restored.bookId, "s")
        assertEquals(setOf(EpisodeStatus.READY, EpisodeStatus.USER_DELETED), rows.map { it.status }.toSet())
        assertEquals(3L, rows.single { it.status == EpisodeStatus.READY }.revision)
        assertEquals(listOf("沈舟"), episodes.vocabulary(target.ownerKey, restored.bookId, "s"))
        assertTrue(rows.all { it.claimToken == null && it.leaseUntilMs == null })
        val book = payload.books.single()
        val bad = book.copy(episodes = listOf(book.episodes.first().copy(startUserId = "foreign")))
        val before = stories.contents()
        assertTrue(runCatching { store.replace(target, payload.copy(books = listOf(bad))) {} }.isFailure)
        assertEquals(before, stories.contents())
        val clean = Workspace.Local("replacement")
        store.replace(clean, payload) {}
        assertEquals(2, store.snapshot(clean).books.single().episodes.size)
    }

    @Test fun exportedRoomSchemaPinsCompositeParentsDefaultsAndKeywordIndex() {
        val path = "schemas/com.ye.zhijiantheater.data.local.OfflineDb/9.json"
        val file = listOf(File(path), File("app/$path")).first(File::isFile)
        val db = Json.parseToJsonElement(file.readText()).jsonObject.getValue("database").jsonObject
        assertEquals(9, db.getValue("version").jsonPrimitive.int)
        val tables = db.getValue("entities").jsonArray.map { it.jsonObject }.associateBy { it.getValue("tableName").jsonPrimitive.content }
        fun keys(table: String) = tables.getValue(table).getValue("primaryKey").jsonObject.getValue("columnNames").jsonArray
            .map { it.jsonPrimitive.content }
        val scope = listOf("ownerKey", "bookId", "sessionId", "cardId")
        assertEquals(scope, keys("vault_episodes"))
        assertEquals(scope + "normalizedKeyword", keys("vault_episode_keywords"))
        val fks = tables.getValue("vault_episodes").getValue("foreignKeys").jsonArray
        assertEquals(4, fks.size)
        assertTrue(fks.all { it.jsonObject.getValue("onDelete").jsonPrimitive.content == "CASCADE" })
        val indices = tables.getValue("vault_episodes").getValue("indices").jsonArray
        assertTrue(indices.any { it.jsonObject.getValue("unique").jsonPrimitive.boolean })
        val expected = mapOf("vault_sessions" to ("historyEpoch" to "0"), "vault_turn_drafts" to ("expectedHistoryEpoch" to "0"),
            "vault_prompt_turn_snapshots" to ("injectedMemoryRefsJson" to "'[]'"),
            "vault_prompt_draft_snapshots" to ("injectedMemoryRefsJson" to "'[]'"))
        for ((table, column) in expected) {
            val field = tables.getValue(table).getValue("fields").jsonArray.single {
                it.jsonObject.getValue("columnName").jsonPrimitive.content == column.first
            }.jsonObject
            assertEquals(column.second, field.getValue("defaultValue").jsonPrimitive.content)
        }
    }
}
