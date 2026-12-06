package com.ye.zhijiantheater.data.vault

import com.ye.zhijiantheater.data.persona.*
import com.ye.zhijiantheater.data.backup.VaultBackupManager
import com.ye.zhijiantheater.data.cardforge.*
import com.ye.zhijiantheater.data.cardimport.*
import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.prologue.*
import com.ye.zhijiantheater.data.model.*
import com.ye.zhijiantheater.data.network.GatewayIdentityLogic
import com.ye.zhijiantheater.data.relay.*
import com.ye.zhijiantheater.data.workspace.AppEdition
import com.ye.zhijiantheater.data.workspace.Workspace
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

class VaultRepository(
    private val dao: VaultDao, private val blobs: VaultBlobStore, private val credentials: VaultRelayCredentialStore,
    private val engine: VaultSyncEngine, private val json: Json, private val currentGateway: () -> String,
    private val standalone: StandaloneVaultEngine? = null,
    directRelayClient: DirectRelayClient? = null,
    private val prologueSeeder: LocalPrologueSeeder? = null, private val prologueEngine: ProloguePlaybackEngine? = null,
    private val db: OfflineDb? = null, private val workspace: (() -> Workspace)? = null,
    private val mutationLock: VaultBlobMutationLock = engine.mutationLock,
    private val backupStagingDir: File? = null,
    private val imageRelayStore: VaultImageRelayStore? = null,
    private val directImageClient: DirectImageClient? = null,
    private val onReplaceWorkspace: (String) -> Unit = {},
) : WorkspaceVaultPort, MacVaultSyncPort, RelayCacheDiagnosticsPort {
    val backupManager by lazy {
        val database = requireNotNull(db)
        VaultBackupManager(
            database.vaultBackupDao(), blobs, mutationLock,
            requireNotNull(backupStagingDir), ::invalidateImageIndex,
            personaDao = database.vaultPersonaDao(), episodeDao = database.vaultEpisodeDao(),
            coreDao = database.vaultCoreEventDao(),
            onClearOwnerReplay = { owner ->
                onReplaceWorkspace(owner)
                database.vaultPromptReplayDao().deleteAllForOwner(owner)
            },
        )
    }

    @Synchronized
    fun invalidateImageIndex() {
        index = null
    }

    val characterCardImporter by lazy {
        CharacterCardImporter(requireNotNull(db).vaultM2Dao(), blobs, mutationLock, requireNotNull(workspace))
    }

    val cardForgeEngine: CardForgeEngine by lazy {
        CardForgeEngine(
            stagingRoot = requireNotNull(backupStagingDir).resolveSibling("card-forge"),
            textExecutor = forgeTextExecutor(credentials, relayClient),
            chatExecutor = forgeChatExecutor(credentials, relayClient),
            imageExecutor = forgeImageExecutor(imageRelayStore, imageClient),
            committer = ForgeCardCommitter(characterCardImporter::commit),
            onCommitted = ::invalidateImageIndex,
        )
    }

    val playerPersonaStore by lazy { PlayerPersonaStore(requireNotNull(db), blobs, mutationLock) }
    val playerPersonaEngine by lazy {
        PlayerPersonaEngine(forgeTextExecutor(credentials, relayClient), forgeChatExecutor(credentials, relayClient),
            forgeImageExecutor(imageRelayStore, imageClient), blobs, mutationLock,
            requireNotNull(backupStagingDir).resolveSibling("persona-art"))
    }

    val galleryStore by lazy {
        VaultGalleryStore(requireNotNull(db), blobs, mutationLock, ::invalidateImageIndex)
    }

    private val usagePricingStore by lazy { db?.let { LocalUsagePricingStore(it, json) } }

    private val imageClient by lazy { directImageClient ?: DirectImageClient(json = json) }
    private val sceneGenerator by lazy {
        LocalSceneGenerator(
            db = requireNotNull(db),
            blobs = blobs,
            relayStore = requireNotNull(imageRelayStore) { "本机生图密钥存储未初始化" },
            mutationLock = mutationLock,
            json = json,
            refStagingDir = requireNotNull(backupStagingDir).resolve("scene-refs"),
            invalidateIndex = ::invalidateImageIndex,
            client = imageClient,
            effectiveIdentityResolver = playerPersonaStore::effective,
        )
    }

    suspend fun deleteBook(projectId: String): Boolean {
        val database = requireNotNull(db)
        val owner = activeOwner()
        return mutationLock.withBlobMutation {
            deleteOwnedVaultBook(database, owner, projectId).also { deleted ->
                if (deleted) invalidateImageIndex()
            }
        }
    }

    suspend fun findActiveDraft(projectId: String, sessionId: String) = localEngine().findActiveDraft(projectId, sessionId)
    suspend fun recoverInterruptedDrafts(ownerKey: String) = localEngine().recoverInterruptedDrafts(ownerKey)
    fun continueInterruptedDraft(projectId: String, sessionId: String, requestId: String, modelOverride: String? = null) =
        localEngine().continueInterruptedDraft(projectId, sessionId, requestId, modelOverride)
    fun retryInterruptedDraft(projectId: String, sessionId: String, requestId: String, modelOverride: String? = null) =
        localEngine().retryInterruptedDraft(projectId, sessionId, requestId, modelOverride)
    suspend fun dismissInterruptedDraft(projectId: String, sessionId: String, requestId: String) =
        localEngine().dismissInterruptedDraft(projectId, sessionId, requestId)

    private val relayClient by lazy { directRelayClient ?: DirectRelayClient(json = json) }

    constructor(dao: VaultDao, blobs: VaultBlobStore, credentials: VaultRelayCredentialStore, engine: VaultSyncEngine,
        json: Json, currentGateway: () -> String) : this(dao, blobs, credentials, engine, json, currentGateway, null)

    override suspend fun ensureProloguesSeeded() = requireNotNull(prologueSeeder).ensureSeeded(activeOwner())
    override suspend fun prologueStatus(projectId: String, sessionId: String, hasUsableModel: Boolean) =
        prologueEngine?.status(activeOwner(), projectId, sessionId, hasUsableModel)
    override fun playPrologueChoice(projectId: String, sessionId: String, choiceId: String, requestId: String) =
        requireNotNull(prologueEngine).playChoice(activeOwner(), projectId, sessionId, choiceId, requestId)
    override suspend fun resetPrologueSession(projectId: String) = prologueSeeder?.resetPrologueSession(activeOwner(), projectId) == true
    override suspend fun markPrologueHandedOff(projectId: String, sessionId: String) {
        prologueEngine?.markHandedOff(activeOwner(), projectId, sessionId)
    }
    override suspend fun testAdhocRelay(protocol: String, baseUrl: String, apiKey: String) =
        relayClient.testConnection(DirectRelayProtocol.fromWire(protocol),
            ByokProviderCatalog.validateBaseUrl(baseUrl, AppEdition.requireHttpsRelay).getOrThrow(), apiKey)

    internal val gatewayId get() = currentGateway()
    override suspend fun listUsableRelays() = standalone?.listUsableRelays().orEmpty()
    override suspend fun hasUsableRelays() = standalone?.hasUsableRelays() == true
    override suspend fun readStandaloneTheater(projectId: String, sessionId: String?, source: String?, limit: Int): TheaterResponse? {
        val theater = standalone?.readStandaloneTheater(projectId, sessionId, source, limit) ?: return null
        val imgRelay = safeLocalImageRelayStatus(currentGateway(), theater.imageRelay)
        return theater.copy(imageRelay = imgRelay)
    }
    private fun localEngine() = requireNotNull(standalone) { "本地续写引擎尚未配置" }
    override suspend fun createLocalSession(projectId: String, title: String, model: String, recapText: String) =
        localEngine().createLocalSession(projectId, title, model, recapText)
    override suspend fun updateLocalSession(projectId: String, sessionId: String, title: String?, archived: Boolean?, model: String?) =
        localEngine().updateLocalSession(projectId, sessionId, title, archived, model)
    override suspend fun selectLocalSwipeVariant(projectId: String, sessionId: String, msgId: String, variantId: String) =
        localEngine().selectLocalSwipeVariant(projectId, sessionId, msgId, variantId)
    override suspend fun localRequestStatus(projectId: String, sessionId: String, requestId: String) =
        localEngine().getLocalRequestStatus(projectId, sessionId, requestId)
    override fun cancelLocalStream(sessionId: String) = if (prologueEngine?.cancel(sessionId) == true) GenericOkResponse(true) else localEngine().cancelLocalStream(sessionId)
    override fun streamLocalTurn(projectId: String, sessionId: String, message: String, model: String?, requestId: String?,
        directorNotes: List<String>, mode: String, targetMsgId: String?, targetUserMsgId: String?) =
        localEngine().streamLocalTurn(projectId, sessionId, message, model, requestId, directorNotes, mode, targetMsgId, targetUserMsgId)

    private data class ImageIndex(val gatewayId: String, val hashes: ConcurrentHashMap<Pair<String, String>, String>)
    @Volatile private var index: ImageIndex? = null
    private val syncLock = Mutex()

    override suspend fun readOfflineBootstrap(workspace: Workspace): BootstrapResponse? =
        readOfflineBootstrap(workspace.ownerKey)

    suspend fun readOfflineBootstrap(gatewayId: String): BootstrapResponse? = withContext(Dispatchers.IO) {
        val novels = dao.listOwnedNovels(gatewayId)
        if (novels.isEmpty()) return@withContext null
        val relays = if (Workspace.isLocalOwnerKey(gatewayId)) credentials.listMaskedProfiles(gatewayId) else
            dao.vaultState("vault.relays.$gatewayId")?.let { json.decodeFromString<List<RelayProfile>>(it.json) }.orEmpty()
        VaultReadModelMapper.toOfflineBootstrap(novels, novels.associate { it.bookId to dao.listSessions(it.bookId) },
            novels.associate { it.bookId to dao.listAssets(it.bookId) }, relays, gatewayId)
    }

    override suspend fun readOfflineTheater(projectId: String, sessionId: String?, source: String?, limit: Int): TheaterResponse? =
        withContext(Dispatchers.IO) {
            val owner = currentGateway()
            val novel = dao.findOwnedNovel(projectId, owner) ?: return@withContext null
            val sessions = dao.listSessions(novel.bookId)
            if (!sessionId.isNullOrBlank() && sessions.none {
                    it.sessionId == sessionId && (source.isNullOrBlank() || source == it.source)
                }) return@withContext null
            val base = VaultReadModelMapper.toOfflineTheater(novel, dao.listLoreEntries(novel.bookId), sessions, sessionId, source,
                { dao.listMessages(novel.bookId, it) }, dao.listAssets(novel.bookId), json, limit,
                effectiveIdentity = db?.let { playerPersonaStore.effective(owner, novel) })
            if (Workspace.isLocalOwnerKey(owner) && imageRelayStore != null) {
                base.copy(imageRelay = safeLocalImageRelayStatus(owner, base.imageRelay))
            } else base
        }

    override suspend fun savePhoneReadingAnchor(project: String, localId: String, anchor: ReadingAnchor) =
        dao.savePhoneReadingAnchor(project, localId, currentGateway(), anchor)

    override suspend fun promotedSessionId(projectId: String, localId: String): String? {
        val novel = dao.findOwnedNovel(projectId, currentGateway()) ?: return null
        return dao.promotedSessionId(novel.bookId, localId)
    }

    override suspend fun readOfflineLoreEntry(projectId: String, entryId: String): LoreEntryDetailResponse? {
        val novel = dao.findOwnedNovel(projectId, currentGateway()) ?: return null
        return dao.findLoreEntry(novel.bookId, entryId)?.let { VaultReadModelMapper.toOfflineLoreDetail(novel, it, json) }
    }

    override suspend fun resolveLocalBlobForImagePath(urlOrPath: String): File? {
        PlayerPersonaImagePaths.parseQuery(urlOrPath)?.let { request ->
            val personas = db?.vaultPersonaDao() ?: return null
            return withContext(Dispatchers.IO) {
                val owner = currentGateway()
                val hash = PlayerPersonaImagePaths.authorizedHash(owner, request, personas::findPersona) ?: return@withContext null
                try {
                    blobs.resolveBlobFile(hash)?.takeIf { currentGateway() == owner }
                } catch (invalid: VaultBlobIntegrityException) {
                    null
                }
            }
        }
        val key = VaultReadModelMapper.parseImageQuery(urlOrPath) ?: return null
        return withContext(Dispatchers.IO) {
            val gateway = currentGateway()
            val cache = synchronized(this@VaultRepository) {
                if (syncLock.isLocked) null else index?.takeIf { it.gatewayId == gateway }
                    ?: ImageIndex(gateway, ConcurrentHashMap()).also { index = it }
            }
            val hash = cache?.hashes?.get(key) ?: run {
                val novel = dao.findOwnedNovel(key.first, gateway) ?: return@withContext null
                val asset = dao.findAssetForLegacyFile(key.first, key.second)?.takeIf { it.bookId == novel.bookId }
                    ?: dao.listAssets(novel.bookId).find { it.fileParam == key.second } ?: return@withContext null
                cache?.hashes?.put(key, asset.sha256)
                asset.sha256
            }
            try {
                blobs.resolveBlobFile(hash)?.takeIf { currentGateway() == gateway }
            } catch (invalid: VaultBlobIntegrityException) {
                null
            }
        }
    }

    override suspend fun getSummary(syncing: Boolean): VaultLocalSummary = withContext(Dispatchers.IO) {
        val gateway = currentGateway()
        val stats = blobs.stats()
        val books = dao.listOwnedNovels(gateway).map { dao.inventory(it.bookId, gateway) }
        val pending = books.filter { it.sessions.isNotEmpty() || it.chain.isNotEmpty() }.map {
            VaultPendingBook(it.novel.legacyProjectId.ifBlank { it.novel.bookId }, it.sessions.size, it.chain.size)
        }
        VaultLocalSummary(books.size, stats.fileCount, stats.totalBytes, credentials.count(gateway),
            dao.vaultState("vault.relays.$gateway")?.updatedAt ?: 0L, syncing, pending.sumOf { it.sessions },
            pending.sumOf { it.saves }, books.mapNotNull { it.fork }, pending)
    }

    private fun activeOwner(): String = currentGateway().also { require(it.isNotBlank()) { "尚未选择工作区" } }

    override suspend fun listLocalRelays() = credentials.listMaskedProfiles(activeOwner())

    override suspend fun upsertLocalRelay(id: String?, name: String, protocol: String, baseUrl: String, apiKey: String?,
        defaultModel: String, models: List<String>, reasoningEffort: String, temperature: Double?, maxTokens: Int?,
        enabled: Boolean, systemPromptMode: String) =
        credentials.upsertLocalProfile(activeOwner(), id, name, protocol, baseUrl, apiKey, defaultModel, models,
            reasoningEffort, temperature, maxTokens, enabled, systemPromptMode)

    override suspend fun patchLocalRelay(id: String, reasoningEffort: String?, protocol: String?,
        systemPromptMode: String?) =
        credentials.patchLocalProfile(activeOwner(), id, reasoningEffort, protocol, systemPromptMode)

    override suspend fun deleteLocalRelay(id: String) = credentials.deleteCredential(id, activeOwner())

    override suspend fun testLocalRelay(id: String): DirectRelayTestResult {
        val credential = try {
            credentials.resolveLocalCredential(activeOwner(), id)
        } catch (invalid: VaultCryptoException) {
            return localDecryptionFailure()
        } catch (invalid: IOException) {
            return localDecryptionFailure()
        }
        if (credential == null) {
            val diagnostic = ByokErrorTranslator.translateHttp(401, "", "")
            return DirectRelayTestResult(false, diagnostic = diagnostic, errorMessage = diagnostic.explanation)
        }
        val url = ByokProviderCatalog.validateBaseUrl(credential.profile.baseUrl, AppEdition.requireHttpsRelay)
        val protocol = DirectRelayProtocol.fromWireOrNull(credential.profile.protocol)
        if (url.isFailure || protocol == null) {
            val diagnostic = ByokDiagnostic("请检查接口设置", url.exceptionOrNull()?.message ?: "无法识别接口协议",
                ByokRecoveryAction.OPEN_ADVANCED, "检查接口设置")
            return DirectRelayTestResult(false, diagnostic = diagnostic, errorMessage = diagnostic.explanation)
        }
        return relayClient.testConnection(protocol, url.getOrThrow(), credential.apiKey)
    }

    private fun localDecryptionFailure(): DirectRelayTestResult {
        val diagnostic = ByokDiagnostic("本机密钥库无法解密", "本机安全密钥可能已失效或重置，请删除该配置后重新添加。",
            ByokRecoveryAction.REPASTE_KEY, "重新配置接口")
        return DirectRelayTestResult(false, diagnostic = diagnostic, errorMessage = diagnostic.explanation)
    }

    override val cacheOwnerKey: String get() = currentGateway().trim()

    override suspend fun readRelayCacheSnapshot(target: RelayCacheIdentity): RelayChannelCacheSnapshot {
        require(target.channel.ownerKey == activeOwner()) { "工作区已变化" }
        return relayClient.capabilities.snapshot(target)
    }

    override suspend fun updateRelayCachePreference(
        target: RelayCacheIdentity,
        stickyRoutingPref: RelayCacheHintPref?,
        cacheControlPref: RelayCacheHintPref?,
    ): RelayChannelCacheSnapshot {
        val channel = target.channel
        require(channel.ownerKey == activeOwner()) { "工作区已变化" }
        val credential = credentials.resolveLocalCredential(channel.ownerKey, channel.profileId)
        requireSafeRelayTarget(target.modelId, channel.endpointUrl, credential?.apiKey.orEmpty())
        require(channel.ownerKey == activeOwner()) { "工作区已变化" }
        relayClient.capabilities.setPreferences(channel, stickyRoutingPref, cacheControlPref)
        return relayClient.capabilities.snapshot(target)
    }

    override suspend fun probeLocalRelayCache(profile: RelayProfile, modelOverride: String?, ownerKey: String): DirectRelayProbeOutcome {
        val owner = ownerKey
        if (owner.isBlank()) {
            return DirectRelayProbeOutcome(false, errorMessage = "尚未选择工作区，无法运行体检。")
        }
        if (owner != cacheOwnerKey) return DirectRelayProbeOutcome(false, errorMessage = "工作区已变化")
        val protocol = DirectRelayProtocol.fromWireOrNull(profile.protocol)
            ?: return DirectRelayProbeOutcome(false, errorMessage = "无法识别接入协议")
        val endpoint = DirectRelayCachePolicy.normalizeChannelEndpoint(protocol, profile.baseUrl)
            ?: return DirectRelayProbeOutcome(false, errorMessage = "接口地址为空或无效，请先重新导出密钥至本机。")
        val credential = try {
            credentials.resolveLocalCredential(owner, profile.id)
        } catch (invalid: VaultCryptoException) {
            return DirectRelayProbeOutcome(false, errorMessage = "本机安全密钥无法解密，请删除该配置后重新添加。")
        } catch (invalid: IOException) {
            return DirectRelayProbeOutcome(false, errorMessage = "本机安全密钥读取失败，请重新配置该接口。")
        }
        if (credential == null) {
            return DirectRelayProbeOutcome(
                false,
                errorMessage = "未找到本机直连密钥；请在本机工作区使用，或先导出密钥至本机金库。",
            )
        }
        if (endpoint != DirectRelayCachePolicy.normalizeChannelEndpoint(protocol, credential.profile.baseUrl)) {
            return DirectRelayProbeOutcome(
                false,
                errorMessage = "站点接口地址与本机已存密钥不一致，请先重新同步或导出密钥至本机。",
            )
        }
        val effectiveProfile = credential.profile.copy(
            protocol = protocol.wire,
            systemPromptMode = profile.systemPromptMode.ifBlank { credential.profile.systemPromptMode },
            defaultModel = profile.defaultModel.ifBlank { credential.profile.defaultModel },
            models = profile.models.ifEmpty { credential.profile.models },
        )
        val targetModel = modelOverride?.trim()?.takeIf(String::isNotBlank)
            ?: effectiveProfile.defaultModel.trim().takeIf(String::isNotBlank)
            ?: effectiveProfile.models.firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        if (owner != cacheOwnerKey) return DirectRelayProbeOutcome(false, errorMessage = "工作区已变化")
        return try {
            requireSafeRelayTarget(targetModel, profile.baseUrl, credential.apiKey)
            DirectRelayCacheProbe(relayClient).run(effectiveProfile, credential.apiKey, targetModel, ownerKey = owner)
        } catch (invalid: IOException) {
            DirectRelayProbeOutcome(false, errorMessage = "模型 ID 或接口地址含敏感凭据，请检查中转配置")
        }
    }

    override suspend fun updateLocalTheaterPref(projectId: String, change: TheaterPrefChange): GenericOkResponse {
        if (change is TheaterPrefChange.BackdropImage && db != null) {
            val res = galleryStore.setBackdrop(projectId, activeOwner(), change.filename)
            return GenericOkResponse(res.ok, res.error)
        }
        return GenericOkResponse(dao.updateOwnedPref(projectId, activeOwner(), change, System.currentTimeMillis()))
    }

    override suspend fun importLocalGalleryImage(
        projectId: String,
        openStream: () -> InputStream,
        label: String,
        stagingDir: File,
    ): VaultImportedImageResult = galleryStore.importImage(projectId, activeOwner(), openStream, label, stagingDir)

    override suspend fun setLocalRoleAvatar(
        projectId: String,
        fileOrSceneRef: String,
        isHeroine: Boolean,
    ): VaultMediaUpdateResult = galleryStore.setRoleAvatar(projectId, activeOwner(), fileOrSceneRef, isHeroine)

    override suspend fun renameLocalGalleryImage(
        projectId: String,
        fileOrSceneRef: String,
        newLabel: String,
    ): GenericOkResponse {
        val ok = galleryStore.renameImage(projectId, activeOwner(), fileOrSceneRef, newLabel)
        return GenericOkResponse(ok, if (ok) null else "重命名图片失败")
    }

    override suspend fun deleteLocalGalleryImages(
        projectId: String,
        targets: List<VaultImageTarget>,
    ): VaultDeleteImagesResult = galleryStore.deleteImages(projectId, activeOwner(), targets)

    private suspend fun safeLocalImageRelayStatus(owner: String, fallback: ImageRelayStatus): ImageRelayStatus {
        val store = imageRelayStore ?: return fallback
        return try {
            store.getPublicStatus(owner)
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (err: Exception) {
            com.ye.zhijiantheater.util.TheaterLog.w("VaultRepository", "image_relay_status_read_failed", err)
            fallback
        }
    }

    override suspend fun getLocalImageRelayStatus(): ImageRelayStatus = getLocalImageRelayStatusForOwner(activeOwner())

    suspend fun getLocalImageRelayStatusForOwner(ownerKey: String): ImageRelayStatus =
        safeLocalImageRelayStatus(ownerKey, ImageRelayStatus())

    override suspend fun saveLocalImageRelay(
        protocol: String,
        baseUrl: String,
        apiKey: String,
        model: String,
    ): ImageRelaySaveResponse = saveLocalImageRelayForOwner(activeOwner(), protocol, baseUrl, apiKey, model)

    suspend fun saveLocalImageRelayForOwner(
        ownerKey: String,
        protocol: String,
        baseUrl: String,
        apiKey: String,
        model: String,
    ): ImageRelaySaveResponse {
        val store = imageRelayStore ?: return ImageRelaySaveResponse(false, error = "本机生图存储未初始化")
        return try {
            val status = store.save(ownerKey, protocol, baseUrl, apiKey, model)
            ImageRelaySaveResponse(ok = true, imageRelay = status)
        } catch (err: IllegalArgumentException) {
            ImageRelaySaveResponse(ok = false, error = err.message ?: "保存生图配置失败")
        } catch (err: IOException) {
            ImageRelaySaveResponse(ok = false, error = err.message ?: "写入生图配置失败")
        }
    }

    override suspend fun clearLocalImageRelay(): ImageRelayStatus = clearLocalImageRelayForOwner(activeOwner())

    suspend fun clearLocalImageRelayForOwner(ownerKey: String): ImageRelayStatus =
        imageRelayStore?.clear(ownerKey) ?: ImageRelayStatus()

    override suspend fun testLocalImageRelay(protocol: String, baseUrl: String, apiKey: String): DirectRelayTestResult =
        testLocalImageRelayForOwner(activeOwner(), protocol, baseUrl, apiKey)

    suspend fun testLocalImageRelayForOwner(
        ownerKey: String,
        protocol: String,
        baseUrl: String,
        apiKey: String,
    ): DirectRelayTestResult {
        val proto = LocalImageProtocol.fromWire(protocol)
        val url = DirectImageLogic.validateImageRelayUrl(baseUrl, AppEdition.requireHttpsRelay).getOrElse { err ->
            val msg = err.message ?: "请检查生图接口地址"
            return DirectRelayTestResult(false, errorMessage = msg)
        }
        val key = apiKey.trim().ifBlank {
            val saved = try {
                imageRelayStore?.resolve(ownerKey)
            } catch (err: VaultCryptoException) {
                return localDecryptionFailure()
            } catch (err: IOException) {
                return DirectRelayTestResult(false, errorMessage = "生图配置文件已损坏，请重新填写 API Key")
            }
            if (saved != null && GatewayIdentityLogic.sameOrigin(saved.baseUrl, url)) {
                saved.apiKey
            } else ""
        }
        if (key.isBlank()) {
            return DirectRelayTestResult(false, errorMessage = "请先填写 API Key")
        }
        return imageClient.probeConnection(proto, url, key)
    }

    override suspend fun generateLocalScene(
        projectId: String,
        sessionId: String,
        msgId: String,
        regenerateOfSceneId: String,
        style: String,
        framing: String,
        aspect: String,
        customNote: String,
    ): SceneGenerateResponse = sceneGenerator.generate(
        LocalSceneGenerateParams(
            projectId = projectId,
            ownerKey = activeOwner(),
            sessionId = sessionId,
            msgId = msgId,
            regenerateOfSceneId = regenerateOfSceneId,
            style = style,
            framing = framing,
            aspect = aspect,
            customNote = customNote,
        ),
    )

    override suspend fun updateLocalHighlight(projectId: String, item: HighlightItem, add: Boolean) =
        GenericOkResponse(dao.updateOwnedHighlight(projectId, activeOwner(), item, add, System.currentTimeMillis()))

    suspend fun readLocalUsagePricing(): LocalUsagePricingConfig = withContext(Dispatchers.IO) {
        usagePricingStore?.read(activeOwner()) ?: LocalUsagePricingConfig()
    }

    suspend fun saveLocalUsageRate(modelKey: String?, rate: CustomUsageRate?): LocalUsagePricingConfig =
        withContext(Dispatchers.IO) {
            val store = requireNotNull(usagePricingStore) { "本机费率存储不可用" }
            store.updateRate(activeOwner(), modelKey, rate)
        }

    override suspend fun readLocalUsageLedger(projectId: String, activeSessionId: String, todayStartMs: Long): UsageLedgerResponse =
        withContext(Dispatchers.IO) {
            val owner = activeOwner()
            val rows = if (projectId.isBlank()) dao.listOwnedNovels(owner).flatMap { dao.listAssistantUsageRows(it.bookId) }
                else dao.ownedUsageRows(projectId, owner)
                ?: return@withContext UsageLedgerResponse(projectId = projectId, sessionId = activeSessionId, error = "找不到本地书目")
            val pricing = usagePricingStore?.read(owner) ?: LocalUsagePricingConfig()
            LocalUsageCostLogic.buildLedger(
                projectId,
                activeSessionId,
                rows.map { LocalUsageRow(it.model, it.usageJson, it.tsMs, it.sessionId) },
                todayStartMs,
                json,
                pricing,
            )
        }

    private fun requireCurrentMac(workspace: Workspace.Mac) {
        require(workspace.ownerKey == currentGateway().trim()) { "金库网关身份已变化" }
    }

    suspend fun exportDivergedArchive(id: String) = exportDivergedArchive(Workspace.Mac(currentGateway()), id)
    override suspend fun exportDivergedArchive(workspace: Workspace.Mac, id: String) = withContext(Dispatchers.IO) {
        requireCurrentMac(workspace)
        dao.forkDocument(id, workspace.ownerKey)
    }

    suspend fun refreshBook(bookId: String) = refreshBook(Workspace.Mac(currentGateway()), bookId)
    override suspend fun refreshBook(workspace: Workspace.Mac, bookId: String) = syncLock.withLock {
        requireCurrentMac(workspace)
        invalidateImageIndex()
        engine.refreshBook(bookId)
    }

    suspend fun adoptMacArchiveHead(bookId: String) = adoptMacArchiveHead(Workspace.Mac(currentGateway()), bookId)
    override suspend fun adoptMacArchiveHead(workspace: Workspace.Mac, bookId: String) = syncLock.withLock {
        requireCurrentMac(workspace)
        dao.adoptMacArchiveHead(bookId, workspace.ownerKey)
    }

    suspend fun syncAll(downloadAssets: Boolean = true) = syncAll(Workspace.Mac(currentGateway()), downloadAssets)
    override suspend fun syncAll(workspace: Workspace.Mac, downloadAssets: Boolean) = syncLock.withLock {
        requireCurrentMac(workspace)
        invalidateImageIndex()
        engine.syncAll(downloadAssets)
    }

    suspend fun exportRelayKeysOnce(profileIds: List<String>? = null) =
        exportRelayKeysOnce(Workspace.Mac(currentGateway()), profileIds)

    override suspend fun exportRelayKeysOnce(workspace: Workspace.Mac, profileIds: List<String>?): VaultRelayExportResult {
        requireCurrentMac(workspace)
        return engine.exportRelayKeysOnce(profileIds)
    }
}
