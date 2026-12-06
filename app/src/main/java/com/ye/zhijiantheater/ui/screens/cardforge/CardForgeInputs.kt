package com.ye.zhijiantheater.ui.screens.cardforge

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.ui.CardForgeBusyTask
import com.ye.zhijiantheater.ui.CardForgeStep
import com.ye.zhijiantheater.ui.designsystem.glass.GlassIconCircleButton
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillSize
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillTone
import com.ye.zhijiantheater.ui.designsystem.glass.glassCardSurface
import com.ye.zhijiantheater.ui.designsystem.glass.glassPanelSurface
import com.ye.zhijiantheater.ui.designsystem.glass.pressScale
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

private val FieldShape: Shape = RoundedCornerShape(14.dp)
private val BannerShape: Shape = RoundedCornerShape(14.dp)
private val StepShape: Shape = RoundedCornerShape(12.dp)

@Composable
internal fun ForgeStepIndicator(
    current: CardForgeStep,
    unlocked: Set<CardForgeStep>,
    busy: Boolean,
    onSelect: (CardForgeStep) -> Unit,
) {
    val p = LocalTheaterPalette.current
    val trackBg = p.ink.copy(alpha = if (p.isDark) 0.14f else 0.08f)
    val thumbBg = if (p.isDark) p.elev else p.card
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(StepShape)
            .background(trackBg, StepShape)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        CardForgeStep.entries.forEachIndexed { index, step ->
            val selected = step == current
            val enabled = !busy && step in unlocked
            Box(
                modifier = Modifier
                    .weight(1f)
                    .alpha(if (step in unlocked) 1f else 0.40f)
                    .pressScale(onClick = { onSelect(step) }, enabled = enabled, pressedScale = 0.96f)
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (selected) thumbBg else p.cardFill.copy(alpha = 0f))
                    .padding(vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "${index + 1}. ${step.label}",
                    color = if (selected) p.ink else p.inkSecondary,
                    fontSize = 12.5.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    fontStyle = FontStyle.Normal,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
internal fun ForgeTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    minLines: Int = 1,
    maxLines: Int = if (minLines == 1) 1 else 6,
    serif: Boolean = false,
    enabled: Boolean = true,
) {
    val p = LocalTheaterPalette.current
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val borderColor = if (focused) p.accent.copy(alpha = 0.48f) else p.cardBorder
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        if (label.isNotBlank()) {
            Text(
                text = label,
                color = if (focused) p.dialogue else p.inkSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                fontStyle = FontStyle.Normal,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .alpha(if (enabled) 1f else 0.56f)
                .clip(FieldShape)
                .background(p.ink.copy(alpha = if (p.isDark) 0.06f else 0.045f))
                .border(if (focused) 1.dp else 0.dp, borderColor, FieldShape)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    color = p.muted.copy(alpha = 0.78f),
                    fontSize = 13.5.sp,
                    lineHeight = 20.sp,
                    fontFamily = if (serif) FontFamily.Serif else FontFamily.Default,
                    fontStyle = FontStyle.Normal,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                singleLine = maxLines == 1,
                minLines = minLines,
                maxLines = maxLines,
                interactionSource = source,
                cursorBrush = SolidColor(p.accent),
                textStyle = TextStyle(
                    color = p.ink,
                    fontSize = if (serif) 14.5.sp else 13.5.sp,
                    lineHeight = if (serif) 22.sp else 20.sp,
                    fontFamily = if (serif) FontFamily.Serif else FontFamily.Default,
                    fontStyle = FontStyle.Normal,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
internal fun ForgeRevisionBar(
    title: String,
    value: String,
    placeholder: String,
    actionLabel: String,
    enabled: Boolean,
    onValueChange: (String) -> Unit,
    onSubmit: () -> Unit,
) {
    val p = LocalTheaterPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(BannerShape)
            .background(p.card, BannerShape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            color = p.dialogue,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            fontStyle = FontStyle.Normal,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ForgeTextField(
                label = "",
                value = value,
                onValueChange = onValueChange,
                placeholder = placeholder,
                modifier = Modifier.weight(1f),
                minLines = 1,
                maxLines = 2,
                enabled = enabled,
            )
            GlassPill(
                label = actionLabel,
                onClick = onSubmit,
                enabled = enabled && value.isNotBlank(),
                tone = GlassPillTone.Accent,
                size = GlassPillSize.Compact,
                leadingIcon = Icons.Rounded.AutoFixHigh,
            )
        }
    }
}

@Composable
internal fun ForgeErrorBanner(message: String, onDismiss: (() -> Unit)? = null) {
    val p = LocalTheaterPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .glassPanelSurface(
                shape = BannerShape,
                fill = p.danger.copy(alpha = 0.14f),
                borderColor = p.danger.copy(alpha = 0.44f),
                borderWidth = 0.75.dp,
            )
            .padding(start = 12.dp, end = if (onDismiss != null) 6.dp else 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = p.danger, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            text = message,
            color = p.ink,
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
            fontStyle = FontStyle.Normal,
            modifier = Modifier.weight(1f),
        )
        if (onDismiss != null) {
            GlassIconCircleButton(Icons.Rounded.Close, "关闭提示", onDismiss, size = 28.dp, tint = p.inkSecondary)
        }
    }
}

@Composable
internal fun ForgeBusyStrip(task: CardForgeBusyTask?, onCancel: () -> Unit) {
    val p = LocalTheaterPalette.current
    AnimatedVisibility(visible = task != null) {
        if (task != null) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(2.5.dp).clip(CircleShape),
                    color = p.accent,
                    trackColor = p.accentSoft,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = task.label,
                        color = p.dialogue,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        fontStyle = FontStyle.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (task.cancellable) {
                        GlassPill(
                            label = "停止",
                            onClick = onCancel,
                            tone = GlassPillTone.Subtle,
                            size = GlassPillSize.Compact,
                            leadingIcon = Icons.Rounded.Stop,
                        )
                    }
                }
            }
        }
    }
}
