package com.ye.zhijiantheater.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Entity(tableName = "cached_payloads")
data class CachedPayloadEntity(
    @PrimaryKey val cacheKey: String,
    val json: String,
    val updatedAt: Long,
)

@Dao
interface CacheDao {
    @Query("SELECT * FROM cached_payloads WHERE cacheKey = :key LIMIT 1")
    suspend fun get(key: String): CachedPayloadEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(entity: CachedPayloadEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putAll(entities: List<CachedPayloadEntity>)

    @Query("""SELECT cacheKey FROM cached_payloads
        WHERE cacheKey >= :prefix AND cacheKey < :prefixEnd
        AND (:suffix = '' OR substr(cacheKey, -length(:suffix)) = :suffix)
        ORDER BY updatedAt DESC, cacheKey DESC""")
    suspend fun newestKeys(prefix: String, prefixEnd: String, suffix: String): List<String>

    @Query("""DELETE FROM cached_payloads WHERE updatedAt < :cutoffMs AND cacheKey >= :prefix
        AND cacheKey < :prefixEnd AND cacheKey != :bootstrapKey""")
    suspend fun pruneOlderThanInRange(cutoffMs: Long, prefix: String, prefixEnd: String, bootstrapKey: String)

    @Query("DELETE FROM cached_payloads WHERE updatedAt < :cutoffMs AND cacheKey != 'bootstrap' AND cacheKey NOT GLOB 'gw:*'")
    suspend fun pruneLegacyOlderThan(cutoffMs: Long)
}

@Entity(tableName = "local_state")
data class LocalStateEntity(
    @PrimaryKey val stateKey: String,
    val json: String,
    val updatedAt: Long,
)

@Dao
interface LocalStateDao {
    @Query("SELECT * FROM local_state WHERE stateKey = :key LIMIT 1")
    suspend fun get(key: String): LocalStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(entity: LocalStateEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun putIfAbsent(entity: LocalStateEntity)

    @Query("DELETE FROM local_state WHERE stateKey = :key")
    suspend fun delete(key: String)
}

@Database(
    entities = [
        CachedPayloadEntity::class, LocalStateEntity::class,
        VaultNovelEntity::class, VaultLoreEntryEntity::class, VaultSessionEntity::class,
        VaultCharacterCardEntity::class, VaultTurnDraftEntity::class,
        VaultPromptSessionEntity::class, VaultPromptTurnSnapshotEntity::class, VaultPromptDraftSnapshotEntity::class,
        VaultCoreEventEntity::class, VaultEpisodeCoreInputEntity::class,
        VaultEpisodeEntity::class, VaultEpisodeKeywordEntity::class,
        VaultMessageEntity::class, VaultArchiveSnapshotEntity::class, VaultAssetEntity::class,
        VaultPlayerPersonaEntity::class, VaultBookPersonaBindingEntity::class,
    ],
    version = 10,
    exportSchema = true,
)
abstract class OfflineDb : RoomDatabase() {
    abstract fun vaultCoreEventDao(): VaultCoreEventDao
    abstract fun vaultEpisodeDao(): VaultEpisodeDao
    abstract fun cacheDao(): CacheDao
    abstract fun localStateDao(): LocalStateDao
    abstract fun vaultM2Dao(): VaultM2Dao
    abstract fun vaultBackupDao(): VaultBackupDao
    abstract fun vaultGalleryDao(): VaultGalleryDao
    abstract fun vaultPromptReplayDao(): VaultPromptReplayDao
    abstract fun vaultPersonaDao(): VaultPersonaDao
    abstract fun vaultDao(): VaultDao

    companion object {
        internal val MIGRATION_6_7_STATEMENTS = listOf(
            "CREATE TABLE IF NOT EXISTS vault_player_personas (personaId TEXT NOT NULL, " +
                "ownerKey TEXT NOT NULL, displayName TEXT NOT NULL, tagline TEXT NOT NULL, pronouns TEXT NOT NULL, " +
                "personaText TEXT NOT NULL, avatarSha256 TEXT NOT NULL, avatarPrompt TEXT NOT NULL, " +
                "isDefault INTEGER NOT NULL, createdAtMs INTEGER NOT NULL, updatedAtMs INTEGER NOT NULL, " +
                "PRIMARY KEY(personaId))",
            "CREATE INDEX IF NOT EXISTS index_vault_player_personas_ownerKey_updatedAtMs " +
                "ON vault_player_personas(ownerKey, updatedAtMs)",
            "CREATE INDEX IF NOT EXISTS index_vault_player_personas_ownerKey_isDefault " +
                "ON vault_player_personas(ownerKey, isDefault)",
            "CREATE TABLE IF NOT EXISTS vault_book_persona_bindings (bookId TEXT NOT NULL, " +
                "ownerKey TEXT NOT NULL, mode TEXT NOT NULL, personaId TEXT NOT NULL, " +
                "updatedAtMs INTEGER NOT NULL, PRIMARY KEY(bookId))",
            "CREATE INDEX IF NOT EXISTS index_vault_book_persona_bindings_ownerKey_personaId " +
                "ON vault_book_persona_bindings(ownerKey, personaId)",
        )

        val MIGRATION_6_7: Migration = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_6_7_STATEMENTS.forEach(db::execSQL)
            }
        }

        internal val MIGRATION_7_8_STATEMENTS = listOf(
            "CREATE TABLE IF NOT EXISTS `vault_player_personas_new` (`personaId` TEXT NOT NULL, " +
                "`ownerKey` TEXT NOT NULL, `displayName` TEXT NOT NULL, `tagline` TEXT NOT NULL, " +
                "`pronouns` TEXT NOT NULL, `personaText` TEXT NOT NULL, `avatarSha256` TEXT NOT NULL, " +
                "`avatarPrompt` TEXT NOT NULL, `isDefault` INTEGER NOT NULL, `createdAtMs` INTEGER NOT NULL, " +
                "`updatedAtMs` INTEGER NOT NULL, PRIMARY KEY(`ownerKey`, `personaId`))",
            "INSERT INTO `vault_player_personas_new` (`personaId`, `ownerKey`, `displayName`, `tagline`, " +
                "`pronouns`, `personaText`, `avatarSha256`, `avatarPrompt`, `isDefault`, `createdAtMs`, " +
                "`updatedAtMs`) SELECT `personaId`, `ownerKey`, `displayName`, `tagline`, `pronouns`, " +
                "`personaText`, `avatarSha256`, `avatarPrompt`, `isDefault`, `createdAtMs`, `updatedAtMs` " +
                "FROM `vault_player_personas`",
            "DROP TABLE `vault_player_personas`",
            "ALTER TABLE `vault_player_personas_new` RENAME TO `vault_player_personas`",
            "CREATE INDEX IF NOT EXISTS `index_vault_player_personas_ownerKey_updatedAtMs` " +
                "ON `vault_player_personas` (`ownerKey`, `updatedAtMs`)",
            "CREATE INDEX IF NOT EXISTS `index_vault_player_personas_ownerKey_isDefault` " +
                "ON `vault_player_personas` (`ownerKey`, `isDefault`)",
            "CREATE TABLE IF NOT EXISTS `vault_book_persona_bindings_new` (`bookId` TEXT NOT NULL, " +
                "`ownerKey` TEXT NOT NULL, `mode` TEXT NOT NULL, `personaId` TEXT NOT NULL, " +
                "`updatedAtMs` INTEGER NOT NULL, PRIMARY KEY(`ownerKey`, `bookId`))",
            "INSERT INTO `vault_book_persona_bindings_new` (`bookId`, `ownerKey`, `mode`, `personaId`, " +
                "`updatedAtMs`) SELECT `bookId`, `ownerKey`, `mode`, `personaId`, `updatedAtMs` " +
                "FROM `vault_book_persona_bindings`",
            "DROP TABLE `vault_book_persona_bindings`",
            "ALTER TABLE `vault_book_persona_bindings_new` RENAME TO `vault_book_persona_bindings`",
            "CREATE INDEX IF NOT EXISTS `index_vault_book_persona_bindings_ownerKey_personaId` " +
                "ON `vault_book_persona_bindings` (`ownerKey`, `personaId`)",
        )

        val MIGRATION_9_10: Migration = CoreMemoryMigration
        val MIGRATION_8_9: Migration = EpisodeMigration

        val MIGRATION_7_8: Migration = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_7_8_STATEMENTS.forEach(db::execSQL)
            }
        }

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `local_state` (`stateKey` TEXT NOT NULL, `json` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`stateKey`))")
            }
        }

        internal val MIGRATION_2_3_STATEMENTS: List<String> = listOf(
            """CREATE TABLE IF NOT EXISTS `vault_novels` (
                `bookId` TEXT NOT NULL, `legacyProjectId` TEXT NOT NULL, `archetype` TEXT NOT NULL,
                `name` TEXT NOT NULL, `title` TEXT NOT NULL, `heroineName` TEXT NOT NULL,
                `playerName` TEXT NOT NULL, `stage` INTEGER, `stageLabel` TEXT NOT NULL,
                `storyDate` TEXT NOT NULL, `version` INTEGER, `stopPoint` TEXT NOT NULL,
                `suggestedChapterTitle` TEXT NOT NULL, `heroineAvatarAssetKey` TEXT NOT NULL,
                `playerAvatarAssetKey` TEXT NOT NULL, `coverBgAssetKey` TEXT NOT NULL,
                `bgEnabled` INTEGER NOT NULL, `archiveRev` TEXT NOT NULL, `archiveFileHashesJson` TEXT NOT NULL,
                `geminiSha256` TEXT NOT NULL, `geminiBytes` INTEGER NOT NULL, `geminiMd` TEXT,
                `agentsSha256` TEXT NOT NULL, `agentsMd` TEXT, `loreManifestHash` TEXT NOT NULL,
                `prefsJson` TEXT NOT NULL, `momentJson` TEXT, `highlightsJson` TEXT NOT NULL,
                `lastUpdatedMs` INTEGER NOT NULL,
                PRIMARY KEY(`bookId`))""",
            "CREATE INDEX IF NOT EXISTS `index_vault_novels_legacyProjectId` ON `vault_novels` (`legacyProjectId`)",
            "CREATE INDEX IF NOT EXISTS `index_vault_novels_lastUpdatedMs` ON `vault_novels` (`lastUpdatedMs`)",
            """CREATE TABLE IF NOT EXISTS `vault_lore_entries` (
                `bookId` TEXT NOT NULL, `entryId` TEXT NOT NULL, `file` TEXT NOT NULL, `title` TEXT NOT NULL,
                `category` TEXT NOT NULL, `priority` INTEGER NOT NULL, `minStage` INTEGER NOT NULL,
                `maxStage` INTEGER NOT NULL, `keywordsJson` TEXT NOT NULL, `regexPatternsJson` TEXT NOT NULL,
                `excludeRegexJson` TEXT NOT NULL, `minScore` REAL NOT NULL, `keywordWeight` REAL NOT NULL,
                `reminder` TEXT NOT NULL, `content` TEXT NOT NULL, `contentSha256` TEXT NOT NULL,
                `metaSha256` TEXT NOT NULL, `sizeBytes` INTEGER NOT NULL,
                PRIMARY KEY(`bookId`, `entryId`))""",
            "CREATE INDEX IF NOT EXISTS `index_vault_lore_entries_bookId` ON `vault_lore_entries` (`bookId`)",
            """CREATE TABLE IF NOT EXISTS `vault_sessions` (
                `bookId` TEXT NOT NULL, `sessionId` TEXT NOT NULL, `source` TEXT NOT NULL,
                `title` TEXT NOT NULL, `model` TEXT NOT NULL, `archived` INTEGER NOT NULL,
                `turns` INTEGER NOT NULL, `messageCount` INTEGER NOT NULL, `headMsgId` TEXT NOT NULL,
                `createdAtMs` INTEGER NOT NULL, `updatedAtMs` INTEGER NOT NULL, `recapSnapshot` TEXT NOT NULL,
                `recapVersion` INTEGER, `recapStoryDate` TEXT NOT NULL, `contentSha256` TEXT NOT NULL,
                PRIMARY KEY(`bookId`, `sessionId`))""",
            "CREATE INDEX IF NOT EXISTS `index_vault_sessions_bookId_updatedAtMs` ON `vault_sessions` (`bookId`, `updatedAtMs`)",
            """CREATE TABLE IF NOT EXISTS `vault_messages` (
                `bookId` TEXT NOT NULL, `sessionId` TEXT NOT NULL, `msgId` TEXT NOT NULL,
                `orderIndex` INTEGER NOT NULL, `parentId` TEXT NOT NULL, `role` TEXT NOT NULL,
                `text` TEXT NOT NULL, `time` TEXT NOT NULL, `tsMs` INTEGER NOT NULL,
                `sourceDevice` TEXT NOT NULL, `isOoc` INTEGER NOT NULL, `kind` TEXT NOT NULL,
                `tombstone` INTEGER NOT NULL, `model` TEXT NOT NULL, `requestId` TEXT NOT NULL,
                `turnId` TEXT NOT NULL, `activeVariantId` TEXT NOT NULL, `variantsJson` TEXT NOT NULL,
                `usageJson` TEXT, `saveSummary` TEXT NOT NULL,
                PRIMARY KEY(`bookId`, `sessionId`, `msgId`))""",
            "CREATE INDEX IF NOT EXISTS `index_vault_messages_bookId_sessionId_orderIndex` ON `vault_messages` (`bookId`, `sessionId`, `orderIndex`)",
            """CREATE TABLE IF NOT EXISTS `vault_archive_snapshots` (
                `bookId` TEXT NOT NULL, `rev` TEXT NOT NULL, `isHead` INTEGER NOT NULL, `version` INTEGER,
                `filesJson` TEXT NOT NULL, `saveId` TEXT NOT NULL, `opId` TEXT NOT NULL,
                `parentRev` TEXT NOT NULL, `coversUpToMsgId` TEXT NOT NULL, `coveredTurnRefsJson` TEXT NOT NULL,
                `sourceDevice` TEXT NOT NULL, `createdAtMs` INTEGER NOT NULL,
                PRIMARY KEY(`bookId`, `rev`))""",
            "CREATE INDEX IF NOT EXISTS `index_vault_archive_snapshots_bookId_isHead` ON `vault_archive_snapshots` (`bookId`, `isHead`)",
            "CREATE INDEX IF NOT EXISTS `index_vault_archive_snapshots_bookId_createdAtMs` ON `vault_archive_snapshots` (`bookId`, `createdAtMs`)",
            """CREATE TABLE IF NOT EXISTS `vault_assets` (
                `bookId` TEXT NOT NULL, `assetKey` TEXT NOT NULL, `kind` TEXT NOT NULL,
                `fileParam` TEXT NOT NULL, `label` TEXT NOT NULL, `group` TEXT NOT NULL, `mime` TEXT NOT NULL,
                `sha256` TEXT NOT NULL, `sizeBytes` INTEGER NOT NULL, `downloadPath` TEXT NOT NULL,
                `sceneId` TEXT NOT NULL, `msgId` TEXT NOT NULL, `caption` TEXT NOT NULL,
                `localReady` INTEGER NOT NULL,
                PRIMARY KEY(`bookId`, `assetKey`))""",
            "CREATE INDEX IF NOT EXISTS `index_vault_assets_bookId` ON `vault_assets` (`bookId`)",
            "CREATE INDEX IF NOT EXISTS `index_vault_assets_sha256` ON `vault_assets` (`sha256`)",
        )

        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_2_3_STATEMENTS.forEach { db.execSQL(it) }
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE vault_archive_snapshots ADD COLUMN envelopeJson TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE vault_archive_snapshots ADD COLUMN coveredTurnsJson TEXT NOT NULL DEFAULT '[]'")
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                for (column in listOf("enabled INTEGER NOT NULL DEFAULT 1", "constant INTEGER NOT NULL DEFAULT 0",
                    "secondaryKeysJson TEXT NOT NULL DEFAULT '[]'", "secondaryMode TEXT NOT NULL DEFAULT 'AND_ANY'",
                    "caseSensitive INTEGER NOT NULL DEFAULT 0", "useRegex INTEGER NOT NULL DEFAULT 0")) {
                    db.execSQL("ALTER TABLE vault_lore_entries ADD COLUMN $column")
                }
                db.execSQL("""CREATE TABLE vault_character_cards (bookId TEXT NOT NULL PRIMARY KEY,
                    sourceFormat TEXT NOT NULL, specVersion TEXT NOT NULL, cardFingerprint TEXT NOT NULL,
                    creator TEXT NOT NULL, tagsJson TEXT NOT NULL, alternateGreetingsJson TEXT NOT NULL,
                    extensionsSummaryJson TEXT NOT NULL, importedAtMs INTEGER NOT NULL)""")
                db.execSQL("""CREATE TABLE vault_turn_drafts (ownerKey TEXT NOT NULL, bookId TEXT NOT NULL,
                    sessionId TEXT NOT NULL, requestId TEXT NOT NULL, turnId TEXT NOT NULL, attempt INTEGER NOT NULL,
                    seq INTEGER NOT NULL, mode TEXT NOT NULL, targetMsgId TEXT NOT NULL, targetUserMsgId TEXT NOT NULL,
                    expectedHeadMsgId TEXT NOT NULL, preallocUserMsgId TEXT NOT NULL, preallocAssistantMsgId TEXT NOT NULL,
                    userText TEXT NOT NULL, partialText TEXT NOT NULL, model TEXT NOT NULL, status TEXT NOT NULL,
                    errorReason TEXT NOT NULL, updatedAtMs INTEGER NOT NULL, PRIMARY KEY(ownerKey,bookId,sessionId,requestId))""")
                db.execSQL("""CREATE INDEX index_vault_turn_drafts_ownerKey_bookId_sessionId_status
                    ON vault_turn_drafts(ownerKey,bookId,sessionId,status)""")
            }
        }

        internal val MIGRATION_5_6_STATEMENTS: List<String> = listOf(
            "CREATE TABLE IF NOT EXISTS `vault_prompt_sessions` (`ownerKey` TEXT NOT NULL, `bookId` TEXT NOT NULL, " +
                "`sessionId` TEXT NOT NULL, `promptVersion` INTEGER NOT NULL, `layoutMode` TEXT NOT NULL, " +
                "`frozenSystemPrompt` TEXT NOT NULL, `staticGeminiSha256` TEXT NOT NULL, " +
                "`frozenArchiveRev` TEXT NOT NULL, `updatedAtMs` INTEGER NOT NULL, " +
                "PRIMARY KEY(`ownerKey`, `bookId`, `sessionId`))",
            "CREATE TABLE IF NOT EXISTS `vault_prompt_turn_snapshots` (`ownerKey` TEXT NOT NULL, `bookId` TEXT NOT NULL, " +
                "`sessionId` TEXT NOT NULL, `assistantMsgId` TEXT NOT NULL, `parentUserMsgId` TEXT NOT NULL, " +
                "`promptVersion` INTEGER NOT NULL, `renderedUserText` TEXT NOT NULL, " +
                "`injectedLoreIdsJson` TEXT NOT NULL, `trimAnchorMsgId` TEXT NOT NULL, " +
                "`coveredArchiveRev` TEXT NOT NULL, `updatedAtMs` INTEGER NOT NULL, " +
                "PRIMARY KEY(`ownerKey`, `bookId`, `sessionId`, `assistantMsgId`))",
            "CREATE INDEX IF NOT EXISTS " +
                "`index_vault_prompt_turn_snapshots_ownerKey_bookId_sessionId_parentUserMsgId` " +
                "ON `vault_prompt_turn_snapshots` (`ownerKey`, `bookId`, `sessionId`, `parentUserMsgId`)",
            "CREATE TABLE IF NOT EXISTS `vault_prompt_draft_snapshots` (`ownerKey` TEXT NOT NULL, `bookId` TEXT NOT NULL, " +
                "`sessionId` TEXT NOT NULL, `requestId` TEXT NOT NULL, `promptVersion` INTEGER NOT NULL, " +
                "`layoutMode` TEXT NOT NULL, `frozenSystemPrompt` TEXT NOT NULL, `staticGeminiSha256` TEXT NOT NULL, " +
                "`frozenArchiveRev` TEXT NOT NULL, `parentUserMsgId` TEXT NOT NULL, `renderedUserText` TEXT NOT NULL, " +
                "`injectedLoreIdsJson` TEXT NOT NULL, `trimAnchorMsgId` TEXT NOT NULL, " +
                "`coveredArchiveRev` TEXT NOT NULL, `updatedAtMs` INTEGER NOT NULL, " +
                "`appliedNotesCount` INTEGER NOT NULL, " +
                "PRIMARY KEY(`ownerKey`, `bookId`, `sessionId`, `requestId`))",
        )

        val MIGRATION_5_6: Migration = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_5_6_STATEMENTS.forEach { db.execSQL(it) }
            }
        }

        @Volatile
        private var instance: OfflineDb? = null

        fun get(context: Context): OfflineDb =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    OfflineDb::class.java,
                    "zhijian_offline_cache.db"
                ).addMigrations(
                    MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5,
                    MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10,
                ).build().also { instance = it }
            }
    }
}
