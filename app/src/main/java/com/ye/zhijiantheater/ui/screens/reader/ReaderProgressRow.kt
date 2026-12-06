package com.ye.zhijiantheater.ui.screens.reader

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillSize
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterSlimSlider
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
internal fun ReaderProgressRow(data: ReaderTimelineState, scroll: ReaderScrollController) {
    val messages = remember(data.items) { data.items.indices.filter { data.items[it] is TimelineItem.Message } }
    val turns = remember(data.items) {
        messages.filter { (data.items[it] as TimelineItem.Message).message.let { msg -> msg.role == "assistant" && !msg.isOoc } }
    }
    val scope = rememberCoroutineScope()
    val list = scroll.listState
    val first = if (!list.canScrollForward && list.canScrollBackward) data.items.lastIndex else list.firstVisibleItemIndex
    var selectedRow by remember(data.items) { mutableStateOf<Int?>(null) }
    LaunchedEffect(scroll.dragging) { if (scroll.dragging) selectedRow = null }
    // A short final page cannot align every requested message with the viewport top.
    val visibleSelection = selectedRow?.takeIf { row -> list.layoutInfo.visibleItemsInfo.any { it.index == row } }
    val ordinal = ReaderProgressLogic.visibleOrdinal(messages, visibleSelection ?: first)
    var scrub by remember(messages) { mutableStateOf<Float?>(null) }
    val fraction = scrub ?: ReaderProgressLogic.fraction(ordinal, messages.size)
    val navigate: (Int) -> Unit = { row ->
        scope.launch {
            if (scroll.position(row, 0, data.isStreamingVisibleHere, animate = true)) selectedRow = row
        }
    }
    val anchor = messages.getOrNull(ordinal) ?: first
    val prev = turns.lastOrNull { it < anchor }
    val next = turns.firstOrNull { it > anchor }
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        GlassPill("上一轮", { prev?.let(navigate) }, enabled = prev != null, size = GlassPillSize.Compact)
        TheaterSlimSlider(
            value = fraction,
            onValueChange = { scrub = it },
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
            enabled = messages.size > 1,
            onValueChangeFinished = {
                scrub?.let { messages.getOrNull(ReaderProgressLogic.ordinal(it, messages.size))?.let(navigate) }
                scrub = null
            },
        )
        Text(
            "${(fraction * 100).roundToInt()}%",
            modifier = Modifier.widthIn(min = 38.dp),
            color = LocalTheaterPalette.current.inkSecondary,
            fontSize = 12.sp,
            fontStyle = FontStyle.Normal,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.End,
        )
        Spacer(Modifier.width(6.dp))
        GlassPill("下一轮", { next?.let(navigate) }, enabled = next != null, size = GlassPillSize.Compact)
    }
}
