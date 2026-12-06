package com.ye.zhijiantheater.ui.screens.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ye.zhijiantheater.data.model.ModelOption
import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.data.network.TransportMode
import com.ye.zhijiantheater.data.relay.LocalUsagePricingConfig
import com.ye.zhijiantheater.data.workspace.AppEdition
import com.ye.zhijiantheater.ui.ConnectionState
import com.ye.zhijiantheater.ui.ModelsTab
import com.ye.zhijiantheater.ui.RelayState
import com.ye.zhijiantheater.ui.SheetState
import com.ye.zhijiantheater.ui.components.GroupedModelPickerContent
import com.ye.zhijiantheater.ui.components.ModelQuotaCard
import com.ye.zhijiantheater.ui.components.RelayModelFormatLogic
import com.ye.zhijiantheater.ui.components.relay.RelayAction
import com.ye.zhijiantheater.ui.components.relay.RelayQuickPickerList
import com.ye.zhijiantheater.ui.designsystem.glass.FloatingCollapsibleTopBar
import com.ye.zhijiantheater.ui.designsystem.glass.GlassBadge
import com.ye.zhijiantheater.ui.designsystem.glass.GlassInlineBanner
import com.ye.zhijiantheater.ui.designsystem.glass.GlassMenuRow
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillTone
import com.ye.zhijiantheater.ui.designsystem.glass.GroupedInsetDivider
import com.ye.zhijiantheater.ui.designsystem.glass.GroupedInsetSection
import com.ye.zhijiantheater.ui.designsystem.glass.LocalFloatingBottomBarInset
import com.ye.zhijiantheater.ui.designsystem.glass.LocalFloatingTopBarInset
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterActionSheet
import com.ye.zhijiantheater.ui.designsystem.glass.pressScale
import com.ye.zhijiantheater.ui.screens.sheets.MacLinkSection
import com.ye.zhijiantheater.ui.screens.sheets.ModelSearchButton
import com.ye.zhijiantheater.ui.screens.sheets.ModelSourceTabs
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.TheaterFonts
import java.util.Locale

@Composable
internal fun HomeEngineTab(
    connection: ConnectionState,
    relay: RelayState,
    actions: HomeActions,
    page: (HomeSubpage) -> Unit,
    showTopBar: Boolean = true,
) {
    val p = LocalTheaterPalette.current
    val local = connection.isLocalWorkspace
    val official = remember(connection.models, local, connection.standaloneMode) {
        if (AppEdition.allowMacGateway && !local && !connection.standaloneMode) {
            connection.models.filterNot { it.id.startsWith("relay:") }
        } else {
            emptyList()
        }
    }
    val enabledRelays = remember(relay.relays) {
        relay.relays.filter { profile ->
            profile.enabled && (profile.defaultModel.isNotBlank() || profile.models.any { it.isNotBlank() })
        }
    }
    val choices = remember(relay.relays, official) { HomeShelfLogic.models(relay.relays, official) }
    val active = choices.find { it.id == connection.config.selectedModel }
    val online = when {
        relay.effectiveError != null -> false
        local || connection.standaloneMode -> active != null
        else -> connection.transportMode != TransportMode.OFFLINE
    }
    val status = when {
        !online && (local || connection.standaloneMode) && choices.isNotEmpty() -> "待选模型"
        !online -> "待接入"
        AppEdition.allowMacGateway && !local && !connection.standaloneMode -> "Mac 已联"
        else -> "直连就绪"
    }
    val activeLabel = when {
        active != null -> active.label
        choices.isNotEmpty() -> "请选择主力模型"
        else -> "尚未接入"
    }
    var pickerOpen by rememberSaveable { mutableStateOf(false) }
    var rateEditorOpen by rememberSaveable { mutableStateOf(false) }
    var memoryPickerOpen by rememberSaveable { mutableStateOf(false) }
    val memorySummary = remember(connection.config.memoryModelOverride, connection.config.selectedModel, relay.relays) {
        MemoryModelSummaryLogic.summarize(connection.config.memoryModelOverride, connection.config.selectedModel, relay.relays)
    }
    var pricingConfig by remember(connection.workspace) { mutableStateOf(LocalUsagePricingConfig()) }
    val imgRelay by actions.imageRelay.status.collectAsStateWithLifecycle()

    LaunchedEffect(connection.workspace) {
        actions.engine.refresh()
        if (local) {
            actions.imageRelay.refresh()
            pricingConfig = actions.vault.readLocalUsagePricing()
        }
    }
    LaunchedEffect(rateEditorOpen, connection.workspace) {
        if (rateEditorOpen && local) {
            pricingConfig = actions.vault.readLocalUsagePricing()
        }
    }
    val scrollState = rememberScrollState()
    val collapsePx = with(LocalDensity.current) { 42.dp.roundToPx() }
    val collapsed by remember { derivedStateOf { scrollState.value > collapsePx } }
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val topPadding = if (showTopBar) statusTop + 56.dp else LocalFloatingTopBarInset.current + 16.dp
    val bottomInset = LocalFloatingBottomBarInset.current
    Box(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(start = 16.dp, end = 16.dp, top = topPadding, bottom = 20.dp + bottomInset),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            if (showTopBar) EngineLargeTitleRow(status, online)
            EngineActiveModelSection(
                activeLabel = activeLabel,
                status = status,
                online = online,
                hasChoices = choices.isNotEmpty(),
                onPrimaryAction = {
                    when {
                        choices.isEmpty() && local -> actions.settings.openSheet(SheetState.ByokWizard)
                        choices.isEmpty() -> page(HomeSubpage.ENGINE_API)
                        else -> pickerOpen = true
                    }
                },
            )
            EngineMetricsStrip(
                relay = relay,
                local = local,
                onOpenRates = if (local) ({ rateEditorOpen = true }) else null,
            )
            relay.usageLedgerState.errorOrNull?.let {
                GlassInlineBanner(it, actionLabel = "重试", onAction = actions.engine.refresh)
            }
            GroupedInsetSection(header = "通道与参数") {
                GlassMenuRow(Icons.Rounded.Key, HomeSubpage.ENGINE_API.title, "管理你的模型通道", { page(HomeSubpage.ENGINE_API) })
                if (local) {
                    GroupedInsetDivider(startInset = 54.dp)
                    GlassMenuRow(
                        icon = Icons.Rounded.Palette,
                        title = HomeSubpage.ENGINE_IMAGE.title,
                        subtitle = if (imgRelay.configured) "已就绪 · ${imgRelay.model}" else "配置直连生图接口，开启剧照工坊",
                        onClick = { page(HomeSubpage.ENGINE_IMAGE) },
                    )
                    GroupedInsetDivider(startInset = 54.dp)
                    GlassMenuRow(
                        icon = Icons.Rounded.AutoAwesome,
                        title = "后台记忆模型",
                        subtitle = memorySummary.subtitle,
                        badge = memorySummary.badge,
                        active = memorySummary.dedicatedActive,
                        onClick = { memoryPickerOpen = true },
                    )
                }
                GroupedInsetDivider(startInset = 54.dp)
                GlassMenuRow(
                    icon = Icons.Rounded.Tune,
                    title = HomeSubpage.ENGINE_ADVANCED.title,
                    subtitle = "调整推理与生成参数",
                    onClick = { page(HomeSubpage.ENGINE_ADVANCED) },
                )
            }
            if (AppEdition.allowMacGateway) {
                MacLinkSection(connection, actions.settings, actions.vault) {
                    if (!connection.standaloneMode) {
                        val quota = connection.quotaState
                        ModelQuotaCard(quota.dataOrNull, quota.isLoading, quota.errorOrNull, actions.settings.quota)
                    }
                }
            }
        }
        if (showTopBar) {
            FloatingCollapsibleTopBar(
                title = "引擎",
                collapsed = collapsed,
                dot = if (online) p.ok else p.muted,
                modifier = Modifier.align(Alignment.TopCenter),
            ) {
                if (collapsed) GlassBadge(status, tint = if (online) p.ok else p.muted)
            }
        }
    }

    if (rateEditorOpen && local) {
        UsageRateEditorSheet(
            visible = true,
            state = UsageRateEditorState(
                pricing = pricingConfig,
                activeModelId = connection.config.selectedModel,
                modelChoices = choices,
                ledger = relay.usageLedgerState.dataOrNull,
            ),
            onSave = { modelKey, rate ->
                actions.vault.saveLocalUsageRate(modelKey, rate) { updated ->
                    pricingConfig = updated
                    actions.engine.refresh()
                    if (rate != null) rateEditorOpen = false
                }
            },
            onDismiss = { rateEditorOpen = false },
        )
    }

    if (memoryPickerOpen && local) {
        MemoryModelPickerSheet(
            overrideModel = connection.config.memoryModelOverride,
            activeModel = connection.config.selectedModel,
            relays = relay.relays,
            onSelect = { wireId, label ->
                memoryPickerOpen = false
                actions.vault.setMemoryModelOverride(wireId, label)
            },
            onUnsupportedTap = { reason -> actions.toast(reason) },
            onDismiss = { memoryPickerOpen = false },
        )
    }

    if (pickerOpen) {
        EngineModelPickerSheet(
            selectedModelId = connection.config.selectedModel,
            activeLabel = activeLabel,
            official = official,
            relays = enabledRelays,
            onSelect = { option ->
                pickerOpen = false
                actions.engine.selectModel(option)
            },
            onSelectRelay = { profile, model ->
                pickerOpen = false
                actions.engine.relay(RelayAction.SelectModel(profile, model))
            },
            onManageRelays = {
                pickerOpen = false
                page(HomeSubpage.ENGINE_API)
            },
            onDismiss = { pickerOpen = false },
        )
    }
}

@Composable
private fun EngineLargeTitleRow(status: String, online: Boolean) {
    val p = LocalTheaterPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Text(
            text = "引擎",
            color = p.ink,
            fontSize = 34.sp,
            lineHeight = 41.sp,
            fontWeight = FontWeight.Bold,
            fontStyle = FontStyle.Normal,
            modifier = Modifier.weight(1f),
        )
        GlassBadge(
            text = status,
            tint = if (online) p.ok else p.muted,
            modifier = Modifier.padding(bottom = 5.dp),
        )
    }
}

@Composable
private fun EngineActiveModelSection(
    activeLabel: String,
    status: String,
    online: Boolean,
    hasChoices: Boolean,
    onPrimaryAction: () -> Unit,
) {
    val p = LocalTheaterPalette.current
    GroupedInsetSection {
        Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "当前主力模型",
                    color = p.muted,
                    fontSize = 12.5.sp,
                    fontStyle = FontStyle.Normal,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = status,
                    color = if (online) p.ok else p.muted,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    fontStyle = FontStyle.Normal,
                )
            }
            Text(
                text = activeLabel,
                color = p.ink,
                fontFamily = TheaterFonts.serif,
                fontSize = 22.sp,
                lineHeight = 29.sp,
                fontWeight = FontWeight.Bold,
                fontStyle = FontStyle.Normal,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            GlassPill(
                label = if (!hasChoices) "接入模型" else "切换主力模型",
                onClick = onPrimaryAction,
                leadingIcon = if (!hasChoices) Icons.Rounded.Add else Icons.Rounded.SwapHoriz,
                tone = if (!hasChoices) GlassPillTone.Accent else GlassPillTone.Neutral,
            )
        }
    }
}

@Composable
private fun EngineMetricsStrip(
    relay: RelayState,
    local: Boolean,
    onOpenRates: (() -> Unit)?,
) {
    val p = LocalTheaterPalette.current
    val ledgerData = relay.usageLedgerState.dataOrNull
    val today = ledgerData?.today
    val spendLabel = if (local && ledgerData?.allCustomPriced == true) "今日实际花费" else "今日估算花费"
    val spendHint = if (!local) null else when {
        ledgerData?.allCustomPriced == true -> "自定义费率 · 修改 ›"
        ledgerData?.hasCustomPricing == true -> "部分自定义 · 补全 ›"
        else -> "参考估算 · 填费率 ›"
    }
    GroupedInsetSection(header = "今日用量") {
        Row(
            modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EngineMetricCell(
                label = spendLabel,
                value = today?.let { String.format(Locale.US, "¥%.4f", it.estimatedCostCny) } ?: "—",
                hint = spendHint,
                onClick = onOpenRates,
                modifier = Modifier.weight(1f),
            )
            Box(
                modifier = Modifier
                    .padding(vertical = 14.dp)
                    .width(0.5.dp)
                    .fillMaxHeight()
                    .background(p.hairline.copy(alpha = 0.7f)),
            )
            EngineMetricCell(
                label = "缓存命中",
                value = today?.cacheHitRatePct?.let { "$it%" } ?: "—",
                hint = if (local) "本机实测统计" else null,
                onClick = null,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun EngineMetricCell(
    label: String,
    value: String,
    hint: String?,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val p = LocalTheaterPalette.current
    val mod = if (onClick != null) modifier.pressScale(onClick = onClick, pressedScale = 0.97f) else modifier
    Column(
        modifier = mod.padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(label, color = p.muted, fontSize = 12.sp, fontStyle = FontStyle.Normal)
        Text(value, color = p.ink, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, fontStyle = FontStyle.Normal)
        if (!hint.isNullOrBlank()) {
            Text(
                text = hint,
                color = if (onClick != null) p.accent else p.muted,
                fontSize = 11.sp,
                fontStyle = FontStyle.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun EngineModelPickerSheet(
    selectedModelId: String,
    activeLabel: String,
    official: List<ModelOption>,
    relays: List<RelayProfile>,
    onSelect: (ModelOption) -> Unit,
    onSelectRelay: (RelayProfile, String) -> Unit,
    onManageRelays: () -> Unit,
    onDismiss: () -> Unit,
) {
    val hasOfficial = official.isNotEmpty()
    val hasRelay = relays.isNotEmpty()
    var tab by remember(selectedModelId, hasOfficial, hasRelay) {
        val initial = when {
            !hasOfficial -> ModelsTab.RELAY
            !hasRelay -> ModelsTab.OFFICIAL
            RelayModelFormatLogic.isRelayModelId(selectedModelId) -> ModelsTab.RELAY
            else -> ModelsTab.OFFICIAL
        }
        mutableStateOf(initial)
    }
    var searchOpen by remember(tab) { mutableStateOf(false) }

    TheaterActionSheet(
        visible = true,
        title = "切换主力模型",
        subtitle = "当前：$activeLabel",
        onDismiss = onDismiss,
        scrollable = false,
        imeAware = true,
    ) {
        Column(modifier = Modifier.fillMaxWidth().fillMaxHeight(0.76f)) {
            if (hasOfficial) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (hasRelay) {
                        ModelSourceTabs(tab, relays.size, onSelect = { tab = it }, modifier = Modifier.weight(1f))
                    }
                    if (tab == ModelsTab.OFFICIAL) {
                        ModelSearchButton(searchOpen) { searchOpen = !searchOpen }
                    }
                }
            }
            when (tab) {
                ModelsTab.OFFICIAL -> GroupedModelPickerContent(
                    models = official,
                    selectedModelId = selectedModelId,
                    onSelectModel = onSelect,
                    modifier = Modifier.weight(1f),
                    horizontalInset = 18.dp,
                    showSearchBar = searchOpen,
                )
                ModelsTab.RELAY -> RelayQuickPickerList(
                    relays = relays,
                    selectedModelId = selectedModelId,
                    onSelectModel = onSelectRelay,
                    onOpenManage = onManageRelays,
                    modifier = Modifier.weight(1f),
                    horizontalInset = 18.dp,
                    manageLabel = "前往 API Key 与参数配置",
                )
            }
        }
    }
}
