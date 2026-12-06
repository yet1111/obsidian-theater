package com.ye.zhijiantheater.ui.screens.treasury

import com.ye.zhijiantheater.data.model.HighlightItem
import com.ye.zhijiantheater.data.model.LightboxItem
import com.ye.zhijiantheater.data.model.TheaterResponse
import com.ye.zhijiantheater.data.model.VolumeColophonCard
import com.ye.zhijiantheater.ui.GalleryManageController
import com.ye.zhijiantheater.ui.SheetState

data class TreasurySheetState(
    val theater: TheaterResponse?,
    val renderingKeepsake: Boolean,
    val volumeColophons: List<VolumeColophonCard>,
    val sheet: SheetState.Treasury,
    val isLocalWorkspace: Boolean = false,
    val isReadOnly: Boolean = false,
)

data class TreasuryAction(
    val closeSheet: () -> Unit,
    val jumpToMessage: (String) -> Unit,
    val showToast: (String) -> Unit,
    val removeHighlight: (String) -> Unit,
    val openSceneStudio: () -> Unit,
    val resolveImageUrl: (String) -> String,
    val openLightboxList: (List<LightboxItem>, Int) -> Unit,
    val exportColophonToAlbum: (VolumeColophonCard) -> Unit,
    val exportQuotePostcardToAlbum: (HighlightItem, String?) -> Unit,
    val deleteVolumeColophon: (String) -> Unit,
    val gallery: GalleryManageController,
    val regenerateScene: (String) -> Unit = {},
)
