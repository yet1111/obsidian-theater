package com.ye.zhijiantheater.ui.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import com.ye.zhijiantheater.ui.theme.TheaterUiColors
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import com.ye.zhijiantheater.ui.theme.TheaterPalette

enum class ProseParagraphKind { PROSE, QUOTE_CARD, THOUGHT, DIVIDER }

data class ProseParagraph(
    val text: String,
    val isNarration: Boolean,
    val isDialogue: Boolean,
    val kind: ProseParagraphKind = ProseParagraphKind.PROSE,
)

internal val ParagraphSplit = Regex("\\n(?:[ \\t\\u3000]*\\n)+")
private val QuotePrefix = Regex("^[ \\t]*>[ \\t]?")
private val HeadingPrefix = Regex("^[ \\t]{0,3}#{1,6}[ \\t]+")
private val MarkdownLink = Regex("""!?\[([^\]]*)]\([^)]*\)""")
private val MarkdownStrike = Regex("""~~(.+?)~~""")
private val MarkdownInlineCode = Regex("""`([^`\n]+)`""")
private val MarkdownDoubleUnderline = Regex("""__(.+?)__""")
private val PreviewWhitespace = Regex("""\s+""")

private const val L_DQ = '\u201C' // “
private const val R_DQ = '\u201D' // ”
private const val L_CB = '\u300C' // 「
private const val R_CB = '\u300D' // 」
private const val L_WB = '\u300E' // 『
private const val R_WB = '\u300F' // 』

/** 搜索命中文字：近白暖象牙，压在琥珀底上锐利清晰。 */
private val SearchHighlightInk = TheaterUiColors.searchHighlightInk

fun parseTheaterParagraphs(raw: String): List<ProseParagraph> {
    if (raw.isBlank()) return emptyList()
    val normalized = raw.replace("\r\n", "\n").replace('\r', '\n')
    return normalized.split(ParagraphSplit).mapNotNull(::parseBlock)
}

/** 从原始剧情文本提取单行纯文本预览：复用正文分段/分割线/弯引号规则，剥除格式符但保留数字间字面星号（如 `2*3`、`12****34`）。 */
fun extractPlainProsePreview(raw: String): String {
    if (raw.isBlank()) return ""
    val normalized = raw.replace("\r\n", "\n").replace('\r', '\n')
    val joined = normalized.lines()
        .filterNot { isSceneDivider(it) }
        .joinToString("\n") { line ->
            val unquoted = QuotePrefix.replaceFirst(line, "")
            HeadingPrefix.replaceFirst(unquoted, "")
        }
        .replace(MarkdownLink, "$1")
        .replace(MarkdownStrike, "$1")
        .replace(MarkdownInlineCode, "$1")
        .replace(MarkdownDoubleUnderline, "$1")
    return beautifyCjkQuotes(stripFormatStars(joined))
        .replace(PreviewWhitespace, " ")
        .trim()
}

private fun stripFormatStars(s: String): String {
    if ('*' !in s) return s
    val out = StringBuilder(s.length)
    var i = 0
    while (i < s.length) {
        if (s[i] == '*') {
            var j = i
            while (j < s.length && s[j] == '*') j++
            val betweenDigits = i > 0 && j < s.length && s[i - 1].isDigit() && s[j].isDigit()
            if (betweenDigits) out.append(s, i, j)
            i = j
        } else {
            out.append(s[i])
            i++
        }
    }
    return out.toString()
}

private fun parseBlock(block: String): ProseParagraph? {
    if (block.isBlank()) return null
    val lines = block.trim('\n').lines()
    val quote = lines.filterNot(String::isBlank).all { QuotePrefix.containsMatchIn(it) }
    if (!quote && isSceneDivider(block)) return ProseParagraph("", true, false, ProseParagraphKind.DIVIDER)

    var text = lines.joinToString("\n") { QuotePrefix.replaceFirst(it, "") }.trim()
    val starred = isSingleStarWrapped(text)
    if (starred) text = text.substring(1, text.lastIndex).trim()
    val bold = text.length > 4 && text.startsWith("**") && text.endsWith("**") &&
        "**" !in text.substring(2, text.length - 2)
    if (bold) text = text.substring(2, text.length - 2).trim()

    text = sanitizeStars(beautifyCjkQuotes(text)).trim()
    if (text.isEmpty()) return null
    val kind = when {
        quote -> ProseParagraphKind.QUOTE_CARD
        starred || isWholeParenthetical(text) -> ProseParagraphKind.THOUGHT
        else -> ProseParagraphKind.PROSE
    }
    val dialogue = kind == ProseParagraphKind.PROSE && (bold || isWholeQuoted(text))
    return ProseParagraph(text, kind != ProseParagraphKind.PROSE, dialogue, kind)
}

private fun isSceneDivider(block: String): Boolean {
    val symbol = block.firstOrNull { !it.isWhitespace() } ?: return false
    return symbol in "-—*·•~" && block.all { it == symbol || it.isWhitespace() } && block.count { it == symbol } >= 3
}

private fun isWholeParenthetical(text: String): Boolean {
    val close = when (text.first()) {
        '（' -> '）'
        '(' -> ')'
        else -> return false
    }
    return text.last() == close && text.indexOf(close) == text.lastIndex &&
        text.indexOf(text.first(), startIndex = 1) < 0
}

internal fun startsWithDialogueQuote(text: String): Boolean =
    when (text.firstOrNull()) {
        L_DQ, L_CB, L_WB, '"' -> true
        else -> false
    }

/** 流式活跃尾段是否正处于「以对白引号起手、尚未闭合」状态，避免纯对白在流式写入时短暂误闪左侧旁白条。 */
internal fun isUnclosedLeadingDialogue(text: String): Boolean {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return false
    val open = trimmed.first()
    val close = when (open) {
        L_DQ -> R_DQ
        L_CB -> R_CB
        L_WB -> R_WB
        '"' -> '"'
        else -> return false
    }
    if (open == '"') return trimmed.indexOf('"', startIndex = 1) < 0
    var depth = 0
    for (c in trimmed) {
        when (c) {
            open -> depth++
            close -> if (--depth == 0) return false
        }
    }
    return depth > 0
}

private fun isSingleStarWrapped(s: String): Boolean {
    if (s.length < 3) return false
    if (!s.startsWith("*") || s.startsWith("**")) return false
    if (!s.endsWith("*") || s.endsWith("**")) return false
    return s.indexOf('*', 1) == s.length - 1
}

private fun isWholeQuoted(s: String): Boolean {
    if (s.length < 2) return false
    val close = when (s.first()) {
        L_DQ -> R_DQ
        L_CB -> R_CB
        L_WB -> R_WB
        else -> return false
    }
    if (s.last() != close) return false
    var depth = 0
    for (i in s.indices) {
        when (s[i]) {
            s.first() -> depth++
            close -> if (--depth == 0) return i == s.lastIndex
        }
    }
    return false
}

private fun balancedTicks(s: String): Boolean {
    var n = 0
    for (c in s) if (c == '`') n++
    return n % 2 == 0
}

private fun isCjkOrFullWidth(c: Char): Boolean =
    c in '\u4E00'..'\u9FFF' ||
        c in '\u3400'..'\u4DBF' ||
        c in '\u3000'..'\u303F' ||
        c in '\uFF00'..'\uFFEF' ||
        c == '\u2026' || c == '\u2014'

/** 线性 O(n)：仅将内部含中文/全角标点的成对直引号转为弯引号，换行与代码段边界重置配对。 */
internal fun beautifyCjkQuotes(s: String): String {
    if ('"' !in s) return s
    val chars = s.toCharArray()
    val codeOk = balancedTicks(s)
    var inCode = false
    var open = -1
    for (i in chars.indices) {
        when (chars[i]) {
            '`' -> {
                if (codeOk) {
                    inCode = !inCode
                    open = -1
                }
            }
            '\n' -> {
                open = -1
            }
            '"' -> {
                if (!inCode) {
                    if (open < 0) {
                        open = i
                    } else {
                        var cjk = false
                        var k = open + 1
                        while (k < i) {
                            if (isCjkOrFullWidth(chars[k])) {
                                cjk = true
                                break
                            }
                            k++
                        }
                        if (cjk) {
                            chars[open] = L_DQ
                            chars[i] = R_DQ
                        }
                        open = -1
                    }
                }
            }
        }
    }
    return String(chars)
}

/** 保留成对 `**`，剥除孤立 `*` 与未闭合的 `**`，代码段内原样保留。 */
private fun sanitizeStars(s: String): String {
    if ('*' !in s) return s
    val codeOk = balancedTicks(s)
    val sb = StringBuilder(s.length)
    val boldMarks = ArrayList<Int>()
    var inCode = false
    var i = 0
    while (i < s.length) {
        val c = s[i]
        if (c == '`' && codeOk) {
            inCode = !inCode
            sb.append(c)
            i++
            continue
        }
        if (c == '*' && !inCode) {
            var j = i
            while (j < s.length && s[j] == '*') j++
            if (j - i >= 2) {
                boldMarks.add(sb.length)
                sb.append("**")
            }
            i = j
            continue
        }
        sb.append(c)
        i++
    }
    if (boldMarks.size % 2 == 1) {
        val p = boldMarks.last()
        sb.delete(p, p + 2)
    }
    return sb.toString()
}

fun buildStyledParagraph(
    para: ProseParagraph,
    palette: TheaterPalette,
    dialogueAccent: Boolean,
    hasBg: Boolean,
    highlightQuery: String = "",
    cjkLatinSpacing: Boolean = true,
): AnnotatedString {
    val text = para.text
    val wholeDialogue = para.isDialogue && dialogueAccent
    val baseColor = when {
        wholeDialogue -> palette.dialogue
        dialogueAccent && para.kind == ProseParagraphKind.THOUGHT -> palette.thought
        dialogueAccent -> palette.narration
        else -> palette.ink
    }
    val dialogueShadow = if (!palette.isDark) {
        null
    } else if (hasBg) {
        Shadow(TheaterUiColors.strongTextShadow, Offset(0f, 2f), 8.5f)
    } else {
        Shadow(TheaterUiColors.softTextShadow, Offset(0f, 1f), 3f)
    }
    val codeOk = balancedTicks(text)

    val builder = AnnotatedString.Builder(text.length)
    val run = StringBuilder()
    var bold = false
    var depth = 0
    var code = false
    var runBold = false
    var actionDepth = 0
    var runAction = false
    var runQuote = false
    var runCode = false
    var runBracket = false
    // 行内动作的括号本体退后一档；独段 THOUGHT 整段同色不拆
    val dimBrackets = para.kind != ProseParagraphKind.THOUGHT

    fun flush() {
        if (run.isEmpty()) return
        val highlight = !runCode && (wholeDialogue || (dialogueAccent && runQuote))
        builder.pushStyle(
            SpanStyle(
                color = when {
                    runCode -> palette.inkSecondary
                    highlight -> palette.dialogue
                    runBracket -> palette.thought.copy(alpha = 0.45f)
                    runAction -> palette.thought
                    else -> baseColor
                },
                fontWeight = when {
                    runBold -> FontWeight.SemiBold
                    highlight -> FontWeight.SemiBold
                    else -> FontWeight.Normal
                },
                fontStyle = FontStyle.Normal,
                fontFamily = if (runCode) FontFamily.Monospace else null,
                background = if (runCode) palette.accentSoft else Color.Unspecified,
                shadow = if (highlight) dialogueShadow else null,
            )
        )
        builder.append(run.toString())
        builder.pop()
        run.setLength(0)
    }

    fun put(c: Char, bracket: Boolean = false) {
        val q = depth > 0
        val action = !q && actionDepth > 0
        val dim = bracket && action && dimBrackets
        if (run.isNotEmpty() &&
            (runBold != bold || runQuote != q || runCode != code || runAction != action || runBracket != dim)) flush()
        if (run.isEmpty()) {
            runBold = bold
            runAction = action
            runQuote = q
            runCode = code
            runBracket = dim
        }
        run.append(c)
    }

    var i = 0
    while (i < text.length) {
        val c = text[i]
        when {
            c == '`' && codeOk -> {
                code = !code
                i++
            }
            code -> {
                put(c)
                i++
            }
            c == '*' && i + 1 < text.length && text[i + 1] == '*' -> {
                bold = !bold
                i += 2
            }
            !wholeDialogue && depth == 0 && (c == '（' || c == '(') -> {
                actionDepth++
                put(c, bracket = true)
                i++
            }
            !wholeDialogue && depth == 0 && (c == '）' || c == ')') -> {
                put(c, bracket = true)
                actionDepth = (actionDepth - 1).coerceAtLeast(0)
                i++
            }
            c == L_DQ || c == L_CB || c == L_WB -> {
                depth++
                put(c)
                i++
            }
            c == R_DQ || c == R_CB || c == R_WB -> {
                put(c)
                if (depth > 0) depth--
                i++
            }
            else -> {
                put(c)
                i++
            }
        }
    }
    flush()

    val visible = builder.toAnnotatedString()
    val base = if (cjkLatinSpacing) applyCjkLatinSpacing(visible) else visible
    val query = highlightQuery.trim()
    if (query.isEmpty() || base.text.isEmpty()) return base
    return applySearchHighlight(base, query, palette)
}

/** Iterate code points but address Compose spans in UTF-16. Code runs break adjacency on both sides. */
private fun applyCjkLatinSpacing(base: AnnotatedString): AnnotatedString {
    var out: AnnotatedString.Builder? = null
    var previous = -1
    var previousStart = 0
    for (run in base.spanStyles) {
        if (run.item.fontFamily == FontFamily.Monospace) {
            previous = -1
            continue
        }
        var i = run.start
        while (i < run.end) {
            val current = base.text.codePointAt(i)
            if ((isAsciiAlphanumeric(previous) && isHan(current)) || (isAsciiAlphanumeric(current) && isHan(previous))) {
                val builder = out ?: AnnotatedString.Builder(base).also { out = it }
                builder.addStyle(MicroSpacing, previousStart, i)
            }
            previousStart = i
            previous = current
            i += Character.charCount(current)
        }
    }
    return out?.toAnnotatedString() ?: base
}

private val MicroSpacing = SpanStyle(letterSpacing = 0.14.em)
private fun isAsciiAlphanumeric(cp: Int) = cp in 65..90 || cp in 97..122 || cp in 48..57
private fun isHan(cp: Int) = cp >= 0x2E80 && Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN

/** 在最终可见文本上（已剥除 ** 与 ` 标记）叠加所有忽略大小写的命中高亮；不改字重以免搜索打字时重排跳动。 */
internal fun applySearchHighlight(
    base: AnnotatedString,
    query: String,
    palette: TheaterPalette,
): AnnotatedString {
    val needle = query.trim()
    if (needle.isEmpty() || base.text.isEmpty()) return base
    val text = base.text
    var idx = text.indexOf(needle, startIndex = 0, ignoreCase = true)
    if (idx < 0) return base

    val hit = SpanStyle(
        background = palette.searchHighlightBg,
        color = if (palette.isDark) SearchHighlightInk else palette.ink,
        fontStyle = FontStyle.Normal,
    )
    val out = AnnotatedString.Builder(base)
    while (idx >= 0) {
        val end = idx + needle.length
        out.addStyle(hit, idx, end)
        idx = text.indexOf(needle, startIndex = end, ignoreCase = true)
    }
    return out.toAnnotatedString()
}

