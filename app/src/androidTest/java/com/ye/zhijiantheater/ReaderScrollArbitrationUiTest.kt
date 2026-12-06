package com.ye.zhijiantheater

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.ye.zhijiantheater.data.model.ProjectMeta
import com.ye.zhijiantheater.data.model.StreamingLiveState
import com.ye.zhijiantheater.data.model.TheaterMessage
import com.ye.zhijiantheater.data.model.TheaterResponse
import com.ye.zhijiantheater.ui.ReaderState
import com.ye.zhijiantheater.ui.components.ProseStyle
import com.ye.zhijiantheater.ui.screens.reader.FollowMode
import com.ye.zhijiantheater.ui.screens.reader.ReaderScrollController
import com.ye.zhijiantheater.ui.screens.reader.ReaderSessionEffects
import com.ye.zhijiantheater.ui.screens.reader.ReaderStyle
import com.ye.zhijiantheater.ui.screens.reader.ReaderTimelineList
import com.ye.zhijiantheater.ui.screens.reader.ReaderTimelineState
import com.ye.zhijiantheater.ui.screens.reader.StreamRevealHolder
import com.ye.zhijiantheater.ui.screens.reader.TheaterAction
import com.ye.zhijiantheater.ui.screens.reader.buildTimelineItems
import com.ye.zhijiantheater.ui.screens.reader.rememberReaderScrollController
import com.ye.zhijiantheater.ui.theme.ZhijianTheaterTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ReaderScrollArbitrationUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val sessionKey = "project/session"
    private val live = MutableStateFlow(StreamingLiveState())
    private var reader by mutableStateOf(ReaderState(readingAnchorSessionKey = sessionKey))
    private var messages by mutableStateOf(List(30, ::historyMessage))
    private lateinit var scroll: ReaderScrollController
    private var consumed = 0

    @Test
    fun pendingJumpWaitsWhileDraggingAndCompletesWhenIdle() {
        openAtBottom()
        composeRule.runOnIdle {
            scroll.dragging = true
            reader = reader.copy(pendingJumpMsgId = "msg_2")
        }
        composeRule.runOnIdle {
            assertTrue(scroll.dragging)
            assertTrue(scroll.isAtBottom)
            assertEquals("msg_2", reader.pendingJumpMsgId)
            assertEquals(0, consumed)
            scroll.dragging = false
        }
        composeRule.waitUntil(5_000) {
            composeRule.runOnIdle { consumed == 1 && scroll.listState.layoutInfo.visibleItemsInfo.any { it.key == "msg_2" } }
        }
        composeRule.onNodeWithText("第 2 封来信", substring = true, useUnmergedTree = true).assertIsDisplayed()
        composeRule.runOnIdle {
            assertNull(reader.pendingJumpMsgId)
            assertEquals(1, consumed)
        }
    }

    @Test
    fun userUpwardDragDetachesAutoFollowOnNewArrival() {
        openAtBottom()
        composeRule.onNodeWithTag("timeline").performTouchInput { swipeDown() }
        composeRule.waitUntil(5_000) {
            composeRule.runOnIdle { scroll.mode == FollowMode.Detached && !scroll.isAtBottom && !scroll.listState.isScrollInProgress }
        }
        val before = composeRule.runOnIdle { scroll.listState.firstVisibleItemIndex to scroll.listState.firstVisibleItemScrollOffset }
        val count = composeRule.runOnIdle { scroll.listState.layoutInfo.totalItemsCount }
        composeRule.runOnIdle { messages = messages + historyMessage(30) }
        composeRule.waitUntil(5_000) { composeRule.runOnIdle { scroll.listState.layoutInfo.totalItemsCount == count + 1 } }
        composeRule.runOnIdle {
            assertEquals(FollowMode.Detached, scroll.mode)
            assertFalse(scroll.isAtBottom)
            assertEquals(before, scroll.listState.firstVisibleItemIndex to scroll.listState.firstVisibleItemScrollOffset)
        }
    }

    private fun openAtBottom() {
        composeRule.setContent {
            ZhijianTheaterTheme {
                scroll = rememberReaderScrollController(sessionKey)
                Timeline(scroll)
            }
        }
        composeRule.waitUntil(5_000) {
            composeRule.runOnIdle {
                scroll.restored && scroll.isAtBottom && scroll.mode == FollowMode.Attached && scroll.listState.canScrollBackward
            }
        }
    }

    @Composable
    private fun Timeline(controller: ReaderScrollController) {
        val data = remember(messages) { readerTimelineFixture(messages) }
        val dispatch: (TheaterAction) -> Unit = { action ->
            if (action == TheaterAction.ConsumeJump) {
                consumed++
                reader = reader.copy(pendingJumpMsgId = null)
            }
        }
        ReaderSessionEffects(data, reader, sessionKey, controller, live, dispatch)
        ReaderTimelineList(
            data, controller, live, remember { StreamRevealHolder() }, { it }, { it }, dispatch,
            Modifier.fillMaxWidth().height(360.dp).nestedScroll(controller.detachConnection).testTag("timeline"),
        )
    }

    private fun historyMessage(index: Int) = TheaterMessage(
        id = "msg_$index",
        role = "user",
        text = "第 $index 封来信\n雨沿着檐角滴进院里。\n她翻开桌上的旧信，一行一行读完。\n灯下还有一封回信。",
    )
}

internal fun readerTimelineFixture(messages: List<TheaterMessage>, active: Boolean = false): ReaderTimelineState {
    val theater = TheaterResponse(
        project = ProjectMeta(id = "project"), activeSessionId = "session", heroineName = "阿宁",
        canSend = true, messages = messages, totalMessages = messages.size,
    )
    return ReaderTimelineState(
        theater = theater,
        style = ReaderStyle(ProseStyle(16f, FontFamily.SansSerif, true, false, 1.7f, 8f, false), ""),
        heroineAvatarUrl = "", playerAvatarUrl = "",
        items = buildTimelineItems(theater, messages, emptyList(), active, ""),
        highlightedIds = emptySet(), receiptsByMsgId = emptyMap(), pendingReceipts = emptyMap(),
        isSearchActive = false, searchMatchId = null, isFocusMode = false, isLoadingOlder = false,
        isStreamingVisibleHere = active, swipeBusyMsgId = null,
        lastStoryAsstMsgId = messages.lastOrNull { it.role == "assistant" }?.id,
    )
}
