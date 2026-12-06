package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.cardforge.*
import com.ye.zhijiantheater.data.cardimport.CardImageRole
import com.ye.zhijiantheater.data.model.StoryMoment
import com.ye.zhijiantheater.data.relay.DirectRelayFailureCategory
import com.ye.zhijiantheater.data.relay.ScenePromptLogic
import com.ye.zhijiantheater.data.relay.SceneReferenceSpec
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class CardForgePromptTest {
    private val brief = ForgeBrief(
        premise = "旧书修复师发现了一张夹页",
        heroineName = "青禾",
        playerName = "阿澄",
        settingStage = "城南旧书铺",
        relationshipHook = "修书人和寄售者",
        challenge = ForgeChallengeLevel.HIGH_GUARD,
        tone = ForgeNarrativeTone.NOIR_MYSTERY,
        extraConstraints = "夹页上只写了一个日期",
    )
    private val outline = ForgeOutline(
        "装订线", "青禾", "阿澄", "遗失的夹页是谁留下的？", "城南雨夜", "惜纸", "动旧页前先征得同意", "线缝里飘出车票", listOf("旧书"),
    )

    @Test fun blankPremiseFailsBeforeEitherPromptIsBuilt() {
        val blank = brief.copy(premise = " \t\n")
        val errors = listOf(
            assertThrows(CardForgeException::class.java) { CardForgePromptLogic.buildOutlinePrompts(blank) },
            assertThrows(CardForgeException::class.java) { CardForgePromptLogic.buildCardPrompts(blank, outline) },
        )
        assertTrue(errors.all { it.category == DirectRelayFailureCategory.INVALID_CONFIG })
    }

    @Test fun bothSystemsDescribeLimitedViewpointAndPreservePlayerAgency() {
        val prompts = listOf(CardForgePromptLogic.buildOutlinePrompts(brief), CardForgePromptLogic.buildCardPrompts(brief, outline))
        for (pair in prompts) {
            val rules = pair.systemPrompt
            for (rule in listOf(
                "现代现实主义", "第三人称有限视角", "生活琐事", "双人同框自然顺承", "替玩家说台词", "未表达的内心",
                "替玩家做关键决定", "分寸", "小不完美", "明确制止", "软化", "可接话口", "2～6 字", "单个合法 JSON 对象",
            )) assertTrue(rule, rule in rules)
            assertTrue("禁止为每轮回复规定硬性字数或段数" in rules)
            assertFalse(Regex("""每(?:轮|次)[^。\n]{0,12}[0-9]+\s*[字段]""").containsMatchIn(rules))
        }
    }

    @Test fun outlineCarriesBriefAndPreviousOutlineThroughJsonEscaping() {
        val note = "保留她的\"慢\"。\n把时间改到清晨。"
        val request = CardForgePromptLogic.buildOutlinePrompts(brief, outline, note)
        val input = Json.parseToJsonElement(request.userPrompt).jsonObject
        val values = input.getValue("brief").jsonObject
        assertEquals(brief.premise, values.getValue("premise").jsonPrimitive.content)
        assertEquals(brief.relationshipHook, values.getValue("relationshipHook").jsonPrimitive.content)
        assertEquals(brief.extraConstraints, values.getValue("extraConstraints").jsonPrimitive.content)
        assertEquals(brief.challenge.summary, values.getValue("challengeSummary").jsonPrimitive.content)
        assertEquals(brief.tone.label, values.getValue("tone").jsonPrimitive.content)
        assertEquals(outline.openingHook, input.getValue("previousOutline").jsonObject.getValue("openingHook").jsonPrimitive.content)
        assertEquals(note, input.getValue("revisionNote").jsonPrimitive.content)
        val initial = Json.parseToJsonElement(CardForgePromptLogic.buildOutlinePrompts(brief).userPrompt).jsonObject
        assertEquals(setOf("brief"), initial.keys)
    }

    @Test fun cardRevisionsRetainPriorStoryLoreAndArtAndHonorGenerationOptions() {
        val lore = ForgeLoreDraft("ticket", "夜车票", "物件", listOf("夜车票"), "票根沾着鱼胶", minStage = 2, enabled = false)
        val draft = ForgeCardDraft(
            "old", "装订线", "青禾", "阿澄", "失物", listOf("旧书"), "鱼胶不能沾水", "门轴响了。",
            listOf("书页透光。"), listOf(lore), "旧铺窗前", "围裙上的胶点",
        )
        val rich = brief.copy(loreDensity = ForgeLoreDensity.RICH, generateAlternateGreeting = false)
        val pair = CardForgePromptLogic.buildCardPrompts(rich, outline, draft, "让封面明亮些")
        val input = Json.parseToJsonElement(pair.userPrompt).jsonObject
        val prior = input.getValue("previousCard").jsonObject
        assertEquals(outline.personaCore, input.getValue("outline").jsonObject.getValue("personaCore").jsonPrimitive.content)
        assertEquals("让封面明亮些", input.getValue("revisionNote").jsonPrimitive.content)
        assertEquals(draft.geminiMd, prior.getValue("geminiMd").jsonPrimitive.content)
        assertEquals(draft.alternateGreetings.single(), prior.getValue("alternateGreetings").jsonArray.single().jsonPrimitive.content)
        val previousLore = prior.getValue("loreEntries").jsonArray.single().jsonObject
        assertEquals(lore.content, previousLore.getValue("content").jsonPrimitive.content)
        assertEquals(lore.minStage, previousLore.getValue("minStage").jsonPrimitive.int)
        assertFalse(previousLore.getValue("enabled").jsonPrimitive.boolean)
        assertEquals(draft.coverImagePrompt, prior.getValue("coverImagePrompt").jsonPrimitive.content)
        assertEquals(draft.avatarImagePrompt, prior.getValue("avatarImagePrompt").jsonPrimitive.content)
        assertEquals(5, input.getValue("brief").jsonObject.getValue("loreCount").jsonPrimitive.int)
        assertTrue("5 个世界书条目" in pair.systemPrompt)
        assertTrue("alternateGreetings 必须是空数组" in pair.systemPrompt)
        val fresh = CardForgePromptLogic.buildCardPrompts(brief)
        assertTrue("3 个世界书条目" in fresh.systemPrompt)
        assertTrue("独立开场" in fresh.systemPrompt)
        assertEquals(setOf("brief"), Json.parseToJsonElement(fresh.userPrompt).jsonObject.keys)
    }

    @Test fun customLoreDensityHonorsZeroCustomAndClampedBounds() {
        val customTen = brief.copy(loreDensity = ForgeLoreDensity.CUSTOM, customLoreCount = 10)
        val tenPair = CardForgePromptLogic.buildCardPrompts(customTen)
        val tenBrief = Json.parseToJsonElement(tenPair.userPrompt).jsonObject.getValue("brief").jsonObject
        assertTrue("10 个世界书条目" in tenPair.systemPrompt)
        assertEquals(10, tenBrief.getValue("loreCount").jsonPrimitive.int)

        val customZero = brief.copy(loreDensity = ForgeLoreDensity.CUSTOM, customLoreCount = 0)
        val zeroPair = CardForgePromptLogic.buildCardPrompts(customZero)
        val zeroBrief = Json.parseToJsonElement(zeroPair.userPrompt).jsonObject.getValue("brief").jsonObject
        assertTrue("loreEntries 必须是空数组" in zeroPair.systemPrompt)
        assertEquals(0, zeroBrief.getValue("loreCount").jsonPrimitive.int)

        assertEquals(0, brief.copy(loreDensity = ForgeLoreDensity.CUSTOM, customLoreCount = -5).effectiveLoreCount)
        assertEquals(20, brief.copy(loreDensity = ForgeLoreDensity.CUSTOM, customLoreCount = 99).effectiveLoreCount)
    }

    @Test fun imagePromptsAgreeWithSceneStylesAndIncludeRoleSpecificFraming() {
        for (style in ForgeImageStyle.entries) {
            assertEquals(style.wire, ScenePromptLogic.normalizeStyle(style.wire))
            for (role in CardImageRole.entries) {
                val image = CardForgePromptLogic.buildImagePrompt("木窗下的旧书", role, style)
                assertTrue("木窗下的旧书" in image && style.wire in image && style.label in image)
                assertTrue("严禁文字" in image && "水印" in image)
                if (role == CardImageRole.COVER) assertTrue("2:3" in image && "留白" in image)
                else assertTrue("1:1" in image && "正脸半身" in image)
            }
        }
    }

    @Test fun presetsCoverEveryToneAndChallengeAndSupplyUsableBriefs() {
        val items = CardForgePresets.items
        assertEquals(6, items.size)
        assertEquals(6, items.map { it.title }.distinct().size)
        assertEquals(ForgeNarrativeTone.entries.toSet(), items.map { it.tone }.toSet())
        assertEquals(ForgeChallengeLevel.entries.toSet(), items.map { it.challenge }.toSet())
        items.forEach { preset ->
            val brief = ForgeBrief(premise = preset.premise, tone = preset.tone, challenge = preset.challenge)
            val pair = CardForgePromptLogic.buildOutlinePrompts(brief)
            val inputBrief = Json.parseToJsonElement(pair.userPrompt).jsonObject.getValue("brief").jsonObject
            assertEquals(preset.premise, inputBrief.getValue("premise").jsonPrimitive.content)
        }
    }

    @Test fun scenePromptStaysGenderNeutralForMaleLeadAndCustomPlayerRefs() {
        val solo = ScenePromptLogic.buildPrompt(
            heroineName = "林砚舟",
            playerName = "阿澄",
            projectTitle = "晚班车窗",
            moment = StoryMoment(stopPoint = "空车厢里核对旧车票"),
            targetText = "林砚舟把站台票压在台账边，抬眼看过来。",
            prevText = "",
            style = "cinematic",
            framing = "heroine",
            aspect = "portrait",
            customNote = "",
            refs = listOf(SceneReferenceSpec("heroine", "h.jpg")),
            variation = false,
        )
        assertTrue("林砚舟" in solo)
        assertFalse("She is the ONLY" in solo)
        assertFalse("female lead" in solo)

        val duo = ScenePromptLogic.buildPrompt(
            heroineName = "林砚舟",
            playerName = "苏禾",
            projectTitle = "晚班车窗",
            moment = StoryMoment(stopPoint = "月台微雨"),
            targetText = "两人隔着窗台交接相机。",
            prevText = "",
            style = "film",
            framing = "duo",
            aspect = "landscape",
            customNote = "",
            refs = listOf(
                SceneReferenceSpec("heroine", "h.jpg"),
                SceneReferenceSpec("player", "p.jpg"),
            ),
            variation = false,
        )
        assertTrue("林砚舟" in duo && "苏禾" in duo)
        assertFalse("female lead" in duo)
        assertFalse("male lead" in duo)

        val fallbackCaption = ScenePromptLogic.buildCaption("", "", "heroine", "film")
        assertEquals("角色特写 · 胶片质感", fallbackCaption)
        assertFalse("女主特写" in fallbackCaption)
    }
}
