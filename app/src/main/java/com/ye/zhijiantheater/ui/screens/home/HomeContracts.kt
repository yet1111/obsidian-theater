package com.ye.zhijiantheater.ui.screens.home

import com.ye.zhijiantheater.data.model.ModelOption
import com.ye.zhijiantheater.data.model.NovelSummary
import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.data.model.VolumeColophonCard
import com.ye.zhijiantheater.ui.ConnectionState
import com.ye.zhijiantheater.ui.GalleryManageController
import com.ye.zhijiantheater.ui.LocalImageRelayController
import com.ye.zhijiantheater.ui.PlayerPersonaController
import com.ye.zhijiantheater.ui.RelayState
import com.ye.zhijiantheater.ui.StudyVaultController
import com.ye.zhijiantheater.ui.components.relay.RelayAction
import com.ye.zhijiantheater.ui.screens.sheets.StudySettingsActions
import com.ye.zhijiantheater.ui.theme.TheaterAtmosphere

internal data class HomeState(
    val connection: ConnectionState, val relay: RelayState, val loading: Boolean, val error: String?,
    val overlayOpen: Boolean, val rendering: Boolean, val writingBook: String?, val replyBook: String?,
)

internal data class HomeActions(
    val openBook: (NovelSummary) -> Unit, val resume: () -> Unit, val importCard: () -> Unit,
    val openCardForge: () -> Unit,
    val resolveUrl: (String) -> String, val toast: (String) -> Unit, val exportCard: (VolumeColophonCard) -> Unit,
    val vault: StudyVaultController, val gallery: GalleryManageController, val imageRelay: LocalImageRelayController,
    val playerPersonas: PlayerPersonaController,
    val settings: StudySettingsActions, val engine: EngineActions,
    val setAtmosphere: (TheaterAtmosphere) -> Unit, val setMotion: (Boolean) -> Unit,
)

internal data class EngineActions(
    val selectModel: (ModelOption) -> Unit, val refresh: () -> Unit, val relay: (RelayAction) -> Unit,
    val effort: (RelayProfile, String) -> Unit,
)
