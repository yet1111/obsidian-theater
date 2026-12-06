package com.ye.zhijiantheater.ui.screens.home

import com.ye.zhijiantheater.data.model.NovelSummary
import com.ye.zhijiantheater.data.model.ModelOption
import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.data.vault.SavedBookCardRef
import com.ye.zhijiantheater.data.vault.SavedStill

enum class HomeTab(val label: String) {
    BOOKSHELF("书架"), TREASURE("珍藏"), ENGINE("引擎"), MY("我的")
}

enum class ShelfViewMode(val label: String) {
    GRID("网格"), LIST("列表");

    companion object {
        fun fromGrid(grid: Boolean) = if (grid) GRID else LIST
    }
}

data class ShelfTopOverlayState(
    val searching: Boolean = false,
    val query: String = "",
    val menuOpen: Boolean = false,
)

enum class ShelfSortMode(val id: String, val label: String) {
    RECENT("recent", "最近阅读"), TITLE("title", "按书名"), PINNED("pinned", "置顶优先");

    companion object {
        fun fromId(id: String) = entries.find { it.id == id } ?: RECENT
    }
}

enum class HomeSubpage(val title: String) {
    ENGINE_API("API Key 与参数配置"), ENGINE_IMAGE("生图接口配置"), ENGINE_ADVANCED("思考深度与高级预设"),
    MY_MODELS("模型与费用"), MY_APPEARANCE("阅读外观"), MY_PRIVACY("隐私伪装"), MY_ABOUT("关于与诊断")
}

enum class ShelfBadgeKind(val label: String, val accented: Boolean = false) {
    WRITING("正在续写", true), YOUR_TURN("轮到你了", true), PINNED("置顶")
}

internal enum class TreasureSort { NEWEST, TITLE }

internal data class StillBookGroup(
    val groupKey: String,
    val projectId: String,
    val title: String,
    val stills: List<SavedStill>,
    val latestTime: Long,
)

enum class HomeBack { CLOSE_PAGE, CLOSE_SEARCH, RETURN_SHELF, SYSTEM }

object HomeShelfLogic {
    fun visibleTabs(isPublicEdition: Boolean): List<HomeTab> =
        if (isPublicEdition) listOf(HomeTab.BOOKSHELF, HomeTab.TREASURE, HomeTab.MY) else HomeTab.entries

    fun toggleSearch(current: ShelfTopOverlayState): ShelfTopOverlayState =
        if (current.searching) ShelfTopOverlayState() else ShelfTopOverlayState(searching = true)

    fun updateSearchQuery(current: ShelfTopOverlayState, query: String): ShelfTopOverlayState =
        if (!current.searching) current else current.copy(query = query)

    fun openShelfMenu(current: ShelfTopOverlayState): ShelfTopOverlayState =
        ShelfTopOverlayState(searching = false, query = "", menuOpen = true)

    fun closeShelfMenu(current: ShelfTopOverlayState): ShelfTopOverlayState =
        current.copy(menuOpen = false)

    fun shelfOptionsSubtitle(grid: Boolean, sort: ShelfSortMode): String =
        "${ShelfViewMode.fromGrid(grid).label} · ${sort.label}"

    fun back(tab: HomeTab, page: HomeSubpage?, searching: Boolean) = when {
        page != null -> HomeBack.CLOSE_PAGE
        searching -> HomeBack.CLOSE_SEARCH
        tab != HomeTab.BOOKSHELF -> HomeBack.RETURN_SHELF
        else -> HomeBack.SYSTEM
    }

    fun pinKey(owner: String, id: String) = "${owner.length}:$owner:$id"

    fun books(novels: List<NovelSummary>, query: String, sort: ShelfSortMode, pins: Set<String>, owner: String,
        lastProject: String, readTimes: Map<String, Long> = emptyMap()): List<NovelSummary> {
        val term = query.trim()
        val recent = compareByDescending<NovelSummary> { it.id == lastProject }
            .thenByDescending { readTimes[it.id] ?: 0L }.thenByDescending { it.lastUpdatedMs }.thenBy { it.id }
        val ordering = when (sort) {
            ShelfSortMode.RECENT -> recent
            ShelfSortMode.TITLE -> compareBy<NovelSummary> { it.title.ifBlank { it.name } }.thenBy { it.id }
            ShelfSortMode.PINNED -> compareByDescending<NovelSummary> { pinKey(owner, it.id) in pins }.then(recent)
        }
        return novels.filter { novel ->
            listOf(novel.title, novel.name, novel.heroineName).any { it.contains(term, ignoreCase = true) }
        }.sortedWith(ordering)
    }

    fun badge(novel: NovelSummary, pinned: Boolean, awaitingReply: Boolean) = when {
        novel.isGenerating -> ShelfBadgeKind.WRITING
        awaitingReply -> ShelfBadgeKind.YOUR_TURN
        pinned -> ShelfBadgeKind.PINNED
        else -> null
    }

    internal fun <T> treasures(rows: List<T>, sort: TreasureSort, title: (T) -> String, time: (T) -> Long): List<T> {
        val recent = compareByDescending(time)
        return rows.sortedWith(if (sort == TreasureSort.NEWEST) recent.thenBy(title) else compareBy(title).then(recent))
    }

    internal fun stillGroupKey(still: SavedStill): String =
        still.projectId.trim().ifBlank { "title:${still.title.trim().ifBlank { "未命名" }}" }

    internal fun groupStillsByBook(
        stills: List<SavedStill>,
        sort: TreasureSort,
        extraBooks: List<SavedBookCardRef> = emptyList(),
    ): List<StillBookGroup> {
        if (stills.isEmpty() && extraBooks.isEmpty()) return emptyList()
        val itemOrder = compareByDescending<SavedStill> { it.time }
            .thenByDescending { it.isBackdrop }
            .thenByDescending { it.isHeroineAvatar }
            .thenByDescending { it.isPlayerAvatar }
            .thenBy { it.caption }
            .thenBy { it.path }
        val grouped = stills.groupBy(::stillGroupKey).mapValues { (key, rows) ->
            val sorted = rows.sortedWith(itemOrder)
            val title = sorted.firstNotNullOfOrNull { it.title.trim().takeIf(String::isNotBlank) } ?: "未命名"
            val projectId = sorted.firstNotNullOfOrNull { it.projectId.trim().takeIf(String::isNotBlank) }.orEmpty()
            StillBookGroup(
                groupKey = key,
                projectId = projectId,
                title = title,
                stills = sorted,
                latestTime = sorted.maxOf { it.time },
            )
        }.toMutableMap()
        extraBooks.forEach { ref ->
            val key = ref.projectId.trim()
            if (key.isNotEmpty() && key !in grouped) {
                grouped[key] = StillBookGroup(
                    groupKey = key,
                    projectId = key,
                    title = ref.title.trim().ifBlank { "未命名" },
                    stills = emptyList(),
                    latestTime = ref.lastUpdatedMs,
                )
            }
        }
        val groupOrder = if (sort == TreasureSort.NEWEST) {
            compareByDescending<StillBookGroup> { it.latestTime }.thenBy { it.title }.thenBy { it.groupKey }
        } else {
            compareBy<StillBookGroup> { it.title }.thenByDescending { it.latestTime }.thenBy { it.groupKey }
        }
        return grouped.values.sortedWith(groupOrder)
    }

    internal fun resolveExpandedStillGroups(
        groups: List<StillBookGroup>,
        currentExpanded: Set<String>,
        initialized: Boolean,
    ): Set<String> {
        if (groups.isEmpty()) return emptySet()
        val valid = groups.mapTo(mutableSetOf()) { it.groupKey }
        return if (!initialized) setOf(groups.first().groupKey) else currentExpanded.filterTo(mutableSetOf()) { it in valid }
    }

    internal fun toggleStillGroup(expanded: Set<String>, groupKey: String): Set<String> =
        if (groupKey in expanded) expanded - groupKey else expanded + groupKey

    internal fun allStillGroupsExpanded(groups: List<StillBookGroup>, expanded: Set<String>): Boolean =
        groups.isNotEmpty() && groups.all { it.groupKey in expanded }

    fun canImportTreasureImage(isLocal: Boolean, isOfflineCache: Boolean, standalone: Boolean, hasBooks: Boolean): Boolean =
        hasBooks && (isLocal || !isOfflineCache || standalone)

    fun importTargetBooks(novels: List<NovelSummary>, lastProject: String): List<NovelSummary> =
        novels.sortedWith(
            compareByDescending<NovelSummary> { it.id == lastProject }
                .thenByDescending { it.lastUpdatedMs }
                .thenBy { it.id },
        )

    fun models(relays: List<RelayProfile>, official: List<ModelOption>): List<ModelOption> =
        official.filterNot { it.id.startsWith("relay:") } + relays.filter { it.enabled }.flatMap { profile ->
            (listOf(profile.defaultModel) + profile.models).map { it.trim() }.filter { it.isNotEmpty() }.distinct().map {
                ModelOption("relay:${profile.id}:$it", "${profile.name} · $it")
            }
        }
}
