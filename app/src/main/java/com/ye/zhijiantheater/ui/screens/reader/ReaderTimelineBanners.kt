package com.ye.zhijiantheater.ui.screens.reader

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillSize
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillTone
import com.ye.zhijiantheater.ui.designsystem.glass.GlassSectionHeader
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.theaterOpticalGlass

@Composable
internal fun EditingLastUserBanner(onCancel: () -> Unit) {
    val palette = LocalTheaterPalette.current
    Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
        Row(
            modifier = Modifier
                .theaterOpticalGlass(
                    shape = CircleShape,
                    fill = palette.bgTop.copy(alpha = 0.69f),
                    borderColor = palette.accent.copy(alpha = 0.42f),
                    topGlint = palette.topGlint,
                )
                .padding(start = 12.dp, end = 4.dp, top = 3.dp, bottom = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.EditNote,
                contentDescription = null,
                tint = palette.dialogue,
                modifier = Modifier.size(15.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "正在改写上一句 · 发送后旧回复自动收进备选版本",
                color = palette.inkSecondary,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Box(
                modifier = Modifier
                    .padding(start = 2.dp)
                    .size(26.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onCancel),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "取消改写",
                    tint = palette.muted,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

@Composable
internal fun OfflineVaultBanner(canEnterStandalone: Boolean, onEnterStandalone: () -> Unit) {
    Column {
        GlassSectionHeader("离线只读剧场 · 本地小说金库", subtitle =
            if (canEnterStandalone) null else "请先连接 Mac 导出中转 Key 以启用手机独立续写")
        if (canEnterStandalone) GlassPill("进入手机独立模式", onEnterStandalone,
            tone = GlassPillTone.Accent, size = GlassPillSize.Compact)
    }
}

@Composable
internal fun StandaloneReadonlyBanner(onOpenNewSession: () -> Unit, onExitStandalone: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            GlassSectionHeader("手机独立模式 · 正在浏览同步章节")
            Text("直接发消息或点右侧，自动承接存档开启本机独立新局", color = LocalTheaterPalette.current.inkSecondary,
                fontSize = 12.sp)
        }
        Column {
            GlassPill("开本机新局", onOpenNewSession, tone = GlassPillTone.Accent, size = GlassPillSize.Compact)
            GlassPill("退出独立", onExitStandalone, size = GlassPillSize.Compact)
        }
    }
}

@Composable
internal fun DesktopReadonlyBanner(onOpenNewSession: () -> Unit) {
    val palette = LocalTheaterPalette.current
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = palette.surface.copy(alpha = 0.549f),
        border = BorderStroke(1.dp, palette.cardBorderActive.copy(alpha = 0.267f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "正在浏览电脑端剧场章节",
                    color = palette.dialogue,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = "直接发消息或点右侧，自动承接最新存档开启流式新局",
                    color = palette.inkSecondary,
                    fontSize = 11.5.sp,
                )
            }
            Spacer(Modifier.width(8.dp))
            Surface(
                shape = CircleShape,
                color = palette.accent,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(onClick = onOpenNewSession),
            ) {
                Text(
                    text = "开新局",
                    color = palette.inkOnAccent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@Composable
internal fun LoadOlderHistoryPill(
    loadedCount: Int,
    totalCount: Int,
    isLoading: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalTheaterPalette.current
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Surface(
            shape = CircleShape,
            color = palette.bgTop.copy(alpha = 0.533f),
            border = BorderStroke(0.8.dp, palette.hairline),
            modifier = Modifier
                .clip(CircleShape)
                .clickable(enabled = !isLoading, onClick = onClick),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        color = palette.dialogue,
                        strokeWidth = 1.6.dp,
                        modifier = Modifier.size(13.dp),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.History,
                        contentDescription = null,
                        tint = palette.dialogue,
                        modifier = Modifier.size(14.dp),
                    )
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (isLoading) "正在展开更早章节…" else "展开更早历史（当前 $loadedCount / 共 $totalCount 条）",
                    color = palette.inkSecondary,
                    fontSize = 11.5.sp,
                )
            }
        }
    }
}

@Composable
internal fun SessionHealthAdviceBanner(
    level: String,
    text: String,
    onNewSession: () -> Unit,
) {
    val palette = LocalTheaterPalette.current
    val isHot = level == "hot"
    val tone = if (isHot) palette.hot else palette.warn
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = palette.bgTop.copy(alpha = 0.588f),
        border = BorderStroke(0.8.dp, tone.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.WarningAmber,
                contentDescription = null,
                tint = tone,
                modifier = Modifier.size(17.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = text,
                color = palette.inkSecondary,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Surface(
                shape = CircleShape,
                color = tone.copy(alpha = 0.22f),
                border = BorderStroke(0.7.dp, tone.copy(alpha = 0.55f)),
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(onClick = onNewSession),
            ) {
                Text(
                    text = "存档开新",
                    color = palette.dialogue,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }
    }
}
