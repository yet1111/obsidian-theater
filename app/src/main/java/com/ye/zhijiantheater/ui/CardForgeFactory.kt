package com.ye.zhijiantheater.ui

import com.ye.zhijiantheater.ZhijianApp
import com.ye.zhijiantheater.data.workspace.Workspace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow

internal fun buildCardForgeController(
    app: ZhijianApp,
    scope: CoroutineScope,
    state: StateFlow<TheaterUiState>,
    openSheet: (SheetState) -> Unit,
    enterLocal: suspend () -> Unit,
    onBookCommitted: (String?) -> Unit,
    toast: (String) -> Unit,
    refreshImageRelay: () -> Unit,
): CardForgeController = CardForgeController(
    scope = scope,
    engine = app.vaultRepository.cardForgeEngine,
    currentState = { state.value },
    resolveOwnerKey = {
        val active = app.workspaceHolder.current.value as? Workspace.Local
        active?.ownerKey?.takeIf { it.isNotBlank() && it != "bootstrap" } ?: app.prefs.ensureLocalWorkspaceId()
    },
    ensureLocalForCommit = {
        enterLocal()
        val ws = app.workspaceHolder.current.value as? Workspace.Local
            ?: error("请切入本机书架后重试")
        ws.ownerKey
    },
    openSheet = openSheet,
    onBookCommitted = onBookCommitted,
    toast = toast,
    openInputStream = { uri -> app.contentResolver.openInputStream(uri) },
    refreshImageRelay = refreshImageRelay,
    bindPersona = { owner, book, id ->
        app.vaultRepository.playerPersonaStore.bind(owner, book, com.ye.zhijiantheater.data.persona.BookPersonaBindingMode.SPECIFIC, id)
    },
)
