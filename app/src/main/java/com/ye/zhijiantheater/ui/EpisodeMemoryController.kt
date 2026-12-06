package com.ye.zhijiantheater.ui

import com.ye.zhijiantheater.ZhijianApp
import com.ye.zhijiantheater.data.local.EpisodeStatus
import com.ye.zhijiantheater.data.vault.EpisodeCardFormLogic
import com.ye.zhijiantheater.data.vault.EpisodeMemoryChapterView
import com.ye.zhijiantheater.data.vault.EpisodePayload
import com.ye.zhijiantheater.data.vault.EpisodeRef
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

internal class EpisodeMemoryController(
    private val app: ZhijianApp,
    private val state: StateFlow<TheaterUiState>,
    private val isStreamBusy: () -> Boolean,
    private val showToast: (String) -> Unit,
) {
    internal val core: CoreMemoryController? =
        if (app.episodeMemory?.core != null) {
            CoreMemoryController(app, state, isStreamBusy, showToast)
        } else {
            null
        }
    private val engine get() = requireNotNull(app.episodeMemory) { "当前版本未启用幕间记忆模块" }
    private val owner get() = app.workspaceHolder.ownerKey()

    private suspend fun resolveBookId(ownerKey: String, projectId: String): String =
        requireNotNull(engine.cards.resolveBookId(ownerKey, projectId)) { "找不到当前本机书目" }

    private fun checkIdle(): Result<Unit> =
        if (isStreamBusy() || state.value.session.isStreaming) {
            Result.failure(IllegalStateException("请等待当前回合生成结束"))
        } else {
            Result.success(Unit)
        }

    private suspend inline fun runIoOp(crossinline block: suspend () -> Unit): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                block()
                Result.success(Unit)
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                Result.failure(err)
            }
        }

    suspend fun loadChapter(projectId: String, sessionId: String): EpisodeMemoryChapterView =
        withContext(Dispatchers.IO) {
            engine.cards.chapterView(owner, projectId, sessionId)
        }

    suspend fun loadEvidence(projectId: String, sessionId: String, cardId: String): Map<String, List<String>> =
        withContext(Dispatchers.IO) {
            val key = owner
            val bookId = resolveBookId(key, projectId)
            engine.cards.evidence(key, bookId, sessionId, cardId)
        }

    suspend fun diagnoseModel(projectId: String, sessionId: String, preferredModel: String): String? =
        withContext(Dispatchers.IO) {
            val key = owner
            val bookId = engine.cards.resolveBookId(key, projectId) ?: return@withContext null
            val chapterModel = app.offlineDb.vaultDao().findSession(bookId, sessionId)?.model.orEmpty()
            val fallbackModel = preferredModel.trim().ifBlank { chapterModel.trim() }
            val (effectiveModel, _) = engine.resolveEffectiveModel(key, fallbackModel)
            if (effectiveModel.isBlank()) return@withContext null
            engine.diagnoseModelSupport(key, effectiveModel)
        }

    suspend fun saveEdit(
        projectId: String,
        sessionId: String,
        cardId: String,
        revision: Long,
        payload: EpisodePayload,
    ): Result<Unit> {
        checkIdle().onFailure {
            showToast(it.message ?: "请等待当前回合生成结束")
            return Result.failure(it)
        }
        return runIoOp {
            val key = owner
            val bookId = resolveBookId(key, projectId)
            engine.cards.modify(key, bookId, sessionId, cardId, revision, payload)
        }.onSuccess {
            showToast("已保存修改，下轮对话自动生效")
        }.onFailure { err ->
            showToast(friendlyFailure(err, "保存失败，请刷新后重试"))
        }
    }

    suspend fun addKeywords(
        projectId: String,
        sessionId: String,
        cardId: String,
        revision: Long,
        existingKeywords: List<String>,
        rawInput: String,
    ): Result<Unit> {
        checkIdle().onFailure {
            showToast(it.message ?: "请等待当前回合生成结束")
            return Result.failure(it)
        }
        val merged = EpisodeCardFormLogic.mergeAddedKeywords(existingKeywords, rawInput).getOrElse { err ->
            showToast(err.message ?: "关键词格式不正确")
            return Result.failure(err)
        }
        return runIoOp {
            val key = owner
            val bookId = resolveBookId(key, projectId)
            val card = engine.cards.list(key, bookId, sessionId).single { it.cardId == cardId }
            val updated = engine.cards.payload(card).copy(keywords = merged)
            engine.cards.updateKeywordsOnly(key, bookId, sessionId, cardId, revision, updated)
        }.onSuccess {
            showToast("已补充召回关键词")
        }.onFailure { err ->
            showToast(friendlyFailure(err, "补词失败，请刷新后重试"))
        }
    }

    suspend fun deleteCard(projectId: String, sessionId: String, cardId: String, revision: Long): Result<Unit> {
        checkIdle().onFailure {
            showToast(it.message ?: "请等待当前回合生成结束")
            return Result.failure(it)
        }
        return runIoOp {
            val key = owner
            val bookId = resolveBookId(key, projectId)
            engine.cards.modify(key, bookId, sessionId, cardId, revision, null)
        }.onSuccess {
            showToast("已删除并从后续对话撤回")
        }.onFailure { err ->
            showToast(friendlyFailure(err, "删除失败，请刷新后重试"))
        }
    }

    suspend fun retryCard(
        projectId: String,
        sessionId: String,
        cardId: String,
        revision: Long,
        preferredModel: String,
    ): Result<Unit> {
        return runIoOp {
            val key = owner
            val bookId = resolveBookId(key, projectId)
            val card = engine.cards.list(key, bookId, sessionId).singleOrNull { it.cardId == cardId }
                ?: throw IllegalStateException("找不到该条幕间记忆")
            require(card.revision == revision && card.status in setOf(EpisodeStatus.FAILED, EpisodeStatus.DISPATCHED)) {
                "该记忆状态已更新，请刷新列表"
            }
            val chapter = requireNotNull(app.offlineDb.vaultDao().findSession(bookId, sessionId)) { "找不到当前章节" }
            val fallbackModel = preferredModel.trim().ifBlank { chapter.model.trim() }
            val (targetModel, _) = engine.resolveEffectiveModel(key, fallbackModel)
            val unsupported = engine.diagnoseModelSupport(key, targetModel)
            if (unsupported != null) throw IllegalStateException(unsupported)
            val job = engine.schedule(key, bookId, sessionId, targetModel, EpisodeRef(cardId, revision))
                ?: throw IllegalStateException("当前工作区不可执行整理任务")
            job.join()
            val after = engine.cards.list(key, bookId, sessionId).singleOrNull { it.cardId == cardId }
            if (after?.status != EpisodeStatus.READY) {
                throw IllegalStateException("本次整理未能生成有效记忆卡，请稍后重试")
            }
        }.onSuccess {
            showToast("已重新整理完成")
        }.onFailure { err ->
            showToast(friendlyFailure(err, "重试整理失败，请稍后重试"))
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

internal fun buildEpisodeMemoryController(
    app: ZhijianApp,
    state: StateFlow<TheaterUiState>,
    isStreamBusy: () -> Boolean,
    showToast: (String) -> Unit,
): EpisodeMemoryController? =
    if (app.episodeMemory != null) {
        EpisodeMemoryController(app, state, isStreamBusy, showToast)
    } else {
        null
    }
