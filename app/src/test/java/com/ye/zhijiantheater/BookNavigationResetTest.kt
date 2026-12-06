package com.ye.zhijiantheater

import com.ye.zhijiantheater.ui.AppRoute
import com.ye.zhijiantheater.ui.ReaderState
import com.ye.zhijiantheater.ui.SheetState
import com.ye.zhijiantheater.ui.TheaterUiState
import com.ye.zhijiantheater.ui.openingProject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BookNavigationResetTest {
    @Test fun openingAnotherBookDropsThePreviousBookPageAndReturnHistory() {
        val source = TheaterUiState(
            route = AppRoute.THEATER,
            reader = ReaderState(sheet = SheetState.BookDossier(), sheetBackStack = listOf(SheetState.BookMenu)),
        )

        val reader = source.openingProject().reader

        assertEquals(SheetState.None, reader.sheet)
        assertTrue(reader.sheetBackStack.isEmpty())
    }
}
