package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.cardforge.*
import com.ye.zhijiantheater.data.relay.DirectRelayClient
import com.ye.zhijiantheater.data.relay.DirectRelayFailureCategory
import com.ye.zhijiantheater.data.relay.DirectRelayTurn
import com.ye.zhijiantheater.data.vault.VaultRelayCredentialStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

internal class CardForgeInterviewTest : LocalPromptReplayFixture() {
    private val logic = CardForgeInterviewLogic
    private val brief = ForgeBrief(premise = "失联的轨道站", playerName = "陆", extraConstraints = "不用性别代词")
    private val owner = "local:interview"
    private val question = ForgeInterviewQuestion("q1", "最后一次通信是谁发的？", options = listOf(
        ForgeInterviewOption("q1_o1", "前搭档", "只在未确认的选项里"),
    ))
    private val history = listOf(
        ForgeInterviewMessage("1", ForgeInterviewRole.USER, "想写科幻"),
        ForgeInterviewMessage("2", ForgeInterviewRole.ASSISTANT, "让通信成为线索。", listOf(question)),
    )
    private val input = "是前搭档，不写恋爱线。"
    private val unusedText = ForgeTextExecutor { _, _, _, _, _, _ -> error("不应调用文本执行器") }
    private val unusedImage = ForgeImageExecutor { _, _, _ -> error("不应生图") }
    private val unusedCommit = ForgeCardCommitter { _, _, _ -> error("不应入库") }

    @Test fun selectedAndCustomAnswersAreReadableAndEmptyAnswersDisappear() {
        val answers = listOf(
            ForgeInterviewAnswer("q", "舞台", listOf(" 轨道站", "", "轨道站"), " 停电之后 "),
            ForgeInterviewAnswer("r", "关系", customText = " 同事 "),
            ForgeInterviewAnswer("s", "无人回答", listOf(" ")),
            ForgeInterviewAnswer("t", "", listOf("允许留白")),
        )
        assertEquals("舞台：轨道站；停电之后\n关系：同事\n允许留白\n补充：不写恋爱线", logic.formatUserAnswerMessage(answers, " 不写恋爱线 "))
        assertEquals("", logic.formatUserAnswerMessage(listOf(answers[2]), " \n "))
    }

    @Test fun relayHistoryHasOnlyRecentMessagesQuestionTitlesAndCurrentBrief() {
        val old = (1..12).map { ForgeInterviewMessage("old$it", ForgeInterviewRole.USER, "旧轮次-$it") }
        val turns = logic.buildInterviewTurns(old + history, brief, " $input ")
        assertEquals(13, turns.size)
        assertEquals("旧轮次-3", turns.first().content)
        assertEquals(DirectRelayTurn("user", "想写科幻"), turns[10])
        assertEquals(DirectRelayTurn("assistant", "让通信成为线索。\n提问：${question.question}"), turns[11])
        assertEquals("user", turns.last().role)
        val current = turns.last().content
        listOf(brief.premise, brief.playerName, brief.extraConstraints, brief.challenge.label, brief.tone.label).forEach {
            assertTrue(current.contains(it))
        }
        assertFalse(current.contains("玩家人设："))
        assertTrue(current.endsWith(input))
    }

    @Test fun preferredFencedObjectPreservesEscapesAndNormalizesQuestionCards() {
        val raw = """
            {"reply":"围栏外"}
            ```JSON
            {"reply":"先看 {记录} 和 \"噪声\"。","briefPatch":{"settingStage":" 轨道站 ","unknown":1,"playerName":false},
             "questions":[null,{"question":" "},{"id":"q1","question":"舞台","multiSelect":true,"allowCustom":false,"options":[
             {"label":" "},{"id":"q1_o1","label":"失重","detail":"跳跃","recommended":true},{"label":"失重"},
             {"id":"q1_o1","label":"失压"},{"label":"断电"},{"label":"无声"},{"label":"超额"}]},
             {"question":"舞台"},{"id":"q1","question":"关系"},{"question":"超额"}],"readyToForge":true,"readinessHint":"已有张力",}
            ```
        """.trimIndent()
        val turn = logic.parseInterviewTurn(raw)
        assertEquals("先看 {记录} 和 \"噪声\"。", turn.reply)
        assertEquals(ForgeBriefPatch(settingStage = "轨道站"), turn.briefPatch)
        assertEquals(listOf("q1", "q2"), turn.questions.map { it.id })
        assertEquals(listOf("舞台", "关系"), turn.questions.map { it.question })
        val first = turn.questions.first()
        assertTrue(first.multiSelect)
        assertFalse(first.allowCustom)
        assertEquals(listOf("q1_o1", "q1_o2", "q1_o3", "q1_o4"), first.options.map { it.id })
        assertEquals(listOf("失重", "失压", "断电", "无声"), first.options.map { it.label })
        assertEquals(ForgeInterviewOption("q1_o1", "失重", "跳跃", true), first.options.first())
        assertEquals(ForgeInterviewQuestion("q2", "关系"), turn.questions.last())
        assertTrue(turn.readyToForge)
        assertEquals("已有张力", turn.readinessHint)
        assertEquals(turn, logic.parseInterviewTurn(raw))
    }

    @Test fun missingIdsAndMalformedOptionalFieldsLeaveUsableQuestionAndReply() {
        val raw = """说明 {无关} {"noise":1} {"questions":[{"question":"哪个入口？","options":[{"label":"气闸"}]}],"briefPatch":"错误"}"""
        val turn = logic.parseInterviewTurn(raw)
        val expected = ForgeInterviewQuestion("q1", "哪个入口？", options = listOf(ForgeInterviewOption("q1_o1", "气闸")))
        assertEquals(ForgeInterviewTurnResult(expected.question, questions = listOf(expected)), turn)
    }

    @Test fun readableTextSurvivesPlainResponsesAndBrokenEnvelopes() {
        val reply = "让玩家保留称呼。\n先从误报开始？"
        val expected = ForgeInterviewTurnResult(reply)
        assertEquals(expected, logic.parseInterviewTurn(" \uFEFF$reply\r\n"))
        assertEquals(expected, logic.parseInterviewTurn("```text\r\n$reply\r\n```"))
        assertEquals(expected, logic.parseInterviewTurn("$reply\n```json\n{\"questions\":["))
        assertEquals(expected, logic.parseInterviewTurn("""{"reply":"让玩家保留称呼。\n先从误报开始？","questions":["""))
        assertEquals(expected, logic.parseInterviewTurn("""{"reply":"让玩家保留称呼。\n先从误报开始？"""))
        assertEquals(expected, logic.parseInterviewTurn("```json\n{\"questions\":[\n```\n$reply"))
        assertEquals("把 {代号} 留白。", logic.parseInterviewTurn("把 {代号} 留白。").reply)
    }

    @Test fun emptyAndUnreadableJsonFailuresAreSanitized() {
        for (raw in listOf(" \uFEFF\n", "```json\n{\"questions\":[", """{"briefPatch":{"premise":"$secretKey"}""")) {
            val failure = assertThrows(CardForgeException::class.java) { logic.parseInterviewTurn(raw) }
            assertEquals(DirectRelayFailureCategory.JSON_PARSE, failure.category)
            assertNull(failure.cause)
            assertFalse(failure.message.orEmpty().contains(secretKey))
        }
    }

    @Test fun incrementalPatchUpdatesAllTenFieldsAndPreservesGenerationSettings() {
        val original = brief.copy(loreDensity = ForgeLoreDensity.RICH, generateAlternateGreeting = false)
        val raw = """
            {"reply":"敲定","briefPatch":{"premise":"误报","heroineName":"南星","playerName":"信使","playerPersona":"译员",
             "characterGender":" man ","settingStage":"废站","relationshipHook":"曾是宿敌","challenge":"high guard",
             "tone":"悬疑微暗","extraConstraints":"避开失忆","loreDensity":"COMPACT","generateAlternateGreeting":true}}
        """.trimIndent()
        val updated = logic.applyBriefPatch(original, logic.parseInterviewTurn(raw).briefPatch)
        assertEquals(original.copy(
            premise = "误报", heroineName = "南星", playerName = "信使", playerPersona = "译员", characterGender = ForgeCharacterGender.MALE,
            settingStage = "废站", relationshipHook = "曾是宿敌", challenge = ForgeChallengeLevel.HIGH_GUARD,
            tone = ForgeNarrativeTone.NOIR_MYSTERY,
            extraConstraints = "避开失忆",
        ), updated)
        val empty = ForgeBriefPatch(" ", "", " ", "\n", "robot", "", "", "?", "科幻", "")
        assertEquals(updated, logic.applyBriefPatch(updated, empty, "不用此兜底"))
    }

    @Test fun enumsAcceptNamesLabelsAndEnglishAliasesAndPremiseFallsBackOnlyWhenNeeded() {
        for (value in ForgeCharacterGender.entries) for (raw in listOf(value.name.lowercase(), value.label)) {
            assertEquals(value, logic.applyBriefPatch(brief, ForgeBriefPatch(characterGender = raw)).characterGender)
        }
        for (value in ForgeChallengeLevel.entries) for (raw in listOf(value.name.replace('_', '-'), value.label)) {
            assertEquals(value, logic.applyBriefPatch(brief, ForgeBriefPatch(challenge = raw)).challenge)
        }
        for (value in ForgeNarrativeTone.entries) for (raw in listOf(value.name.lowercase(), value.label)) {
            assertEquals(value, logic.applyBriefPatch(brief, ForgeBriefPatch(tone = raw)).tone)
        }
        val patch = ForgeBriefPatch(characterGender = "neutral", challenge = "easy", tone = "fantasy")
        val changed = logic.applyBriefPatch(brief.copy(characterGender = ForgeCharacterGender.FEMALE), patch)
        assertEquals(ForgeCharacterGender.UNSPECIFIED, changed.characterGender)
        assertEquals(ForgeChallengeLevel.GENTLE, changed.challenge)
        assertEquals(ForgeNarrativeTone.LIGHT_FANTASY, changed.tone)
        val fallback = "信号".repeat(150)
        assertEquals(fallback.take(240), logic.applyBriefPatch(ForgeBrief(), patch, " $fallback ").premise)
        assertEquals("新灵感", logic.applyBriefPatch(brief, ForgeBriefPatch(premise = " 新灵感 "), fallback).premise)
        assertEquals("", logic.applyBriefPatch(ForgeBrief(), patch, "\n").premise)
    }

    @Test fun transcriptKeepsNewestCompleteMessagesAndUnicodeScalarsWithinBudget() {
        val newest = ForgeInterviewMessage("3", ForgeInterviewRole.USER, "甲😀乙")
        val messages = history + newest
        val full = logic.formatTranscriptForGeneration(messages)
        assertEquals("用户：想写科幻\n\n导演：让通信成为线索。\n提问：${question.question}\n\n用户：甲😀乙", full)
        for (budget in -1..full.length) {
            val text = logic.formatTranscriptForGeneration(messages, budget)
            assertTrue(text.length <= budget.coerceAtLeast(0))
            assertEquals(text, String(text.toByteArray(Charsets.UTF_8), Charsets.UTF_8))
        }
        assertEquals("用户：甲😀乙", logic.formatTranscriptForGeneration(messages, 8))
        assertEquals("用户：😀乙", logic.formatTranscriptForGeneration(messages, 6))
        assertEquals("用户：乙", logic.formatTranscriptForGeneration(messages, 5))
        assertEquals("", logic.formatTranscriptForGeneration(messages, 0))
        assertEquals("", logic.formatTranscriptForGeneration(emptyList()))
        assertEquals(6000, logic.formatTranscriptForGeneration(listOf(newest.copy(text = "字".repeat(6100)))).length)
    }

    @Test fun engineSendsNativeChatRolesBudgetAndEffortAndRejectsBlankBeforeTransport() = runBlocking {
        val store = VaultRelayCredentialStore(temp.root.resolve("relay.enc"), testCodec(), json)
        val profile = store.upsertLocalProfile(
            owner, null, "工坊", "openai", "https://forge.example/v1", secretKey, "chat", listOf("chat"), "high", null, null, true,
        )
        val model = "relay:${profile.id}:chat"
        val (http, requests) = httpClient { _, _ -> sseBody("""{"reply":"继续聊","briefPatch":{"playerName":"陆"}}""") }
        val engine = engine(forgeChatExecutor(store, DirectRelayClient(http)))
        val result = engine.runInterviewTurn(owner, model, history, brief, input)
        assertEquals(ForgeInterviewTurnResult("继续聊", ForgeBriefPatch(playerName = "陆")), result)
        val request = requests.single()
        val relayTurns = request.getValue("messages").jsonArray.map {
            DirectRelayTurn(it.jsonObject.getValue("role").jsonPrimitive.content, it.jsonObject.getValue("content").jsonPrimitive.content)
        }
        val expectedSystem = DirectRelayTurn("system", logic.buildInterviewSystemPrompt())
        assertEquals(listOf(expectedSystem) + logic.buildInterviewTurns(history, brief, input), relayTurns)
        assertEquals("low", request.getValue("reasoning_effort").jsonPrimitive.content)
        assertEquals(2048, request.getValue("max_tokens").jsonPrimitive.int)
        assertEquals("chat", request.getValue("model").jsonPrimitive.content)
        val invalid = listOf(Triple(owner, model, " "), Triple("local:other", model, input), Triple(owner, "invalid", input))
        for ((key, selection, idea) in invalid) {
            val failure = assertThrows(CardForgeException::class.java) {
                runBlocking { engine.runInterviewTurn(key, selection, history, brief, idea) }
            }
            assertEquals(DirectRelayFailureCategory.INVALID_CONFIG, failure.category)
            if (idea.isBlank()) assertEquals("请先输入想法或选择回答", failure.message)
            assertFalse(failure.message.orEmpty().contains(secretKey))
        }
        assertEquals(1, requests.size)
    }

    private fun engine(chat: ForgeChatExecutor) = CardForgeEngine(
        temp.root, unusedText, unusedImage, unusedCommit, {}, chatExecutor = chat,
    )

    @Test fun cancellationAfterExecutorReturnsWinsOverInvalidModelOutput() {
        val engine = engine(ForgeChatExecutor { _, _, _, _, _, _ ->
            currentCoroutineContext().cancel(CancellationException("用户取消"))
            ""
        })
        assertThrows(CancellationException::class.java) { runBlocking { engine.runInterviewTurn(owner, "chat", history, brief, input) } }
    }

    @Test fun oldTextExecutorAdaptsChatAndBothGenerationStagesAcceptNotesOnly() = runBlocking {
        val transcript = logic.formatTranscriptForGeneration(history + ForgeInterviewMessage("3", ForgeInterviewRole.USER, input))
        val text = ForgeTextExecutor { key, model, system, user, budget, effort ->
            assertEquals(owner, key)
            assertEquals("chat", model)
            if (system == logic.buildInterviewSystemPrompt()) {
                val turns = logic.buildInterviewTurns(history, brief, input)
                assertEquals(turns.joinToString("\n\n") { "${it.role}: ${it.content}" }, user)
                assertEquals(2048, budget)
                assertEquals("low", effort)
                "继续聊"
            } else {
                val context = json.parseToJsonElement(user).jsonObject
                assertEquals(transcript, context.getValue("构思问答记录").jsonPrimitive.content)
                assertTrue(context.getValue("创作要求").jsonPrimitive.content.contains("雷区"))
                if (budget == 2048) """{"bookTitle":"盲区","heroineName":"南星"}"""
                else """{"bookTitle":"盲区","heroineName":"南星","geminiMd":"维修师","firstGreeting":"信号断了。"}"""
            }
        }
        val engine = CardForgeEngine(temp.root, text, unusedImage, unusedCommit, {})
        assertEquals(ForgeInterviewTurnResult("继续聊"), engine.runInterviewTurn(owner, "chat", history, brief, input))
        val outline = engine.generateOutline(owner, "chat", ForgeBrief(), interviewNotes = transcript)
        assertEquals("盲区", outline.bookTitle)
        assertEquals("盲区", engine.generateCard(owner, "chat", ForgeBrief(), outline, interviewNotes = transcript).bookTitle)
        assertEquals(CardForgePromptLogic.buildOutlinePrompts(brief), CardForgePromptLogic.buildOutlinePrompts(brief, interviewNotes = " "))
        assertEquals(CardForgePromptLogic.buildCardPrompts(brief), CardForgePromptLogic.buildCardPrompts(brief, interviewNotes = "\n"))
    }
}
