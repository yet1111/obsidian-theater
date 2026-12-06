package com.ye.zhijiantheater.data.prologue

internal object ProloguePlaybackLogic {
    private const val BREAKS = "。！？\n"
    fun endsSentence(chunk: String) = chunk.lastOrNull()?.let { it in BREAKS } == true

    /** Count Unicode code points so a frame never splits a surrogate pair. */
    fun frames(text: String): Sequence<String> = sequence {
        var start = 0
        while (start < text.length) {
            var end = start
            var count = 0
            while (end < text.length && count < 18) {
                end += Character.charCount(text.codePointAt(end))
                count++
                if (count >= 12 && text[end - 1] in BREAKS) break
            }
            yield(text.substring(start, end))
            start = end
        }
    }
}
