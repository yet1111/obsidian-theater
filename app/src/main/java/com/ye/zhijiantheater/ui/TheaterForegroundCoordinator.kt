package com.ye.zhijiantheater.ui

import android.os.SystemClock
import com.ye.zhijiantheater.ZhijianApp
import com.ye.zhijiantheater.data.network.TransportMode
import java.io.IOException
import java.util.Calendar
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.update

internal class TheaterForegroundCoordinator(private val app: ZhijianApp, private val host: TheaterCoordinatorHost,
    private val receiptCoordinator: ReceiptSyncCoordinator, private val reload: () -> Unit, private val onConnected: () -> Unit) {
    private var lastBackgroundAtMs = 0L
    private var resumeJob: Job? = null
    fun background() {
        lastBackgroundAtMs = System.currentTimeMillis()
        saveVisibleExitTime(lastBackgroundAtMs)
        host.persistVisibleProject()
    }
    fun saveVisibleExitTime(timestamp: Long = System.currentTimeMillis()) {
        val pid = host.activeProjectId.takeIf(String::isNotBlank) ?: return
        host.scope.launch {
            try { host.localWrite { app.repository.saveLastExitTime(pid, timestamp) } }
            catch (ce: CancellationException) { throw ce }
            catch (failure: Exception) { host.showToast("离开时间保存失败：${failure.message}") }
        }
    }
    fun resume() {
        val backgroundAt = lastBackgroundAtMs.also { lastBackgroundAtMs = 0L }
        val current = host.state.value
        if (current.route == AppRoute.BOOKSHELF && current.connection.isOfflineCache && !current.connection.standaloneMode) reload()
        if (current.route in setOf(AppRoute.THEATER, AppRoute.BOOKSHELF) && !current.connection.isOfflineCache &&
            !current.connection.standaloneMode && current.connection.transportMode != TransportMode.OFFLINE) onConnected()
        if (current.route == AppRoute.THEATER && backgroundAt > 0L &&
            System.currentTimeMillis() - backgroundAt >= M2ExperienceLogic.RETURN_RECAP_THRESHOLD_MS) {
            current.session.theater?.let { theater ->
                val recap = M2ExperienceLogic.buildReturnRecap(theater, backgroundAt)
                host.state.update { it.copy(session = it.session.copy(returnRecap = recap)) }
            }
        }
        host.state.update { it.copy(reader = it.reader.copy(nightClockHour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY))) }
        if (current.route != AppRoute.THEATER || current.session.isStreaming || resumeJob?.isActive == true) return
        resumeJob = host.scope.launch {
            if (!current.connection.standaloneMode && SystemClock.elapsedRealtime() - host.lastSyncAt > 2000L) {
                try {
                    app.gatewayClient.resolveConnection(app.repository.lastMdnsUrl)
                    if (host.state.value.route == AppRoute.THEATER && !host.state.value.session.isStreaming) {
                        host.refreshTheater(silent = true)
                    }
                } catch (ce: CancellationException) { throw ce }
                catch (ignored: IOException) { /* Keep the current chapter readable. */ }
                catch (error: Exception) { host.showToast(error.message ?: "网关协议校验失败") }
            }
            receiptCoordinator.resumeVisibleTask()
            receiptCoordinator.verifyAllNeedsVerification()
        }
    }
}
