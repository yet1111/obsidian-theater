package com.ye.zhijiantheater.data.relay

import com.ye.zhijiantheater.data.model.TokenUsage
import com.ye.zhijiantheater.data.model.UsageLedgerBucket
import com.ye.zhijiantheater.data.model.UsageLedgerModelRow
import com.ye.zhijiantheater.data.model.UsageLedgerResponse
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlin.math.roundToInt

data class LocalUsageRow(val model: String, val usageJson: String, val tsMs: Long, val sessionId: String)

object LocalUsageCostLogic {
    private class Totals {
        var turns = 0
        var customTurns = 0
        var input = 0L
        var cache = 0L
        var output = 0L
        var thinking = 0L
        var total = 0L
        var cost = 0.0

        fun add(usage: TokenUsage, rate: ResolvedUsageRate, gemini: Boolean) {
            val fresh = usage.input_tokens.coerceAtLeast(0).toLong()
            val cached = usage.cache_read_tokens.coerceAtLeast(0).toLong()
            val generated = usage.output_tokens.coerceAtLeast(0).toLong()
            val thoughts = usage.thinking_tokens.coerceAtLeast(0).toLong()
            // OpenAI includes reasoning in completion tokens. Gemini reports thoughts separately.
            val reportedTotal = usage.total_tokens.coerceAtLeast(0).toLong()
            val extraThoughts = when {
                reportedTotal > 0 -> (reportedTotal - fresh - cached - generated).coerceIn(0L, thoughts)
                gemini -> thoughts
                else -> 0L
            }
            val billedOutput = generated + extraThoughts
            turns++
            if (rate.isCustom) customTurns++
            input += fresh
            cache += cached
            output += generated
            thinking += extraThoughts
            total += reportedTotal.takeIf { it > 0 } ?: (fresh + cached + billedOutput)
            cost += LocalUsagePricingLogic.computeCostCny(fresh, cached, billedOutput, rate)
        }

        private val hitRate get() = if (input + cache == 0L) null else (100.0 * cache / (input + cache)).roundToInt()

        fun bucket() = UsageLedgerBucket(
            turns = turns,
            relayTurns = turns,
            inputTokens = input,
            cacheReadTokens = cache,
            outputTokens = output,
            thinkingTokens = thinking,
            totalTokens = total,
            cacheHitRatePct = hitRate,
            estimatedCostCny = cost,
        )

        fun modelRow(model: String) = UsageLedgerModelRow(
            model = model,
            isRelay = true,
            turns = turns,
            relayTurns = turns,
            inputTokens = input,
            cacheReadTokens = cache,
            outputTokens = output,
            thinkingTokens = thinking,
            totalTokens = total,
            cacheHitRatePct = hitRate,
            estimatedCostCny = cost,
        )
    }

    fun buildLedger(
        projectId: String,
        activeSessionId: String,
        rows: List<LocalUsageRow>,
        todayStartMs: Long,
        json: Json,
        pricing: LocalUsagePricingConfig = LocalUsagePricingConfig(),
    ): UsageLedgerResponse {
        val session = Totals()
        val today = Totals()
        val byModel = mutableMapOf<String, Totals>()
        for (row in rows) {
            if (row.tsMs < todayStartMs && row.sessionId != activeSessionId) continue
            val usage = try {
                json.decodeFromString<TokenUsage>(row.usageJson)
            } catch (invalid: SerializationException) {
                continue
            }
            val model = parseRelayModelId(row.model)?.second ?: row.model
            val rate = LocalUsagePricingLogic.resolveRate(row.model, pricing)
            val gemini = model.contains("gemini", ignoreCase = true)
            if (row.sessionId == activeSessionId) session.add(usage, rate, gemini)
            if (row.tsMs >= todayStartMs) {
                today.add(usage, rate, gemini)
                byModel.getOrPut(row.model, ::Totals).add(usage, rate, gemini)
            }
        }
        val primary = if (today.turns > 0) today else session
        val hasCustom = when {
            primary.turns > 0 -> primary.customTurns > 0
            else -> !pricing.isEmpty()
        }
        val allCustom = when {
            primary.turns > 0 -> primary.customTurns == primary.turns
            else -> !pricing.isEmpty()
        }
        val note = when {
            allCustom -> "已按你的实际自定义费率计算"
            hasCustom -> "部分模型已按自定义费率计算，其余按参考单价估算（可点击花费卡片补全）"
            else -> "当前按参考单价估算，点击花费卡片可按你的实际费率填写"
        }
        return UsageLedgerResponse(
            ok = true,
            sessionId = activeSessionId,
            projectId = projectId,
            session = session.bucket(),
            today = today.bucket(),
            byModelToday = byModel.map { (id, totals) -> totals.modelRow(id) }
                .sortedWith(compareByDescending<UsageLedgerModelRow> { it.totalTokens }.thenBy { it.model }),
            note = note,
            hasCustomPricing = hasCustom,
            allCustomPriced = allCustom,
        )
    }
}
