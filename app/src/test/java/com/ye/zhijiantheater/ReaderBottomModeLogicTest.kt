package com.ye.zhijiantheater

import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import com.ye.zhijiantheater.data.local.ConnectionConfig
import com.ye.zhijiantheater.ui.components.composer.ComposerBannerKind
import com.ye.zhijiantheater.ui.components.composer.ComposerDockLogic
import com.ye.zhijiantheater.ui.components.composer.ComposerTrailingMode
import com.ye.zhijiantheater.ui.screens.reader.FollowMode
import com.ye.zhijiantheater.ui.screens.reader.ReaderBackOutcome
import com.ye.zhijiantheater.ui.screens.reader.ReaderBottomMode
import com.ye.zhijiantheater.ui.screens.reader.ReaderBottomModeLogic
import com.ye.zhijiantheater.ui.screens.reader.ReaderBottomSlotState
import com.ye.zhijiantheater.ui.screens.reader.ReaderImeLiftLogic
import com.ye.zhijiantheater.ui.screens.reader.ReaderScrollLogic
import com.ye.zhijiantheater.ui.screens.reader.ReaderSettingsTab
import com.ye.zhijiantheater.ui.screens.reader.RewriteUndoSnapshot
import com.ye.zhijiantheater.ui.theme.BubbleStyle
import com.ye.zhijiantheater.ui.theme.TheaterAtmosphere
import com.ye.zhijiantheater.ui.theme.buildTheaterPalette
import com.ye.zhijiantheater.ui.theme.tones
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderBottomModeLogicTest {
    private val logic = ReaderBottomModeLogic
    private val undo = RewriteUndoSnapshot("msg", "v1", "上一稿", 6_000L)
    private val immersive = ReaderBottomSlotState(rewriteUndo = undo)
    private val settings = immersive.copy(mode = ReaderBottomMode.SETTINGS)
    private val compose = immersive.copy(mode = ReaderBottomMode.COMPOSE)
    private val slots = listOf(immersive, settings, compose) + ReaderSettingsTab.entries.map { settings.copy(settingsTab = it) }

    @Test
    fun eachAtmosphereKeepsDistinctSurfaceHierarchyAndItsOwnFaintBorder() {
        for (atmosphere in TheaterAtmosphere.entries) {
            val normal = buildTheaterPalette(BubbleStyle.CRYSTAL, false, false, atmosphere = atmosphere)
            val dim = buildTheaterPalette(BubbleStyle.CRYSTAL, false, true, atmosphere = atmosphere)
            for (palette in listOf(normal, dim)) {
                if (atmosphere.isDark) {
                    val levels = listOf(palette.bg, palette.bar, palette.card, palette.elev).map { it.luminance() }
                    assertTrue("$atmosphere $levels", levels.zipWithNext().all { (lower, higher) -> lower < higher })
                } else {
                    assertTrue("$atmosphere card brighter than bg", palette.card.luminance() > palette.bg.luminance())
                    assertTrue("$atmosphere bar brighter than bg", palette.bar.luminance() > palette.bg.luminance())
                }
            }
            assertEquals(normal.bg, dim.bg)
            assertEquals(lerp(normal.bar, normal.bg, 0.08f), dim.bar)
            assertEquals(lerp(normal.card, normal.bg, 0.08f), dim.card)
            assertEquals(lerp(normal.elev, normal.bg, 0.08f), dim.elev)
            assertEquals(atmosphere.tones.borderBase.copy(alpha = 0.11f), normal.barBorder)
            assertEquals(atmosphere.tones.borderBase.copy(alpha = 0.08f), dim.barBorder)
        }
    }

    @Test
    fun centerTapComposeAndCloseChooseOneModeAndPreserveUndo() {
        for (current in slots) {
            val expected = if (current.mode == ReaderBottomMode.IMMERSIVE) settings else immersive
            assertEquals(expected, logic.onCenterTap(current, isStreaming = false, hasModalOverlay = false))
            assertEquals(compose, logic.openCompose(current))
            assertEquals(immersive, logic.closeToImmersive(current))
            assertEquals(current.mode == ReaderBottomMode.SETTINGS, current.topBarVisible)
            assertEquals(current.mode == ReaderBottomMode.SETTINGS && current.settingsTab != null, current.subpanelVisible)
        }
    }

    @Test
    fun modalOverlayConsumesCenterTapWhileStreamingAllowsBarToggle() {
        for (current in slots) {
            val toggled = if (current.mode == ReaderBottomMode.IMMERSIVE) settings else immersive
            assertEquals(toggled, logic.onCenterTap(current, isStreaming = true, hasModalOverlay = false))
            assertEquals(current, logic.onCenterTap(current, isStreaming = false, hasModalOverlay = true))
            assertEquals(current, logic.onCenterTap(current, isStreaming = true, hasModalOverlay = true))
        }
    }

    @Test
    fun selectingATabOpensSwitchesOrCollapsesTheSubpanel() {
        for (current in slots) {
            for (tab in ReaderSettingsTab.entries) {
                val expected = if (current.settingsTab == tab) settings else settings.copy(settingsTab = tab)
                assertEquals(expected, logic.toggleSettingsTab(current, tab))
            }
        }
    }

    @Test
    fun backClosesTheSubpanelThenTheSettingsBarBeforeLeavingTheBook() {
        for (tab in ReaderSettingsTab.entries) {
            assertEquals(ReaderBackOutcome.UpdateSlot(settings), logic.onBackPressed(settings.copy(settingsTab = tab)))
        }
        assertEquals(ReaderBackOutcome.UpdateSlot(immersive), logic.onBackPressed(settings))
        assertEquals(ReaderBackOutcome.UpdateSlot(immersive), logic.onBackPressed(compose))
        assertEquals(ReaderBackOutcome.ExitToBookshelf, logic.onBackPressed(immersive))
    }

    @Test
    fun centralRectangleIncludesItsBoundaries() {
        fun hit(x: Float, y: Float) = logic.isInCenterTapZone(x, y, 200f, 100f, 24f)
        assertTrue(hit(40f, 25f))
        assertTrue(hit(160f, 75f))
        assertTrue(hit(100f, 50f))
        assertFalse(hit(39.9f, 50f))
        assertFalse(hit(160.1f, 50f))
        assertFalse(hit(100f, 24.9f))
        assertFalse(hit(100f, 75.1f))
    }

    @Test
    fun narrowScreensReserveBothSystemGestureEdgesAtDisplayDensity() {
        assertEquals(24f, logic.SIDE_GESTURE_EXCLUSION_DP, 0f)
        val edgePx = logic.SIDE_GESTURE_EXCLUSION_DP * 2f
        fun hit(x: Float, width: Float = 120f) = logic.isInCenterTapZone(x, 50f, width, 100f, edgePx)
        assertFalse(hit(47.9f))
        assertTrue(hit(48f))
        assertTrue(hit(72f))
        assertFalse(hit(72.1f))
        assertTrue(hit(48f, 96f))
        assertFalse(hit(47.5f, 95f))
    }

    @Test
    fun invalidCoordinatesDimensionsAndExclusionsCannotTriggerATap() {
        for (invalid in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, -1f)) {
            assertFalse(logic.isInCenterTapZone(invalid, 50f, 100f, 100f, 0f))
            assertFalse(logic.isInCenterTapZone(50f, invalid, 100f, 100f, 0f))
            assertFalse(logic.isInCenterTapZone(50f, 50f, invalid, 100f, 0f))
            assertFalse(logic.isInCenterTapZone(50f, 50f, 100f, invalid, 0f))
            assertFalse(logic.isInCenterTapZone(50f, 50f, 100f, 100f, invalid))
        }
        assertFalse(logic.isInCenterTapZone(0f, 50f, 0f, 100f, 0f))
        assertFalse(logic.isInCenterTapZone(50f, 0f, 100f, 0f, 0f))
    }

    @Test
    fun undoIsActiveUntilExactlyFiveSecondsAndCanBeClearedEarly() {
        val slot = ReaderBottomSlotState(ReaderBottomMode.SETTINGS, ReaderSettingsTab.TOC)
        val armed = logic.armRewriteUndo(slot, "msg", "v1", "上一稿", nowMs = 1_000L)
        assertEquals(slot.copy(rewriteUndo = undo), armed)
        assertEquals(undo, logic.activeRewriteUndo(armed, 1_000L))
        assertEquals(undo, logic.activeRewriteUndo(armed, 5_999L))
        assertEquals(armed, logic.expireOrClearRewriteUndo(armed, 5_999L))
        assertNull(logic.activeRewriteUndo(armed, 6_000L))
        assertEquals(slot, logic.expireOrClearRewriteUndo(armed, 6_000L))
        assertEquals(slot, logic.expireOrClearRewriteUndo(armed))
        assertNull(logic.activeRewriteUndo(slot, 1_000L))
    }

    @Test
    fun aNewRewriteReplacesTheSnapshotAndBookChangeStartsImmersive() {
        val rearmed = logic.armRewriteUndo(compose, "next", "v2", "另一稿", nowMs = 5_999L)
        val latest = RewriteUndoSnapshot("next", "v2", "另一稿", 10_999L)
        assertEquals(compose.copy(rewriteUndo = latest), logic.expireOrClearRewriteUndo(rearmed, 6_000L))
        assertEquals(latest, logic.activeRewriteUndo(rearmed, 10_998L))
        assertNull(logic.activeRewriteUndo(rearmed, 10_999L))
        assertEquals(ReaderBottomSlotState(ReaderBottomMode.IMMERSIVE, null, null), logic.resetForBookChange())
    }

    @Test
    fun returnRecapAndWaterlineHideWhenTypingOrComposing() {
        assertTrue(logic.shouldShowReturnRecap(true, isSearchActive = false, isImeVisible = false, ReaderBottomMode.IMMERSIVE))
        assertTrue(logic.shouldShowReturnRecap(true, isSearchActive = false, isImeVisible = false, ReaderBottomMode.SETTINGS))
        assertFalse(logic.shouldShowReturnRecap(true, isSearchActive = false, isImeVisible = false, ReaderBottomMode.COMPOSE))
        assertFalse(logic.shouldShowReturnRecap(true, isSearchActive = false, isImeVisible = true, ReaderBottomMode.IMMERSIVE))
        assertFalse(logic.shouldShowReturnRecap(true, isSearchActive = true, isImeVisible = false, ReaderBottomMode.IMMERSIVE))
        assertFalse(logic.shouldShowReturnRecap(false, isSearchActive = false, isImeVisible = false, ReaderBottomMode.IMMERSIVE))

        assertTrue(logic.shouldShowWaterlineBanner(true, isSearchActive = false, isImeVisible = false))
        assertFalse(logic.shouldShowWaterlineBanner(true, isSearchActive = false, isImeVisible = true))
        assertFalse(logic.shouldShowWaterlineBanner(true, isSearchActive = true, isImeVisible = false))
        assertFalse(logic.shouldShowWaterlineBanner(false, isSearchActive = false, isImeVisible = false))
    }

    @Test
    fun composerDockHidesIdleHeaderAndSelectsWeChatTrailingMode() {
        assertEquals(ComposerBannerKind.NONE, ComposerDockLogic.bannerKind(editing = false, activeDirectorNoteCount = 0))
        assertEquals(ComposerBannerKind.DIRECTOR_NOTES, ComposerDockLogic.bannerKind(editing = false, activeDirectorNoteCount = 2))
        assertEquals(ComposerBannerKind.EDITING, ComposerDockLogic.bannerKind(editing = true, activeDirectorNoteCount = 2))

        assertEquals(ComposerTrailingMode.TOOLS, ComposerDockLogic.trailingMode(isStreaming = false, text = ""))
        assertEquals(ComposerTrailingMode.TOOLS, ComposerDockLogic.trailingMode(isStreaming = false, text = "   "))
        assertEquals(ComposerTrailingMode.SEND, ComposerDockLogic.trailingMode(isStreaming = false, text = "你好"))
        assertEquals(ComposerTrailingMode.STOP, ComposerDockLogic.trailingMode(isStreaming = true, text = ""))
        assertEquals(ComposerTrailingMode.STOP, ComposerDockLogic.trailingMode(isStreaming = true, text = "你好"))
    }

    @Test
    fun topBarDefaultsToVisibleAndViewportShrinkComputesExactDelta() {
        assertTrue(ConnectionConfig().keepTopBarVisible)
        assertEquals(320f, ReaderScrollLogic.viewportShrinkDelta(2200, 1880, false, false, FollowMode.Attached, false), 0f)
        assertEquals(320f, ReaderScrollLogic.viewportShrinkDelta(2200, 1880, false, false, FollowMode.Detached, true), 0f)
        assertEquals(0f, ReaderScrollLogic.viewportShrinkDelta(2200, 1880, false, false, FollowMode.Detached, false), 0f)
        assertEquals(0f, ReaderScrollLogic.viewportShrinkDelta(1880, 2200, false, false, FollowMode.Attached, true), 0f)
        assertEquals(0f, ReaderScrollLogic.viewportShrinkDelta(0, 1880, false, false, FollowMode.Attached, true), 0f)
        assertEquals(0f, ReaderScrollLogic.viewportShrinkDelta(2200, 0, false, false, FollowMode.Attached, true), 0f)
        assertEquals(0f, ReaderScrollLogic.viewportShrinkDelta(2200, 1880, true, false, FollowMode.Attached, true), 0f)
        assertEquals(0f, ReaderScrollLogic.viewportShrinkDelta(2200, 1880, false, true, FollowMode.Attached, true), 0f)
    }

    @Test
    fun gpuImeLiftLocksLayoutDuringAnimationAndPreservesContentGeometry() {
        assertEquals(0, ReaderImeLiftLogic.netImeLiftPx(40, 66))
        assertEquals(894, ReaderImeLiftLogic.netImeLiftPx(960, 66))
        assertTrue(ReaderImeLiftLogic.isImeAnimating(420, 960))
        assertFalse(ReaderImeLiftLogic.isImeAnimating(960, 960))

        // 升起动画期间锁定 settled=0，停稳后一次切到 900；收起首帧恢复目标高度并同步反向回退
        assertEquals(0, ReaderImeLiftLogic.nextSettledImePx(0, 420, 900, animating = true))
        assertEquals(900, ReaderImeLiftLogic.nextSettledImePx(0, 900, 900, animating = false))
        assertEquals(0, ReaderImeLiftLogic.nextSettledImePx(900, 860, 0, animating = true))

        // 底栏 Placement 偏移全程紧贴键盘；正文在升起、停稳交接、收起滑落三态像素连续
        assertEquals(-420, ReaderImeLiftLogic.dockOffsetYPx(420))
        assertEquals(-600, ReaderImeLiftLogic.dockOffsetYPx(900, maxLiftPx = 600))
        assertEquals(-420f, ReaderImeLiftLogic.contentTranslationYPx(420, 0, 0f, 0f, 0f, false, false), 0f)
        assertEquals(0f, ReaderImeLiftLogic.contentTranslationYPx(420, 0, 500f, 0f, 0f, false, false), 0f)
        assertEquals(-350f, ReaderImeLiftLogic.contentTranslationYPx(850, 0, 500f, 0f, 0f, false, false), 0f)
        // 停稳瞬间 pendingCommitLiftPx 托住正文避免 1 帧闪回
        assertEquals(-900f, ReaderImeLiftLogic.contentTranslationYPx(900, 900, 0f, 900f, 0f, false, false), 0f)
        assertEquals(0f, ReaderImeLiftLogic.contentTranslationYPx(900, 900, 0f, 0f, 0f, false, false), 0f)
        // 收起首帧未回退前先行微移，回退后沿同一连续曲线丝滑归 0
        assertEquals(60f, ReaderImeLiftLogic.contentTranslationYPx(840, 900, 0f, 0f, 900f, false, false), 0f)
        assertEquals(-450f, ReaderImeLiftLogic.contentTranslationYPx(450, 0, 0f, 0f, 0f, false, false), 0.01f)
        assertEquals(0f, ReaderImeLiftLogic.contentTranslationYPx(0, 0, 0f, 0f, 0f, false, false), 0f)
        // 遮罩或手指拖动时立刻归 0 不抢滚
        assertEquals(0f, ReaderImeLiftLogic.contentTranslationYPx(420, 0, 0f, 900f, 900f, true, false), 0f)
        assertEquals(0f, ReaderImeLiftLogic.contentTranslationYPx(420, 0, 0f, 900f, 900f, false, true), 0f)
    }

    @Test
    fun repeatedKeyboardOpenCloseCyclesNeverDriftTextUpwardInHistoryOrToolbar() {
        val maxScrollClosed = 5000f
        val imeHeight = 1050
        val toolbarDelta = 154
        var scrollOffset = 2000f

        repeat(5) {
            // 1. 打开键盘与输入辅助栏
            val expandDelta = ReaderImeLiftLogic.dockHeightScrollDeltaPx(
                previousDockPx = 224,
                currentDockPx = 224 + toolbarDelta,
                gapBelowContentPx = 0f,
                overlayOpen = false,
                dragging = false,
                shouldFollowUpward = true,
            )
            scrollOffset = (scrollOffset + expandDelta).coerceIn(0f, maxScrollClosed + toolbarDelta)
            val commitLift = ReaderImeLiftLogic.contentLiftAmountPx(imeHeight, 0, effectiveGapPx = 0f)
            scrollOffset = (scrollOffset + commitLift).coerceIn(0f, maxScrollClosed + toolbarDelta + imeHeight)

            // 2. 收起键盘与输入辅助栏（中段历史阅读态 Detached，下方仍有大量正文未到底）
            val retract = ReaderImeLiftLogic.retractRequestPx(imeHeight, 0, FollowMode.Detached)
            scrollOffset = (scrollOffset - retract).coerceIn(0f, maxScrollClosed + toolbarDelta)
            val collapseDelta = ReaderImeLiftLogic.dockHeightScrollDeltaPx(
                previousDockPx = 224 + toolbarDelta,
                currentDockPx = 224,
                gapBelowContentPx = 0f,
                overlayOpen = false,
                dragging = false,
                shouldFollowUpward = false,
            )
            scrollOffset = (scrollOffset + collapseDelta).coerceIn(0f, maxScrollClosed)
        }

        assertEquals(2000f, scrollOffset, 0.01f)
    }

    @Test
    fun streamingFollowPausesDuringImeMotionAndMidAirReversalStaysContinuous() {
        assertTrue(ReaderImeLiftLogic.shouldPauseStreamingFollow(imeAnimating = true, pendingCommitLiftPx = 0f, pendingDockScrollPx = 0f))
        assertTrue(ReaderImeLiftLogic.shouldPauseStreamingFollow(imeAnimating = false, pendingCommitLiftPx = 900f, pendingDockScrollPx = 0f))
        assertTrue(ReaderImeLiftLogic.shouldPauseStreamingFollow(imeAnimating = false, pendingCommitLiftPx = 0f, pendingDockScrollPx = -120f))
        assertFalse(ReaderImeLiftLogic.shouldPauseStreamingFollow(imeAnimating = false, pendingCommitLiftPx = 0f, pendingDockScrollPx = 0f))

        // 升起至 520px 半途按返回折返至 480px，settled=0 期间不可突跳回 0
        val risingAt520 = ReaderImeLiftLogic.contentTranslationYPx(
            imeLiftPx = 520, settledImePx = 0, effectiveGapPx = 0f,
            pendingCommitLiftPx = 0f, preRetractAvailablePx = 0f, overlayOpen = false, dragging = false,
        )
        val reversingAt480 = ReaderImeLiftLogic.contentTranslationYPx(
            imeLiftPx = 480, settledImePx = 0, effectiveGapPx = 0f,
            pendingCommitLiftPx = 0f, preRetractAvailablePx = 0f, overlayOpen = false, dragging = false,
        )
        assertEquals(-520f, risingAt520, 0f)
        assertEquals(-480f, reversingAt480, 0f)

        // 贴底发送触发收起键盘且底部新增 300px 思考气泡：回退 750px，折算等效 gap=300px 实现零跳衔接
        val retractOnSend = ReaderImeLiftLogic.retractRequestPx(1050, 0, FollowMode.Attached, attachedOverflowPx = 300f)
        assertEquals(750f, retractOnSend, 0f)
        val gapAfterRetract = ReaderImeLiftLogic.effectiveGapAfterRetractPx(1050, retractOnSend)
        assertEquals(300f, gapAfterRetract, 0f)
        assertEquals(
            -750f,
            ReaderImeLiftLogic.contentTranslationYPx(1050, 0, gapAfterRetract, 0f, 0f, false, false),
            0f,
        )
    }
}
