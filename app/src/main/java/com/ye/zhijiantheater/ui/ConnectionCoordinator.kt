package com.ye.zhijiantheater.ui

import com.ye.zhijiantheater.data.TheaterRepository
import com.ye.zhijiantheater.data.model.BootstrapResponse
import com.ye.zhijiantheater.data.network.GatewayAuthException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

internal class ConnectionCoordinator(
    private val host: TheaterCoordinatorHost,
    private val repo: TheaterRepository,
    private val loadSeq: AtomicLong,
    private val pairingScope: CoroutineScope,
    private val switchGateway: suspend (BootstrapResponse, () -> Boolean, suspend () -> Unit) -> Unit,
    private val isStreamSlotBusy: () -> Boolean = { false },
    private val onGatewayConnected: () -> Unit = {},
    private val openNovel: (String, String?) -> Unit,
) {
    private var pairingJob: Job? = null

    fun prefillPairing(url: String?, key: String?) {
        host.persistVisibleProject()
        host.navigationId++
        loadSeq.incrementAndGet()
        pairingJob?.cancel()
        host.state.update { PairingScreenLogic.prefill(it, url, key) }
    }

    fun pairAndConnect(url: String, accessKey: String, keyFromSavedConfig: Boolean) {
        val nav = ++host.navigationId
        pairingJob?.cancel()
        pairingJob = pairingScope.launch {
            host.state.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val verified = repo.pairAndConnect(url, accessKey, keyFromSavedConfig, switchGateway) { nav == host.navigationId } ?: return@launch
                if (nav != host.navigationId) return@launch
                val loaded = host.state.updateAndGet {
                    val connected = applyBootstrap(it, verified.bootstrap, offline = false)
                    connected.copy(
                        connection = connected.connection.copy(
                            workspace = repo.workspaceHolder.current.value,
                            pendingPairUrl = null,
                            pendingPairKey = null,
                        ),
                    )
                }
                if (!loaded.connection.standaloneMode) host.clearNavigationPointers()
                host.showToast("已连接至 Mac · 指尖剧场")
                onGatewayConnected()
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Exception) {
                if (nav == host.navigationId) {
                    host.state.update {
                        PairingScreenLogic.afterFailure(it, url, accessKey, keyFromSavedConfig, error)
                    }
                }
            } finally {
                if (nav == host.navigationId) host.state.update { TheaterLoadLogic.clearLoading(it) }
            }
        }
    }

    fun loadBookshelf(refreshModels: Boolean, autoOpenProjectId: String?, autoOpenSessionId: String?) {
        val nav = host.navigationId
        host.scope.launch {
            host.state.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                if (host.state.value.connection.isLocalWorkspace) {
                    if (!loadLocalShelf(nav)) return@launch
                    if (!autoOpenProjectId.isNullOrBlank()) openNovel(autoOpenProjectId, autoOpenSessionId)
                    return@launch
                }
                if (host.state.value.connection.novels.isEmpty()) {
                    val cached = repo.readCachedBootstrap()
                    if (nav != host.navigationId) return@launch
                    if (cached != null) host.state.update { applyBootstrap(it, cached, offline = true) }
                }
                val result = repo.loadBootstrap(refreshModels, host.state.value.connection.mdnsGateway?.httpsBaseUrl)
                if (nav != host.navigationId) return@launch
                val loaded = host.state.updateAndGet {
                    applyBootstrap(it, result.data, result.fromCache).copy(errorMessage = result.offlineError)
                }
                if (!result.fromCache) onGatewayConnected()
                if (!result.fromCache && loaded.connection.standaloneMode) {
                    host.showToast("当前本地生成进行中，暂保留手机独立模式")
                    return@launch
                }
                if (result.fromCache) host.showToast("离线模式 · 正在浏览本地缓存书架")
                host.refreshQuota(force = false)
                if (!autoOpenProjectId.isNullOrBlank()) openNovel(autoOpenProjectId, autoOpenSessionId)
            } catch (ce: CancellationException) {
                throw ce
            } catch (auth: GatewayAuthException) {
                if (nav == host.navigationId) {
                    host.state.update {
                        it.copy(route = AppRoute.PAIRING, pairingReturnRoute = null, errorMessage = auth.message)
                    }
                }
            } catch (error: Exception) {
                if (nav == host.navigationId) {
                    host.state.update {
                        val route = if (!it.connection.isLocalWorkspace && it.connection.novels.isEmpty()) AppRoute.PAIRING else AppRoute.BOOKSHELF
                        it.copy(route = route, errorMessage = error.message ?: "连接 Mac 网关失败")
                    }
                }
            } finally {
                if (nav == host.navigationId) host.state.update { TheaterLoadLogic.clearLoading(it) }
            }
        }
    }

    suspend fun loadLocalShelf(nav: Long): Boolean {
        val shelf = repo.readCachedBootstrap() ?: BootstrapResponse(ok = true)
        if (nav != host.navigationId || !host.state.value.connection.isLocalWorkspace) return false
        host.state.update { it.copy(route = AppRoute.BOOKSHELF, pairingReturnRoute = null, isLoading = false,
            connection = it.connection.copy(novels = shelf.novels, models = emptyList(), isOfflineCache = false),
            relay = it.relay.copy(relays = shelf.relays)) }
        return true
    }

    internal fun applyBootstrap(state: TheaterUiState, response: BootstrapResponse, offline: Boolean): TheaterUiState =
        TheaterLoadLogic.applyBootstrap(state, response, offline, isStreamSlotBusy())
}
