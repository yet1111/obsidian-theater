package com.ye.zhijiantheater.data.cardforge

import com.ye.zhijiantheater.data.cardimport.CardImportWarning
import com.ye.zhijiantheater.data.cardimport.ImportedCharacterCard
import com.ye.zhijiantheater.data.cardimport.ImportedLoreItem
import com.ye.zhijiantheater.data.local.VaultLoreEntryEntity
import com.ye.zhijiantheater.data.relay.DirectRelayFailureCategory
import com.ye.zhijiantheater.data.savecore.SaveCore
import java.util.UUID
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

object CardForgeParserLogic {
    private const val GEMINI_BYTES = 48 * 1024
    private const val MAX_RAW_TEMPLATE_BYTES = 128 * 1024
    private const val MAX_PLAYER_NAME_BYTES = 128
    private const val MAX_PLAYER_PERSONA_BYTES = 3 * 1024
    private const val MIN_PERSONA_BODY_BYTES = 256
    const val PREVIEW_RENDER_MAX_BYTES = 16 * 1024
    const val GREETING_MAX_BYTES = GEMINI_BYTES
    private const val PLAYER_SECTION_START = "<!-- zj:player-identity:start -->"
    private const val PLAYER_SECTION_END = "<!-- zj:player-identity:end -->"
    private const val PLAYER_SECTION_HEADER = "## 玩家设定（用户自选）"
    private const val GREETING_TOO_LONG = "开场白展开后超过 48 KiB 上限，请精简开场白或减少重复占位符后再入架"

    @OptIn(ExperimentalSerializationApi::class)
    private val json = Json { allowTrailingComma = true }

    private val fence = Regex(
        """^[ \t]*```(?:json)?[ \t]*\r?\n([\s\S]*?)^[ \t]*```[ \t]*\r?$""",
        setOf(RegexOption.MULTILINE, RegexOption.IGNORE_CASE),
    )

    private fun parseError(message: String): Nothing = throw CardForgeException(DirectRelayFailureCategory.JSON_PARSE, message)

    private fun readObject(raw: String, matches: (JsonObject) -> Boolean): JsonObject =
        findObject(raw, matches) ?: parseError("工坊回复中没有完整、可解析的 JSON 对象")

    internal fun findObject(raw: String, matches: (JsonObject) -> Boolean): JsonObject? {
        val sections = fence.findAll(raw).map { it.groupValues[1] } + sequenceOf(raw)
        var firstParsed: JsonObject? = null
        for (section in sections) {
            for (candidate in balancedObjects(section)) {
                if (matches(candidate)) return candidate
                if (firstParsed == null) firstParsed = candidate
            }
        }
        return firstParsed
    }

    // A brace inside a quoted JSON value belongs to the story.
    private fun balancedObjects(raw: String): Sequence<JsonObject> = sequence {
        var start = 0
        var depth = 0
        var quoted = false
        var escaped = false
        for ((i, ch) in raw.withIndex()) {
            if (depth == 0) {
                if (ch == '{') {
                    start = i
                    depth = 1
                }
                continue
            }
            when {
                escaped -> escaped = false
                quoted && ch == '\\' -> escaped = true
                ch == '"' -> quoted = !quoted
                quoted -> Unit
                ch == '{' -> depth++
                ch == '}' -> {
                    depth--
                    if (depth == 0) {
                        val candidate = try {
                            json.parseToJsonElement(raw.substring(start, i + 1)) as? JsonObject
                        } catch (invalidJson: IllegalArgumentException) {
                            null
                        }
                        if (candidate != null) yield(candidate)
                    }
                }
            }
        }
    }

    private fun String.trimEdges() = trim { it.isWhitespace() || it == '\uFEFF' }
    private fun String.clean() = SaveCore.normalizeLineEndings(this).trimEdges()

    private fun JsonPrimitive.fieldText(normalize: (String) -> String): String? =
        if (isString) normalize(content).takeIf(String::isNotEmpty) else null

    private fun JsonObject.text(vararg keys: String, normalize: (String) -> String = { it.clean() }): String = keys.firstNotNullOfOrNull {
        (get(it) as? JsonPrimitive)?.fieldText(normalize)
    }.orEmpty()

    private fun JsonObject.array(vararg keys: String): JsonArray? = keys.firstNotNullOfOrNull { get(it) as? JsonArray }

    private fun JsonObject.strings(vararg keys: String, normalize: (String) -> String = { it.clean() }): List<String> =
        array(*keys).orEmpty().mapNotNull { (it as? JsonPrimitive)?.fieldText(normalize) }.distinct()

    private fun JsonObject.int(vararg keys: String): Int? = keys.firstNotNullOfOrNull { (get(it) as? JsonPrimitive)?.intOrNull }

    private fun JsonObject.hasAny(vararg keys: String): Boolean = keys.any { containsKey(it) }

    private fun JsonObject.heroine() = text("character_name", "characterName", "heroine_name", "heroineName", "name")

    private fun JsonObject.persona() = text("gemini_md", "geminiMd", "system_prompt")

    fun parseOutline(rawText: String, brief: ForgeBrief, previous: ForgeOutline? = null): ForgeOutline {
        val source = readObject(rawText) { it.heroine().isNotEmpty() }
        val name = source.heroine().ifEmpty { parseError("工坊回复缺少角色姓名") }
        val playerName = source.text("player_name", "playerName", "player").ifEmpty {
            if (previous != null) previous.playerName.clean().ifEmpty { "我" }
            else brief.playerName.clean().ifEmpty { "我" }
        }
        val personaKeys = arrayOf("player_persona_summary", "playerPersonaSummary", "player_persona", "playerPersona")
        val playerPersonaSummary = when {
            source.hasAny(*personaKeys) -> source.text(*personaKeys)
            previous != null -> previous.playerPersonaSummary.clean()
            else -> brief.playerPersona.clean()
        }
        return ForgeOutline(
            bookTitle = source.text("book_title", "bookTitle", "title").ifEmpty {
                previous?.bookTitle.orEmpty().clean().ifEmpty { name }
            },
            heroineName = name,
            playerName = playerName,
            tagline = source.text("tagline").ifEmpty { previous?.tagline.orEmpty().clean() },
            settingSummary = source.text("setting_summary", "settingSummary").ifEmpty {
                if (previous != null) previous.settingSummary.clean() else brief.settingStage.clean()
            },
            personaCore = source.text("persona_core", "personaCore").ifEmpty { previous?.personaCore.orEmpty().clean() },
            challengeDesign = source.text("challenge_design", "challengeDesign").ifEmpty {
                if (previous != null) previous.challengeDesign.clean() else brief.challenge.summary
            },
            openingHook = source.text("opening_hook", "openingHook") { it.trimEdges() }.ifEmpty {
                (previous?.openingHook ?: brief.relationshipHook).trimEdges()
            },
            tags = source.strings("tags").ifEmpty { previous?.tags.orEmpty() },
            playerPersonaSummary = playerPersonaSummary,
        )
    }

    fun parseCardDraft(
        rawText: String,
        brief: ForgeBrief,
        outline: ForgeOutline? = null,
        previous: ForgeCardDraft? = null,
    ): ForgeCardDraft {
        val source = readObject(rawText) { it.heroine().isNotEmpty() && it.persona().isNotEmpty() }
        val name = source.heroine().ifEmpty { parseError("工坊回复缺少角色姓名") }
        val warnings = mutableListOf<CardImportWarning>()
        val entries = source.array("lore_entries", "loreEntries", "lore").orEmpty().mapIndexedNotNull { index, value ->
            val item = value as? JsonObject
            if (item == null) {
                warnings += CardImportWarning("loreEntries[$index]", "已跳过无法读取的世界书条目")
                null
            } else {
                ForgeLoreDraft(
                    id = item.text("id", "entry_id", "entryId"),
                    title = item.text("title", "name"),
                    category = item.text("category"),
                    keywords = item.strings("keywords", "keys"),
                    content = item.text("content"),
                    priority = item.int("priority") ?: 10,
                    minStage = item.int("min_stage", "minStage") ?: 0,
                    maxStage = item.int("max_stage", "maxStage") ?: 99,
                    enabled = (item["enabled"] as? JsonPrimitive)?.booleanOrNull ?: true,
                )
            }
        }
        val playerName = when {
            previous != null -> previous.playerName.clean().ifEmpty { "我" }
            outline != null -> outline.playerName.clean().ifEmpty { "我" }
            else -> brief.playerName.clean().ifEmpty { source.text("player_name", "playerName", "player") }.ifEmpty { "我" }
        }
        val playerPersona = when {
            previous != null -> previous.playerPersona.clean()
            outline != null -> outline.playerPersonaSummary.clean()
            else -> brief.playerPersona.clean()
        }
        // Keep internal CR and LF until expansion, since an empty node can bring them together.
        val rawGreeting = source.text("first_greeting", "firstGreeting", "first_mes") { it.trimEdges() }
        val inheritedGreeting = previous?.firstGreeting.orEmpty().trimEdges()
        val outlineHook = outline?.openingHook.orEmpty().trimEdges()
        val resolvedGreeting = when {
            rawGreeting.isNotEmpty() -> rawGreeting
            inheritedGreeting.isNotEmpty() -> inheritedGreeting
            outlineHook.isNotEmpty() -> {
                warnings += CardImportWarning("firstGreeting", "模型未返回独立开场白，已暂用大纲初遇设想，建议在预览确认或微调")
                outlineHook
            }
            else -> ""
        }
        val alternates = if (brief.generateAlternateGreeting) {
            source.strings("alternate_greetings", "alternateGreetings") { it.trimEdges() }
        } else emptyList()
        return normalize(ForgeCardDraft(
            draftId = UUID.randomUUID().toString(),
            bookTitle = source.text("book_title", "bookTitle", "title").ifEmpty {
                previous?.bookTitle.orEmpty().clean().ifEmpty { outline?.bookTitle.orEmpty() }
            },
            heroineName = name,
            playerName = playerName,
            tagline = source.text("tagline").ifEmpty {
                previous?.tagline.orEmpty().clean().ifEmpty { outline?.tagline.orEmpty() }
            },
            tags = source.strings("tags").ifEmpty { previous?.tags.orEmpty().ifEmpty { outline?.tags.orEmpty() } },
            geminiMd = source.persona(),
            firstGreeting = resolvedGreeting,
            alternateGreetings = alternates,
            loreEntries = entries,
            coverImagePrompt = source.text("cover_image_prompt", "coverImagePrompt"),
            avatarImagePrompt = source.text("avatar_image_prompt", "avatarImagePrompt"),
            warnings = warnings,
            playerPersona = playerPersona,
        ), fromModel = true)
    }

    private fun normalize(draft: ForgeCardDraft, fromModel: Boolean): ForgeCardDraft {
        val warnings = draft.warnings.toMutableList()
        val name = draft.heroineName.clean().ifEmpty { parseError("角色卡缺少角色姓名") }
        val strippedGemini = stripPlayerSections(draft.geminiMd).clean()
        if (strippedGemini.isEmpty()) {
            if (fromModel) parseError("角色卡缺少人设正文")
            throw CardForgeException(DirectRelayFailureCategory.INVALID_CONFIG, "角色正文为空，请补充角色人设后再入架")
        }
        val ids = mutableSetOf<String>()
        val lore = draft.loreEntries.mapIndexedNotNull { index, entry -> normalizeLore(index, entry, ids, warnings) }
        return draft.copy(
            heroineName = name,
            bookTitle = draft.bookTitle.clean().ifEmpty { name },
            playerName = draft.playerName.clean().ifEmpty { "我" },
            playerPersona = draft.playerPersona.clean(),
            geminiMd = budgetGeminiTemplate(strippedGemini, fromModel, warnings),
            loreEntries = lore,
            warnings = warnings.distinct(),
        )
    }

    private fun stripPlayerSections(text: String): String {
        var from = 0
        val body = StringBuilder()
        while (true) {
            val start = text.indexOf(PLAYER_SECTION_START, from)
            if (start < 0) break
            val end = text.indexOf(PLAYER_SECTION_END, start + PLAYER_SECTION_START.length)
            if (end < 0) break
            var before = start
            while (before > from && text[before - 1] == '\n') before--
            body.append(text, from, before)
            from = end + PLAYER_SECTION_END.length
        }
        return if (from == 0) text else body.append(text, from, text.length).toString()
    }

    private fun budgetGeminiTemplate(text: String, fromModel: Boolean, warnings: MutableList<CardImportWarning>): String {
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size <= GEMINI_BYTES || (!fromModel && bytes.size <= MAX_RAW_TEMPLATE_BYTES)) return text
        var end = GEMINI_BYTES
        while ((bytes[end].toInt() and 0xC0) == 0x80) end--
        val prefix = String(bytes, 0, end, Charsets.UTF_8)
        val lastTokenEnd = CardForgeTemplateLogic.lastTokenEndBefore(text, prefix.length)
        if (lastTokenEnd > prefix.length && bytes.size > MAX_RAW_TEMPLATE_BYTES) {
            val message = "人设模板超过 128 KiB，无法保留完整占位符或条件块，请精简正文"
            if (fromModel) parseError(message)
            throw CardForgeException(DirectRelayFailureCategory.INVALID_CONFIG, message)
        }
        // Rendering a token can shorten the prefix and leave room for subsequent character notes.
        if (!fromModel || (lastTokenEnd > 0 && bytes.size <= MAX_RAW_TEMPLATE_BYTES)) return text
        warnGeminiTruncated(warnings)
        return prefix
    }

    private fun warnGeminiTruncated(warnings: MutableList<CardImportWarning>) {
        warnings += CardImportWarning("geminiMd", "人设正文超过 48 KiB，已在完整字符边界截断")
    }

    fun validatePlayerIdentityError(playerName: String, playerPersona: String): String? {
        val cleanPlayer = playerName.clean().ifEmpty { "我" }
        val cleanPersona = playerPersona.clean()
        if (cleanPlayer.toByteArray(Charsets.UTF_8).size > MAX_PLAYER_NAME_BYTES) {
            return "玩家称呼过长，请控制在 40 字以内后再入架"
        }
        if (cleanPersona.toByteArray(Charsets.UTF_8).size > MAX_PLAYER_PERSONA_BYTES) {
            return "玩家人设内容过长，请精简至 1000 字以内后再入架"
        }
        return null
    }

    data class RenderedTemplate(val text: String, val truncated: Boolean)

    fun renderPlaceholdersWithStatus(
        text: String,
        charName: String,
        playerName: String,
        playerPersona: String,
        maxOutputBytes: Int = GEMINI_BYTES,
    ): RenderedTemplate = CardForgeTemplateLogic.render(
        text, charName.clean(), playerName.clean().ifEmpty { "我" }, playerPersona.clean(), maxOutputBytes,
    )

    fun renderPlaceholders(
        text: String,
        charName: String,
        playerName: String,
        playerPersona: String,
        maxOutputBytes: Int = GEMINI_BYTES,
    ): String = renderPlaceholdersWithStatus(text, charName, playerName, playerPersona, maxOutputBytes).text

    fun validateGreetingRenderError(draft: ForgeCardDraft): String? {
        val name = draft.heroineName.clean()
        val player = draft.playerName.clean().ifEmpty { "我" }
        val persona = draft.playerPersona.clean()
        fun overflows(text: String) = CardForgeTemplateLogic.render(text, name, player, persona, GREETING_MAX_BYTES).truncated
        return if (overflows(draft.firstGreeting) || draft.alternateGreetings.any(::overflows)) GREETING_TOO_LONG else null
    }

    private fun validatePlayerIdentityLengths(player: String, persona: String) {
        validatePlayerIdentityError(player, persona)?.let { message ->
            throw CardForgeException(DirectRelayFailureCategory.INVALID_CONFIG, message)
        }
    }

    private fun ensurePlayerIdentityInGemini(card: ForgeCardDraft, warnings: MutableList<CardImportWarning>): String {
        val player = card.playerName.clean().ifEmpty { "我" }
        val persona = card.playerPersona.clean()
        validatePlayerIdentityLengths(player, persona)
        val needsSection = persona.isNotEmpty() || player != "我"
        val section = if (!needsSection) "" else buildString {
            append("\n\n").append(PLAYER_SECTION_START).append('\n')
            append(PLAYER_SECTION_HEADER).append('\n')
            append("- 玩家称呼：").append(player).append('\n')
            if (persona.isNotEmpty()) {
                append("- 玩家人设：").append(persona).append('\n')
            } else {
                append("- 玩家人设：客观留白（以玩家在对话中的自述为准）。\n")
            }
            append("- 互动边界：自然接纳上述玩家身份，严禁替玩家说台词、编造玩家未表达的内心或替玩家做关键决定。\n")
            append(PLAYER_SECTION_END)
        }
        val sectionBytes = section.toByteArray(Charsets.UTF_8).size
        val bodyBudget = GEMINI_BYTES - sectionBytes
        if (bodyBudget < MIN_PERSONA_BODY_BYTES) {
            throw CardForgeException(
                DirectRelayFailureCategory.INVALID_CONFIG,
                "玩家人设内容过长，请精简至 1000 字以内后再入架",
            )
        }
        val body = renderPlaceholdersWithStatus(card.geminiMd, card.heroineName, player, persona, maxOutputBytes = bodyBudget)
        if (body.text.isBlank()) {
            throw CardForgeException(
                DirectRelayFailureCategory.INVALID_CONFIG,
                "角色正文为空，请补充角色人设后再入架",
            )
        }
        if (body.truncated) warnGeminiTruncated(warnings)
        return body.text + section
    }

    private fun normalizeLore(
        index: Int,
        entry: ForgeLoreDraft,
        ids: MutableSet<String>,
        warnings: MutableList<CardImportWarning>,
    ): ForgeLoreDraft? {
        val title = entry.title.clean()
        val field = "loreEntries[$index]"
        val keywords = entry.keywords.map { it.clean() }.filter { it.codePointCount(0, it.length) > 1 }.distinct().ifEmpty {
            if (title.isEmpty()) {
                warnings += CardImportWarning(field, "条目缺少可用关键词和标题，已跳过")
                return null
            }
            warnings += CardImportWarning("$field.keywords", "没有可用关键词，已用条目标题作为触发词")
            listOf(title)
        }
        val baseId = entry.id.clean().ifEmpty { "lore_$index" }
        var id = baseId
        var suffix = 1
        while (!ids.add(id)) id = "${baseId}_${suffix++}"
        return entry.copy(id = id, title = title.ifEmpty { keywords.first() }, keywords = keywords, content = entry.content.clean())
    }

    fun toImportedCard(draft: ForgeCardDraft): ImportedCharacterCard {
        validatePlayerIdentityLengths(draft.playerName.clean().ifEmpty { "我" }, draft.playerPersona.clean())
        val card = normalize(draft, fromModel = false)
        val warnings = card.warnings.toMutableList()
        val effectiveGemini = ensurePlayerIdentityInGemini(card, warnings)
        fun renderGreeting(template: String): String {
            val result = CardForgeTemplateLogic.render(template, card.heroineName, card.playerName, card.playerPersona, GREETING_MAX_BYTES)
            if (result.truncated) throw CardForgeException(DirectRelayFailureCategory.INVALID_CONFIG, GREETING_TOO_LONG)
            return result.text
        }
        val effectiveCard = card.copy(
            geminiMd = effectiveGemini,
            firstGreeting = renderGreeting(card.firstGreeting),
            alternateGreetings = card.alternateGreetings.map(::renderGreeting),
            warnings = warnings.distinct(),
        )
        val files = mapOf(
            "record.md" to "# 剧情记录\n状态版本：v1\n\n## 开场\n尚未行动。",
            "state.json" to """{"state_version":1,"stage":1,"stage_label":"开场","story_date":"","recent_summary":""}""",
        )
        val lore = effectiveCard.loreEntries.map { item ->
            ImportedLoreItem(VaultLoreEntryEntity(
                bookId = "",
                entryId = item.id,
                title = item.title,
                category = item.category,
                keywordsJson = Json.encodeToString(item.keywords),
                content = item.content,
                priority = item.priority,
                minStage = item.minStage,
                maxStage = item.maxStage,
                enabled = item.enabled,
            ))
        }
        return ImportedCharacterCard(
            name = effectiveCard.heroineName,
            player = effectiveCard.playerName,
            specVersion = "3.0",
            fingerprint = SaveCore.sha256Hex(effectiveCard.toForgeContentJson().toString()),
            creator = "指尖剧场 · AI 工坊",
            tags = effectiveCard.tags,
            extensionsSummaryJson = "[]",
            geminiMd = effectiveCard.geminiMd,
            firstGreeting = effectiveCard.firstGreeting,
            alternateGreetings = effectiveCard.alternateGreetings,
            lore = lore,
            files = files,
            archiveRev = SaveCore.canonicalRev(files),
            assetUris = emptyMap(),
            warnings = effectiveCard.warnings,
            bookTitle = effectiveCard.bookTitle,
        )
    }
}
