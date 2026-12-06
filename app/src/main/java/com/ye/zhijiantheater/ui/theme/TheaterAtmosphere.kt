package com.ye.zhijiantheater.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.ye.zhijiantheater.data.model.TheaterAtmosphereId

enum class TheaterAtmosphere(
    private val atmosphereId: TheaterAtmosphereId,
    val label: String,
    val subtitle: String,
    val isDark: Boolean,
    val swatchBg: Color,
    val swatchAccent: Color,
    val swatchDialogue: Color,
) {
    PURE_LIGHT(
        TheaterAtmosphereId.PURE_LIGHT,
        "纯净浅色",
        "简约白底 · 黑白单色",
        isDark = false,
        swatchBg = Color(0xFFF2F2F7),
        swatchAccent = Color(0xFF1C1C1E),
        swatchDialogue = Color(0xFF0A0A0C),
    ),
    WARM_PAPER(
        TheaterAtmosphereId.WARM_PAPER,
        "温润暖纸",
        "护眼米纸 · 书卷深墨",
        isDark = false,
        swatchBg = Color(0xFFF3EFE6),
        swatchAccent = Color(0xFF241F1A),
        swatchDialogue = Color(0xFF14100C),
    ),
    PURE_DARK(
        TheaterAtmosphereId.PURE_DARK,
        "纯粹深色",
        "纯黑底色 · 柔和柔白",
        isDark = true,
        swatchBg = Color(0xFF000000),
        swatchAccent = Color(0xFFF5F5F7),
        swatchDialogue = Color(0xFFF6D89B),
    );

    val id get() = atmosphereId.id

    companion object {
        fun fromId(id: String?): TheaterAtmosphere =
            entries.first { it.atmosphereId == TheaterAtmosphereId.fromId(id) }
    }
}

internal data class AtmosphereTones(
    val bar: Color,
    val card: Color,
    val elev: Color,
    val bgTop: Color,
    val bgBottom: Color,
    val surface: Color,
    val strong: Color,
    val ink: Color,
    val secondary: Color,
    val muted: Color,
    val narration: Color,
    val thought: Color,
    val ambientGlow: Color,
    val playerFillNoBg: Color,
    val playerFillWithBg: Color,
    val playerInk: Color,
    val playerNarration: Color,
    val playerMuted: Color,
    val playerEdge: Color,
    val glintBase: Color,
    val borderBase: Color,
    val inkOnAccent: Color,
    val sheetBg: Color,
    val toastBg: Color,
    val danger: Color,
    val ok: Color,
    val warn: Color,
    val hot: Color,
    val searchHighlight: Color,
)

internal val TheaterAtmosphere.tones: AtmosphereTones
    get() = when (this) {
        TheaterAtmosphere.PURE_LIGHT -> AtmosphereTones(
            bar = Color(0xFFF6F6FA),
            card = Color(0xFFFFFFFF),
            elev = Color(0xFFECECF1),
            bgTop = Color(0xFFF2F2F7),
            bgBottom = Color(0xFFECECF2),
            surface = Color(0xFFF7F7FA),
            strong = Color(0xFFFFFFFF),
            ink = Color(0xFF141416),
            secondary = Color(0xFF3E3E42),
            muted = Color(0xFF636366),
            narration = Color(0xFF28292E),
            thought = Color(0xFF52535C),
            ambientGlow = Color.Transparent,
            playerFillNoBg = Color(0xFFE8E8EE),
            playerFillWithBg = Color(0x8AEAEAF2),
            playerInk = Color(0xFF141416),
            playerNarration = Color(0xFF28292E),
            playerMuted = Color(0xFF5C5C64),
            playerEdge = Color(0xFF1C1C1E),
            glintBase = Color(0xFFFFFFFF),
            borderBase = Color(0xFF1C1C1E),
            inkOnAccent = Color(0xFFFFFFFF),
            sheetBg = Color(0xFFF2F2F7),
            toastBg = Color(0xF21C1C1E),
            danger = Color(0xFFD70015),
            ok = Color(0xFF1E7E34),
            warn = Color(0xFFB25000),
            hot = Color(0xFFC93400),
            searchHighlight = Color(0xFFFFE082),
        )
        TheaterAtmosphere.WARM_PAPER -> AtmosphereTones(
            bar = Color(0xFFF7F3EB),
            card = Color(0xFFFCF9F2),
            elev = Color(0xFFEDE7DA),
            bgTop = Color(0xFFF3EFE6),
            bgBottom = Color(0xFFECE6D9),
            surface = Color(0xFFF6F2EA),
            strong = Color(0xFFFCF9F2),
            ink = Color(0xFF1E1914),
            secondary = Color(0xFF443C34),
            muted = Color(0xFF685F55),
            narration = Color(0xFF302922),
            thought = Color(0xFF5B5248),
            ambientGlow = Color.Transparent,
            playerFillNoBg = Color(0xFFEBE4D6),
            playerFillWithBg = Color(0x8CEBE4D6),
            playerInk = Color(0xFF1E1914),
            playerNarration = Color(0xFF302922),
            playerMuted = Color(0xFF5F564D),
            playerEdge = Color(0xFF241F1A),
            glintBase = Color(0xFFFFFEFB),
            borderBase = Color(0xFF241F1A),
            inkOnAccent = Color(0xFFFBF9F4),
            sheetBg = Color(0xFFF3EFE6),
            toastBg = Color(0xF2241F1A),
            danger = Color(0xFFC62828),
            ok = Color(0xFF1E733A),
            warn = Color(0xFF9E4F0E),
            hot = Color(0xFFB83A14),
            searchHighlight = Color(0xFFF7D58B),
        )
        TheaterAtmosphere.PURE_DARK -> AtmosphereTones(
            bar = Color(0xFF141416),
            card = Color(0xFF1A1A1E),
            elev = Color(0xFF2C2C2E),
            bgTop = Color(0xFF0A0A0C),
            bgBottom = Color(0xFF000000),
            surface = Color(0xFF141418),
            strong = Color(0xFF1A1A1E),
            ink = Color(0xFFF5F5F7),
            secondary = Color(0xFFC4C4CC),
            muted = Color(0xFF94949C),
            narration = Color(0xFFE4E7F0),
            thought = Color(0xFFA8B0C0),
            ambientGlow = Color.Transparent,
            playerFillNoBg = Color(0xFF2C2C34),
            playerFillWithBg = Color(0x941B202C),
            playerInk = Color(0xFFFFFFFF),
            playerNarration = Color(0xFFE6E9F2),
            playerMuted = Color(0xFFB4BAC6),
            playerEdge = Color(0xFFFFFFFF),
            glintBase = Color(0xFFFFFFFF),
            borderBase = Color(0xFFFFFFFF),
            inkOnAccent = Color(0xFF000000),
            sheetBg = Color(0xFF121214),
            toastBg = Color(0xF02C2C2E),
            danger = Color(0xFFFF453A),
            ok = Color(0xFF30D158),
            warn = Color(0xFFFF9F0A),
            hot = Color(0xFFFF6961),
            searchHighlight = Color(0xA69E741E),
        )
    }

data class TheaterMaterialTones(
    val primaryContainer: Color,
    val secondaryContainer: Color,
    val tertiaryContainer: Color,
    val surfaceContainer: Color,
    val surfaceContainerHigh: Color,
    val surfaceContainerHighest: Color,
    val inversePrimary: Color,
    val onError: Color,
    val onTertiary: Color,
    val errorContainer: Color,
    val onErrorContainer: Color,
    val surfaceBright: Color,
    val surfaceDim: Color,
)

internal fun TheaterAtmosphere.materialTones(tones: AtmosphereTones, accent: Color): TheaterMaterialTones {
    return if (!isDark) {
        TheaterMaterialTones(
            primaryContainer = lerp(tones.card, accent, 0.10f),
            secondaryContainer = tones.elev,
            tertiaryContainer = lerp(tones.card, tones.ok, 0.14f),
            surfaceContainer = tones.bgTop,
            surfaceContainerHigh = tones.elev,
            surfaceContainerHighest = lerp(tones.elev, tones.ink, 0.06f),
            inversePrimary = tones.card,
            onError = Color(0xFFFFFFFF),
            onTertiary = Color(0xFFFFFFFF),
            errorContainer = Color(0xFFFCEAEA),
            onErrorContainer = Color(0xFF931219),
            surfaceBright = Color(0xFFFFFFFF),
            surfaceDim = tones.elev,
        )
    } else {
        TheaterMaterialTones(
            primaryContainer = Color(0xFF2C2C2E),
            secondaryContainer = Color(0xFF242426),
            tertiaryContainer = Color(0xFF193221),
            surfaceContainer = Color(0xFF1C1C1E),
            surfaceContainerHigh = Color(0xFF2C2C2E),
            surfaceContainerHighest = Color(0xFF3A3A3C),
            inversePrimary = Color(0xFF1C1C1E),
            onError = Color(0xFF220908),
            onTertiary = Color(0xFF061E0C),
            errorContainer = Color(0xFF4D1917),
            onErrorContainer = Color(0xFFFFDAD6),
            surfaceBright = Color(0xFF2C2C2E),
            surfaceDim = Color(0xFF000000),
        )
    }
}
