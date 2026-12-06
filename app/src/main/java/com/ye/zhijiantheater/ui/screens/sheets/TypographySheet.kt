package com.ye.zhijiantheater.ui.screens.sheets

import com.ye.zhijiantheater.ui.theme.TheaterAtmosphere
import com.ye.zhijiantheater.ui.theme.tones
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.model.LocalTypographyStyle
import com.ye.zhijiantheater.data.model.StoryTimePeriod
import com.ye.zhijiantheater.data.model.TheaterPrefs
import com.ye.zhijiantheater.data.model.BgFitMode
import com.ye.zhijiantheater.data.model.FontFamilyPreset
import com.ye.zhijiantheater.data.model.FontSizePreset
import com.ye.zhijiantheater.data.model.LayoutMode
import com.ye.zhijiantheater.data.model.TheaterPrefChange
import com.ye.zhijiantheater.ui.components.BackdropVeilLogic
import com.ye.zhijiantheater.ui.components.CinemaBackdropLayer
import com.ye.zhijiantheater.ui.components.TypographyStylePreset
import com.ye.zhijiantheater.ui.components.resolveEffectiveFontSizeSp
import com.ye.zhijiantheater.ui.screens.reader.RichProseSample
import com.ye.zhijiantheater.ui.components.rememberProseStyle
import com.ye.zhijiantheater.ui.designsystem.glass.*
import com.ye.zhijiantheater.ui.theme.BubbleStyle
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.TheaterFonts
import java.util.Locale
import kotlin.math.roundToInt

data class TypographySheetState(
    val prefs: TheaterPrefs?,
    val backdropUrl: String,
    val typography: LocalTypographyStyle,
    val storyTimeTintEnabled: Boolean,
    val storyTimePeriod: StoryTimePeriod,
    val atmosphere: TheaterAtmosphere = TheaterAtmosphere.PURE_LIGHT,
    val showTypingToolbar: Boolean = false,
    val actionMotionEnabled: Boolean = true,
)

data class TypographySheetAction(
    val change: (TheaterPrefChange) -> Unit,
    val updateLocalTypography: (Float?, Float?) -> Unit,
    val updateLocalTypographyStyle: ((LocalTypographyStyle) -> LocalTypographyStyle) -> Unit,
    val applyTypographyPreset: (TypographyStylePreset) -> Unit,
    val resetLocalTypography: () -> Unit,
    val togglePeekMode: (Boolean) -> Unit,
    val toggleStoryTimeTint: (Boolean) -> Unit,
    val setAtmosphere: (TheaterAtmosphere) -> Unit = {},
    val toggleTypingToolbar: (Boolean) -> Unit = {},
    val toggleActionMotion: (Boolean) -> Unit = {},
)

@Composable
internal fun TypographySheetContent(state: TypographySheetState, actions: TypographySheetAction,
    globalPreferences: @Composable () -> Unit = {}) {
    val palette = LocalTheaterPalette.current
    val prefs = state.prefs
    GlassSheetScaffold(title = "排版与电影底图", modifier = Modifier.imePadding()) {
        Spacer(Modifier.height(12.dp))
        // 所见即所得预览置顶：预设、色盘、版式与滑块的反馈都落在同一视线焦点
        val backdrop = prefs?.let { rememberBackdropPreview(it, state.backdropUrl) }
        ProsePreview(state, if (prefs != null && backdrop != null) {
            prefs.copy(bgOpacity = backdrop.liveOpacity.floatValue, bgFocusX = backdrop.liveFocus.floatValue.toInt())
        } else TheaterPrefs())
        TypographyPresetPicker(state, actions.applyTypographyPreset)
        Spacer(Modifier.height(8.dp))
        AtmospherePicker(state.atmosphere, actions.setAtmosphere)
        if (prefs != null && backdrop != null) {
            RemoteTypography(state, prefs, actions, backdrop)
        } else {
            Text("等待电脑端同步", color = palette.muted, fontStyle = FontStyle.Normal)
        }
        LocalTypography(state, actions)
        if (prefs != null) {
            GlassToggleRow("对白高亮", "弯引号对白自动提亮，旁白柔和退后", prefs.dialogueAccent, {
                actions.change(TheaterPrefChange.Dialogue(it))
            })
            GlassToggleRow("23:00 深夜柔和降亮", "23 点至次日 6 点自动降低画面刺眼度", prefs.nightDim, {
                actions.change(TheaterPrefChange.Night(it))
            })
            GlassToggleRow("显示 (( )) 场外导演指令", "默认隐藏场外指令以保持小说阅读沉浸感", prefs.showOoc, {
                actions.change(TheaterPrefChange.Ooc(it))
            })
        }
        GlassToggleRow(
            title = "动作微光动效",
            subtitle = "写动作时亮起侧光笔锋与落笔拂光，翻看时随视线微亮（默认开启）",
            checked = state.actionMotionEnabled,
            onCheckedChange = actions.toggleActionMotion,
        )
        GlassToggleRow(
            title = "打字快捷动作条",
            subtitle = "键盘弹出时在输入框上方浮现引号与常用动作（默认隐藏）",
            checked = state.showTypingToolbar,
            onCheckedChange = actions.toggleTypingToolbar,
        )
        GlassToggleRow(
            title = "剧情时段微色温",
            subtitle = if (state.storyTimeTintEnabled) "已开启 · 当前感应：${state.storyTimePeriod.label}微光"
                else "随存档时间段极轻微调玻璃高光色温（默认关闭）",
            checked = state.storyTimeTintEnabled,
            onCheckedChange = actions.toggleStoryTimeTint,
        )
        Spacer(Modifier.height(18.dp))
        globalPreferences()
    }
}

@Composable
internal fun AtmospherePicker(
    selected: TheaterAtmosphere,
    select: (TheaterAtmosphere) -> Unit,
    showHeader: Boolean = true,
) {
    val p = LocalTheaterPalette.current
    if (showHeader) GlassSectionHeader("外观")
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        TheaterAtmosphere.entries.forEach { atmosphere ->
            val active = atmosphere == selected
            val tone = atmosphere.tones
            val cardShape = RoundedCornerShape(12.dp)
            val innerShape = RoundedCornerShape(6.dp)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .pressScale(onClick = { select(atmosphere) }, pressedScale = 0.96f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(4f / 3f)
                        .clip(cardShape)
                        .background(atmosphere.swatchBg, cardShape)
                        .border(
                            width = if (active) 2.dp else 0.8.dp,
                            color = if (active) p.accent else p.hairline,
                            shape = cardShape,
                        )
                        .padding(8.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Box(Modifier.width(26.dp).height(5.dp).clip(CircleShape).background(tone.ink.copy(alpha = 0.78f)))
                    Column(
                        modifier = Modifier.fillMaxWidth().clip(innerShape).background(tone.card, innerShape).padding(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Box(Modifier.fillMaxWidth(0.75f).height(4.dp).clip(CircleShape).background(tone.ink.copy(alpha = 0.65f)))
                        Box(Modifier.fillMaxWidth(0.45f).height(4.dp).clip(CircleShape).background(tone.muted.copy(alpha = 0.55f)))
                    }
                }
                Text(
                    text = atmosphere.label,
                    color = if (active) p.ink else p.muted,
                    fontSize = 12.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    fontStyle = FontStyle.Normal,
                )
            }
        }
    }
    Text(
        selected.subtitle, color = p.muted, fontSize = 12.sp,
        fontStyle = FontStyle.Normal, modifier = Modifier.padding(top = 8.dp),
    )
}

/** 底图通透度/焦点的拖动中实时值：由顶部预览卡片与下方滑块共享。 */
private class BackdropPreview(
    val opacity: Float,
    val focus: Float,
    val liveOpacity: MutableFloatState,
    val liveFocus: MutableFloatState,
)

@Composable
private fun rememberBackdropPreview(prefs: TheaterPrefs, backdropUrl: String): BackdropPreview {
    val opacity = BackdropVeilLogic.clampOpacity(prefs.bgOpacity)
    val focus = prefs.bgFocusX.coerceIn(0, 100).toFloat()
    return remember(opacity, focus, backdropUrl) {
        BackdropPreview(opacity, focus, mutableFloatStateOf(opacity), mutableFloatStateOf(focus))
    }
}

@Composable
private fun RemoteTypography(
    state: TypographySheetState,
    prefs: TheaterPrefs,
    actions: TypographySheetAction,
    backdrop: BackdropPreview,
) {
    val opacity = backdrop.opacity
    val focus = backdrop.focus
    var previewOpacity by backdrop.liveOpacity
    var previewFocus by backdrop.liveFocus

    GlassSectionHeader("阅读版式（双端同步）")
    PresetRow(LayoutMode.entries, LayoutMode.fromId(prefs.layoutMode), LayoutMode::label) {
        actions.change(TheaterPrefChange.Layout(it))
    }
    GlassSectionHeader("气泡光学质感")
    PresetRow(BubbleStyle.entries, BubbleStyle.fromId(prefs.bubbleStyle), BubbleStyle::label) {
        actions.change(TheaterPrefChange.Bubbles(it))
    }
    GlassToggleRow("超清电影底图", "按屏幕原生分辨率呈现（支持 2K 原图直出），无高斯模糊", prefs.bgEnabled, {
        actions.change(TheaterPrefChange.Backdrop(it))
    })
    if (prefs.bgEnabled) {
        TypographySlider(
            "底图通透度", "${(previewOpacity * 100).roundToInt()}%", previewOpacity,
            BackdropVeilLogic.MIN_OPACITY..BackdropVeilLogic.MAX_OPACITY,
            onChange = {
                val next = (it * 100).roundToInt() / 100f
                if (next != previewOpacity) previewOpacity = next
            },
            onFinished = { if (previewOpacity != opacity) actions.change(TheaterPrefChange.Opacity(previewOpacity)) },
        )
        GlassSectionHeader("构图比例")
        val fit = BgFitMode.fromId(prefs.bgFit)
        PresetRow(BgFitMode.entries, fit, BgFitMode::label) { actions.change(TheaterPrefChange.Fit(it)) }
        if (fit != BgFitMode.Frame) {
            TypographySlider(
                "铺满水平焦点", "${previewFocus.toInt()}%", previewFocus, 0f..100f,
                onChange = {
                    val next = it.roundToInt().toFloat()
                    if (next != previewFocus) previewFocus = next
                },
                onFinished = { if (previewFocus != focus) actions.change(TheaterPrefChange.Focus(previewFocus.toInt())) },
            )
        }
        GlassPill(
            label = "进入纯享赏图模式",
            onClick = { actions.togglePeekMode(true) },
            modifier = Modifier.fillMaxWidth(),
            leadingIcon = Icons.Rounded.Visibility,
        )
    }
    GlassSectionHeader("字号与字体")
    PresetRow(FontSizePreset.entries, FontSizePreset.fromId(prefs.fontSize).takeIf { state.typography.fontSizeOverrideSp == null },
        FontSizePreset::label) {
        actions.change(TheaterPrefChange.Size(it))
    }
    Spacer(Modifier.height(8.dp))
    PresetRow(FontFamilyPreset.entries, FontFamilyPreset.fromId(prefs.fontFamily), FontFamilyPreset::label) {
        actions.change(TheaterPrefChange.Family(it))
    }
}

@Composable
private fun ProsePreview(state: TypographySheetState, prefs: TheaterPrefs) {
    val fontSize = resolveEffectiveFontSizeSp(prefs.fontSize, state.typography)
    val hasBg = prefs.bgEnabled && state.backdropUrl.isNotBlank()
    val serif = FontFamilyPreset.fromId(prefs.fontFamily) == FontFamilyPreset.Serif
    val style = rememberProseStyle(
        fontSize, if (serif) TheaterFonts.serif else TheaterFonts.sans, prefs.dialogueAccent, hasBg,
        state.typography.lineHeightMultiplier, state.typography.paragraphSpacingDp,
        LayoutMode.fromId(prefs.layoutMode) == LayoutMode.Book, state.typography,
    )
    val shape = RoundedCornerShape(16.dp)
    Box(Modifier.fillMaxWidth().clip(shape)) {
        if (hasBg) {
            CinemaBackdropLayer(
                state.backdropUrl, true, prefs.bgOpacity, prefs.bgFit, prefs.bgFocusX,
                isPeekMode = false, nightDim = false, modifier = Modifier.matchParentSize(),
            )
        }
        RichProseSample(style)
    }
}

@Composable
private fun <T> PresetRow(entries: List<T>, selected: T?, label: (T) -> String, select: (T) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        entries.forEach {
            GlassPill(label(it), selected = it == selected, onClick = { if (it != selected) select(it) }, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun TypographyPresetPicker(state: TypographySheetState, select: (TypographyStylePreset) -> Unit) {
    GlassSectionHeader("一键风格预设")
    val selected = TypographyStylePreset.entries.firstOrNull { it.matches(state.prefs, state.typography) }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TypographyStylePreset.entries.forEach {
            GlassPill(it.label, selected = it == selected, onClick = { select(it) })
        }
    }
    selected?.let { Text(it.subtitle, color = LocalTheaterPalette.current.muted, fontSize = 12.sp, fontStyle = FontStyle.Normal) }
}

@Composable
private fun LocalTypography(state: TypographySheetState, actions: TypographySheetAction) {
    val typo = state.typography
    Spacer(Modifier.height(14.dp))
    GlassSectionHeader(
        title = "本小说精细排版",
        trailingText = "恢复默认",
        onTrailingClick = actions.resetLocalTypography,
    )
    val size = resolveEffectiveFontSizeSp(state.prefs?.fontSize, typo)
    val sizeLabel = String.format(Locale.US, "%.1f sp", size) + if (typo.fontSizeOverrideSp == null) " · 同步预设" else ""
    TypographySlider("字号精细调节", sizeLabel, size, 13f..22f, steps = 17, onChange = { value ->
        actions.updateLocalTypographyStyle { it.copy(fontSizeOverrideSp = (value * 2).roundToInt() / 2f) }
    })
    TypographySlider("左右页边距", "${typo.horizontalPaddingDp.roundToInt()} dp", typo.horizontalPaddingDp,
        10f..28f, steps = 17, onChange = { value ->
            actions.updateLocalTypographyStyle { it.copy(horizontalPaddingDp = value.roundToInt().toFloat()) }
        })
    GlassToggleRow("首行两字缩进", "旁白段首留出两字宽度", typo.firstLineIndent, { checked ->
        actions.updateLocalTypographyStyle { it.copy(firstLineIndent = checked) }
    })
    GlassToggleRow("中英自动微间距", "汉字与相邻英文、数字之间稍留呼吸", typo.cjkLatinSpacing, { checked ->
        actions.updateLocalTypographyStyle { it.copy(cjkLatinSpacing = checked) }
    })
    val line = typo.lineHeightMultiplier.takeIf(Float::isFinite)?.coerceIn(1.50f, 2.15f) ?: 1.78f
    val gap = typo.paragraphSpacingDp.takeIf(Float::isFinite)?.coerceIn(6f, 22f) ?: 11f
    TypographySlider("正文行距", String.format(Locale.US, "%.2fx", line), line, 1.50f..2.15f, steps = 12, onChange = {
        val next = (it * 20f).roundToInt() / 20f
        if (next != line) actions.updateLocalTypography(next, null)
    })
    TypographySlider("段落留白", "${gap.roundToInt()} dp", gap, 6f..22f, steps = 15, onChange = {
        val next = it.roundToInt().toFloat()
        if (next != gap) actions.updateLocalTypography(null, next)
    })
}

@Composable
internal fun TypographySlider(
    label: String,
    formatted: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    onChange: (Float) -> Unit,
    onFinished: (() -> Unit)? = null,
) {
    TheaterLabeledSlider(
        label = label,
        formatted = formatted,
        value = value,
        range = range,
        onChange = onChange,
        steps = steps,
        onFinished = onFinished,
    )
}
