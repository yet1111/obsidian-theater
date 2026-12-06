package com.ye.zhijiantheater

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.ye.zhijiantheater.data.model.*
import com.ye.zhijiantheater.data.toWirePatch
import com.ye.zhijiantheater.data.network.ChatStreamEvent
import com.ye.zhijiantheater.ui.*
import com.ye.zhijiantheater.ui.components.IncrementalStreamParaState
import com.ye.zhijiantheater.ui.components.ProseStyle
import com.ye.zhijiantheater.ui.components.parseTheaterParagraphs
import com.ye.zhijiantheater.ui.screens.reader.*
import com.ye.zhijiantheater.ui.theme.BubbleStyle
import com.ye.zhijiantheater.ui.theme.buildTheaterPalette
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class Phase45UiArchitectureTest {
    private fun source(path: String) = File(System.getProperty("phase45.sourceRoot",
        "src/main/java/com/ye/zhijiantheater"), path).readText()

    @Test fun intentConsumptionIsGuardedAndClearsPayload() {
        val activity = source("MainActivity.kt")
        assertTrue(activity.contains("vm.initialize()"))
        assertTrue(activity.contains("IntentLaunchLogic.shouldConsume"))
        assertTrue(activity.contains("intent.data = null"))
        assertTrue(activity.contains("intent.removeExtra(GenerationMonitorService.EXTRA_PROJECT_ID)"))
        assertTrue(activity.contains("intent.removeExtra(GenerationMonitorService.EXTRA_SESSION_ID)"))
    }

    @Test fun imageLoaderNormalizesBothCacheKeysAndIgnoresCacheHeaders() {
        val app = source("ZhijianApp.kt")
        assertTrue(app.contains("GatewayImageCacheInterceptor"))
        assertTrue(app.contains(".respectCacheHeaders(false)"))
        val interceptor = source("GatewayImageCacheInterceptor.kt")
        assertTrue(interceptor.contains(".memoryCacheKey(key).diskCacheKey(key)"))
    }

    @Test
    fun replacementKeepsMessageSlotAndKeysUnique() {
        val receipt = SendReceipt("r", "p", "s", "local", "", SendReceiptStatus.NEEDS_VERIFICATION)
        val messages = listOf("a", "b", "b", "c", "@reader/bottom", "@reader/receipt/r", "@@reader/bottom").map { TheaterMessage(id = it) }
        val theater = TheaterResponse(canSend = false, hasMore = true, messages = messages)
        for (mode in listOf("swipe", "edit_last", "normal")) {
            val live = StreamingLiveState(active = true, mode = mode, targetMsgId = "b")
            val rows = buildTimelineItems(theater, messages, listOf(receipt, receipt), true, live.replaceTarget())
            assertEquals(rows.size, rows.distinctBy { it.key }.size)
            assertEquals(TimelineItem.DesktopReadonlyBanner, rows[0])
            assertEquals(TimelineItem.LoadOlder, rows[1])
            assertEquals(4, rows.indexOfFirst { it.key == "c" })
            assertEquals(1, rows.count { it is TimelineItem.OrphanReceipt })
            assertEquals(ReaderPosition(3, 19), ReaderScrollLogic.restorePosition(rows, "b", 19))
            assertEquals(ReaderPosition(rows.lastIndex, 0), ReaderScrollLogic.restorePosition(rows, "deleted", 999))
            assertEquals(if (mode == "normal") rows.lastIndex - 1 else 3, rows.indexOfFirst { it is TimelineItem.StreamingTurn })
            assertEquals(TimelineItem.BottomSpacer, rows.last())
        }
        val empty = buildTimelineItems(theater, emptyList(), emptyList(), false, "")
        assertEquals(TimelineItem.RecapWelcome, empty[2])
    }

    @Test
    fun readerFollowAndPrependLifecycle() {
        assertEquals(FollowMode.Attached, ReaderScrollLogic.initialMode)
        assertEquals(FollowMode.Detached, ReaderScrollLogic.onGesture(FollowMode.Attached, 0.51f))
        assertEquals(FollowMode.Attached, ReaderScrollLogic.onGesture(FollowMode.Attached, 0.5f))
        assertEquals(FollowMode.Detached, ReaderScrollLogic.afterPosition(atBottom = false))
        assertEquals(FollowMode.Attached, ReaderScrollLogic.afterPosition(atBottom = true))
        val anchor = PrependAnchor("old", "visible", 23)
        val initialRows = listOf("old", "visible").map { TimelineItem.Message(TheaterMessage(id = it)) }
        val waiting = ReaderScrollLogic.prepend(anchor, initialRows, loading = true)
        assertEquals(PrependResult(anchor), waiting)
        assertEquals(PrependResult(null), ReaderScrollLogic.prepend(waiting.pending, initialRows, loading = false))
        val prepended = listOf(TimelineItem.Message(TheaterMessage(id = "new"))) + initialRows
        assertEquals(PrependResult(null, ReaderPosition(2, 23)), ReaderScrollLogic.prepend(waiting.pending, prepended, loading = false))
    }

    @Test
    fun revealAndSnapshotBoundaries() {
        val text = "甲😀乙"
        assertEquals(1, safeRevealEnd(text, 2))
        assertEquals(3, safeRevealEnd(text, 3))
        assertEquals(4, safeRevealEnd(text, 100))
        val snapshot = ChatStreamEvent.Snapshot("t", "s", "", "", text, "", 2)
        val start = StreamingLiveState()
        val replaced = StreamCursorReducer.reduce(start, snapshot)
        assertEquals(1, replaced.replaceVersion)
        assertEquals(2, StreamCursorReducer.reduce(replaced, snapshot.copy(text = "同序号修订")).replaceVersion)
        val appended = StreamCursorReducer.reduce(replaced, ChatStreamEvent.Delta("！", 3))
        assertEquals(1, appended.replaceVersion)
        assertEquals(appended, StreamCursorReducer.reduce(appended, snapshot))
        assertEquals(2, StreamCursorReducer.reduce(appended, snapshot.copy(seq = 4)).replaceVersion)
    }

    @Test
    fun revealProgressSurvivesRowDisposalAndResetsForAnotherSessionOrTask() {
        val holder = StreamRevealHolder()
        val original = holder.forTask("s", "t")
        original.revealed = 42f
        assertSame(original, holder.forTask("s", "t"))
        assertEquals(42f, holder.forTask("s", "t").revealed, 0f)
        assertNotSame(original, holder.forTask("s", "new"))
        assertEquals(0f, holder.forTask("other", "new").revealed, 0f)
    }

    @Test
    fun frozenParagraphsMatchStaticParsingAtEveryRevealBoundary() {
        val source = "开头\r\n　\r\n“中间”\r \r最后😀\n\n尾段"
        val palette = buildTheaterPalette(BubbleStyle.CRYSTAL, false, false)
        val style = ProseStyle(16f, FontFamily.Serif, true, false, 1.78f, 11f, true)
        val cache = IncrementalStreamParaState()
        for (i in 0..source.length) {
            val end = safeRevealEnd(source, i)
            val tail = cache.activeTail(source, end, style, palette)
            val paragraphs = cache.completedBlocks.map { it.para } + parseTheaterParagraphs(tail)
            assertEquals("offset $end", parseTheaterParagraphs(source.take(end)), paragraphs)
        }
        // The terminal authoritative turn can arrive while the stream remains visible during save.
        val final = source.replace("中间", "终稿中段")
        val tail = cache.activeTail(final, final.length, style, palette)
        assertEquals(parseTheaterParagraphs(final), cache.completedBlocks.map { it.para } + parseTheaterParagraphs(tail))
    }

    @Test
    fun preferencesMatchWirePatch() {
        val changes = listOf(
            TheaterPrefChange.Layout(LayoutMode.Book),
            TheaterPrefChange.Bubbles(BubbleStyle.SOLID),
            TheaterPrefChange.Backdrop(true),
            TheaterPrefChange.Opacity(0.39f),
            TheaterPrefChange.Fit(BgFitMode.Cover),
            TheaterPrefChange.Focus(72),
            TheaterPrefChange.Size(FontSizePreset.Large),
            TheaterPrefChange.Family(FontFamilyPreset.Serif),
            TheaterPrefChange.Dialogue(false),
            TheaterPrefChange.Night(false),
            TheaterPrefChange.Ooc(true),
            TheaterPrefChange.SceneStyle("film"),
            TheaterPrefChange.SceneFraming("heroine"),
            TheaterPrefChange.SceneAspect("square"),
            TheaterPrefChange.BackdropImage("cover.png"),
            TheaterPrefChange.Typography(LayoutMode.Book, FontFamilyPreset.Serif),
        )
        val original = TheaterPrefs(sceneStyle = "preserved")
        for (change in changes) {
            val patch = change.toWirePatch()
            val expectedKeys = when (change) {
                is TheaterPrefChange.Typography -> setOf("layoutMode", "fontFamily")
                is TheaterPrefChange.BackdropImage -> setOf("bgEnabled", "mobileBgImage")
                else -> null
            }
            if (expectedKeys == null) assertEquals(1, patch.size) else assertEquals(expectedKeys, patch.keys)
            val json = JsonObject(Json.encodeToJsonElement(original).jsonObject + patch)
            assertNotEquals(original, change.applyTo(original))
            assertEquals(Json.decodeFromString(TheaterPrefs.serializer(), json.toString()), change.applyTo(original))
        }
        assertEquals(LayoutMode.Book, LayoutMode.fromId("BOOK"))
        assertEquals(LayoutMode.Bubble, LayoutMode.fromId("future"))
        assertEquals(BgFitMode.Cover, BgFitMode.fromId("Cover"))
        assertEquals(BgFitMode.Auto, BgFitMode.fromId(null))
        assertEquals(FontSizePreset.Large, FontSizePreset.fromId("LG"))
        assertEquals(FontSizePreset.Medium, FontSizePreset.fromId(""))
        assertEquals(FontFamilyPreset.Serif, FontFamilyPreset.fromId("SeRiF"))
        assertEquals(FontFamilyPreset.Sans, FontFamilyPreset.fromId("other"))
    }

    @Test
    fun bubbleTextContrast() {
        for (style in BubbleStyle.entries) for (bg in listOf(false, true)) for (night in listOf(false, true)) {
            val palette = buildTheaterPalette(style, bg, night)
            val surface = palette.heroBubbleFill.compositeOver(palette.bg)
            for (ink in listOf(palette.ink, palette.dialogue)) {
                val a = ink.compositeOver(surface).luminance()
                val b = surface.luminance()
                val ratio = (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)
                assertTrue("$style bg=$bg night=$night contrast=$ratio", ratio >= 4.5f)
            }
        }
    }

    @Test
    fun sourceRatchets() {
        // 全仓通用源码棘轮（580行、140行宽基线、零Color(0x、禁!!/斜体/吞错/反向依赖）统一收口于 PublicEditionSecurityRatchetTest。
        val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        val effects = main.walkTopDown().single { it.isFile && it.name == "ReaderSessionEffects.kt" }
        assertFalse(effects.readText().contains("headerItemCount"))
    }
}
