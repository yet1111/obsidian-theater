package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.cardforge.CardForgeException
import com.ye.zhijiantheater.data.cardforge.CardForgeParserLogic.parseCardDraft
import com.ye.zhijiantheater.data.cardforge.CardForgeParserLogic.parseOutline
import com.ye.zhijiantheater.data.cardforge.CardForgeParserLogic.renderPlaceholdersWithStatus
import com.ye.zhijiantheater.data.cardforge.CardForgeParserLogic.toImportedCard
import com.ye.zhijiantheater.data.cardforge.CardForgePromptLogic
import com.ye.zhijiantheater.data.cardforge.ForgeBrief
import com.ye.zhijiantheater.data.local.VaultMessageEntity
import com.ye.zhijiantheater.data.local.VaultNovelEntity
import com.ye.zhijiantheater.data.relay.DirectRelayFailureCategory
import com.ye.zhijiantheater.data.savecore.SaveCore
import com.ye.zhijiantheater.data.vault.CARD_GREETING_KIND
import com.ye.zhijiantheater.data.vault.LocalPromptAssembler
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CardForgeParserTest {
    private val brief = ForgeBrief(
        premise = "老印厂要赶在梅雨前搬机。",
        playerName = "小周",
        settingStage = "印厂仓库",
        relationshipHook = "借一把纸刀",
    )

    @Test fun outlineReadsFencedReplyAndUsesBriefForOptionalFields() {
        val outline = parseOutline(
            "提案如下\n```json\n" + """{"title":"梅雨校样","name":" 春和 ","tags":["铅字","",],}""" + "\n```\n以上。",
            brief,
        )
        assertEquals("梅雨校样", outline.bookTitle)
        assertEquals("春和", outline.heroineName)
        assertEquals("小周", outline.playerName)
        assertEquals("印厂仓库", outline.settingSummary)
        assertEquals("借一把纸刀", outline.openingHook)
        assertEquals(brief.challenge.summary, outline.challengeDesign)
        assertEquals(listOf("铅字"), outline.tags)
    }

    @Test fun proseBracesEscapedQuotesAndTrailingCommasDoNotAlterNarrativeText() {
        val raw = """
            草案 {示例} 如下。
            ```json
            {
              "book_title":"梅雨校样", "heroineName":"春和", "system_prompt":"描写纸刀。",
              "first_mes":"她读出排版符号：\"},]\"，又在{这里}划了一道。", "alternateGreetings":["把灯换到窗口。",],
              "coverImagePrompt":"挂起的纸张", "avatar_image_prompt":"印厂校样员",
              "lore":[{"id":"press", "name":"红印台", "keys":["纸", "  ", "𠮷", "红印台", " 红印台 ",],
                "content":"盖章得先试边角。", "category":"器物", "priority":8, "min_stage":1, "maxStage":3, "enabled":false,},
                {"id":"press", "title":"纸刀盒", "keywords":["木"], "content":"贴着上一班的胶布。"},],
            }
            ```
            完毕。
        """.trimIndent()
        val draft = parseCardDraft(raw, brief)
        assertEquals("她读出排版符号：\"},]\"，又在{这里}划了一道。", draft.firstGreeting)
        assertEquals(listOf("把灯换到窗口。"), draft.alternateGreetings)
        assertEquals("挂起的纸张", draft.coverImagePrompt)
        assertEquals("印厂校样员", draft.avatarImagePrompt)
        assertEquals(listOf("红印台"), draft.loreEntries.first().keywords)
        assertEquals(listOf("纸刀盒"), draft.loreEntries.last().keywords)
        assertTrue(draft.warnings.any { it.field == "loreEntries[1].keywords" })
        val imported = toImportedCard(draft)
        assertEquals(draft.warnings, imported.warnings)
        val lore = imported.lore.map { it.entry }
        assertNotEquals(lore.first().entryId, lore.last().entryId)
        assertEquals(listOf("红印台"), Json.decodeFromString<List<String>>(lore.first().keywordsJson))
        assertEquals("器物", lore.first().category)
        assertEquals("盖章得先试边角。", lore.first().content)
        assertEquals(8, lore.first().priority)
        assertEquals(1, lore.first().minStage)
        assertEquals(3, lore.first().maxStage)
        assertFalse(lore.first().enabled)
        assertTrue(lore.last().enabled)
    }

    @Test fun readsTheCardAfterUnrelatedProseObjectsAndPrefersAnExplicitJsonFence() {
        val card = """{"name":"春和","gemini_md":"手上有一把纸刀。"}"""
        val unused = """{"name":"示例","gemini_md":"说明字段"}"""
        val fenced = "$unused\n模板有个未闭合的 {，正式卡片如下。\n```JSON\n$card\n```\n完毕。"
        assertEquals("春和", parseCardDraft(fenced, brief).heroineName)
        assertEquals("春和", parseCardDraft("字段示意 {} 和 {\"name\":\"姓名\"}，成品 $card", brief).heroineName)
        assertEquals("春和", parseOutline("格式示意 {}，实际大纲 $card", brief).heroineName)
    }

    @Test fun missingOptionalCardFieldsUseTheConfirmedOutline() {
        val outline = parseOutline(
            """{"heroine_name":"春和","bookTitle":"梅雨校样","playerName":"纸工","opening_hook":"她把纸刀推过来。","tags":["印刷"]}""",
            brief,
        )
        val draft = parseCardDraft("""{"name":"春和","gemini_md":"记录纸张和光线。"}""", brief, outline)
        assertEquals("梅雨校样", draft.bookTitle)
        assertEquals("纸工", draft.playerName)
        assertEquals("她把纸刀推过来。", draft.firstGreeting)
        assertEquals(listOf("印刷"), draft.tags)
        assertTrue(draft.loreEntries.isEmpty())
        assertTrue(draft.alternateGreetings.isEmpty())
        val noAlternates = parseCardDraft(
            """{"name":"春和","gemini_md":"校样","alternate_greetings":["备用开场"]}""",
            brief.copy(generateAlternateGreeting = false),
        )
        assertTrue(noAlternates.alternateGreetings.isEmpty())
    }

    @Test fun rejectsMissingRequiredFieldsAndMalformedJsonWithSanitizedParseCategory() {
        val namedBrief = brief.copy(heroineName = "春和")
        val outline = parseOutline("""{"name":"春和"}""", namedBrief)
        val badReplies = listOf(
            """{"heroineName":"  ","geminiMd":"校样"}""", """{"name":null,"geminiMd":"校样"}""",
            """{"geminiMd":"校样"}""", """{"name":"春和"}""", """{"name":"春和","geminiMd":"\uFEFF  "}""",
            """草案 {"name":"春和","geminiMd":"未结束的字符串}""",
        )
        for (raw in badReplies) {
            val error = assertThrows(CardForgeException::class.java) { parseCardDraft(raw, namedBrief, outline) }
            assertEquals(DirectRelayFailureCategory.JSON_PARSE, error.category)
            assertFalse(error.message.orEmpty().contains(raw))
        }
        val error = assertThrows(CardForgeException::class.java) { parseOutline("""{"title":"梅雨校样"}""", namedBrief) }
        assertEquals(DirectRelayFailureCategory.JSON_PARSE, error.category)
    }

    @Test fun utf8BudgetRetainsWholeUnicodeScalarsAndWarnsOnlyOnTruncation() {
        val limit = 48 * 1024
        fun parse(prompt: String) = parseCardDraft(buildJsonObject {
            put("name", "春和")
            put("geminiMd", prompt)
        }.toString(), brief)
        val full = "墨".repeat(limit / 3)
        assertEquals(full, parse(full).geminiMd)
        assertTrue(parse(full).warnings.isEmpty())
        val almostFull = "墨".repeat((limit - 3) / 3)
        val draft = parse(almostFull + "𠮷。")
        assertEquals(almostFull, draft.geminiMd)
        assertTrue(draft.warnings.any { it.field == "geminiMd" })
        assertTrue(draft.geminiMd.toByteArray().size <= limit)
    }

    @Test fun saveCoreMatchesOpeningContractAndContentFingerprintSurvivesNewDraftIdentity() {
        val raw = """{"book_title":"梅雨校样","heroine_name":"春和","geminiMd":"手上有活。","playerName":"  "}"""
        val draft = parseCardDraft(raw, brief.copy(playerName = "  "))
        val imported = toImportedCard(draft)
        val files = mapOf(
            "record.md" to "# 剧情记录\n状态版本：v1\n\n## 开场\n尚未行动。",
            "state.json" to """{"state_version":1,"stage":1,"stage_label":"开场","story_date":"","recent_summary":""}""",
        )
        assertEquals(files, imported.files)
        assertEquals(SaveCore.canonicalRev(files), imported.archiveRev)
        assertEquals("春和", imported.name)
        assertEquals("梅雨校样", imported.bookTitle)
        assertEquals("我", imported.player)
        assertEquals("3.0", imported.specVersion)
        assertEquals("指尖剧场 · AI 工坊", imported.creator)
        assertEquals("春和", toImportedCard(draft.copy(bookTitle = "")).bookTitle)
        val another = parseCardDraft(raw, brief.copy(playerName = "  "))
        assertNotEquals(draft.draftId, another.draftId)
        assertEquals(imported.fingerprint, toImportedCard(another).fingerprint)
        assertNotEquals(imported.fingerprint, toImportedCard(draft.copy(firstGreeting = "她移开一只茶杯。")).fingerprint)
    }

    @Test fun playerIdentitySurvivesOmittedModelPersonaClearedOutlineAndPreviewRename() {
        val journalistBrief = brief.copy(playerName = "阿澄", playerPersona = "地方记者")
        val directRaw = """{"bookTitle":"雨夜暗房","name":"林砚舟","playerName":"被覆盖名","geminiMd":"# 林砚舟\n冲印店师傅。","firstGreeting":"他抬眼看你。"}"""
        val directDraft = parseCardDraft(directRaw, journalistBrief)
        assertEquals("阿澄", directDraft.playerName)
        assertEquals("地方记者", directDraft.playerPersona)
        val directCard = toImportedCard(directDraft)
        assertTrue("地方记者" in directCard.geminiMd)
        assertTrue("阿澄" in directCard.geminiMd)
        assertTrue(directCard.geminiMd.toByteArray(Charsets.UTF_8).size <= 48 * 1024)

        val clearedOutline = parseOutline("""{"name":"林砚舟","playerName":"小周","playerPersonaSummary":"地方记者"}""", journalistBrief)
            .copy(playerPersonaSummary = "", playerName = "林野")
        val cardPrompt = CardForgePromptLogic.buildCardPrompts(journalistBrief, clearedOutline)
        val promptBrief = Json.parseToJsonElement(cardPrompt.userPrompt).jsonObject.getValue("brief").jsonObject
        assertEquals("", promptBrief.getValue("playerPersona").jsonPrimitive.content)
        assertEquals("林野", promptBrief.getValue("playerName").jsonPrimitive.content)

        val fromOutline = parseCardDraft(directRaw, journalistBrief, clearedOutline)
        assertEquals("林野", fromOutline.playerName)
        assertEquals("", fromOutline.playerPersona)
        val fromOutlineCard = toImportedCard(fromOutline)
        assertFalse("地方记者" in fromOutlineCard.geminiMd)

        val previewRenamed = directDraft.copy(playerName = "陈默", playerPersona = "夜班调查记者", firstGreeting = "门铃响了两声。")
        val renamedCard = toImportedCard(previewRenamed)
        val novel = VaultNovelEntity(
            bookId = "card_p1", legacyProjectId = "card_p1", archetype = "classic_dual",
            name = renamedCard.name, title = renamedCard.bookTitle, heroineName = renamedCard.name,
            playerName = renamedCard.player, stage = 1, stageLabel = "开场", version = 1,
            archiveRev = renamedCard.archiveRev, archiveFileHashesJson = "{}",
            geminiMd = renamedCard.geminiMd, geminiBytes = renamedCard.geminiMd.toByteArray().size.toLong(),
            geminiSha256 = SaveCore.sha256Hex(renamedCard.geminiMd),
            bgEnabled = false, coverBgAssetKey = "", heroineAvatarAssetKey = "", prefsJson = "{}", lastUpdatedMs = 1L,
        )
        val greeting = VaultMessageEntity(
            bookId = "card_p1", sessionId = "s1", msgId = "m1", role = "assistant",
            text = renamedCard.firstGreeting, kind = CARD_GREETING_KIND, sourceDevice = "android", tsMs = 1L,
        )
        val assembled = LocalPromptAssembler.assemble(
            novel, renamedCard.files, listOf(greeting), "我先坐下", "", emptyList(), emptyList(), Json,
        )
        assertTrue("夜班调查记者" in assembled.systemPrompt)
        assertTrue("陈默" in assembled.systemPrompt)
        assertTrue(assembled.turns.any { it.role == "assistant" && it.content == "门铃响了两声。" })
    }

    @Test fun previewEditsSurviveCoverOnlyRevisionOutlineRevisionAndGreetingRender() {
        val journalistBrief = brief.copy(playerName = "阿澄", playerPersona = "地方记者")
        val initialOutline = parseOutline(
            """{"name":"林砚舟","playerName":"阿澄","playerPersonaSummary":"地方记者","settingSummary":"老冲印店"}""",
            journalistBrief,
        )
        val clearedOutline = initialOutline.copy(playerPersonaSummary = "")
        val revisedOutline = parseOutline(
            """{"name":"林砚舟","settingSummary":"雨夜暗房"}""",
            journalistBrief,
            previous = clearedOutline,
        )
        assertEquals("", revisedOutline.playerPersonaSummary)
        assertEquals("阿澄", revisedOutline.playerName)
        assertEquals("雨夜暗房", revisedOutline.settingSummary)

        val generated = parseCardDraft(
            """{"bookTitle":"暗房","name":"林砚舟","geminiMd":"# 林砚舟\n主角是医生，穿过树林看见{{user}}，林野已站稳。",""" +
                """"firstGreeting":"{{user}}，{{#user_persona}}你是{{user_persona}}，来采访吧。{{/user_persona}}请进。",""" +
                """"alternateGreetings":["{{user}}，{{#user_persona}}你是{{user_persona}}，{{/user_persona}}伞落在门口了。"]}""",
            journalistBrief,
            initialOutline,
        )
        val previewDoctor = generated.copy(playerName = "陈默", playerPersona = "医生")
        val coverRevisionPrompt = CardForgePromptLogic.buildCardPrompts(
            journalistBrief,
            initialOutline,
            previewDoctor,
            "把封面光线调亮",
        )
        val revisionBrief = Json.parseToJsonElement(coverRevisionPrompt.userPrompt).jsonObject.getValue("brief").jsonObject
        assertEquals("陈默", revisionBrief.getValue("playerName").jsonPrimitive.content)
        assertEquals("医生", revisionBrief.getValue("playerPersona").jsonPrimitive.content)
        // Model omits firstGreeting on cover-only revision: inherited placeholder greeting must still render final playerName.
        val revisedCard = parseCardDraft(
            """{"bookTitle":"暗房","name":"林砚舟","playerName":"旧名字","geminiMd":"# 林砚舟\n冲印店师傅。","coverImagePrompt":"明亮窗光"}""",
            journalistBrief,
            initialOutline,
            previous = previewDoctor,
        )
        assertEquals("陈默", revisedCard.playerName)
        assertEquals("医生", revisedCard.playerPersona)
        assertEquals("陈默，你是医生，来采访吧。请进。", toImportedCard(revisedCard).firstGreeting)

        // Placeholder rendering must never corrupt ordinary prose like "树林", "林野", or "主角是医生".
        val renamedLin = generated.copy(playerName = "林野", playerPersona = "记者")
        val importedLin = toImportedCard(renamedLin)
        assertTrue("穿过树林" in importedLin.geminiMd)
        assertTrue("主角是医生" in importedLin.geminiMd)
        assertFalse("树林野" in importedLin.geminiMd)
        assertFalse("林野野" in importedLin.geminiMd)
        assertTrue("玩家人设：记者" in importedLin.geminiMd)

        val renamedAndCleared = generated.copy(playerName = "陈默", playerPersona = "")
        val imported = toImportedCard(renamedAndCleared)
        assertEquals("陈默，请进。", imported.firstGreeting)
        assertEquals(listOf("陈默，伞落在门口了。"), imported.alternateGreetings)
        assertFalse("地方记者" in imported.geminiMd)
        assertFalse("地方记者" in imported.alternateGreetings.first())
        assertTrue("陈默" in imported.geminiMd)

        val novel = VaultNovelEntity(
            bookId = "card_p2", legacyProjectId = "card_p2", archetype = "classic_dual",
            name = imported.name, title = imported.bookTitle, heroineName = imported.name,
            playerName = imported.player, stage = 1, stageLabel = "开场", version = 1,
            archiveRev = imported.archiveRev, archiveFileHashesJson = "{}",
            geminiMd = imported.geminiMd, geminiBytes = imported.geminiMd.toByteArray().size.toLong(),
            geminiSha256 = SaveCore.sha256Hex(imported.geminiMd),
            bgEnabled = false, coverBgAssetKey = "", heroineAvatarAssetKey = "", prefsJson = "{}", lastUpdatedMs = 1L,
        )
        val altGreeting = VaultMessageEntity(
            bookId = "card_p2", sessionId = "s1", msgId = "m1", role = "assistant",
            text = imported.alternateGreetings.first(), kind = CARD_GREETING_KIND, sourceDevice = "android", tsMs = 1L,
        )
        val firstTurn = LocalPromptAssembler.assemble(
            novel, imported.files, listOf(altGreeting), "你好", "", emptyList(), emptyList(), Json,
        )
        assertFalse("地方记者" in firstTurn.systemPrompt)
        assertTrue("陈默" in firstTurn.systemPrompt)
        assertTrue(firstTurn.turns.any { it.role == "assistant" && it.content == "陈默，伞落在门口了。" })
    }

    @Test fun oversizedPlayerNameOrPersonaAndDelimitedSectionBoundariesAreEnforced() {
        val draft = parseCardDraft(
            """{"bookTitle":"暗房","name":"林砚舟","geminiMd":"# 林砚舟\n核心角色设定正文必须保留。"}""",
            brief,
        )
        val hugePersonaError = assertThrows(CardForgeException::class.java) {
            toImportedCard(draft.copy(playerPersona = "甲".repeat(16_384)))
        }
        assertEquals(DirectRelayFailureCategory.INVALID_CONFIG, hugePersonaError.category)

        val hugeNameError = assertThrows(CardForgeException::class.java) {
            toImportedCard(draft.copy(playerName = "名".repeat(16_384), playerPersona = ""))
        }
        assertEquals(DirectRelayFailureCategory.INVALID_CONFIG, hugeNameError.category)

        // Special regex replacement characters ($ and \) must be treated literally.
        val specialChars = toImportedCard(
            draft.copy(playerName = "A\$1\\B", playerPersona = "预算\$500\\月", firstGreeting = "{{user}}来了。"),
        )
        assertEquals("A\$1\\B来了。", specialChars.firstGreeting)
        assertTrue("预算\$500\\月" in specialChars.geminiMd)

        // Leading delimited identity block followed by "# 主角档案" must preserve the H1 heading and body.
        val leadingBlock = "<!-- zj:player-identity:start -->\n## 玩家设定（用户自选）\n- 玩家称呼：旧名\n" +
            "<!-- zj:player-identity:end -->\n\n# 主角档案\n正牌角色设定。"
        val preservedH1 = toImportedCard(draft.copy(geminiMd = leadingBlock, playerName = "我", playerPersona = ""))
        assertEquals("# 主角档案\n正牌角色设定。", preservedH1.geminiMd)

        val onlyBlock = "<!-- zj:player-identity:start -->\n## 玩家设定（用户自选）\n- 玩家称呼：旧名\n<!-- zj:player-identity:end -->"
        val emptyBodyError = assertThrows(CardForgeException::class.java) {
            toImportedCard(draft.copy(geminiMd = onlyBlock, playerName = "我", playerPersona = ""))
        }
        assertEquals(DirectRelayFailureCategory.INVALID_CONFIG, emptyBodyError.category)

        val largeBody = "林砚舟核心设定。".repeat(2_200)
        val imported = toImportedCard(draft.copy(geminiMd = largeBody, playerName = "陈默", playerPersona = "夜班修表匠"))
        assertTrue(imported.geminiMd.toByteArray(Charsets.UTF_8).size <= 48 * 1024)
        assertTrue("林砚舟核心设定" in imported.geminiMd)
        assertTrue("夜班修表匠" in imported.geminiMd)
    }

    @Test fun singlePassRenderingDelimitedOverflowAndOutlineFallbackWarningWork() {
        // Single-pass rendering must treat inserted placeholder-like user input literally without re-parsing.
        val literalUser = parseCardDraft(
            """{"bookTitle":"暗房","name":"林砚舟","geminiMd":"# 林砚舟\n{{#user_persona}}{{user}}是{{user_persona}}。{{/user_persona}}冲印店师傅。",""" +
                """"firstGreeting":"{{user}}，{{#user_persona}}你是{{user_persona}}。{{/user_persona}}请进。"}""",
            brief,
        )
        val literalImported = toImportedCard(literalUser.copy(playerName = "{{char}}", playerPersona = "{{user}}"))
        assertEquals("{{char}}，你是{{user}}。请进。", literalImported.firstGreeting)
        assertTrue("{{char}}是{{user}}。" in literalImported.geminiMd)

        // Clearing playerPersona strips conditional persona block inside geminiMd as well as greetings.
        val clearedBody = toImportedCard(literalUser.copy(playerName = "陈默", playerPersona = ""))
        assertFalse("地方记者" in clearedBody.geminiMd)
        assertTrue("冲印店师傅。" in clearedBody.geminiMd)
        assertFalse("陈默是" in clearedBody.geminiMd)

        // Outline fallback greeting adds a review warning while keeping template or user text intact.
        val templateOutline = parseOutline("""{"name":"林砚舟","openingHook":"{{user}}，先看底片。"}""", brief)
        val missingGreetingDraft = parseCardDraft("""{"name":"林砚舟","geminiMd":"冲印店师傅。"}""", brief, templateOutline)
        assertTrue(missingGreetingDraft.warnings.any { it.field == "firstGreeting" })
        assertEquals("陈默，先看底片。", toImportedCard(missingGreetingDraft.copy(playerName = "陈默")).firstGreeting)

        // Delimited identity block crossing the 48 KiB boundary inside model reply (parseCardDraft -> toImportedCard)
        val head = "甲".repeat(16_300) // ~48,900 bytes, close to 48 KiB
        val crossingBlock = "<!-- zj:player-identity:start -->\n## 玩家设定（用户自选）\n- 旧身份残留\n" +
            "乙".repeat(500) + "\n<!-- zj:player-identity:end -->"
        val parsedCrossing = parseCardDraft(
            buildJsonObject {
                put("bookTitle", "暗房")
                put("name", "林砚舟")
                put("geminiMd", "$head\n$crossingBlock")
            }.toString(),
            brief.copy(playerName = "我", playerPersona = ""),
        )
        assertFalse("zj:player-identity:start" in parsedCrossing.geminiMd)
        assertFalse("旧身份残留" in parsedCrossing.geminiMd)
        val crossingImported = toImportedCard(parsedCrossing)
        assertFalse("zj:player-identity:start" in crossingImported.geminiMd)
        assertFalse("旧身份残留" in crossingImported.geminiMd)
        assertTrue(crossingImported.geminiMd.toByteArray(Charsets.UTF_8).size <= 48 * 1024)

        // Reply containing ONLY an oversized delimited identity block must fail at parseCardDraft too.
        val giantOnlyBlock = "<!-- zj:player-identity:start -->\n" + "丙".repeat(17_000) + "\n<!-- zj:player-identity:end -->"
        val parseOnlyBlockErr = assertThrows(CardForgeException::class.java) {
            parseCardDraft(
                buildJsonObject {
                    put("name", "林砚舟")
                    put("geminiMd", giantOnlyBlock)
                }.toString(),
                brief,
            )
        }
        assertEquals(DirectRelayFailureCategory.JSON_PARSE, parseOnlyBlockErr.category)

        // Conditional persona block crossing the 48 KiB boundary must survive parseCardDraft intact and clear cleanly on commit.
        val crossingConditional = "$head\n{{#user_persona}}旧职业：{{user_persona}}，${"丁".repeat(300)}{{/user_persona}}"
        val parsedConditional = parseCardDraft(
            buildJsonObject {
                put("name", "林砚舟")
                put("geminiMd", crossingConditional)
            }.toString(),
            brief.copy(playerName = "陈默", playerPersona = "地方记者"),
        )
        val clearedConditional = toImportedCard(parsedConditional.copy(playerPersona = ""))
        assertFalse("旧职业" in clearedConditional.geminiMd)
        assertFalse("{{#user_persona}}" in clearedConditional.geminiMd)
        assertTrue(clearedConditional.geminiMd.toByteArray(Charsets.UTF_8).size <= 48 * 1024)

        // Greeting that expands beyond 48 KiB via repeated valid placeholder must be rejected rather than silently truncated.
        val expandedGreetingDraft = literalUser.copy(
            playerPersona = "夜班修表匠".repeat(100),
            firstGreeting = "{{user_persona}}".repeat(200),
        )
        val greetingOverflowErr = assertThrows(CardForgeException::class.java) {
            toImportedCard(expandedGreetingDraft)
        }
        assertEquals(DirectRelayFailureCategory.INVALID_CONFIG, greetingOverflowErr.category)
    }

    @Test fun openingBudgetCountsCleanRenderedTextAcrossLiteralAndConditionalNodes() {
        val draft = parseCardDraft("""{"name":"春和","geminiMd":"她精于校样。"}""", brief.copy(playerPersona = "记者"))
        val head = " \r\n{{#user_persona}}\t \uFEFF{{/user_persona}}\r\n"
        val tail = " {{#user_persona}}\r\n\uFEFF{{/user_persona}}\t "
        val line = "x".repeat(48 * 1024 - 2)
        val template = "$head$line\r\nb$tail"
        val imported = toImportedCard(draft.copy(firstGreeting = template, alternateGreetings = listOf(template)))
        assertEquals("$line\nb", imported.firstGreeting)
        assertEquals(listOf(imported.firstGreeting), imported.alternateGreetings)

        val overLimit = "$head$line\r\nb!$tail"
        for (tooLong in listOf(draft.copy(firstGreeting = overLimit), draft.copy(alternateGreetings = listOf(overLimit)))) {
            val error = assertThrows(CardForgeException::class.java) { toImportedCard(tooLong) }
            assertEquals(DirectRelayFailureCategory.INVALID_CONFIG, error.category)
        }

        val optional = "{{#user_persona}}身份补充{{/user_persona}}"
        val splitNewline = "$line\r$optional\nb"
        val anonymous = brief.copy(playerPersona = "")
        val omitted = """{"name":"春和","geminiMd":"她精于校样。"}"""
        val parsed = parseCardDraft(buildJsonObject {
            put("name", "春和")
            put("geminiMd", "她精于校样。")
            put("firstGreeting", splitNewline)
            put("alternateGreetings", JsonArray(listOf(JsonPrimitive(splitNewline))))
        }.toString(), anonymous)
        val generated = toImportedCard(parsed)
        assertEquals("$line\nb", generated.firstGreeting)
        assertEquals(listOf(generated.firstGreeting), generated.alternateGreetings)
        assertEquals(generated.firstGreeting, toImportedCard(parseCardDraft(omitted, anonymous, previous = parsed)).firstGreeting)

        val outline = parseOutline(buildJsonObject {
            put("name", "春和")
            put("openingHook", splitNewline)
        }.toString(), anonymous)
        assertEquals(generated.firstGreeting, toImportedCard(parseCardDraft(omitted, anonymous, outline)).firstGreeting)

        val unicode = renderPlaceholdersWithStatus("a\uD83D$optional\uDE00b\uD83D", "春和", "我", "", maxOutputBytes = 9)
        assertFalse(unicode.truncated)
        assertEquals("a😀b\uFFFD", unicode.text)
    }

    @Test fun intactConditionalTemplatesAtAndBeyondRawLimitUseTheEntryPointErrorCategory() {
        val start = "{{#user_persona}}"
        val end = "{{/user_persona}}"
        val prefix = "Draw.\n$start"
        val suffix = "$end\nDone."
        val filler = "a".repeat(128 * 1024 - prefix.length - suffix.length)
        val anonymous = brief.copy(playerName = "我", playerPersona = "")
        fun parseTemplate(body: String) = parseCardDraft(buildJsonObject {
            put("name", "春和")
            put("geminiMd", body)
        }.toString(), anonymous)

        val exact = parseTemplate("$prefix$filler$suffix")
        assertEquals("Draw.\n\nDone.", toImportedCard(exact).geminiMd)
        val firstBlock = start + "b".repeat(50 * 1024) + end
        val secondBlock = start + "c".repeat(80 * 1024) + end
        val sameBlockCrossingBothLimits = prefix + "原职业" + "x".repeat(128 * 1024) + suffix
        val oversizedTemplates = listOf("$prefix${filler}a$suffix", sameBlockCrossingBothLimits, "Draw.\n$firstBlock\n$secondBlock\nDone.")
        for (oversized in oversizedTemplates) {
            val modelError = assertThrows(CardForgeException::class.java) { parseTemplate(oversized) }
            assertEquals(DirectRelayFailureCategory.JSON_PARSE, modelError.category)
            val editError = assertThrows(CardForgeException::class.java) { toImportedCard(exact.copy(geminiMd = oversized)) }
            assertEquals(DirectRelayFailureCategory.INVALID_CONFIG, editError.category)
        }
    }

    @Test(timeout = 10_000L) fun unmatchedOpenersStayLiteralAndDoNotHideLaterSimpleTokens() {
        val open = "{{#user_persona}}"
        val close = "{{/user_persona}}"
        val run = open.repeat(35_000)
        val template = "$run{{USER}}/{{char}}"
        val rendered = renderPlaceholdersWithStatus(template, "春和", "{{char}}", "记者", maxOutputBytes = run.length + 64)
        assertFalse(rendered.truncated)
        assertEquals("$run{{char}}/春和", rendered.text)

        val nested = "${open}A${open}B{{user}}${close}C$close"
        assertEquals("A${open}B访客C$close", renderPlaceholdersWithStatus(nested, "春和", "访客", "记者").text)
        assertEquals("C$close", renderPlaceholdersWithStatus(nested, "春和", "访客", "").text)
    }
}
