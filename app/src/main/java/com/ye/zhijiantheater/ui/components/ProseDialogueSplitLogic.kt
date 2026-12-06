package com.ye.zhijiantheater.ui.components

/**
 * 样板 G「极简杂志引线分段」的纯逻辑拆段器：
 * 在不修改原始剧情文本、不改动 AI Prompt 的前提下，将混合段落中的旁白（文）与引号台词（对话）
 * 按自然语序拆为独立视觉块；短专有名词引号留在旁白中不误拆，并支持流式未闭合引号的无抖动预分轨。
 */
internal data class ProseVisualSegment(
    val para: ProseParagraph,
    val isDialogueRail: Boolean,
)

internal object ProseDialogueSplitLogic {
    private const val L_DQ = '\u201C' // “
    private const val R_DQ = '\u201D' // ”
    private const val L_CB = '\u300C' // 「
    private const val R_CB = '\u300D' // 」
    private const val L_WB = '\u300E' // 『
    private const val R_WB = '\u300F' // 』
    private const val MIN_DIALOGUE_CHARS = 6
    private const val DIALOGUE_PUNCTUATION = "。！？!?…，、：；"

    private data class QuoteRange(val start: Int, val endExclusive: Int, val closed: Boolean)

    fun expandForEditorialRail(
        para: ProseParagraph,
        allowUnclosedTrailing: Boolean = false,
    ): List<ProseVisualSegment> {
        if (para.kind != ProseParagraphKind.PROSE) {
            return listOf(ProseVisualSegment(para, isDialogueRail = false))
        }
        val text = para.text
        if (text.isBlank()) return emptyList()
        if (para.isDialogue) {
            return listOf(ProseVisualSegment(para, isDialogueRail = true))
        }
        val quotes = findTopLevelQuotes(text, allowUnclosedTrailing)
        if (quotes.isEmpty()) {
            return listOf(ProseVisualSegment(para, isDialogueRail = false))
        }
        val out = ArrayList<ProseVisualSegment>(quotes.size * 2 + 1)
        var cursor = 0
        for (quote in quotes) {
            if (!isSpokenDialogue(text, quote)) continue
            val before = text.substring(cursor, quote.start).trim()
            if (before.isNotEmpty()) {
                out.add(ProseVisualSegment(ProseParagraph(before, isNarration = false, isDialogue = false), false))
            }
            val spoken = text.substring(quote.start, quote.endExclusive).trim()
            if (spoken.isNotEmpty()) {
                out.add(ProseVisualSegment(ProseParagraph(spoken, isNarration = false, isDialogue = true), true))
            }
            cursor = quote.endExclusive
        }
        if (out.isEmpty()) {
            return listOf(ProseVisualSegment(para, isDialogueRail = false))
        }
        val tail = text.substring(cursor).trim()
        if (tail.isNotEmpty()) {
            out.add(ProseVisualSegment(ProseParagraph(tail, isNarration = false, isDialogue = false), false))
        }
        return out
    }

    private fun findTopLevelQuotes(text: String, allowUnclosedTrailing: Boolean): List<QuoteRange> {
        val codeBalanced = text.count { it == '`' } % 2 == 0
        val out = ArrayList<QuoteRange>()
        var inCode = false
        var openChar = '\u0000'
        var closeChar = '\u0000'
        var start = -1
        var depth = 0
        for (i in text.indices) {
            val c = text[i]
            if (c == '`' && codeBalanced) {
                inCode = !inCode
                continue
            }
            if (inCode) continue
            if (depth == 0) {
                val matchingClose = closingQuoteFor(c)
                if (matchingClose != '\u0000') {
                    openChar = c
                    closeChar = matchingClose
                    start = i
                    depth = 1
                }
            } else {
                when (c) {
                    openChar -> depth++
                    closeChar -> {
                        depth--
                        if (depth == 0) {
                            out.add(QuoteRange(start, i + 1, closed = true))
                            start = -1
                        }
                    }
                }
            }
        }
        if (allowUnclosedTrailing && depth > 0 && start >= 0) {
            out.add(QuoteRange(start, text.length, closed = false))
        }
        return out
    }

    private fun isSpokenDialogue(text: String, quote: QuoteRange): Boolean {
        val innerStart = (quote.start + 1).coerceAtMost(quote.endExclusive)
        val innerEnd = if (quote.closed) (quote.endExclusive - 1).coerceAtLeast(innerStart) else quote.endExclusive
        val inner = text.substring(innerStart, innerEnd).trim()
        val precededByColon = precedesWithSpeechColon(text, quote.start)
        if (!quote.closed) {
            return quote.start == 0 || precededByColon ||
                inner.length >= MIN_DIALOGUE_CHARS || inner.any { it in DIALOGUE_PUNCTUATION }
        }
        if (inner.isEmpty()) return false
        if (inner.length >= MIN_DIALOGUE_CHARS) return true
        if (inner.any { it in DIALOGUE_PUNCTUATION }) return true
        if (precededByColon) return true
        val atEdge = quote.start == 0 || quote.endExclusive == text.length
        return atEdge && inner.length >= 2
    }

    private fun precedesWithSpeechColon(text: String, quoteStart: Int): Boolean {
        var i = quoteStart - 1
        while (i >= 0 && text[i].isWhitespace()) i--
        return i >= 0 && (text[i] == '：' || text[i] == ':')
    }

    private fun closingQuoteFor(ch: Char): Char = when (ch) {
        L_DQ -> R_DQ
        L_CB -> R_CB
        L_WB -> R_WB
        else -> '\u0000'
    }
}
