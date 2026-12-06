package com.ye.zhijiantheater.ui.screens.reader

import androidx.compose.foundation.lazy.items
import com.ye.zhijiantheater.data.model.LightboxItem
import com.ye.zhijiantheater.data.model.SceneItem
import com.ye.zhijiantheater.data.model.TheaterResponse
import com.ye.zhijiantheater.ui.BookInteractionLogic
import com.ye.zhijiantheater.ui.DossierEntry
import com.ye.zhijiantheater.ui.SheetState
import com.ye.zhijiantheater.ui.TheaterController
import com.ye.zhijiantheater.ui.TheaterImagePaths
import com.ye.zhijiantheater.ui.TreasuryTab
import com.ye.zhijiantheater.ui.components.composer.*
import com.ye.zhijiantheater.ui.components.overlays.*
import com.ye.zhijiantheater.ui.components.topbar.*
import kotlinx.coroutines.flow.map

internal fun dispatchTheaterAction(
    action: TheaterAction, vm: com.ye.zhijiantheater.ui.TheaterViewModel, theater: TheaterResponse?, dismissInputs: () -> Unit,
) {
    when (action) {
        TheaterAction.DismissInputs -> dismissInputs()
        TheaterAction.OpenHeroinePortrait -> openReaderPortrait(vm, theater, false)
        TheaterAction.OpenPlayerPortrait -> openReaderPortrait(vm, theater, true)
        TheaterAction.LoadOlder -> vm.loadOlderMessages()
        is TheaterAction.SetStandaloneMode -> vm.setStandaloneMode(action.enabled)
        TheaterAction.OpenNewSession -> vm.openNewSessionDialog()
        TheaterAction.CancelEdit -> vm.cancelEditLastUserMessage()
        TheaterAction.ShowTopBar -> vm.toggleFocusMode(false)
        is TheaterAction.RecoverDraft -> vm.interruptedDraft.apply(action.action, action.draft)
        is TheaterAction.Regenerate -> vm.swipeRegenerateLastTurn()
        TheaterAction.ConsumeJump -> vm.consumeJumpTarget()
        is TheaterAction.LongPress -> vm.setLongPressedMessage(action.msg)
        is TheaterAction.OpenScene -> openReaderScene(vm, theater, action.scene)
        is TheaterAction.RetryReceipt -> vm.retryPendingSend(action.requestId)
        is TheaterAction.VerifyReceipt -> vm.verifyPendingSend(action.requestId)
        is TheaterAction.RetryWithChannel -> vm.openRetryWithChannel(action.requestId)
        is TheaterAction.DismissReceipt -> vm.dismissPendingSend(action.requestId)
        is TheaterAction.SelectVariant -> vm.selectMessageVariant(action.msg, action.variantId)
        is TheaterAction.SaveAnchor -> vm.saveReadingAnchor(action.index, action.offset, action.messageId)
        is TheaterAction.TopBar -> dispatchTopBarAction(action.action, vm)
        is TheaterAction.Composer -> dispatchComposerAction(action.action, vm)

    }
}

private fun dispatchTopBarAction(
    action: TopBarAction, vm: TheaterController,
) {
    when (action) {
        TopBarAction.Back -> vm.goBackToBookshelf()
        TopBarAction.OpenDossier -> vm.openSheet(BookInteractionLogic.dossier(DossierEntry.IDENTITY))
        TopBarAction.OpenTreasury -> vm.openSheet(BookInteractionLogic.treasury())
        TopBarAction.OpenBookMenu -> vm.openSheet(SheetState.BookMenu)
        TopBarAction.CloseSearch -> vm.closeSearch()
        is TopBarAction.SearchQueryChanged -> vm.updateSearchQuery(action.query)
        TopBarAction.PrevSearchMatch -> vm.prevSearchMatch()
        TopBarAction.NextSearchMatch -> vm.nextSearchMatch()
        TopBarAction.OpenTypography -> vm.openSheet(SheetState.Typography)

    }
}

private fun dispatchComposerAction(action: ComposerAction, vm: TheaterController) {
    when (action) {
        is ComposerAction.TextChanged -> vm.onUserTypingComposer(action.text)
        ComposerAction.Send -> vm.sendMessage()
        ComposerAction.Cancel -> vm.cancelStreaming()
        ComposerAction.ToggleDock -> vm.toggleActionDock()
        ComposerAction.OpenModels -> vm.openSheet(SheetState.Models())
        ComposerAction.OpenDirectorNotes -> vm.openSheet(SheetState.DirectorNotes)
        ComposerAction.OpenLorebook -> vm.openLorebook()
        ComposerAction.ToggleFocusMode -> vm.toggleFocusMode()
        ComposerAction.OpenSuggest -> vm.openSuggestSheet()
        ComposerAction.TogglePeek -> vm.togglePeekMode(true)
        ComposerAction.OpenRehearse -> vm.openRehearseSheet()
        ComposerAction.OpenSceneStudio -> vm.openSceneStudio()
        ComposerAction.InsertDirectorNote -> vm.insertDirectorNote()
        ComposerAction.DirectContinue -> vm.triggerAiDirectContinue()
        ComposerAction.QuickSave -> vm.sendQuickSave()
        ComposerAction.OpenNewSession -> vm.openNewSessionDialog()
        ComposerAction.RewriteLastTurn -> vm.rewriteLastTurn()
        ComposerAction.OpenTreasury -> vm.openTreasurySheet(TreasuryTab.HIGHLIGHTS)
        is ComposerAction.AddCustomPhrase -> vm.addCustomActionPhrase(action.phrase)
        is ComposerAction.RemoveCustomPhrase -> vm.removeCustomActionPhrase(action.phrase)
    }
}

private fun openReaderPortrait(vm: TheaterController, theater: TheaterResponse?, player: Boolean) {
    val th = theater ?: return
    val file = if (player) th.playerAvatarFile else th.heroineAvatarFile
    val path = if (file.isNotBlank()) TheaterImagePaths.imagePath(th.project.id, file)
        else th.playerAvatarUrl.takeIf { player && it.isNotBlank() } ?: return
    val name = if (player) th.playerName.ifBlank { "我" } else th.heroineName.ifBlank { "立绘" }
    vm.openLightbox(path, name, galleryFile = file)
}

private fun openReaderScene(vm: TheaterController, theater: TheaterResponse?, clicked: SceneItem) {
    val items = theater?.scenes.orEmpty().map { scene ->
        LightboxItem(fullUrl = scene.fullUrl, title = scene.caption.ifBlank { "剧照" },
            sceneId = scene.id, subtitle = "${scene.style} · ${scene.framing}")
    }
    if (items.isNotEmpty()) {
        vm.openLightboxList(items, items.indexOfFirst { it.sceneId == clicked.id }.coerceAtLeast(0))
    } else {
        vm.openLightbox(clicked.fullUrl, clicked.caption.ifBlank { "剧照" }, sceneId = clicked.id)
    }
}
