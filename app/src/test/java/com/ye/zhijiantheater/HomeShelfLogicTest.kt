package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.local.ConnectionConfig
import com.ye.zhijiantheater.data.model.ModelOption
import com.ye.zhijiantheater.data.model.NovelSummary
import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.data.vault.HomeTreasuryRepository
import com.ye.zhijiantheater.data.vault.SavedBookCardRef
import com.ye.zhijiantheater.data.vault.SavedStill
import com.ye.zhijiantheater.ui.screens.home.*
import org.junit.Assert.*
import org.junit.Test

class HomeShelfLogicTest {
    private val old = NovelSummary(id = "a", title = "Willow", heroineName = "青禾", lastUpdatedMs = 1)
    private val recent = NovelSummary(id = "b", name = "Amber", lastUpdatedMs = 3)
    private val other = NovelSummary(id = "c", title = "Lake", lastUpdatedMs = 2)
    private val shelf = listOf(other, old, recent)

    @Test fun defaultsAndUnknownStoredSortOpenTheRecentGrid() {
        val cfg = ConnectionConfig()
        assertTrue(cfg.shelfViewGrid)
        assertTrue(cfg.pinnedBookIds.isEmpty())
        assertEquals(ShelfSortMode.RECENT, ShelfSortMode.fromId(cfg.shelfSortId))
        assertEquals(ShelfSortMode.RECENT, ShelfSortMode.fromId("unknown"))
    }

    @Test fun searchMatchesTitleFallbackAndCharacterWithoutChangingSourceOrder() {
        fun search(term: String) = HomeShelfLogic.books(shelf, term, ShelfSortMode.TITLE, emptySet(), "", "")
        assertEquals(listOf(old), search(" 青禾 "))
        assertEquals(listOf(recent), search("AMB"))
        assertEquals(emptyList<NovelSummary>(), search("不存在"))
        assertEquals(listOf(recent, other, old), search(" "))
        assertEquals(listOf(other, old, recent), shelf)
    }

    @Test fun recentReadingAndPinsAreScopedIndependently() {
        val pins = setOf(HomeShelfLogic.pinKey("mac:a", other.id))
        fun sort(mode: ShelfSortMode, owner: String) = HomeShelfLogic.books(shelf, "", mode, pins, owner, old.id)
        assertEquals(listOf(old, recent, other), sort(ShelfSortMode.RECENT, "mac:a"))
        assertEquals(listOf(other, old, recent), sort(ShelfSortMode.PINNED, "mac:a"))
        assertEquals(listOf(old, recent, other), sort(ShelfSortMode.PINNED, "local:b"))
        assertNotEquals(HomeShelfLogic.pinKey("a:b", "c"), HomeShelfLogic.pinKey("a", "b:c"))
    }

    @Test fun recentUsesReadingHistoryAheadOfBookUpdateTime() {
        val sorted = HomeShelfLogic.books(shelf, "", ShelfSortMode.RECENT, emptySet(), "local:x", recent.id,
            mapOf(old.id to 12L, other.id to 4L))
        assertEquals(listOf(recent, old, other), sorted)
    }

    @Test fun coverShowsOnlyItsHighestPriorityBadge() {
        assertEquals(ShelfBadgeKind.WRITING, HomeShelfLogic.badge(old.copy(isGenerating = true), true, true))
        assertEquals(ShelfBadgeKind.YOUR_TURN, HomeShelfLogic.badge(old, true, true))
        assertEquals(ShelfBadgeKind.PINNED, HomeShelfLogic.badge(old, true, false))
        assertFalse(ShelfBadgeKind.PINNED.accented)
        assertNull(HomeShelfLogic.badge(old, false, false))
    }

    @Test fun backUnwindsPageSearchTabThenSystem() {
        assertEquals(HomeBack.CLOSE_PAGE, HomeShelfLogic.back(HomeTab.MY, HomeSubpage.MY_PRIVACY, true))
        assertEquals(HomeBack.CLOSE_PAGE, HomeShelfLogic.back(HomeTab.MY, HomeSubpage.MY_MODELS, false))
        assertEquals(HomeBack.CLOSE_SEARCH, HomeShelfLogic.back(HomeTab.MY, null, true))
        assertEquals(HomeBack.RETURN_SHELF, HomeShelfLogic.back(HomeTab.MY, null, false))
        assertEquals(HomeBack.SYSTEM, HomeShelfLogic.back(HomeTab.BOOKSHELF, null, false))
        assertEquals(listOf(HomeTab.BOOKSHELF, HomeTab.TREASURE, HomeTab.MY), HomeShelfLogic.visibleTabs(true))
        assertEquals(HomeTab.entries, HomeShelfLogic.visibleTabs(false))
    }

    @Test fun treasurySortsAcrossBooksAndKeepsNewestFirstWithinATitle() {
        val rows = listOf("B" to 3L, "A" to 1L, "A" to 4L)
        fun sort(mode: TreasureSort) = HomeShelfLogic.treasures(rows, mode, { it.first }, { it.second })
        assertEquals(listOf(rows[2], rows[0], rows[1]), sort(TreasureSort.NEWEST))
        assertEquals(listOf(rows[2], rows[1], rows[0]), sort(TreasureSort.TITLE))
    }

    @Test fun pickerOffersEachEnabledUpstreamOnceAndOnlySuppliedOfficialModels() {
        val enabled = RelayProfile(id = "a", name = "A", defaultModel = "one", models = listOf("one", " two ", ""))
        val relays = listOf(enabled, enabled.copy(id = "b", enabled = false))
        val options = HomeShelfLogic.models(relays, emptyList())
        assertEquals(listOf("relay:a:one", "relay:a:two"), options.map { it.id })
        val official = ModelOption("official", "官方")
        assertEquals(listOf(official) + options, HomeShelfLogic.models(relays, listOf(official, options.first())))
    }

    @Test fun shelfMenuAndSearchAreMutuallyExclusiveAndFormatSubtitle() {
        val openedSearch = HomeShelfLogic.toggleSearch(ShelfTopOverlayState())
        assertEquals(ShelfTopOverlayState(searching = true, query = "", menuOpen = false), openedSearch)

        val typed = HomeShelfLogic.updateSearchQuery(openedSearch, "书肆")
        assertEquals("书肆", typed.query)

        val openedMenu = HomeShelfLogic.openShelfMenu(typed)
        assertEquals(ShelfTopOverlayState(searching = false, query = "", menuOpen = true), openedMenu)
        assertEquals(openedMenu, HomeShelfLogic.updateSearchQuery(openedMenu, "晚到输入"))

        val reopenSearch = HomeShelfLogic.toggleSearch(openedMenu)
        assertEquals(ShelfTopOverlayState(searching = true, query = "", menuOpen = false), reopenSearch)

        val closedMenu = HomeShelfLogic.closeShelfMenu(openedMenu)
        assertEquals(ShelfTopOverlayState(), closedMenu)

        assertEquals("网格 · 最近阅读", HomeShelfLogic.shelfOptionsSubtitle(true, ShelfSortMode.RECENT))
        assertEquals("列表 · 按书名", HomeShelfLogic.shelfOptionsSubtitle(false, ShelfSortMode.TITLE))
    }

    @Test fun treasureImageImportGatesOfflineReadOnlyAndPrioritizesLastReadBook() {
        assertTrue(HomeShelfLogic.canImportTreasureImage(isLocal = true, isOfflineCache = true, standalone = false, hasBooks = true))
        assertTrue(HomeShelfLogic.canImportTreasureImage(isLocal = false, isOfflineCache = false, standalone = false, hasBooks = true))
        assertTrue(HomeShelfLogic.canImportTreasureImage(isLocal = false, isOfflineCache = true, standalone = true, hasBooks = true))
        assertFalse(HomeShelfLogic.canImportTreasureImage(isLocal = false, isOfflineCache = true, standalone = false, hasBooks = true))
        assertFalse(HomeShelfLogic.canImportTreasureImage(isLocal = true, isOfflineCache = false, standalone = true, hasBooks = false))

        assertEquals(listOf(old, recent, other), HomeShelfLogic.importTargetBooks(shelf, old.id))
        assertEquals(listOf(recent, other, old), HomeShelfLogic.importTargetBooks(shelf, ""))
        assertEquals(listOf(other, old, recent), shelf)
    }

    @Test fun groupStillsByBookGroupsSortsAndManagesCollapsibleState() {
        val stills = listOf(
            SavedStill("旧书肆样本", "角色立绘", "/b/a.jpg", 10L, projectId = "b2", isHeroineAvatar = true),
            SavedStill("雪夜驿站样本", "角色立绘", "/a/a.jpg", 20L, projectId = "b1", isHeroineAvatar = true),
            SavedStill("雪夜驿站样本", "书封底图", "/a/bg.jpg", 20L, projectId = "b1", isBackdrop = true),
            SavedStill("旧书肆样本", "新剧照", "/b/s.jpg", 30L, projectId = "b2"),
            SavedStill("无ID书", "封面", "/c/c.jpg", 5L, projectId = ""),
        )
        val byNewest = HomeShelfLogic.groupStillsByBook(stills, TreasureSort.NEWEST)
        assertEquals(listOf("b2", "b1", "title:无ID书"), byNewest.map { it.groupKey })
        assertEquals(listOf("新剧照", "角色立绘"), byNewest[0].stills.map { it.caption })
        assertEquals(listOf("书封底图", "角色立绘"), byNewest[1].stills.map { it.caption })

        val byTitle = HomeShelfLogic.groupStillsByBook(stills, TreasureSort.TITLE)
        assertEquals(listOf("无ID书", "旧书肆样本", "雪夜驿站样本"), byTitle.map { it.title })

        // Default uninitialized state opens only the first group
        val initial = HomeShelfLogic.resolveExpandedStillGroups(byNewest, emptySet(), initialized = false)
        assertEquals(setOf("b2"), initial)
        assertFalse(HomeShelfLogic.allStillGroupsExpanded(byNewest, initial))

        val toggled = HomeShelfLogic.toggleStillGroup(initial, "b1")
        assertEquals(setOf("b2", "b1"), toggled)
        val collapsed = HomeShelfLogic.toggleStillGroup(toggled, "b2")
        assertEquals(setOf("b1"), collapsed)
        // Stale keys are pruned after initialization
        assertEquals(setOf("b1"), HomeShelfLogic.resolveExpandedStillGroups(byNewest, setOf("b1", "deleted"), initialized = true))
        val all = byNewest.mapTo(mutableSetOf()) { it.groupKey }
        assertTrue(HomeShelfLogic.allStillGroupsExpanded(byNewest, all))

        // Books without stills still appear via extraBooks so users can inspect character cards
        val withEmptyBook = HomeShelfLogic.groupStillsByBook(
            stills = stills,
            sort = TreasureSort.NEWEST,
            extraBooks = listOf(
                SavedBookCardRef("b1", "雪夜驿站样本", 15L),
                SavedBookCardRef("b_no_img", "无图角色卡", 25L),
            ),
        )
        assertEquals(listOf("b2", "b_no_img", "b1", "title:无ID书"), withEmptyBook.map { it.groupKey })
        assertTrue(withEmptyBook[1].stills.isEmpty())
    }

    @Test fun normalizeBookTitleTrimsCollapsesWhitespaceAndEnforcesBounds() {
        assertEquals("雨落 旧书肆", HomeTreasuryRepository.normalizeBookTitle("  雨落\n\t  旧书肆  "))
        assertThrows(IllegalArgumentException::class.java) { HomeTreasuryRepository.normalizeBookTitle("   \n\t ") }
        assertThrows(IllegalArgumentException::class.java) {
            HomeTreasuryRepository.normalizeBookTitle("书".repeat(HomeTreasuryRepository.MAX_BOOK_TITLE_LENGTH + 1))
        }
    }
}
