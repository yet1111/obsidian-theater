package com.ye.zhijiantheater.ui.screens.sheets

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.model.ModelOption
import com.ye.zhijiantheater.data.model.QuotaResponse
import com.ye.zhijiantheater.data.model.UsageLedgerBucket
import com.ye.zhijiantheater.data.model.UsageLedgerResponse
import com.ye.zhijiantheater.ui.Async
import com.ye.zhijiantheater.ui.ModelsTab
import com.ye.zhijiantheater.ui.RelayState
import com.ye.zhijiantheater.ui.SheetState
import com.ye.zhijiantheater.ui.components.CompactQuotaStrip
import com.ye.zhijiantheater.ui.components.GroupedModelPickerContent
import com.ye.zhijiantheater.ui.components.QuotaFormatLogic
import com.ye.zhijiantheater.ui.components.RelayModelFormatLogic
import com.ye.zhijiantheater.ui.components.relay.ModelBreadcrumbBar
import com.ye.zhijiantheater.ui.components.relay.RelayAction
import com.ye.zhijiantheater.ui.components.relay.RelayModelsTabContent
import com.ye.zhijiantheater.ui.components.relay.RelayQuickPickerList
import com.ye.zhijiantheater.ui.designsystem.glass.AsyncContent
import com.ye.zhijiantheater.ui.designsystem.glass.GlassIconCircleButton
import com.ye.zhijiantheater.ui.designsystem.glass.GlassInlineBanner
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillSize
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillTone
import com.ye.zhijiantheater.ui.designsystem.glass.GlassRowDivider
import com.ye.zhijiantheater.ui.designsystem.glass.GlassSectionHeader
import com.ye.zhijiantheater.ui.designsystem.glass.GlassSheetScaffold
import com.ye.zhijiantheater.ui.designsystem.glass.glassCardSurface
import com.ye.zhijiantheater.ui.designsystem.glass.pressScale
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import java.util.Locale

data class ModelsSheetState(
    val selectedModelId: String,
    val models: List<ModelOption>,
    val quota: Async<QuotaResponse>,
    val relay: RelayState,
    val activeModel: String,
    val sheet: SheetState.Models,
    val isLocalWorkspace: Boolean = false,
)

data class ModelsSheetAction(
    val cancelRetryWithChannel: () -> Unit,
    val refreshUsageLedger: () -> Unit,
    val refreshQuota: () -> Unit,
    val selectModel: (ModelOption) -> Unit,
    val relayAction: (RelayAction) -> Unit,
    val openByokWizard: () -> Unit = {},
)

private sealed interface ModelsSheetPage {
    data object Picker : ModelsSheetPage
    data object QuotaLedger : ModelsSheetPage
    data object RelayManage : ModelsSheetPage
}

private val LedgerNumberStyle = TextStyle(
    fontSize = 12.sp,
    fontWeight = FontWeight.Normal,
    fontStyle = FontStyle.Normal,
    fontFeatureSettings = "tnum",
)

@Composable
internal fun ModelsSheetContent(state: ModelsSheetState, actions: ModelsSheetAction) {
    val selectedId = state.selectedModelId.ifBlank { state.activeModel }
    var page by remember(state.sheet, state.isLocalWorkspace) { mutableStateOf<ModelsSheetPage>(ModelsSheetPage.Picker) }
    var activeTab by remember(state.sheet, state.isLocalWorkspace) {
        val preferRelay = state.isLocalWorkspace || RelayModelFormatLogic.isRelayModelId(selectedId)
        mutableStateOf(if (preferRelay) ModelsTab.RELAY else state.sheet.initialTab)
    }
    var searchOpen by remember(activeTab, page) { mutableStateOf(false) }
    val sheetModifier = Modifier.fillMaxHeight(0.9f)
    BackHandler(enabled = page != ModelsSheetPage.Picker) { page = ModelsSheetPage.Picker }

    when (page) {
        ModelsSheetPage.Picker -> GlassSheetScaffold(
            title = if (state.isLocalWorkspace) "我的模型" else "切换模型",
            modifier = sheetModifier,
            scrollable = false,
            headerTrailing = {
                if (activeTab == ModelsTab.OFFICIAL) ModelSearchButton(searchOpen) { searchOpen = !searchOpen }
            },
        ) {
            if (!state.isLocalWorkspace) {
                ModelSourceTabs(activeTab, state.relay.relays.size, onSelect = { activeTab = it })
                Spacer(Modifier.height(8.dp))
            }
            ModelSummaryBar(state, onClick = { page = ModelsSheetPage.QuotaLedger })
            Spacer(Modifier.height(6.dp))
            if (state.sheet.retryRequestId != null) {
                RetryChannelBanner(onCancel = actions.cancelRetryWithChannel)
            }
            if (state.isLocalWorkspace && state.relay.relays.isEmpty()) {
                GlassPill("快速接入厂商（粘贴 Key）", actions.openByokWizard, tone = GlassPillTone.Accent)
            }
            when (activeTab) {
                ModelsTab.OFFICIAL -> GroupedModelPickerContent(
                    models = state.models,
                    selectedModelId = selectedId,
                    onSelectModel = actions.selectModel,
                    modifier = Modifier.weight(1f),
                    horizontalInset = 0.dp,
                    showSearchBar = searchOpen,
                )
                ModelsTab.RELAY -> RelayQuickPickerList(
                    relays = state.relay.relays,
                    selectedModelId = selectedId,
                    onSelectModel = { profile, model -> actions.relayAction(RelayAction.SelectModel(profile, model)) },
                    onOpenManage = { page = ModelsSheetPage.RelayManage },
                    modifier = Modifier.weight(1f),
                    horizontalInset = 0.dp,
                    manageLabel = "管理中转站与调参",
                )
            }
        }
        ModelsSheetPage.QuotaLedger -> ModelsSheetDetail("额度与用量", { page = ModelsSheetPage.Picker }, sheetModifier) {
            Column(
                modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (!state.isLocalWorkspace) {
                    CompactQuotaStrip(
                        quota = state.quota.dataOrNull,
                        loading = state.quota.isLoading,
                        error = state.quota.errorOrNull,
                        onRefresh = actions.refreshQuota,
                    )
                }
                UsageLedgerCard(state.relay.usageLedgerState, state.isLocalWorkspace, actions.refreshUsageLedger)
            }
        }
        ModelsSheetPage.RelayManage -> ModelsSheetDetail("中转站管理", { page = ModelsSheetPage.Picker }, sheetModifier) {
            RelayModelsTabContent(
                state = state.relay,
                selectedModelId = selectedId,
                onAction = actions.relayAction,
                modifier = Modifier.weight(1f),
                isLocalWorkspace = state.isLocalWorkspace,
                horizontalInset = 0.dp,
                showHeader = false,
            )
        }
    }
}

@Composable
internal fun ModelSourceTabs(selected: ModelsTab, relayCount: Int, onSelect: (ModelsTab) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth().height(36.dp).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        ModelsTab.entries.forEach { tab ->
            GlassPill(
                label = when (tab) {
                    ModelsTab.OFFICIAL -> "官方通道"
                    ModelsTab.RELAY -> "第三方中转 ($relayCount)"
                },
                onClick = { onSelect(tab) },
                modifier = Modifier.weight(1f).fillMaxHeight(),
                selected = tab == selected,
                size = GlassPillSize.Compact,
            )
        }
    }
}

@Composable
internal fun ModelSearchButton(searchOpen: Boolean, onClick: () -> Unit) {
    GlassIconCircleButton(
        if (searchOpen) Icons.Rounded.Close else Icons.Rounded.Search,
        contentDescription = if (searchOpen) "收起模型搜索" else "搜索官方模型",
        onClick = onClick,
        active = searchOpen,
        size = 32.dp,
    )
}

@Composable
private fun ModelsSheetDetail(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier.fillMaxWidth().navigationBarsPadding().padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ModelBreadcrumbBar(parentLabel = "切换模型", currentTitle = title, onBack = onBack)
        content()
    }
}

@Composable
private fun ModelSummaryBar(state: ModelsSheetState, onClick: () -> Unit) {
    val p = LocalTheaterPalette.current
    val ledger = state.relay.usageLedgerState.dataOrNull
    val summary = if (state.isLocalWorkspace) {
        ledger?.let { "本局 ${it.session.turns} 轮 · 今日 ${ledgerCostText(it.today, true)}" } ?: "查看缓存与用量账本"
    } else {
        val today = ledger?.let { "今日 ${ledgerCostText(it.today, false)}" } ?: "查看用量"
        "${quotaSummaryText(state.quota)} · $today"
    }
    Row(
        modifier = Modifier.fillMaxWidth().height(34.dp)
            .pressScale(onClick = onClick)
            .clip(RoundedCornerShape(10.dp))
            .background(p.ink.copy(alpha = 0.055f))
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = summary,
            modifier = Modifier.weight(1f),
            style = LedgerNumberStyle,
            color = p.inkSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(
            Icons.Rounded.ChevronRight,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = p.muted.copy(alpha = 0.55f),
        )
    }
}

private fun quotaSummaryText(quota: Async<QuotaResponse>): String {
    if (quota.isLoading) return "额度刷新中"
    val percentages = quota.dataOrNull?.groups.orEmpty().sortedBy { group ->
        when (group.id) {
            "gemini" -> 0
            "claude_gpt" -> 1
            else -> 2
        }
    }.mapNotNull { group ->
        group.buckets.minOfOrNull { QuotaFormatLogic.clampPct(it.remainingPct) }
    }.take(2)
    return if (percentages.isEmpty()) "查看额度" else percentages.joinToString(" · ", prefix = "额度 ") { "$it%" }
}

@Composable
private fun RetryChannelBanner(onCancel: () -> Unit) {
    GlassInlineBanner(
        message = "为刚才失败的一轮换通道重发（点选任意模型即刻重试）",
        isError = false,
        actionLabel = "取消",
        onAction = onCancel,
    )
}

private fun ledgerCostText(bucket: UsageLedgerBucket, local: Boolean): String =
    ledgerCostText(bucket.relayTurns, bucket.estimatedCostCny, local)

private fun ledgerCostText(relayTurns: Int, estimatedCostCny: Double, local: Boolean): String =
    if (!local && relayTurns == 0) "官方额度" else String.format(Locale.US, "¥%.2f", estimatedCostCny)

private fun ledgerDetailsText(turns: Int, hitRate: Int?, cost: String): String =
    "$turns 轮 · 缓存命中 ${hitRate?.let { "$it%" } ?: "—"} · $cost"

@Composable
private fun UsageLedgerCard(state: Async<UsageLedgerResponse>, local: Boolean, onRefresh: () -> Unit) {
    val p = LocalTheaterPalette.current
    if (state == Async.Idle) {
        LaunchedEffect(Unit) { onRefresh() }
    }
    Column(Modifier.fillMaxWidth().glassCardSurface().padding(14.dp)) {
        GlassSectionHeader(
            title = "用量与缓存账本",
            trailingText = if (state.isLoading) "刷新中…" else "刷新",
            onTrailingClick = if (state.isLoading) null else onRefresh,
        )
        AsyncContent(state = state, onRetry = onRefresh, loadingLabel = "正在读取用量账本…") { ledger, _, error ->
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                error?.let { GlassInlineBanner(it) }
                listOf("本局" to ledger.session, "今日" to ledger.today).forEach { (label, bucket) ->
                    LedgerEntry(label, ledgerDetailsText(bucket.turns, bucket.cacheHitRatePct, ledgerCostText(bucket, local)))
                }
                GlassRowDivider(startInset = 0.dp, endInset = 0.dp)
                if (ledger.byModelToday.isEmpty()) {
                    Text("今日暂无模型用量", color = p.muted, fontSize = 12.sp, fontStyle = FontStyle.Normal)
                } else {
                    GlassSectionHeader("今日模型用量")
                    ledger.byModelToday.forEach { row ->
                        val cost = ledgerCostText(row.relayTurns, row.estimatedCostCny, local)
                        LedgerEntry(row.model.ifBlank { "未知模型" }, ledgerDetailsText(row.turns, row.cacheHitRatePct, cost))
                    }
                }
                if (ledger.note.isNotBlank()) {
                    Text(ledger.note, color = p.muted, fontSize = 11.sp, fontStyle = FontStyle.Normal)
                }
            }
        }
    }
}

@Composable
private fun LedgerEntry(label: String, details: String) {
    val p = LocalTheaterPalette.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, color = p.muted, fontSize = 12.sp, fontWeight = FontWeight.Medium, fontStyle = FontStyle.Normal)
        Text(details, color = p.ink, style = LedgerNumberStyle)
    }
}
