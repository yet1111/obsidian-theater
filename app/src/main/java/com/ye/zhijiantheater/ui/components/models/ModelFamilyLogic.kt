package com.ye.zhijiantheater.ui.components.models

import com.ye.zhijiantheater.data.model.ModelOption

private val ModelOption.gmpSource: String get() = label.ifBlank { id }

internal enum class GmpTier(val cn: String, val short: String, val order: Int) {
    LOW("极速", "Low", 0),
    MEDIUM("均衡", "Med", 1),
    HIGH("深度", "High", 2),
    XHIGH("极致", "XHigh", 3);

    companion object {
        fun from(raw: String): GmpTier? =
            when (raw.trim().lowercase().replace(" ", "").replace("-", "").replace("_", "")) {
                "low" -> LOW
                "medium", "med", "mid" -> MEDIUM
                "high" -> HIGH
                "xhigh", "extrahigh" -> XHIGH
                else -> null
            }
    }
}

internal data class GmpVariant(
    val option: ModelOption,
    val cn: String,
    val short: String,
    val order: Int,
)

internal data class GmpFamilyMeta(
    val badge: String,
    val subtitle: String,
    val rank: Int,
)

internal data class GmpFamily(
    val key: String,
    val name: String,
    val variants: List<GmpVariant>,
    val meta: GmpFamilyMeta,
)

internal data class GmpParsed(
    val familyName: String,
    val cn: String,
    val short: String,
    val order: Int,
)

private val GmpTrailingParen = Regex("""^(.*?)\s*[(（]\s*([^()（）]+?)\s*[)）]\s*$""")
private val GmpSpaceRegex = Regex("""\s+""")
private val GmpSizeToken = Regex("""^\d+(\.\d+)?[bkm]$""")

private fun gmpMake(name: String, tier: GmpTier?): GmpParsed {
    val tidy = name.replace(GmpSpaceRegex, " ").trim().ifEmpty { "未命名模型" }
    return if (tier != null) {
        GmpParsed(tidy, tier.cn, tier.short, tier.order)
    } else {
        GmpParsed(tidy, "标准", "Std", 5)
    }
}

internal fun gmpParse(raw: String): GmpParsed {
    val text = raw.trim()

    var base = text
    val tags = ArrayList<String>()
    while (true) {
        val m = GmpTrailingParen.find(base) ?: break
        val head = m.groupValues[1].trim()
        if (head.isEmpty()) break
        tags.add(0, m.groupValues[2].trim())
        base = head
    }
    if (tags.isNotEmpty()) {
        var tier: GmpTier? = null
        val variantWords = ArrayList<String>()
        for (tag in tags) {
            val found = GmpTier.from(tag)
            if (found != null) tier = found else variantWords.add(tag)
        }
        // Group "Orchestrator (Neon / Carbon / Argon)" cleanly under one Orchestrator family card
        if (tier == null && base.equals("Orchestrator", ignoreCase = true) && variantWords.size == 1) {
            val v = variantWords.first()
            val ord = when (v.lowercase()) {
                "neon" -> 0
                "carbon" -> 1
                "argon" -> 2
                else -> 3
            }
            return GmpParsed("Orchestrator", v, "编排", ord)
        }
        return gmpMake((listOf(base) + variantWords).joinToString(" "), tier)
    }

    if (!text.contains(' ')) {
        val tokens = text.substringAfterLast('/')
            .lowercase()
            .split('-', '_')
            .filter { it.isNotBlank() }
        if (tokens.isEmpty()) return gmpMake(text, null)

        var tier: GmpTier? = null
        var nameTokens = tokens
        if (tokens.size >= 3 && tokens[tokens.size - 2] in setOf("x", "extra") && tokens.last() == "high") {
            tier = GmpTier.XHIGH
            nameTokens = tokens.dropLast(2)
        } else if (tokens.size >= 2) {
            val found = GmpTier.from(tokens.last())
            if (found != null) {
                tier = found
                nameTokens = tokens.dropLast(1)
            }
        }
        return gmpMake(gmpPrettySlug(nameTokens), tier)
    }

    val words = text.split(GmpSpaceRegex)
    val tier = if (words.size > 1) GmpTier.from(words.last()) else null
    val name = if (tier != null) words.dropLast(1).joinToString(" ") else text
    return gmpMake(name, tier)
}

private fun gmpPrettySlug(tokens: List<String>): String {
    val out = ArrayList<String>()
    var i = 0
    while (i < tokens.size) {
        val t = tokens[i]
        if (t.all { it.isDigit() } && t.length <= 2) {
            var merged = t
            while (i + 1 < tokens.size && tokens[i + 1].length == 1 && tokens[i + 1][0].isDigit()) {
                merged += "." + tokens[i + 1]
                i++
            }
            out.add(merged)
        } else {
            out.add(gmpPrettyWord(t))
        }
        i++
    }
    return out.joinToString(" ")
}

private fun gmpPrettyWord(w: String): String = when (w) {
    "gpt" -> "GPT"
    "oss" -> "OSS"
    "ai" -> "AI"
    "llm" -> "LLM"
    else -> when {
        GmpSizeToken.matches(w) -> w.uppercase()
        w.all { it.isDigit() || it == '.' } -> w
        else -> w.replaceFirstChar { it.titlecase() }
    }
}

private fun gmpMetaFor(key: String): GmpFamilyMeta = when {
    "orchestrator" in key -> GmpFamilyMeta("编排", "多核编排 · 多模型协同", 40)
    "neon" in key -> GmpFamilyMeta("叙事主力", "长记忆沉浸叙事主力", 0)
    "opus" in key -> GmpFamilyMeta("文学", "细腻文学与情感张力", 1)
    "sonnet" in key -> GmpFamilyMeta("轻快", "轻快文笔 · 日常对话流畅自然", 10)
    "flash" in key -> GmpFamilyMeta("秒回", "极速秒回 · 适合快节奏互动", 20)
    "carbon" in key -> GmpFamilyMeta("推理", "进阶推理 · 剧情逻辑推演", 30)
    "hydrogen" in key -> GmpFamilyMeta("推理", "进阶推理 · 轻量兼顾速度", 31)
    "argon" in key -> GmpFamilyMeta("推理", "进阶推理 · 复杂伏笔与长线", 32)
    "gpt" in key || "oss" in key -> GmpFamilyMeta("开源", "开源大模型 · 风格中性", 50)
    else -> GmpFamilyMeta("通用", "通用对话模型", 90)
}

internal fun gmpBuildFamilies(models: List<ModelOption>): List<GmpFamily> {
    val buckets = LinkedHashMap<String, MutableList<GmpVariant>>()
    val names = HashMap<String, String>()
    models.distinctBy { it.id }.forEach { option ->
        val parsed = gmpParse(option.gmpSource)
        val key = parsed.familyName.lowercase().replace(GmpSpaceRegex, " ").trim()
        if (!names.containsKey(key)) names[key] = parsed.familyName
        buckets.getOrPut(key) { mutableListOf() }
            .add(GmpVariant(option, parsed.cn, parsed.short, parsed.order))
    }
    return buckets.map { (key, list) ->
        GmpFamily(
            key = key,
            name = names[key] ?: key,
            variants = list.sortedWith(compareBy<GmpVariant> { it.order }.thenBy { it.option.id }),
            meta = gmpMetaFor(key),
        )
    }
}

internal fun gmpSplit(families: List<GmpFamily>): Pair<List<GmpFamily>, List<GmpFamily>> {
    val neon = families.firstOrNull { "neon" in it.key && "gemini" in it.key && "4" in it.key }
        ?: families.firstOrNull { "neon" in it.key && "orchestrator" !in it.key }
    val opus = families.firstOrNull { "opus" in it.key && "5.5" in it.key }
        ?: families.firstOrNull { "opus" in it.key }
    val featured = listOfNotNull(neon, opus).distinctBy { it.key }
    val featuredKeys = featured.map { it.key }.toSet()
    val others = families
        .filter { it.key !in featuredKeys }
        .sortedWith(compareBy<GmpFamily> { it.meta.rank }.thenBy { it.name })
    return featured to others
}

/**
 * Formats a full model label or slug (e.g. "Gemini 4 Neon (Medium)", "Claude Opus 5.5 (High)")
 * into a concise pill label ("Neon 4 · 中", "Opus 5.5 · 高") that never ellipsizes in the Director Dock.
 */
internal fun formatCompactModelLabel(raw: String): String {
    val clean = raw.trim()
    if (clean.isEmpty()) return "Neon 4"
    val parsed = gmpParse(clean)
    val family = parsed.familyName.trim()
    if (family.equals("Orchestrator", ignoreCase = true) && parsed.cn.isNotBlank()) {
        return "编排 · ${parsed.cn}"
    }
    val words = family.split(GmpSpaceRegex).filter { it.isNotBlank() }
    val compactFamily = when {
        words.size >= 3 && words[0].equals("Gemini", ignoreCase = true) && words[1].all { it.isDigit() || it == '.' } ->
            (words.drop(2) + words[1]).joinToString(" ")
        words.size >= 2 && words[0].equals("Claude", ignoreCase = true) ->
            words.drop(1).joinToString(" ")
        else -> family
    }
    val tierShort = when (parsed.short) {
        "Low" -> "低"
        "Med" -> "中"
        "High" -> "高"
        "XHigh" -> "极高"
        else -> ""
    }
    return if (tierShort.isNotEmpty()) "$compactFamily · $tierShort" else compactFamily
}

internal fun gmpMatches(family: GmpFamily, query: String): Boolean {
    if (query.isBlank()) return true
    val q = query.trim().lowercase()
    val qCompact = q.replace(" ", "")
    return family.name.lowercase().contains(q) ||
        family.key.replace(" ", "").contains(qCompact) ||
        family.meta.badge.lowercase().contains(q) ||
        family.meta.subtitle.lowercase().contains(q) ||
        family.variants.any { v ->
            v.option.id.lowercase().contains(q) ||
                v.cn.lowercase().contains(q) ||
                v.short.lowercase().contains(q)
        }
}
