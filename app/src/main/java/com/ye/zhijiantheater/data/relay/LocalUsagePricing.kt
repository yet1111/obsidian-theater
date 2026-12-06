package com.ye.zhijiantheater.data.relay

import kotlinx.serialization.Serializable

@Serializable
enum class UsageRateMode(val id: String, val label: String) {
    CNY_DIRECT("cny", "人民币直填"),
    USD_EXCHANGE("usd", "美元 × 汇率"),
}

@Serializable
data class CustomUsageRate(
    val inputPerMillion: Double,
    val cacheReadPerMillion: Double? = null,
    val outputPerMillion: Double,
    val mode: UsageRateMode = UsageRateMode.CNY_DIRECT,
    val usdToCnyRate: Double = DEFAULT_USD_TO_CNY,
) {
    fun multiplier(): Double = if (mode == UsageRateMode.USD_EXCHANGE) usdToCnyRate else 1.0

    fun effectiveInputCnyPerMillion(): Double = inputPerMillion * multiplier()

    fun effectiveCacheReadCnyPerMillion(): Double = (cacheReadPerMillion ?: inputPerMillion) * multiplier()

    fun effectiveOutputCnyPerMillion(): Double = outputPerMillion * multiplier()

    companion object {
        const val DEFAULT_USD_TO_CNY = 7.2
    }
}

@Serializable
data class LocalUsagePricingConfig(
    val defaultRate: CustomUsageRate? = null,
    val byModel: Map<String, CustomUsageRate> = emptyMap(),
) {
    fun isEmpty(): Boolean = defaultRate == null && byModel.isEmpty()
}

data class ResolvedUsageRate(
    val inputCny: Double,
    val cacheReadCny: Double,
    val outputCny: Double,
    val isCustom: Boolean,
)

object LocalUsagePricingLogic {
    private const val MAX_UNIT_PRICE = 100_000.0
    private const val MAX_EXCHANGE_RATE = 100.0

    // Built-in reference CNY per 1M tokens (uncached input, cache read, output).
    private val referenceRates = listOf(
        "deepseek-reasoner" to ResolvedUsageRate(4.0, 1.0, 16.0, isCustom = false),
        "deepseek" to ResolvedUsageRate(2.0, 0.5, 8.0, isCustom = false),
        "gemini-2.5-flash" to ResolvedUsageRate(2.2, 0.22, 18.0, isCustom = false),
        "gemini-2.5-pro" to ResolvedUsageRate(9.0, 0.9, 72.0, isCustom = false),
        "claude-sonnet" to ResolvedUsageRate(22.0, 2.2, 108.0, isCustom = false),
        "claude-opus" to ResolvedUsageRate(108.0, 10.8, 540.0, isCustom = false),
        "gpt-4.1" to ResolvedUsageRate(14.4, 3.6, 57.6, isCustom = false),
        "gpt-4o" to ResolvedUsageRate(18.0, 9.0, 72.0, isCustom = false),
        "qwen" to ResolvedUsageRate(4.0, 2.0, 12.0, isCustom = false),
    )
    private val freeRate = ResolvedUsageRate(0.0, 0.0, 0.0, isCustom = false)
    private val fallbackReferenceRate = ResolvedUsageRate(4.0, 1.0, 12.0, isCustom = false)

    fun normalizeModelKey(rawKey: String?): String? = rawKey?.trim()?.takeIf(String::isNotBlank)

    fun referenceRateForModel(rawModelId: String): ResolvedUsageRate {
        val model = (parseRelayModelId(rawModelId)?.second ?: rawModelId).trim()
        if (model.endsWith(":free", ignoreCase = true)) return freeRate
        return referenceRates.firstOrNull { model.contains(it.first, ignoreCase = true) }?.second
            ?: fallbackReferenceRate
    }

    fun resolveRate(rawModelId: String, pricing: LocalUsagePricingConfig): ResolvedUsageRate {
        val fullKey = rawModelId.trim()
        val upstream = parseRelayModelId(fullKey)?.second?.trim().orEmpty()
        val matched = findModelRate(pricing.byModel, fullKey)
            ?: upstream.takeIf(String::isNotBlank)?.let { findModelRate(pricing.byModel, it) }
            ?: pricing.defaultRate
        if (matched != null && validate(matched) == null) {
            return ResolvedUsageRate(
                inputCny = matched.effectiveInputCnyPerMillion(),
                cacheReadCny = matched.effectiveCacheReadCnyPerMillion(),
                outputCny = matched.effectiveOutputCnyPerMillion(),
                isCustom = true,
            )
        }
        return referenceRateForModel(fullKey)
    }

    fun storedRateForTarget(pricing: LocalUsagePricingConfig, modelKey: String?): CustomUsageRate? {
        val normalized = normalizeModelKey(modelKey) ?: return pricing.defaultRate
        return findModelRate(pricing.byModel, normalized)
    }

    fun computeCostCny(
        inputTokens: Long,
        cacheReadTokens: Long,
        billedOutputTokens: Long,
        rate: ResolvedUsageRate,
    ): Double {
        val fresh = inputTokens.coerceAtLeast(0L)
        val cached = cacheReadTokens.coerceAtLeast(0L)
        val output = billedOutputTokens.coerceAtLeast(0L)
        return (fresh * rate.inputCny + cached * rate.cacheReadCny + output * rate.outputCny) / 1_000_000.0
    }

    fun validate(rate: CustomUsageRate): String? {
        if (!rate.inputPerMillion.isFinite() || rate.inputPerMillion < 0.0 || rate.inputPerMillion > MAX_UNIT_PRICE) {
            return "输入单价须为 0 ~ 100000 的数字"
        }
        val cache = rate.cacheReadPerMillion
        if (cache != null && (!cache.isFinite() || cache < 0.0 || cache > MAX_UNIT_PRICE)) {
            return "缓存读取单价须为 0 ~ 100000 的数字"
        }
        if (!rate.outputPerMillion.isFinite() || rate.outputPerMillion < 0.0 || rate.outputPerMillion > MAX_UNIT_PRICE) {
            return "输出单价须为 0 ~ 100000 的数字"
        }
        if (rate.mode == UsageRateMode.USD_EXCHANGE) {
            if (!rate.usdToCnyRate.isFinite() || rate.usdToCnyRate <= 0.0 || rate.usdToCnyRate > MAX_EXCHANGE_RATE) {
                return "实际汇率须大于 0 且不超过 100"
            }
        }
        return null
    }

    fun parseDraft(
        mode: UsageRateMode,
        inputText: String,
        cacheText: String,
        outputText: String,
        exchangeText: String,
    ): Result<CustomUsageRate> {
        val input = inputText.trim().toDoubleOrNull()
            ?: return Result.failure(IllegalArgumentException("请填写有效的输入单价"))
        val cache = if (cacheText.isBlank()) null else {
            cacheText.trim().toDoubleOrNull()
                ?: return Result.failure(IllegalArgumentException("请填写有效的缓存读取单价"))
        }
        val output = outputText.trim().toDoubleOrNull()
            ?: return Result.failure(IllegalArgumentException("请填写有效的输出单价"))
        val exchange = if (mode == UsageRateMode.USD_EXCHANGE) {
            exchangeText.trim().toDoubleOrNull()
                ?: return Result.failure(IllegalArgumentException("请填写有效的实际汇率（元/美元）"))
        } else {
            CustomUsageRate.DEFAULT_USD_TO_CNY
        }
        val candidate = CustomUsageRate(
            inputPerMillion = input,
            cacheReadPerMillion = cache,
            outputPerMillion = output,
            mode = mode,
            usdToCnyRate = exchange,
        )
        validate(candidate)?.let { return Result.failure(IllegalArgumentException(it)) }
        return Result.success(candidate)
    }

    fun withUpdatedRate(
        config: LocalUsagePricingConfig,
        modelKey: String?,
        rate: CustomUsageRate?,
    ): LocalUsagePricingConfig {
        if (rate != null) {
            validate(rate)?.let { throw IllegalArgumentException(it) }
        }
        val normalized = normalizeModelKey(modelKey)
        if (normalized == null) {
            return config.copy(defaultRate = rate)
        }
        val next = config.byModel.filterKeys { !it.equals(normalized, ignoreCase = true) }.toMutableMap()
        if (rate != null) {
            next[normalized] = rate
        }
        return config.copy(byModel = next)
    }

    private fun findModelRate(map: Map<String, CustomUsageRate>, key: String): CustomUsageRate? {
        if (key.isBlank() || map.isEmpty()) return null
        return map[key] ?: map.entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value
    }
}
