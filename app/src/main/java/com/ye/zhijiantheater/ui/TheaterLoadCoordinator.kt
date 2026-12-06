package com.ye.zhijiantheater.ui

import android.os.SystemClock
import com.ye.zhijiantheater.data.RepoResult
import com.ye.zhijiantheater.data.RepoSource
import com.ye.zhijiantheater.data.model.TheaterResponse
import kotlinx.coroutines.sync.withLock
import com.ye.zhijiantheater.data.TheaterRepository
import com.ye.zhijiantheater.data.network.GatewayAuthException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicLong

internal class TheaterLoadCoordinator(
    private val host: TheaterCoordinatorHost,
    private val repo: TheaterRepository,
    private val receipts: ReceiptSyncCoordinator,
    private val loadSeq: AtomicLong,
    private val pendingReturnExitMs: MutableMap<String, Long>,
    private val onGatewayConnected: () -> Unit = {},
) {
    suspend fun load(
        projectId: String,
        sessionId: String?,
        source: String?,
        silent: Boolean,
        overrideLimit: Int?,
    ): Boolean {
        if (host.activeProjectId != projectId || host.state.value.route != AppRoute.THEATER) return false
        val nav = host.navigationId
        val seq = loadSeq.incrementAndGet()
        val requestedLimit = overrideLimit ?: host.state.value.session.loadedMessageLimit
        val wasStreaming = host.state.value.session.isStreaming
        host.state.update { if (silent) it.copy(isRefreshing = true) else it.copy(isLoading = true) }
        try {
            val local = host.state.value.connection.isLocalWorkspace
            val standalone = host.state.value.connection.standaloneMode
            val relays = if (local) repo.vault?.listLocalRelays().orEmpty() else if (standalone) repo.vault?.listUsableRelays().orEmpty() else emptyList()
            val result = if (standalone) {
                val response = repo.vault?.readStandaloneTheater(projectId, sessionId, source, requestedLimit)
                    ?: error(if (local) "本机找不到这一章" else "本地金库中找不到该章节，请先连接 Mac 同步")
                RepoResult(response, RepoSource.Vault)
            } else loadConnected(projectId, sessionId, source, requestedLimit)
            if (!isCurrent(seq, nav, projectId) || standalone != host.state.value.connection.standaloneMode) return false
            val response = result.data
            val prologue = if (local) repo.vault?.prologueStatus(projectId, response.activeSessionId,
                standaloneModel("", relays) != null) else null
            if (!isCurrent(seq, nav, projectId)) return false
            val currentTheater = host.state.value.session.theater
            if (!standalone && TheaterLoadLogic.keepVisibleTheater(silent, result.fromCache, overrideLimit,
                    currentTheater, projectId, response.activeSessionId, result.source)
            ) {
                host.state.update { it.copy(connection = it.connection.copy(isOfflineCache = true)) }
                return false
            }
            if (silent && !wasStreaming && host.state.value.session.isStreaming &&
                host.state.value.session.streamingProjectId == projectId) return false
            check(response.ok) { response.error ?: "载入剧场失败" }
            val changed = TheaterLoadLogic.sessionChanged(host.desiredSessionId, response.activeSessionId)
            host.desiredSessionId = response.activeSessionId.ifBlank { host.desiredSessionId }
            host.desiredSource = response.activeSource.ifBlank { host.desiredSource }
            val key = "$projectId:${response.activeSessionId}"
            val anchor = if (host.state.value.reader.readingAnchorSessionKey != key) {
                repo.getReadingAnchor(projectId, response.activeSessionId)
            } else {
                host.state.value.reader.savedReadingAnchor
            }
            if (!isCurrent(seq, nav, projectId)) return false
            if (!result.fromCache) {
                host.lastSyncAt = SystemClock.elapsedRealtime()
                onGatewayConnected()
            }
            val settledIds = if (!result.fromCache || standalone && response.activeSource == "local") {
                SendReceiptStateMachine.settledRequestIds(
                    host.state.value.session.pendingReceipts.values, projectId, response.activeSessionId, response.messages,
                )
            } else {
                emptySet()
            }
            host.state.update {
                it.copy(
                    errorMessage = result.offlineError,
                    session = it.session.copy(
                        prologueStatus = prologue,
                        theater = response.copy(health = response.health?.let { health ->
                            health.copy(
                                cacheHitRatePct = SessionHealthLogic.cacheRate(health),
                                advice = health.advice?.copy(level = SessionHealthLogic.level(health)),
                            )
                        }),
                        loadedMessageLimit = if (overrideLimit != null && result.source != RepoSource.ResponseCache) {
                            overrideLimit
                        } else {
                            it.session.loadedMessageLimit
                        },
                    ),
                    reader = it.reader.copy(savedReadingAnchor = anchor, readingAnchorSessionKey = key),
                    relay = if (standalone) it.relay.copy(relays = relays) else it.relay,
                    connection = it.connection.copy(isOfflineCache = !local && result.fromCache),
                )
            }
            if (changed) host.showToast("原章节已变更，已切换至最新章节")
            pendingReturnExitMs.remove(projectId)?.let { lastExit ->
                val recap = M2ExperienceLogic.buildReturnRecap(response, lastExit)
                host.state.update { it.copy(session = it.session.copy(returnRecap = recap)) }
            }
            receipts.settleReceipts(settledIds)
            host.recomputeSearch()
            if (!result.fromCache && response.activeSource != "local") syncSelectedModel(projectId, response.activeModel, seq, nav)
            if (!isCurrent(seq, nav, projectId)) return false
            if (standalone) {
                host.prefsMutex.withLock {
                    if (!isCurrent(seq, nav, projectId) || !host.state.value.connection.standaloneMode) return false
                    val selected = host.state.value.connection.config.selectedModel
                    val picked = standaloneModel(selected, relays) ?: if (local) "" else error("本机密钥库暂无可用中转模型")
                    if (picked != selected) {
                        repo.prefs.setSelectedModel(picked)
                        repo.saveNovelModel(projectId, picked)
                        if (isCurrent(seq, nav, projectId)) host.state.update {
                            it.copy(connection = it.connection.copy(config = it.connection.config.copy(selectedModel = picked)))
                        }
                    }
                }
                return true
            }
            if (response.activeSource != "local") receipts.resumeVisibleTask()
            if (result.fromCache && !silent) host.showToast("离线模式 · 正在阅读本地缓存章节")
            return !result.fromCache
        } catch (ce: CancellationException) {
            throw ce
        } catch (auth: GatewayAuthException) {
            if (isCurrent(seq, nav, projectId)) {
                host.state.update {
                    it.copy(route = AppRoute.PAIRING, pairingReturnRoute = null, errorMessage = auth.message)
                }
            }
            return false
        } catch (error: Exception) {
            if (isCurrent(seq, nav, projectId)) {
                host.state.update {
                    it.copy(errorMessage = if (silent) it.errorMessage else error.message ?: "载入剧场失败")
                }
            }
            return false
        } finally {
            host.state.update { TheaterLoadLogic.finish(it, seq, loadSeq.get()) }
        }
    }

    private suspend fun loadConnected(projectId: String, sessionId: String?, source: String?, limit: Int): RepoResult<TheaterResponse> {
        if (source != "local" && sessionId?.startsWith("local_") != true) return repo.loadTheater(projectId, sessionId, source, limit)
        // Keep the phone chapter visible until its immutable nodes have been pulled under the Mac ID.
        sessionId?.takeIf { it.isNotBlank() }?.let { repo.vault?.promotedSessionId(projectId, it) }?.let { remoteId ->
            return repo.loadTheater(projectId, remoteId, "app", limit)
        }
        val result = repo.loadTheater(projectId, null, null, limit)
        val local = repo.vault?.readOfflineTheater(projectId, sessionId, "local", limit) ?: return result
        return if (result.fromCache) RepoResult(local, RepoSource.Vault, result.offlineError) else result.copy(data = local)
    }

    private fun isCurrent(seq: Long, nav: Long, projectId: String): Boolean =
        seq == loadSeq.get() && nav == host.navigationId && host.activeProjectId == projectId &&
            host.state.value.route == AppRoute.THEATER

    private suspend fun syncSelectedModel(projectId: String, activeModel: String, seq: Long, nav: Long) {
        val savedModel = repo.getNovelModel(projectId)
        val state = host.state.value
        val selected = NovelModelResolver.resolve(
            savedModel, activeModel, state.connection.config.selectedModel, state.connection.models, state.relay.relays,
        )
        if (isCurrent(seq, nav, projectId) && !state.session.isStreaming && selected != state.connection.config.selectedModel) {
            repo.prefs.setSelectedModel(selected)
            if (isCurrent(seq, nav, projectId)) {
                host.state.update { it.copy(connection = it.connection.copy(config = it.connection.config.copy(selectedModel = selected))) }
            }
        }
    }
}
