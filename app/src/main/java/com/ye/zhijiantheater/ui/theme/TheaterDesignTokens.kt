package com.ye.zhijiantheater.ui.theme

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.R

/**
 * 全应用单一字体真源：
 * - 导航与控件采用系统无衬线，清晰利落；
 * - 书名、正文书卷模式与珍藏摘句采用内置思源宋体子集（Regular 400 / SemiBold 600），
 *   彻底解决国产 Android ROM 中文衬线回退黑体的问题。
 */
object TheaterFonts {
    val sans: FontFamily = FontFamily.SansSerif
    val serif: FontFamily = FontFamily(
        Font(R.font.source_han_serif_cn_regular, FontWeight.Normal, FontStyle.Normal),
        Font(R.font.source_han_serif_cn_regular, FontWeight.Medium, FontStyle.Normal),
        Font(R.font.source_han_serif_cn_semibold, FontWeight.SemiBold, FontStyle.Normal),
        Font(R.font.source_han_serif_cn_semibold, FontWeight.Bold, FontStyle.Normal),
    )
}

/** 对齐 Apple HIG Dynamic Type 大号默认字阶，严守移动最小字号 >= 11.sp 与零中文假斜体。 */
val TheaterTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = TheaterFonts.sans,
        fontWeight = FontWeight.Bold,
        fontStyle = FontStyle.Normal,
        fontSize = 34.sp,
        lineHeight = 41.sp,
        letterSpacing = (-0.2).sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = TheaterFonts.serif,
        fontWeight = FontWeight.Bold,
        fontStyle = FontStyle.Normal,
        fontSize = 22.sp,
        lineHeight = 29.sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = TheaterFonts.sans,
        fontWeight = FontWeight.Bold,
        fontStyle = FontStyle.Normal,
        fontSize = 20.sp,
        lineHeight = 26.sp,
    ),
    titleLarge = TextStyle(
        fontFamily = TheaterFonts.sans,
        fontWeight = FontWeight.SemiBold,
        fontStyle = FontStyle.Normal,
        fontSize = 18.sp,
        lineHeight = 24.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = TheaterFonts.sans,
        fontWeight = FontWeight.SemiBold,
        fontStyle = FontStyle.Normal,
        fontSize = 17.sp,
        lineHeight = 22.sp,
    ),
    titleSmall = TextStyle(
        fontFamily = TheaterFonts.sans,
        fontWeight = FontWeight.SemiBold,
        fontStyle = FontStyle.Normal,
        fontSize = 15.sp,
        lineHeight = 20.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = TheaterFonts.sans,
        fontWeight = FontWeight.Normal,
        fontStyle = FontStyle.Normal,
        fontSize = 16.sp,
        lineHeight = 23.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = TheaterFonts.sans,
        fontWeight = FontWeight.Normal,
        fontStyle = FontStyle.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = TheaterFonts.sans,
        fontWeight = FontWeight.Normal,
        fontStyle = FontStyle.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = TheaterFonts.sans,
        fontWeight = FontWeight.SemiBold,
        fontStyle = FontStyle.Normal,
        fontSize = 15.sp,
        lineHeight = 20.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = TheaterFonts.sans,
        fontWeight = FontWeight.Medium,
        fontStyle = FontStyle.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = TheaterFonts.sans,
        fontWeight = FontWeight.Medium,
        fontStyle = FontStyle.Normal,
        fontSize = 11.sp,
        lineHeight = 14.sp,
    ),
)

/** 同心圆角体系（Toolbars / Grouped Inset / Floating Island 保持嵌套同心）。 */
val TheaterShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

/** iOS 风格克制物理弹簧规格。 */
object TheaterMotion {
    fun <T> pressSpring(): SpringSpec<T> = spring(
        dampingRatio = 0.75f,
        stiffness = 520f,
    )

    fun <T> chromeSpring(): SpringSpec<T> = spring(
        dampingRatio = 0.84f,
        stiffness = 380f,
    )

    fun <T> transitionSpring(): SpringSpec<T> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = 340f,
    )
}
