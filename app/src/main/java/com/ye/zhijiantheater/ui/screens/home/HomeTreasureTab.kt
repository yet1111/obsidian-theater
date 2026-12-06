package com.ye.zhijiantheater.ui.screens.home

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.SortByAlpha
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.model.VolumeColophonCard
import com.ye.zhijiantheater.data.vault.HomeTreasury
import com.ye.zhijiantheater.data.vault.SavedBookCardDetail
import com.ye.zhijiantheater.data.vault.SavedQuote
import com.ye.zhijiantheater.ui.Async
import com.ye.zhijiantheater.ui.ConnectionState
import com.ye.zhijiantheater.ui.SheetState
import com.ye.zhijiantheater.ui.TreasuryTab
import com.ye.zhijiantheater.ui.components.LocalDisguiseActive
import com.ye.zhijiantheater.ui.designsystem.glass.AccessibleGlassIconButton
import com.ye.zhijiantheater.ui.designsystem.glass.AsyncContent
import com.ye.zhijiantheater.ui.designsystem.glass.FloatingCollapsibleTopBar
import com.ye.zhijiantheater.ui.designsystem.glass.FloatingGlassToolCapsule
import com.ye.zhijiantheater.ui.designsystem.glass.GlassEmptyState
import com.ye.zhijiantheater.ui.designsystem.glass.GlassInlineBanner
import com.ye.zhijiantheater.ui.designsystem.glass.LiquidSegmentedControl
import com.ye.zhijiantheater.ui.designsystem.glass.LocalFloatingBottomBarInset
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterActionSheet
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterSheetAction
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterSheetActionGroup
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterSheetSegmentedRow
import com.ye.zhijiantheater.ui.designsystem.glass.pressScale
import com.ye.zhijiantheater.ui.screens.HomeDeleteDialog
import com.ye.zhijiantheater.ui.screens.treasury.ColophonCard
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.TheaterFonts
import com.ye.zhijiantheater.ui.toError
import com.ye.zhijiantheater.ui.toLoading
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun HomeTreasureTab(
    connection: ConnectionState,
    rendering: Boolean,
    covered: Boolean,
    actions: HomeActions,
) {
    val owner = connection.workspace
    val scope = rememberCoroutineScope()
    val disguised = LocalDisguiseActive.current
    var revision by remember { mutableIntStateOf(0) }
    var tab by rememberSaveable { mutableStateOf(TreasuryTab.HIGHLIGHTS) }
    var sort by rememberSaveable { mutableStateOf(TreasureSort.NEWEST) }
    var menuOpen by remember { mutableStateOf(false) }
    var state by remember(owner) { mutableStateOf<Async<HomeTreasury>>(Async.Loading()) }
    var delete by remember(owner) { mutableStateOf<VolumeColophonCard?>(null) }
    var importBookId by rememberSaveable(owner) { mutableStateOf<String?>(null) }
    var choosingBook by rememberSaveable(owner) { mutableStateOf(false) }
    var expandedStillGroups by rememberSaveable(owner) { mutableStateOf<List<String>>(emptyList()) }
    var stillGroupsInitialized by rememberSaveable(owner) { mutableStateOf(false) }
    var viewingCard by remember(owner) { mutableStateOf<SavedBookCardDetail?>(null) }
    var renamingCard by remember(owner) { mutableStateOf<SavedBookCardDetail?>(null) }
    LaunchedEffect(disguised) {
        if (disguised) {
            menuOpen = false
            choosingBook = false
            viewingCard = null
            renamingCard = null
        }
    }
    val canImport = HomeShelfLogic.canImportTreasureImage(
        isLocal = connection.isLocalWorkspace,
        isOfflineCache = connection.isOfflineCache,
        standalone = connection.standaloneMode,
        hasBooks = connection.novels.isNotEmpty(),
    )
    val onPickedImage: (Uri?) -> Unit = { uri ->
        val targetId = importBookId
        importBookId = null
        if (uri != null && !targetId.isNullOrBlank()) {
            actions.gallery.importFromUri(targetId, uri) {
                if (targetId !in expandedStillGroups) expandedStillGroups = expandedStillGroups + targetId
                stillGroupsInitialized = true
                revision++
            }
        }
    }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia(), onPickedImage)
    val docPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(), onPickedImage)
    fun launchImagePicker(bookId: String) {
        importBookId = bookId
        val req = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        runCatching { photoPicker.launch(req) }.onFailure {
            runCatching { docPicker.launch(arrayOf("image/*")) }.onFailure {
                importBookId = null
                actions.toast("无法打开相册或文件选择器")
            }
        }
    }
    val requestImportImage: (() -> Unit)? = if (canImport) {
        {
            val books = HomeShelfLogic.importTargetBooks(connection.novels, connection.config.lastProjectId)
            when (books.size) {
                0 -> actions.toast("请先导入或打开一本书，再添加图片")
                1 -> launchImagePicker(books.single().id)
                else -> choosingBook = true
            }
        }
    } else null
    val requestImportForBook: ((String) -> Unit)? = if (canImport) ({ bookId -> launchImagePicker(bookId) }) else null
    LaunchedEffect(owner, connection.novels, revision, covered) {
        if (covered) return@LaunchedEffect
        state = state.toLoading()
        try {
            state = Async.Success(actions.vault.loadGlobalTreasury(owner, connection.novels))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            state = state.toError("读取珍藏失败，请重试")
        }
    }

    val listState = rememberLazyListState()
    val collapsePx = with(LocalDensity.current) { 42.dp.roundToPx() }
    val collapsed by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > collapsePx
        }
    }
    LaunchedEffect(tab) {
        listState.scrollToItem(0)
    }

    Box(Modifier.fillMaxSize()) {
        AsyncContent(state, onRetry = { revision++ }, loadingLabel = "正在翻开珍藏…") { data, _, error ->
            TreasureScrollBody(
                view = TreasureViewState(tab, sort, data, error, rendering),
                listState = listState,
                actions = actions,
                stillGroupsState = StillGroupsState(
                    expandedKeys = expandedStillGroups.toSet(),
                    initialized = stillGroupsInitialized,
                    onUpdate = { next ->
                        expandedStillGroups = next.toList()
                        stillGroupsInitialized = true
                    },
                    onImportGeneral = requestImportImage,
                    onImportForBook = requestImportForBook,
                    onOpenCard = { bookId ->
                        scope.launch {
                            val detail = runCatching { actions.vault.loadBookCardDetail(owner, bookId) }.getOrNull()
                            if (detail != null) viewingCard = detail else actions.toast("找不到该书的人设卡记录")
                        }
                    },
                ),
                callbacks = TreasureCallbacks(
                    onSelectTab = { tab = it },
                    onRetry = { revision++ },
                    onDeleteColophon = { delete = it },
                    onStillsChanged = { revision++ },
                ),
            )
        }
        FloatingCollapsibleTopBar(
            title = "珍藏",
            collapsed = collapsed,
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            AccessibleGlassIconButton(
                icon = Icons.Rounded.MoreHoriz,
                contentDescription = "珍藏菜单",
                onClick = { menuOpen = true },
            )
        }
    }

    TreasureOptionsSheet(
        visible = menuOpen,
        sort = sort,
        onDismiss = { menuOpen = false },
        onSort = { sort = it },
        onExport = {
            menuOpen = false
            actions.settings.openSheet(SheetState.BackupRestore)
        },
    )
    val targetBooks = remember(connection.novels, connection.config.lastProjectId) {
        HomeShelfLogic.importTargetBooks(connection.novels, connection.config.lastProjectId)
    }
    HomeTreasureBookPickerSheet(
        visible = choosingBook && !disguised && targetBooks.isNotEmpty(),
        books = targetBooks,
        lastProjectId = connection.config.lastProjectId,
        onDismiss = { choosingBook = false },
        onSelect = { book ->
            choosingBook = false
            launchImagePicker(book.id)
        },
    )
    HomeTreasureCardViewerSheet(
        detail = viewingCard,
        onRequestRename = { renamingCard = viewingCard },
        onToast = actions.toast,
        onDismiss = { viewingCard = null },
    )
    renamingCard?.let { card ->
        HomeBookRenameDialog(
            initialTitle = card.title,
            onConfirm = { next ->
                renamingCard = null
                actions.vault.renameLocalBook(owner, card.projectId, next) { updated ->
                    viewingCard = viewingCard?.takeIf { it.projectId == card.projectId }?.copy(title = updated)
                    revision++
                }
            },
            onDismiss = { renamingCard = null },
        )
    }
    delete?.let { card ->
        HomeDeleteDialog("删除这张卷尾页？", "《${card.novelTitle}》的章节正文会保留。", { delete = null }) {
            delete = null
            scope.launch {
                try {
                    actions.vault.deleteHomeColophon(owner, card)
                    revision++
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    actions.toast("删除卷尾页失败，请重试")
                }
            }
        }
    }
}

private data class TreasureViewState(
    val tab: TreasuryTab,
    val sort: TreasureSort,
    val data: HomeTreasury,
    val error: String?,
    val rendering: Boolean,
)

private data class TreasureCallbacks(
    val onSelectTab: (TreasuryTab) -> Unit,
    val onRetry: () -> Unit,
    val onDeleteColophon: (VolumeColophonCard) -> Unit,
    val onStillsChanged: () -> Unit,
)

private data class StillGroupsState(
    val expandedKeys: Set<String>,
    val initialized: Boolean,
    val onUpdate: (Set<String>) -> Unit,
    val onImportGeneral: (() -> Unit)?,
    val onImportForBook: ((String) -> Unit)?,
    val onOpenCard: ((String) -> Unit)? = null,
)

@Composable
private fun TreasureScrollBody(
    view: TreasureViewState,
    listState: androidx.compose.foundation.lazy.LazyListState,
    actions: HomeActions,
    stillGroupsState: StillGroupsState,
    callbacks: TreasureCallbacks,
) {
    val tab = view.tab
    val sort = view.sort
    val data = view.data
    val error = view.error
    val rendering = view.rendering
    val p = LocalTheaterPalette.current
    val disguised = LocalDisguiseActive.current
    val exportingQuote by actions.vault.exportingHomeQuote.collectAsState()
    val galleryBusy by actions.gallery.busy.collectAsState()
    var modals by remember { mutableStateOf(HomeTreasureModals()) }
    LaunchedEffect(disguised) {
        if (disguised) modals = HomeTreasureModals()
    }
    val quotes = remember(data, sort) { HomeShelfLogic.treasures(data.quotes, sort, { it.title }, { it.quote.savedAt }) }
    val stillGroups = remember(data, sort) { HomeShelfLogic.groupStillsByBook(data.stills, sort, data.cardBooks) }
    val resolvedExpanded = remember(stillGroups, stillGroupsState.expandedKeys, stillGroupsState.initialized) {
        HomeShelfLogic.resolveExpandedStillGroups(stillGroups, stillGroupsState.expandedKeys, stillGroupsState.initialized)
    }
    val cards = remember(data, sort) { HomeShelfLogic.treasures(data.colophons, sort, { it.novelTitle }, { it.createdAt }) }
    val stillActions = StillGroupActions(
        resolveUrl = actions.resolveUrl,
        onPreview = { modals = modals.copy(still = it) },
        onOpenEdit = { modals = modals.copy(editing = it.toEditableItem()) },
        onToggleGroup = { key -> stillGroupsState.onUpdate(HomeShelfLogic.toggleStillGroup(resolvedExpanded, key)) },
        onToggleAll = { expandAll ->
            stillGroupsState.onUpdate(if (expandAll) stillGroups.mapTo(mutableSetOf()) { it.groupKey } else emptySet())
        },
        onImportGeneral = stillGroupsState.onImportGeneral,
        onImportForBook = stillGroupsState.onImportForBook,
        onOpenCard = stillGroupsState.onOpenCard,
    )
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottomInset = LocalFloatingBottomBarInset.current
    val summaryText = "${data.quotes.size} 句摘录 · ${data.stills.size} 张剧照 · ${data.colophons.size} 页卷尾"

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = statusTop + 56.dp,
            bottom = 20.dp + bottomInset,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "treasure-large-title") {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "珍藏",
                    color = p.ink,
                    fontSize = 34.sp,
                    lineHeight = 41.sp,
                    fontWeight = FontWeight.Bold,
                    fontStyle = FontStyle.Normal,
                )
                Text(
                    text = summaryText,
                    color = p.muted,
                    fontSize = 12.sp,
                    fontStyle = FontStyle.Normal,
                )
            }
        }
        item(key = "treasure-segments") {
            LiquidSegmentedControl(
                items = TreasuryTab.entries,
                selected = tab,
                label = {
                    when (it) {
                        TreasuryTab.HIGHLIGHTS -> "金句本"
                        TreasuryTab.SCENES -> "剧照册"
                        TreasuryTab.COLOPHONS -> "卷尾页"
                    }
                },
                select = callbacks.onSelectTab,
            )
        }
        if (error != null) {
            item(key = "treasure-error") {
                GlassInlineBanner(error, actionLabel = "重试", onAction = callbacks.onRetry)
            }
        }
        when (tab) {
            TreasuryTab.HIGHLIGHTS -> {
                if (quotes.isEmpty()) {
                    item(key = "quotes-empty") {
                        GlassEmptyState("等一句值得留下的话", "阅读时珍藏喜欢的段落，它就会出现在这里。")
                    }
                }
                itemsIndexed(quotes, key = { idx, it -> "q:$idx:${it.quote.id}:${it.quote.savedAt}" }) { _, row ->
                    TreasureQuoteCard(row = row, onClick = { modals = modals.copy(quote = row) })
                }
            }
            TreasuryTab.SCENES -> homeStillGroupsContent(
                groups = stillGroups,
                expandedKeys = resolvedExpanded,
                galleryBusy = galleryBusy,
                actions = stillActions,
            )
            TreasuryTab.COLOPHONS -> {
                if (cards.isEmpty()) {
                    item(key = "colophons-empty") {
                        GlassEmptyState("等故事写满一卷", "封卷续写后，这里会留下专属的卷尾纪念页。")
                    }
                }
                items(cards, key = { "c:${it.id}" }) { card ->
                    ColophonCard(card, rendering, actions.resolveUrl, { actions.exportCard(card) }, { callbacks.onDeleteColophon(card) })
                }
            }
        }
    }
    HomeTreasureModalsHost(
        modals = modals,
        exportBusy = rendering || exportingQuote,
        actions = actions,
        onModalsChange = { modals = it },
        onStillsChanged = callbacks.onStillsChanged,
    )
}

@Composable
private fun TreasureQuoteCard(row: SavedQuote, onClick: () -> Unit) {
    val p = LocalTheaterPalette.current
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(onClick = onClick, pressedScale = 0.985f)
            .clip(shape)
            .background(p.card, shape)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = row.quote.text,
            color = p.ink,
            fontFamily = TheaterFonts.serif,
            fontSize = 15.sp,
            lineHeight = 25.sp,
            fontStyle = FontStyle.Normal,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "《${row.title}》",
                modifier = Modifier.weight(1f),
                color = p.inkSecondary,
                fontSize = 12.sp,
                fontStyle = FontStyle.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "书摘明信片 ›",
                color = p.accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                fontStyle = FontStyle.Normal,
            )
        }
    }
}

@Composable
private fun TreasureOptionsSheet(
    visible: Boolean,
    sort: TreasureSort,
    onDismiss: () -> Unit,
    onSort: (TreasureSort) -> Unit,
    onExport: () -> Unit,
) {
    TheaterActionSheet(
        visible = visible,
        title = "珍藏选项",
        subtitle = if (sort == TreasureSort.NEWEST) "当前按最新优先排列" else "当前按书名排列",
        onDismiss = onDismiss,
    ) {
        TheaterSheetSegmentedRow(
            title = "排序方式",
            items = TreasureSort.entries,
            selected = sort,
            label = { if (it == TreasureSort.NEWEST) "最新优先" else "按书名" },
            icon = { if (it == TreasureSort.NEWEST) Icons.Rounded.Schedule else Icons.Rounded.SortByAlpha },
            onSelect = onSort,
        )
        TheaterSheetActionGroup(
            title = "资产归档",
            actions = listOf(
                TheaterSheetAction(
                    icon = Icons.Rounded.Inventory2,
                    label = "备份与导出",
                    subtitle = "加密打包全部书目、档案与珍藏",
                    onClick = onExport,
                ),
            ),
        )
    }
}
