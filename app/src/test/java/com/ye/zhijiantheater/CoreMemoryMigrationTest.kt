package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.local.CoreMemoryMigration
import java.io.File
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class CoreMemoryMigrationTest {
    private fun tables(version: Int): List<JsonObject> {
        val path = "schemas/com.ye.zhijiantheater.data.local.OfflineDb/$version.json"
        val schema = listOf(File(path), File("app/$path")).first(File::isFile)
        return Json.parseToJsonElement(schema.readText()).jsonObject.getValue("database").jsonObject.getValue("entities").jsonArray
            .map { it.jsonObject }
    }
    private fun install(tables: List<JsonObject>) = buildString {
        for (table in tables) {
            val name = table.getValue("tableName").jsonPrimitive.content
            for (def in listOf(table) + table.getValue("indices").jsonArray.map { it.jsonObject }) {
                appendLine(def.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", name) + ";")
            }
        }
    }
    private fun query(sql: String): String {
        val process = ProcessBuilder("sqlite3", "-batch", "-bail", ":memory:").redirectErrorStream(true).start()
        process.outputStream.bufferedWriter().use { it.write("PRAGMA foreign_keys=ON;\n$sql") }
        val out = process.inputStream.bufferedReader().use { it.readText().trim() }
        assertEquals(out, 0, process.waitFor())
        return out
    }
    @Test fun existingDataSurvivesUpgradeAndCrudHonorsNullKeysUniqueSequencesAndEveryCascade() {
        val old = tables(9)
        val ids = mapOf("ownerKey" to "'o'", "bookId" to "'b'", "sessionId" to "'s'", "msgId" to "'a'", "cardId" to "'c'",
            "startUserId" to "'a'", "endAssistantId" to "'a'", "status" to "'READY'")
        val seed = buildString {
            append(install(old))
            val byName = old.associateBy { it.getValue("tableName").jsonPrimitive.content }
            for (name in listOf("vault_novels", "vault_sessions", "vault_messages", "vault_episodes", "vault_episode_keywords",
                    "vault_archive_snapshots", "vault_prompt_sessions", "vault_prompt_turn_snapshots", "vault_prompt_draft_snapshots")) {
                val table = byName.getValue(name)
                val fields = table.getValue("fields").jsonArray.map { it.jsonObject }
                val columns = fields.map { it.getValue("columnName").jsonPrimitive.content }
                val values = fields.map {
                    val fallback = if (it.getValue("affinity").jsonPrimitive.content == "TEXT") "''" else "0"
                    ids[it.getValue("columnName").jsonPrimitive.content] ?: fallback
                }
                appendLine("INSERT INTO $name (${columns.joinToString()}) VALUES (${values.joinToString()});")
            }
            CoreMemoryMigration.applySql { appendLine("$it;") }
        }
        fun event(owner: String, id: String, anchor: String, card: String, seq: Int): String {
            val rev = if (card == "NULL") "NULL" else "1"
            val origin = if (card == "NULL") "MANUAL" else "AUTO"
            return "INSERT INTO vault_core_events VALUES ('$owner','b','s','$id','$anchor',$card,$rev,'hash',$seq,0," +
                "'RELATION','relation','UPSERT','$origin','ACTIVE',NULL,1,1);\n"
        }
        val baseline = seed + event("o", "one", "a", "NULL", 1) + event("o", "two", "a", "'c'", 2) +
            "INSERT INTO vault_episode_core_inputs VALUES ('o','b','s','c','one');\n"
        assertEquals("0\n1\n1\n1", query(baseline + "SELECT extractRevision FROM vault_episodes;" +
            "SELECT count(*) FROM vault_archive_snapshots;" +
            "SELECT count(*) FROM vault_prompt_sessions; SELECT count(*) FROM vault_episode_keywords; PRAGMA foreign_key_check;"))
        for (bad in listOf(event("o", "three", "foreign", "NULL", 3), event("o", "three", "a", "'foreign'", 3),
            event("other", "three", "a", "'c'", 3), event("o", "three", "a", "NULL", 1), event("o", "three", "a", "'c'", 3),
            event("o", "three", "a", "NULL", 3).replace("'b','s'", "'foreign','s'"),
            event("o", "three", "a", "NULL", 3).replace("'b','s'", "'b','foreign'"))) {
            assertThrows(AssertionError::class.java) { query(baseline + bad) }
        }
        for (parent in listOf("vault_novels", "vault_sessions", "vault_messages", "vault_episodes")) {
            val result = query(baseline + "UPDATE vault_episodes SET status='USER_DELETED'; SELECT count(*) FROM vault_core_events;" +
                "DELETE FROM $parent; SELECT count(*) FROM vault_core_events; SELECT count(*) FROM vault_episode_core_inputs;")
            assertEquals(if (parent == "vault_episodes") "2\n1\n0" else "2\n0\n0", result)
        }
    }

    @Test fun migratedSchemaMatchesFreshRoomSchemaIncludingDefaultsIndexesAndAllParents() {
        val old = install(tables(9))
        val migration = buildString { CoreMemoryMigration.applySql { appendLine("$it;") } }
        val fresh = install(tables(10))
        val checks = listOf("vault_core_events", "vault_episode_core_inputs", "vault_episodes", "vault_prompt_turn_snapshots",
            "vault_prompt_draft_snapshots").joinToString("\n") { t ->
            "SELECT name,type,`notnull`,dflt_value,pk FROM pragma_table_info('$t') ORDER BY name;\n" +
                "SELECT name,`unique` FROM pragma_index_list('$t') ORDER BY name;\n" +
                "SELECT `table`,`from`,`to`,on_delete FROM pragma_foreign_key_list('$t') ORDER BY 1,2,3;"
        }
        assertEquals(query(fresh + checks), query(old + migration + checks))
    }
}
