package com.ye.zhijiantheater.service

/** Uses a caller-supplied monotonic clock; fresh starts survive stale server snapshots. */
internal class MonitorSessionTracker(initialNowMs: Long = 0L) {
    private val trackedSessions = mutableMapOf<String, Long>()
    var consecutiveEmptyHeartbeats: Int = 0
        private set
    var lastActivityAtMs: Long = initialNowMs
        private set

    @Synchronized fun onSessionStarted(sessionId: String, nowMs: Long) {
        if (sessionId.isNotBlank()) trackedSessions[sessionId] = nowMs
        consecutiveEmptyHeartbeats = 0
        lastActivityAtMs = nowMs
    }

    @Synchronized fun onSessionEnded(sessionId: String, nowMs: Long): Boolean {
        trackedSessions.remove(sessionId)
        return trackedSessions.isEmpty()
    }

    @Synchronized fun isEmpty(): Boolean = trackedSessions.isEmpty()

    @Synchronized fun clear() = trackedSessions.clear()

    @Synchronized fun reconcileConnected(
        activeStreams: Set<String>, nowMs: Long, observedAtMs: Long = nowMs,
    ): Boolean {
        if (activeStreams.isNotEmpty()) {
            consecutiveEmptyHeartbeats = 0
            lastActivityAtMs = nowMs
        }
        trackedSessions.entries.removeAll { (sessionId, addedAtMs) ->
            sessionId !in activeStreams && addedAtMs <= observedAtMs && nowMs - addedAtMs >= RECONCILE_GRACE_MS
        }
        return trackedSessions.isEmpty() && activeStreams.isEmpty()
    }

    @Synchronized fun onHeartbeat(activeCount: Int, nowMs: Long): Boolean {
        if (activeCount > 0) {
            consecutiveEmptyHeartbeats = 0
            lastActivityAtMs = nowMs
            return false
        }
        consecutiveEmptyHeartbeats++
        val allPastGrace = trackedSessions.values.all { nowMs - it >= RECONCILE_GRACE_MS }
        if (consecutiveEmptyHeartbeats >= EMPTY_HEARTBEAT_THRESHOLD || allPastGrace) {
            // Even two stale heartbeats cannot cancel a request that is still establishing its stream.
            trackedSessions.entries.removeAll { nowMs - it.value >= RECONCILE_GRACE_MS }
        }
        return trackedSessions.isEmpty()
    }

    @Synchronized fun isTimedOut(nowMs: Long): Boolean = nowMs - lastActivityAtMs >= MAX_MONITOR_IDLE_MS

    companion object {
        const val MAX_MONITOR_IDLE_MS = 15 * 60 * 1000L
        const val RECONCILE_GRACE_MS = 12_000L
        const val EMPTY_HEARTBEAT_THRESHOLD = 2
    }
}
