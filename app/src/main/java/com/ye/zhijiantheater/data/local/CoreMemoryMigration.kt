package com.ye.zhijiantheater.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

internal object CoreMemoryMigration : Migration(9, 10) {
    override fun migrate(db: SupportSQLiteDatabase) = applySql(db::execSQL)

    fun applySql(execute: (String) -> Unit) {
        execute("ALTER TABLE vault_episodes ADD COLUMN extractRevision INTEGER NOT NULL DEFAULT 0")
        for (table in listOf("vault_prompt_turn_snapshots", "vault_prompt_draft_snapshots")) {
            execute("ALTER TABLE $table ADD COLUMN injectedCoreStateHash TEXT NOT NULL DEFAULT ''")
            execute("ALTER TABLE $table ADD COLUMN renderedPromptPartsJson TEXT NOT NULL DEFAULT ''")
        }
        fun index(table: String, columns: String, unique: Boolean = false) {
            val name = "index_${table}_" + columns.replace(',', '_')
            val kind = if (unique) "UNIQUE " else ""
            execute("CREATE ${kind}INDEX $name ON $table ($columns)")
        }
        execute("""CREATE TABLE vault_core_events (
            ownerKey TEXT NOT NULL,
            bookId TEXT NOT NULL,
            sessionId TEXT NOT NULL,
            eventId TEXT NOT NULL,
            anchorMsgId TEXT NOT NULL,
            episodeCardId TEXT,
            episodeRevision INTEGER,
            sourceHash TEXT NOT NULL,
            seq INTEGER NOT NULL,
            opIndex INTEGER NOT NULL,
            category TEXT NOT NULL,
            factKey TEXT NOT NULL,
            op TEXT NOT NULL,
            origin TEXT NOT NULL,
            status TEXT NOT NULL,
            payloadJson TEXT,
            createdAtMs INTEGER NOT NULL,
            updatedAtMs INTEGER NOT NULL,
            PRIMARY KEY(ownerKey,bookId,sessionId,eventId),
            FOREIGN KEY(bookId)
                REFERENCES vault_novels(bookId) ON DELETE CASCADE,
            FOREIGN KEY(bookId,sessionId)
                REFERENCES vault_sessions(bookId,sessionId) ON DELETE CASCADE,
            FOREIGN KEY(bookId,sessionId,anchorMsgId)
                REFERENCES vault_messages(bookId,sessionId,msgId) ON DELETE CASCADE,
            FOREIGN KEY(ownerKey,bookId,sessionId,episodeCardId)
                REFERENCES vault_episodes(ownerKey,bookId,sessionId,cardId) ON DELETE CASCADE)""")
        index("vault_core_events", "ownerKey,bookId,sessionId,seq", true)
        index("vault_core_events", "ownerKey,bookId,sessionId,episodeCardId,episodeRevision,opIndex", true)
        index("vault_core_events", "bookId,sessionId,anchorMsgId")
        index("vault_core_events", "ownerKey,bookId,sessionId,episodeCardId")
        index("vault_core_events", "ownerKey,bookId,sessionId,factKey,seq")
        execute("""CREATE TABLE vault_episode_core_inputs (
            ownerKey TEXT NOT NULL,
            bookId TEXT NOT NULL,
            sessionId TEXT NOT NULL,
            consumerCardId TEXT NOT NULL,
            sourceEventId TEXT NOT NULL,
            PRIMARY KEY(ownerKey,bookId,sessionId,consumerCardId,sourceEventId),
            FOREIGN KEY(ownerKey,bookId,sessionId,consumerCardId)
                REFERENCES vault_episodes(ownerKey,bookId,sessionId,cardId) ON DELETE CASCADE,
            FOREIGN KEY(ownerKey,bookId,sessionId,sourceEventId)
                REFERENCES vault_core_events(ownerKey,bookId,sessionId,eventId) ON DELETE CASCADE)""")
        index("vault_episode_core_inputs", "ownerKey,bookId,sessionId,sourceEventId")
    }
}
