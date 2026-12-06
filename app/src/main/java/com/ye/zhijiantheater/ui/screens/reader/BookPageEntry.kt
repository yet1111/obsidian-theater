package com.ye.zhijiantheater.ui.screens.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

/** 由阅读舞台依据底图亮度动态提供的书页底纸透明度（默认 0.66f，亮图最高抬至 0.80f）。 */
internal val LocalBookPaperAlpha = compositionLocalOf { 0.66f }

private val BookPaperShape = RoundedCornerShape(16.dp)

@Composable
internal fun BookPageEntry(
    hasBg: Boolean,
    modifier: Modifier = Modifier,
    marker: Color = Color.Unspecified,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = LocalTheaterPalette.current
    val paperAlpha = LocalBookPaperAlpha.current
    val paperModifier = if (hasBg) {
        Modifier
            .clip(BookPaperShape)
            .background(palette.bookPaperFill.copy(alpha = paperAlpha), BookPaperShape)
            .padding(horizontal = 14.dp, vertical = 14.dp)
    } else {
        Modifier.padding(vertical = 12.dp)
    }
    Column(
        modifier
            .fillMaxWidth()
            .then(paperModifier)
            .drawBehind {
                if (marker != Color.Unspecified) drawRect(marker, size = Size(2.dp.toPx(), size.height))
            },
        content = content,
    )
}

@Composable
internal fun BookEntryRule() {
    val palette = LocalTheaterPalette.current
    Spacer(
        Modifier
            .fillMaxWidth()
            .height(0.5.dp)
            .background(Brush.horizontalGradient(listOf(Color.Transparent, palette.hairline, Color.Transparent))),
    )
    Spacer(Modifier.height(8.dp))
}
