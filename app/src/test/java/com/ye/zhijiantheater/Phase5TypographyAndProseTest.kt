package com.ye.zhijiantheater

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import com.ye.zhijiantheater.data.model.LocalTypographyStyle
import com.ye.zhijiantheater.data.model.TheaterPrefs
import com.ye.zhijiantheater.ui.LocalTypography
import com.ye.zhijiantheater.ui.components.*
import com.ye.zhijiantheater.ui.components.ProseParagraphKind.*
import com.ye.zhijiantheater.ui.screens.reader.safeRevealEnd
import com.ye.zhijiantheater.ui.theme.BubbleStyle
import com.ye.zhijiantheater.ui.theme.buildTheaterPalette
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class Phase5TypographyAndProseTest {
    private val palette = buildTheaterPalette(BubbleStyle.CRYSTAL, false, false)
    private fun parse(source: String) = parseTheaterParagraphs(source).single()

    @Test fun semanticBlocksRespectWholeParagraphBoundaries() {
        for (rule in listOf("---", "———", "* * *", "···", "•　• •", "~~~~")) {
            assertEquals(ProseParagraph("", true, false, DIVIDER), parse(rule))
        }
        for (plain in listOf("-", "--", "题---", "（未闭合", "((未闭合)", "(甲)(乙)", "（甲）乙", "> 部分\n普通行")) {
            assertEquals(PROSE, parse(plain).kind)
        }
        assertTrue(parseTheaterParagraphs("> \n>\n\n").isEmpty())
        assertEquals(ProseParagraph("“记住”\n---", true, false, QUOTE_CARD), parse("> “记住”\n> ---"))
        for ((raw, visible) in listOf("*心声*" to "心声", "（动作）" to "（动作）", "(回头)" to "(回头)")) {
            val thought = parse(raw)
            assertEquals(ProseParagraph(visible, true, false, THOUGHT), thought)
            assertEquals(palette.thought, buildStyledParagraph(thought, palette, true, false).spanStyles.first().item.color)
        }
        assertTrue(parse("“她说“走吧”。”").isDialogue)
        assertFalse(parse("“甲”“乙”").isDialogue)
        assertEquals(ProseParagraph("“她说「走吧」。”", false, true), parse("“她说「走吧」。”"))
    }

    @Test fun spacingUsesVisibleUtf16RangesAndLeavesCodeAndSearchIntact() {
        val para = parse("中**A**文2字😀𠀀B `中C文`")
        val plain = "中A文2字😀𠀀B 中C文"
        for (enabled in listOf(true, false)) {
            val styled = buildStyledParagraph(para, palette, true, false, "文2", enabled)
            assertEquals(plain, styled.text)
            val spacing = styled.spanStyles.filter { it.item.letterSpacing != TextUnit.Unspecified }
            assertEquals(if (enabled) listOf(0 to 1, 1 to 2, 2 to 3, 3 to 4, 7 to 9) else emptyList(),
                spacing.map { it.start to it.end })
            assertTrue(spacing.all { it.item.letterSpacing == 0.14.em })
            val hit = styled.spanStyles.single { it.item.background == palette.searchHighlightBg }
            assertEquals(2 to 4, hit.start to hit.end)
        }
        val touching = buildStyledParagraph(parse("甲`A中`B"), palette, true, false)
        assertTrue(touching.spanStyles.none { it.item.letterSpacing != TextUnit.Unspecified })
    }

    @Test fun dialogueParenthesesLeaveFollowingNarrationAlone() {
        val styled = buildStyledParagraph(parse("“等等（”她回头。"), palette, true, false)
        val afterQuote = styled.text.indexOf('她')
        assertEquals(palette.narration, styled.spanStyles.single { afterQuote in it.start until it.end }.item.color)
    }

    @Test fun everyRevealBoundaryMatchesStaticParagraphsAndSpans() {
        val source = ("在A座2层😀\r\n　\r\n---\n\n> 留言\n> 明天见\r\r" +
            "*心声*\n\n（动作）\n\n“听「风」。”\n\n`中A`尾声\n\n").repeat(4)
        for (spacing in listOf(true, false)) {
            val style = ProseStyle(16f, FontFamily.Serif, true, false, 1.78f, 11f, true, cjkLatinSpacing = spacing)
            val cache = IncrementalStreamParaState()
            for (offset in 0..source.length) {
                val end = safeRevealEnd(source, offset)
                val tail = cache.activeTail(source, end, style, palette)
                fun styled(s: String) = parseTheaterParagraphs(s).map {
                    it to buildStyledParagraph(it, palette, true, false, cjkLatinSpacing = spacing)
                }
                assertEquals("offset $end", styled(source.take(end)), cache.completedBlocks.map { it.para to it.styled } + styled(tail))
            }
        }
    }

    @Test fun quoteNarrationDominanceSwitchesAtFortyPercentIgnoringDividers() {
        fun mix(quotes: Int, others: Int, dividers: Int = 0) =
            List(dividers) { ProseParagraph("", true, false, DIVIDER) } +
                List(quotes) { ProseParagraph("旁白", true, false, QUOTE_CARD) } +
                List(others) { ProseParagraph("“对白”", false, true) }
        assertFalse(isQuoteNarrationDominant(emptyList()))
        assertFalse(isQuoteNarrationDominant(mix(0, 0, dividers = 3)))
        assertFalse(isQuoteNarrationDominant(mix(1, 4)))
        assertFalse(isQuoteNarrationDominant(mix(1, 2)))
        assertTrue(isQuoteNarrationDominant(mix(2, 3)))
        assertTrue(isQuoteNarrationDominant(mix(1, 1)))
        assertTrue(isQuoteNarrationDominant(mix(1, 0)))
        assertTrue(isQuoteNarrationDominant(mix(2, 3, dividers = 5)))
        assertFalse(isQuoteNarrationDominant(mix(1, 2, dividers = 2)))
        assertTrue(isQuoteNarrationDominant(parseTheaterParagraphs("> 她抬眼。\n\n“嗯？”")))
    }

    @Test fun inlineActionBracketsRecedeWhileStandaloneThoughtStaysWhole() {
        val dim = palette.thought.copy(alpha = 0.45f)
        fun inks(source: String) = buildStyledParagraph(parse(source), palette, true, false).let { styled ->
            styled.text.indices.map { i -> styled.spanStyles.first { i >= it.start && i < it.end }.item.color }
        }
        for ((open, close) in listOf('(' to ')', '（' to '）')) {
            assertEquals(listOf(palette.narration, dim, palette.thought, palette.thought, dim, palette.dialogue),
                inks("她${open}轻叹${close}“走吧。”").take(6))
            assertEquals(setOf(palette.thought), inks("${open}回头${close}").toSet())
        }
        assertEquals(setOf(palette.dialogue), inks("“等（一下）”").toSet())
        assertEquals(setOf(palette.narration), inks("1) 推门").toSet())

        val source = "她(轻叹)“走吧。”\n\n（回头）\n\n> 她（笑）了\r\n\r\n".repeat(2)
        val style = ProseStyle(16f, FontFamily.Serif, true, false, 1.78f, 11f, false)
        val cache = IncrementalStreamParaState()
        fun styled(s: String) = parseTheaterParagraphs(s).map { it to buildStyledParagraph(it, palette, true, false) }
        for (offset in 0..source.length) {
            val end = safeRevealEnd(source, offset)
            val tail = cache.activeTail(source, end, style, palette)
            assertEquals("offset $end", styled(source.take(end)), cache.completedBlocks.map { it.para to it.styled } + styled(tail))
        }
    }

    @Test fun proseMotionLogicHandlesViewportFocusStreamBoostAndSweepBounds() {
        assertEquals(0f, ProseMotionLogic.viewportFocusFactor(100f, 200f, 0f), 0f)
        assertEquals(0f, ProseMotionLogic.viewportFocusFactor(200f, 100f, 1000f), 0f)
        assertEquals(0f, ProseMotionLogic.viewportFocusFactor(-200f, -10f, 1000f), 0f)
        assertEquals(0f, ProseMotionLogic.viewportFocusFactor(1010f, 1200f, 1000f), 0f)
        assertEquals(1f, ProseMotionLogic.viewportFocusFactor(350f, 520f, 1000f), 0.001f)
        val edge = ProseMotionLogic.viewportFocusFactor(50f, 140f, 1000f)
        assertTrue("Expected smooth edge falloff, got $edge", edge in 0.2f..0.8f)

        assertEquals(0.45f, ProseMotionLogic.quoteBarAlpha(false, false, 1f, 1f), 0.001f)
        assertEquals(0.36f, ProseMotionLogic.quoteBarAlpha(true, false, 1f, 1f), 0.001f)
        assertEquals(0.38f, ProseMotionLogic.quoteBarAlpha(false, true, 0f, 0f), 0.001f)
        assertEquals(0.78f, ProseMotionLogic.quoteBarAlpha(false, true, 1f, 0f), 0.001f)
        assertEquals(0.92f, ProseMotionLogic.quoteBarAlpha(false, true, 0f, 1f), 0.001f)
        assertEquals(0.26f, ProseMotionLogic.quoteWashAlpha(false, 1f, 1f), 0.001f)
        assertEquals(0.34f, ProseMotionLogic.quoteWashAlpha(true, 0f, 1f), 0.001f)
        assertEquals(0f, ProseMotionLogic.quoteSideGlowAlpha(false, 1f, 1f), 0.001f)
        assertTrue(ProseMotionLogic.quoteSideGlowAlpha(true, 1f, 1f) in 0.30f..0.36f)

        assertEquals(0f, ProseMotionLogic.sweepLightBand(0f).alpha, 0.001f)
        assertEquals(0f, ProseMotionLogic.sweepLightBand(1f).alpha, 0.001f)
        val mid = ProseMotionLogic.sweepLightBand(0.5f)
        assertEquals(0.18f, mid.alpha, 0.001f)
        assertTrue(mid.end > mid.start)
    }

    @Test fun localStyleMigratesAndClampsNumericFields() {
        val original = Json.decodeFromString<LocalTypographyStyle>("""{"lineHeightMultiplier":1.8,"paragraphSpacingDp":9}""")
        assertEquals(LocalTypographyStyle(1.8f, 9f), original)
        for (invalid in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            assertEquals(original, LocalTypography.clamp(original.copy(fontSizeOverrideSp = invalid, horizontalPaddingDp = invalid)))
        }
        for ((input, size, padding) in listOf(Triple(-1f, 13f, 10f), Triple(99f, 22f, 28f))) {
            val result = LocalTypography.clamp(original.copy(fontSizeOverrideSp = input, horizontalPaddingDp = input))
            assertEquals(size, result.fontSizeOverrideSp)
            assertEquals(padding, result.horizontalPaddingDp, 0f)
        }
        assertEquals(listOf(14.5f, 16f, 18f, 16f), listOf("sm", null, "lg", "?").map { resolveEffectiveFontSizeSp(it, original) })
    }

    @Test fun presetsMatchTheirLocalAndSharedSettings() {
        val presets = TypographyStylePreset.entries
        assertEquals(listOf("theater", "book", "night", "compact"), presets.map { it.id })
        assertEquals(listOf(16f, 16.5f, 17.5f, 14.5f), presets.map { resolveEffectiveFontSizeSp("sm", it.localStyle) })
        assertEquals(listOf("bubble/sans", "book/serif", "book/sans", "bubble/sans"),
            presets.map { "${it.layoutMode.id}/${it.fontFamily.id}" })
        assertEquals(listOf(1.78f, 1.88f, 1.96f, 1.64f), presets.map { it.localStyle.lineHeightMultiplier })
        assertEquals(listOf(11f, 12f, 14f, 8f), presets.map { it.localStyle.paragraphSpacingDp })
        assertEquals(listOf(14f, 20f, 18f, 12f), presets.map { it.localStyle.horizontalPaddingDp })
        assertEquals(listOf(false, true, true, false), presets.map { it.localStyle.firstLineIndent })
        assertTrue(presets.all { it.localStyle.cjkLatinSpacing })
        for (preset in presets) {
            val prefs = TheaterPrefs(layoutMode = preset.layoutMode.id, fontFamily = preset.fontFamily.id)
            val local = preset.localStyle
            assertEquals(local, LocalTypography.clamp(local))
            assertEquals(preset.id, local.presetId)
            assertTrue(preset.matches(prefs, local))
            assertFalse(preset.matches(prefs, local.copy(firstLineIndent = !local.firstLineIndent)))
            assertFalse(preset.matches(prefs.copy(fontFamily = if (prefs.fontFamily == "sans") "serif" else "sans"), local))
        }
    }

    @Test fun bubbleNarrationBarEnablesLeftMotionOnlyOnNonDialogueProseAndGuardsStreamingDialogue() {
        val narration = parse("她收回视线，胳膊肘随意撑在温热的桌沿上。")
        val dialogue = parse("“还好下来得早，面档这会儿还没几个人排队。”")
        val thought = parse("*手指轻轻叩了两下桌面*")
        val divider = parse("---")
        val quoteCard = parse("> 一张泛黄的借书单。")

        assertTrue(shouldUseNarrationBar(narration, quoteNarration = false, bubbleNarrationBar = true))
        assertFalse(shouldUseNarrationBar(dialogue, quoteNarration = false, bubbleNarrationBar = true))
        assertFalse(shouldUseNarrationBar(thought, quoteNarration = false, bubbleNarrationBar = true))
        assertFalse(shouldUseNarrationBar(divider, quoteNarration = false, bubbleNarrationBar = true))
        assertFalse(shouldUseNarrationBar(quoteCard, quoteNarration = false, bubbleNarrationBar = true))

        // Book mode & player bubble stay unaffected
        assertFalse(shouldUseNarrationBar(narration, quoteNarration = false, bubbleNarrationBar = false))

        // Existing `>`-dominant novels keep exact author distinction
        assertTrue(shouldUseNarrationBar(quoteCard, quoteNarration = true, bubbleNarrationBar = true))
        assertFalse(shouldUseNarrationBar(narration, quoteNarration = true, bubbleNarrationBar = true))

        // Streaming tail with unclosed leading dialogue quote must not flash a narration bar
        val unclosedDq = parse("“还好下来得早")
        val unclosedCb = parse("「等一下")
        val closedMixed = parse("“进来吧。”林清递来方巾。")
        assertTrue(isUnclosedLeadingDialogue(unclosedDq.text))
        assertTrue(isUnclosedLeadingDialogue(unclosedCb.text))
        assertFalse(isUnclosedLeadingDialogue(closedMixed.text))
        assertFalse(shouldUseNarrationBar(unclosedDq, quoteNarration = false, bubbleNarrationBar = true, activeStreamingTail = true))
        assertFalse(shouldUseNarrationBar(unclosedCb, quoteNarration = false, bubbleNarrationBar = true, activeStreamingTail = true))
        assertTrue(shouldUseNarrationBar(closedMixed, quoteNarration = false, bubbleNarrationBar = true, activeStreamingTail = true))
    }
}
