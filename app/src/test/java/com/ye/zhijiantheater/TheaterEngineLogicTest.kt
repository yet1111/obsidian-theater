package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.model.HealthAdvice
import com.ye.zhijiantheater.data.model.LocalTypographyStyle
import com.ye.zhijiantheater.data.model.LocalLoreEntry
import com.ye.zhijiantheater.data.model.LoreCardItem
import com.ye.zhijiantheater.data.model.MemoryPinItem
import com.ye.zhijiantheater.data.model.QuotaBucket
import com.ye.zhijiantheater.data.model.QuotaGroup
import com.ye.zhijiantheater.data.model.QuotaResponse
import com.ye.zhijiantheater.data.model.SendReceiptStatus
import com.ye.zhijiantheater.data.model.SessionHealth
import com.ye.zhijiantheater.data.model.TheaterMessage
import com.ye.zhijiantheater.ui.DirectorNoteComposer
import com.ye.zhijiantheater.ui.LocalTypography
import com.ye.zhijiantheater.ui.LorebookLogic
import com.ye.zhijiantheater.ui.SearchMatcher
import com.ye.zhijiantheater.ui.SendReceiptStateMachine
import com.ye.zhijiantheater.ui.SessionHealthLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TheaterEngineLogicTest : SseEventContract() {
    private fun pin(text: String, enabled: Boolean = true) = MemoryPinItem(id = text, text = text, enabled = enabled)
    private fun message(id: String, text: String, ooc: Boolean = false) = TheaterMessage(id = id, text = text, isOoc = ooc)
    private fun lore(id: String, vararg keywords: String, alwaysActive: Boolean = false,
        enabled: Boolean = true, content: String = "设定$id") = LocalLoreEntry(
        id = id, title = id, keywords = keywords.toList(), content = content,
        alwaysActive = alwaysActive, enabled = enabled)

    @Test fun loreKeywordsSplitChineseAndEnglishDelimitersAndTrimWhitespace() {
        assertEquals(listOf("雨夜", "Moon", "山谷", "守卫", "灯火", "黎明", "海岸", "雪"),
            LorebookLogic.parseKeywords("  雨夜,Moon，山谷、守卫;灯火；黎明\n海岸\r\n雪  "))
        assertTrue(LorebookLogic.parseKeywords(" ,，、;；\n\r \t").isEmpty())
    }

    @Test fun loreKeywordsDeduplicateIgnoringCaseAndKeepOriginalSpelling() {
        assertEquals(listOf("Moon", "雨夜", "SUN"),
            LorebookLogic.parseKeywords(" Moon,moon,MOON,雨夜,雨夜,SUN,sun"))
    }

    @Test fun loreKeywordsLimitLengthBeforeDeduplicationAndKeepFirstTwenty() {
        val prefix = "长".repeat(32)
        val parsed = LorebookLogic.parseKeywords("${prefix}甲,${prefix}乙," + (1..25).joinToString(",") { "词$it" })
        assertEquals(20, parsed.size)
        assertEquals(prefix, parsed.first())
        assertEquals((1..19).map { "词$it" }, parsed.drop(1))
        assertTrue(parsed.all { it.length <= 32 })
    }

    @Test fun loreMatchesAlwaysActiveFirstThenKeywordsIgnoringCaseInStableOrder() {
        val entries = listOf(lore("moon", "MOON"), lore("always1", alwaysActive = true),
            lore("rain", "rain"), lore("always2", alwaysActive = true), lore("miss", "sun"))
        assertEquals(listOf("always1", "always2", "moon", "rain"),
            LorebookLogic.matchLocalLore(entries, "moonlight and RAIN").map { it.id })
        assertEquals(listOf("always1", "always2"), LorebookLogic.matchLocalLore(entries, "").map { it.id })
    }

    @Test fun loreMatchingSkipsDisabledBlankContentAndEmptyKeywords() {
        val entries = listOf(lore("disabled", "rain", enabled = false),
            lore("disabledAlways", alwaysActive = true, enabled = false),
            lore("blank", alwaysActive = true, content = " \n\t"),
            lore("empty", "", " ", "\n"), lore("noKeywords"), lore("hit", " Rain "))
        assertEquals(listOf("hit"), LorebookLogic.matchLocalLore(entries, "RAIN").map { it.id })
    }

    @Test fun loreMatchesDeduplicateByIdBeforeApplyingLimit() {
        val entries = listOf(lore("same", "hit"), lore("same", alwaysActive = true),
            lore("second", "hit"), lore("third", "hit"), lore("fourth", "hit"), lore("fifth", "hit"))
        val result = LorebookLogic.matchLocalLore(entries, "hit")
        assertEquals(listOf("same", "second", "third", "fourth"), result.map { it.id })
        assertTrue(result.first().alwaysActive)
        assertEquals(listOf("same"), LorebookLogic.matchLocalLore(entries, "hit", 1).map { it.id })
        assertEquals(5, LorebookLogic.matchLocalLore(entries, "hit", 10).size)
        assertTrue(LorebookLogic.matchLocalLore(entries, "hit", 0).isEmpty())
        assertTrue(LorebookLogic.matchLocalLore(entries, "hit", -1).isEmpty())
    }

    @Test fun loreNativeFiltersHandleHitsGuardsBackgroundAndCustom() {
        val cards = listOf(LoreCardItem(id = "guard", category = "GuArD", lastHitTurn = 0),
            LoreCardItem(id = "background"), LoreCardItem(id = "stage", category = "stage", lastHitTurn = 4))
        assertEquals(listOf(cards[0], cards[2]), LorebookLogic.filterNativeCards(cards, "hit", ""))
        assertEquals(listOf(cards[0]), LorebookLogic.filterNativeCards(cards, "guard", ""))
        assertEquals(cards.drop(1), LorebookLogic.filterNativeCards(cards, "background", ""))
        assertTrue(LorebookLogic.filterNativeCards(cards, "custom", "").isEmpty())
        assertEquals(cards, LorebookLogic.filterNativeCards(cards, "all", ""))
        assertEquals(cards, LorebookLogic.filterNativeCards(cards, "unknown", "  "))
    }

    @Test fun loreNativeSearchChecksEverySearchableFieldAndCombinesWithCategory() {
        val cards = listOf(LoreCardItem(id = "KEY-id"), LoreCardItem(id = "2", title = "Key title"),
            LoreCardItem(id = "3", file = "Key.md"), LoreCardItem(id = "4", reminder = "A KEY reminder"),
            LoreCardItem(id = "5", category = "guard", keywords = listOf("lock", "keyWord")),
            LoreCardItem(id = "6", category = "key"))
        assertEquals(cards.take(5), LorebookLogic.filterNativeCards(cards, "all", "  kEy  "))
        assertEquals(listOf(cards[4]), LorebookLogic.filterNativeCards(cards, "guard", "key"))
        assertTrue(LorebookLogic.filterNativeCards(cards, "all", "missing").isEmpty())
    }

    @Test fun loreCustomSearchChecksTitleContentAndKeywordsIncludingDisabledEntries() {
        val entries = listOf(lore("Rain Title"), lore("content", content = "RAIN on the roof"),
            lore("keyword", "rain", enabled = false), lore("RAIN-id").copy(title = "other", content = "other"))
        assertEquals(entries.take(3), LorebookLogic.filterCustomEntries(entries, " Rain "))
        assertEquals(entries, LorebookLogic.filterCustomEntries(entries, " \n"))
        assertTrue(LorebookLogic.filterCustomEntries(entries, "missing").isEmpty())
    }

    @Test fun loreDirectorNotesPrioritizeOneShotPinsNativeThenCustom() {
        val notes = LorebookLogic.buildCombinedDirectorNotes("  本轮便笺  ",
            listOf(pin("  记忆钉  "), pin("禁用", false), pin(" \t")),
            listOf(LoreCardItem(title = "誓约", reminder = "不可背誓")),
            listOf(lore("星海", content = "  星海设定  ")))
        assertEquals(listOf("本轮便笺", "记忆钉", "【世界书点名参考 · 誓约】不可背誓", "【补充世界书 · 星海】星海设定"), notes)
    }

    @Test fun loreDirectorNotesFallbackToNativeFileOrTitleAndCustomDefaultTitle() {
        val notes = LorebookLogic.buildCombinedDirectorNotes("", emptyList(),
            listOf(LoreCardItem(title = "誓约", file = "oath.md"), LoreCardItem(title = "山谷", file = "  ")),
            listOf(lore(" ", content = "内容")))
        assertEquals(listOf("【世界书点名参考 · 誓约】请在本轮重点遵循世界书《oath.md》中的设定细节",
            "【世界书点名参考 · 山谷】请在本轮重点遵循世界书《山谷》中的设定细节", "【补充世界书 · 设定】内容"), notes)
    }

    @Test fun loreDirectorNotesNormalizeLineEndingsAndClampEverySourceTo260Characters() {
        assertEquals(listOf("A\nB\nC"), LorebookLogic.buildCombinedDirectorNotes(" A\r\nB\rC ", emptyList(), emptyList(), emptyList()))
        val notes = LorebookLogic.buildCombinedDirectorNotes("一".repeat(400), listOf(pin("钉".repeat(400))),
            listOf(LoreCardItem(title = "原生", reminder = "长".repeat(400))), listOf(lore("自定", content = "设".repeat(400))))
        assertEquals(listOf(260, 260, 260, 260), notes.map { it.length })
    }

    @Test fun loreDirectorNotesLimitToTwelveItemsBeforeLowerPrioritySources() {
        val notes = LorebookLogic.buildCombinedDirectorNotes("一次", (1..20).map { pin("钉$it") },
            listOf(LoreCardItem(title = "原生")), listOf(lore("自定")))
        assertEquals(listOf("一次") + (1..11).map { "钉$it" }, notes)
    }

    @Test fun loreDirectorNotesTruncateLastItemToExactly1400Characters() {
        val notes = LorebookLogic.buildCombinedDirectorNotes("一".repeat(260), (1..9).map { pin("钉".repeat(260)) },
            listOf(LoreCardItem(title = "原生")), listOf(lore("自定")))
        assertEquals(6, notes.size)
        assertEquals(listOf(260, 260, 260, 260, 260, 100), notes.map { it.length })
        assertEquals(1400, notes.sumOf { it.length })
        assertEquals("一".repeat(260), notes.first())
    }

    @Test fun loreDirectorNotesTruncateWithFortyRemainingButStopWithThirtyNine() {
        fun compose(budget: Int) = LorebookLogic.buildCombinedDirectorNotes("一".repeat(60),
            listOf(pin("二".repeat(70)), pin("短")), emptyList(), emptyList(), maxTotalChars = budget)
        assertEquals(listOf("一".repeat(60), "二".repeat(40)), compose(100))
        assertEquals(listOf("一".repeat(60)), compose(99))
        assertEquals(listOf("一".repeat(60), "二".repeat(70)), compose(130))
    }

    @Test fun loreDirectorNotesRespectCustomBudgetsAndNonPositiveLimits() {
        fun compose(items: Int = 12, itemChars: Int = 260, totalChars: Int = 1400) =
            LorebookLogic.buildCombinedDirectorNotes("abcde", listOf(pin("fghij")), emptyList(), emptyList(),
                maxItems = items, maxItemChars = itemChars, maxTotalChars = totalChars)
        assertEquals(listOf("ab", "fg"), compose(itemChars = 2, totalChars = 4))
        assertEquals(listOf("abcde"), compose(items = 1))
        for (limit in listOf(0, -1)) {
            assertTrue(compose(items = limit).isEmpty())
            assertTrue(compose(itemChars = limit).isEmpty())
            assertTrue(compose(totalChars = limit).isEmpty())
        }
        assertTrue(LorebookLogic.buildCombinedDirectorNotes("  ", listOf(pin(" "), pin("off", false)), emptyList(), emptyList()).isEmpty())
    }

    @Test fun loreDirectorNotesCompositionLeavesInputEntriesAndPinsUnchanged() {
        val pins = mutableListOf(pin("钉"))
        val entries = mutableListOf(lore("moon", "Moon"))
        val cards = mutableListOf(LoreCardItem(id = "native", title = "山谷"))
        val first = LorebookLogic.buildCombinedDirectorNotes("一次", pins, cards, entries)
        assertEquals(first, LorebookLogic.buildCombinedDirectorNotes("一次", pins, cards, entries))
        assertEquals(listOf(pin("钉")), pins)
        assertEquals(listOf(lore("moon", "Moon")), entries)
        assertEquals(listOf(LoreCardItem(id = "native", title = "山谷")), cards)
    }

    @Test fun directorNotesIgnoreDisabledBlankAndDuplicatePins() {
        val notes = DirectorNoteComposer.compose("继续", listOf(pin("  雨夜  "), pin("雨夜"), pin(" "), pin("禁用", false)), "")
        assertEquals(listOf("雨夜"), notes)
    }

    @Test fun directorNotesWithoutOneShotStopAtTwelveInOriginalOrder() {
        val notes = DirectorNoteComposer.compose("继续", (1..20).map { pin("记忆$it") }, "")
        assertEquals((1..12).map { "记忆$it" }, notes)
    }

    @Test fun directorNotesPrioritizeTrimmedOneShotFirstAndPackUpToTwelve() {
        val notes = DirectorNoteComposer.compose("继续", (1..20).map { pin("记忆$it") }, "  此刻下雪  ")
        assertEquals(12, notes.size)
        assertEquals("此刻下雪", notes.first())
        assertEquals((1..11).map { "记忆$it" }, notes.drop(1))
    }

    @Test fun directorNotesPrioritizeOneShotWithinServerCharBudget() {
        val longPins = (1..8).map { i -> pin("第${i}条：" + "细".repeat(196)) }
        val oneShot = "本轮先留在车里慢慢聊"
        val notes = DirectorNoteComposer.compose("继续", longPins, oneShot)
        assertEquals(oneShot, notes.first())
        assertTrue(notes.sumOf { it.length } <= DirectorNoteComposer.MAX_TOTAL_CHARS)
    }

    @Test fun directorNotesDeduplicateOneShotAgainstPinsWithoutDoubleAttaching() {
        val notes = DirectorNoteComposer.compose("继续", listOf(pin("雪"), pin("雨"), pin("雪")), "雪")
        assertEquals(listOf("雪", "雨"), notes)
    }

    @Test fun directorNotesDoNotAttachToOocIncludingMultilineWhitespace() {
        val text = " \n((导演：\n暂时停笔))\t"
        assertTrue(DirectorNoteComposer.isOoc(text))
        assertTrue(DirectorNoteComposer.compose(text, listOf(pin("雨")), "雪").isEmpty())
    }

    @Test fun directorNotesRequireWholeMessageToBeOoc() {
        for (text in listOf("正文 ((注释))", "((注释)) 正文", "(注释)", "((未闭合")) {
            assertFalse(text, DirectorNoteComposer.isOoc(text))
            assertEquals(listOf("雪"), DirectorNoteComposer.compose(text, emptyList(), "雪"))
        }
    }

    @Test fun directorNotesCompositionDoesNotConsumeOrMutateInputs() {
        val pins = mutableListOf(pin("雨"))
        val oneShot = "一次便笺"
        val first = DirectorNoteComposer.compose("正文", pins, oneShot)
        assertEquals(first, DirectorNoteComposer.compose("正文", pins, oneShot))
        assertEquals(listOf(pin("雨")), pins)
        assertEquals("一次便笺", oneShot)
    }

    @Test fun emptyDirectorNotesRemainEmpty() {
        assertTrue(DirectorNoteComposer.compose("正文", emptyList(), " \n ").isEmpty())
    }

    @Test fun searchIsCaseInsensitiveTrimsQueryAndPreservesMessageOrder() {
        val messages = listOf(message("a", "Moon rises"), message("b", "sun"), message("c", "MOON sets"))
        assertEquals(listOf("a", "c"), SearchMatcher.match(messages, "  mOoN ", false))
    }

    @Test fun searchHidesOocUnlessExplicitlyShown() {
        val messages = listOf(message("a", "雨"), message("b", "雨", true))
        assertEquals(listOf("a"), SearchMatcher.match(messages, "雨", false))
        assertEquals(listOf("a", "b"), SearchMatcher.match(messages, "雨", true))
    }

    @Test fun searchTreatsRegexSymbolsLiterally() {
        val messages = listOf(message("literal", "她写下 a.*b"), message("other", "axxxb"))
        assertEquals(listOf("literal"), SearchMatcher.match(messages, "a.*b", false))
    }

    @Test fun searchDeduplicatesMatchingMessageIds() {
        assertEquals(listOf("same"), SearchMatcher.match(listOf(message("same", "雪"), message("same", "雪")), "雪", false))
    }

    @Test fun searchEmptyQueriesAndNoMatchesReturnEmptyLists() {
        val messages = listOf(message("a", "月光"))
        assertTrue(SearchMatcher.match(messages, " \n ", true).isEmpty())
        assertTrue(SearchMatcher.match(messages, "阳光", true).isEmpty())
        assertTrue(SearchMatcher.match(emptyList(), "月光", false).isEmpty())
    }

    @Test fun searchWrapsBothDirections() {
        assertEquals(0, SearchMatcher.move(2, 1, 3))
        assertEquals(2, SearchMatcher.move(0, -1, 3))
        assertEquals(1, SearchMatcher.move(0, 1, 3))
    }

    @Test fun searchNavigationHandlesEmptySingletonAndNegativeCounts() {
        assertEquals(0, SearchMatcher.move(5, 1, 0))
        assertEquals(0, SearchMatcher.move(5, -1, -10))
        assertEquals(0, SearchMatcher.move(0, -1, 1))
    }

    @Test fun searchNavigationDoesNotOverflowIntegerExtremes() {
        assertEquals(2, SearchMatcher.move(Int.MAX_VALUE, Int.MAX_VALUE, 4))
        assertEquals(0, SearchMatcher.move(Int.MIN_VALUE, Int.MIN_VALUE, 4))
        assertEquals(2, SearchMatcher.move(-8, -2, 3))
    }

    @Test fun typographyClampsBothLowerBounds() {
        val style = LocalTypography.clamp(LocalTypographyStyle(-5f, -2f))
        assertEquals(1.50f, style.lineHeightMultiplier, 0f)
        assertEquals(6f, style.paragraphSpacingDp, 0f)
    }

    @Test fun typographyClampsBothUpperBounds() {
        val style = LocalTypography.clamp(LocalTypographyStyle(100f, Float.MAX_VALUE))
        assertEquals(2.15f, style.lineHeightMultiplier, 0f)
        assertEquals(22f, style.paragraphSpacingDp, 0f)
    }

    @Test fun typographyRetainsExactBoundsAndValidValues() {
        for (style in listOf(LocalTypographyStyle(1.50f, 6f), LocalTypographyStyle(2.15f, 22f), LocalTypographyStyle(1.83f, 14.5f))) {
            assertEquals(style, LocalTypography.clamp(style))
        }
    }

    @Test fun typographyReplacesNaNAndBothInfinitiesWithDefaults() {
        for (invalid in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            assertEquals(LocalTypographyStyle(), LocalTypography.clamp(LocalTypographyStyle(invalid, invalid)))
        }
    }

    @Test fun typographyRepairsInvalidFieldWithoutChangingValidField() {
        val style = LocalTypography.clamp(LocalTypographyStyle(Float.NaN, 18f))
        assertEquals(LocalTypographyStyle().lineHeightMultiplier, style.lineHeightMultiplier, 0f)
        assertEquals(18f, style.paragraphSpacingDp, 0f)
    }

    @Test fun receiptFailureBeforeAcknowledgementIsRetryable() {
        assertEquals(SendReceiptStatus.FAILED_RETRYABLE, SendReceiptStateMachine.afterFailure(serverAcked = false, headersSent = false))
    }

    @Test fun receiptFailureAfterHeadersStartedRequiresVerification() {
        assertEquals(SendReceiptStatus.NEEDS_VERIFICATION, SendReceiptStateMachine.afterFailure(serverAcked = false, headersSent = true))
    }

    @Test fun receiptFailureAfterAcknowledgementRequiresVerification() {
        assertEquals(SendReceiptStatus.NEEDS_VERIFICATION, SendReceiptStateMachine.afterFailure(serverAcked = true, headersSent = true))
    }

    @Test fun lightboxItemStableKeyPrefersEntityIdsOverUrl() {
        val sc = com.ye.zhijiantheater.data.model.LightboxItem("https://a/1", "t", sceneId = "sc_9")
        val gal = com.ye.zhijiantheater.data.model.LightboxItem("https://a/2", "t", galleryFile = "hero.png")
        val urlOnly = com.ye.zhijiantheater.data.model.LightboxItem("https://a/3", "t")
        assertEquals("sc:sc_9", sc.stableKey)
        assertEquals("gal:hero.png", gal.stableKey)
        assertEquals("url:https://a/3", urlOnly.stableKey)
    }

    @Test fun receiptOnlyFailedRetryableStateCanBeResubmitted() {
        for (status in SendReceiptStatus.values()) {
            assertEquals(status.name, status == SendReceiptStatus.FAILED_RETRYABLE, SendReceiptStateMachine.canRetry(status))
        }
    }

    @Test fun completedReceiptIsRemovedRatherThanRetried() {
        assertNull(SendReceiptStateMachine.afterStatus("completed"))
        assertTrue(SendReceiptStateMachine.accepted("completed"))
    }

    @Test fun runningAndIncompleteAreAcknowledgedButRemainVerifiable() {
        for (status in listOf("running", "accepted_incomplete")) {
            assertTrue(SendReceiptStateMachine.accepted(status))
            assertEquals(SendReceiptStatus.NEEDS_VERIFICATION, SendReceiptStateMachine.afterStatus(status))
        }
    }

    @Test fun unknownReceiptStatusesNeverAuthorizeRetryOrConsumeNotes() {
        for (status in listOf("unknown", "", "COMPLETED", "timeout")) {
            assertFalse(status, SendReceiptStateMachine.accepted(status))
            assertEquals(SendReceiptStatus.NEEDS_VERIFICATION, SendReceiptStateMachine.afterStatus(status))
        }
        for (status in listOf("failed", "rolled_back")) {
            assertFalse(status, SendReceiptStateMachine.accepted(status))
            assertEquals(SendReceiptStatus.FAILED_RETRYABLE, SendReceiptStateMachine.afterStatus(status))
        }
    }

    @Test fun missingHealthAndUnknownAdviceUseNeutralLevel() {
        assertEquals("info", SessionHealthLogic.level(null))
        assertEquals("info", SessionHealthLogic.level(SessionHealth()))
        assertEquals("info", SessionHealthLogic.level(SessionHealth(advice = HealthAdvice(level = "urgent"))))
        assertNull(SessionHealthLogic.cacheRate(null))
        assertNull(SessionHealthLogic.cacheRate(SessionHealth()))
    }

    @Test fun healthPreservesKnownAdviceLevels() {
        for (level in listOf("info", "warn", "hot")) {
            assertEquals(level, SessionHealthLogic.level(SessionHealth(advice = HealthAdvice(level = level))))
        }
    }

    @Test fun healthCacheRateClampsInvalidPercentagesAndPreservesBounds() {
        val cases = mapOf(Int.MIN_VALUE to 0, -1 to 0, 0 to 0, 47 to 47, 100 to 100, 101 to 100, Int.MAX_VALUE to 100)
        for ((input, expected) in cases) {
            assertEquals(expected, SessionHealthLogic.cacheRate(SessionHealth(cacheHitRatePct = input)))
        }
    }

    @Test fun retryKeepsOriginalIdentityBodyAndOneShotSnapshot() {
        val original = com.ye.zhijiantheater.data.model.SendReceipt(
            "req_original", "project", "session", "local", "正文", SendReceiptStatus.FAILED_RETRYABLE,
            errorDetail = "timeout", attachedOneShotNote = "原便笺")
        val retried = SendReceiptStateMachine.retry(original)
        assertEquals(original.requestId, retried.requestId)
        assertEquals(original.projectId, retried.projectId)
        assertEquals(original.sessionId, retried.sessionId)
        assertEquals(original.localMsgId, retried.localMsgId)
        assertEquals(original.text, retried.text)
        assertEquals(original.attachedOneShotNote, retried.attachedOneShotNote)
        assertEquals(SendReceiptStatus.SENDING, retried.status)
        assertEquals("", retried.errorDetail)
    }

    @Test(expected = IllegalArgumentException::class)
    fun acknowledgedRequestCannotBeRetried() {
        SendReceiptStateMachine.retry(com.ye.zhijiantheater.data.model.SendReceipt(
            "req_original", "project", "session", "local", "正文", SendReceiptStatus.ACCEPTED))
    }

    @Test fun filterOrphanReceiptsNeverFlagsActiveOrVisibleRequestBubbles() {
        val accepted = com.ye.zhijiantheater.data.model.SendReceipt(
            "req_1", "p", "s", "local_req_1", "正文1", SendReceiptStatus.ACCEPTED)
        val sending = com.ye.zhijiantheater.data.model.SendReceipt(
            "req_2", "p", "s", "local_req_2", "正文2", SendReceiptStatus.SENDING)
        val visibleVerify = com.ye.zhijiantheater.data.model.SendReceipt(
            "req_3", "p", "s", "local_req_3", "正文3", SendReceiptStatus.NEEDS_VERIFICATION)
        val trueOrphan = com.ye.zhijiantheater.data.model.SendReceipt(
            "req_4", "p", "s", "local_req_4", "正文4", SendReceiptStatus.FAILED_RETRYABLE)

        // Server replaced local_req_1 and local_req_3 IDs with server u_* IDs while keeping requestId
        val visible = listOf(
            TheaterMessage(id = "u_1001", role = "user", text = "正文1", requestId = "req_1"),
            TheaterMessage(id = "u_1003", role = "user", text = "正文3", requestId = "req_3"),
        )
        val orphans = SendReceiptStateMachine.filterOrphanReceipts(
            listOf(accepted, sending, visibleVerify, trueOrphan), visible
        )
        assertEquals(listOf("req_4"), orphans.map { it.requestId })
    }

    @Test fun settledRequestIdsDetectsCompletedTurnsWithoutMisattributingLaterReplies() {
        val rDone = com.ye.zhijiantheater.data.model.SendReceipt(
            "req_done", "p", "s", "local_1", "你好", SendReceiptStatus.NEEDS_VERIFICATION)
        val rIncomplete = com.ye.zhijiantheater.data.model.SendReceipt(
            "req_inc", "p", "s", "local_2", "第二句", SendReceiptStatus.NEEDS_VERIFICATION)
        val rActive = com.ye.zhijiantheater.data.model.SendReceipt(
            "req_act", "p", "s", "local_3", "第三句", SendReceiptStatus.SENDING)
        val messages = listOf(
            TheaterMessage(id = "u_1", role = "user", text = "你好", requestId = "req_done"),
            TheaterMessage(id = "a_1", role = "assistant", text = "回你了"),
            TheaterMessage(id = "u_2", role = "user", text = "第二句", requestId = "req_inc"),
            TheaterMessage(id = "u_3", role = "user", text = "第三句", requestId = "req_act"),
            TheaterMessage(id = "a_3", role = "assistant", text = "最新回复"),
        )
        val settled = SendReceiptStateMachine.settledRequestIds(listOf(rDone, rIncomplete, rActive), "p", "s", messages)
        assertEquals(setOf("req_done"), settled)
    }

    @Test fun compactModelLabelFormatsFamiliesAndThinkingTiersCleanly() {
        assertEquals("Neon 4 · 中", com.ye.zhijiantheater.ui.components.formatCompactModelLabel("Gemini 4 Neon (Medium)"))
        assertEquals("Neon 4 · 高", com.ye.zhijiantheater.ui.components.formatCompactModelLabel("gemini-4-neon-high"))
        assertEquals("Opus 5.5 · 高", com.ye.zhijiantheater.ui.components.formatCompactModelLabel("Claude Opus 5.5 (High)"))
        assertEquals("Flash 3.5 · 低", com.ye.zhijiantheater.ui.components.formatCompactModelLabel("Gemini 3.5 Flash (Low)"))
        assertEquals("Carbon 4 · 极高", com.ye.zhijiantheater.ui.components.formatCompactModelLabel("Gemini 4 Carbon (XHigh)"))
        assertEquals("编排 · Neon", com.ye.zhijiantheater.ui.components.formatCompactModelLabel("Orchestrator (Neon)"))
    }

    @Test fun sessionHealthCacheRateTreatsFirstTurnZeroAsWarmup() {
        val turn1Warmup = SessionHealth(turns = 1, cacheHitRatePct = 0, seenCacheHit = false)
        assertTrue(SessionHealthLogic.isFirstTurnWarmup(turn1Warmup))

        val turn1Null = SessionHealth(turns = 1, cacheHitRatePct = null, seenCacheHit = false)
        assertTrue(SessionHealthLogic.isFirstTurnWarmup(turn1Null))

        val turn2ColdDrop = SessionHealth(turns = 2, cacheHitRatePct = 0, seenCacheHit = false)
        assertFalse(SessionHealthLogic.isFirstTurnWarmup(turn2ColdDrop))

        val turn1Cached = SessionHealth(turns = 1, cacheHitRatePct = 72, seenCacheHit = true)
        assertFalse(SessionHealthLogic.isFirstTurnWarmup(turn1Cached))
    }

    @Test fun quotaFormatLogicFormatsResetCountdownsAndSummariesCleanly() {
        val now = 1_795_867_200_000L
        assertEquals("满额", com.ye.zhijiantheater.ui.components.QuotaFormatLogic.formatResetCountdown(0L, 100, now))
        assertEquals("", com.ye.zhijiantheater.ui.components.QuotaFormatLogic.formatResetCountdown(0L, 20, now))
        assertEquals("已到刷新点", com.ye.zhijiantheater.ui.components.QuotaFormatLogic.formatResetCountdown(now - 5_000L, 20, now))
        assertEquals("即将刷新", com.ye.zhijiantheater.ui.components.QuotaFormatLogic.formatResetCountdown(now + 30_000L, 20, now))
        assertEquals("4小时58分后刷新", com.ye.zhijiantheater.ui.components.QuotaFormatLogic.formatResetCountdown(now + (4 * 60 + 58) * 60_000L, 95, now))
        assertEquals("5天17小时后刷新", com.ye.zhijiantheater.ui.components.QuotaFormatLogic.formatResetCountdown(now + (5 * 24 + 17) * 3_600_000L, 33, now))
        assertEquals("待更新", com.ye.zhijiantheater.ui.components.QuotaFormatLogic.formatCompactReset(now - 1_000L, 20, now))
        assertEquals("", com.ye.zhijiantheater.ui.components.QuotaFormatLogic.formatCompactReset(0L, 20, now))
        assertEquals("4h58m", com.ye.zhijiantheater.ui.components.QuotaFormatLogic.formatCompactReset(now + (4 * 60 + 58) * 60_000L, 95, now))
        assertEquals("5天17h", com.ye.zhijiantheater.ui.components.QuotaFormatLogic.formatCompactReset(now + (5 * 24 + 17) * 3_600_000L, 33, now))

        val sample = QuotaResponse(
            ok = true,
            fetchedAtMs = now,
            remainingCredits = 0,
            groups = listOf(
                QuotaGroup(
                    id = "gemini",
                    name = "Gemini 系列",
                    buckets = listOf(
                        QuotaBucket(id = "gemini-5h", window = "5h", remainingPct = 99),
                        QuotaBucket(id = "gemini-weekly", window = "weekly", remainingPct = 34),
                    ),
                ),
            ),
        )
        assertEquals("额度 99% · 周34%", com.ye.zhijiantheater.ui.components.QuotaFormatLogic.shelfSummaryText(sample))
        assertEquals(34, com.ye.zhijiantheater.ui.components.QuotaFormatLogic.minPrimaryPct(sample))
    }

    @Test fun relayModelFormatLogicParsesAndFormatsPillLabelsCleanly() {
        val relays = listOf(
            com.ye.zhijiantheater.data.model.RelayProfile(
                id = "rp_1a2b3c4d",
                name = "主力中转",
                protocol = "openai",
                reasoningEffort = "auto",
            ),
            com.ye.zhijiantheater.data.model.RelayProfile(
                id = "rp_high99",
                name = "深度站",
                protocol = "anthropic",
                reasoningEffort = "high",
            ),
            com.ye.zhijiantheater.data.model.RelayProfile(
                id = "rp_off00",
                name = "直出站",
                protocol = "gemini",
                reasoningEffort = "off",
            ),
        )
        assertTrue(com.ye.zhijiantheater.ui.components.RelayModelFormatLogic.isRelayModelId("relay:rp_1a2b3c4d:deepseek/deepseek-chat"))
        assertEquals(
            "rp_1a2b3c4d" to "deepseek/deepseek-chat",
            com.ye.zhijiantheater.ui.components.RelayModelFormatLogic.parse("relay:rp_1a2b3c4d:deepseek/deepseek-chat"),
        )
        assertEquals(
            "中转 · deepseek-chat",
            com.ye.zhijiantheater.ui.components.RelayModelFormatLogic.formatPillLabel("relay:rp_1a2b3c4d:deepseek/deepseek-chat", relays),
        )
        assertEquals(
            "中转 · claude-opus · 高",
            com.ye.zhijiantheater.ui.components.RelayModelFormatLogic.formatPillLabel("relay:rp_high99:claude-opus", relays),
        )
        assertEquals(
            "中转 · gemini-2.5-pro · 关",
            com.ye.zhijiantheater.ui.components.RelayModelFormatLogic.formatPillLabel("relay:rp_off00:gemini-2.5-pro", relays),
        )
        assertEquals("极高", com.ye.zhijiantheater.ui.components.RelayModelFormatLogic.effortShortLabel("xhigh"))
        assertEquals("", com.ye.zhijiantheater.ui.components.RelayModelFormatLogic.effortShortLabel("auto"))
        assertEquals("Anthropic", com.ye.zhijiantheater.ui.components.RelayModelFormatLogic.protocolLabel("anthropic"))
        assertEquals("OpenAI 兼容", com.ye.zhijiantheater.ui.components.RelayModelFormatLogic.protocolLabel("openai"))
    }

    @Test fun streamingRevealLogicScalesSmoothlyWithChunkBacklog() {
        assertEquals(0, com.ye.zhijiantheater.ui.screens.StreamingRevealLogic.nextStep(0))
        assertEquals(1, com.ye.zhijiantheater.ui.screens.StreamingRevealLogic.nextStep(5))
        assertEquals(2, com.ye.zhijiantheater.ui.screens.StreamingRevealLogic.nextStep(16))
        assertEquals(3, com.ye.zhijiantheater.ui.screens.StreamingRevealLogic.nextStep(40))
        assertEquals(5, com.ye.zhijiantheater.ui.screens.StreamingRevealLogic.nextStep(90))
        assertEquals(8, com.ye.zhijiantheater.ui.screens.StreamingRevealLogic.nextStep(160))
        assertEquals(14, com.ye.zhijiantheater.ui.screens.StreamingRevealLogic.nextStep(300))
    }

}
