package com.ye.zhijiantheater.ui.screens.home

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.BuildConfig
import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.ui.Async
import com.ye.zhijiantheater.ui.ConnectionState
import com.ye.zhijiantheater.ui.RelayState
import com.ye.zhijiantheater.ui.components.LocalDisguiseActive
import com.ye.zhijiantheater.ui.components.relay.RelayAction
import com.ye.zhijiantheater.ui.components.relay.RelayEffortSelectorRow
import com.ye.zhijiantheater.ui.components.relay.RelayModelsTabContent
import com.ye.zhijiantheater.ui.components.relay.RelayProfileEditorView
import com.ye.zhijiantheater.ui.designsystem.glass.GlassBadge
import com.ye.zhijiantheater.ui.designsystem.glass.GlassEmptyState
import com.ye.zhijiantheater.ui.designsystem.glass.GlassMenuRow
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassToggleRow
import com.ye.zhijiantheater.ui.designsystem.glass.GroupedInsetDivider
import com.ye.zhijiantheater.ui.designsystem.glass.GroupedInsetSection
import com.ye.zhijiantheater.ui.designsystem.glass.LocalFloatingBottomBarInset
import com.ye.zhijiantheater.ui.designsystem.glass.LocalFloatingTopBarInset
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterActionSheet
import com.ye.zhijiantheater.ui.screens.sheets.AtmospherePicker
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.TheaterAtmosphere
import com.ye.zhijiantheater.ui.theme.TheaterFonts
import kotlinx.coroutines.CancellationException

@Composable
internal fun HomeSubpages(
    page: HomeSubpage,
    connection: ConnectionState,
    relay: RelayState,
    actions: HomeActions,
    onNavigate: (HomeSubpage) -> Unit = {},
) {
    val cfg = connection.config
    val topInset = LocalFloatingTopBarInset.current
    val bottomInset = LocalFloatingBottomBarInset.current
    if (page == HomeSubpage.MY_MODELS) {
        HomeEngineTab(connection, relay, actions, onNavigate, showTopBar = false)
        return
    }
    if (page == HomeSubpage.ENGINE_API) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = topInset, bottom = bottomInset),
        ) {
            RelayModelsTabContent(
                state = relay,
                selectedModelId = cfg.selectedModel,
                onAction = actions.engine.relay,
                modifier = Modifier.weight(1f),
                isLocalWorkspace = connection.isLocalWorkspace,
                horizontalInset = 16.dp,
                showHeader = false,
            )
        }
        return
    }
    val p = LocalTheaterPalette.current
    val disguised = LocalDisguiseActive.current
    var editProfile by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(disguised) {
        if (disguised && editProfile != null) {
            actions.engine.relay(RelayAction.ClearTest)
            editProfile = null
        }
    }
    if (!disguised) relay.relays.find { it.id == editProfile }?.let { profile ->
        val close = {
            actions.engine.relay(RelayAction.ClearTest)
            editProfile = null
        }
        TheaterActionSheet(
            visible = true,
            title = "编辑通道参数",
            subtitle = profile.name,
            onDismiss = close,
            scrollable = false,
            imeAware = true,
        ) {
            RelayProfileEditorView(profile, relay, close, actions.engine.relay, isLocalWorkspace = connection.isLocalWorkspace)
        }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = topInset + 14.dp, bottom = 24.dp + bottomInset),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        when (page) {
            HomeSubpage.ENGINE_ADVANCED -> {
                if (relay.relays.isEmpty()) GlassEmptyState("尚无中转预设", "接入模型后，可以为每条通道设定思考深度。")
                relay.relays.forEach { profile ->
                    RelayPresetCard(
                        profile = profile,
                        busy = relay.busy,
                        onEffort = { actions.engine.effort(profile, it) },
                        onEdit = {
                            actions.engine.relay(RelayAction.ClearTest)
                            editProfile = profile.id
                        },
                    )
                }
            }
            HomeSubpage.MY_APPEARANCE -> {
                val activeMood = TheaterAtmosphere.fromId(cfg.atmosphereId)
                GroupedInsetSection(header = "外观") {
                    Column(Modifier.fillMaxWidth().padding(14.dp)) {
                        AtmospherePicker(activeMood, actions.setAtmosphere, showHeader = false)
                    }
                }
                GroupedInsetSection(header = "阅读体验") {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)) {
                        GlassToggleRow("暖色护眼", "柔和屏幕色温", cfg.eyecareLevel > 0, actions.vault::eyecare)
                        GroupedInsetDivider(startInset = 0.dp)
                        GlassToggleRow("阅读常亮", "保持屏幕点亮", cfg.wakeLock, { actions.settings.wake() })
                        GroupedInsetDivider(startInset = 0.dp)
                        GlassToggleRow("写完轻震", "生成结束时提醒", cfg.vibrateDone, { actions.settings.vibrate() })
                        GroupedInsetDivider(startInset = 0.dp)
                        GlassToggleRow("动作微光", "阅读时呈现细微动效", cfg.actionMotionEnabled, actions.setMotion)
                        GroupedInsetDivider(startInset = 0.dp)
                        GlassToggleRow("常驻顶栏", "阅读时保留顶部导航", cfg.keepTopBarVisible, actions.vault::keepTopBar)
                    }
                }
            }
            HomeSubpage.MY_PRIVACY -> {
                GroupedInsetSection(
                    header = "手势说明",
                    footer = "伪装状态下再次点击右上角「恢复」或按系统返回键即可回到原界面。",
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "双指下滑，立即伪装",
                            color = p.ink,
                            fontFamily = TheaterFonts.serif,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold,
                            fontStyle = FontStyle.Normal,
                        )
                        Text(
                            text = "在书架或阅读时，用两根手指同时向下滑动，画面会瞬间切换为日常备忘录。",
                            color = p.inkSecondary,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            fontStyle = FontStyle.Normal,
                        )
                    }
                }
                GroupedInsetSection {
                    GlassMenuRow(Icons.Rounded.VisibilityOff, "立即试看伪装", "预览备忘录伪装界面", actions.settings.disguise)
                }
            }
            HomeSubpage.MY_ABOUT -> AboutPage(actions.vault::storageBytes, actions.settings.exportLog)
            HomeSubpage.ENGINE_IMAGE -> ImageRelayConfigPage(
                scopeKey = connection.workspace.ownerKey,
                textRelays = relay.relays,
                controller = actions.imageRelay,
            )
            HomeSubpage.ENGINE_API, HomeSubpage.MY_MODELS -> Unit
        }
    }
}

@Composable
private fun RelayPresetCard(profile: RelayProfile, busy: Boolean, onEffort: (String) -> Unit, onEdit: () -> Unit) {
    val p = LocalTheaterPalette.current
    GroupedInsetSection {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = profile.name,
                    modifier = Modifier.weight(1f),
                    color = p.ink,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontStyle = FontStyle.Normal,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                GlassBadge(
                    if (profile.enabled) "已启用" else "已停用",
                    tint = if (profile.enabled) p.ok else p.muted,
                    strong = profile.enabled,
                )
            }
            RelayEffortSelectorRow(profile.reasoningEffort, profile.enabled && !busy, profile.protocol, false, onEffort)
            Text(
                text = "温度 ${profile.temperature ?: "默认"} · 输出上限 ${profile.maxTokens ?: "默认"}",
                color = p.inkSecondary,
                fontSize = 13.sp,
                fontStyle = FontStyle.Normal,
            )
            GlassPill("编辑高级参数", onEdit, leadingIcon = Icons.Rounded.Tune)
        }
    }
}

@Composable
private fun AboutPage(loadStorageBytes: suspend () -> Long, exportLog: () -> Unit) {
    val p = LocalTheaterPalette.current
    var size by remember { mutableStateOf<Async<Long>>(Async.Loading()) }
    LaunchedEffect(Unit) {
        try {
            size = Async.Success(loadStorageBytes())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            size = Async.Error("暂时无法统计")
        }
    }
    val bytes = size.dataOrNull
    val label = if (bytes != null) Formatter.formatFileSize(LocalContext.current, bytes) else size.errorOrNull ?: "统计中…"
    GroupedInsetSection(header = "版本与空间") {
        Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "指尖剧场 · ${BuildConfig.VERSION_NAME}",
                color = p.ink,
                fontFamily = TheaterFonts.serif,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                fontStyle = FontStyle.Normal,
            )
            Text(
                text = "作品、图片与缓存占用 $label",
                color = p.inkSecondary,
                fontSize = 14.sp,
                fontStyle = FontStyle.Normal,
            )
        }
    }
    GroupedInsetSection(header = "排查工具") {
        GlassMenuRow(Icons.Rounded.Description, "导出脱敏诊断日志", "保存至 Documents/指尖剧场，便于分享排查", exportLog)
    }
}
