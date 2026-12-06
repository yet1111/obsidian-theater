package com.ye.zhijiantheater.data.cardimport

import com.ye.zhijiantheater.data.local.VaultLoreEntryEntity
import com.ye.zhijiantheater.data.savecore.PortableRegexLint
import com.ye.zhijiantheater.data.savecore.SaveCore
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*

object CharacterCardNormalizer {
    private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonObject.strings(key: String) = (get(key) as? JsonArray).orEmpty()
        .mapNotNull { (it as? JsonPrimitive)?.takeIf { v -> v.isString }?.content }
    private val macros = Regex("""\{\{(char|user)\}\}""", RegexOption.IGNORE_CASE)
    fun normalize(raw: String, player: String = "我"): ImportedCharacterCard {
        val root = try { Json.parseToJsonElement(raw) as? JsonObject } catch (e: IllegalArgumentException) {
            throw InvalidCardContentException("角色卡 JSON 无效", e)
        } ?: throw InvalidCardContentException("角色卡需要 JSON 对象")
        val version = when (root.text("spec")) {
            "chara_card_v3" -> "3.0"
            "chara_card_v2" -> "2.0"
            "" -> "1.0"
            else -> throw InvalidCardContentException("不支持的角色卡版本")
        }
        val data = if (version == "1.0") root else root["data"] as? JsonObject ?: throw InvalidCardContentException("角色卡缺少 data")
        val declared = root.text("spec_version").ifBlank { version }
        if (declared.substringBefore('.') != version.substringBefore('.')) throw InvalidCardContentException("角色卡版本不匹配")
        val name = data.text("name").trim().ifEmpty { throw InvalidCardContentException("角色卡缺少姓名") }
        // Bound both individual substitutions and the cumulative expansion of this card.
        var remaining = 4 shl 20
        fun expand(text: String): String = buildString {
            var offset = 0
            for (match in macros.findAll(text)) {
                val replacement = if (match.groupValues[1].equals("char", true)) name else player
                remaining -= replacement.length
                if (remaining < 0) invalid("宏展开超过大小限制")
                append(text, offset, match.range.first)
                append(replacement)
                offset = match.range.last + 1
            }
            append(text, offset, text.length)
        }
        val mainGemini = listOf("description", "personality", "scenario", "mes_example", "system_prompt")
            .map { expand(data.text(it)).trim() }.filter(String::isNotBlank).joinToString("\n\n")
        val postHistory = expand(data.text("post_history_instructions")).trim()
        val gemini = CardPostHistoryLogic.pack(mainGemini, postHistory)
        val warnings = mutableListOf<CardImportWarning>()
        val book = data["character_book"] as? JsonObject
        val lore = (book?.get("entries") as? JsonArray).orEmpty().mapIndexed { i, value ->
            lore(i, value as? JsonObject ?: throw InvalidCardContentException("世界书条目无效"), ::expand, warnings)
        }
        val files = mapOf("record.md" to "# 剧情记录\n状态版本：v1\n\n## 开场\n尚未行动。",
            "state.json" to """{"state_version":1,"stage":1,"stage_label":"开场","story_date":"","recent_summary":""}""")
        val available = (data["assets"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
        val refs = CardImageRole.entries.mapNotNull { role ->
            val type = if (role == CardImageRole.AVATAR) "icon" else "background"
            val choices = available.filter { it.text("type") == type }
            (choices.find { it.text("name") == "main" } ?: choices.firstOrNull())?.let { role to it.text("uri") }
        }.toMap()
        return ImportedCharacterCard(name, player, root.text("spec_version").ifBlank { version },
            SaveCore.sha256Hex(data.toString()), data.text("creator"), data.strings("tags"),
            Json.encodeToString((data["extensions"] as? JsonObject)?.keys.orEmpty().sorted()),
            gemini, expand(data.text("first_mes")), data.strings("alternate_greetings").map(::expand),
            lore, files, SaveCore.canonicalRev(files), refs, warnings)
    }

    private fun lore(index: Int, item: JsonObject, expand: (String) -> String,
        warnings: MutableList<CardImportWarning>): ImportedLoreItem {
        val extensions = item["extensions"] as? JsonObject ?: JsonObject(emptyMap())
        fun setting(vararg aliases: String): String = aliases.firstNotNullOfOrNull {
            (item[it] as? JsonPrimitive)?.contentOrNull ?: (extensions[it] as? JsonPrimitive)?.contentOrNull
        }.orEmpty()
        val keys = item.strings("keys").map(expand)
        val secondary = item.strings("secondary_keys").map(expand)
        val regex = setting("use_regex", "useRegex") == "true"
        if (regex) for (pattern in keys + secondary) {
            if (!PortableRegexLint.validate(pattern).valid) warnings += CardImportWarning("entries[$index]", "已跳过不安全正则：$pattern")
        }
        val mode = when (setting("secondaryMode", "secondary_mode", "selectiveLogic", "selective_logic")) {
            "1", "NOT_ALL" -> "NOT_ALL"
            "2", "NOT_ANY" -> "NOT_ANY"
            "3", "AND_ALL" -> "AND_ALL"
            else -> "AND_ANY"
        }
        return ImportedLoreItem(VaultLoreEntryEntity("", "lore_$index", title = item.text("name").ifBlank { item.text("comment") },
            category = setting("category"), priority = setting("priority", "insertion_order").toIntOrNull() ?: 0,
            minStage = setting("minStage","min_stage").toIntOrNull() ?: 0,
            maxStage = setting("maxStage","max_stage").toIntOrNull() ?: 99, content = expand(item.text("content")),
            keywordsJson = Json.encodeToString(keys), enabled = setting("enabled") != "false",
            constant = setting("constant") == "true", secondaryKeysJson = Json.encodeToString(secondary),
            secondaryMode = mode, caseSensitive = setting("case_sensitive","caseSensitive") == "true", useRegex = regex))
    }
}
