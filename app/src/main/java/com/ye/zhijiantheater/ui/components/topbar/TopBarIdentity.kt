package com.ye.zhijiantheater.ui.components.topbar

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.ui.components.PortraitAvatar
import com.ye.zhijiantheater.ui.designsystem.glass.GlassBadge
import com.ye.zhijiantheater.ui.designsystem.glass.pressScale
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

@Composable
internal fun TbIdentityCluster(state: TheaterTopBarState, onAction: (TopBarAction) -> Unit, modifier: Modifier = Modifier) {
    val heroineName = state.heroineName
    val heroineAvatarUrl = state.heroineAvatarUrl
    val playerAvatarUrl = state.playerAvatarUrl
    val hasBg = state.hasBg
    val healthLevel = state.healthLevel
    val openDossier: () -> Unit = { onAction(TopBarAction.OpenDossier) }
    val stage = tbParseStage(state.stageShort)
    val date = tbCompactDate(state.storyDate)

    val palette = LocalTheaterPalette.current
    val textShadow = if (hasBg) palette.textShadow else null
    val hasPlayer = playerAvatarUrl.isNotBlank()

    Row(
        modifier = modifier
            .pressScale(onClick = openDossier, pressedScale = 0.975f)
            .clip(RoundedCornerShape(22.dp))
            .padding(end = 4.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 双人叠影头像组：女主在前，玩家在右后方微叠
        Box(
            modifier = Modifier
                .width(if (hasPlayer) 48.dp else 38.dp)
                .height(40.dp)
        ) {
            if (hasPlayer) {
                PortraitAvatar(
                    imageUrl = playerAvatarUrl,
                    contentDescription = "我",
                    size = 23.dp,
                    accentRim = false,
                    modifier = Modifier.align(Alignment.BottomEnd),
                )
            }
            PortraitAvatar(
                imageUrl = heroineAvatarUrl,
                contentDescription = heroineName.ifBlank { null },
                size = 38.dp,
                accentRim = true,
                modifier = Modifier.align(Alignment.CenterStart),
            )
        }

        Spacer(Modifier.width(7.dp))

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = heroineName.ifBlank { "载入中…" },
                    style = TextStyle(
                        color = palette.ink,
                        fontSize = 15.5.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.2.sp,
                        shadow = textShadow,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(5.dp))
                if (stage.badge != null) {
                    GlassBadge(text = stage.badge)
                } else {
                    TbAmberDot()
                }
                if (healthLevel == "warn" || healthLevel == "hot") {
                    Spacer(Modifier.width(4.dp))
                    TbHealthPulseDot(isHot = healthLevel == "hot")
                }
            }

            if (stage.title.isNotBlank() || date.isNotBlank()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (stage.title.isNotBlank()) {
                        Text(
                            text = stage.title,
                            style = TextStyle(
                                color = palette.inkSecondary,
                                fontSize = 11.sp,
                                lineHeight = 14.sp,
                                fontWeight = FontWeight.Medium,
                                shadow = textShadow,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    if (stage.title.isNotBlank() && date.isNotBlank()) {
                        Text(
                            text = "·",
                            style = TextStyle(
                                color = palette.muted,
                                fontSize = 11.sp,
                                lineHeight = 14.sp,
                                shadow = textShadow,
                            ),
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 3.dp),
                        )
                    }
                    if (date.isNotBlank()) {
                        Text(
                            text = date,
                            style = TextStyle(
                                color = palette.dialogue.copy(alpha = 0.90f),
                                fontSize = 11.sp,
                                lineHeight = 14.sp,
                                fontWeight = FontWeight.Medium,
                                letterSpacing = 0.1.sp,
                                shadow = textShadow,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 68.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TbHealthPulseDot(isHot: Boolean) {
    val palette = LocalTheaterPalette.current
    val pulse = rememberInfiniteTransition(label = "healthPulse")
    val alphaState = pulse.animateFloat(
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "healthDotAlpha",
    )
    val dotColor = if (isHot) palette.hot else palette.warn
    Box(
        modifier = Modifier
            .size(6.dp)
            .graphicsLayer { alpha = alphaState.value }
            .clip(CircleShape)
            .background(dotColor)
    )
}

@Composable
private fun TbAmberDot() {
    val palette = LocalTheaterPalette.current
    Box(
        modifier = Modifier
            .size(6.dp)
            .shadow(4.dp, CircleShape, ambientColor = palette.accent, spotColor = palette.accent)
            .background(palette.accent, CircleShape)
    )
}

internal data class TbStage(val badge: String?, val title: String)

private val TbStageNumRegex =
    Regex("""(?i)(?:stage|阶段|第)\s*[-_#:：]?\s*(\d{1,2})\s*(?:阶段|期)?""")
private val TbStageShortRegex = Regex("""(?i)^S(\d{1,2})\b""")
private val TbFullDateRegex =
    Regex("""^\s*\d{4}\s*[-./年]\s*(\d{1,2})\s*[-./月]\s*(\d{1,2})\s*日?\s*$""")
private val TbMonthDayRegex = Regex("""(\d{1,2}\.\d{1,2})""")

internal fun tbParseStage(raw: String): TbStage {
    val s = raw.replace(Regex("""[（(][^）)]*[）)]"""), "").trim()
    if (s.isEmpty()) return TbStage(badge = null, title = "")
    val match = TbStageNumRegex.find(s) ?: TbStageShortRegex.find(s)
    val badge = match?.groupValues?.getOrNull(1)?.let { "S$it" }
    val rest = (if (match != null) s.removeRange(match.range) else s)
        .trim()
        .trim('·', '•', '|', '-', ':', '：', '/', ' ', '　', '｜')
        .trim()
    return TbStage(
        badge = badge,
        title = if (rest.isNotBlank()) rest else if (badge == null) s else "",
    )
}

internal fun tbCompactDate(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    val m = TbFullDateRegex.find(trimmed)
    if (m != null) {
        val month = m.groupValues[1].toIntOrNull()
        val day = m.groupValues[2].toIntOrNull()
        if (month != null && day != null) return "%02d.%02d".format(month, day)
    }
    val md = TbMonthDayRegex.find(trimmed)
    if (md != null) return md.groupValues[1]
    return trimmed.take(8)
}
