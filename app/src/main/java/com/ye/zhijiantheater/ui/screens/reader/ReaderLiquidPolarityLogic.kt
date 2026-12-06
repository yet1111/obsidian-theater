package com.ye.zhijiantheater.ui.screens.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import com.ye.zhijiantheater.data.model.BubbleStyle
import com.ye.zhijiantheater.data.model.StoryTimePeriod
import com.ye.zhijiantheater.ui.theme.LocalBubbleStyle
import com.ye.zhijiantheater.ui.theme.TheaterAtmosphere
import com.ye.zhijiantheater.ui.theme.TheaterPalette
import com.ye.zhijiantheater.ui.theme.rememberTheaterPalette

/** 允许阅读页按暗夜底图智能极性动态同步系统状态栏浅/深色图标；离开阅读页自动恢复 null。 */
val LocalSystemBarDarkOverride = compositionLocalOf<(Boolean?) -> Unit> { {} }

@Composable
internal fun rememberAdaptiveStagePalette(
    atmosphereId: String,
    hasBg: Boolean,
    nightDim: Boolean,
    storyTimePeriod: StoryTimePeriod,
    backdropLuminance: Float,
): TheaterPalette {
    val bubbleStyle = LocalBubbleStyle.current
    val stageAtmosphere = ReaderLiquidPolarityLogic.resolveStageAtmosphere(
        TheaterAtmosphere.fromId(atmosphereId), hasBg, bubbleStyle, backdropLuminance,
    )
    val stagePalette = rememberTheaterPalette(bubbleStyle, hasBg, nightDim, storyTimePeriod, stageAtmosphere)
    val setSystemBarDark = LocalSystemBarDarkOverride.current
    DisposableEffect(setSystemBarDark, hasBg, stagePalette.isDark) {
        setSystemBarDark(if (hasBg) stagePalette.isDark else null)
        onDispose { setSystemBarDark(null) }
    }
    return stagePalette
}

internal object ReaderLiquidPolarityLogic {
    const val BRIGHT_BACKDROP_THRESHOLD = 0.56f

    /**
     * Apple iOS 26 智能光学极性判定：
     * - 仅当阅读页开启 2K 底图且气泡为透明/柔雾液态水晶（非 SOLID 实底）时生效；
     * - 暗夜/中暗底图（亮度 < 0.56，含采样未就绪时的 0f）自动切换为黑曜水晶白字，杜绝黑字压暗夜发糊；
     * - 明亮日光底图（亮度 >= 0.56）、无底图或实底卡片保持用户所选的浅色 / 暖纸 / 深色外观。
     */
    fun resolveStageAtmosphere(
        userAtmosphere: TheaterAtmosphere,
        hasBg: Boolean,
        bubbleStyle: BubbleStyle,
        backdropLuminance: Float,
    ): TheaterAtmosphere {
        if (!hasBg || userAtmosphere.isDark || bubbleStyle == BubbleStyle.SOLID) return userAtmosphere
        return if (backdropLuminance < BRIGHT_BACKDROP_THRESHOLD) TheaterAtmosphere.PURE_DARK else userAtmosphere
    }
}
