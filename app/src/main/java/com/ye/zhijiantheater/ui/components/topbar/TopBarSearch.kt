package com.ye.zhijiantheater.ui.components.topbar

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.designsystem.glass.*

@Composable
internal fun TbFloatingSearchBar(
    query: String,
    matchCount: Int,
    matchCursor: Int,
    onQueryChange: (String) -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
) {
    val palette = LocalTheaterPalette.current
    val glint = palette.topGlint
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val shape = RoundedCornerShape(22.dp)

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .height(40.dp)
                .shadow(10.dp, shape, ambientColor = palette.bgAlpha(0.5f), spotColor = palette.bgBottom)
                .clip(shape)
                .background(palette.bgAlpha(0.761f))
                .border(0.8.dp, palette.accent.copy(alpha = 0.45f), shape)
                .drawWithContent {
                    drawContent()
                    val r = 20.dp.toPx()
                    val endX = size.width - r
                    if (endX > r) {
                        drawLine(
                            brush = Brush.horizontalGradient(
                                listOf(Color.Transparent, glint, Color.Transparent),
                                startX = r,
                                endX = endX,
                            ),
                            start = Offset(r, 1.2f),
                            end = Offset(endX, 1.2f),
                            strokeWidth = 1.2f,
                            cap = StrokeCap.Round,
                        )
                    }
                }
                .padding(start = 12.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = null,
                tint = palette.accent,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = TextStyle(color = palette.ink, fontSize = 14.sp),
                cursorBrush = SolidColor(palette.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focusRequester),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) {
                            Text(
                                text = "搜索本局关键词、人名或台词…",
                                color = palette.muted,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        inner()
                    }
                },
            )
            if (query.isNotBlank()) {
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (matchCount > 0) "${matchCursor + 1}/$matchCount" else "0/0",
                    color = if (matchCount > 0) palette.dialogue else palette.muted,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
                if (matchCount > 1) {
                    GlassIconCircleButton(Icons.Rounded.KeyboardArrowUp, "上一处", onPrev)
                    GlassIconCircleButton(Icons.Rounded.KeyboardArrowDown, "下一处", onNext)
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        GlassIconCircleButton(
            icon = Icons.Rounded.Close,
            contentDescription = "退出搜索",
            onClick = {
                focusManager.clearFocus()
                onClose()
            },
            size = 38.dp,
        )
    }
}

@Composable
internal fun TbWaterlineHairline(
    ratio: Float,
    level: String,
    modifier: Modifier = Modifier,
) {
    if (level != "warm" && level != "hot") return
    val palette = LocalTheaterPalette.current
    val isHot = level == "hot"
    val fraction by animateFloatAsState(
        targetValue = ratio.coerceIn(0.7f, 1f),
        animationSpec = tween(durationMillis = 700),
        label = "waterlineFraction",
    )
    val breath: State<Float>? = if (isHot) {
        rememberInfiniteTransition(label = "waterlineBreath").animateFloat(
            initialValue = 0.42f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1500), RepeatMode.Reverse),
            label = "waterlineBreathAlpha",
        )
    } else {
        null
    }
    val lineColor = if (isHot) palette.hot else palette.accent.copy(alpha = 0.72f)
    val thickness = if (isHot) 1.5.dp else 1.dp

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(thickness)
            .graphicsLayer { alpha = breath?.value ?: 1f },
    ) {
        val w = size.width * fraction
        if (w <= 1f) return@Canvas
        val y = size.height / 2f
        drawLine(
            brush = Brush.horizontalGradient(
                0f to lineColor.copy(alpha = 0f),
                0.16f to lineColor.copy(alpha = lineColor.alpha * 0.85f),
                0.92f to lineColor,
                1f to lineColor.copy(alpha = lineColor.alpha * 0.35f),
                startX = 0f,
                endX = w,
            ),
            start = Offset(0f, y),
            end = Offset(w, y),
            strokeWidth = size.height,
            cap = StrokeCap.Round,
        )
    }
}
