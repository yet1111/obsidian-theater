package com.ye.zhijiantheater.ui.screens.dossier

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.vault.EpisodeMemoryCardItem
import com.ye.zhijiantheater.data.vault.EpisodeMemoryChapterView
import com.ye.zhijiantheater.ui.EpisodeMemoryController
import com.ye.zhijiantheater.ui.designsystem.glass.GlassIconCircleButton
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPillSize
import com.ye.zhijiantheater.ui.designsystem.glass.glassCardSurface
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.TheaterFonts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal data class EpisodeMemoryTabDeps(
    val projectId: String,
    val sessionId: String,
    val activeModel: String,
    val controller: EpisodeMemoryController,
)

@Composable
internal fun EpisodeMemoryTabContent(deps: EpisodeMemoryTabDeps) {
    val p = LocalTheaterPalette.current
    val scope = rememberCoroutineScope()
    var reloadNonce by remember(deps.projectId, deps.sessionId) { mutableIntStateOf(0) }
    var loading by remember(deps.projectId, deps.sessionId) { mutableStateOf(true) }
    var errorText by remember(deps.projectId, deps.sessionId) { mutableStateOf<String?>(null) }
    var chapter by remember(deps.projectId, deps.sessionId) { mutableStateOf<EpisodeMemoryChapterView?>(null) }
    var modelNotice by remember(deps.projectId, deps.sessionId, deps.activeModel) { mutableStateOf<String?>(null) }
    var busyCardId by remember(deps.projectId, deps.sessionId) { mutableStateOf<String?>(null) }
    var editingCard by remember(deps.projectId, deps.sessionId) { mutableStateOf<EpisodeMemoryCardItem?>(null) }
    var deletingCard by remember(deps.projectId, deps.sessionId) { mutableStateOf<EpisodeMemoryCardItem?>(null) }

    LaunchedEffect(deps.projectId, deps.sessionId, deps.activeModel, reloadNonce) {
        loading = chapter == null
        errorText = null
        try {
            chapter = deps.controller.loadChapter(deps.projectId, deps.sessionId)
            modelNotice = deps.controller.diagnoseModel(deps.projectId, deps.sessionId, deps.activeModel)
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Exception) {
            errorText = err.message?.takeIf { it.isNotBlank() } ?: "读取幕间记忆失败"
        } finally {
            loading = false
        }
    }

    val actions = remember(deps, scope) {
        EpisodeCardActions(
            onEdit = { editingCard = it },
            onDelete = { deletingCard = it },
            onRetry = { card ->
                if (busyCardId != null) return@EpisodeCardActions
                busyCardId = card.cardId
                scope.launch {
                    try {
                        deps.controller.retryCard(
                            deps.projectId, deps.sessionId, card.cardId, card.revision, deps.activeModel,
                        )
                    } finally {
                        busyCardId = null
                        reloadNonce++
                    }
                }
            },
            onAddKeywords = { card, raw, onSuccess ->
                if (busyCardId != null) return@EpisodeCardActions
                val existing = card.payload?.keywords.orEmpty()
                busyCardId = card.cardId
                scope.launch {
                    try {
                        val res = deps.controller.addKeywords(
                            deps.projectId, deps.sessionId, card.cardId, card.revision, existing, raw,
                        )
                        if (res.isSuccess) {
                            onSuccess()
                            reloadNonce++
                        }
                    } finally {
                        busyCardId = null
                    }
                }
            },
            onLoadEvidence = { card ->
                try {
                    deps.controller.loadEvidence(deps.projectId, deps.sessionId, card.cardId)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Exception) {
                    emptyMap()
                }
            },
        )
    }

    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()).padding(bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        EpisodeMemorySummaryBar(chapter = chapter, loading = loading, onRefresh = { reloadNonce++ })
        if (!modelNotice.isNullOrBlank()) EpisodeMemoryNoticeCard(modelNotice.orEmpty())
        when {
            loading && chapter == null -> EpisodeMemoryLoadingCard()
            errorText != null && chapter == null -> EpisodeMemoryErrorCard(errorText.orEmpty()) { reloadNonce++ }
            chapter?.cards.isNullOrEmpty() -> EpisodeMemoryEmptyCard(chapter?.deletedCount ?: 0)
            else -> {
                val view = requireNotNull(chapter)
                view.cards.forEach { card ->
                    EpisodeMemoryCard(card = card, busy = busyCardId == card.cardId, anyBusy = busyCardId != null, actions = actions)
                }
                if (view.deletedCount > 0) {
                    Text(
                        text = "已隐藏 ${view.deletedCount} 条手动删除的幕间记录（不会自动恢复）",
                        color = p.muted,
                        fontSize = 11.5.sp,
                        fontStyle = FontStyle.Normal,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                }
            }
        }
    }

    editingCard?.let { target ->
        EpisodeMemoryEditDialog(
            card = target,
            saving = busyCardId == target.cardId,
            onDismiss = { editingCard = null },
            onSave = { updated ->
                busyCardId = target.cardId
                scope.launch {
                    try {
                        val res = deps.controller.saveEdit(
                            deps.projectId, deps.sessionId, target.cardId, target.revision, updated,
                        )
                        if (res.isSuccess) {
                            editingCard = null
                            reloadNonce++
                        }
                    } finally {
                        busyCardId = null
                    }
                }
            },
        )
    }

    deletingCard?.let { target ->
        EpisodeMemoryDeleteDialog(
            card = target,
            deleting = busyCardId == target.cardId,
            onDismiss = { deletingCard = null },
            onConfirm = {
                busyCardId = target.cardId
                scope.launch {
                    try {
                        val res = deps.controller.deleteCard(
                            deps.projectId, deps.sessionId, target.cardId, target.revision,
                        )
                        if (res.isSuccess) {
                            deletingCard = null
                            reloadNonce++
                        }
                    } finally {
                        busyCardId = null
                    }
                }
            },
        )
    }
}

@Composable
private fun EpisodeMemorySummaryBar(
    chapter: EpisodeMemoryChapterView?,
    loading: Boolean,
    onRefresh: () -> Unit,
) {
    val p = LocalTheaterPalette.current
    val readyCount = chapter?.activeReadyCount ?: 0
    val subtitle = if (readyCount > 0) {
        "本卷已生效 $readyCount 张幕间记忆，随对话自动唤醒"
    } else {
        "每满 10 轮正文自动整理一张幕间记忆卡"
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .glassCardSurface(shape = RoundedCornerShape(16.dp), glintInset = 14.dp)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = p.accent, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "幕间记忆卡",
                color = p.ink,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                fontStyle = FontStyle.Normal,
            )
            Text(text = subtitle, color = p.muted, fontSize = 11.5.sp, fontStyle = FontStyle.Normal)
        }
        Spacer(Modifier.width(8.dp))
        GlassIconCircleButton(
            icon = Icons.Rounded.Refresh,
            contentDescription = "刷新幕间记忆",
            onClick = onRefresh,
            enabled = !loading,
            size = 32.dp,
        )
    }
}

@Composable
private fun EpisodeMemoryNoticeCard(message: String) {
    val p = LocalTheaterPalette.current
    Text(
        text = message,
        color = p.warn,
        fontSize = 12.sp,
        lineHeight = 17.5.sp,
        fontStyle = FontStyle.Normal,
        modifier = Modifier
            .fillMaxWidth()
            .glassCardSurface(shape = RoundedCornerShape(14.dp), glintInset = 12.dp, borderWidth = 0.7.dp)
            .background(p.warn.copy(alpha = 0.08f), RoundedCornerShape(14.dp))
            .padding(horizontal = 13.dp, vertical = 10.dp),
    )
}

@Composable
private fun EpisodeMemoryLoadingCard() {
    val p = LocalTheaterPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .glassCardSurface(shape = RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = p.accent)
        Text("正在整理本卷幕间记忆…", color = p.muted, fontSize = 13.sp, fontStyle = FontStyle.Normal)
    }
}

@Composable
private fun EpisodeMemoryErrorCard(message: String, onRetry: () -> Unit) {
    val p = LocalTheaterPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .glassCardSurface(shape = RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(message, color = p.danger, fontSize = 13.sp, fontStyle = FontStyle.Normal)
        GlassPill("重新加载", onRetry, size = GlassPillSize.Compact)
    }
}

@Composable
private fun EpisodeMemoryEmptyCard(deletedCount: Int) {
    val p = LocalTheaterPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .glassCardSurface(shape = RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = "还没有幕间记忆卡",
            color = p.ink,
            fontSize = 14.sp,
            fontFamily = TheaterFonts.serif,
            fontWeight = FontWeight.SemiBold,
            fontStyle = FontStyle.Normal,
        )
        Text(
            text = "每累计 10 轮正文对话（或较早对话即将移出上下文窗口时），系统会在后台低成本提炼一张幕间记忆卡，记住关键人名、地点、物件与未竟伏笔。",
            color = p.muted,
            fontSize = 12.5.sp,
            lineHeight = 18.5.sp,
            fontStyle = FontStyle.Normal,
        )
        if (deletedCount > 0) {
            Text(
                text = "本卷另有 $deletedCount 条已手动删除的记录。",
                color = p.muted,
                fontSize = 11.5.sp,
                fontStyle = FontStyle.Normal,
            )
        }
    }
}
