package com.ye.zhijiantheater.ui.screens.cardforge

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ye.zhijiantheater.data.cardimport.CardImageRole
import com.ye.zhijiantheater.data.local.VaultPlayerPersonaEntity
import com.ye.zhijiantheater.data.model.ModelOption
import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.ui.CardForgeController
import com.ye.zhijiantheater.ui.CardForgeLogic
import com.ye.zhijiantheater.ui.CardForgeStep
import com.ye.zhijiantheater.ui.CardForgeUiState
import com.ye.zhijiantheater.ui.LocalImageRelayController
import com.ye.zhijiantheater.ui.PlayerPersonaController
import com.ye.zhijiantheater.ui.designsystem.glass.GlassIconCircleButton
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillSize
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillTone
import com.ye.zhijiantheater.ui.designsystem.glass.GlassSheetScaffold
import com.ye.zhijiantheater.ui.designsystem.glass.SheetActionTone
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterConfirmDialog

internal data class CardForgeHostDeps(
    val scopeKey: String,
    val selectedModel: String,
    val relays: List<RelayProfile>,
    val controller: CardForgeController,
    val playerPersonas: PlayerPersonaController,
    val imageRelay: LocalImageRelayController,
    val onOpenByokWizard: () -> Unit,
    val onToast: (String) -> Unit,
)

@Composable
internal fun CardForgeSheet(deps: CardForgeHostDeps) {
    val state by deps.controller.uiState.collectAsStateWithLifecycle()
    val personaState by deps.playerPersonas.uiState.collectAsStateWithLifecycle()
    val activeModel = remember(state.overrideModelId, deps.selectedModel, deps.relays) {
        CardForgeLogic.resolveActiveModel(state.overrideModelId, deps.selectedModel, deps.relays)
    }
    val unlocked = remember(state.outline, state.draft) { CardForgeLogic.unlockedSteps(state) }
    var showModelPicker by rememberSaveable { mutableStateOf(false) }
    var showResetConfirm by rememberSaveable { mutableStateOf(false) }
    var pendingImageRoleName by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingImageDraftId by rememberSaveable { mutableStateOf<String?>(null) }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val role = CardForgeLogic.resolvePickedImageTarget(
            roleName = pendingImageRoleName,
            expectedDraftId = pendingImageDraftId,
            currentDraftId = deps.controller.uiState.value.draft?.draftId,
        )
        pendingImageRoleName = null
        pendingImageDraftId = null
        if (uri != null && role != null) deps.controller.importImage(role, uri)
    }

    LaunchedEffect(deps.scopeKey) {
        deps.imageRelay.refresh()
        deps.playerPersonas.refresh()
    }

    fun launchGallery(role: CardImageRole) {
        val draftId = state.draft?.draftId ?: return
        pendingImageRoleName = role.name
        pendingImageDraftId = draftId
        val request = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        try {
            imagePicker.launch(request)
        } catch (err: Exception) {
            pendingImageRoleName = null
            pendingImageDraftId = null
            deps.onToast("无法打开系统相册")
        }
    }

    GlassSheetScaffold(
        title = "AI 人设卡工坊",
        subtitle = "问答共创打磨人设，随时一键生成可玩书卡",
        headerTrailing = {
            if (CardForgeLogic.shouldConfirmReset(state)) {
                GlassIconCircleButton(
                    icon = Icons.Rounded.Refresh,
                    contentDescription = "清空重来",
                    onClick = { showResetConfirm = true },
                    size = 40.dp,
                    enabled = !state.isBusy,
                )
            }
        },
        footer = {
            ForgeSheetFooter(
                state = state,
                activeModel = activeModel,
                controller = deps.controller,
            )
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ForgeStepIndicator(
                current = state.step,
                unlocked = unlocked,
                busy = state.isBusy,
                onSelect = deps.controller::goToStep,
            )
            ForgeModelStrip(
                activeModel = activeModel,
                isOverride = state.overrideModelId != null,
                busy = state.isBusy,
                onOpenPicker = { showModelPicker = true },
            )
            state.errorMessage?.let { message ->
                ForgeErrorBanner(message = message, onDismiss = deps.controller::clearError)
            }
            ForgeSheetStepBody(
                state = state,
                personas = personaState.personas,
                hasActiveModel = activeModel != null,
                deps = deps,
                onPickImage = ::launchGallery,
            )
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

    if (showResetConfirm) {
        TheaterConfirmDialog(
            title = "清空当前制卡草稿？",
            message = "当前的构思问答、大纲、设定正文与临时封面图将被清空，重新开始。",
            confirmLabel = "清空重来",
            onConfirm = {
                showResetConfirm = false
                deps.controller.resetSession()
            },
            onDismiss = { showResetConfirm = false },
            tone = SheetActionTone.Danger,
        )
    }
}

@Composable
private fun ForgeSheetStepBody(
    state: CardForgeUiState,
    personas: List<VaultPlayerPersonaEntity>,
    hasActiveModel: Boolean,
    deps: CardForgeHostDeps,
    onPickImage: (CardImageRole) -> Unit,
) {
    when (state.step) {
        CardForgeStep.BRIEF -> CardForgeBriefStep(
            state = state,
            personas = personas,
            hasActiveModel = hasActiveModel,
            actions = ForgeBriefActions(
                onSendMessage = deps.controller::sendInterviewMessage,
                onSubmitAnswers = { answers -> deps.controller.submitInterviewAnswers(answers) },
                onStartPreset = deps.controller::startWithPreset,
                onUpdateBrief = deps.controller::updateBrief,
                onToggleDetails = deps.controller::toggleDetailsExpanded,
                onOpenByokWizard = deps.onOpenByokWizard,
                onOpenPersonaLibrary = { deps.playerPersonas.openLibrary(null) },
            ),
        )
        CardForgeStep.OUTLINE -> {
            val outline = state.outline
            if (outline != null) {
                CardForgeOutlineStep(
                    outline = outline,
                    outlineRevision = state.outlineRevision,
                    busy = state.isBusy,
                    onUpdateOutline = deps.controller::updateOutline,
                    onReviseOutline = { note -> deps.controller.generateOutline(note) },
                )
            }
        }
        CardForgeStep.PREVIEW -> {
            val draft = state.draft
            if (draft != null) {
                CardForgePreviewStep(
                    state = state,
                    draft = draft,
                    imageDeps = ForgeImageStudioDeps(deps.scopeKey, deps.relays, deps.imageRelay),
                    actions = ForgePreviewActions(
                        art = ForgeArtActions(
                            onGenerateImage = { role -> deps.controller.generateImage(role) },
                            onPickImage = onPickImage,
                            onRemoveImage = deps.controller::removeImage,
                            onSelectStyle = deps.controller::setImageStyle,
                            onToggleSyncAvatar = deps.controller::setSyncAvatarFromCover,
                            onUpdateDraft = deps.controller::updateDraft,
                        ),
                        onSelectGreeting = deps.controller::selectGreeting,
                        onUpdateDraft = deps.controller::updateDraft,
                        onReviseCard = { note ->
                            deps.controller.generateCard(useOutline = state.outline != null, revisionNote = note)
                        },
                    ),
                )
            }
        }
    }
}

@Composable
private fun ForgeSheetFooter(
    state: CardForgeUiState,
    activeModel: ModelOption?,
    controller: CardForgeController,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        ForgeBusyStrip(task = state.busyTask, onCancel = controller::cancelActiveTask)
        when (state.step) {
            CardForgeStep.BRIEF -> {
                val ready = CardForgeLogic.canGenerateFromBrief(
                    state.brief, activeModel, state.isBusy, state.interviewMessages,
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassPill(
                        label = "先出大纲",
                        onClick = { controller.generateOutline() },
                        modifier = Modifier.weight(1f),
                        enabled = ready,
                        size = GlassPillSize.Prominent,
                        leadingIcon = Icons.Rounded.Description,
                    )
                    GlassPill(
                        label = if (state.interviewReady) "已就绪 · 一键成卡" else "一键成卡",
                        onClick = { controller.generateCard(useOutline = false) },
                        modifier = Modifier.weight(1.3f),
                        enabled = ready,
                        tone = GlassPillTone.Accent,
                        size = GlassPillSize.Prominent,
                        leadingIcon = Icons.Rounded.AutoAwesome,
                    )
                }
            }
            CardForgeStep.OUTLINE -> {
                val ready = !state.isBusy && activeModel != null && state.outline != null
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassPill(
                        label = "返回构思",
                        onClick = { controller.goToStep(CardForgeStep.BRIEF) },
                        modifier = Modifier.weight(0.95f),
                        enabled = !state.isBusy,
                        size = GlassPillSize.Prominent,
                        leadingIcon = Icons.Rounded.ChevronLeft,
                    )
                    GlassPill(
                        label = "铸造完整人设卡",
                        onClick = { controller.generateCard(useOutline = true) },
                        modifier = Modifier.weight(1.35f),
                        enabled = ready,
                        tone = GlassPillTone.Accent,
                        size = GlassPillSize.Prominent,
                        leadingIcon = Icons.Rounded.AutoAwesome,
                    )
                }
            }
            CardForgeStep.PREVIEW -> {
                val ready = CardForgeLogic.canCommit(state)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassPill(
                        label = "仅收入书架",
                        onClick = { controller.commit(openImmediately = false) },
                        modifier = Modifier.weight(1f),
                        enabled = ready,
                        size = GlassPillSize.Prominent,
                        leadingIcon = Icons.Rounded.Inventory2,
                    )
                    GlassPill(
                        label = "收入书架并开读",
                        onClick = { controller.commit(openImmediately = true) },
                        modifier = Modifier.weight(1.35f),
                        enabled = ready,
                        tone = GlassPillTone.Accent,
                        size = GlassPillSize.Prominent,
                        leadingIcon = Icons.Rounded.AutoStories,
                    )
                }
            }
        }
    }
}
