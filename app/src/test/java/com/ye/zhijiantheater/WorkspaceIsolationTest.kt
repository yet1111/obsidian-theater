package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.TheaterCacheStore
import com.ye.zhijiantheater.data.vault.*
import com.ye.zhijiantheater.data.workspace.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WorkspaceIsolationTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun routingAndOwnerNamespaces() {
        val local = Workspace.Local("abc")
        val mac = Workspace.Mac(" abc ")
        assertEquals("local:abc", local.ownerKey)
        assertEquals("abc", mac.ownerKey)
        for (id in listOf("", " ", "local:abc", "x:y"))
            assertThrows(IllegalArgumentException::class.java) { Workspace.Local(id) }
        assertThrows(IllegalArgumentException::class.java) { Workspace.Mac(" local:abc ") }
        fun route(allow: Boolean, key: String, mode: String) =
            WorkspaceRoutingLogic.resolveStartupWorkspace(allow, key, mac.gatewayId, local.id, mode)
        assertEquals(StartupWorkspaceDecision(local, false, true), route(false, "paired", "mac"))
        assertEquals(StartupWorkspaceDecision(mac, false, false), route(true, "paired", "local"))
        assertEquals(StartupWorkspaceDecision(local, false, true), route(true, " ", "local"))
        assertEquals(StartupWorkspaceDecision(Workspace.Mac(""), true, false), route(true, "", ""))
        val holder = WorkspaceHolder(mac)
        holder.set(local)
        assertEquals(local, holder.current.value)
        assertEquals(local.ownerKey, holder.ownerKey())
        val methods = MacVaultSyncPort::class.java.declaredMethods.filterNot { it.isSynthetic }
        assertEquals(setOf("syncAll", "refreshBook", "exportRelayKeysOnce", "exportDivergedArchive", "adoptMacArchiveHead"),
            methods.map { it.name }.toSet())
        assertTrue(methods.all { it.parameterTypes.first() == Workspace.Mac::class.java })
    }

    @Test fun localOwnerNeverReadsOrClaimsLegacyCache() = runBlocking {
        val memory = MemoryDao { error("Unexpected legacy cache access") }
        val store = TheaterCacheStore(memory.cacheDao, memory.localDao, Json, Dispatchers.Unconfined)
        assertFalse(store.claimLegacyNamespace(" local:a "))
    }

    @Test fun macPortRejectsAStaleWorkspaceBeforeCallingRemote() = runBlocking {
        val port: MacVaultSyncPort = standaloneTestVault(temp, ChapterDao(), export = false)
        val stale = Workspace.Mac("other")
        val calls = listOf<suspend () -> Any>({ port.syncAll(stale) }, { port.refreshBook(stale, "p") },
            { port.exportRelayKeysOnce(stale) }, { port.exportDivergedArchive(stale, "p") }, { port.adoptMacArchiveHead(stale, "p") })
        for (call in calls) assertTrue(runCatching { call() }.exceptionOrNull() is IllegalArgumentException)
    }

    @Test fun computedBlobIsPublishedOnlyWhenComplete() {
        val dir = temp.newFolder()
        val store = VaultBlobStore(dir)
        val bytes = "abc".toByteArray()
        val (sha, file) = store.writeBlob(bytes.inputStream(), 3)
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", sha)
        assertEquals(store.resolveBlobFile(sha), file)
        assertThrows(VaultBlobIntegrityException::class.java) { store.writeBlob(bytes.inputStream(), 2) }
        assertEquals(listOf(sha), dir.list().orEmpty().toList())
        assertArrayEquals(bytes, file.readBytes())
    }
}
