package com.ye.zhijiantheater.data.cardimport

/**
 * 在不破坏 Room 现有 `geminiMd` 单列存储的前提下，保留 SillyTavern `post_history_instructions`
 * 的独立边界，供提示词装配器将其移出顶部系统前缀并贴底注入至本轮末尾。
 */
object CardPostHistoryLogic {
    private const val START_MARKER = "<!-- ZJ_POST_HISTORY_START -->"
    private const val END_MARKER = "<!-- ZJ_POST_HISTORY_END -->"

    fun pack(mainSetting: String, postHistoryInstructions: String): String {
        val main = mainSetting.trim()
        val tail = postHistoryInstructions.trim()
        if (tail.isEmpty()) return main
        val block = "$START_MARKER\n$tail\n$END_MARKER"
        return if (main.isEmpty()) block else "$main\n\n$block"
    }

    fun split(rawGeminiMd: String): Pair<String, String> {
        val startIdx = rawGeminiMd.indexOf(START_MARKER)
        if (startIdx < 0) return rawGeminiMd.trim() to ""
        val contentStart = startIdx + START_MARKER.length
        val endIdx = rawGeminiMd.indexOf(END_MARKER, contentStart)
        if (endIdx < 0) return rawGeminiMd.trim() to ""
        val tail = rawGeminiMd.substring(contentStart, endIdx).trim()
        val before = rawGeminiMd.substring(0, startIdx).trim()
        val after = rawGeminiMd.substring(endIdx + END_MARKER.length).trim()
        val main = listOf(before, after).filter { it.isNotEmpty() }.joinToString("\n\n")
        return main to tail
    }
}
