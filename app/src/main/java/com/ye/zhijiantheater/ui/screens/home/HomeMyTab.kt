package com.ye.zhijiantheater.ui.screens.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ye.zhijiantheater.BuildConfig
import com.ye.zhijiantheater.data.local.VaultPlayerPersonaEntity
import com.ye.zhijiantheater.data.persona.PlayerPersonaImagePaths
import com.ye.zhijiantheater.data.workspace.AppEdition
import com.ye.zhijiantheater.ui.ConnectionState
import com.ye.zhijiantheater.ui.PlayerPersonaController
import com.ye.zhijiantheater.ui.RelayState
import com.ye.zhijiantheater.ui.SheetState
import com.ye.zhijiantheater.ui.components.PortraitAvatar
import com.ye.zhijiantheater.ui.designsystem.glass.*
import com.ye.zhijiantheater.ui.screens.sheets.StudySettingsActions
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.TheaterAtmosphere
import com.ye.zhijiantheater.ui.theme.TheaterFonts

@Composable
internal fun HomeMyTab(
    connection: ConnectionState,
    relay: RelayState,
    personas: PlayerPersonaController,
    actions: StudySettingsActions,
    page: (HomeSubpage) -> Unit,
) {
    val p = LocalTheaterPalette.current
    val mood = TheaterAtmosphere.fromId(connection.config.atmosphereId).label
    val personaState by personas.uiState.collectAsStateWithLifecycle()
    val defaultPersona = remember(personaState.personas) { personaState.personas.firstOrNull { it.isDefault } }
    val scrollState = rememberScrollState()
    val collapsePx = with(LocalDensity.current) { 42.dp.roundToPx() }
    val collapsed by remember { derivedStateOf { scrollState.value > collapsePx } }
    val bottomInset = LocalFloatingBottomBarInset.current
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    LaunchedEffect(connection.workspace.ownerKey) {
        personas.refresh()
    }
    Box(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(start = 16.dp, end = 16.dp, top = statusTop + 56.dp, bottom = 20.dp + bottomInset),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                Text(
                    text = "我的",
                    color = p.ink,
                    fontSize = 34.sp,
                    lineHeight = 41.sp,
                    fontWeight = FontWeight.Bold,
                    fontStyle = FontStyle.Normal,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "v${BuildConfig.VERSION_NAME.substringBefore('-')}",
                    color = p.muted,
                    fontSize = 12.sp,
                    fontStyle = FontStyle.Normal,
                    modifier = Modifier.padding(bottom = 6.dp),
                )
            }
            if (AppEdition.isPublicEdition) {
                MyPublicModelEntrySection(connection, relay, page)
            }
            MyPersonaLibraryEntrySection(
                defaultPersona = defaultPersona,
                totalCount = personaState.personas.size,
                onOpen = { personas.openLibrary(null) },
            )
            GroupedInsetSection(header = "藏书与隐私") {
                GlassMenuRow(
                    icon = Icons.Rounded.Lock,
                    title = "藏书备份与恢复",
                    subtitle = "口令加密打包全部书目、档案与珍藏",
                    onClick = { actions.openSheet(SheetState.BackupRestore) },
                )
                GroupedInsetDivider(startInset = 54.dp)
                GlassMenuRow(
                    icon = Icons.Rounded.VisibilityOff,
                    title = "隐私伪装",
                    subtitle = "任意界面双指下滑秒切备忘录",
                    onClick = { page(HomeSubpage.MY_PRIVACY) },
                )
            }
            GroupedInsetSection(header = "阅读与诊断") {
                GlassMenuRow(
                    icon = Icons.Rounded.Palette,
                    title = "阅读外观",
                    subtitle = "三套极简外观与阅读偏好",
                    onClick = { page(HomeSubpage.MY_APPEARANCE) },
                    badge = mood,
                )
                GroupedInsetDivider(startInset = 54.dp)
                GlassMenuRow(
                    icon = Icons.Rounded.Info,
                    title = "关于与诊断",
                    subtitle = "版本信息、空间占用与诊断日志",
                    onClick = { page(HomeSubpage.MY_ABOUT) },
                )
            }
        }
        FloatingCollapsibleTopBar(
            title = "我的",
            collapsed = collapsed,
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }
}

@Composable
private fun MyPublicModelEntrySection(
    connection: ConnectionState,
    relay: RelayState,
    page: (HomeSubpage) -> Unit,
) {
    val choices = remember(relay.relays) { HomeShelfLogic.models(relay.relays, emptyList()) }
    val active = choices.find { it.id == connection.config.selectedModel }
    val subtitle = when {
        active != null -> "当前主力 · ${active.label}"
        choices.isNotEmpty() -> "已连接通道，待选定主力模型"
        else -> "粘贴任意厂商 API Key 即可续写与造卡"
    }
    val badge = when {
        active != null -> "已就绪"
        choices.isNotEmpty() -> "待选择"
        else -> "去接入"
    }
    GroupedInsetSection(header = "对话与生图") {
        GlassMenuRow(
            icon = Icons.Rounded.AutoAwesome,
            title = "模型与费用",
            subtitle = subtitle,
            onClick = { page(HomeSubpage.MY_MODELS) },
            badge = badge,
        )
    }
}

@Composable
private fun MyPersonaLibraryEntrySection(
    defaultPersona: VaultPlayerPersonaEntity?,
    totalCount: Int,
    onOpen: () -> Unit,
) {
    val p = LocalTheaterPalette.current
    GroupedInsetSection(header = "主控身份库") {
        if (defaultPersona != null) {
            val avatarUrl = remember(defaultPersona.personaId, defaultPersona.avatarSha256) {
                if (defaultPersona.avatarSha256.isNotBlank()) {
                    PlayerPersonaImagePaths.path(defaultPersona.personaId, defaultPersona.avatarSha256)
                } else {
                    ""
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .pressScale(onClick = onOpen, pressedScale = 0.985f)
                    .padding(horizontal = 14.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PortraitAvatar(imageUrl = avatarUrl, contentDescription = defaultPersona.displayName, size = 44.dp)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = defaultPersona.displayName,
                        color = p.ink,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        fontStyle = FontStyle.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = defaultPersona.tagline.ifBlank {
                            defaultPersona.personaText.ifBlank { "默认身份 · 跨书一键切换" }
                        },
                        color = p.muted,
                        fontSize = 12.sp,
                        fontStyle = FontStyle.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "$totalCount 套",
                    color = p.muted,
                    fontSize = 13.5.sp,
                    fontStyle = FontStyle.Normal,
                )
                Spacer(Modifier.width(4.dp))
                Icon(Icons.Rounded.ChevronRight, null, tint = p.muted.copy(alpha = 0.55f), modifier = Modifier.size(18.dp))
            }
        } else {
            val subtitle = if (totalCount > 0) {
                "已收藏 $totalCount 套身份面具 · 未设全局默认"
            } else {
                "独立创建或 AI 共创你的多套身份与头像，跨书一键切换"
            }
            GlassMenuRow(
                icon = Icons.Rounded.Badge,
                title = "身份面具库",
                subtitle = subtitle,
                onClick = onOpen,
                badge = if (totalCount > 0) "$totalCount 套" else "新建",
            )
        }
    }
}
