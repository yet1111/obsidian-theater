package com.ye.zhijiantheater.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

internal const val MAX_RENDERED_MD_BLOCKS = 260

sealed interface MarkdownBlock {
    data object Divider : MarkdownBlock
    data class Heading(val level: Int, val text: String) : MarkdownBlock
    data class Quote(val text: String) : MarkdownBlock
    data class Bullet(val text: String) : MarkdownBlock
    data class Paragraph(val text: String) : MarkdownBlock
}

fun parseMarkdownBlocks(markdown: String): Pair<List<MarkdownBlock>, Boolean> {
    val lines = markdown.replace("\r\n", "\n").replace('\r', '\n').split("\n")
    val out = ArrayList<MarkdownBlock>(minOf(lines.size, MAX_RENDERED_MD_BLOCKS))
    val paraBuf = StringBuilder()
    var truncated = false

    fun flushPara() {
        if (paraBuf.isNotEmpty()) {
            if (out.size < MAX_RENDERED_MD_BLOCKS) {
                out.add(MarkdownBlock.Paragraph(paraBuf.toString().trim()))
            } else {
                truncated = true
            }
            paraBuf.setLength(0)
        }
    }

    fun addBlock(block: MarkdownBlock) {
        flushPara()
        if (out.size < MAX_RENDERED_MD_BLOCKS) out.add(block) else truncated = true
    }

    for (rawLine in lines) {
        if (out.size >= MAX_RENDERED_MD_BLOCKS) {
            if (rawLine.isNotBlank()) truncated = true
            continue
        }
        val trimmed = rawLine.trim()
        when {
            trimmed.isEmpty() -> flushPara()
            trimmed == "---" || trimmed == "***" -> {
                addBlock(MarkdownBlock.Divider)
            }
            trimmed.startsWith("### ") -> {
                addBlock(MarkdownBlock.Heading(3, trimmed.removePrefix("### ").trim()))
            }
            trimmed.startsWith("## ") -> {
                addBlock(MarkdownBlock.Heading(2, trimmed.removePrefix("## ").trim()))
            }
            trimmed.startsWith("# ") -> {
                addBlock(MarkdownBlock.Heading(1, trimmed.removePrefix("# ").trim()))
            }
            trimmed.startsWith(">") -> {
                addBlock(MarkdownBlock.Quote(trimmed.removePrefix(">").trim()))
            }
            trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("• ") -> {
                addBlock(MarkdownBlock.Bullet(trimmed.drop(2).trim()))
            }
            else -> {
                if (paraBuf.isNotEmpty()) paraBuf.append('\n')
                paraBuf.append(trimmed)
            }
        }
    }
    flushPara()
    return out to truncated
}

@Composable
fun MarkdownDocumentBody(markdown: String) {
    val palette = LocalTheaterPalette.current
    val (blocks, truncated) = remember(markdown) { parseMarkdownBlocks(markdown) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEach { block ->
            when (block) {
                MarkdownBlock.Divider -> {
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 4.dp),
                        thickness = 0.6.dp,
                        color = palette.hairline,
                    )
                }
                is MarkdownBlock.Heading -> {
                    if (block.level == 2) Spacer(Modifier.height(2.dp))
                    val size = when (block.level) {
                        1 -> 16.sp
                        2 -> 15.sp
                        else -> 14.sp
                    }
                    val color = if (block.level == 1) palette.ink else palette.dialogue
                    Text(
                        text = parseInlineBold(block.text, color),
                        color = color,
                        fontSize = size,
                        fontWeight = FontWeight.SemiBold,
                        fontStyle = FontStyle.Normal,
                        lineHeight = (size.value + 7f).sp,
                    )
                }
                is MarkdownBlock.Quote -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.quoteCardFill)
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .width(2.5.dp)
                                .height(18.dp)
                                .clip(CircleShape)
                                .background(palette.quoteCardBorder)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = parseInlineBold(block.text, palette.ink),
                            color = palette.inkSecondary,
                            fontSize = 13.sp,
                            lineHeight = 20.sp,
                            fontStyle = FontStyle.Normal,
                        )
                    }
                }
                is MarkdownBlock.Bullet -> {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "•",
                            color = palette.accent,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            fontStyle = FontStyle.Normal,
                            modifier = Modifier.padding(end = 7.dp, top = 1.dp),
                        )
                        Text(
                            text = parseInlineBold(block.text, palette.ink),
                            color = palette.narration,
                            fontSize = 13.5.sp,
                            lineHeight = 22.sp,
                            fontStyle = FontStyle.Normal,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                is MarkdownBlock.Paragraph -> {
                    Text(
                        text = parseInlineBold(block.text, palette.ink),
                        color = palette.narration,
                        fontSize = 13.8.sp,
                        lineHeight = 23.sp,
                        fontStyle = FontStyle.Normal,
                    )
                }
            }
        }
        if (truncated) {
            Text(
                text = "正文较长，已展示前 $MAX_RENDERED_MD_BLOCKS 个段落；点下方「复制」可获取完整原文。",
                color = palette.muted,
                fontSize = 11.5.sp,
                fontStyle = FontStyle.Normal,
            )
        }
    }
}

fun parseInlineBold(text: String, boldColor: Color): AnnotatedString {
    val clean = text.replace("`", "")
    return buildAnnotatedString {
        var idx = 0
        while (idx < clean.length) {
            val start = clean.indexOf("**", idx)
            if (start < 0) {
                append(clean.substring(idx))
                break
            }
            if (start > idx) append(clean.substring(idx, start))
            val end = clean.indexOf("**", start + 2)
            if (end < 0) {
                append(clean.substring(start + 2))
                break
            }
            withStyle(SpanStyle(color = boldColor, fontWeight = FontWeight.SemiBold, fontStyle = FontStyle.Normal)) {
                append(clean.substring(start + 2, end))
            }
            idx = end + 2
        }
    }
}

