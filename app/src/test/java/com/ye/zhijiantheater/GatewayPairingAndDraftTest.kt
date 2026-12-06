package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.*
import com.ye.zhijiantheater.data.local.ConnectionConfig
import com.ye.zhijiantheater.data.model.BootstrapResponse
import com.ye.zhijiantheater.data.model.PingResponse
import com.ye.zhijiantheater.data.network.GatewayHttpException
import com.ye.zhijiantheater.data.network.GatewayIdentityLogic
import com.ye.zhijiantheater.data.network.PairingCoordinator
import com.ye.zhijiantheater.data.network.SavedKeyGatewayMismatchException
import com.ye.zhijiantheater.ui.*
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GatewayPairingAndDraftTest {
    @Test fun reservedGatewayIdentityNeverEntersCommit() = runTest {
        val id = "local:fixture"
        val pairing = PairingCoordinator({ PingResponse(ok = true, app = "zhijian-theater", gatewayId = id) },
            { _, _ -> BootstrapResponse(ok = true, gatewayId = id) }, { _, _ -> fail("unexpected commit") })
        val error = runCatching {
            pairing.pair("https://mac.example", "fixture", aroundCommit = { _, _ -> fail("entered commit") }) { true }
        }.exceptionOrNull()
        assertTrue(error is GatewayHttpException)
        assertEquals("网关身份使用了保留前缀", error?.message)
    }

    @Test fun offlineRetryChecksSavedIdentityBeforeSendingCredentials() = runTest {
        val url = "https://configured.example"
        val config = ConnectionConfig(primaryUrl = url, gatewayId = "a", accessKey = "saved")
        val state = TheaterUiState(connection = ConnectionState(config = config))
        val failed = PairingScreenLogic.afterFailure(state, url, config.accessKey, true, IOException("offline"))
        assertNull(failed.connection.pendingPairKey)
        val retry = PairingFormLogic.initialDraft(config, url, failed.connection.pendingPairKey)
        assertTrue(retry.keyFromSavedConfig)
        var bootstraps = 0
        val pairing = PairingCoordinator({ PingResponse(ok = true, app = "zhijian-theater", gatewayId = "b") },
            { _, _ -> bootstraps++; BootstrapResponse(ok = true, gatewayId = "b") }, { _, _ -> })
        try {
            pairing.pair(url, retry.key, savedGatewayId = config.gatewayId, keyFromSavedConfig = retry.keyFromSavedConfig) { true }
            fail("saved credential reached a foreign gateway")
        } catch (err: SavedKeyGatewayMismatchException) {
            assertEquals("检测到该地址对应另一台 Mac，请重新输入新密钥或扫码", err.message)
            val cleared = PairingScreenLogic.afterFailure(failed, url, retry.key, true, err)
            assertEquals(failed.connection.pairingRevision + 1, cleared.connection.pairingRevision)
            assertEquals("", cleared.connection.pendingPairKey)
            assertEquals(err.message, cleared.errorMessage)
        }
        assertEquals(0, bootstraps)
        for (draft in listOf(retry.withManualKey("typed"), PairingFormLogic.initialDraft(config, url, "scanned"))) {
            assertNotNull(pairing.pair(url, draft.key, config.gatewayId, draft.keyFromSavedConfig) { true })
        }
        assertEquals(2, bootstraps)
    }

    @Test fun savedDraftRestoreFallsBackOnSourceMismatchOrCorruptPayload() {
        val sourceA = listOf("u", "p", "l", "gw-a", "1", "k", "p1")
        val sourceB = listOf("u", "p", "l", "gw-a", "2", "k", "p2")
        val edited = PairingDraft("https://mac-a", "typed", keyFromSavedConfig = false)
        val fallback = PairingDraft("https://mac-a", "fresh", keyFromSavedConfig = true)
        val encoded = PairingFormLogic.encodeSavedDraft(sourceA, edited)
        assertEquals(edited, PairingFormLogic.restoreSavedDraft(sourceA, encoded, fallback))
        assertEquals(fallback, PairingFormLogic.restoreSavedDraft(sourceB, encoded, fallback))
        assertEquals(fallback, PairingFormLogic.restoreSavedDraft(sourceA, encoded.dropLast(1), fallback))
        assertEquals(fallback, PairingFormLogic.restoreSavedDraft(sourceA, encoded.dropLast(1) + "not-bool", fallback))
    }

    @Test fun savedFormCannotBorrowAnotherWindowsNewPin() {
        val b = ConnectionConfig(gatewayId = "b", accessKey = "new")
        assertThrows(SavedKeyGatewayMismatchException::class.java) {
            GatewayIdentityLogic.requireCurrentSavedKey(b, "b", "stale")
        }
        assertThrows(SavedKeyGatewayMismatchException::class.java) {
            GatewayIdentityLogic.requireCurrentSavedKey(b, "a", "new")
        }
        GatewayIdentityLogic.requireCurrentSavedKey(b, "b", "new")
    }

    @Test fun editDuringSuspendedSaveKeepsNewVersionDirty() = runTest {
        val host = Phase2SendOrchestratorTest.Harness(this).host
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val jobs = mutableMapOf<String, Job>()
        val writes = mutableListOf<String>()
        val save: suspend (String, String) -> Unit = { _, text -> writes += text }
        host.updateDraft(save, jobs, "first")
        val flushing = launch {
            host.localWrite {
                host.saveDirtyDraft("p", { _, text ->
                    entered.complete(Unit)
                    release.await()
                    writes += text
                })
            }
        }
        entered.await()
        host.updateDraft(save, jobs, "second")
        release.complete(Unit)
        flushing.join()
        assertTrue(host.hasUnsavedDraft)
        advanceTimeBy(300)
        runCurrent()
        assertEquals(listOf("first", "second"), writes)
        assertFalse(host.hasUnsavedDraft)
    }

    @Test fun cleanWindowNeverRewritesSharedDraftDuringSwitch() = runTest {
        val dao = MemoryDao()
        val cache = TheaterCacheStore(dao.cacheDao, dao.localDao, Json, Dispatchers.Unconfined)
        val registry = GatewayWorkRegistry()
        val actions = Phase2SendOrchestratorTest.Harness(this).host
        val writes = mutableListOf<String>()
        val save: suspend (String, String) -> Unit = { pid, value ->
            cache.writeState(pid, String.serializer(), value, "a")
            writes += value
        }
        val scopes = List(2) { GatewayWorkScope(backgroundScope) }
        val windows = scopes.map { scope ->
            val host = DefaultTheaterCoordinatorHost(scope, actions.state,
                MutableStateFlow("old draft"), actions)
            host.loadedLocalProject = "p"
            host.activeProjectId = "p"
            registry.register(GatewayWorkOwner(scope, {}, {
                host.localWrite { host.saveDirtyDraft("p", save) }
            }, {}))
            host
        }
        try {
            val editor = windows.first()
            val jobs = mutableMapOf<String, Job>()
            editor.updateDraft(save, jobs, "saved edit")
            advanceTimeBy(300)
            runCurrent()
            assertFalse(editor.hasUnsavedDraft)
            registry.switch(BootstrapResponse()) {}
            assertEquals(listOf("saved edit"), writes)
            editor.updateDraft(save, jobs, "pending edit")
            assertTrue(editor.hasUnsavedDraft)
            registry.switch(BootstrapResponse()) {}
            advanceTimeBy(300)
            runCurrent()
            assertEquals(listOf("saved edit", "pending edit"), writes)
            assertEquals("pending edit", cache.readState("p", String.serializer(), "", "a"))
            assertFalse(editor.hasUnsavedDraft)
        } finally {
            scopes.forEach { it.pause().cancel() }
        }
    }
}
