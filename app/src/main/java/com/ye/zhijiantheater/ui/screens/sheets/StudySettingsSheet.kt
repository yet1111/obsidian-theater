package com.ye.zhijiantheater.ui.screens.sheets

import android.text.format.Formatter
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Coffee
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.LaptopMac
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.model.VaultLocalSummary
import com.ye.zhijiantheater.data.model.UsageLedgerResponse
import com.ye.zhijiantheater.data.workspace.AppEdition
import com.ye.zhijiantheater.ui.ConnectionState
import com.ye.zhijiantheater.ui.RelayState
import com.ye.zhijiantheater.ui.SheetState
import com.ye.zhijiantheater.ui.StudyVaultController
import com.ye.zhijiantheater.ui.components.ModelQuotaCard
import com.ye.zhijiantheater.ui.components.overlays.VaultForkActions
import com.ye.zhijiantheater.ui.components.overlays.VaultSyncActions
import com.ye.zhijiantheater.ui.designsystem.glass.GlassBadge
import com.ye.zhijiantheater.ui.designsystem.glass.GlassHeroCard
import com.ye.zhijiantheater.ui.designsystem.glass.GlassIconTile
import com.ye.zhijiantheater.ui.designsystem.glass.GlassMenuGroup
import com.ye.zhijiantheater.ui.designsystem.glass.GlassMenuRow
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillTone
import com.ye.zhijiantheater.ui.designsystem.glass.GlassRowDivider
import com.ye.zhijiantheater.ui.designsystem.glass.GlassSectionHeader
import com.ye.zhijiantheater.ui.designsystem.glass.GlassSheetScaffold
import com.ye.zhijiantheater.ui.designsystem.glass.GlassToggleRow
import com.ye.zhijiantheater.ui.designsystem.glass.GroupedInsetDivider
import com.ye.zhijiantheater.ui.designsystem.glass.GroupedInsetSection
import com.ye.zhijiantheater.ui.designsystem.glass.SheetActionTone
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterConfirmDialog
import com.ye.zhijiantheater.ui.designsystem.glass.glassCardSurface
import com.ye.zhijiantheater.ui.designsystem.glass.pressScale
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

internal data class StudySettingsActions(
    val openSheet: (SheetState) -> Unit,
    val exportLog: () -> Unit,
    val disguise: () -> Unit,
    val wake: () -> Unit,
    val vibrate: () -> Unit,
    val pairing: () -> Unit,
    val enterLocal: () -> Unit,
    val enterMac: () -> Unit = {},
    val sync: VaultSyncActions,
    val keys: () -> Unit,
    val standalone: (Boolean) -> Unit,
    val caffeinate: () -> Unit,
    val refresh: () -> Unit,
    val quota: () -> Unit,
    val byok: () -> Unit,
)

private val PanelShape: Shape = RoundedCornerShape(18.dp)
private val PanelInset = 16.dp

@Composable
internal fun StudySettingsSheet(connection: ConnectionState, relay: RelayState,
    actions: StudySettingsActions, vault: StudyVaultController) {
    GlassSheetScaffold("书架设置", subtitle = "模型、备份与阅读偏好，对整座书架生效") {
        Column(
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            ModelSpendSection(connection, relay, actions)
            DataSafetySection(actions)
            ReadingPrivacySection(connection, actions, vault)
            if (AppEdition.allowMacGateway) MacLinkSection(connection, actions, vault)
        }
    }
}

@Composable
private fun SettingsSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        GlassSectionHeader(title)
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
private fun ModelSpendSection(connection: ConnectionState, relay: RelayState, actions: StudySettingsActions) {
    val local = connection.isLocalWorkspace
    SettingsSection("模型与花费") {
        GlassMenuGroup {
            GlassMenuRow(Icons.Rounded.Tune, "模型管理", "切换模型，查看渠道与用量", { actions.openSheet(SheetState.Models()) })
            if (local) {
                GlassRowDivider()
                GlassMenuRow(Icons.Rounded.Key, "接入模型 · BYOK", "填入自己的 API Key，仅加密存于本机", actions.byok)
            }
        }
        if (local) {
            val ledger = relay.usageLedgerState
            SpendCard(ledger.dataOrNull, ledger.errorOrNull)
        }
        if (AppEdition.allowMacGateway && !local) {
            val quota = connection.quotaState
            ModelQuotaCard(quota.dataOrNull, quota.isLoading, quota.errorOrNull, actions.quota)
        }
    }
}

@Composable
private fun SpendCard(ledger: UsageLedgerResponse?, error: String?) {
    val p = LocalTheaterPalette.current
    val costCny = ledger?.today?.estimatedCostCny
    val title = if (ledger?.allCustomPriced == true) "今日实际花费" else "今日估算花费"
    Row(
        modifier = Modifier.fillMaxWidth().glassCardSurface(shape = PanelShape).padding(PanelInset),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlassIconTile(Icons.Rounded.Speed)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = p.dialogue, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, fontStyle = FontStyle.Normal)
            Spacer(Modifier.height(3.dp))
            Text(
                text = when {
                    ledger?.allCustomPriced == true -> "已按你的自定义实际费率计算"
                    ledger?.hasCustomPricing == true -> "部分自定义费率，可在引擎页补全"
                    costCny != null -> "按参考单价估算，可在引擎页填写实际费率"
                    error != null -> error
                    else -> "正在统计"
                },
                color = if (costCny == null && error != null) p.warn else p.muted,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                fontStyle = FontStyle.Normal,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (costCny != null) {
            Spacer(Modifier.width(12.dp))
            Text(
                text = "约 ¥%.4f".format(costCny),
                color = p.ink,
                fontSize = 19.sp,
                fontWeight = FontWeight.SemiBold,
                fontStyle = FontStyle.Normal,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun DataSafetySection(actions: StudySettingsActions) {
    SettingsSection("数据防丢") {
        GlassHeroCard(
            icon = Icons.Rounded.Lock,
            title = "口令加密备份与恢复",
            subtitle = "用口令保护本机书架，导出备份或从备份恢复",
            onClick = { actions.openSheet(SheetState.BackupRestore) },
            badge = "口令加密",
        )
        GlassMenuGroup {
            GlassMenuRow(Icons.Rounded.Description, "导出脱敏诊断日志", "保存至 Documents/指尖剧场，便于分享排查", actions.exportLog)
        }
    }
}

@Composable
private fun ReadingPrivacySection(connection: ConnectionState, actions: StudySettingsActions, vault: StudyVaultController) {
    val cfg = connection.config
    val row = Modifier.padding(horizontal = PanelInset)
    SettingsSection("阅读与隐私偏好") {
        GlassMenuGroup {
            Spacer(Modifier.height(4.dp))
            GlassToggleRow("暖色护眼", "柔化阅读底色", cfg.eyecareLevel > 0, vault::eyecare, modifier = row)
            GlassRowDivider(startInset = PanelInset, endInset = PanelInset)
            GlassToggleRow("阅读常亮", "保持屏幕点亮", cfg.wakeLock, { actions.wake() }, modifier = row)
            GlassRowDivider(startInset = PanelInset, endInset = PanelInset)
            GlassToggleRow("写完轻震", "生成结束时提醒", cfg.vibrateDone, { actions.vibrate() }, modifier = row)
            Spacer(Modifier.height(4.dp))
        }
        GlassMenuGroup {
            GlassMenuRow(Icons.Rounded.VisibilityOff, "防社死伪装", "双指下滑随时秒切", actions.disguise)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MacLinkSection(connection: ConnectionState, actions: StudySettingsActions, vault: StudyVaultController,
    content: @Composable () -> Unit = {}) {
    val local = connection.isLocalWorkspace
    val macSection = remember { BringIntoViewRequester() }
    var expanded by rememberSaveable { mutableStateOf(vault.showMacSection) }
    LaunchedEffect(macSection) {
        if (vault.showMacSection) macSection.bringIntoView()
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        GroupedInsetSection(header = "Mac 联动") {
            MacLinkHeader(expanded, local, Modifier.bringIntoViewRequester(macSection)) { expanded = !expanded }
            AnimatedVisibility(visible = expanded) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    GroupedInsetDivider(startInset = 54.dp)
                    WorkspaceLine(if (local) "本机书架" else "${connection.transportMode} · ${connection.activeBaseUrl}")
                    GroupedInsetDivider(startInset = 54.dp)
                    if (local && connection.config.accessKey.isNotBlank()) {
                        GlassMenuRow(
                            icon = Icons.Rounded.LaptopMac,
                            title = "切回 Mac 工作区",
                            subtitle = "无需重新配对，立即恢复 Mac 书架与 agy 模型",
                            onClick = actions.enterMac,
                            active = true,
                        )
                        GroupedInsetDivider(startInset = 54.dp)
                    }
                    GlassMenuRow(Icons.Rounded.Link, "Mac 配对", "连接或更换要联动的 Mac", actions.pairing)
                    if (!local) {
                        GroupedInsetDivider(startInset = 54.dp)
                        GlassMenuRow(Icons.Rounded.AutoStories, "切换至本机书架", "离开 Mac 工作区，改读本机书架", actions.enterLocal)
                    }
                }
            }
        }
        AnimatedVisibility(visible = expanded && !local) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                content()
                LocalVaultCard(connection.vaultSummary, connection.standaloneMode, actions)
                MacUpkeepGroup(connection.caffeinate.active, actions)
            }
        }
    }
}

@Composable
private fun MacLinkHeader(expanded: Boolean, local: Boolean, modifier: Modifier = Modifier, onToggle: () -> Unit) {
    val p = LocalTheaterPalette.current
    val turn by animateFloatAsState(if (expanded) 180f else 0f, label = "macLinkChevron")
    Row(
        modifier = modifier
            .fillMaxWidth()
            .pressScale(onClick = onToggle, pressedScale = 0.98f, pressedAlpha = 0.8f)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlassIconTile(Icons.Rounded.Wifi, active = expanded)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text("Mac 联动", color = p.ink, fontSize = 14.5.sp, fontWeight = FontWeight.Medium, fontStyle = FontStyle.Normal)
            Spacer(Modifier.height(2.dp))
            Text(
                text = "配对、金库同步与防休眠",
                color = p.muted,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                fontStyle = FontStyle.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(10.dp))
        GlassBadge(if (local) "本机书架" else "Mac 工作区", strong = !local)
        Spacer(Modifier.width(6.dp))
        Icon(
            imageVector = Icons.Rounded.ExpandMore,
            contentDescription = if (expanded) "收起 Mac 联动" else "展开 Mac 联动",
            tint = p.muted,
            modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = turn },
        )
    }
}

@Composable
private fun WorkspaceLine(value: String) {
    val p = LocalTheaterPalette.current
    Column(modifier = Modifier.fillMaxWidth().padding(start = 62.dp, end = 14.dp, top = 11.dp, bottom = 11.dp)) {
        Text("当前工作区", color = p.muted, fontSize = 11.5.sp, fontStyle = FontStyle.Normal)
        Spacer(Modifier.height(2.dp))
        Text(
            text = value,
            color = p.inkSecondary,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            fontStyle = FontStyle.Normal,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun MacUpkeepGroup(caffeinateActive: Boolean, actions: StudySettingsActions) {
    GroupedInsetSection {
        GlassMenuRow(
            icon = Icons.Rounded.Coffee,
            title = "Mac 防休眠",
            subtitle = if (caffeinateActive) "保持联动中，轻点关闭" else "保持联动，轻点开启",
            onClick = actions.caffeinate,
            active = caffeinateActive,
            badge = if (caffeinateActive) "已开启" else "未开启",
            chevron = false,
        )
        GroupedInsetDivider(startInset = 54.dp)
        GlassMenuRow(Icons.Rounded.Refresh, "刷新书架与额度", "重新拉取 Mac 书架与模型额度", actions.refresh, chevron = false)
    }
}

@Composable
private fun LocalVaultCard(summary: VaultLocalSummary, standaloneMode: Boolean, actions: StudySettingsActions) {
    val p = LocalTheaterPalette.current
    var confirming by rememberSaveable { mutableStateOf(false) }
    val size = Formatter.formatFileSize(LocalContext.current, summary.blobBytes)
    Column(
        modifier = Modifier.fillMaxWidth().glassCardSurface(shape = PanelShape).padding(PanelInset),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GlassIconTile(Icons.Rounded.Inventory2, active = summary.hasPendingPush)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("本地小说金库", color = p.ink, fontSize = 14.5.sp, fontWeight = FontWeight.Medium, fontStyle = FontStyle.Normal)
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "待回传 ${summary.pendingPushSessionCount} 章 · ${summary.pendingPushSaveCount} 次存档",
                    color = p.muted,
                    fontSize = 11.5.sp,
                    fontStyle = FontStyle.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(10.dp))
            when {
                summary.syncing -> GlassBadge("处理中", strong = true)
                summary.hasPendingPush -> GlassBadge("待回传", tint = p.warn, strong = true)
                else -> GlassBadge("无待回传", tint = p.ok)
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            VaultStat("${summary.syncedBookCount} 本", "已同步", Modifier.weight(1f))
            VaultStat("${summary.blobCount} 张", "本地图片", Modifier.weight(1f))
            VaultStat("${summary.encryptedCredentialCount} 个", "已加密 Key", Modifier.weight(1f))
        }
        Text(
            text = "本地图片占用 $size",
            color = p.muted,
            fontSize = 11.5.sp,
            fontStyle = FontStyle.Normal,
        )
        GlassPill(when {
            summary.syncing -> "金库处理中…"
            summary.hasPendingPush -> "一键回传并同步到 Mac"
            else -> "一键增量同步"
        }, actions.sync.sync, modifier = Modifier.fillMaxWidth(), enabled = !summary.syncing, tone = GlassPillTone.Accent)
        GlassPill(if (standaloneMode) "退出手机独立模式" else "进入手机独立模式",
            { actions.standalone(!standaloneMode) }, modifier = Modifier.fillMaxWidth(),
            enabled = standaloneMode || summary.encryptedCredentialCount > 0)
        summary.divergedBooks.forEach { fork ->
            key(fork.bookId) { VaultForkActions(fork, actions.sync, summary.syncing) }
        }
        GlassPill("显式导出中转 Key 到本机密钥库", { confirming = true }, modifier = Modifier.fillMaxWidth(),
            enabled = !summary.syncing, leadingIcon = Icons.Rounded.Key)
    }
    if (confirming) {
        TheaterConfirmDialog(
            title = "导出中转 Key？",
            message = "从当前 Mac 一次性领取已启用的中转 Key，并用本机 Android 密钥库加密保存。",
            confirmLabel = "确认导出",
            onConfirm = {
                confirming = false
                actions.keys()
            },
            onDismiss = { confirming = false },
            tone = SheetActionTone.Accent,
        )
    }
}

@Composable
private fun VaultStat(value: String, label: String, modifier: Modifier = Modifier) {
    val p = LocalTheaterPalette.current
    Column(modifier = modifier) {
        Text(value, color = p.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, fontStyle = FontStyle.Normal, maxLines = 1)
        Spacer(Modifier.height(2.dp))
        Text(label, color = p.muted, fontSize = 10.5.sp, fontStyle = FontStyle.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
