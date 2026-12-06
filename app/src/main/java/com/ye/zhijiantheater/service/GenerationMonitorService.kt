package com.ye.zhijiantheater.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.ye.zhijiantheater.MainActivity
import com.ye.zhijiantheater.R
import com.ye.zhijiantheater.ZhijianApp
import com.ye.zhijiantheater.data.workspace.AppEdition
import com.ye.zhijiantheater.data.workspace.Workspace
import com.ye.zhijiantheater.util.TheaterLog
import com.ye.zhijiantheater.data.network.GatewayBusEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Lightweight Android Foreground Service (`dataSync`) that monitors explicit active session IDs
 * over `/__app_api/events` SSE so locking the phone or switching to WeChat pops a Xiaomi system
 * notification upon completion without ever duplicating foreground haptics or stopping prematurely.
 */
class GenerationMonitorService : Service() {

    // Serialize reconciliation/stop decisions with onStartCommand; the event flow performs network I/O on IO.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val tracker = MonitorSessionTracker(SystemClock.elapsedRealtime())
    private var reconcileJob: Job? = null
    private var monitorJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannels()
        scope.launch {
            while (isActive) {
                delay(5_000)
                if (tracker.isTimedOut(SystemClock.elapsedRealtime())) {
                    stopSelf()
                    break
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (macWorkspaceOrStop() == null) return START_NOT_STICKY
        if (intent?.action == ACTION_STOP) {
            val sid = intent.getStringExtra(EXTRA_SESSION_ID).orEmpty()
            if (sid.isNotBlank()) tracker.onSessionEnded(sid, SystemClock.elapsedRealtime()) else tracker.clear()
            if (tracker.isEmpty()) stopSelf()
            return START_NOT_STICKY
        }

        val sid = intent?.getStringExtra(EXTRA_SESSION_ID).orEmpty()
        tracker.onSessionStarted(sid, SystemClock.elapsedRealtime())

        val title = intent?.getStringExtra(EXTRA_HEROINE)?.takeIf { it.isNotBlank() }?.let {
            "$it 正在续写这一幕…"
        } ?: "指尖剧场 · 后台守护续写中"

        val notif = buildOngoingNotification(title)
        ServiceCompat.startForeground(
            this,
            ONGOING_NOTIF_ID,
            notif,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            },
        )

        startEventLoop()
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Android 15 (targetSdk 35) dataSync FGS timeout grace exit
        stopSelf()
    }

    private fun macWorkspaceOrStop(): ZhijianApp? {
        val app = application as? ZhijianApp
        if (app != null && AppEdition.allowMacGateway && app.workspaceHolder.current.value is Workspace.Mac) return app
        stopSelf()
        return null
    }

    private fun startEventLoop() {
        val app = macWorkspaceOrStop() ?: return
        if (monitorJob?.isActive == true) return
        monitorJob = scope.launch {
            var backoffMs = 1500L
            while (isActive) {
                try {
                    if (app.gatewayClient.pinnedGatewayId.value.isBlank()) app.gatewayClient.syncCredentialsFromPrefs()
                    if (macWorkspaceOrStop() == null) break
                    val gatewayId = app.gatewayClient.pinnedGatewayId.value
                    app.gatewayClient.observeEvents().collect { ev ->
                        if (tracker.isTimedOut(SystemClock.elapsedRealtime())) {
                            stopSelf()
                            return@collect
                        }
                        backoffMs = 1500L
                        when (ev) {
                            is GatewayBusEvent.Connected -> {
                                val observedAt = SystemClock.elapsedRealtime()
                                val active = ev.activeStreams.toSet()
                                reconcileJob?.cancel()
                                if (tracker.reconcileConnected(active, observedAt)) {
                                    stopSelf()
                                } else {
                                    // Recheck independently so ChatStarted events keep flowing during the grace period.
                                    reconcileJob = scope.launch {
                                        delay(MonitorSessionTracker.RECONCILE_GRACE_MS)
                                        if (tracker.reconcileConnected(active, SystemClock.elapsedRealtime(), observedAt)) stopSelf()
                                    }
                                }
                            }
                            is GatewayBusEvent.ChatStarted -> {
                                tracker.onSessionStarted(ev.sessionId, SystemClock.elapsedRealtime())
                                val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                                mgr.notify(
                                    ONGOING_NOTIF_ID,
                                    buildOngoingNotification("${ev.heroineName.ifBlank { "她" }} 正在续写…")
                                )
                            }
                            is GatewayBusEvent.ChatDone -> {
                                tracker.onSessionEnded(ev.sessionId, SystemClock.elapsedRealtime())
                                val cfg = app.prefs.current()
                                // Only notify (with matching vib/silent channel) when app is in background;
                                // foreground haptic is handled exclusively by TheaterViewModel to avoid double-buzz.
                                if (!ZhijianApp.isAppForeground.get() && gatewayId == app.gatewayClient.pinnedGatewayId.value) {
                                    postCompletionNotification(
                                        heroineName = ev.heroineName.ifBlank { ev.projectName.ifBlank { "指尖剧场" } },
                                        preview = ev.preview.ifBlank { "新的一幕已经写好了，点击回到剧场" },
                                        projectId = ev.projectId,
                                        sessionId = ev.sessionId,
                                        gatewayId = gatewayId,
                                        vibrate = cfg.vibrateDone,
                                    )
                                }
                                if (tracker.isEmpty()) {
                                    stopSelf()
                                    return@collect
                                }
                            }
                            is GatewayBusEvent.ChatCancelled -> {
                                tracker.onSessionEnded(ev.sessionId, SystemClock.elapsedRealtime())
                                if (tracker.isEmpty()) {
                                    stopSelf()
                                    return@collect
                                }
                            }
                            is GatewayBusEvent.ChatError -> {
                                tracker.onSessionEnded(ev.sessionId, SystemClock.elapsedRealtime())
                                val cfg = app.prefs.current()
                                if (!ZhijianApp.isAppForeground.get() && gatewayId == app.gatewayClient.pinnedGatewayId.value) {
                                    postCompletionNotification(
                                        heroineName = "指尖剧场 · 续写中断",
                                        preview = ev.error,
                                        projectId = ev.projectId,
                                        sessionId = ev.sessionId,
                                        gatewayId = gatewayId,
                                        vibrate = cfg.vibrateDone,
                                    )
                                }
                                if (tracker.isEmpty()) {
                                    stopSelf()
                                    return@collect
                                }
                            }
                            is GatewayBusEvent.Heartbeat -> {
                                if (ev.activeCount > 0) reconcileJob?.cancel()
                                if (tracker.onHeartbeat(ev.activeCount, SystemClock.elapsedRealtime())) {
                                    stopSelf()
                                    return@collect
                                }
                            }
                            else -> Unit
                        }
                    }
                    // Normal EOF on SSE bus — backoff before reconnecting to avoid tight loops
                    if (tracker.isEmpty()) {
                        stopSelf()
                        break
                    }
                    delay(backoffMs)
                    backoffMs = (backoffMs * 2).coerceAtMost(12000L)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Exception) {
                    TheaterLog.w("GenerationMonitor", "poll_failed", err)
                    if (tracker.isEmpty()) {
                        stopSelf()
                        break
                    }
                    delay(backoffMs)
                    backoffMs = (backoffMs * 2).coerceAtMost(12000L)
                }
            }
        }
    }

    private fun ensureChannels() {
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val ongoing = NotificationChannel(
            CHANNEL_MONITOR,
            "后台续写守护",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "切屏或锁屏时保持与 Mac 剧场网关的续写通知"
            setShowBadge(false)
        }
        val doneVib = NotificationChannel(
            CHANNEL_DONE_VIB,
            "续写完成提醒（带轻震）",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "角色写完新的一幕时弹出通知并触发轻震提示"
            enableVibration(true)
            vibrationPattern = longArrayOf(0L, 24L, 65L, 34L)
        }
        val doneSilent = NotificationChannel(
            CHANNEL_DONE_SILENT,
            "续写完成提醒（静音无震）",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "关闭写完轻震时仅弹出静默通知"
            enableVibration(false)
            setSound(null, null)
        }
        mgr.createNotificationChannel(ongoing)
        mgr.createNotificationChannel(doneVib)
        mgr.createNotificationChannel(doneSilent)
    }

    private fun buildOngoingNotification(text: String): Notification {
        val pi = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_MONITOR)
            .setSmallIcon(R.drawable.ic_launcher_fg)
            .setContentTitle("指尖剧场")
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(pi)
            .build()
    }

    private fun postCompletionNotification(
        heroineName: String,
        preview: String,
        projectId: String,
        sessionId: String,
        gatewayId: String,
        vibrate: Boolean,
    ) {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(EXTRA_GATEWAY_ID, gatewayId)
            putExtra(EXTRA_PROJECT_ID, projectId)
            putExtra(EXTRA_SESSION_ID, sessionId)
        }
        val pi = PendingIntent.getActivity(
            this,
            DONE_NOTIF_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val channelId = if (vibrate) CHANNEL_DONE_VIB else CHANNEL_DONE_SILENT
        val notif = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.drawable.ic_launcher_fg)
            .setContentTitle("$heroineName 写好了")
            .setContentText(preview)
            .setStyle(NotificationCompat.BigTextStyle().bigText(preview))
            .setAutoCancel(true)
            .setPriority(if (vibrate) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .setSilent(!vibrate)
            .setContentIntent(pi)
            .build()
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        mgr.notify(DONE_NOTIF_ID, notif)
    }

    override fun onDestroy() {
        monitorJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_MONITOR = "zhijian_monitor"
        private const val CHANNEL_DONE_VIB = "zhijian_done_vib"
        private const val CHANNEL_DONE_SILENT = "zhijian_done_silent"
        private const val ONGOING_NOTIF_ID = 4001
        private const val DONE_NOTIF_ID = 4002

        const val ACTION_START = "com.ye.zhijiantheater.action.START_MONITOR"
        const val ACTION_STOP = "com.ye.zhijiantheater.action.STOP_MONITOR"
        const val EXTRA_HEROINE = "heroine"
        const val EXTRA_GATEWAY_ID = "gatewayId"
        const val EXTRA_PROJECT_ID = "projectId"
        const val EXTRA_SESSION_ID = "sessionId"

        fun cancelCompletionNotification(context: Context) {
            controlService { context.getSystemService(NotificationManager::class.java).cancel(DONE_NOTIF_ID) }
        }

        private inline fun controlService(block: () -> Unit) {
            try {
                block()
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                TheaterLog.w("Monitor", "service_control_failed", err)
            }
        }

        fun start(context: Context, heroineName: String, sessionId: String = "") {
            val app = context.applicationContext as? ZhijianApp ?: return
            if (!AppEdition.allowMacGateway || app.workspaceHolder.current.value !is Workspace.Mac) return
            controlService {
                val intent = Intent(context, GenerationMonitorService::class.java).apply {
                    action = ACTION_START
                    putExtra(EXTRA_HEROINE, heroineName)
                    putExtra(EXTRA_SESSION_ID, sessionId)
                }
                context.startForegroundService(intent)
            }
        }

        fun stop(context: Context, sessionId: String = "") {
            controlService {
                val intent = Intent(context, GenerationMonitorService::class.java).apply {
                    action = ACTION_STOP
                    putExtra(EXTRA_SESSION_ID, sessionId)
                }
                context.startService(intent)
            }
        }
    }
}
