package com.ye.zhijiantheater.ui.screens.reader

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.model.*
import com.ye.zhijiantheater.ui.SheetState
import com.ye.zhijiantheater.ui.TreasuryTab
import com.ye.zhijiantheater.ui.components.BackdropVeilLogic
import com.ye.zhijiantheater.ui.components.resolveEffectiveFontSizeSp
import com.ye.zhijiantheater.ui.designsystem.glass.*
import com.ye.zhijiantheater.ui.screens.sheets.AtmospherePicker
import com.ye.zhijiantheater.ui.screens.sheets.TypographySlider
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.TheaterAtmosphere
import kotlin.math.roundToInt

internal data class ReaderSettingsState(
    val theater: TheaterResponse,
    val typography: LocalTypographyStyle,
    val atmosphere: TheaterAtmosphere,
    val eyecare: Boolean,
    val loreCount: Int,
    val exporting: Boolean,
)

internal data class ReaderSettingsActions(
    val open: (SheetState) -> Unit,
    val switch: (UnifiedSession) -> Unit,
    val newSession: () -> Unit,
    val export: () -> Unit,
    val change: (TheaterPrefChange) -> Unit,
    val setSize: (Float) -> Unit,
    val setLineHeight: (Float) -> Unit,
    val setAtmosphere: (TheaterAtmosphere) -> Unit,
    val setEyecare: (Boolean) -> Unit,
    val peek: () -> Unit,
)

@Composable
internal fun ReaderSettingsSubpanel(
    tab: ReaderSettingsTab, state: ReaderSettingsState, actions: ReaderSettingsActions,
    previewOpacity: MutableState<Float?>, modifier: Modifier = Modifier,
) {
    val p = LocalTheaterPalette.current
    val maxPanelHeight = (LocalConfiguration.current.screenHeightDp * 0.46f).dp.coerceIn(160.dp, 340.dp)
    Column(modifier.fillMaxWidth().heightIn(max = maxPanelHeight)) {
        Column(
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false)
                .verticalScroll(key(tab) { rememberScrollState() })
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (tab) {
                ReaderSettingsTab.TOC -> ReaderContents(state, actions)
                ReaderSettingsTab.DOSSIER -> ReaderDossier(state, actions)
                ReaderSettingsTab.TYPOGRAPHY -> ReaderTypography(state, actions)
                ReaderSettingsTab.MOOD -> ReaderMood(state, actions, previewOpacity)
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = p.hairline)
    }
}

@Composable
private fun ReaderContents(state: ReaderSettingsState, actions: ReaderSettingsActions) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GlassPill("封卷 / 开新卷", actions.newSession, Modifier.weight(1f), leadingIcon = Icons.Rounded.AddCircleOutline)
        GlassPill("导出手稿", actions.export, Modifier.weight(1f), enabled = !state.exporting, leadingIcon = Icons.Rounded.IosShare)
    }
    TheaterSheetChoiceGroup(
        title = "章节切换",
        items = state.theater.sessions.map { chapter ->
            val current = chapter.id == state.theater.activeSessionId
            TheaterSheetChoiceItem(
                label = chapter.title.ifBlank { "未命名章节" },
                selected = current,
                badge = if (current) "当前" else null,
                onClick = { actions.switch(chapter) },
            )
        },
    )
}

@Composable
private fun ReaderDossier(state: ReaderSettingsState, actions: ReaderSettingsActions) {
    val p = LocalTheaterPalette.current
    val theater = state.theater
    val moment = theater.moment
    val cast = listOf(theater.heroineName, theater.playerName) + moment?.cast.orEmpty().map { it.name }
    val clues = moment?.echoes.orEmpty().filterNot { it.resolved }
    val clue = clues.firstOrNull()?.let { "${clues.size} 条 · ${it.title}" } ?: "暂无未兑现伏笔"
    GroupedInsetSection(header = "此刻档案", cornerRadius = 18.dp) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GlassBadge("此刻停点", strong = true)
            Text(
                moment?.stopPoint.orEmpty().ifBlank { "等待新一幕展开" },
                color = p.ink,
                fontSize = 14.sp,
                fontStyle = FontStyle.Normal,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        GroupedInsetDivider(startInset = 14.dp, endInset = 14.dp)
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                "人物 · " + cast.filter(String::isNotBlank).joinToString("、"),
                color = p.inkSecondary,
                fontSize = 13.sp,
                fontStyle = FontStyle.Normal,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "世界书 ${state.loreCount} 条 · 伏笔 $clue",
                color = p.muted,
                fontSize = 12.sp,
                fontStyle = FontStyle.Normal,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    GlassPill(
        "打开完整档案", { actions.open(SheetState.BookDossier()) }, Modifier.fillMaxWidth(),
        tone = GlassPillTone.Accent, leadingIcon = Icons.Rounded.AutoStories,
    )
}

@Composable
private fun ReaderTypography(state: ReaderSettingsState, actions: ReaderSettingsActions) {
    val p = LocalTheaterPalette.current
    val prefs = state.theater.prefs
    val size = resolveEffectiveFontSizeSp(prefs.fontSize, state.typography)
    val line = state.typography.lineHeightMultiplier
    GroupedInsetSection(cornerRadius = 18.dp) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TypographySlider(
                "字号", "$size sp", size, 13f..22f, steps = 17,
                onChange = { actions.setSize((it * 2).roundToInt() / 2f) },
            )
            GroupedInsetDivider(startInset = 0.dp, endInset = 0.dp)
            TypographySlider(
                "行距", "$line 倍", line, 1.5f..2.15f, steps = 12,
                onChange = { actions.setLineHeight((it * 20).roundToInt() / 20f) },
            )
        }
    }
    TheaterSheetSegmentedRow(
        title = "字体", items = listOf(FontFamilyPreset.Serif, FontFamilyPreset.Sans),
        selected = FontFamilyPreset.fromId(prefs.fontFamily),
        label = { if (it == FontFamilyPreset.Serif) "衬线" else "无衬线" },
        onSelect = { actions.change(TheaterPrefChange.Family(it)) },
    )
    val selectedLayout = LayoutMode.fromId(prefs.layoutMode)
    TheaterSheetSegmentedRow(
        title = "版式", items = listOf(LayoutMode.Bubble, LayoutMode.Book),
        selected = selectedLayout,
        label = { if (it == LayoutMode.Book) "书页" else "气泡" },
        icon = { if (it == LayoutMode.Book) Icons.AutoMirrored.Rounded.MenuBook else Icons.Rounded.ChatBubbleOutline },
        onSelect = { actions.change(TheaterPrefChange.Layout(it)) },
    )
    if (selectedLayout == LayoutMode.Bubble) {
        TheaterSheetSegmentedRow(
            title = "气泡", items = BubbleStyle.entries,
            selected = BubbleStyle.fromId(prefs.bubbleStyle),
            label = {
                when (it) {
                    BubbleStyle.CRYSTAL -> "全透"
                    BubbleStyle.FROSTED -> "柔雾"
                    BubbleStyle.SOLID -> "实底"
                }
            },
            onSelect = { actions.change(TheaterPrefChange.Bubbles(it)) },
        )
    }
    GroupedInsetSection(cornerRadius = 18.dp) {
        GlassToggleRow(
            "对白高亮", "", prefs.dialogueAccent, { actions.change(TheaterPrefChange.Dialogue(it)) },
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
        )
    }
    GlassPill("更多排版设置", { actions.open(SheetState.Typography) }, Modifier.fillMaxWidth())
}

@Composable
private fun ReaderMood(state: ReaderSettingsState, actions: ReaderSettingsActions, previewOpacity: MutableState<Float?>) {
    val prefs = state.theater.prefs
    val enabled = prefs.bgEnabled || state.theater.bgEnabled
    val fitMode = BgFitMode.fromId(prefs.bgFit)
    val selectedFit = if (fitMode == BgFitMode.Frame) BgFitMode.Frame else BgFitMode.Cover
    var liveFocus by remember(prefs.bgFocusX) { mutableFloatStateOf(prefs.bgFocusX.coerceIn(0, 100).toFloat()) }
    GroupedInsetSection(cornerRadius = 18.dp) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            AtmospherePicker(state.atmosphere, actions.setAtmosphere)
        }
    }
    GroupedInsetSection(cornerRadius = 18.dp) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)) {
            GlassToggleRow("电影底图", "", enabled, { actions.change(TheaterPrefChange.Backdrop(it)) })
            if (enabled) {
                val opacity = BackdropVeilLogic.clampOpacity(previewOpacity.value ?: prefs.bgOpacity)
                DisposableEffect(previewOpacity) { onDispose { previewOpacity.value = null } }
                TypographySlider(
                    "底图通透度", "${(opacity * 100).roundToInt()}%", opacity,
                    BackdropVeilLogic.MIN_OPACITY..BackdropVeilLogic.MAX_OPACITY,
                    onChange = { previewOpacity.value = (it * 100).roundToInt() / 100f },
                onFinished = {
                    previewOpacity.value?.let { actions.change(TheaterPrefChange.Opacity(it)) }
                    previewOpacity.value = null
                },
            )
            TheaterSheetSegmentedRow(
                title = "构图",
                items = listOf(BgFitMode.Cover, BgFitMode.Frame),
                selected = selectedFit,
                label = BgFitMode::label,
                onSelect = { actions.change(TheaterPrefChange.Fit(it)) },
            )
            if (selectedFit == BgFitMode.Cover) {
                TypographySlider(
                    "画面焦点", "${liveFocus.roundToInt()}%", liveFocus, 0f..100f,
                    onChange = { liveFocus = it.roundToInt().toFloat() },
                    onFinished = {
                        val next = liveFocus.roundToInt()
                        if (next != prefs.bgFocusX) actions.change(TheaterPrefChange.Focus(next))
                    },
                )
            }
        }
            GroupedInsetDivider(startInset = 0.dp, endInset = 0.dp)
            GlassToggleRow("深夜柔光", "", prefs.nightDim, { actions.change(TheaterPrefChange.Night(it)) })
            GroupedInsetDivider(startInset = 0.dp, endInset = 0.dp)
            GlassToggleRow("暖色护眼", "", state.eyecare, actions.setEyecare)
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GlassPill(
            "纯享赏图", actions.peek, Modifier.weight(1f),
            enabled = enabled && state.theater.bgImageUrl.isNotBlank(),
            leadingIcon = Icons.Rounded.Visibility,
        )
        GlassPill(
            "换底图 / 图库", { actions.open(SheetState.Treasury(TreasuryTab.SCENES)) }, Modifier.weight(1f),
            tone = GlassPillTone.Accent, leadingIcon = Icons.Rounded.PhotoLibrary,
        )
    }
}
