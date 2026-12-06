package com.ye.zhijiantheater.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.ye.zhijiantheater.data.model.TheaterMessage
import com.ye.zhijiantheater.ui.components.ProseStyle
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillSize
import com.ye.zhijiantheater.ui.screens.reader.HeroineMessageBubble
import com.ye.zhijiantheater.ui.screens.reader.ReaderMessageState
import com.ye.zhijiantheater.ui.screens.reader.ReaderStyle

/** 主题色 + 对白色的交叠双色圆点。 */
@Composable
private fun SwatchDots(accent: Color, dialogue: Color) {
    Box(Modifier.width(17.dp)) {
        Box(Modifier.size(10.dp).background(accent, CircleShape))
        Box(Modifier.padding(start = 7.dp).size(10.dp).background(dialogue, CircleShape))
    }
}

@Preview(name = "极简三套外观", widthDp = 412, heightDp = 960, showBackground = true, backgroundColor = 0xFFF2F2F7)
@Composable
fun AtmosphereGalleryPreview() {
    val sample = ReaderMessageState(
        msg = TheaterMessage(id = "sample", role = "assistant", time = "21:08",
            text = "窗沿还挂着雨珠，檐下的灯晕开一小圈暖色。\n\n“坐一会儿吧，茶还热着。”（她把茶盏推近了些。）"),
        name = "阿遥",
        style = ReaderStyle(ProseStyle(14f, FontFamily.Serif, true, false, 1.5f, 6f, false), ""),
        isHighlighted = false,
        isSearchTarget = false,
    )
    Column {
        Row(
            Modifier.fillMaxWidth()
                .background(TheaterAtmosphere.PURE_LIGHT.swatchBg)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TheaterAtmosphere.entries.forEach { atmosphere ->
                ZhijianTheaterTheme(atmosphere = atmosphere) {
                    GlassPill(atmosphere.label.take(2), onClick = {}, selected = true, size = GlassPillSize.Compact,
                        leadingContent = { SwatchDots(atmosphere.swatchAccent, atmosphere.swatchDialogue) })
                }
            }
        }
        TheaterAtmosphere.entries.forEach { atmosphere ->
            ZhijianTheaterTheme(atmosphere = atmosphere) {
                val palette = LocalTheaterPalette.current
                Column(
                    Modifier.fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(palette.bgTop, palette.bg, palette.bgBottom)))
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    HeroineMessageBubble(sample, onAction = {}, variantFooter = {
                        GlassPill("${atmosphere.label} · ${atmosphere.subtitle}", onClick = {}, selected = true,
                            size = GlassPillSize.Compact, modifier = Modifier.padding(top = 5.dp),
                            leadingContent = { SwatchDots(atmosphere.swatchAccent, atmosphere.swatchDialogue) })
                    })
                }
            }
        }
    }
}
