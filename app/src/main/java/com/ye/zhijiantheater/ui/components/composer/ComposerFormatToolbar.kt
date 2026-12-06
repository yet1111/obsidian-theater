package com.ye.zhijiantheater.ui.components.composer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.contentDescription as semanticsDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillTone
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterGlassDialog
import com.ye.zhijiantheater.ui.designsystem.glass.pressScale
import com.ye.zhijiantheater.ui.designsystem.glass.theaterOutlinedTextFieldColors
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import kotlinx.coroutines.delay

@Composable
internal fun TypingFormatToolbar(
    phrases: List<String>,
    armedPhrase: String?,
    onInsertQuotes: () -> Unit,
    onInsertParens: () -> Unit,
    onInsertPhrase: (String) -> Unit,
    onArmPhrase: (String) -> Unit,
    onRemovePhrase: (String) -> Unit,
    onAddPhrase: () -> Unit,
) {
    val palette = LocalTheaterPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(30.dp)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FormatChip(label = "“”", emphasized = true, onClick = onInsertQuotes, contentDescription = "插入对白引号")
        FormatChip(label = "（）", emphasized = true, onClick = onInsertParens, contentDescription = "插入动作括号")
        if (phrases.isNotEmpty()) {
            Box(
                Modifier
                    .padding(horizontal = 1.dp)
                    .width(0.6.dp)
                    .height(14.dp)
                    .background(palette.hairline)
            )
        }
        phrases.forEach { phrase ->
            val armed = phrase == armedPhrase
            FormatChip(
                label = if (armed) "× 移除「$phrase」" else phrase,
                danger = armed,
                onClick = { if (armed) onRemovePhrase(phrase) else onInsertPhrase(phrase) },
                onLongClick = { onArmPhrase(phrase) },
                contentDescription = if (armed) "确认移除动作短语 $phrase" else "插入动作 $phrase",
            )
        }
        FormatChip(label = "+", emphasized = false, onClick = onAddPhrase, contentDescription = "添加常用动作")
    }
}

@Composable
private fun FormatChip(
    label: String,
    onClick: () -> Unit,
    contentDescription: String,
    emphasized: Boolean = false,
    danger: Boolean = false,
    onLongClick: (() -> Unit)? = null,
) {
    val palette = LocalTheaterPalette.current
    val shape = RoundedCornerShape(50)
    val fill = when {
        danger -> palette.danger.copy(alpha = 0.24f)
        emphasized -> palette.bgAlpha(0.76f)
        else -> palette.bgAlpha(0.68f)
    }
    val rim = when {
        danger -> palette.danger.copy(alpha = 0.6f)
        emphasized -> palette.cardBorderActive
        else -> palette.cardBorder
    }
    Box(
        modifier = Modifier
            .height(26.dp)
            .semantics { semanticsDescription = contentDescription }
            .pressScale(onClick = onClick, pressedScale = 0.9f, onLongClick = onLongClick)
            .clip(shape)
            .background(fill)
            .border(0.6.dp, rim, shape)
            .padding(horizontal = if (emphasized) 12.dp else 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = when {
                danger -> palette.danger
                emphasized -> palette.dialogue
                else -> palette.ink.copy(alpha = 0.9f)
            },
            fontSize = if (emphasized) 14.sp else 12.sp,
            fontWeight = if (emphasized || danger) FontWeight.SemiBold else FontWeight.Normal,
            fontStyle = FontStyle.Normal,
            maxLines = 1,
        )
    }
}

@Composable
internal fun AddActionPhraseDialog(
    existing: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val palette = LocalTheaterPalette.current
    var text by remember { mutableStateOf("") }
    val clean = text.trim().trim('（', '）', '(', ')').trim()
    val duplicate = clean.isNotEmpty() && existing.any { it == clean }
    val canSave = clean.isNotEmpty() && !duplicate && existing.size < 12
    val inputFocus = remember { FocusRequester() }
    TheaterGlassDialog(
        title = "添加常用动作",
        subtitle = "输入时点一下即可插入「（动作）」，长按短语可移除",
        onDismiss = onDismiss,
        imeAware = true,
        footer = {
            GlassPill("取消", onDismiss, tone = GlassPillTone.Subtle)
            GlassPill("添加", { onConfirm(clean) }, enabled = canSave, tone = GlassPillTone.Accent)
        },
    ) {
        LaunchedEffect(inputFocus) {
            delay(80)
            runCatching { inputFocus.requestFocus() }
        }
        OutlinedTextField(
            value = text,
            onValueChange = { text = it.take(24) },
            singleLine = true,
            textStyle = LocalTextStyle.current.copy(fontStyle = FontStyle.Normal),
            placeholder = { Text("例如：揉了揉她的头发", fontSize = 13.sp, fontStyle = FontStyle.Normal) },
            supportingText = {
                Text(
                    text = when {
                        duplicate -> "已经有这个短语了"
                        existing.size >= 12 -> "最多保留 12 个常用动作，长按旧短语可移除"
                        else -> "${clean.length}/24"
                    },
                    color = if (duplicate || existing.size >= 12) palette.warn else palette.muted,
                    fontSize = 11.sp,
                    fontStyle = FontStyle.Normal,
                )
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (canSave) onConfirm(clean) }),
            shape = RoundedCornerShape(14.dp),
            colors = theaterOutlinedTextFieldColors(),
            modifier = Modifier.fillMaxWidth().focusRequester(inputFocus),
        )
    }
}
