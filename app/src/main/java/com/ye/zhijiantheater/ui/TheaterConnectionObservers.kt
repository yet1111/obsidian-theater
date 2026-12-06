package com.ye.zhijiantheater.ui

import com.ye.zhijiantheater.ZhijianApp
import com.ye.zhijiantheater.data.network.TransportMode
import com.ye.zhijiantheater.data.workspace.AppEdition
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.update

internal fun observeTheaterConnection(
    scope: CoroutineScope,
    host: TheaterCoordinatorHost,
    app: ZhijianApp,
    media: TheaterMediaPrefsCoordinator,
) {
    val gateway = app.gatewayClient
    val repo = app.repository
    scope.launch {
        app.prefs.configFlow.collect { config ->
            media.onConfigChanged(config)
        }
    }
    scope.launch {
        gateway.transportMode.collect { mode ->
            host.state.update { it.copy(connection = it.connection.copy(transportMode = mode)) }
        }
    }
    scope.launch {
        gateway.activeBaseUrl.collect { url ->
            host.state.update { it.copy(connection = it.connection.copy(activeBaseUrl = url)) }
        }
    }
    scope.launch {
        app.mdnsDiscovery.discovered.collect { gw ->
            if (!AppEdition.allowMacGateway || host.state.value.connection.isLocalWorkspace) return@collect
            repo.lastMdnsUrl = gw?.httpsBaseUrl
            host.state.update { it.copy(connection = it.connection.copy(mdnsGateway = gw)) }
        }
    }
    scope.launch {
        while (true) {
            delay(15_000)
            val current = host.state.value
            if (AppEdition.allowMacGateway && !current.connection.isLocalWorkspace && !current.connection.standaloneMode &&
                ZhijianApp.isAppForeground.get() && !current.session.isStreaming &&
                host.state.value.connection.transportMode == TransportMode.WIFI) {
                try { gateway.resolveConnection(repo.lastMdnsUrl) }
                catch (ce: CancellationException) { throw ce }
                catch (ignored: IOException) { /* REST fallback or resume handles reconnect. */ }
                catch (error: Exception) { host.showToast(error.message ?: "网关协议校验失败") }
            }
        }
    }
}
