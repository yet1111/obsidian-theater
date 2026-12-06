package com.ye.zhijiantheater.ui.components.relay

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ye.zhijiantheater.ui.RelayState
import com.ye.zhijiantheater.ui.components.RelayModelFormatLogic
import com.ye.zhijiantheater.ui.designsystem.glass.GlassEmptyState
import com.ye.zhijiantheater.ui.designsystem.glass.GlassInlineBanner
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillSize
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillTone
import com.ye.zhijiantheater.ui.designsystem.glass.GlassSectionHeader
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import java.io.Serializable
import kotlinx.coroutines.isActive

private const val SiteListLabel = "站点列表"

private sealed interface RelayManageRoute : Serializable {
    val profileId: String? get() = null

    data object List : RelayManageRoute
    data class Detail(override val profileId: String) : RelayManageRoute
    data class Editor(override val profileId: String?, val fromDetail: Boolean) : RelayManageRoute
    data object CcsSync : RelayManageRoute
}

private fun RelayManageRoute.parentRoute(): RelayManageRoute {
    val id = profileId
    return if (this is RelayManageRoute.Editor && fromDetail && id != null) RelayManageRoute.Detail(id) else RelayManageRoute.List
}

@Composable
fun RelayModelsTabContent(
    state: RelayState,
    selectedModelId: String,
    onAction: (RelayAction) -> Unit,
    modifier: Modifier = Modifier,
    isLocalWorkspace: Boolean = false,
    horizontalInset: Dp = 16.dp,
    showHeader: Boolean = true,
) {
    var route by rememberSaveable(isLocalWorkspace) { mutableStateOf<RelayManageRoute>(RelayManageRoute.List) }
    val scope = rememberCoroutineScope()
    val current = route
    val profile = current.profileId?.let { id -> state.relays.firstOrNull { it.id == id } }
    val page = when {
        current.profileId != null && profile == null -> RelayManageRoute.List
        current == RelayManageRoute.CcsSync && isLocalWorkspace -> RelayManageRoute.List
        else -> current
    }
    fun navigate(next: RelayManageRoute) {
        route = next
        if (next == RelayManageRoute.CcsSync) onAction(RelayAction.RefreshCcs)
        else if (current != RelayManageRoute.CcsSync) onAction(RelayAction.ClearTest)
    }
    LaunchedEffect(current, page) {
        if (current != page && route === current) navigate(page)
    }
    fun leave(destination: RelayManageRoute) {
        // A save callback may arrive after the user has already left that editor.
        if (scope.isActive && route === current) navigate(destination)
    }
    val onBack: () -> Unit = { leave(page.parentRoute()) }
    BackHandler(enabled = route != RelayManageRoute.List, onBack = onBack)

    val selected = remember(selectedModelId) { RelayModelFormatLogic.parse(selectedModelId) }
    val listScroll = rememberLazyListState()
    val detailScroll = key(page.profileId) { rememberScrollState() }
    val breadcrumbModifier = Modifier.padding(horizontal = horizontalInset)
    Column(modifier.fillMaxWidth()) {
        when (page) {
            RelayManageRoute.List -> RelayManageList(
                state = state, activeProfileId = selected?.first, isLocalWorkspace = isLocalWorkspace,
                horizontalInset = horizontalInset, showHeader = showHeader, listState = listScroll,
                onNavigate = ::navigate, onRefresh = { onAction(RelayAction.Refresh) },
            )
            is RelayManageRoute.Detail -> profile?.let { station ->
                ModelBreadcrumbBar(SiteListLabel, station.name, onBack, breadcrumbModifier)
                RelayProfileDetailContent(
                    profile = station,
                    selectedModel = selected?.takeIf { station.enabled && it.first == station.id }?.second,
                    state = state,
                    onAction = onAction,
                    onEdit = { navigate(RelayManageRoute.Editor(station.id, fromDetail = true)) },
                    isLocalWorkspace = isLocalWorkspace,
                    scrollState = detailScroll,
                    horizontalInset = horizontalInset,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
            is RelayManageRoute.Editor -> {
                val parent = if (page.fromDetail && profile != null) profile.name else SiteListLabel
                ModelBreadcrumbBar(parent, if (profile == null) "添加中转站" else "编辑配置", onBack, breadcrumbModifier)
                RelayProfileEditorView(
                    initial = profile,
                    state = state,
                    onBack = { leave(RelayManageRoute.List) }, // The form labels this shortcut “返回列表”.
                    onAction = { action ->
                        onAction(if (action is RelayAction.SaveProfile) action.copy(onSaved = onBack) else action)
                    },
                    modifier = Modifier.weight(1f, fill = false),
                    isLocalWorkspace = isLocalWorkspace,
                )
            }
            RelayManageRoute.CcsSync -> {
                ModelBreadcrumbBar(SiteListLabel, "CC-Switch 同步", onBack, breadcrumbModifier)
                CcsSyncPickerView(state, onBack, onAction, Modifier.weight(1f, fill = false))
            }
        }
    }
}

@Composable
private fun RelayManageList(
    state: RelayState,
    activeProfileId: String?,
    isLocalWorkspace: Boolean,
    horizontalInset: Dp,
    showHeader: Boolean,
    listState: LazyListState,
    onNavigate: (RelayManageRoute) -> Unit,
    onRefresh: () -> Unit,
) {
    val p = LocalTheaterPalette.current
    Column(Modifier.fillMaxWidth()) {
        if (showHeader) {
            GlassSectionHeader(
                title = "第三方 API 中转站",
                subtitle = if (isLocalWorkspace) "手机直连厂商 · 本机加密存储" else "直连你的中转站 · 不扣反重力额度",
                modifier = Modifier.padding(horizontal = horizontalInset),
            )
        }
        RelayListToolbar(
            isLocalWorkspace = isLocalWorkspace,
            enabled = !state.busy && !state.ccsImporting,
            onAdd = { onNavigate(RelayManageRoute.Editor(null, fromDetail = false)) },
            onSync = { onNavigate(RelayManageRoute.CcsSync) },
            onRefresh = onRefresh,
            modifier = Modifier.padding(horizontal = horizontalInset, vertical = 8.dp),
        )
        HorizontalDivider(modifier = Modifier.padding(horizontal = horizontalInset), thickness = 0.5.dp, color = p.hairline)
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
            contentPadding = PaddingValues(start = horizontalInset, end = horizontalInset, top = 10.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            state.effectiveError?.takeIf { it.isNotBlank() }?.let { error ->
                item(key = "relay_error") { GlassInlineBanner(error) }
            }
            if (state.relays.isEmpty()) {
                item(key = "relay_empty") {
                    GlassEmptyState("尚未添加中转站", if (isLocalWorkspace) "添加后可用本机密钥直连厂商。" else "可手动添加或从 CC-Switch 同步。")
                }
            }
            items(state.relays, key = { "relay_site_${it.id}" }) { profile ->
                RelayProfileSummaryRow(
                    profile = profile, active = profile.enabled && profile.id == activeProfileId,
                    onOpen = { onNavigate(RelayManageRoute.Detail(profile.id)) },
                    modifier = Modifier.animateItem(),
                )
            }
        }
    }
}

@Composable
private fun RelayListToolbar(
    isLocalWorkspace: Boolean,
    enabled: Boolean,
    onAdd: () -> Unit,
    onSync: () -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        GlassPill(
            "添加", onAdd, enabled = enabled, tone = GlassPillTone.Accent,
            size = GlassPillSize.Compact, leadingIcon = Icons.Rounded.Add,
        )
        if (!isLocalWorkspace) {
            GlassPill("同步 CCS", onSync, enabled = enabled, size = GlassPillSize.Compact, leadingIcon = Icons.Rounded.Sync)
        }
        GlassPill("刷新", onRefresh, enabled = enabled, size = GlassPillSize.Compact, leadingIcon = Icons.Rounded.Refresh)
    }
}
