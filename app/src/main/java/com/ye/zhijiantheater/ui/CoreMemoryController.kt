package com.ye.zhijiantheater.ui

import com.ye.zhijiantheater.ZhijianApp
import com.ye.zhijiantheater.data.local.CoreEventOp
import com.ye.zhijiantheater.data.local.CoreFactCategory
import com.ye.zhijiantheater.data.vault.CoreDossierView
import com.ye.zhijiantheater.data.vault.CoreEditContext
import com.ye.zhijiantheater.data.vault.CoreEventPayload
import com.ye.zhijiantheater.data.vault.CoreFact
import com.ye.zhijiantheater.data.vault.CoreKeys
import com.ye.zhijiantheater.data.vault.SessionScopeKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

internal class CoreMemoryController(
    private val app: ZhijianApp,
    private val state: StateFlow<TheaterUiState>,
    private val isStreamBusy: () -> Boolean,
    private val showToast: (String) -> Unit,
) {
    private val coreStore get() = requireNotNull(app.episodeMemory?.core) { "当前版本未启用活体档案模块" }
    private val owner get() = app.workspaceHolder.ownerKey()

    private fun checkIdle(): Result<Unit> =
        if (isStreamBusy() || state.value.session.isStreaming) {
            Result.failure(IllegalStateException("请等待当前回合生成结束"))
        } else {
            Result.success(Unit)
        }

    private suspend inline fun <T> runIo(crossinline block: suspend () -> T): Result<T> =
        withContext(Dispatchers.IO) {
            try {
                Result.success(block())
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                Result.failure(err)
            }
        }

    suspend fun loadDossier(projectId: String, sessionId: String): CoreDossierView =
        withContext(Dispatchers.IO) {
            coreStore.dossierView(owner, projectId, sessionId)
        }

    suspend fun captureEditContext(
        projectId: String,
        sessionId: String,
        category: CoreFactCategory,
        existingFactKey: String?,
    ): Result<CoreEditContext> = runIo {
        val key = owner
        val bookId = requireNotNull(coreStore.resolveBookId(key, projectId)) { "找不到当前本机书目" }
        val factKey = existingFactKey?.takeIf { it.isNotBlank() } ?: CoreKeys.allocate(category)
        coreStore.editContext(SessionScopeKey(key, bookId, sessionId), factKey)
    }

    suspend fun commitUpsert(
        ctx: CoreEditContext,
        category: CoreFactCategory,
        payload: CoreEventPayload,
    ): Result<Unit> {
        checkIdle().onFailure {
            showToast(it.message ?: "请等待当前回合生成结束")
            return Result.failure(it)
        }
        return runIo {
            coreStore.edit(ctx, category, CoreEventOp.UPSERT, payload)
        }.onSuccess {
            showToast("已保存活体档案，下轮对话自动生效")
        }.onFailure { err ->
            showToast(friendlyFailure(err, "分支已变化或保存失败，请刷新后重试"))
        }
    }

    suspend fun toggleResolve(
        projectId: String,
        sessionId: String,
        fact: CoreFact,
    ): Result<Unit> {
        checkIdle().onFailure {
            showToast(it.message ?: "请等待当前回合生成结束")
            return Result.failure(it)
        }
        val category = fact.event.category
        return runIo {
            val key = owner
            val bookId = requireNotNull(coreStore.resolveBookId(key, projectId)) { "找不到当前本机书目" }
            val ctx = coreStore.editContext(SessionScopeKey(key, bookId, sessionId), fact.event.factKey)
            if (fact.resolved) {
                val base = requireNotNull(fact.value) { "该条记录内容为空" }
                coreStore.edit(ctx, category, CoreEventOp.UPSERT, base.copy(floor = null, quote = null))
            } else {
                coreStore.edit(ctx, category, CoreEventOp.RESOLVE, null)
            }
        }.onSuccess {
            showToast(if (fact.resolved) "已重新标记为进行中" else "已标记为已兑现")
        }.onFailure { err ->
            showToast(friendlyFailure(err, "更新状态失败，请刷新后重试"))
        }
    }

    suspend fun removeFact(ctx: CoreEditContext, category: CoreFactCategory): Result<Unit> {
        checkIdle().onFailure {
            showToast(it.message ?: "请等待当前回合生成结束")
            return Result.failure(it)
        }
        return runIo {
            coreStore.edit(ctx, category, CoreEventOp.REMOVE, null)
        }.onSuccess {
            showToast("已删除并从后续对话撤回")
        }.onFailure { err ->
            showToast(friendlyFailure(err, "删除失败，请刷新后重试"))
        }
    }

    suspend fun releaseAuto(ctx: CoreEditContext, category: CoreFactCategory): Result<Unit> {
        checkIdle().onFailure {
            showToast(it.message ?: "请等待当前回合生成结束")
            return Result.failure(it)
        }
        return runIo {
            coreStore.edit(ctx, category, CoreEventOp.RELEASE_AUTO, null)
        }.onSuccess {
            showToast("已交回自动管理，下轮整理将恢复更新")
        }.onFailure { err ->
            showToast(friendlyFailure(err, "操作失败，请刷新后重试"))
        }
    }

    private fun friendlyFailure(err: Throwable, fallback: String): String {
        val raw = err.message?.trim().orEmpty()
        return when {
            raw.isEmpty() -> fallback
            raw.startsWith("Failed requirement") || raw.startsWith("Required value") -> fallback
            else -> raw
        }
    }
}
