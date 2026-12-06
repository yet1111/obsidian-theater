package com.ye.zhijiantheater.ui.designsystem.glass

import androidx.compose.foundation.background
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.ui.Async
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.theaterOpticalGlass

private val StateCardShape: Shape = RoundedCornerShape(18.dp)
private val BannerShape: Shape = RoundedCornerShape(12.dp)
private val BannerActionShape: Shape = RoundedCornerShape(8.dp)

/**
 * `Async<T>` 统一四态渲染骨架：
 * - Idle → 轻盈留白；Loading 无旧数据 → 琥珀加载卡；Error 无旧数据 → 暗黑玻璃错误卡；
 * - Loading / Error 有旧数据 → 保留旧内容不闪屏（`isRefreshing` / `errorBanner` 透传给 content）；
 * - Success 且 `isEmpty` → [GlassEmptyState]。
 * 有数据路径的 content 包裹于 `Box(modifier)` 中，保证 `modifier` 在任一状态下语义一致。
 */
@Composable
fun <T> AsyncContent(
    state: Async<T>,
    modifier: Modifier = Modifier,
    isEmpty: (T) -> Boolean = { false },
    onRetry: (() -> Unit)? = null,
    loadingLabel: String = "正在载入…",
    emptyTitle: String = "暂无内容",
    emptyBody: String = "",
    content: @Composable (data: T, isRefreshing: Boolean, errorBanner: String?) -> Unit,
) {
    when (state) {
        Async.Idle -> Spacer(modifier)
        is Async.Loading -> {
            val prev = state.previous
            if (prev == null) {
                GlassLoadingCard(label = loadingLabel, modifier = modifier)
            } else {
                Box(modifier) { content(prev, true, null) }
            }
        }
        is Async.Error -> {
            val prev = state.previous
            if (prev == null) {
                GlassErrorCard(message = state.message, onRetry = onRetry, modifier = modifier)
            } else {
                Box(modifier) { content(prev, false, state.message) }
            }
        }
        is Async.Success -> {
            val data = state.data
            if (isEmpty(data)) {
                GlassEmptyState(
                    title = emptyTitle,
                    body = emptyBody,
                    modifier = modifier,
                    actionLabel = onRetry?.let { "重新加载" },
                    onAction = onRetry,
                )
            } else {
                Box(modifier) { content(data, false, null) }
            }
        }
    }
}

@Composable
private fun GlassLoadingCard(label: String, modifier: Modifier = Modifier) {
    val p = LocalTheaterPalette.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .glassCardSurface(shape = StateCardShape, glintInset = 20.dp)
            .padding(horizontal = 18.dp, vertical = 22.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator(
            color = p.accent,
            trackColor = p.accentSoft,
            strokeWidth = 2.dp,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(12.dp))
        Text(label, color = p.inkSecondary, fontSize = 13.sp, fontStyle = FontStyle.Normal)
    }
}

@Composable
private fun GlassErrorCard(message: String, onRetry: (() -> Unit)?, modifier: Modifier = Modifier) {
    val p = LocalTheaterPalette.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .glassCardSurface(shape = StateCardShape, glintInset = 20.dp)
            .padding(horizontal = 22.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .background(p.danger.copy(alpha = 0.12f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = p.danger, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.height(12.dp))
        Text("载入失败", color = p.ink, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, fontStyle = FontStyle.Normal)
        Spacer(Modifier.height(6.dp))
        Text(
            text = message,
            color = p.inkSecondary,
            fontSize = 12.5.sp,
            lineHeight = 19.sp,
            fontStyle = FontStyle.Normal,
            textAlign = TextAlign.Center,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
        )
        if (onRetry != null) {
            Spacer(Modifier.height(14.dp))
            GlassPill(label = "重试", onClick = onRetry, tone = GlassPillTone.Accent)
        }
    }
}

/** 轻量行内提示条：展示 `errorBanner`（危险红）或离线提示（温和琥珀）。 */
@Composable
fun GlassInlineBanner(
    message: String,
    modifier: Modifier = Modifier,
    isError: Boolean = true,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val p = LocalTheaterPalette.current
    val tone = if (isError) p.danger else p.warn
    Row(
        modifier = modifier
            .fillMaxWidth()
            .theaterOpticalGlass(
                shape = BannerShape,
                fill = tone.copy(alpha = 0.10f),
                borderColor = tone.copy(alpha = 0.32f),
                topGlint = Color.Transparent,
            )
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = if (isError) Icons.Rounded.ErrorOutline else Icons.Rounded.Info,
            contentDescription = null,
            tint = tone,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = message,
            color = p.ink,
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
            fontStyle = FontStyle.Normal,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.width(8.dp))
            Text(
                text = actionLabel,
                color = p.accent,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                fontStyle = FontStyle.Normal,
                maxLines = 1,
                modifier = Modifier
                    .pressScale(onClick = onAction)
                    .clip(BannerActionShape)
                    .padding(horizontal = 6.dp, vertical = 3.dp),
            )
        }
    }
}
