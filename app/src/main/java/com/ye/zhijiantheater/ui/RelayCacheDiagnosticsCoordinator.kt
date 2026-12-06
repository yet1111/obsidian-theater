package com.ye.zhijiantheater.ui

import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.data.relay.RelayCacheDiagnosticsPort
import com.ye.zhijiantheater.data.relay.RelayCacheHintPref
import com.ye.zhijiantheater.data.relay.RelayCacheIdentity
import com.ye.zhijiantheater.data.relay.RelayCacheProbeSummary
import com.ye.zhijiantheater.data.relay.RelayChannelCacheSnapshot
import com.ye.zhijiantheater.data.relay.RelayChannelKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Actions and job bookkeeping run on the ViewModel's main dispatcher. IO belongs to the port. */
internal class RelayCacheDiagnosticsCoordinator(
    private val vault: RelayCacheDiagnosticsPort,
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<TheaterUiState>,
    private val showToast: (String) -> Unit,
) {
    private class Slot(val target: RelayCacheIdentity) {
        val id get() = target.channel.profileId
        var load: Job? = null
        var probe: Job? = null
        var revision = 0L
    }

    private data class Change(val slot: Slot, val revision: Long, val sticky: RelayCacheHintPref?, val control: RelayCacheHintPref?)
    private class Writes {
        val pending = ArrayDeque<Change>()
        var job: Job? = null
    }
    private val slots = mutableMapOf<String, Slot>()
    private val writes = mutableMapOf<RelayChannelKey, Writes>()
    private val suspendedProfiles = mutableSetOf<String>()
    private var retiringOwner: String? = null

    private fun current(target: RelayCacheIdentity, cur: TheaterUiState): Boolean =
        target.channel.ownerKey == vault.cacheOwnerKey && RelayCacheDiagnosticsLogic.current(cur, target.channel.profileId) == target

    fun observeChanges(lifetime: CoroutineScope) = lifetime.launch {
        state.collect { cur ->
            if (retiringOwner != null && vault.cacheOwnerKey != retiringOwner) retiringOwner = null
            slots.values.toList().filterNot { current(it.target, cur) }.forEach { invalidate(it.id) }
            for (channel in writes.keys.toList()) {
                val current = RelayCacheDiagnosticsLogic.current(cur, channel.profileId)?.channel
                if (channel.ownerKey != vault.cacheOwnerKey || current != channel) {
                    writes.remove(channel)?.job?.cancel()
                }
            }
        }
    }

    fun invalidate(id: String) {
        val slot = slots.remove(id)
        slot?.load?.cancel()
        slot?.probe?.cancel()
        state.update { cur ->
            val relay = cur.relay
            cur.copy(relay = relay.copy(cacheIdentities = relay.cacheIdentities - id,
                cacheSnapshots = relay.cacheSnapshots - id, cacheProbes = relay.cacheProbes - id))
        }
    }

    fun suspendProfile(id: String) {
        suspendedProfiles += id
        invalidate(id)
    }

    fun resumeProfile(id: String) {
        suspendedProfiles -= id
    }

    fun leaveWorkspace() {
        reset()
        retiringOwner = vault.cacheOwnerKey
    }

    fun reset() {
        retiringOwner = null
        suspendedProfiles.clear()
        slots.keys.toList().forEach(::invalidate)
        writes.values.forEach { it.job?.cancel() }
        writes.clear()
    }

    private fun bind(profile: RelayProfile, modelId: String?): Slot? {
        if (retiringOwner != null && vault.cacheOwnerKey != retiringOwner) retiringOwner = null
        if (profile.id in suspendedProfiles || vault.cacheOwnerKey == retiringOwner) return null
        val cur = state.value
        val target = RelayCacheDiagnosticsLogic.identity(vault.cacheOwnerKey, profile, modelId) ?: return null
        if (!current(target, cur)) return null
        slots[profile.id]?.let {
            if (it.target == target) return it
            invalidate(profile.id)
        }
        val slot = Slot(target)
        slots[profile.id] = slot
        state.update { it.copy(relay = it.relay.copy(cacheIdentities = it.relay.cacheIdentities + (profile.id to target))) }
        return slot
    }

    private fun update(slot: Slot, change: (RelayState) -> RelayState) {
        state.update { cur ->
            if (slots[slot.id] === slot && cur.relay.cacheIdentities[slot.id] == slot.target && current(slot.target, cur)) {
                cur.copy(relay = change(cur.relay))
            } else cur
        }
    }

    private fun snapshotLoading(slot: Slot) = update(slot) { relay ->
        val previous = relay.cacheSnapshots[slot.id] ?: Async.Idle
        relay.copy(cacheSnapshots = relay.cacheSnapshots + (slot.id to previous.toLoading()))
    }

    private suspend fun publishSnapshot(slot: Slot, revision: Long, block: suspend () -> RelayChannelCacheSnapshot) {
        val result = try {
            Async.Success(block())
        } catch (ce: CancellationException) {
            throw ce
        } catch (failure: Exception) {
            (state.value.relay.cacheSnapshots[slot.id] ?: Async.Idle).toError(failure.message ?: "缓存策略读取或保存失败")
        }
        currentCoroutineContext().ensureActive()
        if (slot.revision == revision) update(slot) { it.copy(cacheSnapshots = it.cacheSnapshots + (slot.id to result)) }
    }

    fun loadSnapshot(profile: RelayProfile, modelId: String?) {
        val slot = bind(profile, modelId) ?: return
        slot.load?.cancel()
        val revision = ++slot.revision
        snapshotLoading(slot)
        slot.load = scope.launch {
            writes[slot.target.channel]?.job?.join()
            publishSnapshot(slot, revision) { vault.readRelayCacheSnapshot(slot.target) }
        }
    }

    fun updatePreference(
        profile: RelayProfile,
        modelId: String?,
        stickyRoutingPref: RelayCacheHintPref?,
        cacheControlPref: RelayCacheHintPref?,
    ) {
        val slot = bind(profile, modelId) ?: return
        slot.load?.cancel()
        slot.probe?.cancel()
        update(slot) { relay -> relay.copy(cacheProbes = relay.cacheProbes - slot.id) }
        val queue = writes.getOrPut(slot.target.channel, ::Writes)
        queue.pending.addLast(Change(slot, ++slot.revision, stickyRoutingPref, cacheControlPref))
        snapshotLoading(slot)
        if (queue.job?.isActive == true) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                while (queue.pending.isNotEmpty()) {
                    val next = queue.pending.removeFirst()
                    publishSnapshot(next.slot, next.revision) {
                        vault.updateRelayCachePreference(next.slot.target, next.sticky, next.control)
                    }
                }
            } finally {
                writes.remove(slot.target.channel, queue)
            }
        }
        queue.job = job
        job.start()
    }

    fun probe(profile: RelayProfile, modelId: String?) {
        val slot = bind(profile, modelId) ?: return
        if (!profile.enabled || state.value.relay.busy || state.value.relay.ccsImporting || slot.probe?.isActive == true) return
        if (slot.target.modelId.isBlank()) return showToast("请先为该站点配置至少一个模型 ID")
        update(slot) { relay ->
            val previous = relay.cacheProbes[slot.id] ?: relay.cacheSnapshots[slot.id]?.dataOrNull?.lastProbe?.let { Async.Success(it) }
            relay.copy(cacheProbes = relay.cacheProbes + (slot.id to (previous ?: Async.Idle).toLoading()))
        }
        slot.probe = scope.launch {
            try {
                writes[slot.target.channel]?.job?.join()
                if (!current(slot.target, state.value)) return@launch
                val outcome = vault.probeLocalRelayCache(profile, slot.target.modelId, slot.target.channel.ownerKey)
                currentCoroutineContext().ensureActive()
                if (!current(slot.target, state.value)) return@launch
                publishSnapshot(slot, ++slot.revision) { vault.readRelayCacheSnapshot(slot.target) }
                currentCoroutineContext().ensureActive()
                val summary = outcome.summary
                update(slot) { relay ->
                    val result: Async<RelayCacheProbeSummary> = if (outcome.ok && summary != null) Async.Success(summary)
                        else (relay.cacheProbes[slot.id] ?: Async.Idle).toError(outcome.errorMessage.ifBlank { "缓存与 system 体检失败" })
                    relay.copy(cacheProbes = relay.cacheProbes + (slot.id to result))
                }
                if (slots[slot.id] === slot && current(slot.target, state.value)) {
                    showToast(if (outcome.ok) "缓存与 system 体检完成" else outcome.errorMessage.ifBlank { "体检失败" })
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (failure: Exception) {
                currentCoroutineContext().ensureActive()
                update(slot) { relay ->
                    val previous = relay.cacheProbes[slot.id] ?: Async.Idle
                    relay.copy(cacheProbes = relay.cacheProbes + (slot.id to previous.toError(failure.message ?: "缓存与 system 体检失败")))
                }
            }
        }
    }
}
