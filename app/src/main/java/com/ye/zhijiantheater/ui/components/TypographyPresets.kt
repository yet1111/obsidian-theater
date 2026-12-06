package com.ye.zhijiantheater.ui.components

import com.ye.zhijiantheater.data.model.LocalTypographyStyle
import com.ye.zhijiantheater.data.model.TheaterPrefs
import com.ye.zhijiantheater.data.model.FontFamilyPreset
import com.ye.zhijiantheater.data.model.FontSizePreset
import com.ye.zhijiantheater.data.model.LayoutMode
import com.ye.zhijiantheater.ui.LocalTypography

enum class TypographyStylePreset(
    val id: String,
    val label: String,
    val subtitle: String,
    val layoutMode: LayoutMode,
    val fontFamily: FontFamilyPreset,
    size: Float,
    line: Float,
    gap: Float,
    margin: Float,
    indent: Boolean,
) {
    THEATER_GLASS("theater", "剧场轻玻", "气泡对话 · 清爽留白", LayoutMode.Bubble, FontFamilyPreset.Sans, 16f, 1.78f, 11f, 14f, false),
    FINE_BOOK("book", "精装书卷", "实体书页 · 首行缩进", LayoutMode.Book, FontFamilyPreset.Serif, 16.5f, 1.88f, 12f, 20f, true),
    LATE_NIGHT("night", "深夜柔读", "舒朗大字 · 宽松行距", LayoutMode.Book, FontFamilyPreset.Sans, 17.5f, 1.96f, 14f, 18f, true),
    COMPACT_FLOW("compact", "紧凑信息流", "高密度速览 · 轻巧边距", LayoutMode.Bubble, FontFamilyPreset.Sans, 14.5f, 1.64f, 8f, 12f, false);

    val localStyle = LocalTypographyStyle(line, gap, size, margin, indent, presetId = id)

    fun matches(prefs: TheaterPrefs?, local: LocalTypographyStyle): Boolean =
        local == localStyle && (prefs == null ||
            LayoutMode.fromId(prefs.layoutMode) == layoutMode && FontFamilyPreset.fromId(prefs.fontFamily) == fontFamily)
}

fun resolveEffectiveFontSizeSp(prefFontSize: String?, local: LocalTypographyStyle): Float =
    LocalTypography.clamp(local).fontSizeOverrideSp ?: when (FontSizePreset.fromId(prefFontSize)) {
        FontSizePreset.Small -> 14.5f
        FontSizePreset.Medium -> 16f
        FontSizePreset.Large -> 18f
    }
