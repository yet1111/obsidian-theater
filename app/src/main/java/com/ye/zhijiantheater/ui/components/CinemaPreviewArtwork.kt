package com.ye.zhijiantheater.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalInspectionMode
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

/** A bundled-in-code landscape for offline Studio previews of image crops and scrims. */
@Composable
internal fun cinemaPreviewArtwork(): Painter? {
    if (!LocalInspectionMode.current) return null
    val palette = LocalTheaterPalette.current
    return remember(palette) {
        object : Painter() {
            override val intrinsicSize = Size(800f, 450f)

            override fun DrawScope.onDraw() {
                val w = size.width
                val h = size.height
                drawRect(Brush.verticalGradient(listOf(palette.bgTop, palette.muted, palette.accent)))
                drawCircle(palette.dialogue, h * 0.09f, Offset(w * 0.69f, h * 0.32f))
                val ridge = Path().apply {
                    moveTo(0f, h * 0.74f)
                    lineTo(w * 0.22f, h * 0.47f)
                    lineTo(w * 0.47f, h * 0.68f)
                    lineTo(w * 0.81f, h * 0.43f)
                    lineTo(w, h * 0.58f)
                    lineTo(w, h)
                    lineTo(0f, h)
                    close()
                }
                drawPath(ridge, palette.bgBottom.copy(alpha = 0.78f))
            }
        }
    }
}
