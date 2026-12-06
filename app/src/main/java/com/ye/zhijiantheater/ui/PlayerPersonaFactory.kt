package com.ye.zhijiantheater.ui

import com.ye.zhijiantheater.ZhijianApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow

internal fun buildPlayerPersonaController(
    app: ZhijianApp, scope: CoroutineScope, state: StateFlow<TheaterUiState>,
    openSheet: (SheetState) -> Unit, onActiveBookIdentityChanged: () -> Unit,
) = PlayerPersonaController(
    scope, app.vaultRepository.playerPersonaStore, app.vaultRepository.playerPersonaEngine, app.workspaceHolder.current,
    model = { override ->
        val current = state.value
        CardForgeLogic.resolveActiveModel(override, current.connection.config.selectedModel, current.relay.relays)?.id
    },
    openSheet = openSheet, openStream = app.contentResolver::openInputStream,
    onActiveBookIdentityChanged = onActiveBookIdentityChanged,
    bookFallbackIdentity = { bookId ->
        val th = state.value.session.theater?.takeIf { it.project.id == bookId }
        Triple(th?.playerName.orEmpty(), th?.playerAvatarUrl.orEmpty(), th?.playerAvatarFile.orEmpty())
    },
)
