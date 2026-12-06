package com.ye.zhijiantheater.data.network

import com.ye.zhijiantheater.util.TheaterLog
import kotlinx.coroutines.CancellationException
import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class DiscoveredGateway(
    val host: String,
    val httpsPort: Int,
    val httpPort: Int,
) {
    val httpsBaseUrl: String get() = "https://$host:$httpsPort"
}

class MdnsDiscovery(context: Context) {
    private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val _discovered = MutableStateFlow<DiscoveredGateway?>(null)
    val discovered: StateFlow<DiscoveredGateway?> = _discovered.asStateFlow()

    private var listener: NsdManager.DiscoveryListener? = null
    private var running = false

    fun start() {
        val mgr = nsdManager ?: return
        if (running) return
        val dl = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {
                running = true
            }

            override fun onServiceFound(service: NsdServiceInfo) {
                if (!service.serviceType.contains("_zhijiantheater")) return
                try {
                    @Suppress("DEPRECATION")
                    mgr.resolveService(service, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
                        override fun onServiceResolved(resolved: NsdServiceInfo) {
                            @Suppress("DEPRECATION")
                            val host = resolved.host?.hostAddress ?: return
                            val port = resolved.port.takeIf { it > 0 } ?: 8789
                            val httpPort = resolved.attributes["http"]?.decodeToString()?.toIntOrNull() ?: 8788
                            val httpsPort = resolved.attributes["https"]?.decodeToString()?.toIntOrNull() ?: port
                            _discovered.value = DiscoveredGateway(host, httpsPort, httpPort)
                        }
                    })
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Exception) {
                    TheaterLog.w("MdnsDiscovery", "resolve_failed", err)
                }
            }

            override fun onServiceLost(service: NsdServiceInfo) = Unit
            override fun onDiscoveryStopped(serviceType: String) {
                running = false
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                running = false
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                running = false
            }
        }
        listener = dl
        try {
            mgr.discoverServices("_zhijiantheater._tcp.", NsdManager.PROTOCOL_DNS_SD, dl)
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Exception) {
            TheaterLog.w("MdnsDiscovery", "start_failed", err)
            running = false
        }
    }

    fun stop() {
        val mgr = nsdManager ?: return
        val dl = listener ?: return
        listener = null
        if (!running) return
        running = false
        try {
            mgr.stopServiceDiscovery(dl)
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Exception) {
            TheaterLog.w("MdnsDiscovery", "stop_failed", err)
        }
    }
}
