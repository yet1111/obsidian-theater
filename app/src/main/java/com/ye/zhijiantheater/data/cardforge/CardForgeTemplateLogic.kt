package com.ye.zhijiantheater.data.cardforge

/** Only tokens in the original template are interpreted. Conditional blocks use the first closing marker. */
internal object CardForgeTemplateLogic {
    private enum class Token(val marker: String) {
        USER("{{user}}"),
        CHARACTER("{{char}}"),
        PERSONA("{{user_persona}}"),
        BLOCK("{{#user_persona}}"),
    }

    private const val BLOCK_END = "{{/user_persona}}"

    private inline fun scan(
        text: String,
        start: Int,
        end: Int,
        allowBlocks: Boolean,
        visit: (Int, Int, Token) -> Unit,
    ) {
        var cursor = start
        var canOpenBlock = allowBlocks
        while (cursor + 1 < end) {
            if (text[cursor] != '{' || text[cursor + 1] != '{') {
                cursor++
                continue
            }
            val token = Token.entries.firstOrNull {
                (it != Token.BLOCK || canOpenBlock) && it.marker.length <= end - cursor &&
                    text.startsWith(it.marker, cursor, ignoreCase = true)
            }
            if (token == null) {
                cursor++
                continue
            }
            var next = cursor + token.marker.length
            if (token == Token.BLOCK) {
                val close = text.indexOf(BLOCK_END, next, ignoreCase = true)
                if (close < 0) {
                    // No later opener can close either. Continue recognizing simple tokens in this literal tail.
                    canOpenBlock = false
                    cursor = next
                    continue
                }
                next = close + BLOCK_END.length
            }
            visit(cursor, next, token)
            cursor = next
        }
    }

    /** Zero for plain text, otherwise the exclusive end of the last token starting before the byte-budget cut. */
    fun lastTokenEndBefore(text: String, cut: Int): Int {
        var lastEnd = 0
        scan(text, 0, text.length, allowBlocks = true) { start, end, _ ->
            if (start >= cut) return lastEnd
            lastEnd = end
            if (end >= cut) return end
        }
        return lastEnd
    }

    fun render(
        text: String,
        charName: String,
        playerName: String,
        playerPersona: String,
        maxOutputBytes: Int,
    ): CardForgeParserLogic.RenderedTemplate {
        val output = NormalizedOutput(maxOutputBytes)
        fun appendRange(start: Int, end: Int, allowBlocks: Boolean) {
            var from = start
            scan(text, start, end, allowBlocks) { tokenStart, tokenEnd, token ->
                output.append(text, from, tokenStart)
                if (output.truncated) return
                when (token) {
                    Token.USER -> output.append(playerName)
                    Token.CHARACTER -> output.append(charName.ifEmpty { token.marker })
                    Token.PERSONA -> output.append(playerPersona)
                    Token.BLOCK -> if (playerPersona.isNotEmpty()) {
                        appendRange(tokenStart + token.marker.length, tokenEnd - BLOCK_END.length, allowBlocks = false)
                    }
                }
                if (output.truncated) return
                from = tokenEnd
            }
            output.append(text, from, end)
        }
        appendRange(0, text.length, allowBlocks = true)
        return output.finish()
    }

    /** Keep only a UTF-8-budgeted prefix. Whitespace beyond the budget matters only if more content follows. */
    private class NormalizedOutput(maxBytes: Int) {
        private val prefix = StringBuilder()
        private var remaining = maxBytes.coerceAtLeast(0)
        private var contentEnd = 0
        private var pendingHigh: Char? = null
        private var afterCR = false
        var truncated = false
            private set

        fun append(value: String, start: Int = 0, end: Int = value.length) {
            for (i in start until end) {
                if (truncated) return
                val ch = value[i]
                val high = pendingHigh
                if (high != null) {
                    pendingHigh = null
                    if (ch.isLowSurrogate()) {
                        appendScalar(Character.toCodePoint(high, ch))
                        continue
                    }
                    appendScalar(0xfffd)
                }
                when {
                    ch.isHighSurrogate() -> pendingHigh = ch
                    ch.isLowSurrogate() -> appendScalar(0xfffd)
                    else -> appendScalar(ch.code)
                }
            }
        }

        private fun appendScalar(raw: Int) {
            val skipLF = afterCR && raw == '\n'.code
            afterCR = raw == '\r'.code
            if (skipLF) return
            val cp = if (afterCR) '\n'.code else raw
            val whitespace = cp <= Char.MAX_VALUE.code && (cp.toChar().isWhitespace() || cp == 0xfeff)
            if (whitespace && contentEnd == 0) return
            val bytes = when {
                cp <= 0x7f -> 1
                cp <= 0x7ff -> 2
                cp <= 0xffff -> 3
                else -> 4
            }
            if (bytes > remaining) {
                remaining = 0
                if (!whitespace) truncated = true
                return
            }
            prefix.appendCodePoint(cp)
            remaining -= bytes
            if (!whitespace) contentEnd = prefix.length
        }

        fun finish(): CardForgeParserLogic.RenderedTemplate {
            if (pendingHigh != null) appendScalar(0xfffd)
            prefix.setLength(contentEnd)
            return CardForgeParserLogic.RenderedTemplate(prefix.toString(), truncated)
        }
    }
}
