package com.ye.zhijiantheater.data.cardimport

import com.ye.zhijiantheater.data.vault.SavedBookCardDetail
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal object CharacterCardExporter {
    private val prettyJson = Json { prettyPrint = true }
    private val unsafeFilenameChars = Regex("""[\\/:*?"<>|\u0000-\u001F]+""")

    fun suggestedFilename(title: String): String {
        val clean = title.trim().replace(unsafeFilenameChars, "_").take(40).ifBlank { "character_card" }
        return "${clean}_v2.json"
    }

    fun buildV2CardJson(detail: SavedBookCardDetail): String {
        val (mainSetting, postHistory) = CardPostHistoryLogic.split(detail.geminiMd)
        val alternates = detail.alternateGreetings
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != detail.openingGreeting.trim() }
            .distinct()
        val loreEntries = buildJsonArray {
            detail.loreEntries.forEachIndexed { idx, entry ->
                val isConstant = entry.keywords.isEmpty() && !entry.category.equals("guard", ignoreCase = true)
                add(
                    buildJsonObject {
                        put("id", idx)
                        put("name", entry.title)
                        put("comment", entry.title)
                        put("keys", JsonArray(entry.keywords.map(::JsonPrimitive)))
                        put("secondary_keys", JsonArray(emptyList()))
                        put("content", entry.content)
                        put("enabled", entry.enabled)
                        put("constant", isConstant)
                        put("insertion_order", 100 - idx)
                        put("priority", 100 - idx)
                        put("extensions", buildJsonObject {
                            if (entry.category.isNotBlank()) put("category", entry.category)
                        })
                    },
                )
            }
        }
        val dataObj: JsonObject = buildJsonObject {
            put("name", detail.heroineName.ifBlank { detail.title }.ifBlank { "角色" })
            put("description", mainSetting)
            put("personality", "")
            put("scenario", "")
            put("first_mes", detail.openingGreeting)
            put("mes_example", "")
            put("creator_notes", "由指尖剧场导出")
            put("system_prompt", "")
            put("post_history_instructions", postHistory)
            put("alternate_greetings", JsonArray(alternates.map(::JsonPrimitive)))
            put("tags", JsonArray(detail.tags.map(::JsonPrimitive)))
            put("creator", detail.sourceLabel)
            put("character_version", "1.0")
            put("extensions", buildJsonObject {
                put("zhijian_theater_title", detail.title)
                if (detail.playerName.isNotBlank()) put("zhijian_player_name", detail.playerName)
            })
            if (detail.loreEntries.isNotEmpty()) {
                put("character_book", buildJsonObject {
                    put("name", "${detail.title} · 世界书")
                    put("entries", loreEntries)
                })
            }
        }
        val root = buildJsonObject {
            put("spec", "chara_card_v2")
            put("spec_version", "2.0")
            put("data", dataObj)
        }
        return prettyJson.encodeToString(JsonObject.serializer(), root)
    }
}
