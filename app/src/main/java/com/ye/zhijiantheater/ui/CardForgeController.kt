package com.ye.zhijiantheater.ui

import android.net.Uri
import com.ye.zhijiantheater.ZhijianApp
import com.ye.zhijiantheater.data.cardforge.CardForgeEngine
import com.ye.zhijiantheater.data.cardforge.CardForgeInterviewLogic
import com.ye.zhijiantheater.data.cardforge.ForgeBrief
import com.ye.zhijiantheater.data.cardforge.ForgeCardDraft
import com.ye.zhijiantheater.data.cardforge.ForgeImageStyle
import com.ye.zhijiantheater.data.cardforge.ForgeInterviewAnswer
import com.ye.zhijiantheater.data.cardforge.ForgeOutline
import com.ye.zhijiantheater.data.cardforge.ForgePlayerPreset
import com.ye.zhijiantheater.data.cardforge.ForgePreset
import com.ye.zhijiantheater.data.cardimport.CardImageRole
import com.ye.zhijiantheater.data.cardimport.ImportedCardAsset
import com.ye.zhijiantheater.data.workspace.Workspace
import com.ye.zhijiantheater.util.TheaterLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream

class CardForgeController internal constructor(
    private val scope: CoroutineScope,
    private val engine: CardForgeEngine,
    private val currentState: () -> TheaterUiState,
    private val resolveOwnerKey: suspend () -> String,
    private val ensureLocalForCommit: suspend () -> String,
    private val openSheet: (SheetState) -> Unit,
    private val onBookCommitted: (String?) -> Unit,
    private val toast: (String) -> Unit,
    private val openInputStream: (Uri) -> InputStream?,
    private val refreshImageRelay: () -> Unit,
    private val bindPersona: suspend (String, String, String) -> Unit = { _, _, _ -> },
) {
    private val _uiState = MutableStateFlow(CardForgeUiState())
    val uiState: StateFlow<CardForgeUiState> = _uiState.asStateFlow()
    private val taskLock = Any()
    private var activeToken: Long = 0L
    private var activeJob: Job? = null
    private var commitInFlight: Boolean = false
    private var commitStagingHeld: File? = null
    private var commitSucceeded: Boolean = false
    private var cleared: Boolean = false

    fun open() {
        refreshImageRelay()
        openSheet(SheetState.CardForge)
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun selectModelOverride(modelId: String?) {
        val cleaned = modelId?.trim()?.takeIf { it.isNotEmpty() }
        _uiState.update { it.copy(overrideModelId = cleaned, errorMessage = null) }
    }

    fun toggleDetailsExpanded() {
        _uiState.update { it.copy(detailsExpanded = !it.detailsExpanded) }
    }

    fun updateBrief(transform: (ForgeBrief) -> ForgeBrief) {
        _uiState.update { it.copy(brief = transform(it.brief).detachIfEdited(it.brief), errorMessage = null) }
    }

    fun applyPreset(preset: ForgePreset) {
        _uiState.update { it.copy(brief = CardForgeLogic.applyPreset(it.brief, preset), errorMessage = null) }
    }

    fun applyPlayerPreset(preset: ForgePlayerPreset) {
        updateBrief { CardForgeLogic.applyPlayerPreset(it, preset).copy(boundPersonaId = null) }
    }

    fun updateOutline(transform: (ForgeOutline) -> ForgeOutline) {
        _uiState.update { cur ->
            val outline = cur.outline ?: return@update cur
            val next = transform(outline)
            val edited = next.playerName != outline.playerName || next.playerPersonaSummary != outline.playerPersonaSummary
            cur.copy(outline = next, brief = if (edited) cur.brief.copy(boundPersonaId = null) else cur.brief, errorMessage = null)
        }
    }
    fun updateDraft(transform: (ForgeCardDraft) -> ForgeCardDraft) {
        _uiState.update { cur ->
            val draft = cur.draft ?: return@update cur
            val next = transform(draft)
            val clamped = CardForgeLogic.clampGreetingIndex(next, cur.selectedGreetingIndex)
            val edited = next.playerName != draft.playerName || next.playerPersona != draft.playerPersona
            val brief = if (edited) cur.brief.copy(boundPersonaId = null) else cur.brief
            cur.copy(draft = next, brief = brief, selectedGreetingIndex = clamped, errorMessage = null)
        }
    }

    fun selectGreeting(index: Int) {
        _uiState.update { cur ->
            cur.copy(selectedGreetingIndex = CardForgeLogic.clampGreetingIndex(cur.draft, index))
        }
    }

    fun setImageStyle(style: ForgeImageStyle) {
        _uiState.update { it.copy(imageStyle = style) }
    }

    fun setSyncAvatarFromCover(enabled: Boolean) {
        _uiState.update { it.copy(syncAvatarFromCover = enabled) }
    }

    fun goToStep(step: CardForgeStep) {
        _uiState.update { cur ->
            if (cur.isBusy) return@update cur
            if (step !in CardForgeLogic.unlockedSteps(cur)) return@update cur
            cur.copy(step = step, errorMessage = null)
        }
    }

    fun cancelActiveTask() {
        val jobToCancel = synchronized(taskLock) {
            val task = _uiState.value.busyTask ?: return
            if (!task.cancellable || commitInFlight) return
            activeToken++
            val job = activeJob
            activeJob = null
            _uiState.update { it.copy(busyTask = null, pendingInterviewInput = null) }
            job
        }
        jobToCancel?.cancel()
    }

    fun sendInterviewMessage(rawInput: String) {
        val clean = rawInput.trim()
        if (clean.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "请先输入想法或选择回答") }
            return
        }
        val current = _uiState.value
        val model = activeModelId(current) ?: run {
            _uiState.update { it.copy(errorMessage = "请先配置并启用一个本机中转模型") }
            return
        }
        val history = current.interviewMessages
        val brief = current.brief
        launchExclusive(CardForgeBusyTask.INTERVIEW, pendingInterview = clean) { token ->
            val ownerKey = resolveOwnerKey()
            val result = engine.runInterviewTurn(ownerKey, model, history, brief, clean)
            applyIfOwner(token) {
                _uiState.update { cur -> CardForgeLogic.mergeInterviewTurn(cur, clean, result, token) }
            }
        }
    }

    fun submitInterviewAnswers(answers: List<ForgeInterviewAnswer>, extraNote: String = "") {
        sendInterviewMessage(CardForgeInterviewLogic.formatUserAnswerMessage(answers, extraNote))
    }

    fun startWithPreset(preset: ForgePreset) {
        _uiState.update { it.copy(brief = CardForgeLogic.applyPreset(it.brief, preset), errorMessage = null) }
        if (activeModelId(_uiState.value) != null) sendInterviewMessage(preset.premise)
    }

    fun generateOutline(revisionNote: String = "") {
        val current = _uiState.value
        val model = activeModelId(current) ?: run {
            _uiState.update { it.copy(errorMessage = "请先配置并启用一个本机中转模型") }
            return
        }
        val interviewNotes = CardForgeInterviewLogic.formatTranscriptForGeneration(current.interviewMessages)
        if (current.brief.premise.isBlank() && interviewNotes.isBlank()) {
            _uiState.update { it.copy(errorMessage = "请先和导演聊几句灵感或挑选一组起手预设") }
            return
        }
        val cleanNote = revisionNote.trim()
        val isRevision = cleanNote.isNotEmpty()
        val previous = if (isRevision) current.outline else null
        launchExclusive(CardForgeBusyTask.OUTLINE) { token ->
            val ownerKey = resolveOwnerKey()
            val outline = engine.generateOutline(ownerKey, model, current.brief, previous, cleanNote, interviewNotes)
            var staleAssets: List<ImportedCardAsset> = emptyList()
            applyIfOwner(token) {
                _uiState.update { cur ->
                    if (!isRevision) {
                        staleAssets = cur.assets.values.toList()
                        cur.copy(
                            outline = outline,
                            outlineRevision = cur.outlineRevision + 1L,
                            draft = null,
                            assets = emptyMap(),
                            selectedGreetingIndex = 0,
                            step = CardForgeStep.OUTLINE,
                            busyTask = null,
                            errorMessage = null,
                        )
                    } else {
                        cur.copy(
                            outline = outline,
                            outlineRevision = cur.outlineRevision + 1L,
                            step = CardForgeStep.OUTLINE,
                            busyTask = null,
                            errorMessage = null,
                        )
                    }
                }
            }
            if (staleAssets.isNotEmpty()) deleteUnusedAssetFiles(staleAssets, emptyMap())
        }
    }

    fun generateCard(useOutline: Boolean, revisionNote: String = "") {
        val current = _uiState.value
        val model = activeModelId(current) ?: run {
            _uiState.update { it.copy(errorMessage = "请先配置并启用一个本机中转模型") }
            return
        }
        val interviewNotes = CardForgeInterviewLogic.formatTranscriptForGeneration(current.interviewMessages)
        if (current.brief.premise.isBlank() && interviewNotes.isBlank()) {
            _uiState.update { it.copy(errorMessage = "请先和导演聊几句灵感或挑选一组起手预设") }
            return
        }
        val cleanNote = revisionNote.trim()
        val isRevision = cleanNote.isNotEmpty() && current.draft != null
        val outline = if (useOutline) current.outline else null
        val previous = if (isRevision) current.draft else null
        launchExclusive(CardForgeBusyTask.CARD) { token ->
            val ownerKey = resolveOwnerKey()
            val draft = engine.generateCard(ownerKey, model, current.brief, outline, previous, cleanNote, interviewNotes)
            var staleAssets: List<ImportedCardAsset> = emptyList()
            applyIfOwner(token) {
                _uiState.update { cur ->
                    if (isRevision) {
                        cur.copy(
                            draft = draft,
                            selectedGreetingIndex = CardForgeLogic.clampGreetingIndex(draft, cur.selectedGreetingIndex),
                            step = CardForgeStep.PREVIEW,
                            busyTask = null,
                            errorMessage = null,
                        )
                    } else {
                        staleAssets = cur.assets.values.toList()
                        cur.copy(
                            outline = if (useOutline) outline else null,
                            draft = draft,
                            assets = emptyMap(),
                            selectedGreetingIndex = 0,
                            step = CardForgeStep.PREVIEW,
                            busyTask = null,
                            errorMessage = null,
                        )
                    }
                }
            }
            if (staleAssets.isNotEmpty()) deleteUnusedAssetFiles(staleAssets, emptyMap())
        }
    }

    fun generateImage(role: CardImageRole, promptOverride: String? = null) {
        val current = _uiState.value
        val draft = current.draft ?: return
        val prompt = (promptOverride ?: defaultImagePrompt(draft, role)).trim()
        if (prompt.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "请先填写生图画面描述") }
            return
        }
        val task = if (role == CardImageRole.COVER) CardForgeBusyTask.COVER else CardForgeBusyTask.AVATAR
        val syncAvatar = role == CardImageRole.COVER && current.syncAvatarFromCover
        launchExclusive(task) { token ->
            val ownerKey = resolveOwnerKey()
            val stagingDir = ensureSessionStaging(token)
            val generated = engine.generateDraftImage(
                ownerKey = ownerKey,
                sessionStagingDir = stagingDir,
                role = role,
                prompt = prompt,
                style = current.imageStyle,
                syncAvatarFromCover = syncAvatar,
            )
            val applied = mergeAssetsIfOwner(token, generated)
            if (applied) {
                toast(if (syncAvatar) "封面与头像已生成" else if (role == CardImageRole.COVER) "封面已生成" else "头像已生成")
            } else {
                deleteUnusedAssetFiles(generated.values.toList(), _uiState.value.assets)
            }
        }
    }

    fun importImage(role: CardImageRole, uri: Uri) {
        importImageStream(role) { openInputStream(uri) }
    }

    internal fun importImageStream(role: CardImageRole, openStream: () -> InputStream?) {
        val current = _uiState.value
        val syncAvatar = role == CardImageRole.COVER && current.syncAvatarFromCover
        launchExclusive(CardForgeBusyTask.IMPORT_IMAGE) { token ->
            val stagingDir = ensureSessionStaging(token)
            val imported = engine.importDraftImageFromStream(
                sessionStagingDir = stagingDir,
                role = role,
                openStream = {
                    requireNotNull(openStream()) { "无法读取所选图片，请重新选择" }
                },
                syncAvatarFromCover = syncAvatar,
            )
            val applied = mergeAssetsIfOwner(token, imported)
            if (applied) {
                toast(if (role == CardImageRole.COVER) "封面已更新" else "头像已更新")
            } else {
                deleteUnusedAssetFiles(imported.values.toList(), _uiState.value.assets)
            }
        }
    }

    fun removeImage(role: CardImageRole) {
        if (_uiState.value.isBusy) return
        val removed = _uiState.value.assets[role] ?: return
        val remaining = _uiState.value.assets - role
        _uiState.update { it.copy(assets = remaining, errorMessage = null) }
        deleteUnusedAssetFiles(listOf(removed), remaining)
    }

    fun commit(openImmediately: Boolean, boundPersonaId: String? = _uiState.value.brief.boundPersonaId) {
        val current = _uiState.value
        val draft = current.draft ?: return
        if (!CardForgeLogic.canCommit(current)) return
        val greetingIndex = CardForgeLogic.clampGreetingIndex(draft, current.selectedGreetingIndex)
        val snapshotStaging = current.sessionStagingDir
        launchExclusive(CardForgeBusyTask.COMMIT, isCommit = true, heldCommitStaging = snapshotStaging) { token ->
            var bindingError: String? = null
            val book = withContext(NonCancellable) {
                val ownerKey = ensureLocalForCommit()
                val book = engine.commitDraft(ownerKey, draft, current.assets, greetingIndex)
                synchronized(taskLock) { commitSucceeded = true }
                try {
                    boundPersonaId?.let { bindPersona(ownerKey, book.bookId, it) }
                } catch (error: Exception) {
                    bindingError = "面具绑定失败，可在书目菜单重选"
                }
                book
            }
            val notifyUi = synchronized(taskLock) { !cleared && token == activeToken }
            if (notifyUi) {
                openSheet(SheetState.None)
                onBookCommitted(book.bookId.takeIf { openImmediately })
                toast(listOfNotNull("已将《${book.title}》收入本机书架", bindingError).joinToString("；"))
            }
        }
    }

    fun resetSession() {
        val (jobToCancel, staleStaging) = synchronized(taskLock) {
            val task = _uiState.value.busyTask
            if (commitInFlight || (task != null && !task.cancellable)) return
            activeToken++
            val job = activeJob
            activeJob = null
            val dir = _uiState.value.sessionStagingDir
            val overrideModel = _uiState.value.overrideModelId
            _uiState.value = CardForgeUiState(overrideModelId = overrideModel)
            job to dir
        }
        jobToCancel?.cancel()
        cleanupStagingAsync(staleStaging)
    }

    fun clear() {
        val (jobToCancel, dirToDeleteNow) = synchronized(taskLock) {
            cleared = true
            if (commitInFlight) {
                null to null
            } else {
                activeToken++
                val job = activeJob
                activeJob = null
                val dir = _uiState.value.sessionStagingDir
                _uiState.value = CardForgeUiState()
                job to dir
            }
        }
        jobToCancel?.cancel()
        if (dirToDeleteNow != null) {
            cleanupScope.launch { safeCleanupStaging(dirToDeleteNow) }
        }
    }

    private fun activeModelId(state: CardForgeUiState): String? {
        val appState = currentState()
        return CardForgeLogic.resolveActiveModel(
            overrideModelId = state.overrideModelId,
            selectedModel = appState.connection.config.selectedModel,
            relays = appState.relay.relays,
        )?.id
    }

    private fun defaultImagePrompt(draft: ForgeCardDraft, role: CardImageRole): String {
        val primary = if (role == CardImageRole.COVER) draft.coverImagePrompt else draft.avatarImagePrompt
        if (primary.isNotBlank()) return primary
        return draft.tagline.ifBlank { "${draft.heroineName}，${draft.bookTitle}" }
    }

    private suspend fun ensureSessionStaging(token: Long): File {
        val existing = _uiState.value.sessionStagingDir
        if (existing != null && existing.isDirectory) return existing
        var created: File? = null
        var adopted: File? = null
        var discardCreated = false
        try {
            val dir = withContext(NonCancellable + Dispatchers.IO) {
                engine.createSessionStagingDir().also { created = it }
            }
            currentCoroutineContext().ensureActive()
            synchronized(taskLock) {
                if (cleared || token != activeToken) {
                    discardCreated = true
                } else {
                    val current = _uiState.value.sessionStagingDir
                    if (current != null && current.isDirectory) {
                        adopted = current
                        discardCreated = true
                    } else {
                        _uiState.update { it.copy(sessionStagingDir = dir) }
                        adopted = dir
                    }
                }
            }
        } catch (ce: CancellationException) {
            discardCreated = true
            throw ce
        } finally {
            val stale = created
            if (discardCreated && stale != null) {
                withContext(NonCancellable + Dispatchers.IO) { safeCleanupStaging(stale) }
            }
        }
        return adopted ?: throw CancellationException("工坊任务已取消")
    }

    private fun mergeAssetsIfOwner(token: Long, incoming: Map<CardImageRole, ImportedCardAsset>): Boolean {
        val replaced = mutableListOf<ImportedCardAsset>()
        var merged = emptyMap<CardImageRole, ImportedCardAsset>()
        val applied = synchronized(taskLock) {
            if (cleared || token != activeToken) {
                false
            } else {
                _uiState.update { cur ->
                    incoming.keys.forEach { role -> cur.assets[role]?.let(replaced::add) }
                    merged = cur.assets + incoming
                    cur.copy(assets = merged, busyTask = null, errorMessage = null)
                }
                true
            }
        }
        if (applied) deleteUnusedAssetFiles(replaced, merged)
        return applied
    }

    private fun deleteUnusedAssetFiles(candidates: List<ImportedCardAsset>, active: Map<CardImageRole, ImportedCardAsset>) {
        val livePaths = active.values.mapTo(mutableSetOf()) { it.sanitized.absolutePath }
        val unused = candidates.filter { it.sanitized.absolutePath !in livePaths }
        if (unused.isEmpty()) return
        val liveDirs = active.values.mapNotNull { it.sanitized.parentFile?.absolutePath }.toSet()
        cleanupScope.launch {
            unused.forEach { asset -> asset.sanitized.delete() }
            unused.mapNotNull { it.sanitized.parentFile }
                .distinctBy { it.absolutePath }
                .filter { it.absolutePath !in liveDirs }
                .forEach { dir -> dir.deleteRecursively() }
        }
    }

    private fun cleanupStagingAsync(dir: File?) {
        if (dir == null) return
        cleanupScope.launch { safeCleanupStaging(dir) }
    }

    private fun safeCleanupStaging(dir: File) {
        try {
            engine.cleanupStagingDir(dir)
        } catch (ignored: Exception) {
            TheaterLog.w("CardForge", "cleanup_staging_failed", ignored)
        }
    }

    private inline fun applyIfOwner(token: Long, block: () -> Unit): Boolean = synchronized(taskLock) {
        if (cleared || token != activeToken) {
            false
        } else {
            block()
            true
        }
    }

    private fun launchExclusive(
        task: CardForgeBusyTask,
        isCommit: Boolean = false,
        heldCommitStaging: File? = null,
        pendingInterview: String? = null,
        block: suspend (Long) -> Unit,
    ) {
        val token = synchronized(taskLock) {
            if (cleared || commitInFlight || _uiState.value.isBusy) return
            val nextToken = ++activeToken
            if (isCommit) {
                commitInFlight = true
                commitStagingHeld = heldCommitStaging
                commitSucceeded = false
            }
            _uiState.update { it.copy(busyTask = task, pendingInterviewInput = pendingInterview, errorMessage = null) }
            nextToken
        }
        val launched = scope.launch {
            try {
                block(token)
            } catch (ce: CancellationException) {
                applyIfOwner(token) { _uiState.update { it.copy(busyTask = null, pendingInterviewInput = null) } }
                throw ce
            } catch (error: Exception) {
                TheaterLog.w("CardForge", "task_${task.name.lowercase()}_failed", error)
                val message = error.message?.takeIf(String::isNotBlank) ?: "操作失败，请稍后重试"
                applyIfOwner(token) {
                    _uiState.update { it.copy(busyTask = null, pendingInterviewInput = null, errorMessage = message) }
                }
            }
        }
        synchronized(taskLock) {
            if (token == activeToken && !cleared) {
                activeJob = launched
            } else if (!isCommit) {
                launched.cancel()
            }
        }
        launched.invokeOnCompletion {
            val dirToCleanup = synchronized(taskLock) {
                val held = if (isCommit) {
                    val succeededNow = commitSucceeded
                    commitInFlight = false
                    val staged = commitStagingHeld
                    commitStagingHeld = null
                    commitSucceeded = false
                    if (succeededNow && !cleared && token == activeToken) {
                        val keepOverride = _uiState.value.overrideModelId
                        _uiState.value = CardForgeUiState(overrideModelId = keepOverride)
                    }
                    if (succeededNow || cleared) staged else null
                } else {
                    null
                }
                if (token == activeToken) {
                    activeJob = null
                    if (!cleared && _uiState.value.busyTask == task) {
                        _uiState.update { it.copy(busyTask = null, pendingInterviewInput = null) }
                    }
                }
                held
            }
            if (dirToCleanup != null) cleanupStagingAsync(dirToCleanup)
        }
    }

    companion object {
        private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        fun create(
            app: ZhijianApp, scope: CoroutineScope, state: StateFlow<TheaterUiState>, openSheet: (SheetState) -> Unit,
            enterLocal: suspend () -> Unit, onBookCommitted: (String?) -> Unit, toast: (String) -> Unit, refreshImageRelay: () -> Unit,
        ): CardForgeController = buildCardForgeController(
            app, scope, state, openSheet, enterLocal, onBookCommitted, toast, refreshImageRelay,
        )
    }
}
