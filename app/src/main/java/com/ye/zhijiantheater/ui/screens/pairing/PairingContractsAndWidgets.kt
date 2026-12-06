package com.ye.zhijiantheater.ui.screens.pairing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.ui.ConnectionState
import com.ye.zhijiantheater.ui.RelayState
import com.ye.zhijiantheater.ui.components.RelayModelFormatLogic
import com.ye.zhijiantheater.ui.designsystem.glass.*
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

sealed interface PairingAction {
    data class Connect(val url: String, val accessKey: String, val keyFromSavedConfig: Boolean = false) : PairingAction
    data object ReprobeUsb : PairingAction
    data object EnterLocal : PairingAction
    data object Back : PairingAction
}

@Composable
internal fun PairingTopBar(backLabel: String, onBack: () -> Unit) {
    val p = LocalTheaterPalette.current
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlassIconCircleButton(Icons.AutoMirrored.Rounded.ArrowBack, backLabel, onBack)
        Spacer(Modifier.width(6.dp))
        GlassPill(backLabel, onBack, size = GlassPillSize.Compact)
        Spacer(Modifier.weight(1f))
        Text("连接与接口设置", color = p.muted, fontSize = 12.5.sp)
    }
}

@Composable
internal fun PairingTransportCards(connection: ConnectionState, onUrl: (String) -> Unit, onReprobe: () -> Unit) {
    val mdns = connection.mdnsGateway
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PairingTransportCard(
            title = "USB 极速直连",
            detail = if (connection.usbReachable) "已就绪 · 0 延迟" else "点击重探 8788",
            ready = connection.usbReachable,
            modifier = Modifier.weight(1f),
            onClick = { onUrl("http://127.0.0.1:8788"); onReprobe() },
        )
        PairingTransportCard(
            title = "局域网自动发现",
            detail = mdns?.host ?: "搜索同一 Wi-Fi…",
            ready = mdns != null,
            modifier = Modifier.weight(1f),
            onClick = { mdns?.let { onUrl(it.httpsBaseUrl) } },
            wifi = true,
        )
    }
}

@Composable
private fun PairingTransportCard(
    title: String,
    detail: String,
    ready: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    wifi: Boolean = false,
) {
    val p = LocalTheaterPalette.current
    Column(
        modifier.pressScale(onClick = onClick).glassCardSurface(active = ready).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(if (wifi) Icons.Rounded.Wifi else Icons.Rounded.Usb, contentDescription = null, tint = if (ready) p.ok else p.muted)
        Text(title, color = p.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        GlassBadge(detail, tint = if (ready) p.ok else p.muted)
    }
}

@Composable
internal fun PairingRelayCard(relay: RelayState, selectedModel: String, onClick: () -> Unit) {
    val p = LocalTheaterPalette.current
    val active = RelayModelFormatLogic.isRelayModelId(selectedModel)
    Row(
        Modifier.fillMaxWidth().pressScale(onClick = onClick).glassCardSurface(active = active).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.CloudQueue, contentDescription = null, tint = p.dialogue)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                if (relay.relays.isNotEmpty()) "第三方 API 中转站（已配 ${relay.relays.size} 个）" else "第三方 API 中转站",
                color = p.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            )
            Text(
                when {
                    active -> "当前生效：${RelayModelFormatLogic.formatPillLabel(selectedModel, relay.relays)} · 不扣官方额度"
                    relay.relays.isNotEmpty() -> "管理中转站密钥、拉取模型与调节 6 档思考强度"
                    else -> "直连 OpenAI / Anthropic / Gemini 中转（不扣官方额度）"
                },
                color = if (active) p.ok else p.muted, fontSize = 11.5.sp,
            )
        }
    }
}
