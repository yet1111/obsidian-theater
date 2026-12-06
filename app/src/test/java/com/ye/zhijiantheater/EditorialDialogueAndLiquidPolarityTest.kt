package com.ye.zhijiantheater

import androidx.compose.ui.graphics.luminance
import com.ye.zhijiantheater.data.model.BubbleStyle
import com.ye.zhijiantheater.ui.components.ProseDialogueSplitLogic
import com.ye.zhijiantheater.ui.components.ProseMotionLogic
import com.ye.zhijiantheater.ui.components.ProseParagraphKind
import com.ye.zhijiantheater.ui.components.parseTheaterParagraphs
import com.ye.zhijiantheater.ui.components.shouldRenderQuoteNarrationBar
import com.ye.zhijiantheater.ui.screens.reader.ReaderLiquidPolarityLogic
import com.ye.zhijiantheater.ui.theme.TheaterAtmosphere
import com.ye.zhijiantheater.ui.theme.buildTheaterPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorialDialogueAndLiquidPolarityTest {
    @Test
    fun splitsMixedNarrationAndDialogueWhilePreservingOriginalPunctuation() {
        val raw = "我隔着厚实的榆木门板，照着驿里的规矩问了一声：“报个来处，别报姓名。”"
        val para = parseTheaterParagraphs(raw).single()
        val segments = ProseDialogueSplitLogic.expandForEditorialRail(para)
        assertEquals(2, segments.size)
        assertFalse(segments[0].isDialogueRail)
        assertEquals("我隔着厚实的榆木门板，照着驿里的规矩问了一声：", segments[0].para.text)
        assertTrue(segments[1].isDialogueRail)
        assertTrue(segments[1].para.isDialogue)
        assertEquals("“报个来处，别报姓名。”", segments[1].para.text)
    }

    @Test
    fun splitsInterleavedDialogueNarrationDialogueInOrder() {
        val raw = "“伞桶在左手边。”她压低声音说道，“楼上画册我收进木箱了。”"
        val para = parseTheaterParagraphs(raw).single()
        val segments = ProseDialogueSplitLogic.expandForEditorialRail(para)
        assertEquals(3, segments.size)
        assertEquals(listOf(true, false, true), segments.map { it.isDialogueRail })
        assertEquals("“伞桶在左手边。”", segments[0].para.text)
        assertEquals("她压低声音说道，", segments[1].para.text)
        assertEquals("“楼上画册我收进木箱了。”", segments[2].para.text)
    }

    @Test
    fun keepsShortInlineTermQuotesInsideNarrationWithoutFalseSplitting() {
        val raw = "他从袖口里摸出一块“通行牌”放在桌上，没多看我一眼。"
        val para = parseTheaterParagraphs(raw).single()
        val segments = ProseDialogueSplitLogic.expandForEditorialRail(para)
        assertEquals(1, segments.size)
        assertFalse(segments[0].isDialogueRail)
        assertEquals(raw, segments[0].para.text)
    }

    @Test
    fun streamingUnclosedDialogueSplitsImmediatelyWithoutJumpOnClosingQuote() {
        val partial = "她轻声道：“别回头"
        val para = parseTheaterParagraphs(partial).single()
        val whileStreaming = ProseDialogueSplitLogic.expandForEditorialRail(para, allowUnclosedTrailing = true)
        assertEquals(2, whileStreaming.size)
        assertEquals(listOf(false, true), whileStreaming.map { it.isDialogueRail })
        assertEquals("“别回头", whileStreaming[1].para.text)

        val closed = parseTheaterParagraphs("她轻声道：“别回头。”").single()
        val afterClose = ProseDialogueSplitLogic.expandForEditorialRail(closed, allowUnclosedTrailing = true)
        assertEquals(2, afterClose.size)
        assertEquals(listOf(false, true), afterClose.map { it.isDialogueRail })
        assertEquals(whileStreaming[0].para.text, afterClose[0].para.text)
    }

    @Test
    fun preservesNonProseParagraphKindsUntouched() {
        val thought = parseTheaterParagraphs("（她在火盆旁停顿了半息）").single()
        assertEquals(ProseParagraphKind.THOUGHT, thought.kind)
        val segments = ProseDialogueSplitLogic.expandForEditorialRail(thought)
        assertEquals(1, segments.size)
        assertFalse(segments[0].isDialogueRail)
    }

    @Test
    fun liquidPolarityAdaptsDarkBackdropsAndKeepsLightOrSolidIntact() {
        for (style in listOf(BubbleStyle.CRYSTAL, BubbleStyle.FROSTED)) {
            assertEquals(
                TheaterAtmosphere.PURE_DARK,
                ReaderLiquidPolarityLogic.resolveStageAtmosphere(TheaterAtmosphere.PURE_LIGHT, true, style, 0.24f),
            )
            assertEquals(
                TheaterAtmosphere.PURE_DARK,
                ReaderLiquidPolarityLogic.resolveStageAtmosphere(TheaterAtmosphere.WARM_PAPER, true, style, 0.0f),
            )
            assertEquals(
                TheaterAtmosphere.PURE_LIGHT,
                ReaderLiquidPolarityLogic.resolveStageAtmosphere(TheaterAtmosphere.PURE_LIGHT, true, style, 0.72f),
            )
            assertEquals(
                TheaterAtmosphere.WARM_PAPER,
                ReaderLiquidPolarityLogic.resolveStageAtmosphere(TheaterAtmosphere.WARM_PAPER, false, style, 0.1f),
            )
        }
        assertEquals(
            TheaterAtmosphere.PURE_LIGHT,
            ReaderLiquidPolarityLogic.resolveStageAtmosphere(TheaterAtmosphere.PURE_LIGHT, true, BubbleStyle.SOLID, 0.12f),
        )
        assertEquals(
            TheaterAtmosphere.PURE_DARK,
            ReaderLiquidPolarityLogic.resolveStageAtmosphere(TheaterAtmosphere.PURE_DARK, true, BubbleStyle.CRYSTAL, 0.88f),
        )
    }

    @Test
    fun quoteNarrationBarStaysEnabledAndFocusBeadTracksViewport() {
        assertTrue(shouldRenderQuoteNarrationBar(quoteNarration = true, editorialDialogueRail = true))
        assertTrue(shouldRenderQuoteNarrationBar(quoteNarration = true, editorialDialogueRail = false))
        assertFalse(shouldRenderQuoteNarrationBar(quoteNarration = false, editorialDialogueRail = true))
        assertEquals(0.45f, ProseMotionLogic.focusBeadPosition(0f, 100f, 0f), 0.001f)
        assertEquals(0.16f, ProseMotionLogic.focusBeadPosition(600f, 900f, 1000f), 0.001f)
        assertEquals(0.84f, ProseMotionLogic.focusBeadPosition(-200f, 200f, 1000f), 0.001f)
        val mid = ProseMotionLogic.focusBeadPosition(260f, 660f, 1000f)
        assertTrue("Expected bead near center, got $mid", mid in 0.45f..0.55f)
    }

    @Test
    fun dialogueAndNarrationKeepClearVisualHierarchyAcrossAllThemes() {
        for (atmosphere in TheaterAtmosphere.entries) {
            val palette = buildTheaterPalette(BubbleStyle.CRYSTAL, hasBg = true, nightDim = false, atmosphere = atmosphere)
            if (palette.isDark) {
                val warmth = palette.dialogue.red - palette.dialogue.blue
                val narrationWarmth = palette.narration.red - palette.narration.blue
                assertTrue("$atmosphere dark amber warmth=$warmth vs narration=$narrationWarmth", warmth - narrationWarmth >= 0.30f)
            } else {
                val dialogueLum = palette.dialogue.luminance()
                val narrationLum = palette.narration.luminance()
                assertTrue("$atmosphere light dialogue=$dialogueLum narration=$narrationLum", narrationLum - dialogueLum >= 0.01f)
            }
        }
    }
}
