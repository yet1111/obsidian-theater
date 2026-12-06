package com.ye.zhijiantheater.ui.screens.persona

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ye.zhijiantheater.data.local.VaultPlayerPersonaEntity
import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.ui.CardForgeLogic
import com.ye.zhijiantheater.ui.LocalImageRelayController
import com.ye.zhijiantheater.ui.PersonaEditorState
import com.ye.zhijiantheater.ui.PersonaTask
import com.ye.zhijiantheater.ui.PlayerPersonaController
import com.ye.zhijiantheater.ui.PlayerPersonaUiState
import com.ye.zhijiantheater.ui.designsystem.glass.GlassIconCircleButton
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillSize
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillTone
import com.ye.zhijiantheater.ui.designsystem.glass.GlassSheetScaffold
import com.ye.zhijiantheater.ui.designsystem.glass.SheetActionTone
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterConfirmDialog
import com.ye.zhijiantheater.ui.designsystem.glass.glassCardSurface
import com.ye.zhijiantheater.ui.screens.cardforge.ForgeModelPickerSheet
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

internal data class PlayerPersonaHostDeps(
    val scopeKey: String,
    val selectedModel: String,
    val relays: List<RelayProfile>,
    val controller: PlayerPersonaController,
    val imageRelay: LocalImageRelayController,
    val onOpenByokWizard: () -> Unit,
    val onToast: (String) -> Unit,
)

@Composable
internal fun PlayerPersonaSheet(deps: PlayerPersonaHostDeps) {
    val state by deps.controller.uiState.collectAsStateWithLifecycle()
    val activeModel = remember(state.overrideModelId, deps.selectedModel, deps.relays) {
        CardForgeLogic.resolveActiveModel(state.overrideModelId, deps.selectedModel, deps.relays)
    }
    var showModelPicker by rememberSaveable { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<VaultPlayerPersonaEntity?>(null) }
    var editorTab by rememberSaveable(state.editor?.creationId.toString()) {
        mutableStateOf(if (state.editor?.personaId == null) PersonaEditorTab.CO_CREATE else PersonaEditorTab.FORM)
    }
    var previousTask by remember { mutableStateOf<PersonaTask?>(null) }

    LaunchedEffect(state.busyTask, state.errorMessage, state.editor?.draft?.displayName) {
        if (previousTask == PersonaTask.GENERATE && state.busyTask == null && state.errorMessage == null &&
            state.editor?.draft?.displayName?.isNotBlank() == true
        ) {
            editorTab = PersonaEditorTab.FORM
            deps.onToast("已生成主控档案，可微调正文或绘制头像后保存")
        }
        previousTask = state.busyTask
    }

    LaunchedEffect(deps.scopeKey) {
        deps.imageRelay.refresh()
        deps.controller.refresh()
    }

    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) deps.controller.importAvatar(uri)
    }

    fun launchAvatarGallery() {
        val request = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        try {
            avatarPicker.launch(request)
        } catch (err: Exception) {
            deps.onToast("无法打开系统相册")
        }
    }

    val editor = state.editor
    val sheetTitle = when {
        editor == null -> if (state.activeBookId != null) "本书身份面具" else "我的主控人设库"
        editor.personaId == null -> "新建主控档案"
        else -> "编辑主控档案"
    }
    val sheetSubtitle = when {
        editor == null -> "独立维护多套「我」的档案与头像，跨书一键切换"
        editorTab == PersonaEditorTab.CO_CREATE -> "与 AI 问答共创或一键生成，也可随时切到正文手写"
        else -> "保存后支持跨书挂载、双人剧照联动与数据金库备份"
    }

    GlassSheetScaffold(
        title = sheetTitle,
        subtitle = sheetSubtitle,
        footer = {
            PersonaSheetFooter(
                state = state,
                editor = editor,
                onStartNew = deps.controller::startNew,
                onCloseEditor = deps.controller::closeEditor,
                onSave = { bind -> deps.controller.saveEditor(bindToActiveBook = bind) },
                onCancelTask = deps.controller::cancelActiveTask,
            )
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            state.errorMessage?.let { message ->
                PersonaErrorBanner(message = message, onDismiss = deps.controller::clearError)
            }
            if (editor == null) {
                PlayerPersonaLibraryBody(
                    state = state,
                    actions = PersonaLibraryActions(
                        onStartNew = deps.controller::startNew,
                        onStartPreset = { preset ->
                            deps.controller.startWithPreset(preset)
                            if (activeModel != null) deps.controller.sendInterviewMessage(preset.brief)
                        },
                        onEdit = deps.controller::startEdit,
                        onRequestDelete = { pendingDelete = it },
                        onSetDefault = deps.controller::setDefault,
                        onClearDefault = deps.controller::clearDefault,
                        onBindMode = { mode, personaId ->
                            state.activeBookId?.let { bookId -> deps.controller.bindBook(bookId, mode, personaId) }
                        },
                    ),
                )
            } else {
                PlayerPersonaEditorBody(
                    state = state,
                    editor = editor,
                    tab = editorTab,
                    activeModel = activeModel,
                    avatarDeps = PersonaAvatarStudioDeps(deps.scopeKey, deps.relays, deps.imageRelay),
                    avatarActions = PersonaAvatarActions(
                        onGenerateAvatar = { deps.controller.generateAvatar(state.imageStyle) },
                        onPickAvatar = ::launchAvatarGallery,
                        onRemoveAvatar = deps.controller::removeAvatar,
                        onSelectStyle = deps.controller::setImageStyle,
                        onUpdatePrompt = { next -> deps.controller.updateDraft { it.copy(avatarPrompt = next) } },
                    ),
                    onSelectTab = { editorTab = it },
                    actions = PersonaEditorActions(
                        onOpenModelPicker = { showModelPicker = true },
                        onOpenByokWizard = deps.onOpenByokWizard,
                        onUpdateBrief = deps.controller::updateBrief,
                        onSendInterview = deps.controller::sendInterviewMessage,
                        onSubmitAnswers = { answers -> deps.controller.submitInterviewAnswers(answers) },
                        onGeneratePersona = { deps.controller.generateFromBrief() },
                        onUpdateDraft = deps.controller::updateDraft,
                        onToggleDefault = deps.controller::updateEditorDefault,
                    ),
                )
            }
        }
    }

    ForgeModelPickerSheet(
        visible = showModelPicker,
        relays = deps.relays,
        activeModel = activeModel,
        hasOverride = state.overrideModelId != null,
        onDismiss = { showModelPicker = false },
        onSelectOverride = { id ->
            showModelPicker = false
            deps.controller.selectModelOverride(id)
        },
        onOpenByokWizard = {
            showModelPicker = false
            deps.onOpenByokWizard()
        },
    )

    pendingDelete?.let { target ->
        TheaterConfirmDialog(
            title = "删除主控「${target.displayName}」？",
            message = "已单独挂载该面具的书目将自动切回跟随全局默认或本书原设，不影响既有剧情记录。",
            confirmLabel = "确认删除",
            onConfirm = {
                pendingDelete = null
                deps.controller.deletePersona(target.personaId)
            },
            onDismiss = { pendingDelete = null },
            tone = SheetActionTone.Danger,
        )
    }
}

@Composable
private fun PersonaSheetFooter(
    state: PlayerPersonaUiState,
    editor: PersonaEditorState?,
    onStartNew: () -> Unit,
    onCloseEditor: () -> Unit,
    onSave: (Boolean) -> Unit,
    onCancelTask: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        state.busyTask?.let { task ->
            PersonaBusyStrip(task = task, onCancel = onCancelTask)
        }
        if (editor == null) {
            GlassPill(
                label = "新建主控档案",
                onClick = onStartNew,
                modifier = Modifier.fillMaxWidth(),
                enabled = !state.isBusy,
                tone = GlassPillTone.Accent,
                size = GlassPillSize.Prominent,
                leadingIcon = Icons.Rounded.Add,
            )
        } else {
            val canSave = !state.isBusy && editor.draft.displayName.isNotBlank()
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassPill(
                    label = "返回列表",
                    onClick = onCloseEditor,
                    modifier = Modifier.weight(0.85f),
                    enabled = !state.isBusy,
                    size = GlassPillSize.Prominent,
                    leadingIcon = Icons.Rounded.ChevronLeft,
                )
                if (state.activeBookId != null) {
                    GlassPill(
                        label = "仅保存",
                        onClick = { onSave(false) },
                        modifier = Modifier.weight(0.85f),
                        enabled = canSave,
                        size = GlassPillSize.Prominent,
                        leadingIcon = Icons.Rounded.Check,
                    )
                    GlassPill(
                        label = "保存并挂载",
                        onClick = { onSave(true) },
                        modifier = Modifier.weight(1.15f),
                        enabled = canSave,
                        tone = GlassPillTone.Accent,
                        size = GlassPillSize.Prominent,
                        leadingIcon = Icons.Rounded.CheckCircle,
                    )
                } else {
                    GlassPill(
                        label = "保存主控档案",
                        onClick = { onSave(false) },
                        modifier = Modifier.weight(1.35f),
                        enabled = canSave,
                        tone = GlassPillTone.Accent,
                        size = GlassPillSize.Prominent,
                        leadingIcon = Icons.Rounded.Check,
                    )
                }
            }
        }
    }
}

@Composable
private fun PersonaBusyStrip(task: PersonaTask, onCancel: () -> Unit) {
    val p = LocalTheaterPalette.current
    val label = when (task) {
        PersonaTask.SAVE -> "正在保存主控档案…"
        PersonaTask.DELETE -> "正在删除主控档案…"
        PersonaTask.DEFAULT -> "正在切换全局默认主控…"
        PersonaTask.BIND -> "正在切换本书身份面具…"
        PersonaTask.INTERVIEW -> "正在构思下一轮共创提问…"
        PersonaTask.GENERATE -> "正在生成主控人设与头像描述…"
        PersonaTask.AVATAR -> "正在绘制并清洗 1:1 主控头像…"
    }
    Row(
        modifier = Modifier.fillMaxWidth()
            .glassCardSurface(shape = RoundedCornerShape(14.dp), active = true, glintInset = 12.dp)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CircularProgressIndicator(color = p.accent, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
        Text(label, color = p.ink, fontSize = 12.5.sp, fontStyle = FontStyle.Normal, modifier = Modifier.weight(1f))
        if (task in setOf(PersonaTask.INTERVIEW, PersonaTask.GENERATE, PersonaTask.AVATAR)) {
            GlassPill("取消", onCancel, tone = GlassPillTone.Subtle, size = GlassPillSize.Compact)
        }
    }
}

@Composable
private fun PersonaErrorBanner(message: String, onDismiss: () -> Unit) {
    val p = LocalTheaterPalette.current
    Row(
        modifier = Modifier.fillMaxWidth()
            .glassCardSurface(shape = RoundedCornerShape(14.dp), glintInset = 12.dp)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = message,
            color = p.danger,
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
            fontStyle = FontStyle.Normal,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.size(2.dp))
        GlassIconCircleButton(Icons.Rounded.Close, "关闭错误提示", onDismiss, size = 26.dp)
    }
}
