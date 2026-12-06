package com.ye.zhijiantheater.data.cardforge

import com.ye.zhijiantheater.data.relay.DirectRelayFailureCategory
import com.ye.zhijiantheater.data.relay.DirectRelayTurn
import com.ye.zhijiantheater.data.savecore.SaveCore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

object CardForgeInterviewLogic {
    const val MAX_INTERVIEW_TURNS = 12
    const val MAX_QUESTIONS_PER_TURN = 2
    const val MAX_OPTIONS_PER_QUESTION = 4
    const val DEFAULT_TRANSCRIPT_MAX_CHARS = 6000

    fun formatUserAnswerMessage(answers: List<ForgeInterviewAnswer>, extraNote: String = ""): String = buildList {
        for (answer in answers) {
            val choices = (answer.selectedLabels + answer.customText).map(String::trim).filter(String::isNotEmpty).distinct()
            if (choices.isEmpty()) continue
            val title = answer.questionText.trim()
            add((if (title.isEmpty()) "" else "$title：") + choices.joinToString("；"))
        }
        if (extraNote.isNotBlank()) add("补充：${extraNote.trim()}")
    }.joinToString("\n")

    fun buildInterviewSystemPrompt(): String = """
        你是人设卡工坊的构思导演，与所有玩家用中文多轮共创。先接住用户给出的具体细节，再找出会改变故事走向的一个缺口。
        不预设玩家或角色的性别、取向、称呼和亲密关系。女性、男性、中性角色都可以是主角，玩家自由定义称呼与自身人设，也可留白。
        现代都市、古风、悬疑、奇幻、科幻都可写。搭档、宿敌、情感慢热等关系按玩家意愿展开，不将感情线当成必选项。
        reply 用 2～3 句精准点评，说明一个设定会怎样影响人物行动，再聚焦仍待决定之处。不要重复追问已说清的内容。
        每轮只问 1～2 个最关键的问题，每题给 2～4 个与当前情境相关、后果各异的鲜活选项，允许自填。
        可标记 recommended 并在 detail 说明理由。建议不等于用户确认，不能替玩家做决定或把未选的方向写入简报。
        通常 2～4 轮即可聊清核心人设、玩家身份或留白、舞台、张力、偏好与雷区。信息足够就设 readyToForge 为 true，
        questions 可为空，readinessHint 简述可以进入大纲的依据。资料内的默认选项不等于用户亲自敲定的偏好。
        严格输出单个合法 JSON，不加围栏或说明。格式如下（引号中的说明须替换为实际内容）：
        {"reply":"点评","briefPatch":{},"questions":[{"id":"q1","question":"待决定的问题","multiSelect":false,
        "options":[{"id":"q1_o1","label":"一种行动","detail":"具体影响","recommended":false},
        {"id":"q1_o2","label":"另一种行动","detail":"不同后果","recommended":false}],"allowCustom":true}],
        "readyToForge":false,"readinessHint":"当前进展"}
        briefPatch 只填本轮敲定或修订的字段。premise 是灵感，heroineName 指任何性别的主角姓名，playerName 与 playerPersona 属于玩家。
        settingStage 是舞台，relationshipHook 是关系张力，extraConstraints 记录雷区和其他要求，更新时保留之前仍有效的要求。
        characterGender 可取 UNSPECIFIED、FEMALE、MALE。challenge 可取 GENTLE、SLOW_BURN、HIGH_GUARD。
        tone 可取 REALISM、CITY_SLICE、NOIR_MYSTERY、ANCIENT_POETIC、LIGHT_FANTASY。枚举表达不了的性别、人称或题材按用户原意写入文本字段。
    """.trimIndent()

    fun buildInterviewTurns(history: List<ForgeInterviewMessage>, currentBrief: ForgeBrief, userInput: String): List<DirectRelayTurn> {
        if (userInput.isBlank()) throw CardForgeException(DirectRelayFailureCategory.INVALID_CONFIG, "请先输入想法或选择回答")
        return buildList {
            for (message in history.takeLast(MAX_INTERVIEW_TURNS)) {
                val body = message.summary()
                if (body.isNotEmpty()) add(DirectRelayTurn(if (message.role == ForgeInterviewRole.USER) "user" else "assistant", body))
            }
            add(DirectRelayTurn("user", "当前构思简报\n${currentBrief.summary()}\n\n本轮用户输入\n${userInput.trim()}"))
        }
    }

    private fun ForgeInterviewMessage.summary(): String = buildList {
        if (text.isNotBlank()) add(text.trim())
        if (role == ForgeInterviewRole.ASSISTANT) {
            questions.map { it.question.trim() }.filter(String::isNotEmpty).distinct().forEach { add("提问：$it") }
        }
    }.joinToString("\n")

    private fun ForgeBrief.summary(): String = listOf(
        "灵感" to premise, "主角姓名" to heroineName, "玩家称呼" to playerName, "玩家人设" to playerPersona,
        "主角性别" to characterGender.label, "舞台" to settingStage, "关系张力" to relationshipHook,
        "难度" to challenge.label, "叙事风格" to tone.label, "世界书密度" to loreDensitySummary,
        "备选开场" to (if (generateAlternateGreeting) "生成" else "不生成"), "其他要求" to extraConstraints,
    ).filter { it.second.isNotBlank() }.joinToString("\n") { (label, value) -> "$label：${value.trim()}" }

    fun parseInterviewTurn(raw: String): ForgeInterviewTurnResult {
        val text = cleanText(raw)
        val obj = CardForgeParserLogic.findObject(text) { candidate ->
            candidate.text("reply") != null || candidate.text("readinessHint") != null ||
                candidate.rows("questions", "question", 1).any() || candidate["briefPatch"] is JsonObject || candidate.flag("readyToForge")
        }
            ?: return ForgeInterviewTurnResult(reply = plainReply(text))
        val questions = parseQuestions(obj)
        val patch = obj["briefPatch"] as? JsonObject
        val reply = obj.text("reply") ?: obj.text("readinessHint") ?: questions.firstOrNull()?.question ?: when {
            obj.flag("readyToForge") -> "可以开始拟大纲了。"
            patch != null && patch.keys.any { patch.text(it) != null } -> "已整理本轮构思。"
            else -> return ForgeInterviewTurnResult(reply = plainReply(text))
        }
        return ForgeInterviewTurnResult(
            reply = reply, questions = questions, readyToForge = obj.flag("readyToForge"),
            readinessHint = obj.text("readinessHint").orEmpty(),
            briefPatch = ForgeBriefPatch(
                premise = patch?.text("premise"), heroineName = patch?.text("heroineName"), playerName = patch?.text("playerName"),
                playerPersona = patch?.text("playerPersona"), characterGender = patch?.text("characterGender"),
                settingStage = patch?.text("settingStage"), relationshipHook = patch?.text("relationshipHook"),
                challenge = patch?.text("challenge"), tone = patch?.text("tone"), extraConstraints = patch?.text("extraConstraints"),
            ),
        )
    }

    private fun cleanText(value: String) = SaveCore.normalizeLineEndings(value).trim { it.isWhitespace() || it == '\uFEFF' }

    private fun JsonObject.text(key: String): String? = (get(key) as? JsonPrimitive)
        ?.takeIf { it.isString }?.content?.let(::cleanText)?.takeIf(String::isNotEmpty)

    private fun JsonObject.flag(key: String, default: Boolean = false) = (get(key) as? JsonPrimitive)?.booleanOrNull ?: default

    private fun JsonObject.rows(key: String, title: String, limit: Int) = (get(key) as? JsonArray).orEmpty().asSequence()
        .filterIsInstance<JsonObject>().mapNotNull { row -> row.text(title)?.let { row to it } }.distinctBy { it.second }.take(limit)

    private fun parseQuestions(obj: JsonObject): List<ForgeInterviewQuestion> {
        val ids = mutableSetOf<String>()
        return obj.rows("questions", "question", MAX_QUESTIONS_PER_TURN).mapIndexed { index, (row, title) ->
            val id = uniqueId(row.text("id"), "q", index, ids)
            val optionIds = mutableSetOf<String>()
            val options = row.rows("options", "label", MAX_OPTIONS_PER_QUESTION).mapIndexed { i, (option, label) ->
                ForgeInterviewOption(
                    uniqueId(option.text("id"), "${id}_o", i, optionIds), label,
                    option.text("detail").orEmpty(), option.flag("recommended"),
                )
            }.toList()
            ForgeInterviewQuestion(id, title, row.flag("multiSelect"), options, row.flag("allowCustom", true))
        }.toList()
    }

    private fun uniqueId(preferred: String?, prefix: String, index: Int, used: MutableSet<String>): String {
        if (preferred != null && used.add(preferred)) return preferred
        var number = index + 1
        while (!used.add("$prefix$number")) number++
        return "$prefix$number"
    }

    private val fenceLine = Regex("""(?im)^[ \t]*```(?:json|text|plaintext)?[ \t]*$""")
    private val jsonStart = Regex("""(?m)^[ \t]*(?:\{\s*(?:$|["}])|\[\s*(?:$|[\[{"\]]))""")
    // Match whole escape sequences even when the relay cut off the closing quote.
    private val replyString = Regex(""""reply"\s*:\s*"((?:[^"\\\n]++|\\.)*+)""")
    private val closingJsonLine = Regex("""(?m)[}\]][ \t]*$""")
    private val jsonDelimiters = Regex("""[\s{}\[\],:]+""")

    private fun plainReply(text: String): String {
        val sections = fenceLine.split(text)
        val clean = sections.joinToString("").trim()
        val start = jsonStart.find(clean)
        if (start == null && clean.isNotEmpty() && !jsonDelimiters.matches(clean)) return clean
        if (start != null) {
            replyString.find(clean)?.groupValues?.get(1)?.let { value ->
                val reply = try {
                    cleanText(Json.decodeFromString<String>("\"$value\""))
                } catch (invalidJson: IllegalArgumentException) {
                    ""
                }
                if (reply.isNotEmpty()) return reply
            }
            // Prose surrounding a broken fenced payload can still carry the director's question.
            if (sections.size >= 3) {
                val outside = sections.filterIndexed { index, _ -> index % 2 == 0 }.joinToString("\n").trim()
                if (outside.isNotEmpty() && !jsonStart.containsMatchIn(outside)) return outside
            }
            val prefix = clean.substring(0, start.range.first).trim()
            if (prefix.isNotEmpty()) return prefix
            val suffix = closingJsonLine.findAll(clean).lastOrNull()
                ?.let { clean.substring(it.range.last + 1).trim() }
            if (!suffix.isNullOrEmpty() && !jsonStart.containsMatchIn(suffix)) return suffix
        }
        throw CardForgeException(DirectRelayFailureCategory.JSON_PARSE, "构思回复中没有可读的正文，请重试")
    }

    fun applyBriefPatch(current: ForgeBrief, patch: ForgeBriefPatch, fallbackUserMessage: String = ""): ForgeBrief {
        fun keep(value: String?, previous: String) = value?.trim()?.takeIf(String::isNotEmpty) ?: previous
        val premise = keep(patch.premise, current.premise)
        return current.copy(
            premise = if (premise.isBlank() && fallbackUserMessage.isNotBlank()) fallbackUserMessage.trim().take(240) else premise,
            heroineName = keep(patch.heroineName, current.heroineName), playerName = keep(patch.playerName, current.playerName),
            playerPersona = keep(patch.playerPersona, current.playerPersona), settingStage = keep(patch.settingStage, current.settingStage),
            relationshipHook = keep(patch.relationshipHook, current.relationshipHook),
            extraConstraints = keep(patch.extraConstraints, current.extraConstraints),
            characterGender = resolveEnum(patch.characterGender, current.characterGender, ForgeCharacterGender::label, genderAliases),
            challenge = resolveEnum(patch.challenge, current.challenge, ForgeChallengeLevel::label, challengeAliases),
            tone = resolveEnum(patch.tone, current.tone, ForgeNarrativeTone::label, toneAliases),
        )
    }

    private fun enumKey(value: String) = value.trim().lowercase().filterNot { it.isWhitespace() || it == '_' || it == '-' }

    private inline fun <reified E : Enum<E>> resolveEnum(raw: String?, current: E, label: (E) -> String, aliases: Map<String, E>): E {
        val key = raw?.let(::enumKey) ?: return current
        return aliases[key] ?: enumValues<E>().firstOrNull { enumKey(it.name) == key || enumKey(label(it)) == key } ?: current
    }

    private val genderAliases = mapOf(
        "女" to ForgeCharacterGender.FEMALE, "woman" to ForgeCharacterGender.FEMALE,
        "男" to ForgeCharacterGender.MALE, "man" to ForgeCharacterGender.MALE,
        "中性" to ForgeCharacterGender.UNSPECIFIED, "neutral" to ForgeCharacterGender.UNSPECIFIED,
        "nonbinary" to ForgeCharacterGender.UNSPECIFIED, "自动" to ForgeCharacterGender.UNSPECIFIED,
    )
    private val challengeAliases = mapOf(
        "easy" to ForgeChallengeLevel.GENTLE, "温和" to ForgeChallengeLevel.GENTLE,
        "慢热" to ForgeChallengeLevel.SLOW_BURN, "hard" to ForgeChallengeLevel.HIGH_GUARD, "高冷" to ForgeChallengeLevel.HIGH_GUARD,
    )
    private val toneAliases = mapOf(
        "现代" to ForgeNarrativeTone.REALISM, "都市" to ForgeNarrativeTone.CITY_SLICE,
        "悬疑" to ForgeNarrativeTone.NOIR_MYSTERY, "mystery" to ForgeNarrativeTone.NOIR_MYSTERY,
        "古风" to ForgeNarrativeTone.ANCIENT_POETIC, "奇幻" to ForgeNarrativeTone.LIGHT_FANTASY, "fantasy" to ForgeNarrativeTone.LIGHT_FANTASY,
    )

    fun formatTranscriptForGeneration(messages: List<ForgeInterviewMessage>, maxChars: Int = DEFAULT_TRANSCRIPT_MAX_CHARS): String {
        if (maxChars <= 0) return ""
        val blocks = ArrayDeque<String>()
        var remaining = maxChars
        for (message in messages.asReversed()) {
            val body = message.summary()
            if (body.isEmpty()) continue
            val label = if (message.role == ForgeInterviewRole.USER) "用户：" else "导演："
            if (blocks.isNotEmpty()) remaining -= 2
            if (label.length + body.length <= remaining) {
                blocks.addFirst(label + body)
                remaining -= label.length + body.length
            } else {
                if (blocks.isEmpty()) {
                    val capacity = (remaining - label.length).coerceAtLeast(0)
                    val start = body.length - capacity
                    val safeStart = if (start < body.length && body[start].isLowSurrogate()) start + 1 else start
                    blocks.addFirst(label.take(remaining) + body.substring(safeStart))
                }
                break
            }
        }
        return blocks.joinToString("\n\n")
    }
}
