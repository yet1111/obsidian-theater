package com.ye.zhijiantheater.data.vault

import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.model.*
import com.ye.zhijiantheater.data.network.GatewayAuthException
import com.ye.zhijiantheater.data.network.GatewayHttpException
import com.ye.zhijiantheater.data.savecore.SaveCore
import com.ye.zhijiantheater.util.TheaterLog
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

data class SyncBundleQuery(
    val bookId: String, val sinceArchiveRev: String?, val sinceGeminiSha256: String?,
    val sinceAgentsSha256: String?, val sinceLoreManifestHash: String?, val loreIds: List<String>, val sessionIds: List<String>,
)

interface VaultSyncPort {
    suspend fun pushBook(request: SyncPushRequest): SyncPushResponse = throw UnsupportedOperationException("pushBook not configured")
    fun currentGatewayId(): String
    suspend fun fetchManifest(bookId: String? = null, projectId: String? = null): SyncManifestResponse
    suspend fun fetchBundle(request: SyncBundleQuery): SyncBundleResponse
    suspend fun downloadAssetBlob(downloadPath: String, expectedSha256: String, writeBlob: (String, InputStream) -> File): File
    suspend fun prepareRelayExport(profileIds: List<String>? = null): RelayExportPrepareResponse
    suspend fun claimRelayExport(exportToken: String, confirmPhrase: String): RelayExportClaimResponse
}

data class VaultCommitResult(val diverged: Boolean, val promotedSessions: List<VaultSessionPromotion> = emptyList())

interface VaultStorePort {
    suspend fun ownedBooks(gatewayId: String): List<String> = emptyList()
    suspend fun pushRequests(id: String, gatewayId: String): List<SyncPushRequest> = emptyList()
    suspend fun sessionRequests(id: String, gatewayId: String) =
        pushRequests(id, gatewayId).filter { it.sessions.isNotEmpty() }.map { it.copy(archive = null) }
    suspend fun archiveRequests(id: String, gatewayId: String) =
        pushRequests(id, gatewayId).filter { it.archive != null }.map { it.copy(sessions = emptyList()) }
    suspend fun acknowledge(request: SyncPushRequest, response: SyncPushResponse, gatewayId: String) = Unit
    suspend fun awaitingPull(id: String): List<String> = emptyList()
    suspend fun commitWithPromotions(id: String, book: VaultBookWrite?, assets: List<VaultAssetEntity>,
        retainedSessions: Set<String>, gatewayId: String) = VaultCommitResult(commit(id, book, assets, retainedSessions, gatewayId))
    suspend fun novel(id: String, gatewayId: String): VaultNovelEntity?
    suspend fun lore(id: String): List<VaultLoreEntryEntity>
    suspend fun sessions(id: String): List<VaultSessionEntity>
    suspend fun assets(id: String): List<VaultAssetEntity>
    suspend fun commit(id: String, book: VaultBookWrite?, assets: List<VaultAssetEntity>,
        retainedSessions: Set<String>, gatewayId: String): Boolean
    suspend fun markReady(asset: VaultAssetEntity)
    suspend fun referencedSha256s(): Set<String>
    suspend fun recordManifest(manifest: SyncManifestResponse)
}

data class VaultSyncReport(val syncedBooks: Int, val skippedBooks: Int, val failedBooks: List<String>,
    val downloadedAssets: Int, val failedAssets: Int, val prunedBlobs: Int, val divergedArchiveBooks: List<String> = emptyList(),
    val promotedSessions: List<VaultSessionPromotion> = emptyList())
data class VaultRelayExportResult(val count: Int, val profiles: List<RelayProfile>)

class VaultSyncEngine(
    private val remote: VaultSyncPort, private val store: VaultStorePort, private val blobStore: VaultBlobStore,
    private val credentialStore: VaultRelayCredentialStore, private val json: Json,
    internal val mutationLock: VaultBlobMutationLock = VaultBlobMutationLock(),
) {
    private val mutex = Mutex()

    suspend fun syncAll(downloadAssets: Boolean = true) = synchronize(downloadAssets, bookId = null)

    suspend fun refreshBook(bookId: String) = synchronize(downloadAssets = false, bookId = bookId)

    private suspend fun synchronize(downloadAssets: Boolean, bookId: String?): VaultSyncReport = withContext(Dispatchers.IO) {
        mutex.withLock {
            val gatewayId = remote.currentGatewayId()
            val errors = linkedSetOf<String>()
            val diverged = linkedSetOf<String>()
            val promoted = mutableListOf<VaultSessionPromotion>()
            if (bookId == null) pushBeforePull(gatewayId, errors, diverged)
            val manifest = remote.fetchManifest(bookId)
            if (bookId != null) require(manifest.books.singleOrNull()?.bookId == bookId)
            require(manifest.gatewayId == gatewayId && remote.currentGatewayId() == gatewayId) { "金库网关身份已变化" }
            require(manifest.ok && manifest.schemaVersion == 1 && manifest.gatewayId.isNotBlank()) { "无效的金库清单" }
            var synced = 0
            var skipped = manifest.skippedBooks.size
            var downloaded = 0
            var failed = 0
            for (book in manifest.books) {
                try {
                    val old = store.novel(book.bookId, manifest.gatewayId)
                    val initial = VaultReadModelMapper.computeBookDelta(book, old, store.lore(book.bookId),
                        store.sessions(book.bookId)) { hash ->
                        try { blobStore.hasBlob(hash) } catch (invalid: VaultBlobIntegrityException) { false }
                    }
                    val awaiting = store.awaitingPull(book.bookId).intersect(book.sessions.filter { it.source == "app" }.map { it.sessionId }.toSet())
                    val delta = if (awaiting.isEmpty() && bookId == null) initial else initial.copy(needsBundle = true,
                        changedSessionIds = (initial.changedSessionIds + awaiting).distinct())
                    val missingKeys = delta.missingAssets.mapTo(hashSetOf()) { it.assetKey }
                    val assets = book.assets.map { it.entity(book.bookId, it.assetKey !in missingKeys) }
                    val inventoryChanged = assets.associateBy { it.assetKey } != store.assets(book.bookId).associateBy { it.assetKey }
                    if (delta.isNoOp && !inventoryChanged) {
                        skipped++
                        continue
                    }
                    val write = if (delta.needsBundle) buildBookWrite(book, old, fetchBook(manifest.gatewayId, book, delta), json) else null
                    val committedAssets = if (write != null || inventoryChanged || delta.removedSessionIds.isNotEmpty()) {
                        val retained = book.sessions.mapTo(hashSetOf()) { it.sessionId }
                        mutationLock.withBlobMutation {
                            val verified = book.assets.map {
                                val ready = try {
                                    blobStore.hasBlob(it.sha256)
                                } catch (invalid: VaultBlobIntegrityException) {
                                    false
                                }
                                it.entity(book.bookId, ready)
                            }
                            val commit = store.commitWithPromotions(book.bookId, write, verified, retained, manifest.gatewayId)
                            if (commit.diverged) diverged.add(book.bookId)
                            promoted += commit.promotedSessions
                            verified
                        }
                    } else assets
                    synced++
                    if (downloadAssets) for (asset in committedAssets.filterNot { it.localReady }) {
                        try {
                            if (!blobStore.hasBlob(asset.sha256)) {
                                remote.downloadAssetBlob(asset.downloadPath, asset.sha256, blobStore::writeVerifiedBlob)
                                downloaded++
                            }
                            val marked = mutationLock.withBlobMutation {
                                if (blobStore.hasBlob(asset.sha256)) {
                                    store.markReady(asset)
                                    true
                                } else false
                            }
                            if (!marked) {
                                remote.downloadAssetBlob(asset.downloadPath, asset.sha256, blobStore::writeVerifiedBlob)
                                downloaded++
                                mutationLock.withBlobMutation {
                                    if (blobStore.hasBlob(asset.sha256)) store.markReady(asset)
                                }
                            }
                        } catch (cancel: CancellationException) { throw cancel }
                        catch (auth: GatewayAuthException) { throw auth }
                        catch (error: Exception) {
                            TheaterLog.w("Vault", "asset_sync_failed", error)
                            failed++
                        }
                    }
                } catch (cancel: CancellationException) { throw cancel }
                catch (auth: GatewayAuthException) { throw auth }
                catch (error: Exception) {
                    TheaterLog.w("Vault", "book_sync_failed", error)
                    errors.add(book.bookId)
                }
            }
            if (bookId == null) store.recordManifest(manifest)
            val pruned = if (bookId == null) mutationLock.withBlobMutation {
                blobStore.pruneUnreferenced(store.referencedSha256s())
            } else 0
            VaultSyncReport(synced, skipped, errors.toList(), downloaded, failed, pruned, diverged.toList(), promoted)
        }
    }

    private suspend fun pushBeforePull(gatewayId: String, errors: MutableSet<String>, diverged: MutableSet<String>) {
        for (id in store.ownedBooks(gatewayId)) {
            for (prepare in listOf(store::sessionRequests, store::archiveRequests)) {
                try {
                    val requests = prepare(id, gatewayId)
                    var savedForkId = ""
                    for ((index, request) in requests.withIndex()) {
                        if (savedForkId.isNotEmpty() && index != requests.lastIndex) continue
                        require(remote.currentGatewayId() == gatewayId)
                        val response = remote.pushBook(request)
                        require(remote.currentGatewayId() == gatewayId)
                        store.acknowledge(request, response, gatewayId)
                        response.archive?.takeIf { it.status == "DIVERGED" }?.let {
                            diverged.add(id)
                            savedForkId = it.forkId
                        }
                    }
                } catch (cancel: CancellationException) { throw cancel }
                catch (auth: GatewayAuthException) { throw auth }
                catch (missing: UnsupportedOperationException) {
                    if (missing.message == "pushBook not configured") return
                    errors.add(id)
                } catch (failure: Exception) { errors.add(id) }
            }
        }
    }

    private suspend fun fetchBook(gatewayId: String, book: SyncManifestBook, delta: VaultBookSyncDelta): SyncBundleResponse {
        val lorePages = delta.changedLoreIds.chunked(200)
        val sessionPages = delta.changedSessionIds.chunked(8)
        val lore = mutableListOf<SyncBundleLoreEntry>()
        val sessions = mutableListOf<SyncBundleSessionItem>()
        val loreIndex = book.loreEntries.associateBy { it.entryId }
        val sessionIndex = book.sessions.associateBy { it.sessionId }
        var first: SyncBundleResponse? = null
        repeat(maxOf(1, lorePages.size, sessionPages.size)) { i ->
            val query = SyncBundleQuery(book.bookId, first?.archive?.rev ?: delta.sinceArchiveRev,
                first?.gemini?.sha256 ?: delta.sinceGeminiSha256, first?.agents?.sha256 ?: delta.sinceAgentsSha256,
                delta.sinceLoreManifestHash, lorePages.getOrNull(i).orEmpty(), sessionPages.getOrNull(i).orEmpty())
            val part = remote.fetchBundle(query)
            require(part.ok && part.schemaVersion == 1 && part.bookId == book.bookId && part.gatewayId == gatewayId &&
                part.legacyProjectId == book.legacyProjectId && part.archive.rev == book.archiveRev &&
                part.gemini.sha256 == book.geminiSha256 && part.agents.sha256 == book.agentsSha256 &&
                part.lore.manifestHash == book.loreManifestHash && part.novel.lastUpdatedMs == book.lastUpdatedMs) { "同步清单已变化" }
            if (!part.archive.unchanged) {
                require(part.archive.files.isNotEmpty() && SaveCore.canonicalRev(part.archive.files) == part.archive.rev) { "存档修订校验失败" }
            } else require(part.archive.rev == query.sinceArchiveRev)
            for ((blob, since) in listOf(part.gemini to query.sinceGeminiSha256, part.agents to query.sinceAgentsSha256)) {
                require(blob.sha256.isEmpty() || if (blob.unchanged) blob.sha256 == since else blob.content != null)
            }
            val returnedSessionIds = part.sessions.items.map { it.sessionId }.toSet()
            require(part.lore.entries.map { it.entryId }.toSet() == query.loreIds.toSet() &&
                returnedSessionIds.all { it in query.sessionIds } &&
                query.sessionIds.all { it in returnedSessionIds || sessionIndex.getValue(it).source == "desktop" }) { "同步批次不完整" }
            require(part.lore.entries.all { val row = loreIndex.getValue(it.entryId)
                row.contentSha256 == it.contentSha256 && row.metaSha256 == it.metaSha256 } &&
                part.sessions.items.all { sessionIndex.getValue(it.sessionId).contentSha256 == it.contentSha256 }) { "同步批次已变化" }
            if (first == null) first = part
            lore.addAll(part.lore.entries)
            sessions.addAll(part.sessions.items)
        }
        val result = requireNotNull(first)
        return result.copy(lore = result.lore.copy(entries = lore), sessions = result.sessions.copy(items = sessions))
    }

    suspend fun exportRelayKeysOnce(profileIds: List<String>? = null): VaultRelayExportResult {
        val startGatewayId = remote.currentGatewayId()
        if (startGatewayId.isBlank()) throw GatewayHttpException("金库网关身份不匹配")
        val prepare = remote.prepareRelayExport(profileIds)
        if (prepare.gatewayId != startGatewayId || remote.currentGatewayId() != startGatewayId) {
            throw GatewayHttpException("金库网关身份不匹配")
        }
        require(prepare.ok && prepare.exportToken.isNotBlank() && prepare.confirmPhrase == "EXPORT_RELAY_KEYS_ONCE")
        val claim = remote.claimRelayExport(prepare.exportToken, prepare.confirmPhrase)
        if (claim.gatewayId != startGatewayId || remote.currentGatewayId() != startGatewayId) {
            throw GatewayHttpException("金库网关身份不匹配")
        }
        val ids = claim.credentials.map { it.id }.toSet()
        require(claim.ok && claim.oneTime && ids == prepare.profiles.map { it.id }.toSet() &&
            (profileIds == null || ids.all { it in profileIds })) { "密钥导出响应无效" }
        credentialStore.saveExportedCredentials(claim.credentials, startGatewayId)
        return VaultRelayExportResult(ids.size, credentialStore.listMaskedProfiles(startGatewayId).filter { it.id in ids })
    }
}
