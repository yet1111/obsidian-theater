package com.ye.zhijiantheater.ui.screens.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.ye.zhijiantheater.data.model.SceneItem
import com.ye.zhijiantheater.data.model.MessageVariant
import com.ye.zhijiantheater.data.model.TheaterMessage
import com.ye.zhijiantheater.data.model.FontFamilyPreset
import com.ye.zhijiantheater.data.model.LayoutMode
import com.ye.zhijiantheater.ui.components.composer.FloatingScrollBottomButton
import com.ye.zhijiantheater.ui.components.ProseStyle
import com.ye.zhijiantheater.ui.components.TypographyStylePreset
import com.ye.zhijiantheater.ui.components.rememberProseStyle
import com.ye.zhijiantheater.ui.components.resolveEffectiveFontSizeSp
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.TheaterAtmosphere
import com.ye.zhijiantheater.ui.theme.ZhijianTheaterTheme

private fun previewMessage(
    book: Boolean = false,
    player: Boolean = false,
    text: String = if (player) "我把灯拧亮了一点。" else "雨停了。\n\n“听，屋檐还在滴水。”",
): ReaderMessageState {
    val message = TheaterMessage(
        id = "preview",
        role = if (player) "user" else "assistant",
        text = text,
        time = "21:08",
        activeVariantId = "a",
        variants = listOf(MessageVariant(id = "a", text = text), MessageVariant(id = "b", text = "风停了。")),
    )
    return ReaderMessageState(
        msg = message,
        name = if (player) "我" else "阿遥",
        style = ReaderStyle(ProseStyle(16f, FontFamily.Serif, true, false, 1.78f, 11f, book), ""),
        isHighlighted = false,
        isSearchTarget = false,
    )
}

@Preview(name = "她的气泡", widthDp = 360, showBackground = true, backgroundColor = 0xFF14110E)
@Composable
private fun HeroineBubblePreview() {
    ZhijianTheaterTheme { HeroineMessageBubble(previewMessage(), {}) }
}

@Preview(name = "书卷正文", widthDp = 360, showBackground = true, backgroundColor = 0xFF14110E)
@Composable
private fun BookEntryPreview() {
    ZhijianTheaterTheme { BookHeroineEntry(previewMessage(book = true), {}) }
}

@Preview(name = "我的气泡", widthDp = 360, showBackground = true, backgroundColor = 0xFF14110E)
@Composable
private fun PlayerBubblePreview() {
    ZhijianTheaterTheme { PlayerMessageBubble(previewMessage(player = true), {}) }
}

@Preview(name = "版本切换", widthDp = 320, showBackground = true, backgroundColor = 0xFF14110E)
@Composable
private fun VariantFooterPreview() {
    ZhijianTheaterTheme { VariantSwipeFooter(previewMessage().msg, { "预览" }, false, {}, {}) }
}

@Composable
internal fun RichProseSample(style: ProseStyle, includePlayer: Boolean = false) {
    val readerStyle = ReaderStyle(style, "")
    val heroine = previewMessage(text = "雨落在B座3楼的窗沿。她合上书，望向对面的灯。\n\n“你也听见了？”\n\n（她侧耳等了片刻。）\n\n---\n\n> 明晚八点，老地方见。")
        .copy(style = readerStyle)
    val paper = if (style.hasBg) Modifier else Modifier.background(LocalTheaterPalette.current.bg)
    Column(paper.padding(horizontal = style.pageMargin.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(if (style.isBookMode) 0.dp else 14.dp)) {
        if (style.isBookMode) BookHeroineEntry(heroine, {}) else HeroineMessageBubble(heroine, {})
        if (includePlayer) {
            val player = previewMessage(player = true, text = "我收好信。\n\n“好，我等你。”").copy(style = readerStyle)
            if (style.isBookMode) BookPlayerEntry(player, {}) else PlayerMessageBubble(player, {})
        }
    }
}

@Composable
private fun PresetPageSample(preset: TypographyStylePreset) {
    val local = preset.localStyle
    val style = rememberProseStyle(
        fontSizeSp = resolveEffectiveFontSizeSp(null, local),
        fontFamily = if (preset.fontFamily == FontFamilyPreset.Serif) FontFamily.Serif else FontFamily.SansSerif,
        dialogueAccent = true, hasBg = false, lineHeightMultiplier = local.lineHeightMultiplier,
        paragraphSpacingDp = local.paragraphSpacingDp, isBookMode = preset.layoutMode == LayoutMode.Book, local = local,
    )
    RichProseSample(style, includePlayer = true)
}

@Preview(name = "精装书卷 · 信笺与回信", widthDp = 360, showBackground = true)
@Composable
private fun FineBookPagePreview() {
    ZhijianTheaterTheme { PresetPageSample(TypographyStylePreset.FINE_BOOK) }
}

@Preview(name = "剧场气泡 · 双人对白", widthDp = 360, showBackground = true)
@Composable
private fun BubbleRichProsePreview() {
    ZhijianTheaterTheme { PresetPageSample(TypographyStylePreset.THEATER_GLASS) }
}

@Preview(name = "暮蓝夜雨 · 旁白去框留痕", widthDp = 360, showBackground = true)
@Composable
private fun QuoteNarrationLightTracePreview() {
    ZhijianTheaterTheme(atmosphere = TheaterAtmosphere.PURE_DARK) {
        val text = "> 她转过头，视线扫过腿边那块沙发垫，脑子里下意识冒出个实在念头——明早还要退房赶去都江堰。\n\n" +
            "“纸巾够不着……”\n\n" +
            "（伸手接过纸巾，指尖轻轻擦过他手背。）\n\n" +
            "> 她仰起脸看他，眼神亮晶晶的，带着几分明目张胆的赖皮。左手无名指上那枚钻戒在台灯下闪过一点碎光。\n\n" +
            "“先递两张纸给我垫着，浴室那个大浴缸放水慢，顺手先把热水拧开。”\n\n" +
            "> 窗外的雨还没停。"
        Column(Modifier.fillMaxWidth().background(LocalTheaterPalette.current.bg).padding(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            HeroineMessageBubble(previewMessage(text = text), {})
            PlayerMessageBubble(previewMessage(player = true, text = "(轻叹了口气) “先去放水吧。”"), {})
            BookHeroineEntry(previewMessage(book = true, text = text), {})
        }
    }
}

@Preview(name = "版本滑动 · 边缘提示", widthDp = 320, showBackground = true)
@Composable
private fun VariantSwipeEdgeStatesPreview() {
    ZhijianTheaterTheme {
        val original = previewMessage().msg
        val msg = original.copy(activeVariantId = "b", variants = original.variants + MessageVariant(id = "c"))
        val middle = VariantSwipeLogic.resolveCapabilities(msg, eligible = true, busy = false)
        val end = VariantSwipeLogic.resolveCapabilities(msg.copy(activeVariantId = "c"), eligible = true, busy = false)
        Column(
            Modifier.fillMaxWidth().background(LocalTheaterPalette.current.bg).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            VariantSwipeEdgePill(VariantSwipeLogic.computeState(64f, middle, 64f, 92f, 48f), middle)
            VariantSwipeEdgePill(VariantSwipeLogic.computeState(-40f, middle, 64f, 92f, 48f), middle, Modifier.align(Alignment.End))
            VariantSwipeEdgePill(VariantSwipeLogic.computeState(-92f, end, 64f, 92f, 48f), end, Modifier.align(Alignment.End))
        }
    }
}

@Preview(name = "影院剧照与回底按钮", widthDp = 380, showBackground = true)
@Composable
private fun CinemaSceneAndFabPreview() {
    ZhijianTheaterTheme {
        val dusk = SceneItem(id = "dusk", caption = "山间落日", fullUrl = "dusk")
        val ridge = SceneItem(id = "ridge", caption = "循山脊而行", thumbUrl = "ridge")
        Column(
            Modifier.fillMaxWidth().background(LocalTheaterPalette.current.bg).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LinkedSceneStrip(listOf(dusk), { it }, {})
            LinkedSceneStrip(listOf(dusk, ridge), { it }, {})
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FloatingScrollBottomButton(onClick = {})
                FloatingScrollBottomButton(onClick = {}, hasStreamingUpdate = true)
            }
        }
    }
}
