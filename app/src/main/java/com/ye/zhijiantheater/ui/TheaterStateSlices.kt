package com.ye.zhijiantheater.ui

import com.ye.zhijiantheater.data.local.ConnectionConfig
import com.ye.zhijiantheater.data.model.*
import com.ye.zhijiantheater.data.network.DiscoveredGateway
import com.ye.zhijiantheater.data.network.TransportMode
import com.ye.zhijiantheater.data.prologue.PrologueStatus
import com.ye.zhijiantheater.data.relay.DirectRelayTestResult
import com.ye.zhijiantheater.data.relay.RelayCacheProbeSummary
import com.ye.zhijiantheater.data.relay.RelayCacheIdentity
import com.ye.zhijiantheater.data.relay.RelayChannelCacheSnapshot
import com.ye.zhijiantheater.data.workspace.Workspace
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

data class ComposerSyncSignal(val version: Long = 0L, val text: String = "")

internal fun MutableStateFlow<ComposerSyncSignal>.syncComposerText(text: String) {
    update { ComposerSyncSignal(it.version + 1L, text) }
}

sealed interface Async<out T> {
    data object Idle : Async<Nothing>
    data class Loading<out T>(val previous: T? = null) : Async<T>
    data class Success<out T>(val data: T) : Async<T>
    data class Error<out T>(val message: String, val previous: T? = null) : Async<T>

    val isLoading: Boolean get() = this is Loading<*>
    val dataOrNull: T? get() = when (this) {
        Idle -> null
        is Loading -> previous
        is Success -> data
        is Error -> previous
    }
    val errorOrNull: String? get() = (this as? Error<*>)?.message
}

fun <T> Async<T>.toLoading(keepPrevious: Boolean = true): Async<T> =
    Async.Loading(if (keepPrevious) dataOrNull else null)

fun <T> Async<T>.toError(message: String, keepPrevious: Boolean = true): Async<T> =
    Async.Error(message, if (keepPrevious) dataOrNull else null)

enum class ModelsTab { OFFICIAL, RELAY }
enum class TreasuryTab { HIGHLIGHTS, SCENES, COLOPHONS }

enum class DossierTab { NOW, MEMORY, CAST, LORE, CLUES }

sealed interface SheetState {
    data object None : SheetState
    data object Typography : SheetState
    data object CardImportPreview : SheetState
    data object CardForge : SheetState
    data object BookMenu : SheetState
    data object Sessions : SheetState
    data class Models(val initialTab: ModelsTab = ModelsTab.OFFICIAL, val retryRequestId: String? = null) : SheetState
    data object ByokWizard : SheetState
    data object StudySettings : SheetState
    data object Suggest : SheetState
    data object Rehearse : SheetState
    data class SceneStudio(val targetMsgId: String = "") : SheetState
    data object DirectorNotes : SheetState
    data class PlayerPersonas(val bookId: String? = null) : SheetState
    data class BookDossier(val initialTab: DossierTab = DossierTab.NOW) : SheetState
    data object BackupRestore : SheetState
    data class Treasury(val initialTab: TreasuryTab = TreasuryTab.HIGHLIGHTS) : SheetState
}

data class ConnectionState(
    val transportMode: TransportMode = TransportMode.OFFLINE,
    val activeBaseUrl: String = "http://127.0.0.1:8788",
    val isOfflineCache: Boolean = false,
    val standaloneMode: Boolean = false,
    val vaultSummary: VaultLocalSummary = VaultLocalSummary(),
    val config: ConnectionConfig = ConnectionConfig(),
    val pendingPairUrl: String? = null,
    val pendingPairKey: String? = null,
    val pairingRevision: Long = 0,
    val mdnsGateway: DiscoveredGateway? = null,
    val usbReachable: Boolean = false,
    val macPower: MacPowerInfo = MacPowerInfo(),
    val caffeinate: CaffeinateStatus = CaffeinateStatus(),
    val models: List<ModelOption> = emptyList(),
    val quotaState: Async<QuotaResponse> = Async.Idle,
    val novels: List<NovelSummary> = emptyList(),
    val workspace: Workspace = Workspace.Mac(""),
) {
    val isLocalWorkspace get() = workspace is Workspace.Local
    val canEnterStandalone: Boolean get() = isOfflineCache && vaultSummary.encryptedCredentialCount > 0
    val lastReadNovel: NovelSummary?
        get() {
            val lastId = config.lastProjectId.trim()
            if (lastId.isBlank()) return novels.firstOrNull()
            return novels.firstOrNull { it.id == lastId } ?: novels.firstOrNull()
        }
}

data class RelayState(
    val relays: List<RelayProfile> = emptyList(),
    val busy: Boolean = false,
    val testState: Async<RelayTestResponse> = Async.Idle,
    val actionError: String? = null,
    val ccsState: Async<List<CcsChannelItem>> = Async.Idle,
    val ccsAvailable: Boolean = true,
    val ccsImporting: Boolean = false,
    val deepTestingId: String? = null,
    val deepTestResult: RelayDeepTestResponse? = null,
    val byokTestState: Async<DirectRelayTestResult> = Async.Idle,
    val usageLedgerState: Async<UsageLedgerResponse> = Async.Idle,
    val cacheProbes: Map<String, Async<RelayCacheProbeSummary>> = emptyMap(),
    val cacheSnapshots: Map<String, Async<RelayChannelCacheSnapshot>> = emptyMap(),
    val cacheIdentities: Map<String, RelayCacheIdentity> = emptyMap(),
) {
    val effectiveError: String? get() = actionError ?: testState.errorOrNull
}

data class ActiveStreamMeta(
    val active: Boolean = false,
    val projectId: String = "",
    val sessionId: String = "",
)

data class SessionState(
    val theater: TheaterResponse? = null,
    val loadedMessageLimit: Int = 80,
    val activeStream: ActiveStreamMeta = ActiveStreamMeta(),
    val isCancelling: Boolean = false,
    val pendingReceipts: Map<String, SendReceipt> = emptyMap(),
    val swipeBusyMsgId: String? = null,
    val editingLastUserMsgId: String? = null,
    val showNewSessionDialog: Boolean = false,
    val exportingManuscript: Boolean = false,
    val volumeColophons: List<VolumeColophonCard> = emptyList(),
    val returnRecap: ReturnRecapSnapshot? = null,
    val prologueStatus: PrologueStatus? = null,
    val waterlineHintDismissedKey: String = "",
) {
    val isStreaming: Boolean get() = activeStream.active
    val streamingProjectId: String get() = activeStream.projectId
    val streamingSessionId: String get() = activeStream.sessionId
    val isStreamingVisibleHere: Boolean
        get() = isStreaming && theater != null && theater.project.id == streamingProjectId &&
            theater.activeSessionId == streamingSessionId
    val contextWaterline: ContextWaterlineState by lazy(LazyThreadSafetyMode.PUBLICATION) {
        M2ExperienceLogic.computeWaterline(theater?.health)
    }
    val showWaterlineSealBanner: Boolean
        get() {
            val th = theater ?: return false
            if (!th.canSend || isStreamingVisibleHere || contextWaterline.level != "hot") return false
            return waterlineHintDismissedKey != "${th.project.id}:${th.activeSessionId}:${contextWaterline.turns / 5}"
        }
}

data class ReaderState(
    val showActionDock: Boolean = false,
    val sheetBackStack: List<SheetState> = emptyList(),
    val isFocusMode: Boolean = false,
    val isPeekMode: Boolean = false,
    val isDisguised: Boolean = false,
    val sheet: SheetState = SheetState.None,
    val lightboxItems: List<LightboxItem> = emptyList(),
    val lightboxIndex: Int = 0,
    val savingImage: Boolean = false,
    val renderingKeepsake: Boolean = false,
    val longPressedMessage: TheaterMessage? = null,
    val textSelectorMessage: TheaterMessage? = null,
    val isSearchActive: Boolean = false,
    val searchQuery: String = "",
    val searchMatchMsgIds: List<String> = emptyList(),
    val searchMatchCursor: Int = 0,
    val pendingJumpMsgId: String? = null,
    val savedReadingAnchor: ReadingAnchor? = null,
    val readingAnchorSessionKey: String = "",
    val localTypography: LocalTypographyStyle = LocalTypographyStyle(),
    val customActionPhrases: List<String> = listOf("轻叹了口气", "垂眼看她", "伸手接过", "停顿片刻"),
    val nightClockHour: Int = 12,
) {
    val currentLightboxItem: LightboxItem? get() = lightboxItems.getOrNull(lightboxIndex)
    val lightboxImageUrl: String? get() = currentLightboxItem?.fullUrl
    val lightboxTitle: String get() = currentLightboxItem?.title.orEmpty()
    val lightboxSceneId: String? get() = currentLightboxItem?.sceneId
    val lightboxGalleryFile: String? get() = currentLightboxItem?.galleryFile
}

data class DirectorState(
    val oneShotDirectorNote: String = "",
    val memoryPins: List<MemoryPinItem> = emptyList(),
    val localLoreEntries: List<LocalLoreEntry> = emptyList(),
    val pinnedLoreCardIds: Set<String> = emptySet(),
    val loreSearchQuery: String = "",
    val loreFilter: String = "all",
    val selectedLoreCardId: String? = null,
    val loreDetailState: Async<LoreEntryDetailResponse> = Async.Idle,
    val suggestState: Async<List<SuggestItem>> = Async.Idle,
    val rehearseState: Async<RehearseResponse> = Async.Idle,
    val sceneState: Async<Unit> = Async.Idle,
    val imageRelayState: Async<Unit> = Async.Idle,
    val sceneCustomNote: String = "",
) {
    val sceneError: String? get() = sceneState.errorOrNull ?: imageRelayState.errorOrNull
    val activeDirectorNoteCount: Int
        get() = memoryPins.count { it.enabled && it.text.isNotBlank() } +
            (if (oneShotDirectorNote.isNotBlank()) 1 else 0) + pinnedLoreCardIds.size
    val activeCustomLoreCount: Int get() = localLoreEntries.count { it.enabled && it.content.isNotBlank() }
}
