package com.ye.zhijiantheater

import com.ye.zhijiantheater.ui.components.beautifyCjkQuotes
import com.ye.zhijiantheater.ui.components.parseTheaterParagraphs
import com.ye.zhijiantheater.ui.theme.BubbleStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProseRendererTest {

    @Test
    fun beautifyCjkQuotes_convertsChinesePairsOnly_andPreservesAsciiAndCode() {
        val input = """她看着屏幕说："先别急"，然后敲了 "hello" 和 `"保持原样"` 还有 "晚点再聊"。"""
        val out = beautifyCjkQuotes(input)
        assertEquals(
            """她看着屏幕说：“先别急”，然后敲了 "hello" 和 `"保持原样"` 还有 “晚点再聊”。""",
            out,
        )
    }

    @Test
    fun beautifyCjkQuotes_resetsAcrossNewlinesAndUnclosedQuotes() {
        val input = "第一行\"未闭合\n第二行\"已经闭合\""
        val out = beautifyCjkQuotes(input)
        assertEquals("第一行\"未闭合\n第二行“已经闭合”", out)
    }

    @Test
    fun parseTheaterParagraphs_stripsBlockquoteBarsAndSingleStars() {
        val raw = """
            > 窗外的晚霞落下来，茶杯边缘浮着一点水汽。

            *她抬眼看了看表，没急着起身。*

            "走吧，顺路捎你一段。"
        """.trimIndent()

        val paras = parseTheaterParagraphs(raw)
        assertEquals(3, paras.size)

        assertTrue(paras[0].isNarration)
        assertFalse(paras[0].text.startsWith(">"))
        assertEquals("窗外的晚霞落下来，茶杯边缘浮着一点水汽。", paras[0].text)

        assertTrue(paras[1].isNarration)
        assertEquals("她抬眼看了看表，没急着起身。", paras[1].text)

        assertTrue(paras[2].isDialogue)
        assertEquals("“走吧，顺路捎你一段。”", paras[2].text)
    }

    @Test
    fun bubbleStyle_fromIdFallsBackToCrystal() {
        assertEquals(BubbleStyle.CRYSTAL, BubbleStyle.fromId("crystal"))
        assertEquals(BubbleStyle.FROSTED, BubbleStyle.fromId("frosted"))
        assertEquals(BubbleStyle.SOLID, BubbleStyle.fromId("SOLID"))
        assertEquals(BubbleStyle.CRYSTAL, BubbleStyle.fromId("unknown"))
        assertEquals(BubbleStyle.CRYSTAL, BubbleStyle.fromId(null))
    }
}
