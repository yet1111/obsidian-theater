package com.ye.zhijiantheater.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.network.TransportMode
import com.ye.zhijiantheater.data.workspace.AppEdition
import com.ye.zhijiantheater.ui.Async
import com.ye.zhijiantheater.ui.SheetState
import com.ye.zhijiantheater.ui.components.overlays.VaultSyncNoticeCard
import com.ye.zhijiantheater.ui.components.rememberProseMotionEnabled
import com.ye.zhijiantheater.ui.designsystem.glass.*
import com.ye.zhijiantheater.ui.screens.bookshelf.*
import com.ye.zhijiantheater.ui.screens.home.*
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.TheaterMotion
import com.ye.zhijiantheater.ui.toError
import com.ye.zhijiantheater.ui.toLoading
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.CancellationException

private val ShelfTopOverlaySaver = listSaver<ShelfTopOverlayState, Any>(
    save = { listOf(it.searching, it.query) },
    restore = {
        ShelfTopOverlayState(
            searching = it.getOrNull(0) as? Boolean ?: false,
            query = it.getOrNull(1) as? String ?: "",
            menuOpen = false,
        )
    },
)

@Composable
internal fun BookshelfScreen(state: HomeState, actions: HomeActions) {
    val p = LocalTheaterPalette.current
    val visibleTabs = remember { HomeShelfLogic.visibleTabs(AppEdition.isPublicEdition) }
    var tab by rememberSaveable { mutableStateOf(HomeTab.BOOKSHELF) }
    var page by rememberSaveable { mutableStateOf<HomeSubpage?>(null) }
    var parentPage by rememberSaveable { mutableStateOf<HomeSubpage?>(null) }
    var overlay by rememberSaveable(state.connection.workspace, stateSaver = ShelfTopOverlaySaver) {
        mutableStateOf(ShelfTopOverlayState())
    }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val hazeState = remember { HazeState() }
    val motionEnabled = rememberProseMotionEnabled()

    fun updateOverlay(transform: (ShelfTopOverlayState) -> ShelfTopOverlayState) {
        val next = transform(overlay)
        overlay = next
        if (!next.searching) {
            focusManager.clearFocus()
            keyboard?.hide()
        }
    }
    fun openSubpage(target: HomeSubpage) {
        parentPage = if (page == HomeSubpage.MY_MODELS && target != HomeSubpage.MY_MODELS) page else null
        page = target
    }
    fun closeSubpage() {
        val backTarget = parentPage
        parentPage = null
        page = backTarget
    }
    fun openModelsArea() {
        if (AppEdition.isPublicEdition) {
            tab = HomeTab.MY
            openSubpage(HomeSubpage.MY_MODELS)
        } else {
            tab = HomeTab.ENGINE
        }
    }

    LaunchedEffect(tab) {
        if (tab != HomeTab.BOOKSHELF && overlay.menuOpen) updateOverlay(HomeShelfLogic::closeShelfMenu)
    }
    val holder = rememberSaveableStateHolder()
    val back = HomeShelfLogic.back(tab, page, overlay.searching)
    BackHandler(enabled = !state.overlayOpen && !overlay.menuOpen && back != HomeBack.SYSTEM) {
        when (back) {
            HomeBack.CLOSE_PAGE -> closeSubpage()
            HomeBack.CLOSE_SEARCH -> updateOverlay { ShelfTopOverlayState() }
            HomeBack.RETURN_SHELF -> tab = HomeTab.BOOKSHELF
            HomeBack.SYSTEM -> Unit
        }
    }

    val statusTopDp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottomDp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val floatingBarInset = 86.dp + navBottomDp
    val subpageTopInset = statusTopDp + 56.dp
    val engineReady = when {
        state.relay.effectiveError != null -> false
        state.connection.isLocalWorkspace || state.connection.standaloneMode -> state.relay.relays.any { it.enabled }
        else -> state.connection.transportMode != TransportMode.OFFLINE
    }

    AnimatedContent(
        targetState = page,
        transitionSpec = {
            if (!motionEnabled) {
                fadeIn(tween(0)) togetherWith fadeOut(tween(0))
            } else if (targetState != null && initialState == null) {
                (slideInHorizontally(TheaterMotion.transitionSpring()) { it / 5 } + fadeIn(tween(180))) togetherWith
                    (slideOutHorizontally(TheaterMotion.transitionSpring()) { -it / 10 } + fadeOut(tween(140)))
            } else if (targetState == null && initialState != null) {
                (slideInHorizontally(TheaterMotion.transitionSpring()) { -it / 10 } + fadeIn(tween(160))) togetherWith
                    (slideOutHorizontally(TheaterMotion.transitionSpring()) { it / 4 } + fadeOut(tween(150)))
            } else {
                fadeIn(tween(160)) togetherWith fadeOut(tween(120))
            }
        },
        label = "homeSubpageTransition",
    ) { activePage ->
        if (activePage != null) {
            val subHaze = remember(activePage) { HazeState() }
            CompositionLocalProvider(
                LocalHazeState provides subHaze,
                LocalFloatingTopBarInset provides subpageTopInset,
                LocalFloatingBottomBarInset provides navBottomDp,
            ) {
                Box(Modifier.fillMaxSize().background(p.bg)) {
                    Box(Modifier.fillMaxSize().hazeSource(subHaze)) {
                        HomeSubpages(activePage, state.connection, state.relay, actions, ::openSubpage)
                    }
                    FloatingLiquidSubpageTopBar(
                        title = activePage.title,
                        onBack = ::closeSubpage,
                        modifier = Modifier.align(Alignment.TopCenter),
                    )
                }
            }
        } else {
            CompositionLocalProvider(
                LocalHazeState provides hazeState,
                LocalFloatingBottomBarInset provides floatingBarInset,
            ) {
                Box(Modifier.fillMaxSize().background(p.bg)) {
                    Box(Modifier.fillMaxSize().hazeSource(hazeState)) {
                        AnimatedContent(
                            targetState = tab,
                            transitionSpec = {
                                val ms = if (motionEnabled) 180 else 0
                                fadeIn(tween(ms)) togetherWith fadeOut(tween(if (motionEnabled) 130 else 0))
                            },
                            label = "homeTabContent",
                        ) { activeTab ->
                            holder.SaveableStateProvider(activeTab.name + state.connection.workspace.ownerKey) {
                                when (activeTab) {
                                    HomeTab.BOOKSHELF -> ShelfTabContent(
                                        state = state,
                                        actions = actions,
                                        overlay = overlay,
                                        onUpdateOverlay = ::updateOverlay,
                                        onSelectTab = { tab = it },
                                        onOpenModels = ::openModelsArea,
                                    )
                                    HomeTab.TREASURE -> HomeTreasureTab(
                                        state.connection, state.rendering, state.overlayOpen, actions,
                                    )
                                    HomeTab.ENGINE -> HomeEngineTab(
                                        state.connection, state.relay, actions, ::openSubpage,
                                    )
                                    HomeTab.MY -> HomeMyTab(
                                        state.connection, state.relay, actions.playerPersonas, actions.settings, ::openSubpage,
                                    )
                                }
                            }
                        }
                    }
                    FloatingLiquidTabBar(
                        items = visibleTabs,
                        selected = tab,
                        label = HomeTab::label,
                        icon = {
                            when (it) {
                                HomeTab.BOOKSHELF -> Icons.Rounded.AutoStories
                                HomeTab.TREASURE -> Icons.Rounded.CollectionsBookmark
                                HomeTab.ENGINE -> Icons.Rounded.Tune
                                HomeTab.MY -> Icons.Rounded.Person
                            }
                        },
                        dotColor = { item ->
                            if (!AppEdition.isPublicEdition && item == HomeTab.ENGINE) {
                                if (engineReady) p.ok else p.warn
                            } else null
                        },
                        modifier = Modifier.align(Alignment.BottomCenter),
                    ) { tab = it }
                }
            }
        }
    }
}

@Composable
private fun ShelfTabContent(
    state: HomeState,
    actions: HomeActions,
    overlay: ShelfTopOverlayState,
    onUpdateOverlay: ((ShelfTopOverlayState) -> ShelfTopOverlayState) -> Unit,
    onSelectTab: (HomeTab) -> Unit,
    onOpenModels: () -> Unit,
) {
    val gridState = rememberLazyGridState()
    val collapsePx = with(LocalDensity.current) { 36.dp.roundToPx() }
    val collapsed by remember(gridState, collapsePx) {
        derivedStateOf {
            gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > collapsePx
        }
    }
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val motionEnabled = rememberProseMotionEnabled()

    Box(Modifier.fillMaxSize()) {
        ShelfBody(
            state = state,
            actions = actions,
            gridState = gridState,
            topInset = statusTop + 58.dp + (if (overlay.searching) 56.dp else 0.dp),
            query = overlay.query,
            clear = { onUpdateOverlay { HomeShelfLogic.updateSearchQuery(it, "") } },
            select = onSelectTab,
            openModels = onOpenModels,
        )
        Column(Modifier.align(Alignment.TopCenter).fillMaxWidth()) {
            ShelfHeader(
                connection = state.connection,
                actions = actions,
                collapsed = collapsed,
                searching = overlay.searching,
                menuOpen = overlay.menuOpen,
                onToggleSearch = { onUpdateOverlay(HomeShelfLogic::toggleSearch) },
                onOpenMenu = { onUpdateOverlay(HomeShelfLogic::openShelfMenu) },
                onCloseMenu = { onUpdateOverlay(HomeShelfLogic::closeShelfMenu) },
            )
            AnimatedVisibility(
                visible = overlay.searching,
                enter = fadeIn(tween(if (motionEnabled) 180 else 0)) +
                    slideInVertically(tween(if (motionEnabled) 180 else 0)) { -it / 2 },
                exit = fadeOut(tween(if (motionEnabled) 140 else 0)) +
                    slideOutVertically(tween(if (motionEnabled) 140 else 0)) { -it / 2 },
            ) {
                ShelfSearchBar(
                    query = overlay.query,
                    update = { text -> onUpdateOverlay { HomeShelfLogic.updateSearchQuery(it, text) } },
                    close = { onUpdateOverlay { ShelfTopOverlayState() } },
                )
            }
        }
    }
}

@Composable
private fun ShelfBody(
    state: HomeState,
    actions: HomeActions,
    gridState: LazyGridState,
    topInset: androidx.compose.ui.unit.Dp,
    query: String,
    clear: () -> Unit,
    select: (HomeTab) -> Unit,
    openModels: () -> Unit,
) {
    val p = LocalTheaterPalette.current
    val connection = state.connection
    val cfg = connection.config
    val gatewayId = state.connection.config.gatewayId
    val lastRead = connection.lastReadNovel
    val owner = connection.workspace.ownerKey
    val bottomInset = LocalFloatingBottomBarInset.current
    var activity by remember(owner) { mutableStateOf<Async<Map<String, Long>>>(Async.Idle) }
    LaunchedEffect(owner, connection.novels, cfg.lastProjectId) {
        activity = activity.toLoading()
        try {
            activity = Async.Success(actions.vault.loadReadingTimes(connection.workspace, connection.novels))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            activity = activity.toError("读取阅读记录失败")
        }
    }
    val books = remember(
        connection.novels, query, cfg.shelfSortId, cfg.pinnedBookIds, owner, cfg.lastProjectId, activity.dataOrNull,
    ) {
        HomeShelfLogic.books(
            connection.novels, query, ShelfSortMode.fromId(cfg.shelfSortId), cfg.pinnedBookIds, owner,
            cfg.lastProjectId, activity.dataOrNull.orEmpty(),
        )
    }
    val grid = cfg.shelfViewGrid
    var deleteId by rememberSaveable(owner) { mutableStateOf<String?>(null) }
    var renameId by rememberSaveable(owner) { mutableStateOf<String?>(null) }
    val warning = state.error ?: state.relay.effectiveError ?: if (
        connection.isLocalWorkspace && state.relay.relays.none { it.enabled }
    ) "尚未接入主力模型" else null
    var dismissed by rememberSaveable(owner, warning) { mutableStateOf(false) }
    val full: LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }
    val restore = { actions.settings.openSheet(SheetState.BackupRestore) }

    fun entryFor(novel: com.ye.zhijiantheater.data.model.NovelSummary): BookRowEntry {
        val pinned = HomeShelfLogic.pinKey(owner, novel.id) in cfg.pinnedBookIds
        val badge = if (state.writingBook == novel.id) ShelfBadgeKind.WRITING
        else HomeShelfLogic.badge(novel, pinned, state.replyBook == novel.id)
        return BookRowEntry(
            novel = novel,
            badge = badge,
            pinned = pinned,
            onClick = { actions.openBook(novel) },
            menu = BookMenuActions(
                pin = { actions.vault.togglePinBook(connection.workspace, novel.id) },
                treasure = { select(HomeTab.TREASURE) },
                export = restore,
                delete = {
                    if (connection.isLocalWorkspace) deleteId = novel.id
                    else actions.toast("请在电脑端管理这本书")
                },
                rename = if (connection.isLocalWorkspace) ({ renameId = novel.id }) else null,
            ),
        )
    }

    LazyVerticalGrid(
        columns = GridCells.Fixed(if (grid) 3 else 1),
        state = gridState,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = topInset, bottom = 20.dp + bottomInset),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (query.isBlank()) {
            item(key = "large_title", span = full) {
                Text(
                    text = "书架",
                    color = p.ink,
                    fontSize = 34.sp,
                    lineHeight = 41.sp,
                    fontWeight = FontWeight.Bold,
                    fontStyle = FontStyle.Normal,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }
        if (!connection.isLocalWorkspace) item(span = full) {
            VaultSyncNoticeCard(connection, actions.settings.sync)
        }
        if (warning != null && !dismissed) item(span = full) {
            EngineNotice(warning, openModels) { dismissed = true }
        }
        when {
            state.loading && connection.novels.isEmpty() -> item(span = full) {
                Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            connection.novels.isEmpty() -> item(span = full) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassEmptyState(
                        title = "书架尚无藏书",
                        body = "用 AI 共创一张人设卡，或从本机导入角色卡开始阅读。",
                        actionLabel = "AI 创作人设卡",
                        onAction = actions.openCardForge,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GlassPill("导入角色卡", actions.importCard, modifier = Modifier.weight(1f))
                        GlassPill("从备份恢复", restore, modifier = Modifier.weight(1f))
                    }
                    GlassPill("配置主力模型", openModels, tone = GlassPillTone.Subtle, modifier = Modifier.fillMaxWidth())
                }
            }
            books.isEmpty() -> item(span = full) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassEmptyState("未找到匹配书目", "换个书名或角色名试试。")
                    GlassPill("清除搜索", clear)
                }
            }
            else -> {
                if (query.isBlank() && lastRead != null) {
                    item(key = "continue:${gatewayId.length}:$gatewayId:${lastRead.id}", span = full) {
                        ContinueReadingCard(lastRead, actions.resolveUrl, actions.resume)
                    }
                }
                if (!grid) {
                    item(key = "grouped_books:$gatewayId:${books.size}", span = full) {
                        NovelBookGroupedList(
                            entries = books.map(::entryFor),
                            resolveUrl = actions.resolveUrl,
                            header = "全部藏书 · ${books.size}",
                        )
                    }
                } else {
                    item(span = full) {
                        Text(
                            text = "全部藏书 · ${books.size}",
                            color = p.muted,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            fontStyle = FontStyle.Normal,
                            modifier = Modifier.padding(start = 4.dp, top = 2.dp),
                        )
                    }
                    items(books, key = { novel -> "novel:${gatewayId.length}:$gatewayId:${novel.id}" }) { novel ->
                        NovelBookGridCard(entryFor(novel), actions.resolveUrl)
                    }
                }
            }
        }
    }
    connection.novels.find { it.id == renameId }?.let { book ->
        HomeBookRenameDialog(
            initialTitle = book.title.ifBlank { book.name },
            onConfirm = { next ->
                renameId = null
                actions.vault.renameLocalBook(connection.workspace, book.id, next)
            },
            onDismiss = { renameId = null },
        )
    }
    connection.novels.find { it.id == deleteId }?.let { book ->
        HomeDeleteDialog(
            "删除《${book.title.ifBlank { book.name }}》？",
            "本机书目、章节和珍藏将一并移除。",
            { deleteId = null },
        ) {
            deleteId = null
            actions.vault.deleteLocalBook(connection.workspace, book.id)
        }
    }
}

@Composable
internal fun HomeDeleteDialog(title: String, detail: String, dismiss: () -> Unit, delete: () -> Unit) {
    TheaterConfirmDialog(
        title = title,
        message = detail,
        confirmLabel = "删除",
        onConfirm = delete,
        onDismiss = dismiss,
        tone = SheetActionTone.Danger,
    )
}

@Composable
private fun EngineNotice(message: String, open: () -> Unit, dismiss: () -> Unit) {
    val p = LocalTheaterPalette.current
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(p.card, shape)
            .border(0.6.dp, p.warn.copy(alpha = 0.35f), shape)
            .padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "$message · 去配置 ›",
            modifier = Modifier
                .weight(1f)
                .pressScale(onClick = open, pressedScale = 0.985f)
                .padding(vertical = 12.dp),
            color = p.warn,
            fontSize = 13.sp,
            fontStyle = FontStyle.Normal,
            maxLines = 2,
        )
        AccessibleGlassIconButton(
            icon = Icons.Rounded.Close,
            contentDescription = "关闭提醒",
            onClick = dismiss,
            tint = p.inkSecondary,
            iconSize = 18.dp,
            touchSize = 44.dp,
            visualSize = 32.dp,
        )
    }
}
