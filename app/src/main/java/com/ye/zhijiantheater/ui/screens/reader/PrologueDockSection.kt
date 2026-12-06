package com.ye.zhijiantheater.ui.screens.reader

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.prologue.PrologueChoice
import com.ye.zhijiantheater.data.prologue.PrologueStatus
import com.ye.zhijiantheater.ui.components.rememberProseMotionEnabled
import com.ye.zhijiantheater.ui.designsystem.glass.*
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.theaterOpticalGlass
import kotlinx.coroutines.delay

private val ChoiceShape = RoundedCornerShape(14.dp)
private val HandoffShape = RoundedCornerShape(18.dp)
private val StripShape = RoundedCornerShape(14.dp)
private val ChineseOrdinals = listOf("一", "二", "三", "四", "五", "六", "七", "八", "九")

@Composable
internal fun PrologueDockSection(
    status: PrologueStatus?,
    isStreaming: Boolean,
    choose: (String) -> Unit,
    connect: () -> Unit,
    restart: () -> Unit,
    back: () -> Unit,
    openCompose: () -> Unit,
    content: @Composable () -> Unit,
) {
    var composeFreely by rememberSaveable(status?.sessionId, status?.currentNodeId) { mutableStateOf(false) }
    var userCollapsed by rememberSaveable(status?.sessionId, status?.currentNodeId) { mutableStateOf(false) }
    var pendingChoiceLabel by remember(status?.sessionId) { mutableStateOf<String?>(null) }
    var awaitingReveal by remember(status?.sessionId) { mutableStateOf(isStreaming) }

    LaunchedEffect(status?.sessionId, status?.currentNodeId, isStreaming, awaitingReveal) {
        if (isStreaming) {
            awaitingReveal = true
        } else if (awaitingReveal) {
            delay(PrologueDockLogic.REVEAL_SETTLE_MS)
            userCollapsed = false
            pendingChoiceLabel = null
            awaitingReveal = false
        }
    }

    val writeFreely: () -> Unit = {
        if (status?.hasUsableModel == true) {
            composeFreely = true
            openCompose()
        } else connect()
    }
    val mode = PrologueDockLogic.resolveMode(
        status = status,
        isStreaming = isStreaming,
        awaitingReveal = awaitingReveal,
        composeFreely = composeFreely,
        userCollapsed = userCollapsed,
        pendingChoiceLabel = pendingChoiceLabel,
    )
    when (mode) {
        PrologueDockMode.FreeCompose -> {
            content()
            return
        }
        is PrologueDockMode.FreeComposeWithStrip -> {
            Column(Modifier.fillMaxWidth()) {
                if (mode.completed) {
                    PrologueReturnStrip("序章已读完 · 可直接续写", "重读序章", Icons.Rounded.Replay, !isStreaming, restart)
                } else {
                    PrologueReturnStrip("正在自由续写 · 发送前可反悔", "返回序章选项", Icons.Rounded.Replay, !isStreaming) {
                        composeFreely = false
                    }
                }
                content()
            }
            return
        }
        else -> Unit
    }

    val palette = LocalTheaterPalette.current
    val duration = if (rememberProseMotionEnabled()) 220 else 0
    Box(
        Modifier.fillMaxWidth().background(palette.bar)
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 10.dp),
    ) {
        AnimatedContent(
            targetState = mode,
            contentAlignment = Alignment.BottomCenter,
            contentKey = { target ->
                when (target) {
                    is PrologueDockMode.ChoiceDeck -> "choices:${target.nodeId}"
                    is PrologueDockMode.StreamingRibbon -> "streaming"
                    is PrologueDockMode.CollapsedBar -> "collapsed:${target.prompt}"
                    PrologueDockMode.HandoffCard -> "handoff"
                    else -> "other"
                }
            },
            transitionSpec = {
                val enter = fadeIn(tween(duration)) +
                    slideInVertically(tween(duration, easing = FastOutSlowInEasing)) { it / 5 }
                val exit = fadeOut(tween(duration)) +
                    slideOutVertically(tween(duration, easing = FastOutSlowInEasing)) { it / 4 }
                (enter togetherWith exit).using(
                    SizeTransform(clip = true) { _, _ -> tween(duration, easing = FastOutSlowInEasing) },
                )
            },
            label = "prologueDockMode",
        ) { target ->
            when (target) {
                is PrologueDockMode.StreamingRibbon -> PrologueStreamingRibbon(target.chosenLabel)
                is PrologueDockMode.CollapsedBar -> PrologueCollapsedBar(
                    prompt = target.prompt,
                    hasUsableModel = target.hasUsableModel,
                    onExpand = { userCollapsed = false },
                    onSecondary = writeFreely,
                )
                is PrologueDockMode.ChoiceDeck -> PrologueChoiceDeck(
                    deck = target,
                    onChoose = { choice ->
                        pendingChoiceLabel = choice.label
                        awaitingReveal = true
                        choose(choice.id)
                    },
                    onSecondary = writeFreely,
                    onCollapse = { userCollapsed = true },
                )
                PrologueDockMode.HandoffCard -> PrologueHandoffCard(
                    enabled = !isStreaming,
                    connect = connect,
                    restart = restart,
                    back = back,
                    collapse = { userCollapsed = true },
                )
                else -> Unit
            }
        }
    }
}

@Composable
private fun PrologueStreamingRibbon(chosenLabel: String?) {
    val p = LocalTheaterPalette.current
    val pulse = rememberInfiniteTransition(label = "prologueRibbonPulse")
    val dotAlpha by pulse.animateFloat(
        initialValue = 0.28f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(620), RepeatMode.Reverse),
        label = "prologueRibbonDot",
    )
    Row(
        Modifier.fillMaxWidth()
            .glassPanelSurface(StripShape, fill = p.surfaceGlass, topGlint = p.topGlint.copy(alpha = 0.35f), glintInset = 14.dp)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(6.dp)
                .graphicsLayer { alpha = dotAlpha }
                .clip(CircleShape)
                .background(p.accent),
        )
        Spacer(Modifier.width(9.dp))
        Text(
            text = if (chosenLabel.isNullOrBlank()) "正在翻开这一页…" else "已选「$chosenLabel」 · 剧情展开中…",
            color = p.inkSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            fontStyle = FontStyle.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PrologueCollapsedBar(
    prompt: String,
    hasUsableModel: Boolean,
    onExpand: () -> Unit,
    onSecondary: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        GlassPill(
            label = prompt,
            onClick = onExpand,
            modifier = Modifier.weight(1f),
            tone = GlassPillTone.Accent,
            size = GlassPillSize.Regular,
            leadingIcon = Icons.Rounded.ExpandLess,
        )
        GlassPill(
            label = if (hasUsableModel) "自己写" else "接入模型",
            onClick = onSecondary,
            tone = GlassPillTone.Subtle,
            size = GlassPillSize.Regular,
            leadingIcon = if (hasUsableModel) Icons.Rounded.EditNote else Icons.Rounded.Key,
        )
    }
}

@Composable
private fun PrologueReturnStrip(hint: String, actionLabel: String, icon: ImageVector, enabled: Boolean, onAction: () -> Unit) {
    val p = LocalTheaterPalette.current
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            .glassPanelSurface(StripShape, fill = p.surfaceGlass, topGlint = p.topGlint.copy(alpha = 0f), glintInset = 14.dp)
            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(hint, color = p.muted, fontSize = 11.5.sp, fontStyle = FontStyle.Normal, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        GlassPill(actionLabel, onAction, enabled = enabled, tone = GlassPillTone.Subtle, size = GlassPillSize.Compact,
            leadingIcon = icon)
    }
}

@Composable
private fun PrologueChoiceDeck(
    deck: PrologueDockMode.ChoiceDeck,
    onChoose: (PrologueChoice) -> Unit,
    onSecondary: () -> Unit,
    onCollapse: () -> Unit,
) {
    val p = LocalTheaterPalette.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 2.dp, bottom = 1.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(5.dp).clip(CircleShape).background(p.accent.copy(alpha = 0.85f)))
            Spacer(Modifier.width(7.dp))
            Text(
                text = deck.stepLabel,
                color = p.accent.copy(alpha = 0.9f),
                fontSize = 11.sp,
                letterSpacing = 1.sp,
                fontWeight = FontWeight.Medium,
                fontStyle = FontStyle.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            GlassPill(
                label = if (deck.hasUsableModel) "自己写" else "接入模型",
                onClick = onSecondary,
                tone = GlassPillTone.Subtle,
                size = GlassPillSize.Compact,
                leadingIcon = if (deck.hasUsableModel) Icons.Rounded.EditNote else Icons.Rounded.Key,
            )
            Spacer(Modifier.width(6.dp))
            GlassIconCircleButton(
                icon = Icons.Rounded.ExpandMore,
                contentDescription = "收起选项",
                onClick = onCollapse,
                size = 28.dp,
                tint = p.muted,
            )
        }
        deck.choices.forEachIndexed { index, choice ->
            PrologueChoiceCard(ChineseOrdinals.getOrElse(index) { "${index + 1}" }, choice) {
                onChoose(choice)
            }
        }
    }
}

@Composable
private fun PrologueChoiceCard(ordinal: String, choice: PrologueChoice, onClick: () -> Unit) {
    val p = LocalTheaterPalette.current
    Row(
        Modifier.fillMaxWidth()
            .pressScale(onClick = onClick, pressedScale = 0.98f)
            .theaterOpticalGlass(
                ChoiceShape,
                fill = p.cardFill,
                borderColor = p.cardBorder,
                topGlint = p.topGlint.copy(alpha = p.topGlint.alpha * 0.7f),
                glintInset = 14.dp,
            )
            .padding(start = 11.dp, end = 9.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(24.dp)
                .background(p.accent.copy(alpha = 0.12f), CircleShape)
                .border(0.8.dp, p.cardBorderActive.copy(alpha = 0.5f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(ordinal, color = p.dialogue, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, fontStyle = FontStyle.Normal)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(choice.label, color = p.ink, fontSize = 13.5.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium,
                fontStyle = FontStyle.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (choice.playerText.isNotBlank()) {
                Text(choice.playerText, color = p.muted, fontSize = 11.sp, lineHeight = 15.sp, fontStyle = FontStyle.Normal,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.width(6.dp))
        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = p.muted.copy(alpha = 0.78f), modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun PrologueHandoffCard(enabled: Boolean, connect: () -> Unit, restart: () -> Unit, back: () -> Unit, collapse: () -> Unit) {
    val p = LocalTheaterPalette.current
    Column(
        Modifier.fillMaxWidth()
            .glassCardSurface(shape = HandoffShape, glintInset = 22.dp)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Box(
                    Modifier.width(36.dp).height(1.5.dp).background(
                        Brush.horizontalGradient(listOf(
                            p.accent.copy(alpha = 0f), p.accent.copy(alpha = 0.85f), p.accent.copy(alpha = 0f),
                        )),
                        CircleShape,
                    ),
                )
                Spacer(Modifier.height(8.dp))
                Text("序章落定", color = p.accent.copy(alpha = 0.85f), fontSize = 10.5.sp, letterSpacing = 1.4.sp,
                    fontWeight = FontWeight.Medium, fontStyle = FontStyle.Normal)
            }
            GlassIconCircleButton(
                icon = Icons.Rounded.ExpandMore,
                contentDescription = "收起卡片",
                onClick = collapse,
                size = 28.dp,
                tint = p.muted,
            )
        }
        Spacer(Modifier.height(3.dp))
        Text("这一页，交给你续写", color = p.ink, fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.3.sp, fontStyle = FontStyle.Normal)
        Spacer(Modifier.height(5.dp))
        Text(
            "接上你的 AI 模型，原封不动从此刻继续；密钥仅存本机，对话直连厂商。",
            color = p.inkSecondary, fontSize = 12.sp, lineHeight = 18.sp, fontStyle = FontStyle.Normal,
        )
        Spacer(Modifier.height(12.dp))
        GlassPill("接入我的模型，续写这一页", connect, Modifier.fillMaxWidth(), enabled = enabled,
            tone = GlassPillTone.Accent, size = GlassPillSize.Prominent, leadingIcon = Icons.Rounded.AutoAwesome)
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)) {
            GlassPill("重读序章 · 换个选择", restart, enabled = enabled, tone = GlassPillTone.Subtle,
                size = GlassPillSize.Compact, leadingIcon = Icons.Rounded.Replay)
            GlassPill("返回书架", back, tone = GlassPillTone.Subtle, size = GlassPillSize.Compact,
                leadingIcon = Icons.AutoMirrored.Rounded.MenuBook)
        }
    }
}
