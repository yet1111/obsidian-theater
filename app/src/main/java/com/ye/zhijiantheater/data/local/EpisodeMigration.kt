package com.ye.zhijiantheater.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

internal object EpisodeMigration : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        applySql { db.execSQL(it) }
    }

    internal fun applySql(execute: (String) -> Unit) {
        execute("ALTER TABLE vault_sessions ADD COLUMN historyEpoch INTEGER NOT NULL DEFAULT 0")
        execute("ALTER TABLE vault_turn_drafts ADD COLUMN expectedHistoryEpoch INTEGER NOT NULL DEFAULT 0")
        execute("UPDATE vault_turn_drafts SET expectedHistoryEpoch=-1")
        for (table in listOf("vault_prompt_draft_snapshots", "vault_prompt_turn_snapshots")) {
            execute("ALTER TABLE $table ADD COLUMN injectedMemoryRefsJson TEXT NOT NULL DEFAULT '[]'")
        }
        execute("""CREATE TABLE vault_episodes (
            ownerKey TEXT NOT NULL, bookId TEXT NOT NULL, sessionId TEXT NOT NULL, cardId TEXT NOT NULL,
            startUserId TEXT NOT NULL, endAssistantId TEXT NOT NULL, sourceHash TEXT NOT NULL,
            revision INTEGER NOT NULL, status TEXT NOT NULL, updatedAtMs INTEGER NOT NULL,
            claimToken TEXT, leaseUntilMs INTEGER, humanEdited INTEGER NOT NULL, payloadJson TEXT,
            PRIMARY KEY(ownerKey,bookId,sessionId,cardId),
            FOREIGN KEY(bookId) REFERENCES vault_novels(bookId) ON DELETE CASCADE,
            FOREIGN KEY(bookId,sessionId) REFERENCES vault_sessions(bookId,sessionId) ON DELETE CASCADE,
            FOREIGN KEY(bookId,sessionId,startUserId) REFERENCES vault_messages(bookId,sessionId,msgId) ON DELETE CASCADE,
            FOREIGN KEY(bookId,sessionId,endAssistantId) REFERENCES vault_messages(bookId,sessionId,msgId) ON DELETE CASCADE)""")
        execute("""CREATE TABLE vault_episode_keywords (
            ownerKey TEXT NOT NULL, bookId TEXT NOT NULL, sessionId TEXT NOT NULL, cardId TEXT NOT NULL, normalizedKeyword TEXT NOT NULL,
            PRIMARY KEY(ownerKey,bookId,sessionId,cardId,normalizedKeyword),
            FOREIGN KEY(ownerKey,bookId,sessionId,cardId) REFERENCES vault_episodes(ownerKey,bookId,sessionId,cardId) ON DELETE CASCADE)""")
        fun index(table: String, columns: String, unique: Boolean = false) {
            val name = "index_" + table + "_" + columns.replace(',', '_')
            val type = if (unique) "UNIQUE " else ""
            execute("CREATE ${type}INDEX $name ON $table ($columns)")
        }
        index("vault_episodes", "ownerKey,bookId,sessionId,startUserId,endAssistantId", true)
        index("vault_episodes", "bookId,sessionId,startUserId")
        index("vault_episodes", "bookId,sessionId,endAssistantId")
        index("vault_episode_keywords", "ownerKey,bookId,sessionId,normalizedKeyword,cardId")
    }
}
