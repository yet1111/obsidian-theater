package com.ye.zhijiantheater.ui.screens.dossier

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.local.CoreFactCategory
import com.ye.zhijiantheater.data.model.TheaterResponse
import com.ye.zhijiantheater.data.vault.CoreDossierProjection
import com.ye.zhijiantheater.data.vault.CoreDossierState
import com.ye.zhijiantheater.data.vault.CoreDossierView
import com.ye.zhijiantheater.data.vault.CoreFact
import com.ye.zhijiantheater.data.vault.CoreFactDraft
import com.ye.zhijiantheater.data.vault.CoreMemoryFormLogic
import com.ye.zhijiantheater.ui.CoreMemoryController
import com.ye.zhijiantheater.ui.DossierTab
import com.ye.zhijiantheater.ui.designsystem.glass.AccessibleGlassIconButton
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillSize
import com.ye.zhijiantheater.ui.designsystem.glass.GroupedInsetSection
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal data class CoreMemoryDossierDeps(
    val theater: TheaterResponse,
    val controller: CoreMemoryController,
    val seal: () -> Unit,
    val onSwitchPersona: (() -> Unit)?,
    val healthLine: String,
)

@Composable
internal fun CoreMemoryDossierHost(tab: DossierTab, deps: CoreMemoryDossierDeps) {
    val p = LocalTheaterPalette.current
    val scope = rememberCoroutineScope()
    val projectId = deps.theater.project.id
    val sessionId = deps.theater.activeSessionId
    val headHint = deps.theater.messages.lastOrNull()?.id.orEmpty()

    var reloadNonce by remember(projectId, sessionId) { mutableIntStateOf(0) }
    var loading by remember(projectId, sessionId) { mutableStateOf(true) }
    var errorText by remember(projectId, sessionId) { mutableStateOf<String?>(null) }
    var view by remember(projectId, sessionId) { mutableStateOf<CoreDossierView?>(null) }
    var saving by remember(projectId, sessionId) { mutableStateOf(false) }
    var editorTarget by remember(projectId, sessionId) { mutableStateOf<CoreEditorTarget?>(null) }
    var deleteTarget by remember(projectId, sessionId) { mutableStateOf<CoreEditorTarget?>(null) }

    LaunchedEffect(projectId, sessionId, headHint, reloadNonce) {
        val currentView = view
        val sameSession = currentView?.scope?.sessionId == sessionId
        loading = !sameSession
        errorText = null
        try {
            val loaded = deps.controller.loadDossier(projectId, sessionId)
            view = loaded
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Exception) {
            errorText = err.message?.takeIf { it.isNotBlank() } ?: "读取活体档案失败"
        } finally {
            loading = false
        }
    }

    val projection = remember(view) {
        when (val st = view?.state) {
            is CoreDossierState.Live -> CoreMemoryFormLogic.project(st.snapshot)
            else -> CoreDossierProjection()
        }
    }

    fun openEditor(category: CoreFactCategory, existing: CoreFact?, prefill: CoreFactDraft?) {
        if (saving) return
        val current = view ?: return
        if (!current.canEdit) return
        saving = true
        scope.launch {
            try {
                val res = deps.controller.captureEditContext(projectId, sessionId, category, existing?.event?.factKey)
                val ctx = res.getOrNull()
                if (ctx != null) {
                    val defaultActor = deps.theater.heroineName.ifBlank { deps.theater.project.name }
                    val draft = prefill ?: CoreMemoryFormLogic.draftFrom(category, existing?.value, defaultActor)
                    val locked = existing?.event?.factKey in projection.manualLocked
                    editorTarget = CoreEditorTarget(ctx, category, existing, draft, locked)
                } else {
                    reloadNonce++
                }
            } finally {
                saving = false
            }
        }
    }

    val handlers = remember(projectId, sessionId, view, projection, saving) {
        CoreTabActionHandlers(
            onAdd = { cat, prefill -> openEditor(cat, null, prefill) },
            onEdit = { fact -> openEditor(fact.event.category, fact, null) },
            onToggleResolve = { fact ->
                if (saving) return@CoreTabActionHandlers
                saving = true
                scope.launch {
                    try {
                        deps.controller.toggleResolve(projectId, sessionId, fact)
                    } finally {
                        saving = false
                        reloadNonce++
                    }
                }
            },
        )
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CoreDossierStatusStrip(view = view, loading = loading, onRefresh = { reloadNonce++ })
        when {
            loading && view == null -> CoreLoadingSection()
            errorText != null && view == null -> CoreErrorSection(errorText.orEmpty()) { reloadNonce++ }
            view != null -> {
                val loaded = requireNotNull(view)
                when (tab) {
                    DossierTab.NOW -> CoreNowTabSection(
                        theater = deps.theater,
                        view = loaded,
                        projection = projection,
                        healthLine = deps.healthLine,
                        seal = deps.seal,
                        actions = handlers,
                    )
                    DossierTab.CAST -> CoreCastTabSection(
                        theater = deps.theater,
                        view = loaded,
                        projection = projection,
                        onSwitchPersona = deps.onSwitchPersona,
                        actions = handlers,
                    )
                    DossierTab.CLUES -> CoreCluesTabSection(
                        theater = deps.theater,
                        view = loaded,
                        projection = projection,
                        actions = handlers,
                    )
                    DossierTab.LORE, DossierTab.MEMORY -> Unit
                }
            }
        }
    }

    editorTarget?.let { target ->
        CoreMemoryEditorDialog(
            target = target,
            busy = saving,
            callbacks = CoreEditorCallbacks(
                onDismiss = { editorTarget = null },
                onSave = { payload ->
                    if (saving) return@CoreEditorCallbacks
                    saving = true
                    scope.launch {
                        try {
                            val res = deps.controller.commitUpsert(target.ctx, target.category, payload)
                            if (res.isSuccess) editorTarget = null
                        } finally {
                            saving = false
                            reloadNonce++
                        }
                    }
                },
                onReleaseAuto = {
                    if (saving) return@CoreEditorCallbacks
                    saving = true
                    scope.launch {
                        try {
                            val res = deps.controller.releaseAuto(target.ctx, target.category)
                            if (res.isSuccess) editorTarget = null
                        } finally {
                            saving = false
                            reloadNonce++
                        }
                    }
                },
                onRequestDelete = {
                    editorTarget = null
                    deleteTarget = target
                },
            ),
        )
    }

    deleteTarget?.let { target ->
        CoreMemoryDeleteDialog(
            target = target,
            deleting = saving,
            onDismiss = { deleteTarget = null },
            onConfirm = {
                if (saving) return@CoreMemoryDeleteDialog
                saving = true
                scope.launch {
                    try {
                        val res = deps.controller.removeFact(target.ctx, target.category)
                        if (res.isSuccess) deleteTarget = null
                    } finally {
                        saving = false
                        reloadNonce++
                    }
                }
            },
        )
    }
}

@Composable
private fun CoreDossierStatusStrip(view: CoreDossierView?, loading: Boolean, onRefresh: () -> Unit) {
    val p = LocalTheaterPalette.current
    val caption = when {
        view == null -> null
        view.state is CoreDossierState.InvalidBranch -> "当前分支结构异常，仅支持只读查看"
        view.archived -> "当前卷已封卷，档案为只读状态"
        view.emptySession -> "发送首轮对话后即可开启并编辑档案"
        else -> null
    }
    if (caption == null && !loading) return
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (caption != null) {
            Text(
                text = caption,
                color = p.muted,
                fontSize = 12.sp,
                fontStyle = FontStyle.Normal,
                modifier = Modifier.weight(1f),
            )
        } else {
            Text(
                text = "正在同步…",
                color = p.muted,
                fontSize = 12.sp,
                fontStyle = FontStyle.Normal,
                modifier = Modifier.weight(1f),
            )
        }
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(15.dp).padding(1.dp),
                strokeWidth = 1.6.dp,
                color = p.accent,
            )
        } else if (caption != null) {
            AccessibleGlassIconButton(
                icon = Icons.Rounded.Refresh,
                contentDescription = "刷新档案",
                onClick = onRefresh,
                tint = p.muted,
                iconSize = 17.dp,
                touchSize = 40.dp,
            )
        }
    }
}

@Composable
private fun CoreLoadingSection() {
    val p = LocalTheaterPalette.current
    GroupedInsetSection {
        Row(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = p.accent)
            Text("正在读取活体档案…", color = p.muted, fontSize = 13.sp, fontStyle = FontStyle.Normal)
        }
    }
}

@Composable
private fun CoreErrorSection(message: String, onRetry: () -> Unit) {
    val p = LocalTheaterPalette.current
    GroupedInsetSection {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(message, color = p.warn, fontSize = 13.sp, fontStyle = FontStyle.Normal, modifier = Modifier.weight(1f))
            GlassPill("重试", onRetry, size = GlassPillSize.Compact)
        }
    }
}
