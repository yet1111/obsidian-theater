package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.data.relay.*
import com.ye.zhijiantheater.data.workspace.Workspace
import com.ye.zhijiantheater.ui.*
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
internal abstract class RelayCacheCoordinatorCases : RelayCacheFixture() {
    private class Port : RelayCacheDiagnosticsPort {
        override var cacheOwnerKey = "mac"
        val writes = mutableListOf<RelayCacheHintPref>()
        var stored = RelayChannelCacheSnapshot()
        var read: suspend () -> RelayChannelCacheSnapshot = { stored }
        var beforeWrite: suspend () -> Unit = {}
        var probe: suspend (String) -> DirectRelayProbeOutcome = { error("Unexpected probe") }

        override suspend fun readRelayCacheSnapshot(target: RelayCacheIdentity) = read()

        override suspend fun updateRelayCachePreference(
            target: RelayCacheIdentity,
            stickyRoutingPref: RelayCacheHintPref?,
            cacheControlPref: RelayCacheHintPref?,
        ): RelayChannelCacheSnapshot {
            beforeWrite()
            stickyRoutingPref?.let { writes += it }
            stored = stored.copy(stickyRoutingPref = stickyRoutingPref ?: stored.stickyRoutingPref,
                cacheControlPref = cacheControlPref ?: stored.cacheControlPref)
            return stored
        }

        override suspend fun probeLocalRelayCache(profile: RelayProfile, modelOverride: String?, ownerKey: String) =
            probe(requireNotNull(modelOverride))
    }

    private fun state(p: RelayProfile) = MutableStateFlow(TheaterUiState(
        connection = ConnectionState(workspace = Workspace.Mac("mac")),
        relay = RelayState(relays = listOf(p)),
    ))

    @Test fun firstSnapshotFailureAndRefreshExposeLoadingErrorAndPreviousPreference() = runTest {
        val cur = state(profile)
        val port = Port()
        val coordinator = RelayCacheDiagnosticsCoordinator(port, this, cur) {}
        val gate = CompletableDeferred<Unit>()
        port.read = {
            gate.await()
            throw IOException("disk unavailable")
        }
        coordinator.loadSnapshot(profile, null)
        runCurrent()
        val first = cur.value.relay.cacheSnapshots.getValue(profile.id)
        assertTrue(first.isLoading)
        assertNull(first.dataOrNull)
        assertTrue(RelayCacheDiagnosticsLogic.snapshotNotice(first).orEmpty().contains("读取"))
        gate.complete(Unit)
        runCurrent()
        val failed = cur.value.relay.cacheSnapshots.getValue(profile.id)
        assertTrue(failed is Async.Error)
        assertNull(failed.dataOrNull)
        assertTrue(RelayCacheDiagnosticsLogic.snapshotNotice(failed).orEmpty().contains("disk unavailable"))

        val saved = RelayChannelCacheSnapshot(stickyRoutingPref = RelayCacheHintPref.DISABLED)
        port.read = { saved }
        coordinator.loadSnapshot(profile, null)
        runCurrent()
        port.read = { throw IOException("refresh failed") }
        coordinator.loadSnapshot(profile, null)
        assertEquals(Async.Loading(saved), cur.value.relay.cacheSnapshots[profile.id])
        runCurrent()
        assertEquals(Async.Error("refresh failed", saved), cur.value.relay.cacheSnapshots[profile.id])
    }

    @Test fun deletionEndpointProtocolModelAndWorkspaceChangesCancelInFlightProbe() = runTest {
        for (change in listOf("delete", "endpoint", "protocol", "selected", "default", "workspace")) {
            val cur = state(profile)
            val port = Port()
            val coordinator = RelayCacheDiagnosticsCoordinator(port, this, cur) {}
            val watching = coordinator.observeChanges(backgroundScope)
            val stopped = CompletableDeferred<Unit>()
            port.probe = { try { awaitCancellation() } finally { stopped.complete(Unit) } }
            coordinator.probe(profile, null)
            runCurrent()
            assertEquals(target(owner = "mac"), cur.value.relay.cacheIdentities[profile.id])
            assertTrue(cur.value.relay.cacheProbes.getValue(profile.id).isLoading)
            cur.update {
                when (change) {
                    "selected" -> it.copy(connection = it.connection.copy(config = it.connection.config.copy(
                        selectedModel = "relay:" + profile.id + ":other")))
                    "workspace" -> {
                        port.cacheOwnerKey = "local:second"
                        it.copy(connection = it.connection.copy(workspace = Workspace.Local("second")))
                    }
                    else -> {
                        val profiles = when (change) {
                            "delete" -> emptyList()
                            "endpoint" -> listOf(profile.copy(baseUrl = "https://changed.invalid"))
                            "protocol" -> listOf(profile.copy(protocol = "gemini"))
                            else -> listOf(profile.copy(defaultModel = "changed"))
                        }
                        it.copy(relay = it.relay.copy(relays = profiles))
                    }
                }
            }
            runCurrent()
            assertTrue(change, stopped.isCompleted)
            assertTrue(change, cur.value.relay.cacheIdentities.isEmpty() && cur.value.relay.cacheProbes.isEmpty())
            assertTrue(change, cur.value.relay.cacheSnapshots.isEmpty())
            watching.cancel()
        }
    }

    @Test fun unrelatedBusyRefreshCannotRebindDeletedProfileWhileMutationIsPending() = runTest {
        val cur = state(profile)
        val port = Port()
        val coordinator = RelayCacheDiagnosticsCoordinator(port, this, cur) {}
        var calls = 0
        port.probe = {
            calls++
            awaitCancellation()
        }
        coordinator.probe(profile, null)
        runCurrent()
        coordinator.suspendProfile(profile.id)
        coordinator.loadSnapshot(profile, null)
        coordinator.probe(profile, null)
        runCurrent()
        assertTrue(cur.value.relay.cacheIdentities.isEmpty())
        assertEquals(1, calls)
        coordinator.resumeProfile(profile.id)
        coordinator.loadSnapshot(profile, null)
        runCurrent()
        assertEquals(target(owner = "mac"), cur.value.relay.cacheIdentities[profile.id])
    }

    @Test fun enteringLocalWorkspaceStopsOldProbeBeforeOwnerSwitchAndAllowsSameProfileOnNewOwner() = runTest {
        val port = Port()
        val cur = state(profile)
        val coordinator = RelayCacheDiagnosticsCoordinator(port, this, cur) {}
        val stopped = CompletableDeferred<Unit>()
        port.probe = { try { awaitCancellation() } finally { stopped.complete(Unit) } }
        coordinator.probe(profile, null)
        runCurrent()
        coordinator.leaveWorkspace()
        coordinator.loadSnapshot(profile, null)
        runCurrent()
        assertTrue(stopped.isCompleted)
        assertTrue(cur.value.relay.cacheIdentities.isEmpty())
        port.cacheOwnerKey = "local:second"
        cur.update { it.copy(connection = it.connection.copy(workspace = Workspace.Local("second"))) }
        coordinator.loadSnapshot(profile, null)
        runCurrent()
        assertEquals(target(owner = "local:second"), cur.value.relay.cacheIdentities[profile.id])
        // Returning to the original owner after moving off it succeeds without requiring reset().
        port.cacheOwnerKey = "mac"
        cur.update { it.copy(connection = it.connection.copy(workspace = Workspace.Mac("mac"))) }
        coordinator.loadSnapshot(profile, null)
        runCurrent()
        assertEquals(target(owner = "mac"), cur.value.relay.cacheIdentities[profile.id])
    }

    @Test fun retiredProbeCannotPublishAfterFinalSuspendedSnapshotEvenWhenIoFinishes() = runTest {
        val port = Port()
        val cur = state(profile)
        val messages = mutableListOf<String>()
        val coordinator = RelayCacheDiagnosticsCoordinator(port, this, cur, messages::add)
        val reading = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        port.probe = { model ->
            DirectRelayProbeOutcome(true, RelayCacheProbeSummary(true, model, "openai", "system", "swallowed", cacheStatus = "no_usage"))
        }
        port.read = {
            withContext(NonCancellable) {
                reading.complete(Unit)
                release.await()
                RelayChannelCacheSnapshot()
            }
        }
        coordinator.probe(profile, null)
        runCurrent()
        assertTrue(reading.isCompleted)
        val next = profile.copy(defaultModel = "other")
        cur.update { it.copy(relay = it.relay.copy(relays = listOf(next))) }
        coordinator.loadSnapshot(next, null)
        release.complete(Unit)
        runCurrent()
        assertEquals("other", cur.value.relay.cacheIdentities.getValue(profile.id).modelId)
        assertTrue(cur.value.relay.cacheProbes.isEmpty())
        assertNull(cur.value.relay.cacheSnapshots.getValue(profile.id).dataOrNull?.lastProbe)
        assertTrue(messages.isEmpty())
    }

    @Test fun rapidPreferenceClicksCommitInOrderCancelProbeAndNewProbeWaitsForWrites() = runTest {
        val port = Port()
        val cur = state(profile)
        val coordinator = RelayCacheDiagnosticsCoordinator(port, this, cur) {}
        val stopped = CompletableDeferred<Unit>()
        port.probe = { try { awaitCancellation() } finally { stopped.complete(Unit) } }
        coordinator.probe(profile, null)
        runCurrent()
        val firstWrite = CompletableDeferred<Unit>()
        val unblock = CompletableDeferred<Unit>()
        var calls = 0
        port.beforeWrite = {
            if (++calls == 1) {
                firstWrite.complete(Unit)
                unblock.await()
            }
        }
        coordinator.updatePreference(profile, null, RelayCacheHintPref.ENABLED, null)
        coordinator.updatePreference(profile, null, RelayCacheHintPref.DISABLED, null)
        runCurrent()
        assertTrue(stopped.isCompleted && firstWrite.isCompleted)
        assertEquals(1, calls)
        assertTrue(cur.value.relay.cacheProbes.isEmpty())
        var observed: RelayCacheHintPref? = null
        port.probe = {
            observed = port.stored.stickyRoutingPref
            DirectRelayProbeOutcome(false, errorMessage = "finished")
        }
        coordinator.probe(profile, null)
        runCurrent()
        assertNull(observed)
        unblock.complete(Unit)
        runCurrent()
        assertEquals(listOf(RelayCacheHintPref.ENABLED, RelayCacheHintPref.DISABLED), port.writes)
        assertEquals(RelayCacheHintPref.DISABLED, observed)
        assertEquals(port.stored, cur.value.relay.cacheSnapshots.getValue(profile.id).dataOrNull)
    }
}
