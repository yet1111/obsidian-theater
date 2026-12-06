package com.ye.zhijiantheater.data.model

enum class TheaterAtmosphereId(val id: String) {
    PURE_LIGHT("light"),
    WARM_PAPER("paper"),
    PURE_DARK("dark");

    companion object {
        private val legacyDarkIds = setOf("amber", "indigo", "jade", "frost", "crimson")

        fun fromId(id: String?): TheaterAtmosphereId {
            val key = id?.trim()?.lowercase().orEmpty()
            if (key.isEmpty()) return PURE_LIGHT
            entries.firstOrNull { it.id == key }?.let { return it }
            if (key in legacyDarkIds) return PURE_DARK
            return PURE_LIGHT
        }
    }
}

enum class BubbleStyle(val id: String, val label: String) {
    CRYSTAL("crystal", "全透原画"),
    FROSTED("frosted", "柔雾液玻"),
    SOLID("solid", "纯净实底");

    companion object {
        fun fromId(id: String?): BubbleStyle {
            val key = id?.trim().orEmpty()
            return entries.firstOrNull { it.id.equals(key, ignoreCase = true) } ?: CRYSTAL
        }
    }
}

enum class LayoutMode(val id: String, val label: String) {
    Bubble("bubble", "双人头像气泡"),
    Book("book", "书卷纯净流");

    companion object {
        fun fromId(id: String?): LayoutMode = entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: Bubble
    }
}

enum class BgFitMode(val id: String, val label: String) {
    Auto("auto", "自动景框"),
    Frame("frame", "完整画幅"),
    Cover("cover", "铺满全屏");

    companion object {
        fun fromId(id: String?): BgFitMode = entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: Auto
    }
}

enum class FontSizePreset(val id: String, val label: String) {
    Small("sm", "紧凑"),
    Medium("md", "标准"),
    Large("lg", "大字");

    companion object {
        fun fromId(id: String?): FontSizePreset = entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: Medium
    }
}

enum class FontFamilyPreset(val id: String, val label: String) {
    Sans("sans", "清朗无衬线黑体"),
    Serif("serif", "书卷典雅宋体");

    companion object {
        fun fromId(id: String?): FontFamilyPreset = entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: Sans
    }
}

sealed interface TheaterPrefChange {
    data class Layout(val value: LayoutMode) : TheaterPrefChange
    data class Bubbles(val value: BubbleStyle) : TheaterPrefChange
    data class Backdrop(val value: Boolean) : TheaterPrefChange
    data class Opacity(val value: Float) : TheaterPrefChange
    data class Fit(val value: BgFitMode) : TheaterPrefChange
    data class Focus(val value: Int) : TheaterPrefChange
    data class Size(val value: FontSizePreset) : TheaterPrefChange
    data class Family(val value: FontFamilyPreset) : TheaterPrefChange
    data class Dialogue(val value: Boolean) : TheaterPrefChange
    data class Night(val value: Boolean) : TheaterPrefChange
    data class Ooc(val value: Boolean) : TheaterPrefChange
    data class SceneStyle(val id: String) : TheaterPrefChange
    data class SceneFraming(val id: String) : TheaterPrefChange
    data class SceneAspect(val id: String) : TheaterPrefChange
    data class BackdropImage(val filename: String) : TheaterPrefChange
    data class Typography(val layout: LayoutMode, val family: FontFamilyPreset) : TheaterPrefChange

    fun applyTo(prefs: TheaterPrefs): TheaterPrefs = when (this) {
        is Layout -> prefs.copy(layoutMode = value.id)
        is Bubbles -> prefs.copy(bubbleStyle = value.id)
        is Backdrop -> prefs.copy(bgEnabled = value)
        is Opacity -> prefs.copy(bgOpacity = value)
        is Fit -> prefs.copy(bgFit = value.id)
        is Focus -> prefs.copy(bgFocusX = value)
        is Size -> prefs.copy(fontSize = value.id)
        is Family -> prefs.copy(fontFamily = value.id)
        is Dialogue -> prefs.copy(dialogueAccent = value)
        is Night -> prefs.copy(nightDim = value)
        is Ooc -> prefs.copy(showOoc = value)
        is SceneStyle -> prefs.copy(sceneStyle = id)
        is SceneFraming -> prefs.copy(sceneFraming = id)
        is SceneAspect -> prefs.copy(sceneAspect = id)
        is BackdropImage -> prefs.copy(bgEnabled = true, mobileBgImage = filename)
        is Typography -> prefs.copy(layoutMode = layout.id, fontFamily = family.id)
    }
}
