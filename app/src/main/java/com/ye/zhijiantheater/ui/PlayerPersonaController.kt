package com.ye.zhijiantheater.ui

import android.net.Uri
import com.ye.zhijiantheater.data.cardforge.*
import com.ye.zhijiantheater.data.local.VaultBookPersonaBindingEntity
import com.ye.zhijiantheater.data.local.VaultPlayerPersonaEntity
import com.ye.zhijiantheater.data.persona.*
import com.ye.zhijiantheater.data.workspace.Workspace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.io.InputStream
import java.util.UUID

data class PersonaEditorState(
    val personaId: String? = null,
    val draft: PersonaForgeResult = PersonaForgeResult(),
    val avatarSha256: String = "",
    val avatarPreview: File? = null,
    val isDefault: Boolean = false,
    val creationId: UUID = UUID.randomUUID(),
)

enum class PersonaTask { SAVE, DELETE, DEFAULT, BIND, INTERVIEW, GENERATE, AVATAR }

data class PlayerPersonaUiState(
    val personas: List<VaultPlayerPersonaEntity> = emptyList(),
    val boundBookCounts: Map<String, Int> = emptyMap(),
    val activeBookId: String? = null,
    val activeBookBinding: VaultBookPersonaBindingEntity? = null,
    val effectiveIdentity: EffectivePlayerIdentity? = null,
    val editor: PersonaEditorState? = null,
    val interviewMessages: List<ForgeInterviewMessage> = emptyList(),
    val pendingInterviewInput: String? = null,
    val brief: String = "",
    val overrideModelId: String? = null,
    val imageStyle: ForgeImageStyle = ForgeImageStyle.CINEMATIC,
    val busyTask: PersonaTask? = null,
    val errorMessage: String? = null,
) {
    val isBusy: Boolean get() = busyTask != null
    val interviewReady: Boolean get() = interviewMessages.any { it.readyToForge }
}

class PlayerPersonaController internal constructor(
    private val scope: CoroutineScope,
    private val store: PlayerPersonaStore,
    private val engine: PlayerPersonaEngine,
    private val workspace: StateFlow<Workspace>,
    private val model: (String?) -> String?,
    private val openSheet: (SheetState) -> Unit,
    private val openStream: (Uri) -> InputStream?,
    private val onActiveBookIdentityChanged: () -> Unit,
    private val bookFallbackIdentity: (String) -> Triple<String, String, String> = { Triple("", "", "") },
) {
    private val state = MutableStateFlow(PlayerPersonaUiState())
    val uiState = state.asStateFlow()
    private var activeJob: Job? = null
    private var refreshJob: Job? = null
    private var staged: PersonaAvatarDraft? = null
    private var owner = workspace.value.ownerKey
    private val ownerJob = scope.launch {
        workspace.collect {
            if (owner != it.ownerKey) {
                reset()
                owner = it.ownerKey
            }
        }
    }

    fun openLibrary(bookId: String? = null) {
        val currentOwner = workspace.value.ownerKey
        if (owner != currentOwner) {
            reset()
            owner = currentOwner
        } else {
            cancelActiveTask()
            staged?.close()
            staged = null
            state.update {
                it.copy(
                    editor = null, brief = "", interviewMessages = emptyList(), pendingInterviewInput = null,
                    activeBookBinding = null, effectiveIdentity = null, errorMessage = null,
                )
            }
        }
        state.update { it.copy(activeBookId = bookId) }
        openSheet(SheetState.PlayerPersonas(bookId))
        refresh()
    }

    fun refresh() {
        refreshJob?.cancel()
        val currentOwner = workspace.value.ownerKey
        if (owner != currentOwner) {
            reset()
            owner = currentOwner
        }
        val expected = owner
        val book = state.value.activeBookId
        val fallback = book?.let(bookFallbackIdentity) ?: Triple("", "", "")
        refreshJob = scope.launch {
            try {
                val library = store.library(expected, book, fallback.first, fallback.second, fallback.third)
                ensureActive()
                if (workspace.value.ownerKey == expected && state.value.activeBookId == book) state.update {
                    it.copy(personas = library.personas, boundBookCounts = library.boundBookCounts,
                        activeBookBinding = library.binding, effectiveIdentity = library.effective)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (workspace.value.ownerKey == expected) state.update { it.copy(errorMessage = "读取面具库失败") }
            }
        }
    }

    fun startNew() = replaceEditor(PersonaEditorState())

    fun startEdit(personaId: String) {
        val row = state.value.personas.find { it.personaId == personaId && it.ownerKey == workspace.value.ownerKey } ?: return
        replaceEditor(PersonaEditorState(personaId, row.draft(), row.avatarSha256, isDefault = row.isDefault))
    }

    fun closeEditor() = replaceEditor(null)

    private fun replaceEditor(editor: PersonaEditorState?) {
        cancelActiveTask()
        staged?.close()
        staged = null
        state.update {
            it.copy(editor = editor, brief = "", interviewMessages = emptyList(), pendingInterviewInput = null, errorMessage = null)
        }
    }

    fun updateDraft(transform: (PersonaForgeResult) -> PersonaForgeResult) {
        if (state.value.busyTask != null) return
        state.update { cur -> cur.copy(editor = cur.editor?.let { it.copy(draft = transform(it.draft)) }, errorMessage = null) }
    }

    fun updateEditorDefault(isDefault: Boolean) {
        if (state.value.busyTask != null) return
        state.update { cur -> cur.copy(editor = cur.editor?.copy(isDefault = isDefault), errorMessage = null) }
    }

    fun setImageStyle(style: ForgeImageStyle) {
        state.update { it.copy(imageStyle = style) }
    }

    fun updateBrief(value: String) { state.update { it.copy(brief = value) } }
    fun selectModelOverride(id: String?) { state.update { it.copy(overrideModelId = id?.takeIf(String::isNotBlank)) } }
    fun clearError() { state.update { it.copy(errorMessage = null) } }

    fun saveEditor(bindToActiveBook: Boolean = false) {
        val edit = state.value.editor ?: return
        val bookToBind = state.value.activeBookId.takeIf { bindToActiveBook }
        runTask(PersonaTask.SAVE) { expected ->
            val savedId = store.save(expected, edit.personaId, edit.draft, edit.avatarSha256, staged, edit.creationId, edit.isDefault)
            if (bookToBind != null) {
                store.bind(expected, bookToBind, BookPersonaBindingMode.SPECIFIC, savedId)
            }
            checkOwner(expected)
            staged?.close()
            staged = null
            state.update { it.copy(editor = null, brief = "", interviewMessages = emptyList(), pendingInterviewInput = null) }
            changed()
        }
    }

    fun deletePersona(id: String) = runTask(PersonaTask.DELETE) { expected ->
        store.delete(expected, id)
        checkOwner(expected)
        if (state.value.editor?.personaId == id) {
            staged?.close()
            staged = null
            state.update { it.copy(editor = null, brief = "", interviewMessages = emptyList()) }
        }
        changed()
    }

    fun setDefault(id: String) = runTask(PersonaTask.DEFAULT) { expected ->
        store.setDefault(expected, id)
        checkOwner(expected)
        changed()
    }

    fun clearDefault() = runTask(PersonaTask.DEFAULT) { expected ->
        store.clearDefault(expected)
        checkOwner(expected)
        changed()
    }

    fun bindBook(bookId: String, mode: BookPersonaBindingMode, personaId: String? = null) = runTask(PersonaTask.BIND) { expected ->
        store.bind(expected, bookId, mode, personaId)
        checkOwner(expected)
        changed()
    }

    private fun changed() {
        refresh()
        onActiveBookIdentityChanged()
    }

    fun startWithPreset(preset: PersonaForgePreset) {
        startNew()
        updateBrief(preset.brief)
    }

    fun sendInterviewMessage(input: String) {
        val clean = input.trim()
        if (clean.isEmpty() || state.value.editor == null || state.value.busyTask != null) return
        runTask(PersonaTask.INTERVIEW) { expected ->
            state.update { it.copy(pendingInterviewInput = clean) }
            val snapshot = state.value
            val reply = engine.runInterviewTurn(expected, activeModel(), snapshot.brief, snapshot.interviewMessages, clean)
            checkOwner(expected)
            val user = ForgeInterviewMessage(UUID.randomUUID().toString(), ForgeInterviewRole.USER, clean)
            val next = ForgeInterviewMessage(UUID.randomUUID().toString(), ForgeInterviewRole.ASSISTANT, reply.reply,
                reply.questions, reply.readinessHint, reply.readyToForge)
            state.update { it.copy(interviewMessages = it.interviewMessages + user + next, pendingInterviewInput = null) }
        }
    }

    fun submitInterviewAnswers(answers: List<ForgeInterviewAnswer>, extraNote: String = "") =
        sendInterviewMessage(CardForgeInterviewLogic.formatUserAnswerMessage(answers, extraNote))

    fun generateFromBrief(brief: String = state.value.brief) {
        if (state.value.busyTask != null) return
        if (state.value.editor == null) startNew()
        updateBrief(brief)
        runTask(PersonaTask.GENERATE) { expected ->
            val draft = engine.generatePersona(expected, activeModel(), brief, state.value.interviewMessages)
            checkOwner(expected)
            state.update { it.copy(editor = it.editor?.copy(draft = draft)) }
        }
    }

    private fun activeModel() = requireNotNull(model(state.value.overrideModelId)) { "请先选择可用的文本模型" }

    fun generateAvatar(style: ForgeImageStyle? = state.value.imageStyle) {
        val prompt = state.value.editor?.draft?.avatarPrompt ?: return
        avatar { expected, keep -> engine.generateAvatar(expected, prompt, style, keep) }
    }

    fun importAvatar(uri: Uri) = avatar { expected, keep ->
        engine.importAvatarFromStream(expected, { requireNotNull(openStream(uri)) { "无法打开头像" } }, keep)
    }

    private fun avatar(action: suspend (String, (PersonaAvatarDraft) -> Unit) -> String) {
        if (state.value.editor == null) return
        runTask(PersonaTask.AVATAR) { expected ->
            var incoming: PersonaAvatarDraft? = null
            try {
                val hash = action(expected) { incoming = it }
                checkOwner(expected)
                staged?.close()
                staged = incoming
                incoming = null
                state.update { it.copy(editor = it.editor?.copy(avatarSha256 = hash, avatarPreview = staged?.previewFile)) }
            } finally {
                incoming?.close()
            }
        }
    }

    fun removeAvatar() {
        if (state.value.busyTask != null) return
        staged?.close()
        staged = null
        state.update { it.copy(editor = it.editor?.copy(avatarSha256 = "", avatarPreview = null)) }
    }

    fun cancelActiveTask() {
        activeJob?.cancel()
        activeJob = null
        state.update { it.copy(busyTask = null, pendingInterviewInput = null) }
    }

    private suspend fun checkOwner(expected: String) {
        currentCoroutineContext().ensureActive()
        if (workspace.value.ownerKey != expected) throw CancellationException("工作区已切换")
    }

    private fun runTask(task: PersonaTask, work: suspend (String) -> Unit) {
        val expected = workspace.value.ownerKey
        if (expected.isBlank() || state.value.busyTask != null) return
        if (owner != expected) owner = expected
        state.update { it.copy(busyTask = task, errorMessage = null) }
        activeJob = scope.launch {
            try {
                work(expected)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                checkOwner(expected)
                state.update { it.copy(errorMessage = error.message ?: "操作失败，请重试", pendingInterviewInput = null) }
            } finally {
                if (currentCoroutineContext()[Job]?.isActive == true) {
                    state.update { it.copy(busyTask = null, pendingInterviewInput = null) }
                }
            }
        }
    }

    private fun reset() {
        cancelActiveTask()
        refreshJob?.cancel()
        staged?.close()
        staged = null
        state.value = PlayerPersonaUiState(overrideModelId = state.value.overrideModelId)
    }

    internal fun clear() {
        ownerJob.cancel()
        reset()
    }
}
