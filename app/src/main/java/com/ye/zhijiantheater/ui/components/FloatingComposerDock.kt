package com.ye.zhijiantheater.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.TheaterComedy
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.ui.ComposerSyncSignal
import com.ye.zhijiantheater.ui.components.composer.*
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillSize
import com.ye.zhijiantheater.ui.designsystem.glass.pressScale
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FloatingTheaterComposerDock(
    state: ComposerDockState,
    composerTextFlow: StateFlow<String>,
    composerSyncFlow: StateFlow<ComposerSyncSignal>?,
    onAction: (ComposerAction) -> Unit,
    onCollapse: () -> Unit,
    onCancelEdit: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val duration = if (rememberProseMotionEnabled()) 220 else 0
    val isStreaming = state.isStreaming
    val showActionDock = state.showActionDock
    val activeDirectorNoteCount = state.activeDirectorNoteCount
    val onTextChange: (String) -> Unit = { onAction(ComposerAction.TextChanged(it)) }
    val onToggleDock: () -> Unit = { onAction(ComposerAction.ToggleDock) }
    val onAddCustomPhrase: (String) -> Unit = { onAction(ComposerAction.AddCustomPhrase(it)) }

    val fieldSource = remember { MutableInteractionSource() }
    val focused by fieldSource.collectIsFocusedAsState()
    val focusRequester = remember { FocusRequester() }
    val imeTargetVisible = WindowInsets.isImeVisible
    val editor = rememberComposerTextEditor(composerTextFlow, composerSyncFlow, onTextChange)

    val showFormatToolbar = state.showTypingToolbar && focused && imeTargetVisible && !showActionDock
    var showAddPhraseDialog by remember { mutableStateOf(false) }
    var refocusTick by remember { mutableIntStateOf(0) }
    ComposerImeAndFocusEffects(
        imeTargetVisible = imeTargetVisible,
        focused = focused,
        showActionDock = showActionDock,
        refocusTick = refocusTick + state.autoFocusTick,
        focusRequester = focusRequester,
    )

    val actions = remember(onAction, state.isLocalWorkspace, activeDirectorNoteCount, onOpenSettings) {
        directorActions(onAction, state.isLocalWorkspace, activeDirectorNoteCount, onOpenSettings)
    }
    val bannerKind = ComposerDockLogic.bannerKind(state.editing, activeDirectorNoteCount)

    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        AnimatedVisibility(
            visible = bannerKind != ComposerBannerKind.NONE,
            enter = fadeIn(tween(duration)) + expandVertically(tween(duration), expandFrom = Alignment.Bottom),
            exit = fadeOut(tween(duration)) + shrinkVertically(tween(duration), shrinkTowards = Alignment.Bottom),
        ) {
            ComposerContextBanner(
                kind = bannerKind,
                noteCount = activeDirectorNoteCount,
                onCancelEdit = onCancelEdit,
                onOpenDirectorNotes = { onAction(ComposerAction.OpenDirectorNotes) },
                onCollapse = onCollapse,
            )
        }
        AnimatedVisibility(
            visible = showActionDock,
            enter = fadeIn(tween(duration)) + expandVertically(tween(duration), expandFrom = Alignment.Bottom),
            exit = fadeOut(tween(duration)) + shrinkVertically(tween(duration), shrinkTowards = Alignment.Bottom),
        ) {
            DirectorGlassPanel(state = state, actions = actions, onAction = onAction)
        }

        ComposerFormatActions(showFormatToolbar, editor, state.customActionPhrases, onAction) {
            showAddPhraseDialog = true
        }

        ComposerCapsule(ComposerEditorState(
            valueProvider = { editor.value },
            isStreaming = isStreaming,
            suggestLoading = state.suggestLoading,
            showActionDock = showActionDock,
            hasBg = state.hasBg,
            focused = focused,
            fieldSource = fieldSource,
            focusRequester = focusRequester,
            onValueChange = editor::applyFieldValue,
            onSend = { onAction(ComposerAction.Send) },
            onCancel = { onAction(ComposerAction.Cancel) },
            onToggleDock = onToggleDock,
            onOpenSuggest = if (state.isLocalWorkspace) null else ({ onAction(ComposerAction.OpenSuggest) }),
            onTogglePeek = { onAction(ComposerAction.TogglePeek) },
        ))
    }

    if (showAddPhraseDialog) {
        AddActionPhraseDialog(
            existing = state.customActionPhrases,
            onDismiss = {
                showAddPhraseDialog = false
                refocusTick++
            },
            onConfirm = { phrase ->
                showAddPhraseDialog = false
                onAddCustomPhrase(phrase)
                refocusTick++
            },
        )
    }
}

@Composable
private fun ComposerContextBanner(
    kind: ComposerBannerKind,
    noteCount: Int,
    onCancelEdit: () -> Unit,
    onOpenDirectorNotes: () -> Unit,
    onCollapse: () -> Unit,
) {
    val palette = LocalTheaterPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val rowModifier = if (kind == ComposerBannerKind.DIRECTOR_NOTES) {
            Modifier.weight(1f).pressScale(onClick = onOpenDirectorNotes, pressedScale = 0.98f)
        } else {
            Modifier.weight(1f)
        }
        Row(modifier = rowModifier, verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = if (kind == ComposerBannerKind.EDITING) Icons.Rounded.Edit else Icons.Rounded.PushPin,
                contentDescription = null,
                tint = palette.dialogue,
                modifier = Modifier.size(13.dp),
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = if (kind == ComposerBannerKind.EDITING) "正在编辑上一条发言" else "临场便笺 · ${noteCount} 条生效中",
                color = palette.dialogue,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                fontStyle = FontStyle.Normal,
            )
        }
        if (kind == ComposerBannerKind.EDITING) {
            GlassPill("取消编辑", { onCancelEdit(); onCollapse() }, size = GlassPillSize.Compact)
        }
    }
}

@Composable
private fun ComposerImeAndFocusEffects(
    imeTargetVisible: Boolean,
    focused: Boolean,
    showActionDock: Boolean,
    refocusTick: Int,
    focusRequester: FocusRequester,
) {
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val textToolbar = LocalTextToolbar.current
    var wasImeVisible by remember { mutableStateOf(false) }

    LaunchedEffect(imeTargetVisible) {
        if (wasImeVisible && !imeTargetVisible) {
            textToolbar.hide()
            if (focused) focusManager.clearFocus()
        }
        wasImeVisible = imeTargetVisible
    }
    LaunchedEffect(focused, showActionDock) {
        if (!focused || showActionDock) textToolbar.hide()
    }
    LaunchedEffect(refocusTick) {
        if (refocusTick <= 0 || showActionDock) return@LaunchedEffect
        delay(60)
        runCatching { focusRequester.requestFocus() }
        keyboardController?.show()
    }
}

private fun directorActions(
    onAction: (ComposerAction) -> Unit,
    local: Boolean,
    activeDirectorNoteCount: Int,
    onOpenSettings: () -> Unit,
) = listOfNotNull(
    DockAction("导演提示", Icons.Rounded.Campaign) { onAction(ComposerAction.InsertDirectorNote) },
    DockAction("临场便笺", Icons.Rounded.PushPin, badgeCount = activeDirectorNoteCount) { onAction(ComposerAction.OpenDirectorNotes) },
    if (local) null else DockAction("演前试走", Icons.Rounded.TheaterComedy) { onAction(ComposerAction.OpenRehearse) },
    DockAction("画这一幕", Icons.Rounded.Palette) { onAction(ComposerAction.OpenSceneStudio) },
    if (local) null else DockAction("AI 直续", Icons.Rounded.Bolt) { onAction(ComposerAction.DirectContinue) },
    DockAction("存档", Icons.Rounded.Save) { onAction(ComposerAction.QuickSave) },
    DockAction("封卷开新", Icons.Rounded.AddCircleOutline) { onAction(ComposerAction.OpenNewSession) },
    DockAction("阅读设置", Icons.Rounded.Tune, onClick = onOpenSettings),
)

@Composable
private fun ComposerFormatActions(
    showFormatToolbar: Boolean,
    editor: ComposerTextEditor,
    customActionPhrases: List<String>,
    onAction: (ComposerAction) -> Unit,
    onAddPhrase: () -> Unit,
) {
    if (!showFormatToolbar) return
    var armedRemovePhrase by remember { mutableStateOf<String?>(null) }
    val haptics = LocalHapticFeedback.current
    TypingFormatToolbar(
        phrases = customActionPhrases,
        armedPhrase = armedRemovePhrase,
        onInsertQuotes = {
            armedRemovePhrase = null
            editor.insertPaired("“", "”")
        },
        onInsertParens = {
            armedRemovePhrase = null
            editor.insertPaired("（", "）")
        },
        onInsertPhrase = { phrase ->
            armedRemovePhrase = null
            editor.insertPhrase(phrase)
        },
        onArmPhrase = { phrase ->
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            armedRemovePhrase = phrase
        },
        onRemovePhrase = { phrase ->
            armedRemovePhrase = null
            onAction(ComposerAction.RemoveCustomPhrase(phrase))
        },
        onAddPhrase = {
            armedRemovePhrase = null
            onAddPhrase()
        },
    )
}
