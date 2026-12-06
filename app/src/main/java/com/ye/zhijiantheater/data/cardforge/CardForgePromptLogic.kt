package com.ye.zhijiantheater.data.cardforge

import com.ye.zhijiantheater.data.cardimport.CardImageRole
import com.ye.zhijiantheater.data.relay.DirectRelayFailureCategory
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

private val forgeJson = Json { encodeDefaults = true }

internal fun ForgeCardDraft.toForgeContentJson(): JsonObject = buildJsonObject {
    put("bookTitle", bookTitle)
    put("heroineName", heroineName)
    put("playerName", playerName)
    put("playerPersona", playerPersona)
    put("tagline", tagline)
    put("tags", forgeJson.encodeToJsonElement(tags))
    put("geminiMd", geminiMd)
    put("firstGreeting", firstGreeting)
    put("alternateGreetings", forgeJson.encodeToJsonElement(alternateGreetings))
    put("loreEntries", forgeJson.encodeToJsonElement(loreEntries))
    put("coverImagePrompt", coverImagePrompt)
    put("avatarImagePrompt", avatarImagePrompt)
}

object CardForgePromptLogic {
    private val fictionRules = """
        你为指尖剧场写面向所有玩家的中文双人互动小说。题材可变，现代现实主义小说的沉浸感始终优先。
        贴近主角（对手角色）的第三人称有限视角，写主角闻到什么、留意谁的小动作、还惦记哪件生活琐事。让感知带出当下的判断。
        镜头始终有主角的温度。避开外部监控式动作清单、机械点单 NPC，也避开脸红心跳、霸总套话等廉价言情内心戏。
        双人同框自然顺承。让主角接住玩家已经说过的话或做过的事，让同一件东西、同一个声音在两人之间发生作用。
        严格尊重玩家自选的称呼与人设（playerPersona）；若 playerPersona 为空则保持玩家身份客观留白，交给玩家在互动中自由塑造。
        只禁替玩家说台词、编造玩家未表达的内心或替玩家做关键决定。保留玩家在场的痕迹和下一步选择的空间。
        用温度对比镜写出主角对熟人街坊的温和、对陌生人的分寸。给主角手上具体在做的活，以及一两处会影响动作的小不完美。
        边界落在具体利害上。玩家越界时让主角明确制止并付诸行动。玩家懂得分寸时，让软化落在一件看得见的小事上。
        冲突之后仍给玩家可接话口，可以是一件未做完的活、一处可查的疑点，或主角真的需要听到答案的问题。
        后续正文按情境自然收放，禁止为每轮回复规定硬性字数或段数。世界书只写触发的事实、倾向和后果。
        关键词选 2～6 字的具体词组，避开单字与高频泛词。幽默来自处境与反应，禁止把搞笑金句写死成引号原句。
        按用户给出的灵感与性别偏好创作原创人物。指定姓名要沿用，主角未命名则起名。书名围绕情境拟定，单独填写主角姓名。
        只输出单个合法 JSON 对象。文本中的换行和引号按 JSON 转义，禁止 Markdown 围栏、解释性前后缀。
    """.trimIndent()

    fun buildOutlinePrompts(
        brief: ForgeBrief,
        previous: ForgeOutline? = null,
        revisionNote: String = "",
        interviewNotes: String = "",
    ): ForgePromptPair {
        val genderRule = genderInstruction(brief.characterGender)
        val task = """
            拟一份可供玩家确认或修改的大纲，所有字段必须齐全。资料中的 previousOutline 是待修订的大纲，
            按 revisionNote 改动相应部分，保留未涉及的设定，返回完整结果。$genderRule
            bookTitle、heroineName（填主角姓名，不限性别）、playerName 是书名和两位参与者的名字。
            tagline 用一句具体的悬念引人入场。playerPersonaSummary 概述玩家在本局的身份定位（若用户未设人设则写清“客观留白，自由发挥”）。
            settingSummary 写时间地点和两人此刻的生活，personaCore 写主角独立于玩家的需求、手艺、缺点和待人差别。
            challengeDesign 写明越界时的实际反应、赢得信任的具体行动和主角愿意松口的迹象，难度与 brief 相符。
            openingHook 设计当场发生的共同事件，给玩家一个能够回应的细节；若直接称呼玩家请写 {{user}}，
            涉及玩家职业或身份处用 {{#user_persona}}...{{user_persona}}...{{/user_persona}} 包裹。tags 是简短中文标签的字符串数组。
        """.trimIndent()
        val effectiveBrief = if (previous != null) {
            brief.copy(
                playerName = previous.playerName.trim().ifBlank { "我" },
                playerPersona = previous.playerPersonaSummary.trim(),
            )
        } else {
            brief
        }
        val context = buildJsonObject {
            put("brief", effectiveBrief.toPromptJson(interviewNotes))
            previous?.let { put("previousOutline", forgeJson.encodeToJsonElement(it)) }
            if (revisionNote.isNotBlank()) put("revisionNote", revisionNote.trim())
            putInterviewNotes(interviewNotes)
        }
        return ForgePromptPair("$fictionRules\n\n$task", context.toString())
    }

    fun buildCardPrompts(
        brief: ForgeBrief,
        outline: ForgeOutline? = null,
        previous: ForgeCardDraft? = null,
        revisionNote: String = "",
        interviewNotes: String = "",
    ): ForgePromptPair {
        val genderRule = genderInstruction(brief.characterGender)
        val alternate = if (brief.generateAlternateGreeting) {
            "alternateGreetings 提供一个从不同事件切入的独立开场，人物关系须一致。"
        } else {
            "alternateGreetings 必须是空数组。"
        }
        val loreCount = brief.effectiveLoreCount
        val loreInstruction = if (loreCount == 0) {
            "loreEntries 必须是空数组。"
        } else {
            "loreEntries 是由 $loreCount 个世界书条目组成的数组，分配给能重复遇到的人、地点、物件或规矩。"
        }
        val task = """
            创作可直接入库开玩的完整人设卡。outline 若存在即为确认的大纲。previousCard 是待微调的完整旧稿。
            按 revisionNote 把改动落实到有关联的字段，保留未改动设定、世界书条目 id，返回完整卡片。$genderRule
            bookTitle、heroineName（填主角姓名，不限性别）、playerName 分别填书名、主角名和玩家名。tagline 提炼本书情境，tags 填中文标签数组。
            geminiMd 写成可独立交给后续作者的中文 Markdown 人设文档，写清主角的生活来路、行动习惯、当下所求、
            玩家自选身份（若有 playerPersona 须自然融入且不抢戏，留白则写明尊重玩家自由发挥）、双方已有关系、故事舞台与关系推进尺度。
            将上述视角、同框写法和互动边界落实到本书能发生的具体事上。
            在 geminiMd、firstGreeting 与 alternateGreetings 中，凡称呼玩家姓名处统一使用占位符 {{user}}；
            凡提及玩家职业或身份设定（包括 geminiMd 正文与开场白），一律用条件块
            {{#user_persona}}...{{user_persona}}...{{/user_persona}} 包裹，绝不把玩家职业硬写进普通正文，
            以便玩家后续改名或清空人设时首轮系统提示与开场均零残留。
            firstGreeting 直接写小说开场。由主角手上正在进行的事情写起，让玩家成为当场有理由回应的人。
            在选择仍然敞开之处收住，禁止作者说明、选项菜单或预演玩家的回答。$alternate
            $loreInstruction
            每个条目写 id（唯一字符串）、title、category、keywords（具体词组数组）、content（触发时有用的事实）、
            priority（整数）、minStage、maxStage（整数闭区间，常规 0 至 99）、enabled（布尔值）。
            coverImagePrompt 与 avatarImagePrompt 单独填写可生图的视觉描述，共享主角的面貌、性别气质和服饰特征。
            封面描述主角在故事地点与关键物件的关系，头像描述脸部、发型、衣料和光线，均无需文字或标识。
        """.trimIndent()
        val effectiveBrief = when {
            previous != null -> brief.copy(
                playerName = previous.playerName.trim().ifBlank { "我" },
                playerPersona = previous.playerPersona.trim(),
            )
            outline != null -> brief.copy(
                playerName = outline.playerName.trim().ifBlank { "我" },
                playerPersona = outline.playerPersonaSummary.trim(),
            )
            else -> brief
        }
        val effectiveOutline = when {
            outline != null && previous != null -> outline.copy(
                playerName = effectiveBrief.playerName,
                playerPersonaSummary = effectiveBrief.playerPersona,
            )
            else -> outline
        }
        val context = buildJsonObject {
            put("brief", effectiveBrief.toPromptJson(interviewNotes))
            effectiveOutline?.let { put("outline", forgeJson.encodeToJsonElement(it)) }
            previous?.let { put("previousCard", it.toForgeContentJson()) }
            if (revisionNote.isNotBlank()) put("revisionNote", revisionNote.trim())
            putInterviewNotes(interviewNotes)
        }
        return ForgePromptPair("$fictionRules\n\n$task", context.toString())
    }

    fun buildImagePrompt(basePrompt: String, role: CardImageRole, style: ForgeImageStyle): String {
        val render = when (style) {
            ForgeImageStyle.CINEMATIC -> "自然侧光，真实衣料与肌理，电影剧照的景深和层次。"
            ForgeImageStyle.ILLUSTRATION -> "细腻手绘线条，温暖色块，柔和的纸张质感。"
            ForgeImageStyle.FILM -> "柔和散射光，细密胶片颗粒，保留日常物件的色泽。"
        }
        val framing = when (role) {
            CardImageRole.COVER -> "封面采用 2:3 竖构图，保留电影氛围与人物周围留白，脸和故事物件放在裁切安全区内。"
            CardImageRole.AVATAR -> "头像采用 1:1 方构图，单人正脸半身，清透光线，五官清晰居中，发顶与肩线留出裁切余量。"
        }
        return listOf(
            basePrompt.trim(),
            "${style.label}（${style.wire}）。$render",
            framing,
            "画面严禁文字、字幕、商标和水印。",
        ).filter(String::isNotBlank).joinToString("\n")
    }

    private fun genderInstruction(gender: ForgeCharacterGender): String = when (gender) {
        ForgeCharacterGender.UNSPECIFIED -> "主角性别与人称顺应用户灵感自然确定，绝不强行预设单一性别。"
        ForgeCharacterGender.FEMALE -> "主角为女性，全文统一使用“她”与契合角色的细节描写。"
        ForgeCharacterGender.MALE -> "主角为男性，全文统一使用“他”与契合角色的细节描写。"
    }

    private fun JsonObjectBuilder.putInterviewNotes(notes: String) {
        if (notes.isNotBlank()) {
            put("构思问答记录", notes.trim())
            put("创作要求", "完整尊重用户在问答中敲定的所有细节与雷区。导演提出的备选方案只有经用户选择才算设定。")
        }
    }

    private fun ForgeBrief.toPromptJson(interviewNotes: String): JsonObject {
        if (premise.isBlank() && interviewNotes.isBlank()) {
            throw CardForgeException(DirectRelayFailureCategory.INVALID_CONFIG, "请先填写故事灵感")
        }
        return buildJsonObject {
            put("premise", premise.trim())
            put("characterName", heroineName.trim())
            put("heroineName", heroineName.trim())
            put("characterGender", characterGender.label)
            put("playerName", playerName.trim().ifBlank { "我" })
            put("playerPersona", playerPersona.trim())
            put("settingStage", settingStage.trim())
            put("relationshipHook", relationshipHook.trim())
            put("challenge", challenge.label)
            put("challengeSummary", challenge.summary)
            put("tone", tone.label)
            put("loreDensity", loreDensitySummary)
            put("loreCount", effectiveLoreCount)
            put("generateAlternateGreeting", generateAlternateGreeting)
            put("extraConstraints", extraConstraints.trim())
        }
    }
}
