package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.relay.*
import com.ye.zhijiantheater.data.model.HighlightItem
import com.ye.zhijiantheater.data.model.TheaterPrefChange
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.Assert.*
import org.junit.Test

class LocalUsageAndKeepsakeLogicTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun preferenceAndKeepsakeEditsKeepUnknownAuthorDataAndRejectOtherOwners() = runBlocking {
        val dao = ChapterDao()
        dao.book = dao.book.copy(prefsJson = """{"future":"keep"}""", highlightsJson = """[{"id":"old","future":"keep"}]""")
        val vault = standaloneTestVault(temp, dao, export = false)
        val pref = TheaterPrefChange.Night(false)
        assertTrue(vault.updateLocalTheaterPref("p", pref).ok)
        val prefs = Json.parseToJsonElement(dao.book.prefsJson).jsonObject
        assertEquals("keep", prefs.getValue("future").jsonPrimitive.content)
        assertEquals(false, prefs.getValue("nightDim").jsonPrimitive.boolean)
        val item = HighlightItem(id = "new", msgId = "msg", text = "珍藏")
        assertTrue(vault.updateLocalHighlight("p", item, true).ok)
        assertTrue(vault.updateLocalHighlight("p", item.copy(text = "修改"), true).ok)
        assertEquals(2, Json.parseToJsonElement(dao.book.highlightsJson).jsonArray.size)
        assertTrue(vault.updateLocalHighlight("p", item, false).ok)
        assertEquals("""[{"id":"old","future":"keep"}]""", dao.book.highlightsJson)
        assertFalse(dao.updateOwnedHighlight("p", "local:other", item, true, 1))
        assertFalse(dao.updateOwnedPref("p", "local:other", pref, 1))
        assertFalse(vault.readLocalUsageLedger("missing", "", 0).ok)
    }

    @Test fun sessionAndTodayUseIndependentWindowsAndWeightedCacheRate() {
        val usage = """{"input_tokens":75,"cache_read_tokens":25,"output_tokens":10,"total_tokens":110}"""
        val rows = listOf(LocalUsageRow("deepseek-chat", usage, 9, "a"), LocalUsageRow("deepseek-chat", usage, 10, "a"),
            LocalUsageRow("gpt-4.1", """{"input_tokens":100,"output_tokens":10}""", 11, "b"),
            LocalUsageRow("broken", "{", 12, "a"))
        val ledger = LocalUsageCostLogic.buildLedger("book", "a", rows, 10, Json)
        assertTrue(ledger.ok)
        assertEquals("book", ledger.projectId)
        assertEquals("a", ledger.sessionId)
        assertEquals(2, ledger.session.turns)
        assertEquals(25, ledger.session.cacheHitRatePct)
        assertEquals(220L, ledger.session.totalTokens)
        assertEquals(2, ledger.today.turns)
        assertEquals(13, ledger.today.cacheHitRatePct)
        assertEquals(setOf("gpt-4.1", "deepseek-chat"), ledger.byModelToday.map { it.model }.toSet())
        assertEquals(ledger.byModelToday.sumOf { it.estimatedCostCny }, ledger.today.estimatedCostCny, 1e-12)
        assertEquals(2 * (75 * 2.0 + 25 * 0.5 + 10 * 8.0) / 1_000_000, ledger.session.estimatedCostCny, 1e-12)
        assertTrue(ledger.today.estimatedCostCny > ledger.session.estimatedCostCny)
        assertFalse(ledger.hasCustomPricing)
        assertFalse(ledger.allCustomPriced)
        assertEquals("当前按参考单价估算，点击花费卡片可按你的实际费率填写", ledger.note)
    }

    @Test fun customRatesSupportCnyDirectUsdExchangeZeroFreeAndLookupPriority() {
        val exactRate = CustomUsageRate(
            inputPerMillion = 2.0,
            cacheReadPerMillion = 0.2,
            outputPerMillion = 12.0,
            mode = UsageRateMode.USD_EXCHANGE,
            usdToCnyRate = 1.5,
        )
        val upstreamRate = CustomUsageRate(
            inputPerMillion = 5.0,
            cacheReadPerMillion = null,
            outputPerMillion = 10.0,
            mode = UsageRateMode.CNY_DIRECT,
        )
        val freeCustom = CustomUsageRate(0.0, 0.0, 0.0, UsageRateMode.CNY_DIRECT)
        var config = LocalUsagePricingConfig()
        config = LocalUsagePricingLogic.withUpdatedRate(config, "relay:ts:gemini-4-neon", exactRate)
        config = LocalUsagePricingLogic.withUpdatedRate(config, "gemini-4-neon", upstreamRate)
        config = LocalUsagePricingLogic.withUpdatedRate(config, "relay:free:any", freeCustom)

        val usage = """{"input_tokens":500000,"cache_read_tokens":500000,"output_tokens":250000,"thinking_tokens":250000,"total_tokens":1500000}"""
        val rows = listOf(
            LocalUsageRow("relay:ts:gemini-4-neon", usage, 100, "s1"),
            LocalUsageRow("relay:other:gemini-4-neon", """{"input_tokens":1000000,"cache_read_tokens":500000,"output_tokens":100000}""", 101, "s1"),
            LocalUsageRow("relay:free:any", """{"input_tokens":1000000,"output_tokens":500000}""", 102, "s1"),
        )
        val allCustom = LocalUsageCostLogic.buildLedger("b", "s1", rows, 50, Json, config)
        assertTrue(allCustom.hasCustomPricing)
        assertTrue(allCustom.allCustomPriced)
        // exact USD*1.5: input=3.0/M, cache=0.3/M, output=18.0/M -> 0.5*3 + 0.5*0.3 + 0.5*18 = 10.65
        // upstream CNY (null cache -> same as input=5.0/M): 1.0*5 + 0.5*5 + 0.1*10 = 8.5
        // free custom: 0.0
        assertEquals(10.65 + 8.5, allCustom.today.estimatedCostCny, 1e-9)

        val partial = LocalUsageCostLogic.buildLedger(
            "b",
            "s1",
            rows + LocalUsageRow("relay:unpriced:unknown-model", """{"input_tokens":1000000,"output_tokens":0}""", 103, "s1"),
            50,
            Json,
            config,
        )
        assertTrue(partial.hasCustomPricing)
        assertFalse(partial.allCustomPriced)

        val withDefault = LocalUsagePricingLogic.withUpdatedRate(config, null, CustomUsageRate(1.0, 0.5, 2.0))
        val coveredByDefault = LocalUsageCostLogic.buildLedger(
            "b",
            "s1",
            listOf(LocalUsageRow("relay:unpriced:unknown-model", """{"input_tokens":1000000,"output_tokens":500000}""", 103, "s1")),
            50,
            Json,
            withDefault,
        )
        assertTrue(coveredByDefault.allCustomPriced)
        assertEquals(2.0, coveredByDefault.today.estimatedCostCny, 1e-9)

        val cleared = LocalUsagePricingLogic.withUpdatedRate(withDefault, "relay:ts:gemini-4-neon", null)
        assertNull(LocalUsagePricingLogic.storedRateForTarget(cleared, "relay:ts:gemini-4-neon"))
        assertTrue(LocalUsagePricingLogic.parseDraft(UsageRateMode.USD_EXCHANGE, "2", "", "10", "0").isFailure)
        assertTrue(LocalUsagePricingLogic.parseDraft(UsageRateMode.CNY_DIRECT, "-1", "", "10", "").isFailure)
        assertTrue(LocalUsagePricingLogic.parseDraft(UsageRateMode.CNY_DIRECT, "0", "", "0", "").isSuccess)
    }
}
