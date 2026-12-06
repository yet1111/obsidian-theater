package com.ye.zhijiantheater.data.savecore

object PortableRegexLint {
    private data class Group(val hadRepeatBefore: Boolean, var quantified: Boolean = false, var alternation: Boolean = false)

    private val bounds = Regex("""\{([0-9]+)(?:,([0-9]*))?\}""")
    private val hex4 = Regex("""[0-9a-fA-F]{4}""")
    private val hex2 = Regex("""[0-9a-fA-F]{2}""")
    private val portableEscapes = setOf(
        'n', 'r', 't', 'f', '^', '$', '\\', '.', '*', '+', '?', '(', ')', '[', ']', '{', '}', '|', '/', '-',
    )
    private val quantChars = setOf('*', '+', '?', '{')

    private class Quantifiers(private val pattern: String) {
        var nextIndex = 0
            private set
        private var previousRepeat = false
        val hasPendingRepeat get() = previousRepeat
        private var consecutiveOpt = 0
        private var total = 0
        private var unbounded = 0

        fun reset() {
            previousRepeat = false
            consecutiveOpt = 0
        }

        fun resetIfUnquantified(index: Int) {
            if (pattern.getOrNull(index) !in quantChars) reset()
        }

        fun advance(cursor: Int, ch: Char, closed: Group?): String? {
            var isRepeat = ch == '*' || ch == '+'
            if (isRepeat) unbounded++
            nextIndex = cursor + 1
            if (ch == '{') {
                val match = bounds.matchAt(pattern, cursor) ?: return "syntax"
                val min = match.groupValues[1].toIntOrNull() ?: return "quantifier_range"
                val max = match.groups[2]?.let { it.value.toIntOrNull() ?: return "quantifier_range" } ?: min
                if (min > 64 || max > 128) return "quantifier_range"
                if (max < min) return "syntax"
                isRepeat = max > 1
                nextIndex = match.range.last + 1
            }
            if (isRepeat && closed?.quantified == true) return "nested_quantifier"
            if (isRepeat && closed?.alternation == true) return "alt_quantifier"
            if (++total > 12 || unbounded > 2) return "too_many_quantifiers"
            if (isRepeat) {
                if (previousRepeat) return "adjacent_quantifier"
                previousRepeat = true
                consecutiveOpt = 0
            } else {
                if (closed?.hadRepeatBefore == true && (ch == '?' || pattern.startsWith("{0,1}", cursor))) previousRepeat = true
                if (++consecutiveOpt > 2) return "adjacent_quantifier"
            }
            if (pattern.getOrNull(nextIndex) == '?') nextIndex++
            return if (pattern.getOrNull(nextIndex) in quantChars) "syntax" else null
        }
    }

    fun validate(pattern: String): PortableRegexResult {
        if (pattern.length !in 1..320) return invalid("length")
        val groups = ArrayDeque<Group>()
        var closed: Group? = null
        var cursor = 0
        var inClass = false
        var classStart = false
        var wildcard = false
        var lastWildcardEnd = -1
        val quantifiers = Quantifiers(pattern)

        while (cursor < pattern.length) {
            val ch = pattern[cursor]
            if (ch == '\\') {
                val escaped = pattern.getOrNull(cursor + 1) ?: return invalid("syntax")
                escapeError(pattern, cursor, escaped, inClass)?.let { return invalid(it) }
                cursor += when (escaped) {
                    'u' -> 6
                    'x' -> 4
                    else -> 2
                }
                if (inClass) {
                    classStart = false
                    continue
                }
                closed = null
                wildcard = false
                quantifiers.resetIfUnquantified(cursor)
                continue
            }
            if (inClass) {
                if (ch == ']') {
                    if (classStart) return invalid("syntax")
                    inClass = false
                    cursor++
                    quantifiers.resetIfUnquantified(cursor)
                    continue
                }
                if (ch == '^' && classStart && pattern.getOrNull(cursor - 1) == '[') {
                    cursor++
                    continue
                }
                if (ch == '[' || (ch == '&' && pattern.getOrNull(cursor + 1) == '&')) {
                    return invalid("non_portable_class")
                }
                classStart = false
                cursor++
                continue
            }
            when (ch) {
                ']', '}' -> return invalid("syntax")
                '[' -> {
                    inClass = true
                    classStart = true
                    closed = null
                    wildcard = false
                    cursor++
                }
                '(' -> {
                    val extension = pattern.startsWith("(?", cursor)
                    if (extension && !pattern.startsWith("(?:", cursor)) {
                        return invalid(groupExtensionError(pattern, cursor))
                    }
                    groups.addLast(Group(quantifiers.hasPendingRepeat))
                    if (groups.size > 4) return invalid("depth")
                    closed = null
                    wildcard = false
                    cursor += if (extension) 3 else 1
                }
                ')' -> {
                    val group = groups.removeLastOrNull() ?: return invalid("syntax")
                    groups.lastOrNull()?.let {
                        it.quantified = it.quantified || group.quantified
                        it.alternation = it.alternation || group.alternation
                    }
                    closed = group
                    wildcard = false
                    cursor++
                    quantifiers.resetIfUnquantified(cursor)
                }
                '|' -> {
                    groups.lastOrNull()?.alternation = true
                    quantifiers.reset()
                    closed = null
                    wildcard = false
                    cursor++
                }
                '*', '+', '?', '{' -> {
                    val wildcardLoop = wildcard && (ch == '*' || ch == '+')
                    if (wildcardLoop && lastWildcardEnd == cursor - 1) return invalid("double_wildcard_loop")
                    quantifiers.advance(cursor, ch, closed)?.let { return invalid(it) }
                    cursor = quantifiers.nextIndex
                    groups.lastOrNull()?.quantified = true
                    if (wildcardLoop) lastWildcardEnd = cursor
                    closed = null
                    wildcard = false
                }
                else -> {
                    wildcard = ch == '.'
                    closed = null
                    cursor++
                    quantifiers.resetIfUnquantified(cursor)
                }
            }
        }
        if (inClass || groups.isNotEmpty()) return invalid("syntax")
        return try {
            Regex(pattern)
            PortableRegexResult(true)
        } catch (syntax: IllegalArgumentException) {
            invalid("syntax")
        }
    }

    private fun groupExtensionError(pattern: String, cursor: Int) = when (pattern.getOrNull(cursor + 2)) {
        '!', '=' -> "lookahead"
        '<' -> if (pattern.getOrNull(cursor + 3) in listOf('!', '=')) "lookbehind" else "group_type"
        else -> "group_type"
    }

    private fun escapeError(pattern: String, cursor: Int, escaped: Char, inClass: Boolean): String? = when {
        escaped in '1'..'9' || escaped == 'k' -> "backref"
        escaped == 'p' || escaped == 'P' -> "unicode_property_non_portable"
        escaped == '-' && !inClass -> "non_portable_escape"
        escaped in portableEscapes -> null
        escaped == 'u' && cursor + 6 <= pattern.length && hex4.matches(pattern.substring(cursor + 2, cursor + 6)) -> null
        escaped == 'x' && cursor + 4 <= pattern.length && hex2.matches(pattern.substring(cursor + 2, cursor + 4)) -> null
        else -> "non_portable_escape"
    }

    private fun invalid(reason: String) = PortableRegexResult(false, reason)
}
