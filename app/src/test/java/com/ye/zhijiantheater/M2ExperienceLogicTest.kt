package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.ColophonBuilder
import com.ye.zhijiantheater.data.CustomActionPhrases
import com.ye.zhijiantheater.data.model.HighlightItem
import com.ye.zhijiantheater.data.model.ProjectMeta
import com.ye.zhijiantheater.data.model.SceneItem
import com.ye.zhijiantheater.data.model.SessionHealth
import com.ye.zhijiantheater.data.model.StoryMoment
import com.ye.zhijiantheater.data.model.StoryRecap
import com.ye.zhijiantheater.data.model.StoryTimePeriod
import com.ye.zhijiantheater.data.model.TheaterMessage
import com.ye.zhijiantheater.data.model.TheaterResponse
import com.ye.zhijiantheater.data.model.UnifiedSession
import com.ye.zhijiantheater.data.model.VolumeColophonCard
import com.ye.zhijiantheater.ui.M2ExperienceLogic
import org.junit.Assert.*
import org.junit.Test

class M2ExperienceLogicTest {
    private val threshold = M2ExperienceLogic.RETURN_RECAP_THRESHOLD_MS
    private val now = 100_000_000L
    private fun health(turns: Int = 0, tokens: Int = 0) =
        SessionHealth(turns = turns, totalContextTokens = tokens, hasStory = true)
    private fun theater() = TheaterResponse(
        project = ProjectMeta(id = "novel", title = "长街灯火", storyDate = "三月初二", stageLabel = "初识"),
        heroineName = "阿遥",
        activeSessionId = "volume-2",
        sessions = listOf(UnifiedSession(id = "volume-1", title = "旧卷"), UnifiedSession(id = "volume-2", title = "雨夜")),
        moment = StoryMoment(storyDate = "三月初三 18:30", stageLabel = "相知", stageShort = "相知",
            stopPoint = " 她停在门前。\n等待一个回答。 "),
        messages = listOf(TheaterMessage(id = "a", text = "灯光轻摇。她说：“今夜的雨，好像终于停了。”")),
    )

    @Test fun missingOrStorylessHealthHidesWaterline() {
        assertEquals("hidden", M2ExperienceLogic.computeWaterline(null).level)
        assertEquals("hidden", M2ExperienceLogic.computeWaterline(health(45, 160_000).copy(hasStory = false)).level)
    }

    @Test fun waterlineTurnThresholdsAreHiddenWarmAndHot() {
        for ((turns, expected) in listOf(0 to "hidden", 31 to "hidden", 32 to "warm", 38 to "warm", 39 to "hot", 45 to "hot")) {
            assertEquals("turns=$turns", expected, M2ExperienceLogic.computeWaterline(health(turns)).level)
        }
    }

    @Test fun tokenThresholdsIncludeExactSeventyAndEightyFivePercent() {
        for ((tokens, expected) in listOf(111_999 to "hidden", 112_000 to "warm", 135_999 to "warm", 136_000 to "hot")) {
            assertEquals("tokens=$tokens", expected, M2ExperienceLogic.computeWaterline(health(1, tokens)).level)
        }
    }

    @Test fun waterlineRatioClampsAndUsesLargerSignal() {
        assertEquals(1f, M2ExperienceLogic.computeWaterline(health(100, 900_000)).ratio, 0f)
        assertEquals(0f, M2ExperienceLogic.computeWaterline(health(-1, -1)).ratio, 0f)
        assertEquals(0.8f, M2ExperienceLogic.computeWaterline(health(1, 128_000)).ratio, 0.0001f)
        val hot = M2ExperienceLogic.computeWaterline(health(39))
        assertEquals(39, hot.turns)
        assertTrue(hot.promptHint.contains("封卷"))
    }

    @Test fun cacheDropRequiresSixTurnsAndPreviouslySeenCache() {
        for (turns in listOf(0, 5, 6, 10)) {
            val waterline = M2ExperienceLogic.computeWaterline(health(turns).copy(seenCacheHit = true, cacheHitRatePct = 44))
            assertEquals(turns >= 6, waterline.cacheDropped)
            assertEquals(if (turns >= 6) "hot" else "hidden", waterline.level)
        }
        assertEquals("hidden", M2ExperienceLogic.computeWaterline(health(6).copy(cacheHitRatePct = 1)).level)
        assertEquals("hidden", M2ExperienceLogic.computeWaterline(health(6).copy(seenCacheHit = true)).level)
        assertEquals("hidden", M2ExperienceLogic.computeWaterline(health(6).copy(seenCacheHit = true, cacheHitRatePct = 45)).level)
    }

    @Test fun explicitClockHourBoundariesCoverEveryPeriod() {
        val expected = mapOf(0 to StoryTimePeriod.NIGHT, 4 to StoryTimePeriod.NIGHT,
            5 to StoryTimePeriod.MORNING, 10 to StoryTimePeriod.MORNING,
            11 to StoryTimePeriod.AFTERNOON, 16 to StoryTimePeriod.AFTERNOON,
            17 to StoryTimePeriod.DUSK, 19 to StoryTimePeriod.DUSK,
            20 to StoryTimePeriod.NIGHT, 23 to StoryTimePeriod.NIGHT)
        for ((hour, period) in expected) {
            assertEquals("$hour:00", period, M2ExperienceLogic.detectStoryTimePeriod("第三日 $hour:00", ""))
        }
    }

    @Test fun clockSupportsFullWidthColonChineseHourAndStopPoint() {
        assertEquals(StoryTimePeriod.MORNING, M2ExperienceLogic.detectStoryTimePeriod("06：30", ""))
        assertEquals(StoryTimePeriod.AFTERNOON, M2ExperienceLogic.detectStoryTimePeriod("", "14点到了"))
        assertEquals(StoryTimePeriod.DUSK, M2ExperienceLogic.detectStoryTimePeriod("18时", ""))
        assertEquals(StoryTimePeriod.NIGHT, M2ExperienceLogic.detectStoryTimePeriod("22:15", "清晨的回忆"))
    }

    @Test fun chineseKeywordsCoverAllFourPeriods() {
        val words = mapOf(StoryTimePeriod.MORNING to listOf("清晨", "早晨", "早上", "晨光", "上午"),
            StoryTimePeriod.AFTERNOON to listOf("午后", "下午", "正午", "中午", "午饭"),
            StoryTimePeriod.DUSK to listOf("黄昏", "傍晚", "夕阳", "日落", "薄暮"),
            StoryTimePeriod.NIGHT to listOf("深夜", "午夜", "凌晨", "夜色", "晚上"))
        for ((period, keywords) in words) for (word in keywords) {
            assertEquals(word, period, M2ExperienceLogic.detectStoryTimePeriod("", "$word，她来到长街。"))
            assertEquals(word, period, M2ExperienceLogic.detectStoryTimePeriod(word, ""))
        }
    }

    @Test fun unknownOrInvalidTimeHasNeutralFallback() {
        for (sample in listOf("", "三月初三", "她微微点头。", "24:00", "123:45")) {
            assertEquals(sample, StoryTimePeriod.NEUTRAL, M2ExperienceLogic.detectStoryTimePeriod(sample, ""))
        }
    }

    @Test fun returnRecapRequiresValidExitAndFullSixHours() {
        assertNull(M2ExperienceLogic.buildReturnRecap(theater(), 0L, now))
        assertNull(M2ExperienceLogic.buildReturnRecap(theater(), -1L, now))
        assertNull(M2ExperienceLogic.buildReturnRecap(theater(), now + 1, now))
        assertNull(M2ExperienceLogic.buildReturnRecap(theater(), now - threshold + 1, now))
        assertNotNull(M2ExperienceLogic.buildReturnRecap(theater(), now - threshold, now))
    }

    @Test fun returnRecapIsCleanThreeLineSnapshot() {
        val th = theater().copy(messages = theater().messages + listOf(
            TheaterMessage(role = "user", text = "追问"),
            TheaterMessage(text = "调试", isOoc = true),
            TheaterMessage(text = "存档回执", kind = "save")))
        val result = requireNotNull(M2ExperienceLogic.buildReturnRecap(th, now - threshold, now))
        assertEquals("novel", result.projectId)
        assertEquals(6, result.awayHours)
        assertEquals("三月初三 18:30 · 相知", result.timeAndStage)
        assertEquals("她停在门前。 等待一个回答。", result.stopPointLine)
        assertEquals(th.messages.first().text, result.lastLine)
        assertFalse(listOf(result.timeAndStage, result.stopPointLine, result.lastLine).any { it.contains('\n') })
    }

    @Test fun returnRecapFallsBackToProjectRelationAndSavedRecap() {
        val th = theater().copy(moment = StoryMoment(relationSummary = "彼此信任"), messages = emptyList(),
            recap = StoryRecap(text = " 她说\n 再见。 "))
        val result = requireNotNull(M2ExperienceLogic.buildReturnRecap(th, now - threshold - 3_600_000, now))
        assertEquals("三月初二 · 初识", result.timeAndStage)
        assertEquals("彼此信任", result.stopPointLine)
        assertEquals("她说 再见。", result.lastLine)
        assertEquals(7, result.awayHours)
    }

    @Test fun returnRecapTruncatesLongTextAndSkipsEmptyContent() {
        val longText = "长".repeat(200)
        val th = theater().copy(moment = StoryMoment(stopPoint = longText), messages = listOf(TheaterMessage(text = longText)))
        val result = requireNotNull(M2ExperienceLogic.buildReturnRecap(th, now - threshold, now))
        assertEquals(72, result.stopPointLine.length)
        assertEquals("…" + longText.takeLast(96), result.lastLine)
        assertNull(M2ExperienceLogic.buildReturnRecap(TheaterResponse(), now - threshold, now))
    }

    @Test fun returnRecapStripsMarkdownAndBeautifiesQuotes() {
        val rawMsg = "> *她勾了勾唇角，补上一句大实话。* **\"对了，昨晚看了`早餐厅`[开放时间](https://x)，~~冷的~~热乎的牦牛肉面。\"**\n---"
        val th = theater().copy(
            moment = StoryMoment(stopPoint = "## **周五 07:30** · __退房前__"),
            messages = listOf(TheaterMessage(text = rawMsg)),
        )
        val result = requireNotNull(M2ExperienceLogic.buildReturnRecap(th, now - threshold, now))
        assertEquals("周五 07:30 · 退房前", result.stopPointLine)
        assertEquals("她勾了勾唇角，补上一句大实话。 “对了，昨晚看了早餐厅开放时间，冷的热乎的牦牛肉面。”", result.lastLine)
        assertFalse(result.lastLine.contains('*'))
        assertFalse(result.lastLine.contains('`'))
        assertFalse(result.lastLine.contains("~~"))

        val literal = "房间约 2*3 米，门卡尾号 12****34。"
        assertEquals(literal, M2ExperienceLogic.stripRecapMarkdown("*$literal*"))
    }

    @Test fun phrasesTrimNestedAsciiAndFullWidthParentheses() {
        for (input in listOf("  轻叹  ", "(轻叹)", "（轻叹）", " (( （轻叹） )) ")) {
            assertEquals(input, "轻叹", CustomActionPhrases.sanitize(input))
        }
        assertEquals("看着（她）", CustomActionPhrases.sanitize("看着（她）"))
        assertEquals("", CustomActionPhrases.sanitize("（ () ）"))
        assertEquals("(未完", CustomActionPhrases.sanitize("(未完"))
    }

    @Test fun phrasesLimitLengthWithoutSplittingSurrogatePair() {
        assertEquals("字".repeat(24), CustomActionPhrases.sanitize("字".repeat(50)))
        assertEquals("字".repeat(23), CustomActionPhrases.sanitize("字".repeat(23) + "😀"))
        assertEquals("😀".repeat(12), CustomActionPhrases.sanitize("😀".repeat(13)))
    }

    @Test fun phrasesDropBlanksAndDuplicatesBeforeCappingAtTwelve() {
        val inputs = listOf("", "()", "动作", "（动作）") + (1..20).map { "动作$it" }
        val result = CustomActionPhrases.normalize(inputs)
        assertEquals(12, result.size)
        assertEquals(listOf("动作") + (1..11).map { "动作$it" }, result)
        assertEquals(listOf("长".repeat(24)), CustomActionPhrases.normalize(listOf("长".repeat(30), "长".repeat(40))))
    }

    @Test fun emptyAndInvalidPhraseListsUseDefaults() {
        assertEquals(listOf("轻叹了口气", "垂眼看她", "伸手接过", "停顿片刻"), CustomActionPhrases.withDefaults(emptyList()))
        assertEquals(CustomActionPhrases.defaults, CustomActionPhrases.withDefaults(listOf(" ", "（）")))
        assertEquals(listOf("自定义"), CustomActionPhrases.withDefaults(listOf("自定义")))
    }

    @Test fun colophonCopiesSealedSessionAndVersionMetadata() {
        val card = ColophonBuilder.build(theater().copy(health = health(23)), "收尾", 8, 123L, "fixed")
        assertEquals("col_123_fixed", card.id)
        assertEquals("novel", card.projectId)
        assertEquals("volume-2", card.sessionId)
        assertEquals("长街灯火", card.novelTitle)
        assertEquals("阿遥", card.heroineName)
        assertEquals("雨夜", card.volumeTitle)
        assertEquals("三月初三 18:30", card.storyDate)
        assertEquals("相知", card.stageLabel)
        assertEquals(8, card.archiveVersion)
        assertEquals(23, card.turns)
        assertEquals(requireNotNull(theater().moment).stopPoint, card.summary)
        assertEquals("收尾", card.closingExcerpt)
        assertEquals(123L, card.createdAt)
    }

    @Test fun colophonPrefersLatestBookmarkOnlyWithinSealedSession() {
        val th = theater().copy(highlights = listOf(
            HighlightItem(sessionId = "volume-2", text = "旧摘句", savedAt = 1),
            HighlightItem(sessionId = "volume-1", text = "别卷最新摘句", savedAt = 999),
            HighlightItem(sessionId = "volume-2", text = " 最新摘句 ", savedAt = 50),
            HighlightItem(sessionId = "volume-2", text = " ", savedAt = 100)))
        assertEquals("最新摘句", ColophonBuilder.highlightQuote(th))
    }

    @Test fun colophonFallsBackToBestQuotationFromLastStoryTurn() {
        val th = theater().copy(messages = listOf(
            TheaterMessage(text = "她说：“旧日的长句，不该入选这次的收藏。”"),
            TheaterMessage(role = "user", text = "问她"),
            TheaterMessage(text = "她说：“好。”又说：“愿我们从此可以一起等春天。”"),
            TheaterMessage(text = "((存档完成))"),
            TheaterMessage(text = "存档完成", kind = "save"),
            TheaterMessage(text = "后台提示", isOoc = true)))
        assertEquals("愿我们从此可以一起等春天。", ColophonBuilder.highlightQuote(th))
    }

    @Test fun colophonHandlesUnquotedAndEmptyStories() {
        assertEquals("她在等你。", ColophonBuilder.highlightQuote(theater().copy(messages = listOf(TheaterMessage(text = "长街无声。她在等你。")))))
        assertEquals("", ColophonBuilder.highlightQuote(TheaterResponse()))
        assertEquals("", ColophonBuilder.lastStoryTurn(TheaterResponse(messages = listOf(TheaterMessage(text = "存档已更新")))))
    }

    @Test fun colophonFallsBackWithoutMomentOrSessionTitleAndCountsAssistantTurns() {
        val th = theater().copy(moment = null, sessions = emptyList(),
            project = theater().project.copy(title = "", name = "项目名", suggestedChapterTitle = "下一章"),
            messages = listOf(TheaterMessage(text = "正文"), TheaterMessage(role = "user", text = "我"),
                TheaterMessage(text = "OOC", isOoc = true)))
        val card = ColophonBuilder.build(th, "尾".repeat(400), null, now, "fixed")
        assertEquals("项目名", card.novelTitle)
        assertEquals("下一章", card.volumeTitle)
        assertEquals("三月初二", card.storyDate)
        assertEquals("初识", card.stageLabel)
        assertEquals(1, card.turns)
        assertEquals(320, card.closingExcerpt.length)
        assertNull(card.archiveVersion)
        assertEquals("未命名卷", ColophonBuilder.build(TheaterResponse(), "", null).volumeTitle)
    }

    @Test fun colophonUsesLatestSceneThenBackdrop() {
        val th = theater().copy(bgImageUrl = "backdrop", scenes = listOf(SceneItem(fullUrl = "first"), SceneItem(fullUrl = "last")))
        assertEquals("last", ColophonBuilder.build(th, "", null).coverImageUrl)
        assertEquals("backdrop", ColophonBuilder.build(th.copy(scenes = emptyList()), "", null).coverImageUrl)
    }

    @Test fun colophonCollectionSortsNewestFirstAndKeepsOnlyForty() {
        val cards = (0L..49L).map { VolumeColophonCard(id = "c$it", createdAt = it) }.reversed()
        val sorted = ColophonBuilder.newestFirst(cards.shuffled(kotlin.random.Random(7)))
        assertEquals(40, sorted.size)
        assertEquals((49L downTo 10L).toList(), sorted.map { it.createdAt })
        assertTrue(ColophonBuilder.newestFirst(emptyList()).isEmpty())
    }
}
