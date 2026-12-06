package com.ye.zhijiantheater

import com.ye.zhijiantheater.ui.screens.reader.ReaderEntryMotionWindow
import com.ye.zhijiantheater.ui.screens.reader.ReaderEntryMotionTracker
import com.ye.zhijiantheater.ui.screens.reader.SceneStripLayoutLogic
import com.ye.zhijiantheater.ui.screens.reader.SceneStripMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase5CinemaAndMotionTest {
    private val tracker = ReaderEntryMotionTracker()

    private fun sync(vararg ids: String, session: String = "book-a/session") =
        tracker.syncSession(session, ids.toList())

    @Test fun sceneStripSelectsEveryLayoutAtItsBoundary() {
        for (count in listOf(Int.MIN_VALUE, -1, 0)) {
            assertEquals(SceneStripMode.EMPTY, SceneStripLayoutLogic.resolveMode(count))
        }
        assertEquals(SceneStripMode.CINEMA_SINGLE, SceneStripLayoutLogic.resolveMode(1))
        assertEquals(SceneStripMode.DUO_GRID, SceneStripLayoutLogic.resolveMode(2))
        for (count in listOf(3, 4, 18, Int.MAX_VALUE)) {
            assertEquals(SceneStripMode.HORIZONTAL_RAIL, SceneStripLayoutLogic.resolveMode(count))
        }
    }

    @Test fun emptySnapshotsWaitForTheFirstNonEmptySnapshot() {
        assertEquals(emptySet<String>(), sync())
        assertEquals(emptySet<String>(), sync())
        assertEquals(emptySet<String>(), sync("a", "b"))
        assertEquals(setOf("c"), sync("a", "b", "c"))
    }

    @Test fun firstNonEmptySnapshotAndSessionSwitchesAreQuiet() {
        assertEquals(emptySet<String>(), sync("a"))
        assertEquals(setOf("b"), sync("a", "b"))
        assertEquals(emptySet<String>(), sync("b", "c", session = "book-b/session"))
        assertEquals(setOf("a"), sync("b", "c", "a", session = "book-b/session"))
        assertEquals(emptySet<String>(), sync(session = "book-b/other"))
        assertEquals(emptySet<String>(), sync("b", "d", session = "book-b/other"))
    }

    @Test fun prependingHistoryAndInsertingBeforeTheTailNeverRevealThoseIds() {
        sync("a", "b")
        assertEquals(emptySet<String>(), sync("older", "a", "b"))
        assertEquals(setOf("c"), sync("oldest", "older", "a", "middle", "b", "c"))
        sync("a", "b", "c")
        assertEquals(emptySet<String>(), sync("a", "b", "c", "older", "middle"))
    }

    @Test fun appendsRevealAtMostTwoDistinctIdsInArrivalOrder() {
        sync("a")
        assertEquals(setOf("b"), sync("a", "b"))
        assertEquals(listOf("c", "d"), sync("a", "b", "c", "c", "d", "e").toList())
        sync("a", "b", "c", "d")
        assertEquals(setOf("f"), sync("a", "b", "c", "d", "e", "f"))
    }

    @Test fun repeatedSyncOfTheSameTailIsIdempotent() {
        sync("a")
        assertEquals(setOf("b"), sync("a", "b"))
        repeat(3) { assertEquals(emptySet<String>(), sync("a", "b")) }
    }

    @Test fun restoredIdsStaySeenEvenAfterDeletingTheEntireTimeline() {
        sync("a", "b")
        sync("a", "b", "c")
        assertEquals(emptySet<String>(), sync("a"))
        assertEquals(setOf("d"), sync("a", "b", "c", "d"))
        assertEquals(emptySet<String>(), sync())
        assertEquals(emptySet<String>(), sync("a", "b", "c", "d"))
        assertEquals(setOf("e"), sync("a", "b", "c", "d", "e"))
    }

    @Test fun snapshotWithoutThePreviousTailReestablishesTheAnchorQuietly() {
        sync("a", "b")
        assertEquals(emptySet<String>(), sync("a", "replacement"))
        assertEquals(setOf("next"), sync("a", "replacement", "next"))
    }

    @Test fun streamingSettledAssistantIdsDoNotReflashWhileUserAppendStillReveals() {
        sync("u1", "a1")
        assertEquals(setOf("u2"), tracker.syncSession("book-a/session", listOf("u1", "a1", "u2"), emptySet()))
        assertEquals(emptySet<String>(), tracker.syncSession("book-a/session", listOf("u1", "a1", "u2", "a2"), setOf("a1", "a2")))
        // Excluded settled assistant id stays seen on the next non-streaming sync.
        assertEquals(emptySet<String>(), tracker.syncSession("book-a/session", listOf("u1", "a1", "u2", "a2"), emptySet()))
    }

    @Test fun recycledAndLateComposedRowsCannotStartAReveal() {
        val window = ReaderEntryMotionWindow(setOf("visible", "offscreen"), arrivedAtMillis = 1000)
        assertFalse(window.claim("history", 1000))
        assertTrue(window.claim("visible", 1000))
        assertFalse(window.claim("visible", 1050))
        assertFalse(window.claim("offscreen", 1220))
    }
}
