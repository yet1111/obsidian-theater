package com.ye.zhijiantheater.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.model.LocalTypographyStyle
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.TheaterPalette
import java.util.regex.Pattern

@Immutable
data class ProseStyle(
    val fontSizeSp: Float,
    val fontFamily: FontFamily,
    val dialogueAccent: Boolean,
    val hasBg: Boolean,
    val lineHeightMultiplier: Float,
    val paragraphSpacingDp: Float,
    val isBookMode: Boolean,
    val firstLineIndent: Boolean = false,
    val cjkLatinSpacing: Boolean = true,
    val horizontalPaddingDp: Float = 16f,
    val bubbleNarrationBar: Boolean = false,
    val editorialDialogueRail: Boolean = false,
) {
    private val line = lineHeightMultiplier.takeUnless(Float::isNaN)?.coerceIn(1.45f, 2.20f) ?: 1.78f
    private val gap = paragraphSpacingDp.takeUnless(Float::isNaN)?.coerceIn(5f, 24f) ?: 11f
    val lineHeight = fontSizeSp * if (isBookMode) (line + 0.06f).coerceAtMost(2.20f) else line
    val narrationGap = if (isBookMode) gap * 1.15f + 1f else gap
    val dialogueGap = narrationGap + 2f
    val pageMargin = if (isBookMode) horizontalPaddingDp else (14f + (horizontalPaddingDp - 16f) * 0.5f).coerceIn(12f, 20f)
}

@Composable
fun rememberProseStyle(
    fontSizeSp: Float,
    fontFamily: FontFamily,
    dialogueAccent: Boolean,
    hasBg: Boolean,
    lineHeightMultiplier: Float,
    paragraphSpacingDp: Float,
    isBookMode: Boolean,
    local: LocalTypographyStyle = LocalTypographyStyle(),
): ProseStyle = remember(fontSizeSp, fontFamily, dialogueAccent, hasBg, lineHeightMultiplier, paragraphSpacingDp, isBookMode, local) {
    ProseStyle(fontSizeSp, fontFamily, dialogueAccent, hasBg, lineHeightMultiplier, paragraphSpacingDp, isBookMode,
        local.firstLineIndent, local.cjkLatinSpacing, local.horizontalPaddingDp)
}

@Composable
private fun ProseStyle.textStyle(streaming: Boolean = false): TextStyle {
    val palette = LocalTheaterPalette.current
    val density = LocalDensity.current
    return remember(this, palette, streaming, density) {
        val proseShadow = if (hasBg && palette.isDark) {
            with(density) {
                Shadow(palette.scrim(0.92f), Offset(0f, 0.8.dp.toPx()), 2.6.dp.toPx())
            }
        } else {
            null
        }
        TextStyle(
            color = if (dialogueAccent) palette.narration else palette.ink,
            fontSize = fontSizeSp.sp,
            lineHeight = lineHeight.sp,
            fontFamily = fontFamily,
            fontWeight = FontWeight.Normal,
            fontStyle = FontStyle.Normal,
            letterSpacing = if (isBookMode) 0.42.sp else 0.28.sp,
            textAlign = TextAlign.Start,
            lineBreak = if (isBookMode && !streaming) LineBreak.Paragraph else LineBreak.Simple,
            shadow = proseShadow,
        )
    }
}

/** `>` 段占非分隔段落 ≥40% 时视为常规旁白（去框留痕），否则才是稀有的信件 / 纸条卡。 */
internal fun isQuoteNarrationDominant(paragraphs: List<ProseParagraph>): Boolean {
    var total = 0
    var quoteCount = 0
    for (para in paragraphs) {
        if (para.kind == ProseParagraphKind.DIVIDER) continue
        total++
        if (para.kind == ProseParagraphKind.QUOTE_CARD) quoteCount++
    }
    return total > 0 && quoteCount * 5 >= total * 2
}

/**
 * 常规 `>` 旁白始终呈现 3B 暮色极光渐变左竖条；对话段已去除左竖线，两者不再冲突。
 */
internal fun shouldRenderQuoteNarrationBar(
    quoteNarration: Boolean,
    @Suppress("UNUSED_PARAMETER") editorialDialogueRail: Boolean = false,
): Boolean = quoteNarration

/**
 * 判定段落是否呈现「左侧发光竖条 + 洗色渐变 + 三层微光动效」：
 * - 使用 `>` 写旁白的作品（`quoteNarration == true`）：保持原有规则，仅 `QUOTE_CARD` 呈现，避免改变已有作者版区分；
 * - 未使用 `>` 写旁白的作品（如公测版序章、导入角色卡与直连模型正文）：在气泡模式女主正文中，非纯对白普通段落自动呈现同款左侧动效；
 * - 流式尾段遇到未闭合起手对白时不误闪。
 */
internal fun shouldUseNarrationBar(
    para: ProseParagraph,
    quoteNarration: Boolean,
    bubbleNarrationBar: Boolean,
    activeStreamingTail: Boolean = false,
): Boolean = when (para.kind) {
    ProseParagraphKind.QUOTE_CARD -> quoteNarration
    ProseParagraphKind.PROSE -> bubbleNarrationBar && !quoteNarration && !para.isDialogue &&
        !(activeStreamingTail && isUnclosedLeadingDialogue(para.text))
    else -> false
}

internal data class RenderedProseBlock(
    val para: ProseParagraph,
    val styled: AnnotatedString,
    val isDialogueRail: Boolean = false,
)

private fun expandVisualParagraphs(
    paragraphs: List<ProseParagraph>,
    style: ProseStyle,
    allowUnclosedLast: Boolean = false,
): List<ProseVisualSegment> {
    val split = style.editorialDialogueRail && style.dialogueAccent && !style.isBookMode
    if (!split) return paragraphs.map { ProseVisualSegment(it, isDialogueRail = false) }
    val out = ArrayList<ProseVisualSegment>(paragraphs.size * 2)
    paragraphs.forEachIndexed { idx, para ->
        val allowUnclosed = allowUnclosedLast && idx == paragraphs.lastIndex
        out.addAll(ProseDialogueSplitLogic.expandForEditorialRail(para, allowUnclosedTrailing = allowUnclosed))
    }
    return out
}

@Composable
fun TheaterProseBlock(
    rawText: String,
    style: ProseStyle,
    modifier: Modifier = Modifier,
    highlightQuery: String = "",
    showCursor: Boolean = false,
    paragraphModifier: @Composable (String) -> Modifier = { Modifier },
) {
    val palette = LocalTheaterPalette.current
    val dialogueAccent = style.dialogueAccent
    val hasBg = style.hasBg
    val query = highlightQuery.trim()
    val blocks = remember(
        rawText, palette, dialogueAccent, hasBg, query,
        style.cjkLatinSpacing, style.editorialDialogueRail, style.isBookMode, showCursor,
    ) {
        val parsed = expandVisualParagraphs(parseTheaterParagraphs(rawText), style)
        parsed.mapIndexed { idx, seg ->
            val styled = buildStyledParagraph(seg.para, palette, dialogueAccent, hasBg, query, style.cjkLatinSpacing)
            val withCursor = if (showCursor && idx == parsed.lastIndex) {
                AnnotatedString.Builder(styled).apply {
                    pushStyle(SpanStyle(color = palette.accent, fontStyle = FontStyle.Normal))
                    append("▌")
                    pop()
                }.toAnnotatedString()
            } else {
                styled
            }
            RenderedProseBlock(seg.para, withCursor, seg.isDialogueRail)
        }
    }

    val baseStyle = style.textStyle(streaming = false)
    val quoteNarration = remember(blocks) { isQuoteNarrationDominant(blocks.map { it.para }) }
    val motionEnabled = rememberProseMotionEnabled()
    val entrance = LocalProseEntryMotion.current && motionEnabled
    val chrome = remember(
        style.firstLineIndent, style.isBookMode, style.bubbleNarrationBar,
        style.editorialDialogueRail, quoteNarration, motionEnabled, entrance,
    ) {
        ParagraphChrome(
            indent = style.firstLineIndent,
            isBookMode = style.isBookMode,
            quoteNarration = quoteNarration,
            bubbleNarrationBar = style.bubbleNarrationBar,
            editorialDialogueRail = style.editorialDialogueRail,
            motionEnabled = motionEnabled,
            entrance = entrance,
            actionDelayMs = if (entrance) 90L else 0L,
        )
    }

    Column(modifier = modifier) {
        blocks.forEachIndexed { index, block ->
            if (index > 0) {
                val prev = blocks[index - 1]
                val gap = if (block.isDialogueRail || prev.isDialogueRail || block.para.isDialogue || prev.para.isDialogue) {
                    style.dialogueGap
                } else {
                    style.narrationGap
                }
                Spacer(Modifier.height(gap.dp))
            }
            Box(paragraphModifier(block.para.text)) {
                ProseParagraphContent(block.para, block.styled, baseStyle, chrome, isDialogueRail = block.isDialogueRail)
            }
        }
    }
}

@Immutable
private data class ParagraphChrome(
    val indent: Boolean,
    val isBookMode: Boolean,
    val quoteNarration: Boolean,
    val bubbleNarrationBar: Boolean = false,
    val editorialDialogueRail: Boolean = false,
    val activeStreamingTail: Boolean = false,
    val motionEnabled: Boolean = false,
    /** 仅流式有值：true 时旁白左缘细线底端亮起柔光「笔锋」。 */
    val streamingTip: Boolean? = null,
    val entrance: Boolean = false,
    val actionDelayMs: Long = 0L,
)

@Composable
private fun ProseParagraphContent(
    para: ProseParagraph,
    styled: AnnotatedString,
    baseStyle: TextStyle,
    chrome: ParagraphChrome,
    inlineContent: Map<String, InlineTextContent> = emptyMap(),
    isDialogueRail: Boolean = false,
) {
    val palette = LocalTheaterPalette.current
    if (isDialogueRail) {
        EditorialDialogueRailParagraph(styled, baseStyle, inlineContent)
        return
    }
    when (para.kind) {
        ProseParagraphKind.DIVIDER -> SceneDivider()
        ProseParagraphKind.QUOTE_CARD -> when {
            shouldRenderQuoteNarrationBar(chrome.quoteNarration, chrome.editorialDialogueRail) -> {
                QuoteNarrationParagraph(
                    styled = styled,
                    baseStyle = baseStyle,
                    isBookMode = chrome.isBookMode,
                    streamingTip = chrome.streamingTip,
                    entrance = chrome.entrance,
                    motionEnabled = chrome.motionEnabled,
                    inlineContent = inlineContent,
                )
            }
            chrome.quoteNarration -> {
                val indented = chrome.indent && !startsWithDialogueQuote(para.text)
                val paraStyle = if (indented) baseStyle.copy(textIndent = TextIndent(firstLine = 2.em)) else baseStyle
                Text(styled, style = paraStyle, inlineContent = inlineContent)
            }
            else -> {
                // 稀有信件 / 纸条：轻薄信笺卡，不再内嵌竖线
                val shape = RoundedCornerShape(12.dp)
                Text(
                    styled,
                    style = baseStyle,
                    inlineContent = inlineContent,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(palette.quoteCardFill.copy(alpha = 0.46f))
                        .border(0.5.dp, palette.hairline, shape)
                        .padding(horizontal = 13.dp, vertical = 10.dp),
                )
            }
        }
        ProseParagraphKind.THOUGHT -> ActionParagraph(
            styled = styled,
            baseStyle = baseStyle,
            isBookMode = chrome.isBookMode,
            entrance = chrome.entrance,
            motionEnabled = chrome.motionEnabled,
            delayMs = chrome.actionDelayMs,
            inlineContent = inlineContent,
        )
        ProseParagraphKind.PROSE -> if (
            shouldUseNarrationBar(para, chrome.quoteNarration, chrome.bubbleNarrationBar, chrome.activeStreamingTail)
        ) {
            QuoteNarrationParagraph(
                styled = styled,
                baseStyle = baseStyle,
                isBookMode = chrome.isBookMode,
                streamingTip = chrome.streamingTip,
                entrance = chrome.entrance,
                motionEnabled = chrome.motionEnabled,
                inlineContent = inlineContent,
            )
        } else {
            val indented = chrome.indent && !para.isDialogue && !startsWithDialogueQuote(para.text)
            Text(styled, style = if (indented) baseStyle.copy(textIndent = TextIndent(firstLine = 2.em)) else baseStyle,
                inlineContent = inlineContent)
        }
    }
}

/**
 * 纯净对白段落：去掉左侧竖线与底托，仅靠柔光香槟金/浓墨字色与微放大字号实现干净的视觉分层。
 */
@Composable
private fun EditorialDialogueRailParagraph(
    styled: AnnotatedString,
    baseStyle: TextStyle,
    inlineContent: Map<String, InlineTextContent>,
) {
    val dialogueSize = baseStyle.fontSize.value + 0.5f
    val dialogueStyle = baseStyle.copy(
        fontSize = dialogueSize.sp,
        lineHeight = (dialogueSize * 1.74f).sp,
    )
    Text(
        text = styled,
        style = dialogueStyle,
        inlineContent = inlineContent,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
    )
}

@Composable
private fun SceneDivider() {
    val palette = LocalTheaterPalette.current
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
        Spacer(Modifier.width(46.dp).height(0.5.dp)
            .background(Brush.horizontalGradient(listOf(Color.Transparent, palette.hairline))))
        Spacer(Modifier.size(4.dp).rotate(45f).background(palette.accent.copy(alpha = 0.55f)))
        Spacer(Modifier.width(46.dp).height(0.5.dp)
            .background(Brush.horizontalGradient(listOf(palette.hairline, Color.Transparent))))
    }
}

/** 增量段落冻结状态：每帧只扫描上次冻结偏移之后的新增尾段，实现 O(tail) 120Hz 零重解析。 */
internal class IncrementalStreamParaState {
    private var previousRaw: String? = null
    private var frozenEnd = 0
    val completedBlocks = ArrayList<RenderedProseBlock>()

    // Match normalized paragraph separators against raw offsets (CRLF is one newline).
    fun activeTail(raw: String, end: Int, style: ProseStyle, palette: TheaterPalette): String {
        // A retained Done can publish authoritative text without a Snapshot. Compare only on
        // a new buffer, never on a reveal tick. No prefix string is allocated.
        val previous = previousRaw
        val changedPrefix = previous != null && previous !== raw && !raw.regionMatches(0, previous, 0, frozenEnd)
        previousRaw = raw
        if (end < frozenEnd || changedPrefix) {
            completedBlocks.clear()
            frozenEnd = 0
        }
        val matcher = rawParagraphBreak.matcher(raw).region(frozenEnd, end)
        while (matcher.find()) {
            val paragraph = raw.substring(frozenEnd, matcher.start())
            expandVisualParagraphs(parseTheaterParagraphs(paragraph), style).forEach { seg ->
                val styled = buildStyledParagraph(
                    seg.para, palette, style.dialogueAccent, style.hasBg, cjkLatinSpacing = style.cjkLatinSpacing,
                )
                completedBlocks.add(RenderedProseBlock(seg.para, styled, seg.isDialogueRail))
            }
            frozenEnd = matcher.end()
        }
        return raw.substring(frozenEnd, end)
    }

    companion object {
        private const val newline = "(?:\\r\\n|\\r(?!\\n)|\\n)"
        private val rawParagraphBreak = Pattern.compile("$newline(?:[ \\t\\u3000]*$newline)+")
    }
}

private const val StreamCursorId = "stream_cursor"

@Composable
fun StreamingProseBlock(
    rawText: String,
    style: ProseStyle,
    taskId: String,
    replaceVersion: Int,
    modifier: Modifier = Modifier,
    revealLength: Int = rawText.length,
    isResuming: Boolean = false,
) {
    val palette = LocalTheaterPalette.current
    val dialogueAccent = style.dialogueAccent
    val hasBg = style.hasBg
    val styleSig = remember(style, palette) { style to palette }
    val incState = remember(taskId, replaceVersion, styleSig) { IncrementalStreamParaState() }
    val cleanTail = incState.activeTail(rawText, revealLength.coerceIn(0, rawText.length), style, palette)
    val completedBlocks = incState.completedBlocks
    val tailBlocks = remember(cleanTail, styleSig) {
        val parsed = expandVisualParagraphs(parseTheaterParagraphs(cleanTail), style, allowUnclosedLast = true)
        parsed.mapIndexed { idx, seg ->
            val styled = buildStyledParagraph(seg.para, palette, dialogueAccent, hasBg, cjkLatinSpacing = style.cjkLatinSpacing)
            val withCursor = if (idx == parsed.lastIndex) {
                AnnotatedString.Builder(styled).apply { appendInlineContent(StreamCursorId, "▌") }.toAnnotatedString()
            } else {
                styled
            }
            RenderedProseBlock(seg.para, withCursor, seg.isDialogueRail)
        }
    }

    val baseStyle = style.textStyle(streaming = true)
    // 逐帧按已落字段落重算（completedBlocks 非快照态，不能 remember）；起手即 `>` 时直接走旁白，不闪框
    val quoteNarration = isQuoteNarrationDominant(completedBlocks.map { it.para } + tailBlocks.map { it.para })
    val motionEnabled = rememberProseMotionEnabled()
    // 首帧已在场的段落（中途滑回、续写恢复）不补播入场；尚未成形的活跃尾段除外
    val seenCount = remember(taskId, replaceVersion) {
        val count = completedBlocks.size + tailBlocks.size
        if (tailBlocks.isEmpty() || tailBlocks.last().para.kind == ProseParagraphKind.THOUGHT) count else count - 1
    }
    // 按段落索引记住已消费的入场资格：即便快速流式跨过 40% 旁白占比阈值，已出场旧段绝不重播
    val revealedIndices = remember(taskId, replaceVersion) { HashSet<Int>() }

    // 呼吸光标：alpha 只在 graphicsLayer 绘制阶段读取，不触发文本重排
    val pulse = rememberInfiniteTransition(label = "streamCursor")
    val cursorAlpha = pulse.animateFloat(
        initialValue = 0.28f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(if (isResuming) 900 else 620), RepeatMode.Reverse),
        label = "streamCursorAlpha",
    )
    val cursorColor = if (isResuming) palette.dialogue.copy(alpha = 0.75f) else palette.accent
    val cursorInline = remember(cursorColor) {
        mapOf(
            StreamCursorId to InlineTextContent(
                Placeholder(width = 0.5.em, height = 1.05.em, placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter)
            ) {
                Box(
                    modifier = Modifier
                        .padding(start = 2.dp)
                        .fillMaxSize()
                        .graphicsLayer { alpha = cursorAlpha.value }
                        .clip(RoundedCornerShape(2.dp))
                        .background(cursorColor)
                )
            }
        )
    }

    Column(modifier = modifier) {
        // 冻结段与活跃尾段共用一条索引序列：尾段冻结时槽位身份不变，笔尖淡出与入场动效都不会被重建打断
        val frozen = completedBlocks.size
        val total = frozen + tailBlocks.size
        var prev: RenderedProseBlock? = null
        for (index in 0 until total) {
            val block = if (index < frozen) completedBlocks[index] else tailBlocks[index - frozen]
            val para = block.para
            val styled = block.styled
            val before = prev
            val activeTail = index >= frozen && index == total - 1
            key(index) {
                if (before != null) {
                    val isDiaGap = block.isDialogueRail || before.isDialogueRail || para.isDialogue || before.para.isDialogue
                    Spacer(Modifier.height((if (isDiaGap) style.dialogueGap else style.narrationGap).dp))
                }
                val useNarrationBar = !block.isDialogueRail &&
                    shouldUseNarrationBar(para, quoteNarration, style.bubbleNarrationBar, activeTail)
                val isActionAnimatedKind = useNarrationBar || para.kind == ProseParagraphKind.THOUGHT
                val canEnter = remember(index, isActionAnimatedKind) {
                    val fresh = motionEnabled && index >= seenCount && revealedIndices.add(index)
                    fresh && isActionAnimatedKind
                }
                val chrome = ParagraphChrome(
                    indent = style.firstLineIndent,
                    isBookMode = style.isBookMode,
                    quoteNarration = quoteNarration,
                    bubbleNarrationBar = style.bubbleNarrationBar,
                    editorialDialogueRail = style.editorialDialogueRail,
                    activeStreamingTail = activeTail,
                    motionEnabled = motionEnabled,
                    streamingTip = if (motionEnabled) activeTail && useNarrationBar else null,
                    entrance = canEnter,
                )
                ProseParagraphContent(
                    para, styled, baseStyle, chrome,
                    inlineContent = if (activeTail) cursorInline else emptyMap(),
                    isDialogueRail = block.isDialogueRail,
                )
            }
            prev = block
        }
        if (tailBlocks.isEmpty()) {
            // 新段落尚未落字：先占住下一行，首字出现时原位替换不跳动
            if (prev != null) Spacer(Modifier.height(style.narrationGap.dp))
            Text(
                text = AnnotatedString.Builder().apply { appendInlineContent(StreamCursorId, "▌") }.toAnnotatedString(),
                inlineContent = cursorInline,
                style = baseStyle,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
