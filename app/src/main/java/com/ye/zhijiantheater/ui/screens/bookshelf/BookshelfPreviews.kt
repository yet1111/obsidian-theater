package com.ye.zhijiantheater.ui.screens.bookshelf

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.foundation.layout.width
import androidx.compose.ui.unit.dp
import com.ye.zhijiantheater.data.model.NovelSummary
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.TheaterAtmosphere
import com.ye.zhijiantheater.ui.theme.ZhijianTheaterTheme

internal class BookshelfAtmospheres : PreviewParameterProvider<TheaterAtmosphere> {
    override val values = sequenceOf(TheaterAtmosphere.PURE_LIGHT, TheaterAtmosphere.WARM_PAPER, TheaterAtmosphere.PURE_DARK)
}

@Preview(name = "书架 · 续读与封面", widthDp = 380, showBackground = true)
@Composable
private fun BookshelfShowcasePreview(@PreviewParameter(BookshelfAtmospheres::class) atmosphere: TheaterAtmosphere) {
    ZhijianTheaterTheme(atmosphere = atmosphere) {
        val novel = NovelSummary(
            title = "山间来信", heroineName = "阿遥", stageLabel = "重逢", stage = 2,
            storyDate = "十月初七 · 黄昏", stopPoint = "她在山口等你，手里攥着那封旧信。",
            coverBgUrl = "mountain", version = 3,
        )
        Column(
            Modifier.fillMaxWidth().background(LocalTheaterPalette.current.bg).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ContinueReadingCard(novel, { it }, {})
            Column(Modifier.width(106.dp)) {
                NovelBookGridCard(BookRowEntry(novel, null, false, {}, BookMenuActions({}, {}, {}, {})), { it })
            }
        }
    }
}
