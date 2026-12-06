package com.ye.zhijiantheater.ui.components.overlays

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ye.zhijiantheater.data.model.VaultArchiveForkSummary
import com.ye.zhijiantheater.ui.ConnectionState
import com.ye.zhijiantheater.ui.TheaterController
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassSectionHeader
import com.ye.zhijiantheater.ui.designsystem.glass.SheetActionTone
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterConfirmDialog
import com.ye.zhijiantheater.ui.designsystem.glass.glassCardSurface

data class VaultSyncActions(val sync: () -> Unit, val export: (String) -> Unit, val adopt: (String) -> Unit)

internal fun TheaterController.vaultSyncActions() = VaultSyncActions(::syncLocalVault, ::exportDivergedArchive, ::adoptMacArchiveHead)

internal fun hasVaultSyncNotice(connection: ConnectionState, projectId: String? = null): Boolean {
    if (connection.isLocalWorkspace || connection.isOfflineCache || connection.standaloneMode) return false
    val summary = connection.vaultSummary
    val pending = summary.pendingBooks.find { it.legacyProjectId == projectId }
    val chapters = if (projectId == null) summary.pendingPushSessionCount else pending?.sessions ?: 0
    val saves = if (projectId == null) summary.pendingPushSaveCount else pending?.saves ?: 0
    return chapters > 0 || saves > 0 || summary.divergedBooks.any { projectId == null || it.legacyProjectId == projectId }
}

@Composable
internal fun VaultSyncNoticeCard(connection: ConnectionState, actions: VaultSyncActions, projectId: String? = null) {
    if (connection.isOfflineCache || connection.standaloneMode) return
    val summary = connection.vaultSummary
    val pending = summary.pendingBooks.find { it.legacyProjectId == projectId }
    val chapters = if (projectId == null) summary.pendingPushSessionCount else pending?.sessions ?: 0
    val saves = if (projectId == null) summary.pendingPushSaveCount else pending?.saves ?: 0
    val forks = summary.divergedBooks.filter { projectId == null || it.legacyProjectId == projectId }
    if (chapters == 0 && saves == 0 && forks.isEmpty()) return
    Column(Modifier.fillMaxWidth().glassCardSurface().padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        GlassSectionHeader("本地金库", subtitle = "待回传 $chapters 章 · $saves 次存档")
        GlassPill(if (chapters > 0 || saves > 0) "一键回传并同步到 Mac" else "同步 Mac 最新存档",
            actions.sync, enabled = !summary.syncing)
        forks.forEach { fork -> VaultForkActions(fork, actions, summary.syncing) }
    }
}

@Composable
internal fun VaultForkActions(fork: VaultArchiveForkSummary, actions: VaultSyncActions, busy: Boolean) {
    var confirming by rememberSaveable(fork.bookId, fork.phoneHeadRev, fork.macHeadRev) { mutableStateOf(false) }
    val preservation = if (fork.macFilesAvailable) "双方快照均已完整保留" else "已保留手机分支，Mac 快照待下载"
    GlassSectionHeader(
        "存档分叉 · ${fork.title}",
        subtitle = "手机 v${fork.phoneVersion ?: "?"} · Mac v${fork.macVersion ?: "?"} · $preservation",
    )
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        GlassPill("导出手机分支", { actions.export(fork.bookId) }, enabled = !busy)
        GlassPill("保留分支切回 Mac 头", { confirming = true }, enabled = !busy && fork.macFilesAvailable)
    }
    if (confirming) {
        TheaterConfirmDialog(
            title = "切回《${fork.title}》的 Mac 存档？",
            message = "手机 v${fork.phoneVersion ?: "?"} 将保留为历史快照，后续续写从 Mac v${fork.macVersion ?: "?"} 开始。",
            confirmLabel = "确认切回",
            onConfirm = {
                confirming = false
                actions.adopt(fork.bookId)
            },
            onDismiss = { confirming = false },
            tone = SheetActionTone.Accent,
        )
    }
}
