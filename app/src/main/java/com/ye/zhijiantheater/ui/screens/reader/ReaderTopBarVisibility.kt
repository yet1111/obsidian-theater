package com.ye.zhijiantheater.ui.screens.reader

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

internal class ReaderTopBarVisibility(threshold: Float, pinned: Boolean, search: Boolean, focus: Boolean, reveal: () -> Unit) {
    private var model = TopBarAutoHideLogic(!focus || pinned || search)
    var visible by mutableStateOf(model.visible)
        private set
    val connection = object : NestedScrollConnection {
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (source == NestedScrollSource.UserInput) {
                val hidden = !model.visible
                model = model.scroll(-consumed.y, threshold, pinned, search)
                visible = model.visible
                if (focus && hidden && visible) reveal()
            }
            return Offset.Zero
        }
    }
    fun show() {
        model = model.show()
        visible = true
    }
}

@Composable
internal fun rememberReaderTopBar(session: String, pinned: Boolean, search: Boolean, focus: Boolean,
    reveal: () -> Unit): ReaderTopBarVisibility {
    val threshold = with(LocalDensity.current) { 40.dp.toPx() }
    val latest by rememberUpdatedState(reveal)
    return remember(session, threshold, pinned, search, focus) { ReaderTopBarVisibility(threshold, pinned, search, focus) { latest() } }
}
