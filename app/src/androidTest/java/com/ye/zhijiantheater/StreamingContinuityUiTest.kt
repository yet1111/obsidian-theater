package com.ye.zhijiantheater

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import com.ye.zhijiantheater.data.GatewaySwitchedException
import com.ye.zhijiantheater.data.StreamSendOptions
import com.ye.zhijiantheater.data.network.GatewayHttpException
import com.ye.zhijiantheater.data.model.BootstrapResponse
import com.ye.zhijiantheater.data.model.ModelOption
import com.ye.zhijiantheater.data.model.NovelSummary
import com.ye.zhijiantheater.data.model.PingResponse
import com.ye.zhijiantheater.data.model.ProjectMeta
import com.ye.zhijiantheater.data.model.RelayListResponse
import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.data.model.StreamingLiveState
import com.ye.zhijiantheater.data.model.TheaterMessage
import com.ye.zhijiantheater.data.model.TheaterResponse
import com.ye.zhijiantheater.data.model.TokenUsage
import com.ye.zhijiantheater.ui.screens.reader.ReaderTimelineList
import com.ye.zhijiantheater.ui.screens.reader.StreamRevealHolder
import com.ye.zhijiantheater.ui.screens.reader.rememberReaderScrollController
import com.ye.zhijiantheater.ui.theme.ZhijianTheaterTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class StreamingContinuityUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun streamingResumeAndFinalizationRenderContinuouslyWithoutDuplication() {
        val opening = "她推开窗，风声掠过檐角。"
        val dialogue = "“今晚别走了。”"
        val finalText = "$opening\n\n$dialogue"
        val live = MutableStateFlow(StreamingLiveState())
        var messages by mutableStateOf(emptyList<TheaterMessage>())
        composeRule.setContent {
            ZhijianTheaterTheme {
                val active by remember {
                    live.map { it.active && it.projectId == "project" && it.sessionId == "session" }
                        .distinctUntilChanged()
                }.collectAsState(initial = false)
                ReaderTimelineList(
                    readerTimelineFixture(messages, active), rememberReaderScrollController("project/session"),
                    live, remember { StreamRevealHolder() }, { it }, { it }, {},
                )
            }
        }
        val first = StreamingLiveState(active = true, projectId = "project", sessionId = "session",
            taskId = "t1", lastSeq = 1, text = opening)
        composeRule.runOnIdle { live.value = first }
        composeRule.waitUntil(5_000) { countText(opening) == 1 }
        composeRule.runOnIdle { live.value = first.copy(isResuming = true) }
        composeRule.waitUntil(5_000) { countText("正在无缝续接上文…") == 1 }
        composeRule.onNodeWithText(opening, substring = true, useUnmergedTree = true).assertIsDisplayed()

        // Inspect every reveal frame so a rewind followed by a fast catch-up cannot pass.
        composeRule.mainClock.autoAdvance = false
        try {
            composeRule.runOnIdle { live.value = first.copy(lastSeq = 2, text = finalText, replaceVersion = 1) }
            composeRule.waitUntil(5_000) {
                composeRule.mainClock.advanceTimeByFrame()
                assertEquals(1, countText(opening))
                countText(dialogue) == 1 && countText("正在无缝续接上文…") == 0
            }
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
        composeRule.runOnIdle {
            live.value = live.value.copy(active = false)
            messages = listOf(TheaterMessage(id = "final", role = "assistant", time = "21:07", text = finalText))
        }
        composeRule.waitUntil(5_000) { countText("21:07") == 1 && countText("正在执笔续写…") == 0 }
        for (paragraph in listOf(opening, dialogue)) {
            assertEquals(1, countText(paragraph))
            composeRule.onNodeWithText(paragraph, useUnmergedTree = true).assertIsDisplayed()
        }
    }

    private fun countText(value: String): Int =
        composeRule.onAllNodesWithText(value, substring = true, useUnmergedTree = true).fetchSemanticsNodes().size

    @Test
    fun r8SerializableRoundTripContractOnDevice() {
        val relay = RelayProfile(id = "r1", models = listOf("test-model"), temperature = 0.65, maxTokens = 4096)
        assertRoundTrip(BootstrapResponse(
            ok = true, rev = "r17", gatewayId = "g1", relays = listOf(relay),
            models = listOf(ModelOption("test-model", "测试模型")), novels = listOf(NovelSummary(id = "p1", stage = 3)),
        ))
        assertRoundTrip(TheaterResponse(
            ok = true, project = ProjectMeta(id = "p1", title = "风声"), activeSessionId = "s1",
            messages = listOf(TheaterMessage(id = "m1", text = "她说：\n“晚安。”", usage = TokenUsage(total_tokens = 17))),
        ))
        assertRoundTrip(PingResponse(true, "theater", "测试", "r17", "g1", "127.0.0.1", 7777, 7778, 5_000_000_000L))
        assertRoundTrip(RelayListResponse(ok = true, relays = listOf(relay)))
        assertRoundTrip(StreamSendOptions(mode = "edit_last", targetMsgId = "m1", targetUserMsgId = "u1", model = "test-model"))
        // Verify Release R8 keeps custom exception class names readable for TheaterLog diagnostics.
        assertEquals("GatewayHttpException", GatewayHttpException("err").javaClass.simpleName)
        assertEquals("GatewaySwitchedException", GatewaySwitchedException::class.java.simpleName)
    }

    private val json = Json { encodeDefaults = true }

    private inline fun <reified T> assertRoundTrip(original: T) {
        val encoded = json.encodeToString(original)
        val decoded = json.decodeFromString<T>(encoded)
        assertEquals(original, decoded)
        assertEquals(json.parseToJsonElement(encoded), json.parseToJsonElement(json.encodeToString(decoded)))
    }
}
