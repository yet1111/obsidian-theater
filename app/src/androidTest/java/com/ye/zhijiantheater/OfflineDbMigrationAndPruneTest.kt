package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.vault.*
import com.ye.zhijiantheater.data.local.VaultCoreEventEntity
import com.ye.zhijiantheater.data.local.CoreFactCategory
import com.ye.zhijiantheater.data.local.CoreEventOp
import com.ye.zhijiantheater.data.local.CoreEventOrigin
import com.ye.zhijiantheater.data.local.CoreEventStatus
import com.ye.zhijiantheater.data.local.VaultEpisodeEntity
import com.ye.zhijiantheater.data.backup.BackupRestoreMode
import com.ye.zhijiantheater.data.local.EpisodeStatus
import androidx.room.Room
import androidx.room.withTransaction
import com.ye.zhijiantheater.data.backup.RoomBackupStore
import com.ye.zhijiantheater.data.vault.VaultBlobStore
import com.ye.zhijiantheater.data.vault.RoomVaultStore
import com.ye.zhijiantheater.data.vault.VaultPushLogic
import com.ye.zhijiantheater.data.vault.VaultPushWatermark
import com.ye.zhijiantheater.data.vault.VaultTransactionRunner
import com.ye.zhijiantheater.data.workspace.Workspace
import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import com.ye.zhijiantheater.data.local.CachedPayloadEntity
import com.ye.zhijiantheater.data.local.LocalStateEntity
import com.ye.zhijiantheater.data.local.OfflineDb
import com.ye.zhijiantheater.data.local.VaultArchiveSnapshotEntity
import com.ye.zhijiantheater.data.local.VaultAssetEntity
import com.ye.zhijiantheater.data.local.VaultBookPersonaBindingEntity
import com.ye.zhijiantheater.data.local.VaultCharacterCardEntity
import com.ye.zhijiantheater.data.local.VaultPlayerPersonaEntity
import com.ye.zhijiantheater.data.local.VaultTurnDraftEntity
import com.ye.zhijiantheater.data.local.VaultDao
import com.ye.zhijiantheater.data.local.VaultLoreEntryEntity
import com.ye.zhijiantheater.data.local.VaultMessageEntity
import com.ye.zhijiantheater.data.local.VaultNovelEntity
import com.ye.zhijiantheater.data.local.VaultPromptDraftSnapshotEntity
import com.ye.zhijiantheater.data.local.VaultPromptSessionEntity
import com.ye.zhijiantheater.data.local.VaultPromptTurnSnapshotEntity
import com.ye.zhijiantheater.data.local.VaultSessionEntity
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class OfflineDbMigrationAndPruneTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @get:Rule
    val helper = MigrationTestHelper(instrumentation, OfflineDb::class.java)

    @Test
    fun migrate1To2PreservesCachedPayloadsAndCreatesLocalState() = runBlocking {
        val dbName = "migration-${UUID.randomUUID()}.db"
        val cached = listOf(
            CachedPayloadEntity("bookshelf", """{"title":"书架"}""", 11L),
            CachedPayloadEntity("session", """{"messages":[1,2]}""", 22L),
        )
        try {
            helper.createDatabase(dbName, 1).use { db ->
                cached.forEach { row ->
                    db.execSQL(
                        "INSERT INTO cached_payloads(cacheKey, json, updatedAt) VALUES (?, ?, ?)",
                        arrayOf(row.cacheKey, row.json, row.updatedAt),
                    )
                }
            }
            helper.runMigrationsAndValidate(dbName, 2, true, OfflineDb.MIGRATION_1_2).close()
            val db = openDatabase(dbName)
            try {
                cached.forEach { assertEquals(it, db.cacheDao().get(it.cacheKey)) }
                val dao = db.localStateDao()
                val draft = LocalStateEntity("draft", "未发送", 30L)
                dao.put(draft)
                assertEquals(draft, dao.get(draft.stateKey))

                val first = LocalStateEntity("owner", "first", 31L)
                dao.putIfAbsent(first)
                dao.putIfAbsent(first.copy(json = "second", updatedAt = 32L))
                assertEquals(first, dao.get(first.stateKey))
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun backupReplacementRollsBackOnSQLiteAndRemapsForeignPrimaryKeys() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, OfflineDb::class.java).build()
        try {
            val dao = db.vaultBackupDao()
            val target = Workspace.Local("reader")
            val mac = Workspace.Mac("source")
            val books = listOf(VaultNovelEntity("shared", title = "原书"), VaultNovelEntity("old", title = "旧工作区"))
            dao.insertNovel(books)
            val oldDraft = LocalStateEntity("gw:12:local:reader:draft:3:old", "\"留存\"", 1)
            dao.insertStates(listOf(LocalStateEntity("vault.owner.shared", mac.ownerKey, 1),
                LocalStateEntity("vault.owner.old", target.ownerKey, 1), oldDraft))
            dao.insertSession(listOf(VaultSessionEntity("shared", "s", "desktop", headMsgId = "m")))
            dao.insertMessage(listOf(VaultMessageEntity("shared", "s", "m", text = "故事")))
            val store = RoomBackupStore(dao, VaultBlobStore(context))
            val incoming = store.snapshot(mac)
            val injected = IllegalStateException("before commit")
            try {
                store.replace(target, incoming) {
                    assertTrue(dao.ownedNovels(target.ownerKey).single().bookId != "old")
                    throw injected
                }
                throw AssertionError("Expected rollback")
            } catch (failure: IllegalStateException) {
                assertTrue(failure === injected)
            }
            assertEquals(listOf(books.last()), dao.ownedNovels(target.ownerKey))
            assertEquals(listOf(oldDraft), dao.states(listOf(oldDraft.stateKey)))
            store.replace(target, incoming) {}
            val id = dao.ownedNovels(target.ownerKey).single().bookId
            assertTrue(id != "shared")
            assertEquals("local", dao.readSession(id).single().source)
            assertEquals("故事", dao.readMessage(id).single().text)
            assertTrue(dao.states(listOf(oldDraft.stateKey)).isEmpty())
            assertEquals(incoming, store.snapshot(mac))
        } finally {
            db.close()
        }
    }

    private fun openDatabase(name: String) = Room.databaseBuilder(context, OfflineDb::class.java, name)
        .addMigrations(*allMigrations).build()

    @Test
    fun migrate2To3PreservesExistingTablesAndCreatesAllVaultTables() = runBlocking {
        val name = "migration-" + UUID.randomUUID() + ".db"
        try {
            helper.createDatabase(name, 2).use { db ->
                db.execSQL("INSERT INTO cached_payloads VALUES ('chapter', '旧缓存', 10)")
                db.execSQL("INSERT INTO local_state VALUES ('draft', '未发送', 20)")
            }
            helper.runMigrationsAndValidate(name, 3, true, OfflineDb.MIGRATION_2_3).close()
            val db = openDatabase(name)
            try {
                assertEquals(CachedPayloadEntity("chapter", "旧缓存", 10), db.cacheDao().get("chapter"))
                assertEquals(LocalStateEntity("draft", "未发送", 20), db.localStateDao().get("draft"))
                exerciseVault(db.vaultDao())
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun migrate1To3EndToEnd() = runBlocking {
        val name = "migration-" + UUID.randomUUID() + ".db"
        try {
            helper.createDatabase(name, 1).use { db ->
                db.execSQL("INSERT INTO cached_payloads VALUES ('session', '历史', 11)")
            }
            helper.runMigrationsAndValidate(name, 3, true, OfflineDb.MIGRATION_1_2, OfflineDb.MIGRATION_2_3).close()
            val db = openDatabase(name)
            try {
                assertEquals(CachedPayloadEntity("session", "历史", 11), db.cacheDao().get("session"))
                val state = LocalStateEntity("draft", "新草稿", 12)
                db.localStateDao().put(state)
                assertEquals(state, db.localStateDao().get("draft"))
                exerciseVault(db.vaultDao())
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test fun migrate3To4() {
        val name = "migration-${UUID.randomUUID()}.db"
        try {
            helper.createDatabase(name, 3).use { db ->
                db.execSQL("INSERT INTO vault_archive_snapshots VALUES ('book','rev',1,3,'files','save','op','parent','m','[]','android',42)")
            }
            helper.runMigrationsAndValidate(name, 4, true, OfflineDb.MIGRATION_3_4).use { db ->
                db.query("SELECT filesJson, isHead, envelopeJson, coveredTurnsJson FROM vault_archive_snapshots").use {
                    assertTrue(it.moveToFirst())
                    assertEquals("files", it.getString(0))
                    assertEquals(1, it.getInt(1))
                    assertEquals("", it.getString(2))
                    assertEquals("[]", it.getString(3))
                }
            }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun migrate1To4() {
        val name = "migration-${UUID.randomUUID()}.db"
        try {
            helper.createDatabase(name, 1).use { it.execSQL("INSERT INTO cached_payloads VALUES ('old','正文',1)") }
            helper.runMigrationsAndValidate(name, 4, true, OfflineDb.MIGRATION_1_2, OfflineDb.MIGRATION_2_3,
                OfflineDb.MIGRATION_3_4).use { db ->
                db.query("SELECT json FROM cached_payloads WHERE cacheKey='old'").use {
                    assertTrue(it.moveToFirst())
                    assertEquals("正文", it.getString(0))
                }
            }
        } finally { context.deleteDatabase(name) }
    }

    private val allMigrations = arrayOf(
        OfflineDb.MIGRATION_1_2, OfflineDb.MIGRATION_2_3, OfflineDb.MIGRATION_3_4,
        OfflineDb.MIGRATION_4_5, OfflineDb.MIGRATION_5_6, OfflineDb.MIGRATION_6_7, OfflineDb.MIGRATION_7_8, OfflineDb.MIGRATION_8_9,
        OfflineDb.MIGRATION_9_10,
    )

    @Test fun coreMigrationPreservesSnapshotsAndEnforcesAllCascadeParents() {
        for (version in 1..9) {
            val name = "core-" + UUID.randomUUID() + ".db"
            try {
                helper.createDatabase(name, version).use { db ->
                    db.execSQL("INSERT INTO cached_payloads VALUES ('key','old',1)")
                    if (version == 9) seedCoreParents(db)
                }
                helper.runMigrationsAndValidate(name, 10, true, *allMigrations).use { db ->
                    db.execSQL("PRAGMA foreign_keys=ON")
                    db.query("SELECT json FROM cached_payloads").use { assertTrue(it.moveToFirst()); assertEquals("old", it.getString(0)) }
                    if (version == 9) exerciseCoreConstraints(db)
                }
            } finally { context.deleteDatabase(name) }
        }
    }

    @Test fun coreBackupMergeRemapsAndSameIdReplaceRollsBackInRoom() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, OfflineDb::class.java).build()
        try {
            val source = Workspace.Local("source")
            val target = Workspace.Local("target")
            val dao = db.vaultBackupDao()
            val events = db.vaultCoreEventDao()
            val store = RoomBackupStore(dao, VaultBlobStore(context), episodeDao = db.vaultEpisodeDao(), coreDao = events)
            val node = VaultMessageEntity("same", "s", "a", role = "assistant", text = "开场")
            dao.insertNovel(listOf(VaultNovelEntity("same")))
            dao.insertStates(listOf(LocalStateEntity("vault.owner.same", source.ownerKey, 1)))
            dao.insertSession(listOf(VaultSessionEntity("same", "s", "local", headMsgId = "a")))
            dao.insertMessage(listOf(node))
            val event = VaultCoreEventEntity(source.ownerKey, "same", "s", "manual", "a", null, null,
                EpisodeTree.hash(listOf(node)), 1, 0, CoreFactCategory.RELATION, "relation", CoreEventOp.UPSERT,
                CoreEventOrigin.MANUAL, CoreEventStatus.ACTIVE, Json.encodeToString(CoreEventPayload(text = "留存")), 1, 1)
            events.insert(listOf(event))
            val original = store.snapshot(source)
            store.restore(target, original, BackupRestoreMode.MERGE) {}
            val newId = dao.ownedBookIds(target.ownerKey).single()
            assertTrue(newId != "same")
            assertEquals(event.copy(ownerKey = target.ownerKey, bookId = newId), events.events(target.ownerKey, newId, "s").single())
            val merged = store.snapshot(target)
            val replacement = original.copy(books = original.books.map { book ->
                book.copy(coreEvents = book.coreEvents.map { it.copy(payload = CoreEventPayload(text = "替换")) })
            })
            val injected = IllegalStateException("before commit")
            val failed = runCatching { store.replace(source, replacement) {
                assertTrue("替换" in events.events(source.ownerKey, "same", "s").single().payloadJson.orEmpty())
                throw injected
            } }
            assertTrue(failed.exceptionOrNull() === injected)
            assertEquals(original, store.snapshot(source))
            store.replace(source, replacement) {}
            assertEquals(replacement, store.snapshot(source))
            assertEquals(merged, store.snapshot(target))
        } finally {
            db.close()
        }
    }

    @Test fun freshRoomRollsBackPublicationAfterSecondEventFails() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, OfflineDb::class.java).build()
        try {
            val ws = com.ye.zhijiantheater.data.workspace.WorkspaceHolder(Workspace.Local("test"))
            val key = SessionScopeKey(ws.ownerKey(), "b", "s")
            val books = db.vaultDao()
            val episodes = db.vaultEpisodeDao()
            val replay = db.vaultPromptReplayDao()
            val eventDao = db.vaultCoreEventDao()
            val tx = VaultTransactionRunner { block -> db.withTransaction { block() } }
            val gate = SessionExecutionGate()
            val core = CoreMemoryStore(eventDao, books, episodes, replay, tx, ws, gate)
            val store = EpisodeCardStore(episodes, books, replay, tx, core, gate)
            val nodes = listOf(VaultMessageEntity("b", "s", "u", role = "user", text = "开门"),
                VaultMessageEntity("b", "s", "a", parentId = "u", role = "assistant", text = "到场"))
            books.upsertNovel(VaultNovelEntity("b"))
            books.putVaultState(LocalStateEntity("vault.owner.b", ws.ownerKey(), 1))
            books.upsertSession(VaultSessionEntity("b", "s", "local", headMsgId = "a"))
            books.upsertMessages(nodes)
            val row = VaultEpisodeEntity(ws.ownerKey(), "b", "s", "c", "u", "a", EpisodeTree.hash(nodes), 1,
                EpisodeStatus.DISPATCHED, 1, claimToken = "token")
            episodes.occupy(row)
            val output = CoreMemoryWireParser.parse("""{"title":"门","time":null,"place":null,"summary":"开门","keywords":["门"],""" +
                """"openThreads":[],"evidence":[{"floor":1,"quote":"开门"}],"coreOps":[""" +
                """{"category":"RELATION","op":"UPSERT","floor":1,"quote":"开门","text":"和好"},""" +
                """{"category":"STOP_POINT","op":"UPSERT","floor":2,"quote":"到场","text":"到场"}]}""", nodes, "", emptyMap())
            assertEquals(2, output.operations.size)
            db.openHelper.writableDatabase.execSQL("CREATE TRIGGER fail_second BEFORE INSERT ON vault_core_events WHEN NEW.opIndex=1 " +
                "BEGIN SELECT RAISE(ABORT,'event failure'); END")
            assertTrue(runCatching { tx.run { store.publish(key, row, output, CoreMemorySnapshot().input()) } }.isFailure)
            assertEquals(row, episodes.find(key.owner, "b", "s", "c"))
            assertTrue(episodes.vocabulary(key.owner, "b", "s").isEmpty() && eventDao.events(key.owner, "b", "s").isEmpty())
            assertTrue(eventDao.inputs(key.owner, "b", "s").isEmpty())
            assertTrue(runCatching { core.editContext(key.copy(owner = "local:foreign"), "relation") }.isFailure)
        } finally { db.close() }
    }

    private fun seedCoreParents(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        val ids = mapOf("ownerKey" to "'o'", "bookId" to "'b'", "sessionId" to "'s'", "msgId" to "'a'", "cardId" to "'c'",
            "startUserId" to "'a'", "endAssistantId" to "'a'", "status" to "'READY'", "frozenSystemPrompt" to "'frozen'")
        for (table in listOf("vault_novels", "vault_sessions", "vault_messages", "vault_episodes", "vault_episode_keywords",
            "vault_archive_snapshots", "vault_prompt_sessions", "vault_prompt_turn_snapshots", "vault_prompt_draft_snapshots")) {
            val fields = mutableMapOf<String, String>()
            db.query("PRAGMA table_info($table)").use { c ->
                while (c.moveToNext()) {
                    val key = c.getString(1)
                    fields[key] = ids[key] ?: if (c.getString(2) == "TEXT") "''" else "0"
                }
            }
            db.execSQL("INSERT INTO $table (${fields.keys.joinToString()}) VALUES (${fields.values.joinToString()})")
        }
    }

    private fun exerciseCoreConstraints(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        fun scalar(sql: String) = db.query(sql).use { check(it.moveToFirst()); it.getString(0) }
        assertEquals("0", scalar("SELECT extractRevision FROM vault_episodes"))
        assertEquals("frozen", scalar("SELECT frozenSystemPrompt FROM vault_prompt_sessions"))
        for (t in listOf("turn", "draft")) {
            assertEquals("", scalar("SELECT injectedCoreStateHash || renderedPromptPartsJson FROM vault_prompt_${t}_snapshots"))
        }
        fun insert(id: String, msg: String, card: String, seq: Int) {
            val origin = if (card == "NULL") "MANUAL" else "AUTO"
            db.execSQL("INSERT INTO vault_core_events VALUES ('o','b','s',? ,?,$card,NULL,'hash',?,0,'RELATION'," +
                "'relation','UPSERT',?,'ACTIVE',NULL,1,1)", arrayOf(id, msg, seq, origin))
        }
        insert("manual", "a", "NULL", 1)
        insert("auto", "a", "'c'", 2)
        assertTrue(runCatching { insert("orphan", "absent", "NULL", 3) }.isFailure)
        assertTrue(runCatching { insert("orphan", "a", "'absent'", 3) }.isFailure)
        assertTrue(runCatching { insert("duplicate", "a", "NULL", 1) }.isFailure)
        db.execSQL("INSERT INTO vault_episode_core_inputs VALUES ('o','b','s','c','manual')")
        db.execSQL("UPDATE vault_episodes SET status='USER_DELETED'")
        assertEquals("2", scalar("SELECT count(*) FROM vault_core_events"))
        for (parent in listOf("vault_episodes", "vault_messages", "vault_sessions", "vault_novels")) {
            db.execSQL("SAVEPOINT parents")
            db.execSQL("DELETE FROM $parent")
            assertEquals(if (parent == "vault_episodes") "1" else "0", scalar("SELECT count(*) FROM vault_core_events"))
            assertEquals("0", scalar("SELECT count(*) FROM vault_episode_core_inputs"))
            db.execSQL("ROLLBACK TO parents")
            db.execSQL("RELEASE parents")
        }
        db.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
    }

    @Test fun migrate8To9PreservesArchiveAndInstallsEpisodeCascades() {
        val name = "episode-" + UUID.randomUUID() + ".db"
        try {
            helper.createDatabase(name, 8).use { db ->
                // Populate required v8 columns by their actual SQLite types, overriding the story identifiers.
                fun seed(table: String, values: Map<String, String>) {
                    val fields = mutableMapOf<String, String>()
                    db.query("PRAGMA table_info($table)").use { c ->
                        while (c.moveToNext()) {
                            val key = c.getString(1)
                            fields[key] = values[key] ?: if (c.getString(2) == "TEXT") "''" else "0"
                        }
                    }
                    db.execSQL("INSERT INTO $table (${fields.keys.joinToString()}) VALUES (${fields.values.joinToString()})")
                }
                val ids = mapOf("bookId" to "'b'", "sessionId" to "'s'")
                seed("vault_novels", ids + ("archiveRev" to "'rev'"))
                seed("vault_sessions", ids)
                seed("vault_messages", ids + ("msgId" to "'u'"))
                seed("vault_messages", ids + ("msgId" to "'a'") + ("parentId" to "'u'"))
                seed("vault_archive_snapshots", ids + ("rev" to "'rev'") + ("filesJson" to "'original'"))
                seed("vault_turn_drafts", ids)
            }
            helper.runMigrationsAndValidate(name, 9, true, OfflineDb.MIGRATION_8_9).use { db ->
                fun value(sql: String) = db.query(sql).use { c ->
                    check(c.moveToFirst())
                    c.getString(0)
                }
                assertEquals("rev", value("SELECT archiveRev FROM vault_novels"))
                assertEquals("original", value("SELECT filesJson FROM vault_archive_snapshots"))
                assertEquals("0", value("SELECT historyEpoch FROM vault_sessions"))
                assertEquals("-1", value("SELECT expectedHistoryEpoch FROM vault_turn_drafts"))
                assertEquals("2", value("SELECT COUNT(*) FROM vault_messages"))
                db.execSQL("PRAGMA foreign_keys=ON")
                db.execSQL("""INSERT INTO vault_episodes VALUES ('o','b','s','c','u','a','hash',1,'READY',0,NULL,NULL,0,NULL)""")
                db.execSQL("INSERT INTO vault_episode_keywords VALUES ('o','b','s','c','沈舟')")
                db.execSQL("DELETE FROM vault_messages WHERE msgId='a'")
                assertEquals("0", value("SELECT COUNT(*) FROM vault_episode_keywords"))
                assertEquals("0", value("SELECT COUNT(*) FROM vault_episodes"))
                db.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
            }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun migrate7To8PreservesPersonasAndAllowsCrossOwnerSharedIds() = runBlocking {
        val name = "migration-${UUID.randomUUID()}.db"
        try {
            helper.createDatabase(name, 7).use { db ->
                db.execSQL(
                    """INSERT INTO vault_player_personas VALUES (
                        'mask1','local:a','旅人','夜行','TA','背景','','',1,10,20)""",
                )
                db.execSQL(
                    """INSERT INTO vault_book_persona_bindings VALUES (
                        'book1','local:a','specific','mask1',30)""",
                )
            }
            helper.runMigrationsAndValidate(name, 8, true, OfflineDb.MIGRATION_7_8).close()
            withDatabase(name) { db ->
                val dao = db.vaultPersonaDao()
                assertEquals("旅人", dao.findPersona("local:a", "mask1")?.displayName)
                assertEquals("mask1", dao.binding("local:a", "book1")?.personaId)
                dao.savePersona(
                    VaultPlayerPersonaEntity("mask1", "local:b", "异客", "", "", "", "", "", true, 40, 50),
                )
                dao.saveBinding(VaultBookPersonaBindingEntity("book1", "local:b", "specific", "mask1", 60))
                assertEquals("旅人", dao.findPersona("local:a", "mask1")?.displayName)
                assertEquals("异客", dao.findPersona("local:b", "mask1")?.displayName)
                assertEquals(30L, dao.binding("local:a", "book1")?.updatedAtMs)
                assertEquals(60L, dao.binding("local:b", "book1")?.updatedAtMs)
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test fun migrate4To5RetainsOldLoreWithCompatibleDefaults() = runBlocking {
        val name = "migration-${UUID.randomUUID()}.db"
        try {
            helper.createDatabase(name, 4).use { db ->
                db.execSQL("""INSERT INTO vault_lore_entries VALUES (
                    'book','legacy','','','',0,1,5,'[]','[]','[]',1,1,'','旧设定','','',0)""")
            }
            helper.runMigrationsAndValidate(name, 5, true, OfflineDb.MIGRATION_4_5).close()
            withDatabase(name) { db ->
                assertEquals(VaultLoreEntryEntity("book", "legacy", minStage = 1, maxStage = 5, content = "旧设定"),
                    db.vaultDao().findLoreEntry("book", "legacy"))
                exerciseCardTables(db)
            }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun migrateEachSupportedVersionTo6KeepsCachedContentAndSupportsDraftRecovery() = runBlocking {
        for (version in 1..5) {
            val name = "migration-${UUID.randomUUID()}.db"
            try {
                helper.createDatabase(name, version).use { db ->
                    db.execSQL("INSERT INTO cached_payloads VALUES ('legacy','旧正文',17)")
                    if (version >= 2) db.execSQL("INSERT INTO local_state VALUES ('draft','未发草稿',23)")
                }
                helper.runMigrationsAndValidate(name, 6, true, *allMigrations).close()
                withDatabase(name) { db ->
                    assertEquals(CachedPayloadEntity("legacy", "旧正文", 17), db.cacheDao().get("legacy"))
                    if (version >= 2) assertEquals(LocalStateEntity("draft", "未发草稿", 23), db.localStateDao().get("draft"))
                    exerciseCardTables(db)
                }
            } finally { context.deleteDatabase(name) }
        }
    }

    private suspend fun withDatabase(name: String, block: suspend (OfflineDb) -> Unit) {
        val db = openDatabase(name)
        try { block(db) } finally { db.close() }
    }

    @Test fun migrate5To6RetainsInterruptedDraftAndReadsAndWritesAllReplayTables() = runBlocking {
        val name = "migration-${UUID.randomUUID()}.db"
        try {
            helper.createDatabase(name, 5).use { db ->
                db.execSQL("""INSERT INTO vault_turn_drafts VALUES (
                    'owner','book','local_s','req','turn',2,3,'normal','','','','u','a','旧输入','留存正文','model','INTERRUPTED','',17)""")
            }
            helper.runMigrationsAndValidate(name, 6, true, OfflineDb.MIGRATION_5_6).close()
            withDatabase(name) { db ->
                val old = requireNotNull(db.vaultM2Dao().findDraft("owner", "book", "local_s", "req"))
                assertEquals("留存正文", old.partialText)
                assertEquals(2, old.attempt)
                assertEquals(listOf("local_s"), db.vaultM2Dao().listActiveDraftSessionIds("book"))
                val replay = db.vaultPromptReplayDao()
                val session = VaultPromptSessionEntity("owner", "book", "local_s", 1, "system", "人设", "sha", "rev1", 20)
                val turn = VaultPromptTurnSnapshotEntity("owner", "book", "local_s", "a", "u", 1, "渲染正文", "[]", "u", "rev2", 20)
                val draft = VaultPromptDraftSnapshotEntity("owner", "book", "local_s", "req", 1, "system", "人设", "sha",
                    "rev1", "u", "渲染正文", "[]", "u", "rev2", 20, appliedNotesCount = 2)
                replay.upsertPromptSession(session)
                replay.upsertTurnSnapshot(turn)
                replay.upsertDraftSnapshot(draft)
                assertEquals(session, replay.findPromptSession("owner", "book", "local_s"))
                assertEquals(listOf(turn), replay.listTurnSnapshots("owner", "book", "local_s"))
                assertEquals(draft, replay.findDraftSnapshot("owner", "book", "local_s", "req"))
                assertEquals(old, db.vaultM2Dao().findDraft("owner", "book", "local_s", "req"))
            }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun replayCleanupFailureRollsBackPromotionAndHeldWatermarks() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, OfflineDb::class.java).build()
        try {
            val dao = db.vaultDao()
            dao.upsertNovel(VaultNovelEntity("book"))
            val promote = "local_000000000001"
            val blocked = "local_000000000002"
            val remote = "app_remote"
            val mark = VaultPushWatermark(remote, "", "", false, "", 0)
            fun watermark(sid: String) = LocalStateEntity(VaultPushLogic.sessionPrefix("book") + sid, Json.encodeToString(mark), 17)
            for (sid in listOf(promote, blocked)) {
                dao.upsertSession(VaultSessionEntity("book", sid, source = "local"))
                dao.putVaultState(watermark(sid))
            }
            dao.upsertSession(VaultSessionEntity("book", remote, source = "app"))
            val draft = VaultTurnDraftEntity(
                ownerKey = "owner", bookId = "book", sessionId = blocked, requestId = "req", turnId = "turn",
                attempt = 1, seq = 0, mode = "normal", targetMsgId = "", targetUserMsgId = "", expectedHeadMsgId = "",
                preallocUserMsgId = "u", preallocAssistantMsgId = "a", userText = "输入", partialText = "",
                model = "model", status = "INTERRUPTED", errorReason = "", updatedAtMs = 17,
            )
            db.vaultM2Dao().upsertDraft(draft)
            val replay = db.vaultPromptReplayDao()
            val prompt = VaultPromptSessionEntity("owner", "book", promote, 1, "system", "人设", "sha", "rev", 20)
            replay.upsertPromptSession(prompt)
            val sql = db.openHelper.writableDatabase
            sql.execSQL("""CREATE TRIGGER abort_cleanup BEFORE DELETE ON vault_prompt_sessions
                BEGIN SELECT RAISE(ABORT, 'abort prompt cleanup'); END""")
            val runner = VaultTransactionRunner { block -> db.withTransaction { block() } }
            val store = RoomVaultStore(dao, replay, runner, db.vaultM2Dao())
            val failure = runCatching { store.commitWithPromotions("book", null, emptyList(), setOf(remote), "owner") }.exceptionOrNull()
            assertTrue(failure is android.database.sqlite.SQLiteException)
            assertEquals(setOf(promote, blocked, remote), dao.listSessions("book").map { it.sessionId }.toSet())
            assertEquals(watermark(promote), dao.vaultState(watermark(promote).stateKey))
            assertEquals(watermark(blocked), dao.vaultState(watermark(blocked).stateKey))
            assertEquals(prompt, replay.findPromptSession("owner", "book", promote))
            sql.execSQL("DROP TRIGGER abort_cleanup")
            val committed = store.commitWithPromotions("book", null, emptyList(), setOf(remote), "owner")
            assertEquals(promote, committed.promotedSessions.single().localSessionId)
            assertEquals(watermark(blocked), dao.vaultState(watermark(blocked).stateKey))
            assertNull(replay.findPromptSession("owner", "book", promote))
        } finally { db.close() }
    }

    private suspend fun exerciseCardTables(db: OfflineDb) {
        val dao = db.vaultM2Dao()
        val card = VaultCharacterCardEntity("book", "json", "2.0", "sha", "作者", "[]", "[]", "{}", 20)
        val draft = VaultTurnDraftEntity(
            ownerKey = "local:test", bookId = "book", sessionId = "local_s", requestId = "req",
            turnId = "turn", attempt = 1, seq = 3, mode = "normal", targetMsgId = "", targetUserMsgId = "",
            expectedHeadMsgId = "", preallocUserMsgId = "u", preallocAssistantMsgId = "a", userText = "输入",
            partialText = "留存正文", model = "relay", status = "STREAMING", errorReason = "", updatedAtMs = 12,
        )
        dao.insertCard(card)
        dao.upsertDraft(draft)
        assertEquals(card, dao.findCard("book"))
        assertEquals(draft, dao.findActiveDraft("local:test", "book", "local_s"))
        assertEquals(1, dao.markStreamingDraftsInterruptedOnStartup("local:test", 14))
        val interrupted = requireNotNull(dao.findDraft("local:test", "book", "local_s", "req"))
        assertEquals("INTERRUPTED", interrupted.status)
        assertEquals("留存正文", interrupted.partialText)
        assertEquals(listOf(interrupted), dao.listInterruptedOrStreamingDrafts("local:test"))
        assertEquals(1, dao.claimDraftAttempt("local:test", "book", "local_s", "req", 1, false, 15))
        assertEquals(0, dao.claimDraftAttempt("local:test", "book", "local_s", "req", 1, true, 16))
        assertEquals(0, dao.updateDraftProgress("local:test", "book", "local_s", "req", 1, 6, "旧帧", "STREAMING", "", 17))
        dao.deleteCardAndDraftsForBook("book")
        assertNull(dao.findCard("book"))
        assertNull(dao.findDraft("local:test", "book", "local_s", "req"))
    }

    @Test fun conflictingAssetRollsBackTheWholeImportedBook() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, OfflineDb::class.java).build()
        try {
            val dao = db.vaultM2Dao()
            val book = VaultNovelEntity("imported", title = "卡片")
            val card = VaultCharacterCardEntity(book.bookId, "json", "2.0", "sha", "作者", "[]", "[]", "{}", 20)
            val owner = LocalStateEntity("vault.owner.imported", "local:test", 1)
            val session = VaultSessionEntity(book.bookId, "local_s", headMsgId = "g")
            val opening = VaultMessageEntity(book.bookId, session.sessionId, "g", role = "assistant", text = "序章")
            val snapshot = VaultArchiveSnapshotEntity(book.bookId, "rev", isHead = true)
            val lore = VaultLoreEntryEntity(book.bookId, "lore", content = "设定")
            val asset = VaultAssetEntity(book.bookId, "cover", fileParam = "cover.jpg")
            try {
                dao.insertImportedCardBook(owner, book, card, listOf(lore), snapshot, session, opening, listOf(asset, asset))
                org.junit.Assert.fail("重复资产键必须回滚导卡事务")
            } catch (expected: android.database.sqlite.SQLiteConstraintException) {
                assertNull(dao.findCard(book.bookId))
                assertNull(dao.owner(book.bookId))
                assertNull(db.vaultDao().findNovel(book.bookId))
                assertNull(dao.session(book.bookId, session.sessionId))
                assertNull(db.vaultDao().currentArchiveSnapshot(book.bookId))
                assertTrue(db.vaultDao().listLoreEntries(book.bookId).isEmpty())
                assertTrue(db.vaultDao().listMessages(book.bookId, session.sessionId).isEmpty())
                assertTrue(db.vaultDao().listAssets(book.bookId).isEmpty())
            }
        } finally { db.close() }
    }

    private suspend fun exerciseVault(dao: VaultDao) {
        val book = VaultNovelEntity("book", legacyProjectId = "project", title = "小说", lastUpdatedMs = 99)
        val other = book.copy(bookId = "other", legacyProjectId = "else", lastUpdatedMs = 1)
        dao.upsertNovel(other)
        dao.upsertNovel(book.copy(title = "旧名"))
        dao.upsertNovel(book)
        assertEquals(listOf(book, other), dao.listNovels())
        assertEquals(book, dao.findNovelByLegacyProjectId("project"))

        val lore = VaultLoreEntryEntity(book.bookId, "lore", content = "世界书")
        dao.upsertLoreEntries(listOf(lore.copy(content = ""), lore.copy(entryId = "removed"), lore.copy(bookId = "other")))
        dao.upsertLoreEntries(listOf(lore))
        dao.pruneLoreEntries(book.bookId, setOf(lore.entryId))
        assertEquals(lore, dao.findLoreEntry(book.bookId, lore.entryId))
        assertEquals(listOf(lore), dao.listLoreEntries(book.bookId))
        dao.pruneLoreEntries(book.bookId, emptySet())
        assertEquals(emptyList<VaultLoreEntryEntity>(), dao.listLoreEntries(book.bookId))
        dao.upsertLoreEntries(listOf(lore))

        val session = VaultSessionEntity(book.bookId, "session", title = "章节")
        val first = VaultMessageEntity(book.bookId, session.sessionId, "m1", orderIndex = 0, text = "旧句")
        val second = first.copy(msgId = "m2", orderIndex = 1, parentId = "m1", sourceDevice = "mac", tombstone = true)
        dao.replaceSessionMessages(session.copy(title = ""), listOf(first.copy(msgId = "removed")))
        dao.replaceSessionMessages(session, listOf(second, first))
        assertEquals(listOf(session), dao.listSessions(book.bookId))
        assertEquals(listOf(first, second), dao.listMessages(book.bookId, session.sessionId))

        val removed = session.copy(sessionId = "removed")
        dao.replaceSessionMessages(removed, listOf(first.copy(sessionId = removed.sessionId)))
        dao.replaceSessionMessages(removed.copy(bookId = other.bookId),
            listOf(first.copy(bookId = other.bookId, sessionId = removed.sessionId)))
        dao.commitBundle(book.bookId, null, emptyList(), setOf(session.sessionId), "gateway")
        assertEquals(listOf(session), dao.listSessions(book.bookId))
        assertTrue(dao.listMessages(book.bookId, removed.sessionId).isEmpty())
        assertEquals(listOf(first, second), dao.listMessages(book.bookId, session.sessionId))
        assertEquals(1, dao.listMessages(other.bookId, removed.sessionId).size)

        val base = VaultArchiveSnapshotEntity(book.bookId, "base", createdAtMs = 1, filesJson = """{"record.md":"历史"}""")
        val next = base.copy(rev = "next", parentRev = "base", createdAtMs = 2)
        dao.putArchiveSnapshotAsHead(base)
        dao.putArchiveSnapshotAsHead(next)
        dao.putArchiveHistory(listOf(next.copy(filesJson = "{}")))
        assertEquals(next.copy(isHead = true), dao.currentArchiveSnapshot(book.bookId))
        assertEquals(listOf(next.copy(isHead = true), base), dao.listArchiveSnapshots(book.bookId))

        val image = VaultAssetEntity(book.bookId, "cover", fileParam = "cover.png", sha256 = "a".repeat(64))
        val otherImage = image.copy(bookId = "other")
        dao.upsertAssets(listOf(image, image.copy(assetKey = "removed"), otherImage))
        dao.pruneAssets(book.bookId, setOf(image.assetKey))
        assertEquals(0, dao.updateLocalReady(book.bookId, image.assetKey, "b".repeat(64), true))
        assertEquals(1, dao.updateLocalReady(book.bookId, image.assetKey, image.sha256, true))
        val ready = image.copy(localReady = true)
        assertEquals(ready, dao.findAssetForLegacyFile("project", image.fileParam))
        assertEquals(listOf(ready), dao.listAssets(book.bookId))
        assertEquals(setOf(image.sha256), dao.referencedSha256s())
        dao.pruneAssets(book.bookId, emptySet())
        assertNull(dao.findAssetForLegacyFile("project", image.fileParam))
        dao.upsertAssets(listOf(ready))

        val keys = listOf("vault.fork.book", "vault.push.session.book.local_1", "vault.lore.book.local_2", "vault.owner.book")
        val otherKey = LocalStateEntity("vault.push.session.book2.local_1", "保留", 1)
        keys.forEach { dao.putVaultState(LocalStateEntity(it, "清理", 1)) }
        dao.putVaultState(otherKey)
        dao.deleteBook(book.bookId)
        keys.forEach { assertNull(dao.vaultState(it)) }
        assertEquals(otherKey, dao.vaultState(otherKey.stateKey))
        assertNull(dao.findNovel(book.bookId))
        assertEquals(emptyList<VaultLoreEntryEntity>(), dao.listLoreEntries(book.bookId))
        assertEquals(emptyList<VaultSessionEntity>(), dao.listSessions(book.bookId))
        assertEquals(emptyList<VaultMessageEntity>(), dao.listMessages(book.bookId, session.sessionId))
        assertNull(dao.currentArchiveSnapshot(book.bookId))
        assertEquals(emptyList<VaultArchiveSnapshotEntity>(), dao.listArchiveSnapshots(book.bookId))
        assertEquals(emptyList<VaultAssetEntity>(), dao.listAssets(book.bookId))
        assertEquals(other, dao.findNovel(other.bookId))
        assertEquals(otherImage, dao.findAssetForLegacyFile("else", image.fileParam))
        assertEquals(lore.copy(bookId = "other"), dao.findLoreEntry("other", lore.entryId))
    }

    @Test
    fun pruneOlderThanAndNewestKeysRangeScanOnRealSqlite() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, OfflineDb::class.java).build()
        try {
            val dao = db.cacheDao()
            val cutoff = 100L
            val old = CachedPayloadEntity("p:old/end", "{}", cutoff - 1)
            val survivors = listOf(
                CachedPayloadEntity("p:a/end", "{}", cutoff),
                CachedPayloadEntity("p:b/end", "{}", 120L),
                CachedPayloadEntity("p:c/end", "{}", 110L),
                CachedPayloadEntity("p:d/else", "{}", 130L),
                CachedPayloadEntity("p9/end", "{}", 140L),
                CachedPayloadEntity("p;/end", "{}", 150L),
                CachedPayloadEntity("p;", "{}", 160L),
                CachedPayloadEntity("p:", "{}", 170L),
            )
            dao.putAll(survivors + old)
            val day = 86_400_000L
            val now = 31 * day
            val oldA = CachedPayloadEntity("gw:1:a:chapter", "{}", now - 31 * day)
            val retained = listOf(oldA.copy(cacheKey = "gw:1:a:boundary", updatedAt = now - 30 * day),
                oldA.copy(cacheKey = "gw:1:a:bootstrap"), oldA.copy(cacheKey = "gw:1:b:bootstrap"),
                oldA.copy(cacheKey = "gw:1:b:chapter"), oldA.copy(cacheKey = "bootstrap"))
            dao.putAll(retained + oldA)
            dao.pruneOlderThanInRange(now - 30 * day, "gw:1:a:", "gw:1:a;", "gw:1:a:bootstrap")
            assertNull(dao.get(oldA.cacheKey))
            assertEquals(old, dao.get(old.cacheKey))
            dao.pruneLegacyOlderThan(cutoff)
            retained.forEach { assertEquals(it, dao.get(it.cacheKey)) }
            assertNull(dao.get(old.cacheKey))
            survivors.forEach { assertEquals(it, dao.get(it.cacheKey)) }
            assertEquals(listOf("p:b/end", "p:c/end", "p:a/end"), dao.newestKeys("p:", "p;", "/end"))
            assertEquals(listOf("p:", "p:d/else", "p:b/end", "p:c/end", "p:a/end"), dao.newestKeys("p:", "p;", ""))
        } finally {
            db.close()
        }
    }
}
