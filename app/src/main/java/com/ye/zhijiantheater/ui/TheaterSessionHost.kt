package com.ye.zhijiantheater.ui

import com.ye.zhijiantheater.data.TheaterRepository
import com.ye.zhijiantheater.data.model.*
import com.ye.zhijiantheater.data.network.ChatStreamEvent
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Only cross-domain actions belong here. State ownership remains in the coordinators. */
internal interface TheaterCoordinatorActions {
    fun emitEffect(effect: TheaterEffect)
    fun showToast(msg: String)
    fun triggerLightHaptic()
    fun isAppForeground(): Boolean
    fun startMonitor(heroineName: String, sessionId: String)
    fun stopMonitor(sessionId: String)
    suspend fun loadTheaterInternal(projectId: String, sessionId: String?, source: String?,
        silent: Boolean, overrideLimit: Int? = null): Boolean
    fun refreshTheater(silent: Boolean)
    fun refreshQuota(force: Boolean)
    fun refreshUsageLedger()
    fun recomputeSearch(latest: Boolean = false)
    fun persistVisibleProject()
    fun effectiveModel(): String
    suspend fun bindModel(projectId: String, sessionId: String, modelId: String)
    suspend fun consumeOneShot(receipt: SendReceipt): SendReceipt
    fun noteVersionFor(projectId: String): Long
    fun removeLightboxItems(cur: TheaterUiState, predicate: (LightboxItem) -> Boolean): TheaterUiState
    fun showLightbox(imageUrl: String, title: String, sceneId: String?, galleryFile: String?)
    fun updateComposerText(text: String)
}

internal interface TheaterCoordinatorHost : TheaterCoordinatorActions {
    val scope: CoroutineScope
    val state: MutableStateFlow<TheaterUiState>
    val composerText: MutableStateFlow<String>
    val composerSync: MutableStateFlow<ComposerSyncSignal>
    var activeProjectId: String
    var desiredSessionId: String?
    var desiredSource: String?
    var loadedLocalProject: String
    var navigationId: Long
    var draftVersion: Long
    var savedDraftVersion: Long
    val hasUnsavedDraft: Boolean get() = draftVersion != savedDraftVersion
    fun markDraftClean(version: Long = draftVersion) { savedDraftVersion = version }
    var longPressProjectId: String
    var longPressSessionId: String
    var lastSyncAt: Long
    val localMutex: Mutex
    val prefsMutex: Mutex

    fun isSessionVisible(projectId: String, sessionId: String): Boolean {
        val current = state.value
        return current.route == AppRoute.THEATER && activeProjectId == projectId &&
            current.session.theater?.activeSessionId == sessionId
    }

    fun openLightbox(imageUrl: String, title: String, sceneId: String? = null, galleryFile: String? = null)
    suspend fun localWrite(block: suspend () -> Unit)
}

internal class DefaultTheaterCoordinatorHost(
    override val scope: CoroutineScope,
    override val state: MutableStateFlow<TheaterUiState>,
    override val composerText: MutableStateFlow<String>,
    private val actions: TheaterCoordinatorActions,
    override val composerSync: MutableStateFlow<ComposerSyncSignal> = MutableStateFlow(ComposerSyncSignal()),
) : TheaterCoordinatorHost, TheaterCoordinatorActions by actions {
    override fun openLightbox(imageUrl: String, title: String, sceneId: String?, galleryFile: String?) =
        actions.showLightbox(imageUrl, title, sceneId, galleryFile)

    override var activeProjectId = ""
    override var desiredSessionId: String? = null
    override var desiredSource: String? = null
    override var loadedLocalProject = ""
    override var navigationId = 0L
    override var draftVersion = 0L
    override var savedDraftVersion = 0L
    override var longPressProjectId = ""
    override var longPressSessionId = ""
    override var lastSyncAt = 0L
    override val localMutex = Mutex()
    override val prefsMutex = Mutex()

    override suspend fun localWrite(block: suspend () -> Unit) {
        localMutex.withLock { block() }
    }
}

/** Receipt recovery uses this port without depending on SendOrchestrator construction. */
internal interface StreamTurnControl {
    val currentStreamRequestId: String?
    var streamJob: Job?
    fun reserveStream(
        requestId: String,
        projectId: String = "",
        sessionId: String = "",
        preserveBuffer: Boolean = false,
        taskId: String = "",
    ): Boolean
    fun resetStream(requestId: String, preserveBuffer: Boolean = false)
    fun applyStreamAnswer(projectId: String, sessionId: String, requestId: String,
        event: ChatStreamEvent, answer: String,
        model: String, mode: String, targetMsgId: String)
}

/** Restore one project atomically. In-flight note edits and drafts win over disk snapshots. */
internal suspend fun TheaterCoordinatorHost.loadProjectLocal(
    repo: TheaterRepository, projectId: String, nav: Long,
    director: DirectorLoreCoordinator,
): Long? = localMutex.withLock {
    val draftRevision = draftVersion
    val noteRevision = director.noteVersionFor(projectId)
    val lastExit = repo.getLastExitTime(projectId)
    val colophons = repo.getVolumeColophons(projectId)
    val phrases = repo.getCustomActionPhrases()
    val draft = repo.getDraft(projectId)
    val style = LocalTypography.clamp(repo.getLocalTypography(projectId))
    val savedNote = repo.getOneShotNote(projectId)
    val pins = repo.getMemoryPins(projectId)
    val loreEntries = repo.getLocalLoreEntries(projectId)
    val receipts = repo.getPendingReceipts(projectId).associate { receipt ->
        val live = state.value.session.pendingReceipts[receipt.requestId]
        receipt.requestId to (live ?: if (receipt.status == SendReceiptStatus.SENDING || receipt.status == SendReceiptStatus.ACCEPTED)
            receipt.copy(status = SendReceiptStatus.NEEDS_VERIFICATION) else receipt)
    }
    if (nav != navigationId) return@withLock null
    loadedLocalProject = projectId
    val note = director.onProjectNotesLoaded(projectId, savedNote, noteRevision)
    if (draftVersion == draftRevision) {
        syncComposerText(draft)
        markDraftClean(draftRevision)
    }
    state.update { it.copy(
        reader = it.reader.copy(localTypography = style, customActionPhrases = phrases),
        director = it.director.copy(oneShotDirectorNote = note, memoryPins = pins, localLoreEntries = loreEntries),
        session = it.session.copy(volumeColophons = colophons, pendingReceipts = it.session.pendingReceipts + receipts),
    ) }
    lastExit
}

internal fun TheaterCoordinatorHost.syncComposerText(text: String) {
    composerText.value = text
    composerSync.syncComposerText(text)
}

internal data class ComposerDraftSnapshot(val version: Long, val text: String)

internal fun TheaterCoordinatorHost.dirtyDraftSnapshot(): ComposerDraftSnapshot? =
    if (hasUnsavedDraft) ComposerDraftSnapshot(draftVersion, composerText.value) else null

/** Called under localWrite. A detached project's snapshot still belongs to its original project. */
internal suspend fun TheaterCoordinatorHost.saveDirtyDraft(
    pid: String,
    save: suspend (String, String) -> Unit,
    snapshot: ComposerDraftSnapshot? = dirtyDraftSnapshot(),
) {
    if (snapshot == null || snapshot.version == savedDraftVersion) return
    save(pid, snapshot.text)
    if (draftVersion == snapshot.version && loadedLocalProject == pid) markDraftClean(snapshot.version)
}

internal fun TheaterCoordinatorHost.updateDraft(
    save: suspend (String, String) -> Unit,
    draftJobs: MutableMap<String, Job>,
    text: String,
) {
    val version = ++draftVersion
    composerText.value = text
    val pid = activeProjectId.takeIf { it.isNotBlank() && it == loadedLocalProject } ?: return
    draftJobs.remove(pid)?.cancel()
    draftJobs[pid] = scope.launch {
        delay(300)
        try {
            localWrite {
                if (draftVersion == version && loadedLocalProject == pid) saveDirtyDraft(pid, save)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (failure: Exception) {
            showToast("草稿保存失败：${failure.message}")
        }
    }
}

internal fun TheaterCoordinatorHost.refreshVisibleTheater(silent: Boolean) {
    val cur = state.value.session.theater ?: return
    val targetPid = activeProjectId.ifBlank { cur.project.id }
    val targetSid = desiredSessionId ?: cur.activeSessionId.ifBlank { null }
    val targetSrc = desiredSource ?: cur.activeSource.ifBlank { null }
    scope.launch { loadTheaterInternal(targetPid, targetSid, targetSrc, silent) }
}

internal fun TheaterCoordinatorHost.showTimedToast(msg: String, previous: Job?): Job {
    previous?.cancel()
    state.update { it.copy(toastMessage = msg) }
    return scope.launch {
        delay(2600)
        state.update { if (it.toastMessage == msg) it.copy(toastMessage = null) else it }
    }
}

internal fun TheaterCoordinatorHost.clearNavigationPointers() {
    activeProjectId = ""
    desiredSessionId = null
    desiredSource = null
    longPressProjectId = ""
    longPressSessionId = ""
}

/** Shared slot and job owner. Sending and receipt recovery depend on this port, never each other. */
internal class DefaultStreamTurnControl(
    private val host: TheaterCoordinatorHost,
    private val streaming: StreamingCoordinator,
) : StreamTurnControl {
    private val slot = StreamSlotLogic()
    override val currentStreamRequestId: String? get() = slot.requestId
    override var streamJob: Job? = null

    override fun reserveStream(requestId: String, projectId: String, sessionId: String, preserveBuffer: Boolean, taskId: String): Boolean {
        if (!slot.acquire(requestId, host.state.value.session.isStreaming, host.state.value.session.swipeBusyMsgId)) return false
        streaming.reserve(projectId, sessionId, preserveBuffer, taskId)
        return true
    }

    override fun resetStream(requestId: String, preserveBuffer: Boolean) {
        if (!slot.release(requestId)) return
        if (preserveBuffer) streaming.deactivatePreservingBuffer() else streaming.reset()
        host.state.update { it.copy(session = it.session.copy(isCancelling = false)) }
    }

    override fun applyStreamAnswer(projectId: String, sessionId: String, requestId: String,
        event: ChatStreamEvent, answer: String, model: String, mode: String, targetMsgId: String) {
        host.state.update { cur ->
            val theater = cur.session.theater
            if (theater == null || theater.project.id != projectId || theater.activeSessionId != sessionId) return@update cur
            val updated = StreamMessageReducer.apply(theater, event, answer, model, mode, targetMsgId, requestId)
            cur.copy(session = cur.session.copy(theater = updated))
        }
    }
}

internal fun TheaterCoordinatorHost.finishGeneration(projectId: String, sessionId: String) {
    state.update { cur ->
        val th = cur.session.theater
        if (th == null || th.project.id != projectId || th.activeSessionId != sessionId) return@update cur
        cur.copy(session = cur.session.copy(theater = th.copy(isGenerating = false, activeTaskId = "")))
    }
}
