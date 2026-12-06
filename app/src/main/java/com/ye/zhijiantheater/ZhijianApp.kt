package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.relay.DirectImageClient
import com.ye.zhijiantheater.data.relay.DirectRelayClient
import com.ye.zhijiantheater.data.relay.FilePromptHmacKeyProvider
import com.ye.zhijiantheater.data.relay.FileRelayCapabilityStore
import android.app.Application
import com.ye.zhijiantheater.data.workspace.*
import com.ye.zhijiantheater.data.prologue.*
import java.io.FileNotFoundException
import com.ye.zhijiantheater.data.vault.*
import com.ye.zhijiantheater.data.network.GatewaySyncClient
import androidx.room.withTransaction
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.ye.zhijiantheater.data.TheaterRepository
import com.ye.zhijiantheater.data.local.AppPreferences
import com.ye.zhijiantheater.data.local.OfflineDb
import com.ye.zhijiantheater.data.network.GatewayClient
import com.ye.zhijiantheater.data.network.MdnsDiscovery
import com.ye.zhijiantheater.data.GatewayWorkRegistry
import com.ye.zhijiantheater.util.TheaterLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

class ZhijianApp : Application(), ImageLoaderFactory {

    val workspaceHolder = WorkspaceHolder(if (AppEdition.isPublicEdition) Workspace.Local("bootstrap") else Workspace.Mac(""))
    private val currentOwnerKey = {
        val workspace = workspaceHolder.current.value
        if (workspace is Workspace.Local) workspace.ownerKey else gatewayClient.pinnedGatewayId.value
    }
    lateinit var prefs: AppPreferences
        private set
    lateinit var offlineDb: OfflineDb
        private set
    lateinit var mdnsDiscovery: MdnsDiscovery
        private set
    lateinit var gatewayClient: GatewayClient
        private set
    lateinit var repository: TheaterRepository
        private set

    lateinit var vaultRepository: VaultRepository
        private set

    internal var episodeMemory: EpisodeMemoryEngine? = null
        private set

    val blobMutationLock = VaultBlobMutationLock()
    internal val gatewayWork = GatewayWorkRegistry()
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        val diagnostics = filesDir.resolve("diagnostics")
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                // Cold-start failures can precede the asynchronous history load.
                try { TheaterLog.attachDiskSink(diagnostics) } finally { TheaterLog.recordUncaughtCrashSync(error) }
            } finally {
                previousHandler?.uncaughtException(thread, error)
            }
        }
        prefs = AppPreferences(this)
        offlineDb = OfflineDb.get(this)
        mdnsDiscovery = MdnsDiscovery(this)
        gatewayClient = GatewayClient(prefs)
        val vaultBlobStore = VaultBlobStore(this)
        val vaultCodec = VaultAesGcmCodec(AndroidKeyStoreSecretKeyProvider())
        val vaultCredentialStore = VaultRelayCredentialStore(filesDir.resolve("vault/relay_secrets.enc.json"),
            vaultCodec, gatewayClient.json)
        val imageRelayStore = VaultImageRelayStore(filesDir.resolve("vault/image_relay.enc.json"),
            vaultCodec, gatewayClient.json)
        val dao = offlineDb.vaultDao()
        val promptReplayDao = offlineDb.vaultPromptReplayDao()
        val drafts = offlineDb.vaultM2Dao()
        val txRunner = VaultTransactionRunner { block -> offlineDb.withTransaction { block() } }
        val syncStore = RoomVaultStore(dao, promptReplayDao, txRunner, drafts)
        val engine = VaultSyncEngine(GatewaySyncClient(gatewayClient), syncStore, vaultBlobStore,
            vaultCredentialStore, gatewayClient.json, blobMutationLock)
        val relayCapabilities = FileRelayCapabilityStore(
            filesDir.resolve("vault/relay_cache_caps.json"), gatewayClient.json,
        )
        val hmacKeys = FilePromptHmacKeyProvider(filesDir.resolve("vault/prompt_diag_hmac.key"))
        val directRelayClient = DirectRelayClient(json = gatewayClient.json, capabilities = relayCapabilities, keyProvider = hmacKeys)
        val directImageClient = DirectImageClient(json = gatewayClient.json)
        val cacheTelemetry = PromptCacheTelemetry(
            keyProvider = hmacKeys,
            traceStoreFile = filesDir.resolve("vault/prompt_prefix_traces.json"),
            json = gatewayClient.json,
        )
        episodeMemory = EpisodeMemoryEngine.localVault {
            EpisodeMemoryEngine(offlineDb.vaultEpisodeDao(), dao, promptReplayDao, txRunner,
                workspaceHolder, appScope, vaultCredentialStore, directRelayClient, offlineDb.vaultCoreEventDao()) {
                prefs.current().memoryModelOverride
            }
        }
        val standaloneEngine = StandaloneVaultEngine(
            RoomStandaloneVaultStore(dao, gatewayClient.json),
            vaultCredentialStore, directRelayClient, gatewayClient.json,
            currentGateway = currentOwnerKey, drafts = drafts, promptReplay = promptReplayDao, txRunner = txRunner,
            cacheTelemetry = cacheTelemetry, memory = episodeMemory,
            effectiveIdentityResolver = { owner, novel -> vaultRepository.playerPersonaStore.effective(owner, novel) },
        )
        vaultRepository = VaultRepository(dao, vaultBlobStore, vaultCredentialStore, engine, gatewayClient.json,
            currentOwnerKey, standaloneEngine, directRelayClient,
            LocalPrologueSeeder(dao, vaultBlobStore, gatewayClient.json, { path ->
                try { assets.open(path) } catch (missing: FileNotFoundException) { null }
            }, mutationLock = blobMutationLock), ProloguePlaybackEngine(dao, gatewayClient.json, currentOwnerKey),
            db = offlineDb, workspace = { workspaceHolder.current.value }, mutationLock = blobMutationLock,
            backupStagingDir = cacheDir.resolve("vault-backup-staging"),
            imageRelayStore = imageRelayStore, directImageClient = directImageClient, onReplaceWorkspace = workspaceHolder::invalidate)
        launchStartup("backup_staging_cleanup_failed") {
            cacheDir.resolve("vault-backup-staging").deleteRecursively()
            cacheDir.resolve("vault-backup-export").deleteRecursively()
        }
        launchStartup("persona_art_cleanup_failed") { vaultRepository.playerPersonaEngine.cleanupStaleImages() }
        launchStartup("card_forge_staging_cleanup_failed") { vaultRepository.cardForgeEngine.cleanupAllStaleStaging() }
        launchStartup("draft_recovery_failed") {
            offlineDb.vaultM2Dao().streamingOwners().forEach { vaultRepository.recoverInterruptedDrafts(it) }
        }
        repository = TheaterRepository(gatewayClient, offlineDb, prefs, vault = vaultRepository, workspaceHolder = workspaceHolder)
        if (AppEdition.allowMacGateway) launchStartup("credential_sync_failed") {
            val cfg = prefs.current()
            if (cfg.activeWorkspaceMode == "local" && cfg.accessKey.isBlank()) return@launchStartup
            gatewayClient.syncCredentialsFromPrefs()
            repository.claimLegacyNamespace()
        }
        launchStartup("diagnostic_attach_failed") { TheaterLog.attachDiskSink(diagnostics) }
    }

    private fun launchStartup(event: String, task: suspend () -> Unit) {
        appScope.launch {
            try {
                task()
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                TheaterLog.w("Startup", event, err)
            }
        }
    }

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .okHttpClient { gatewayClient.httpClient }
            .components {
                add(VaultImageInterceptor(currentOwnerKey, vaultRepository::resolveLocalBlobForImagePath))
                add(GatewayImageCacheInterceptor(currentOwnerKey, gatewayClient::isPinnedImageOrigin))
            }
            .respectCacheHeaders(false)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.25)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("zhijian_image_cache"))
                    .maxSizeBytes(120L * 1024 * 1024)
                    .build()
            }
            .crossfade(180)
            .build()
    }

    companion object {
        val isAppForeground = AtomicBoolean(false)
    }
}
