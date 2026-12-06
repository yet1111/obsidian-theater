package com.ye.zhijiantheater.ui.screens.bookshelf

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.LaptopMac
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.PersonAddAlt1
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.ui.designsystem.glass.LiquidGlassVariant
import com.ye.zhijiantheater.ui.designsystem.glass.liquidGlassSurface
import com.ye.zhijiantheater.data.network.TransportMode
import com.ye.zhijiantheater.data.workspace.AppEdition
import com.ye.zhijiantheater.ui.ConnectionState
import com.ye.zhijiantheater.ui.SheetState
import com.ye.zhijiantheater.ui.designsystem.glass.AccessibleGlassIconButton
import com.ye.zhijiantheater.ui.designsystem.glass.FloatingCollapsibleTopBar
import com.ye.zhijiantheater.ui.designsystem.glass.FloatingGlassToolCapsule
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillSize
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillTone
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterActionSheet
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterSheetAction
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterSheetActionGroup
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterSheetSegmentedRow
import com.ye.zhijiantheater.ui.designsystem.glass.pressScale
import com.ye.zhijiantheater.ui.screens.home.HomeActions
import com.ye.zhijiantheater.ui.screens.home.HomeShelfLogic
import com.ye.zhijiantheater.ui.screens.home.ShelfSortMode
import com.ye.zhijiantheater.ui.screens.home.ShelfViewMode
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

@Composable
internal fun ShelfHeader(
    connection: ConnectionState,
    actions: HomeActions,
    collapsed: Boolean,
    searching: Boolean,
    menuOpen: Boolean,
    onToggleSearch: () -> Unit,
    onOpenMenu: () -> Unit,
    onCloseMenu: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalTheaterPalette.current
    val cfg = connection.config
    val dot: Color? = if (AppEdition.allowMacGateway && !connection.isLocalWorkspace) {
        if (connection.transportMode == TransportMode.OFFLINE) p.muted else p.ok
    } else null
    val viewMode = ShelfViewMode.fromGrid(cfg.shelfViewGrid)
    val sortMode = ShelfSortMode.fromId(cfg.shelfSortId)
    val canReturnMac = AppEdition.allowMacGateway && connection.isLocalWorkspace && cfg.accessKey.isNotBlank()
    var addSheetOpen by rememberSaveable { mutableStateOf(false) }

    fun takeMenu(action: () -> Unit) {
        onCloseMenu()
        action()
    }
    fun takeAdd(action: () -> Unit) {
        addSheetOpen = false
        action()
    }

    FloatingCollapsibleTopBar(
        title = "书架",
        collapsed = collapsed || searching,
        dot = dot,
        modifier = modifier,
    ) {
        if (canReturnMac) {
            GlassPill(
                label = "回 Mac",
                onClick = actions.settings.enterMac,
                selected = true,
                tone = GlassPillTone.Accent,
                size = GlassPillSize.Compact,
                leadingIcon = Icons.Rounded.LaptopMac,
            )
        }
        AccessibleGlassIconButton(
            icon = Icons.Rounded.Search,
            contentDescription = if (searching) "关闭搜索" else "搜索书架",
            onClick = onToggleSearch,
            active = searching,
            iconSize = 21.dp,
            touchSize = 44.dp,
            visualSize = 36.dp,
        )
        AccessibleGlassIconButton(
            icon = Icons.Rounded.MoreHoriz,
            contentDescription = "书架选项",
            onClick = onOpenMenu,
            iconSize = 21.dp,
            touchSize = 44.dp,
            visualSize = 36.dp,
        )
        AccessibleGlassIconButton(
            icon = Icons.Rounded.Add,
            contentDescription = "新建或导入藏书",
            onClick = { addSheetOpen = true },
            tint = p.accent,
            iconSize = 23.dp,
            touchSize = 44.dp,
            visualSize = 36.dp,
        )
    }

    TheaterActionSheet(
        visible = addSheetOpen,
        title = "新建藏书",
        subtitle = "用 AI 灵感共创设定，或从本机导入角色卡",
        onDismiss = { addSheetOpen = false },
    ) {
        TheaterSheetActionGroup(
            actions = listOf(
                TheaterSheetAction(
                    icon = Icons.Rounded.AutoAwesome,
                    label = "AI 灵感创作人设卡",
                    subtitle = "写一句灵感，由 AI 访谈共创角色、世界书与开场白",
                    onClick = { takeAdd(actions.openCardForge) },
                ),
                TheaterSheetAction(
                    icon = Icons.Rounded.PersonAddAlt1,
                    label = "从本机导入角色卡",
                    subtitle = "导入 PNG / JSON 角色设定开启新书",
                    onClick = { takeAdd(actions.importCard) },
                ),
            ),
        )
    }

    TheaterActionSheet(
        visible = menuOpen,
        title = "书架选项",
        subtitle = HomeShelfLogic.shelfOptionsSubtitle(cfg.shelfViewGrid, sortMode),
        onDismiss = onCloseMenu,
    ) {
        TheaterSheetSegmentedRow(
            title = "陈列方式",
            items = ShelfViewMode.entries,
            selected = viewMode,
            label = ShelfViewMode::label,
            icon = { mode -> if (mode == ShelfViewMode.GRID) Icons.Rounded.GridView else Icons.Rounded.ViewAgenda },
            onSelect = { mode -> actions.vault.setShelfViewGrid(mode == ShelfViewMode.GRID) },
        )
        TheaterSheetSegmentedRow(
            title = "排序方式",
            items = ShelfSortMode.entries,
            selected = sortMode,
            label = ShelfSortMode::label,
            onSelect = actions.vault::setShelfSortId,
        )
        TheaterSheetActionGroup(
            title = "藏书管理",
            actions = buildList {
                if (canReturnMac) {
                    add(
                        TheaterSheetAction(
                            icon = Icons.Rounded.LaptopMac,
                            label = "切回 Mac 工作区",
                            subtitle = "立即恢复 Mac 书架、agy 模型与剧照联动",
                            onClick = { takeMenu(actions.settings.enterMac) },
                        ),
                    )
                }
                add(
                    TheaterSheetAction(
                        icon = Icons.Rounded.Inventory2,
                        label = "备份与恢复",
                        subtitle = "口令加密导出或找回全部藏书与章节档案",
                        onClick = { takeMenu { actions.settings.openSheet(SheetState.BackupRestore) } },
                    ),
                )
            },
        )
        TheaterSheetActionGroup(
            title = "隐私保护",
            actions = listOf(
                TheaterSheetAction(
                    icon = Icons.Rounded.VisibilityOff,
                    label = "防社死伪装",
                    subtitle = "任意界面双指下滑亦可秒切备忘录",
                    onClick = { takeMenu(actions.settings.disguise) },
                ),
            ),
        )
    }
}

@Composable
internal fun ShelfSearchBar(query: String, update: (String) -> Unit, close: () -> Unit) {
    val p = LocalTheaterPalette.current
    val focus = remember { FocusRequester() }
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val keyboard = LocalSoftwareKeyboardController.current
    val capsuleShape = RoundedCornerShape(14.dp)
    val rim = if (focused) p.accent.copy(alpha = 0.50f) else p.hairline

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 44.dp)
                .liquidGlassSurface(
                    shape = capsuleShape,
                    variant = LiquidGlassVariant.REGULAR,
                    borderColor = rim,
                    glintInset = 14.dp,
                )
                .padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Search, null, Modifier.size(18.dp), tint = if (focused) p.accent else p.muted)
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) {
                    Text(
                        "按书名或角色筛选书架…",
                        color = p.muted.copy(alpha = 0.85f),
                        fontSize = 14.sp,
                        fontStyle = FontStyle.Normal,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = update,
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    singleLine = true,
                    interactionSource = source,
                    cursorBrush = SolidColor(p.accent),
                    textStyle = TextStyle(color = p.ink, fontSize = 14.5.sp, fontStyle = FontStyle.Normal),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                )
            }
            if (query.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .pressScale(onClick = { update("") }, pressedScale = 0.9f, role = Role.Button),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(p.ink.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Close, "清除搜索", Modifier.size(13.dp), tint = p.inkSecondary)
                    }
                }
            }
        }
        Box(
            modifier = Modifier
                .heightIn(min = 44.dp)
                .pressScale(onClick = close, pressedScale = 0.94f, role = Role.Button)
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "取消",
                color = p.accent,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                fontStyle = FontStyle.Normal,
            )
        }
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
}
