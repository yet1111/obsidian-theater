package com.ye.zhijiantheater.ui

import com.ye.zhijiantheater.data.model.TheaterPrefChange
import com.ye.zhijiantheater.ui.components.TypographyStylePreset
import com.ye.zhijiantheater.ui.theme.TheaterAtmosphere
import com.ye.zhijiantheater.data.model.ContextWaterlineState
import com.ye.zhijiantheater.data.model.HighlightItem
import com.ye.zhijiantheater.data.model.LocalTypographyStyle
import com.ye.zhijiantheater.data.model.LightboxItem
import com.ye.zhijiantheater.data.model.LoreCardItem
import com.ye.zhijiantheater.data.model.ModelOption
import com.ye.zhijiantheater.data.model.NovelSummary
import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.data.model.ReturnRecapSnapshot
import com.ye.zhijiantheater.data.model.SendReceipt
import com.ye.zhijiantheater.data.model.StoryTimePeriod
import com.ye.zhijiantheater.data.model.StreamingLiveState
import com.ye.zhijiantheater.data.model.TheaterMessage
import com.ye.zhijiantheater.data.model.TheaterResponse
import com.ye.zhijiantheater.data.model.UnifiedSession
import com.ye.zhijiantheater.data.model.VolumeColophonCard
import kotlinx.coroutines.flow.StateFlow

enum class AppRoute {
    SPLASH,
    PAIRING,
    BOOKSHELF,
    THEATER,
}

data class TheaterUiState(
    val route: AppRoute = AppRoute.SPLASH,
    val pairingReturnRoute: AppRoute? = null,
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val isLoadingOlder: Boolean = false,
    val errorMessage: String? = null,
    val toastMessage: String? = null,
    val connection: ConnectionState = ConnectionState(),
    val relay: RelayState = RelayState(),
    val session: SessionState = SessionState(),
    val reader: ReaderState = ReaderState(),
    val director: DirectorState = DirectorState(),
) {
    val isNightDimEffective: Boolean
        get() = (session.theater?.prefs?.nightDim ?: true) &&
            (reader.nightClockHour >= 23 || reader.nightClockHour < 6)
    val canNavigateBackFromPairing: Boolean get() = pairingReturnRoute != null
    val isStreamingVisibleHere: Boolean get() = session.isStreamingVisibleHere
    val lastReadNovel: NovelSummary? get() = connection.lastReadNovel
    val contextWaterline: ContextWaterlineState get() = session.contextWaterline
    val showWaterlineSealBanner: Boolean get() = session.showWaterlineSealBanner
    val storyTimePeriod: StoryTimePeriod
        get() = if (!connection.config.storyTimeTintEnabled) StoryTimePeriod.NEUTRAL
        else M2ExperienceLogic.detectStoryTimePeriod(
            storyDate = session.theater?.moment?.storyDate.orEmpty().ifBlank { session.theater?.project?.storyDate.orEmpty() },
            stopPoint = session.theater?.moment?.stopPoint.orEmpty(),
        )
    val totalLoreCount: Int get() = (session.theater?.lore?.totalCount ?: 0) + director.localLoreEntries.size
    val activeDirectorNoteCount: Int get() = director.activeDirectorNoteCount
    val activeCustomLoreCount: Int get() = director.activeCustomLoreCount
    val highlightedMsgIds: Set<String> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        TheaterUiDerivedLogic.highlightedMsgIds(session.theater?.highlights)
    }
    val visibleSessionReceipts: List<SendReceipt> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        TheaterUiDerivedLogic.visibleSessionReceipts(session.theater?.project?.id,
            session.theater?.activeSessionId, session.pendingReceipts)
    }
}

/** Pure, deterministic M2 helpers shared by ViewModel, UI & JVM tests. */
object M2ExperienceLogic {
    const val RETURN_RECAP_THRESHOLD_MS: Long = 6L * 3600L * 1000L

    fun computeWaterline(health: com.ye.zhijiantheater.data.model.SessionHealth?): ContextWaterlineState {
        if (health == null || !health.hasStory) return ContextWaterlineState()
        val turnRatio = (health.turns / 45f).coerceIn(0f, 1f)
        val tokenRatio = (health.totalContextTokens / 160_000f).coerceIn(0f, 1f)
        val ratio = maxOf(turnRatio, tokenRatio)
        val cacheDropped = health.seenCacheHit &&
            health.cacheHitRatePct != null &&
            health.cacheHitRatePct < 45 &&
            health.turns >= 6
        val level = when {
            ratio >= 0.85f || cacheDropped -> "hot"
            ratio >= 0.70f -> "warm"
            else -> "hidden"
        }
        val hint = when {
            cacheDropped -> "缓存命中降至 ${health.cacheHitRatePct}% · 建议一键封卷续写"
            ratio >= 0.85f -> "本卷已聊 ${health.turns} 轮 · 一键封卷开新卷更稳"
            ratio >= 0.70f -> "上下文渐满 · 适时封卷"
            else -> ""
        }
        return ContextWaterlineState(
            ratio = ratio,
            level = level,
            cacheDropped = cacheDropped,
            turns = health.turns,
            totalTokens = health.totalContextTokens,
            promptHint = hint,
        )
    }

    private val storyHour = Regex("""(?<!\d)([01]?\d|2[0-3])\s*[:：点时]""")
    private val nightWords = Regex("""(深夜|午夜|凌晨|半夜|入夜|夜里|夜晚|晚间|夜色|熄灯|晚上|晚饭后)""")
    private val duskWords = Regex("""(黄昏|傍晚|夕阳|日落|落日|薄暮|暮色)""")
    private val morningWords = Regex("""(清晨|早晨|早上|一大早|晨光|早饭|上午)""")
    private val afternoonWords = Regex("""(午后|下午|正午|中午|午饭|烈日)""")

    fun stripRecapMarkdown(raw: String): String =
        com.ye.zhijiantheater.ui.components.extractPlainProsePreview(raw)

    fun detectStoryTimePeriod(storyDate: String, stopPoint: String): StoryTimePeriod {
        val sample = "$storyDate $stopPoint"
        if (sample.isBlank()) return StoryTimePeriod.NEUTRAL
        val hourMatch = storyHour.find(sample)
        val hour = hourMatch?.groupValues?.getOrNull(1)?.toIntOrNull()
        if (hour != null) {
            return when (hour) {
                in 5..10 -> StoryTimePeriod.MORNING
                in 11..16 -> StoryTimePeriod.AFTERNOON
                in 17..19 -> StoryTimePeriod.DUSK
                else -> StoryTimePeriod.NIGHT
            }
        }
        return when {
            nightWords.containsMatchIn(sample) -> StoryTimePeriod.NIGHT
            duskWords.containsMatchIn(sample) -> StoryTimePeriod.DUSK
            morningWords.containsMatchIn(sample) -> StoryTimePeriod.MORNING
            afternoonWords.containsMatchIn(sample) -> StoryTimePeriod.AFTERNOON
            else -> StoryTimePeriod.NEUTRAL
        }
    }

    fun buildReturnRecap(
        theater: TheaterResponse,
        lastExitMs: Long,
        nowMs: Long = System.currentTimeMillis(),
    ): ReturnRecapSnapshot? {
        if (lastExitMs <= 0L) return null
        val elapsedMs = nowMs - lastExitMs
        if (elapsedMs < RETURN_RECAP_THRESHOLD_MS) return null
        val awayHours = (elapsedMs / 3_600_000L).toInt().coerceAtLeast(6)
        val moment = theater.moment
        val timePart = moment?.storyDate?.trim().orEmpty().ifBlank { theater.project.storyDate.trim() }
        val stagePart = moment?.stageShort?.trim().orEmpty().ifBlank { theater.project.stageLabel.trim() }
        val timeAndStage = listOf(timePart, stagePart).filter { it.isNotBlank() }.joinToString(" · ")
        val stopLine = stripRecapMarkdown(
            moment?.stopPoint?.trim().orEmpty().ifBlank { moment?.relationSummary?.trim().orEmpty() },
        ).take(72)
        val lastHeroine = theater.messages.asReversed()
            .firstOrNull { it.role == "assistant" && !it.isOoc && it.kind != "save" && it.text.isNotBlank() }
            ?.text?.trim()
            ?: theater.recap?.text?.trim().orEmpty()
        val cleanedHeroine = stripRecapMarkdown(lastHeroine)
        val lastSentence = cleanedHeroine
            .takeLast(96)
            .trimStart()
            .let { if (cleanedHeroine.length > 96) "…$it" else it }
        if (stopLine.isBlank() && lastSentence.isBlank()) return null
        return ReturnRecapSnapshot(
            projectId = theater.project.id,
            awayHours = awayHours,
            timeAndStage = timeAndStage,
            stopPointLine = stopLine,
            lastLine = lastSentence,
        )
    }
}

/**
 * Frozen UI-to-ViewModel controller contract shared across parallel Codex (engine) & Claude (UI) development.
 */
interface TheaterController {
    val effects: kotlinx.coroutines.flow.SharedFlow<TheaterEffect>
    val highlightedMsgIdsFlow: StateFlow<Set<String>>
    val visibleSessionReceiptsFlow: StateFlow<List<SendReceipt>>
    /** Isolated 120Hz live streaming stream collected strictly inside the active streaming bubble. */
    val streamingLiveState: StateFlow<StreamingLiveState>

    // Lifecycle & Navigation
    fun onAppResumed()
    fun onAppBackgrounded()
    fun openByokWizard()
    fun enterLocalWorkspace()
    fun selectPrologueChoice(choiceId: String)
    fun resetPrologueBook()
    fun testByokConnection(protocol: String, baseUrl: String, apiKey: String)
    fun clearByokTestState()
    fun saveByokProvider(name: String, protocol: String, baseUrl: String, apiKey: String, defaultModel: String,
        models: List<String>, reasoningEffort: String, temperature: Double?, maxTokens: Int?, onSaved: () -> Unit = {})
    fun initialize(pendingProjectId: String? = null, pendingSessionId: String? = null)
    fun probeUsbQuick()
    fun handlePairDeepLink(url: String?, key: String?)
    fun pairAndConnect(url: String, accessKey: String, keyFromSavedConfig: Boolean = false)
    fun loadBookshelf(
        refreshModels: Boolean = false,
        autoOpenProjectId: String? = null,
        autoOpenSessionId: String? = null,
    )
    fun openNovel(projectId: String, sessionId: String? = null, source: String? = null)
    fun continueLastReading()
    fun refreshTheater(silent: Boolean = false)
    fun refreshQuota(force: Boolean = false)
    fun refreshRelays()
    fun saveRelayProfile(
        id: String?,
        name: String,
        protocol: String,
        baseUrl: String,
        apiKey: String?,
        defaultModel: String,
        models: List<String>,
        reasoningEffort: String,
        temperature: Double?,
        maxTokens: Int?,
        enabled: Boolean,
        systemPromptMode: String = "system",
        onSaved: () -> Unit = {},
    )
    fun updateRelayEffort(profile: RelayProfile, effort: String)
    fun updateRelayProtocol(profile: RelayProfile, protocol: String)
    fun deleteRelayProfile(id: String)
    fun testRelayProfile(id: String?, protocol: String, baseUrl: String, apiKey: String?)
    fun clearRelayTestState()
    fun selectRelayModel(profile: RelayProfile, upstreamModelId: String)
    fun refreshCcsChannels()
    fun importCcsChannels(ccsRefs: List<String>)
    fun deepTestRelayProfile(profile: RelayProfile, modelOverride: String? = null)
    fun refreshUsageLedger()
    fun loadOlderMessages()
    fun goBackToBookshelf()
    fun openPairingScreen()
    fun closePairingScreen()
    fun resolveImageUrl(pathOrUrl: String): String

    // Composer, Drafts, Reading Anchor & Modes
    val composerTextFlow: StateFlow<String>
    val composerSyncFlow: StateFlow<ComposerSyncSignal>
    fun onUserTypingComposer(text: String)
    fun appendQuoteToComposer(snippet: String)
    fun updateComposerText(text: String)
    fun saveReadingAnchor(firstVisibleIndex: Int, firstVisibleOffset: Int, anchorMsgId: String = "")
    fun toggleActionDock()
    fun closeActionDock()
    fun setStandaloneMode(enabled: Boolean)
    fun exportDivergedArchive(bookId: String)
    fun adoptMacArchiveHead(bookId: String)
    fun syncLocalVault()
    fun exportRelayKeysToVault()
    fun openSheet(sheet: SheetState)
    fun openModelsSheet(relayTab: Boolean = false)
    fun closeSheet()
    fun toggleFocusMode(enable: Boolean? = null)
    fun togglePeekMode(enable: Boolean? = null)
    fun toggleDisguise(enable: Boolean? = null)

    // In-Theater Search & Jump
    fun openSearch()
    fun closeSearch()
    fun updateSearchQuery(query: String)
    fun nextSearchMatch()
    fun prevSearchMatch()
    fun jumpToMessage(msgId: String)
    fun consumeJumpTarget()

    // Messaging, Idempotent Receipts & Director Shortcuts
    fun sendMessage(overrideText: String? = null)
    fun retryPendingSend(requestId: String)
    fun verifyPendingSend(requestId: String)
    fun dismissPendingSend(requestId: String)
    fun cancelStreaming()
    fun sendQuickSave()
    fun insertDirectorNote()
    fun rewriteLastTurn()
    fun swipeRegenerateLastTurn(modelOverride: String? = null)
    fun selectMessageVariant(msg: TheaterMessage, variantId: String)
    fun startEditLastUserMessage(msg: TheaterMessage)
    fun cancelEditLastUserMessage()
    fun openRetryWithChannel(requestId: String)
    fun cancelRetryWithChannel()
    fun retryPendingSendWithModel(requestId: String, modelId: String)

    // Long-press, Free Text Select, Highlights & Memory Pins
    fun setLongPressedMessage(msg: TheaterMessage?)
    fun openTextSelector(msg: TheaterMessage)
    fun closeTextSelector()
    fun toggleHighlight(msg: TheaterMessage)
    fun removeHighlight(highlightId: String)
    fun reuseMessageToComposer(msg: TheaterMessage)
    fun pinTextAsMemory(text: String)

    // Per-novel Director Notes & Memory Pins
    fun updateOneShotDirectorNote(text: String)
    fun addMemoryPin(text: String)
    fun toggleMemoryPin(pinId: String)
    fun deleteMemoryPin(pinId: String)
    fun clearAllDirectorNotes()

    // Worldbook (Native Lorebook Radar + Local Custom Lore Entries)
    fun openLorebook()
    fun updateLoreSearchQuery(query: String)
    fun setLoreFilter(filter: String)
    fun openLoreEntryDetail(card: LoreCardItem)
    fun closeLoreEntryDetail()
    fun togglePinNativeLoreForNextTurn(card: LoreCardItem)
    fun addLocalLoreEntry(title: String, keywordsRaw: String, content: String, alwaysActive: Boolean)
    fun updateLocalLoreEntry(id: String, title: String, keywordsRaw: String, content: String, alwaysActive: Boolean)
    fun toggleLocalLoreEntry(id: String)
    fun deleteLocalLoreEntry(id: String)

    // Sessions & Manuscript Export
    fun switchSession(session: UnifiedSession)
    fun openNewSessionDialog()
    fun dismissNewSessionDialog()
    fun saveArchiveAndStartNewSession(archiveOld: Boolean = true)
    fun createNewBlankSession(
        title: String? = null,
        archiveOld: Boolean = false,
        recapOverride: String? = null,
    )
    fun renameSession(session: UnifiedSession, newTitle: String)
    fun toggleArchiveSession(session: UnifiedSession)
    fun exportCurrentSessionManuscript(format: String = "md", shareAfter: Boolean = false)

    // Model, Shared Prefs (Instant & Debounced), Local Typography & Media
    fun selectModel(model: ModelOption)
    fun applyTheaterPref(change: TheaterPrefChange)
    fun updateLocalTypography(lineHeightMultiplier: Float? = null, paragraphSpacingDp: Float? = null)
    fun updateLocalTypographyStyle(transform: (LocalTypographyStyle) -> LocalTypographyStyle)
    fun applyTypographyPreset(preset: TypographyStylePreset)
    fun resetLocalTypography()
    fun setBackdropImage(filename: String)
    fun setRoleAvatar(filename: String, isHeroine: Boolean)
    fun openLightbox(imageUrl: String, title: String, sceneId: String? = null, galleryFile: String? = null)
    fun openLightboxList(items: List<LightboxItem>, initialIndex: Int)
    fun onLightboxPageChanged(index: Int)
    fun closeLightbox()
    fun saveLightboxToAlbum(targetItem: LightboxItem? = null)

    // AI Studio & Mac Controls
    fun triggerAiDirectContinue()
    fun openSuggestSheet(refresh: Boolean = false)
    fun openRehearseSheet()
    fun runRehearse(draft: String)
    fun openSceneStudio(targetMsgId: String = "")
    fun updateSceneCustomNote(note: String)
    fun generateScene(regenerateOfSceneId: String = "")
    fun saveImageRelay(baseUrl: String, apiKey: String, model: String, onSaved: () -> Unit = {})
    fun deleteScene(sceneId: String)
    fun deleteGalleryFile(filename: String)
    fun fillFromMacClipboard()
    fun toggleMacCaffeinate()
    fun cycleEyecare()
    fun toggleWakeLock()
    fun toggleVibrateDone()
    fun showToast(msg: String)

    // v2.0.0 M2: Quick Drawer, Waterline, Return Recap, Custom Format Phrases, Treasury & Keepsakes, Story Time Tint
    fun dismissWaterlineHint()
    fun dismissReturnRecap()
    fun addCustomActionPhrase(phrase: String)
    fun removeCustomActionPhrase(phrase: String)
    fun openTreasurySheet(initialTab: TreasuryTab = TreasuryTab.HIGHLIGHTS)
    fun deleteVolumeColophon(colophonId: String)
    fun exportQuotePostcardToAlbum(highlight: HighlightItem, sceneImageUrl: String? = null)
    fun exportColophonToAlbum(colophon: VolumeColophonCard)
    fun setAtmosphere(atmosphere: TheaterAtmosphere)
    fun toggleStoryTimeTint(enabled: Boolean)
    fun toggleTypingToolbar(enabled: Boolean)
    fun toggleActionMotion(enabled: Boolean)
}
