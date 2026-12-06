package com.ye.zhijiantheater.ui.components

import com.ye.zhijiantheater.data.model.RelayProfile

/** Pure helpers for relay model IDs and concise Director Dock pill formatting. */
object RelayModelFormatLogic {
    fun isRelayModelId(modelId: String): Boolean = modelId.startsWith("relay:")

    fun parse(modelId: String): Pair<String, String>? {
        if (!modelId.startsWith("relay:")) return null
        val idx = modelId.indexOf(':', startIndex = 6)
        if (idx <= 6 || idx >= modelId.lastIndex) return null
        return modelId.substring(6, idx) to modelId.substring(idx + 1)
    }

    fun protocolLabel(protocol: String): String = when (protocol.lowercase()) {
        "anthropic" -> "Anthropic"
        "gemini" -> "Gemini"
        else -> "OpenAI 兼容"
    }

    fun effortShortLabel(effort: String): String = when (effort.trim().lowercase()) {
        "off" -> "关"
        "low" -> "低"
        "medium" -> "中"
        "high" -> "高"
        "xhigh" -> "极高"
        else -> ""
    }

    /** Formats a `relay:<id>:<model>` into a concise Director Dock pill label without truncation. */
    fun formatPillLabel(modelId: String, relays: List<RelayProfile>, preferProvider: Boolean = false): String {
        val parsed = parse(modelId) ?: return formatCompactModelLabel(modelId)
        val (profileId, upstream) = parsed
        val shortModel = upstream.substringAfterLast('/').trim().ifEmpty { upstream }
        val profile = relays.firstOrNull { it.id == profileId }
        val profileName = profile?.name?.trim().orEmpty()
        if (preferProvider && profileName.isNotEmpty()) return "$profileName · $shortModel"
        val effortTag = effortShortLabel(profile?.reasoningEffort.orEmpty())
        val suffix = if (effortTag.isNotEmpty()) " · $effortTag" else ""
        return if (shortModel.length <= 16) {
            "中转 · $shortModel$suffix"
        } else if (profileName.isNotEmpty()) {
            "$profileName · ${shortModel.take(10)}$suffix"
        } else {
            "中转 · ${shortModel.take(13)}$suffix"
        }
    }
}
