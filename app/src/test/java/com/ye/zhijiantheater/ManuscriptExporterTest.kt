package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.model.HighlightItem
import com.ye.zhijiantheater.data.model.ProjectMeta
import com.ye.zhijiantheater.data.model.StoryMoment
import com.ye.zhijiantheater.data.model.TheaterMessage
import com.ye.zhijiantheater.data.model.TheaterResponse
import com.ye.zhijiantheater.data.model.UnifiedSession
import com.ye.zhijiantheater.util.ManuscriptExporter
import com.ye.zhijiantheater.util.buildManuscriptContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ManuscriptExporterTest {
    private val theater = TheaterResponse(
        project = ProjectMeta(title = "夜航", storyDate = "初秋", stage = 2, stageLabel = "重逢", version = 7),
        heroineName = "林音",
        playerName = "许舟",
        activeSessionId = "chapter-1",
        sessions = listOf(UnifiedSession(id = "chapter-1", title = "雨停之后")),
        messages = listOf(
            TheaterMessage(id = "u1", role = "user", text = "我递给她一把伞。", tsMs = 1_000L),
            TheaterMessage(id = "a1", text = "她接过伞，轻轻道谢。\n\n雨声渐远。", tsMs = 2_000L),
            TheaterMessage(id = "ooc", text = "隐藏导演指令", isOoc = true, tsMs = 3_000L),
        ),
        highlights = listOf(HighlightItem(id = "hl1", sessionId = "chapter-1", msgId = "a1", text = "过时快照")),
    )

    @Test fun markdownContainsBookChapterAndStoryMetadata() {
        val content = buildManuscriptContent(theater, "md")
        assertTrue(content.startsWith("# 夜航\n\n## 雨停之后"))
        assertTrue(content.contains("故事日期：初秋"))
        assertTrue(content.contains("第 2 阶段 · 重逢"))
        assertTrue(content.contains("版本：v7"))
        assertTrue(content.contains("导出时间：1970-01-01 08:00:03 UTC+08:00"))
    }

    @Test fun oocNeverAppearsInBodyOrHighlightSummary() {
        val withOocBookmark = theater.copy(highlights = theater.highlights + HighlightItem(sessionId = "chapter-1", msgId = "ooc", text = "隐藏导演指令"))
        for (format in listOf("md", "txt")) {
            val content = buildManuscriptContent(withOocBookmark, format)
            assertFalse(content.contains("隐藏导演指令"))
        }
    }

    @Test fun markdownSeparatesPlayerAndHeroineAndMarksHighlights() {
        val content = buildManuscriptContent(theater, "md")
        assertTrue(content.contains("### 许舟 · 行动 / 发言"))
        assertTrue(content.contains("### 林音 · 叙事"))
        assertTrue(content.contains("**★ 高光书签**"))
        assertTrue(content.contains("## ★ 高光摘录"))
        assertTrue(content.contains("> 她接过伞，轻轻道谢。\n> \n> 雨声渐远。"))
        assertFalse(content.contains("过时快照"))
    }

    @Test fun plainTextHasCleanLabelsAndHighlightSummary() {
        val content = buildManuscriptContent(theater, "txt")
        assertTrue(content.startsWith("夜航\n雨停之后"))
        assertTrue(content.contains("【许舟 · 行动 / 发言】"))
        assertTrue(content.contains("★ 高光书签"))
        assertTrue(content.contains("★ 高光摘录"))
        assertFalse(content.contains("# "))
        assertFalse(content.contains("**"))
        assertFalse(content.contains("> 她"))
    }

    @Test fun highlightFromDifferentSessionIsExcluded() {
        val content = buildManuscriptContent(theater.copy(highlights = listOf(HighlightItem(sessionId = "elsewhere", msgId = "a1"))), "md")
        assertFalse(content.contains("★ 高光"))
    }

    @Test fun duplicateBookmarksCreateOneExcerpt() {
        val content = buildManuscriptContent(theater.copy(highlights = theater.highlights + theater.highlights), "txt")
        assertEquals(2, Regex("她接过伞").findAll(content).count())
        assertFalse(content.contains("2. 林音"))
    }

    @Test fun missingMetadataUsesReadableFallbacks() {
        val content = buildManuscriptContent(TheaterResponse(), "txt")
        assertTrue(content.startsWith("未命名故事\n本章手抄本"))
        assertTrue(content.contains("故事日期：未记录"))
        assertTrue(content.contains("导出时间：未记录"))
        assertTrue(content.contains("本章暂无故事正文"))
    }

    @Test fun momentOverridesStoryMetadataAndSuggestedTitleIsFallback() {
        val content = buildManuscriptContent(theater.copy(
            sessions = emptyList(),
            project = theater.project.copy(suggestedChapterTitle = "最后一班船"),
            moment = StoryMoment(storyDate = "深冬", stage = 4, stageLabel = "归途"),
        ), "md")
        assertTrue(content.contains("## 最后一班船"))
        assertTrue(content.contains("故事日期：深冬"))
        assertTrue(content.contains("第 4 阶段 · 归途"))
    }

    @Test fun formatNormalizesCaseAndSnapshotIsDeterministic() {
        assertEquals(buildManuscriptContent(theater, "md"), ManuscriptExporter.buildManuscriptContent(theater, " MD "))
        assertEquals(buildManuscriptContent(theater, "txt"), buildManuscriptContent(theater, "txt"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnsupportedFormat() {
        buildManuscriptContent(theater, "html")
    }

    @Test fun txtRemovesCommonMarkdownDecorationButPreservesParagraphs() {
        val content = buildManuscriptContent(theater.copy(messages = listOf(
            TheaterMessage(text = "> 她望向码头。\n\n**灯光**照着`归船`。"),
        )), "txt")
        assertTrue(content.contains("她望向码头。\n\n灯光照着归船。"))
    }

    @Test fun markdownEscapesHeadingCharactersWithoutChangingStory() {
        val content = buildManuscriptContent(theater.copy(project = theater.project.copy(title = "夜航 [终章]")), "md")
        assertTrue(content.startsWith("# 夜航 \\[终章\\]"))
        assertTrue(content.contains("她接过伞，轻轻道谢。"))
    }
}
