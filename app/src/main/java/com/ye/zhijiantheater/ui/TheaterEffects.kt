package com.ye.zhijiantheater.ui

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

sealed interface TheaterEffect {
    data class ShowToast(val message: String) : TheaterEffect
    data class OpenModelsSheet(val relayTab: Boolean = false, val retryRequestId: String? = null) : TheaterEffect
    data object OpenByokWizard : TheaterEffect
    data object ClearModelsRetrySheet : TheaterEffect
    data object CloseModelsSheet : TheaterEffect
    data object CloseActionDock : TheaterEffect
    data object CloseOverlaysForSeal : TheaterEffect
    data object TriggerLightHaptic : TheaterEffect
}

/** Apply effects synchronously so transactions never depend on an active UI collector. */
internal fun TheaterCoordinatorActions.dispatchTheaterEffect(
    effect: TheaterEffect,
    state: MutableStateFlow<TheaterUiState>,
    openModels: (Boolean) -> Unit,
) {
    when (effect) {
        is TheaterEffect.ShowToast -> showToast(effect.message)
        TheaterEffect.TriggerLightHaptic -> triggerLightHaptic()
        is TheaterEffect.OpenModelsSheet -> {
            openModels(effect.relayTab)
            state.update {
                val models = it.reader.sheet as? SheetState.Models
                    ?: SheetState.Models(if (effect.relayTab) ModelsTab.RELAY else ModelsTab.OFFICIAL)
                it.copy(reader = it.reader.copy(sheet = models.copy(retryRequestId = effect.retryRequestId)))
            }
        }
        TheaterEffect.OpenByokWizard -> state.update { it.copy(reader = SheetStackLogic.open(it.reader, SheetState.ByokWizard)) }
        TheaterEffect.ClearModelsRetrySheet -> state.update {
            val models = it.reader.sheet as? SheetState.Models ?: return@update it
            it.copy(reader = it.reader.copy(sheet = models.copy(retryRequestId = null)))
        }
        TheaterEffect.CloseModelsSheet -> state.update {
            if (it.reader.sheet is SheetState.Models) it.copy(reader = it.reader.let(SheetStackLogic::dismiss)) else it
        }
        TheaterEffect.CloseActionDock -> state.update { it.copy(reader = it.reader.copy(showActionDock = false)) }
        TheaterEffect.CloseOverlaysForSeal -> state.update {
            it.copy(reader = it.reader.copy(showActionDock = false, sheetBackStack = emptyList(), sheet = SheetState.None))
        }
    }
}
