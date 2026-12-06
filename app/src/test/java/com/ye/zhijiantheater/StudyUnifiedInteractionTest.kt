package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.local.VaultTurnDraftEntity
import com.ye.zhijiantheater.data.model.*
import com.ye.zhijiantheater.data.prologue.PrologueChoice
import com.ye.zhijiantheater.data.prologue.PrologueStatus
import com.ye.zhijiantheater.ui.*
import com.ye.zhijiantheater.ui.screens.reader.*
import org.junit.Assert.*
import org.junit.Test

class StudyUnifiedInteractionTest {
    @Test fun allFourPrologueDocksAllowTreasuryAndUnsavedPostcardsWithoutAModel() {
        val choice = PrologueChoice("first", "回应", "你好", "她回头", null)
        val opening = PrologueStatus("p", "s", "root", listOf(choice), false, false, false)
        val excerpt = TheaterMessage(id = "a", text = "门外下着雨。", time = "14:30")
        val book = TheaterResponse(activeSessionId = "s", heroineName = "阿遥", messages = listOf(excerpt), canSend = false)
        val modes = mutableSetOf<Class<*>>()
        for (step in 0..3) {
            val status = if (step == 3) opening.copy(choices = emptyList(), completed = true) else opening
            val dock = PrologueDockLogic.resolveMode(status, step == 1, false, false, step == 2, null)
            modes += dock.javaClass
            val reader = SheetStackLogic.open(ReaderState(), SheetState.BookMenu)
            assertEquals(SheetState.Treasury(), SheetStackLogic.open(reader, BookInteractionLogic.treasury()).sheet)
            val postcard = BookInteractionLogic.postcard(excerpt, book)
            assertEquals(excerpt.text, postcard.text)
            assertEquals(excerpt.id, postcard.msgId)
            assertEquals("阿遥", postcard.speaker)
            assertTrue(book.highlights.isEmpty())
        }
        assertEquals(4, modes.size)
    }

    @Test fun portraitAndNameShareTheIdentityEntryAndEdgeOpensTheSamePage() {
        val expected = SheetState.BookDossier(DossierTab.NOW)
        val first = SheetStackLogic.open(ReaderState(), BookInteractionLogic.dossier(DossierEntry.IDENTITY))
        val second = SheetStackLogic.open(first, BookInteractionLogic.dossier(DossierEntry.LEFT_EDGE))
        assertEquals(expected, first.sheet)
        assertEquals(first, second)
        assertTrue(second.sheetBackStack.isEmpty())
        val theater = TheaterUiState(route = AppRoute.THEATER, reader = second)
        for (reader in listOf(theater.openingProject().reader, TheaterLoadLogic.backToBookshelf(theater).reader)) {
            assertEquals(SheetState.None, reader.sheet)
            assertTrue(reader.sheetBackStack.isEmpty())
        }
    }

    @Test fun nestedPagesReturnToTheirParentAndDismissingDropsAllHistory() {
        val roots = mapOf(
            SheetState.BookMenu to listOf(SheetState.Treasury(), SheetState.Sessions, SheetState.Models()),
            SheetState.StudySettings to listOf(SheetState.BackupRestore, SheetState.Models()),
        )
        for ((root, children) in roots) for (child in children) {
            val parent = SheetStackLogic.open(ReaderState(), root)
            val next = SheetStackLogic.open(parent, child)
            assertEquals(child, next.sheet)
            assertEquals(listOf(root), next.sheetBackStack)
            assertEquals(parent, SheetStackLogic.back(next))
            assertEquals(ReaderState(), SheetStackLogic.dismiss(next))
        }
    }

    @Test fun topBarTracksDirectionReversalsTapsAndVisibilityOverrides() {
        val visible = TopBarAutoHideLogic()
        val partial = visible.scroll(28f, 40f, false, false)
        assertTrue(partial.visible)
        val hidden = partial.scroll(13f, 40f, false, false)
        assertFalse(hidden.visible)
        assertFalse(hidden.scroll(-20f, 40f, false, false).visible)
        assertTrue(hidden.scroll(-41f, 40f, false, false).visible)
        assertTrue(hidden.show().visible)
        assertTrue(hidden.scroll(80f, 40f, true, false).visible)
        assertTrue(hidden.scroll(80f, 40f, false, true).visible)
        assertTrue(partial.scroll(-10f, 40f, false, false).scroll(25f, 40f, false, false).visible)
    }

    @Test fun disguiseRequiresTwoParallelStrokesInTheGestureWindow() {
        val finger = FingerTravel(3f, 76f)
        val pair = listOf(finger, finger)
        fun test(travel: List<FingerTravel>, span: Float = 0f, enabled: Boolean = true, elapsed: Long = 230) =
            TwoFingerDisguiseLogic.triggers(enabled, travel, span, 72f, elapsed)
        assertTrue(test(pair))
        assertFalse(test(listOf(finger)))
        assertFalse(test(pair, span = 80f))
        assertFalse(test(pair, enabled = false))
        assertFalse(test(pair, elapsed = 350))
        assertFalse(test(listOf(finger, FingerTravel(-50f, -80f))))
    }

    @Test fun interruptedAndConflictingDraftsAppearOnlyOutsideLiveTurns() {
        val row = VaultTurnDraftEntity("local:x", "p", "s", "r", "t", 1, 2, "normal", "", "", "", "u", "a",
            "问", "答", "", "INTERRUPTED", "中断", 0)
        fun items(draft: VaultTurnDraftEntity, live: Boolean) =
            buildTimelineItems(TheaterResponse(), emptyList(), emptyList(), live, "", draft)
        for (draft in listOf(row, row.copy(status = "CONFLICT"))) {
            assertEquals(draft, items(draft, false).filterIsInstance<TimelineItem.InterruptedDraft>().single().draft)
            assertTrue(items(draft, true).none { it is TimelineItem.InterruptedDraft })
            assertTrue(items(draft, true).any { it is TimelineItem.StreamingTurn })
        }
        assertTrue(items(row.copy(status = "STREAMING"), false).none { it is TimelineItem.InterruptedDraft })
    }

    @Test fun treasuryTabsMapToTheThreeCollections() {
        assertEquals(listOf("金句本", "剧照册", "卷尾页"), TreasuryTab.entries.map { it.title })
    }
}
