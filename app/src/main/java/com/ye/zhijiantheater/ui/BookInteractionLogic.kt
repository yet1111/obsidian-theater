package com.ye.zhijiantheater.ui

import com.ye.zhijiantheater.data.model.HighlightItem
import com.ye.zhijiantheater.data.model.TheaterMessage
import com.ye.zhijiantheater.data.model.TheaterResponse

enum class DossierEntry { IDENTITY, LEFT_EDGE }

object BookInteractionLogic {
    fun dossier(entry: DossierEntry) = when (entry) {
        DossierEntry.IDENTITY, DossierEntry.LEFT_EDGE -> SheetState.BookDossier(DossierTab.NOW)
    }
    fun treasury() = SheetState.Treasury(TreasuryTab.HIGHLIGHTS)
    fun savedExcerpt(book: TheaterResponse, message: TheaterMessage) = book.highlights.firstOrNull {
        it.sessionId == book.activeSessionId && it.msgId == message.id && it.text == message.text
    }

    fun postcard(message: TheaterMessage, book: TheaterResponse) = HighlightItem(
        msgId = message.id, sessionId = book.activeSessionId, text = message.text,
        role = message.role, speaker = if (message.role == "user") book.playerName else book.heroineName,
        time = message.time,
    )
}

val TreasuryTab.title: String get() = when (this) {
    TreasuryTab.HIGHLIGHTS -> "金句本"
    TreasuryTab.SCENES -> "剧照册"
    TreasuryTab.COLOPHONS -> "卷尾页"
}
