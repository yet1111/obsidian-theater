package com.ye.zhijiantheater.ui.screens.reader

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.model.SendReceipt
import com.ye.zhijiantheater.data.model.SendReceiptStatus
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

@Composable
internal fun SendReceiptFooter(
    receipt: SendReceipt,
    hasBg: Boolean,
    onRetry: (String) -> Unit,
    onVerify: (String) -> Unit,
    onRetryWithChannel: (String) -> Unit,
) {
    val palette = LocalTheaterPalette.current
    val textShadow = if (hasBg) palette.textShadow else null
    val isBackgroundRunning = receipt.status == SendReceiptStatus.NEEDS_VERIFICATION &&
        receipt.errorDetail.contains("续写")
    val (label, color, action) = when (receipt.status) {
        SendReceiptStatus.SENDING -> Triple("发送中…", palette.muted, null)
        SendReceiptStatus.ACCEPTED -> Triple("已送达", palette.ok.copy(alpha = 0.85f), null)
        SendReceiptStatus.FAILED_RETRYABLE -> Triple(
            "未送达 · 点此重发",
            palette.danger,
            { onRetry(receipt.requestId) },
        )
        SendReceiptStatus.NEEDS_VERIFICATION -> if (isBackgroundRunning) {
            Triple(
                "后台续写中 · 完成后自动同步",
                palette.dialogue,
                { onVerify(receipt.requestId) },
            )
        } else {
            Triple(
                "连接曾中断 · 点此刷新状态",
                palette.warn,
                { onVerify(receipt.requestId) },
            )
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(
            modifier = Modifier
                .padding(top = 4.dp, end = 4.dp)
                .let { m -> if (action != null) m.clip(CircleShape).clickable(onClick = action) else m }
                .padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (action != null) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = null,
                    tint = color,
                    modifier = Modifier.size(12.dp),
                )
                Spacer(Modifier.width(3.dp))
            }
            Text(
                text = label,
                style = TextStyle(color = color, fontSize = 10.5.sp, fontWeight = FontWeight.Medium, shadow = textShadow),
            )
        }
        val canSwitchChannel = receipt.status == SendReceiptStatus.FAILED_RETRYABLE ||
            (receipt.status == SendReceiptStatus.NEEDS_VERIFICATION && !isBackgroundRunning)
        if (canSwitchChannel) {
            Surface(
                shape = CircleShape,
                color = palette.bgTop.copy(alpha = 0.549f),
                border = BorderStroke(0.7.dp, palette.accent.copy(alpha = 0.45f)),
                modifier = Modifier
                    .padding(top = 4.dp, end = 4.dp)
                    .clip(CircleShape)
                    .clickable { onRetryWithChannel(receipt.requestId) },
            ) {
                Text(
                    text = "换通道重试",
                    style = TextStyle(color = palette.dialogue, fontSize = 10.5.sp, fontWeight = FontWeight.Medium),
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
    }
}

@Composable
internal fun OrphanSendReceiptCard(
    receipt: SendReceipt,
    onRetry: () -> Unit,
    onVerify: () -> Unit,
    onRetryWithChannel: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalTheaterPalette.current
    val isRetryable = receipt.status == SendReceiptStatus.FAILED_RETRYABLE
    val isRunning = !isRetryable && receipt.errorDetail.contains("续写")
    val accent = when {
        isRetryable -> palette.danger
        isRunning -> palette.dialogue
        else -> palette.warn
    }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = palette.bgTop.copy(alpha = 0.604f),
        border = BorderStroke(0.8.dp, accent.copy(alpha = 0.42f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = when {
                        isRetryable -> "消息未送达"
                        isRunning && receipt.sessionId.startsWith("local_") -> "本机仍在续写 · 完成后自动更新"
                        isRunning -> "Mac 后台仍在续写 · 完成后自动同步"
                        else -> "连接曾中断 · 待确认送达状态"
                    },
                    color = accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "忽略",
                    color = palette.muted,
                    fontSize = 11.5.sp,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(onClick = onDismiss)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = receipt.text.ifBlank { "重写上一轮（生成未完成）" },
                color = palette.inkSecondary,
                fontSize = 12.5.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (receipt.errorDetail.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = receipt.errorDetail,
                    color = accent.copy(alpha = 0.92f),
                    fontSize = 11.5.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(
                    shape = CircleShape,
                    color = accent.copy(alpha = 0.20f),
                    border = BorderStroke(0.8.dp, accent.copy(alpha = 0.50f)),
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(onClick = if (isRetryable) onRetry else onVerify),
                ) {
                    Text(
                        text = if (isRetryable) "重新发送" else "立即刷新状态",
                        color = palette.ink,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                    )
                }
                if (!isRunning) {
                    Surface(
                        shape = CircleShape,
                        color = palette.bgTop.copy(alpha = 0.549f),
                        border = BorderStroke(0.8.dp, palette.accent.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(onClick = onRetryWithChannel),
                    ) {
                        Text(
                            text = "换通道重试",
                            color = palette.dialogue,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        )
                    }
                }
            }
        }
    }
}
