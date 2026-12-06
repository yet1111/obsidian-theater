package com.ye.zhijiantheater.data

import com.ye.zhijiantheater.data.model.BootstrapResponse
import com.ye.zhijiantheater.util.TheaterLog
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal class GatewayWorkScope(private val parent: CoroutineScope) : CoroutineScope {
    @Volatile private var jobs = SupervisorJob(parent.coroutineContext[Job])
    override val coroutineContext: CoroutineContext get() = parent.coroutineContext + jobs

    fun pause(): Job = jobs.also { jobs = Job().apply { cancel() } }
    fun resume() { jobs = SupervisorJob(parent.coroutineContext[Job]) }
}

internal class GatewayWorkOwner(
    val scope: GatewayWorkScope,
    val finishWrites: suspend () -> Unit,
    val saveVisible: suspend () -> Unit,
    val reset: (BootstrapResponse) -> Unit,
    val resumed: () -> Unit = {},
)

/** All Activity ViewModels share the application's credentials. Registration and pairing run on Main. */
internal class GatewayWorkRegistry {
    private val owners = mutableSetOf<GatewayWorkOwner>()
    private val retiring = ConcurrentHashMap.newKeySet<Job>()
    private var pausedJobs: MutableList<Job>? = null

    fun register(owner: GatewayWorkOwner) {
        owners += owner
        pausedJobs?.add(owner.scope.pause().also { it.cancel() })
    }

    fun unregister(owner: GatewayWorkOwner) {
        owners -= owner
        val job = owner.scope.pause()
        trackRetiring(job)
        job.cancel()
    }

    private fun trackRetiring(job: Job) {
        if (retiring.add(job)) job.invokeOnCompletion { retiring -= job }
    }

    private suspend fun drain(running: List<Job>): Boolean = withContext(NonCancellable) {
        withTimeoutOrNull(3_000L) { running.toList().joinAll(); true } ?: false
    }

    suspend fun switch(
        bootstrap: BootstrapResponse,
        isCurrent: () -> Boolean = { true },
        commit: suspend () -> Unit,
    ) {
        check(pausedJobs == null)
        if (!isCurrent()) throw CancellationException("配对请求已过期")
        val running = owners.mapTo(mutableListOf()) { it.scope.pause() }
        running += retiring
        pausedJobs = running
        try {
            for (owner in owners.toList()) {
                withTimeoutOrNull(1_500L) { owner.finishWrites() } ?: TheaterLog.w("Gateway", "finish_writes_timeout")
            }
            running.forEach { it.cancel() }
            if (!drain(running)) {
                running.filterNot { it.isCompleted }.forEach(::trackRetiring)
                running.clear()
                TheaterLog.w("Gateway", "switch_drain_timeout")
                throw IOException("旧网关任务收尾超时，请稍后重试")
            }
            currentCoroutineContext().ensureActive()
            if (!isCurrent()) throw CancellationException("配对请求已过期")
            for (owner in owners.toList()) {
                try {
                    owner.saveVisible()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Exception) {
                    TheaterLog.w("Gateway", "save_before_switch_failed", err)
                    throw err
                }
            }
            commit()
            owners.toList().forEach { it.reset(bootstrap) }
        } finally {
            // Also close the empty job of any Activity registered while a disk commit was suspended.
            running.forEach { it.cancel() }
            if (running.any { !it.isCompleted } && !drain(running)) {
                // A retry must still wait for old non-cancellable writes.
                running.filterNot { it.isCompleted }.forEach(::trackRetiring)
            }
            pausedJobs = null
            owners.forEach { it.scope.resume() }
            owners.toList().forEach { it.resumed() }
        }
    }
}
