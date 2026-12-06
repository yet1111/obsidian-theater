package com.ye.zhijiantheater.ui

import androidx.room.withTransaction
import com.ye.zhijiantheater.ZhijianApp
import com.ye.zhijiantheater.data.vault.BranchOpResult
import com.ye.zhijiantheater.data.vault.LocalStoryBranchEngine
import com.ye.zhijiantheater.data.vault.OpeningGreetingChoices
import com.ye.zhijiantheater.data.vault.VaultTransactionRunner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class LocalStoryBranchController(
    private val engine: LocalStoryBranchEngine,
    private val scope: CoroutineScope,
    private val state: StateFlow<TheaterUiState>,
    private val isStreamBusy: () -> Boolean,
    private val refreshTheater: () -> Unit,
    private val openSession: (String, String) -> Unit,
    private val showToast: (String) -> Unit,
) {
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    fun editMessage(projectId: String, sessionId: String, msgId: String, newText: String, onDone: () -> Unit = {}) {
        if (!ensureIdle()) return
        launchOp("编辑失败，请重试") {
            when (val res = engine.editMessage(projectId, sessionId, msgId, newText)) {
                is BranchOpResult.Failure -> showToast(res.reason)
                is BranchOpResult.Success -> {
                    refreshTheater()
                    showToast("已更新该楼层正文")
                    onDone()
                }
            }
        }
    }

    fun deleteFromMessage(projectId: String, sessionId: String, msgId: String, onDone: () -> Unit = {}) {
        if (!ensureIdle()) return
        launchOp("删除失败，请重试") {
            when (val res = engine.deleteFromMessage(projectId, sessionId, msgId)) {
                is BranchOpResult.Failure -> showToast(res.reason)
                is BranchOpResult.Success -> {
                    refreshTheater()
                    showToast("已回溯移除 ${res.value} 条对话")
                    onDone()
                }
            }
        }
    }

    fun forkFromMessage(
        projectId: String,
        sessionId: String,
        msgId: String,
        titleOverride: String? = null,
        onDone: () -> Unit = {},
    ) {
        if (!ensureIdle()) return
        launchOp("创建平行分叉失败，请重试") {
            when (val res = engine.forkFromMessage(projectId, sessionId, msgId, titleOverride)) {
                is BranchOpResult.Failure -> showToast(res.reason)
                is BranchOpResult.Success -> {
                    openSession(projectId, res.value)
                    showToast("已创建并切入平行新卷")
                    onDone()
                }
            }
        }
    }

    suspend fun loadOpeningGreetings(projectId: String, sessionId: String): OpeningGreetingChoices? =
        try {
            engine.loadOpeningGreetings(projectId, sessionId)
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Exception) {
            null
        }

    fun switchOpeningGreeting(projectId: String, sessionId: String, newGreetingText: String, onDone: () -> Unit = {}) {
        if (!ensureIdle()) return
        launchOp("切换开场白失败，请重试") {
            when (val res = engine.switchOpeningGreeting(projectId, sessionId, newGreetingText)) {
                is BranchOpResult.Failure -> showToast(res.reason)
                is BranchOpResult.Success -> {
                    refreshTheater()
                    showToast("已切换开场白")
                    onDone()
                }
            }
        }
    }

    private fun ensureIdle(): Boolean {
        if (_busy.value || isStreamBusy() || state.value.session.isStreaming) {
            showToast("请等待当前回合生成结束")
            return false
        }
        return true
    }

    private fun launchOp(fallbackError: String, block: suspend () -> Unit) {
        scope.launch {
            _busy.value = true
            try {
                block()
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                showToast(err.message?.takeIf { it.isNotBlank() } ?: fallbackError)
            } finally {
                _busy.value = false
            }
        }
    }
}

internal fun buildLocalStoryBranchController(
    app: ZhijianApp,
    scope: CoroutineScope,
    state: StateFlow<TheaterUiState>,
    isStreamBusy: () -> Boolean,
    refreshTheater: () -> Unit,
    openSession: (String, String) -> Unit,
    showToast: (String) -> Unit,
): LocalStoryBranchController {
    val db = app.offlineDb
    val engine = LocalStoryBranchEngine(
        dao = db.vaultDao(),
        memory = app.episodeMemory,
        m2Dao = db.vaultM2Dao(),
        promptReplay = db.vaultPromptReplayDao(),
        txRunner = VaultTransactionRunner { block -> db.withTransaction { block() } },
        json = app.gatewayClient.json,
        currentOwner = { app.workspaceHolder.current.value.ownerKey },
    )
    return LocalStoryBranchController(
        engine = engine,
        scope = scope,
        state = state,
        isStreamBusy = isStreamBusy,
        refreshTheater = refreshTheater,
        openSession = openSession,
        showToast = showToast,
    )
}
