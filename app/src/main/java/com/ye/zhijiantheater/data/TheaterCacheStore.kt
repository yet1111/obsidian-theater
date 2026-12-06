package com.ye.zhijiantheater.data

import com.ye.zhijiantheater.data.workspace.Workspace
import com.ye.zhijiantheater.data.local.CacheDao
import com.ye.zhijiantheater.data.local.ConnectionConfig
import com.ye.zhijiantheater.data.local.CachedPayloadEntity
import com.ye.zhijiantheater.data.local.LocalStateDao
import com.ye.zhijiantheater.data.local.LocalStateEntity
import com.ye.zhijiantheater.data.model.TheaterResponse
import com.ye.zhijiantheater.data.network.VerifiedPairing
import com.ye.zhijiantheater.util.TheaterLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal const val DEFAULT_CACHE_TTL_MS = 30L * 24 * 60 * 60 * 1000L

internal class TheaterCacheStore(
    private val cacheDao: CacheDao,
    private val localDao: LocalStateDao,
    private val json: Json,
    private val ioDispatcher: CoroutineDispatcher,
    private val isLegacySealRequired: suspend () -> Boolean = { false },
    private val clearLegacySealRequired: suspend () -> Unit = {},
) {
    @Volatile private var legacyOwner: String? = null
    private val snapshotWrites = Mutex()

    private companion object {
        const val OWNER_KEY = "legacy_namespace_owner"
        const val SEALED = "__sealed_unclaimed__"
    }

    private suspend fun setOwnerIfAbsent(owner: String): String {
        localDao.putIfAbsent(LocalStateEntity(OWNER_KEY, owner, System.currentTimeMillis()))
        return requireNotNull(localDao.get(OWNER_KEY)).json.also { legacyOwner = it }
    }

    private suspend fun enforcePendingLegacySeal(): Boolean {
        if (!isLegacySealRequired()) return false
        setOwnerIfAbsent(SEALED)
        clearLegacySealRequired()
        return true
    }

    suspend fun commitVerifiedPairing(previous: String, old: ConnectionConfig, candidate: VerifiedPairing,
        commit: suspend (Boolean) -> Unit) {
        val shouldSeal = TheaterCacheLogic.shouldSealLegacy(previous, old, candidate.primaryUrl, candidate.accessKey)
        commit(shouldSeal)
        if (shouldSeal) withContext(NonCancellable) {
            sealLegacyNamespace()
            clearLegacySealRequired()
        }
    }

    suspend fun sealLegacyNamespace() = withContext(ioDispatcher) {
        setOwnerIfAbsent(SEALED)
        Unit
    }

    suspend fun claimLegacyNamespace(gatewayId: String): Boolean = withContext(ioDispatcher) {
        val gw = gatewayId.trim()
        if (Workspace.isLocalOwnerKey(gw) || gw.isEmpty() || gw == SEALED) return@withContext false
        if (enforcePendingLegacySeal()) return@withContext false
        val owner = legacyOwner ?: localDao.get(OWNER_KEY)?.json?.also { legacyOwner = it } ?: run {
            val raw = cacheDao.get("bootstrap")?.json
            val bootstrap = raw?.let { decode(JsonElement.serializer(), it) } as? JsonObject
            val previous = (bootstrap?.get("gatewayId") as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
            if (previous.isNotBlank() && previous != gw) return@withContext false
            setOwnerIfAbsent(gw)
        }
        gw == owner
    }

    private suspend fun unclaimedLegacy(): Boolean =
        !enforcePendingLegacySeal() && legacyOwner == null && localDao.get(OWNER_KEY) == null

    internal suspend fun stateKeys(gatewayId: String, key: String): List<String> {
        if (key == "action_phrases") return listOf(key)
        if (gatewayId.trim().isEmpty() && unclaimedLegacy()) return listOf(key)
        val scoped = TheaterCacheLogic.scopedKey(gatewayId, key)
        return if (claimLegacyNamespace(gatewayId)) listOf(scoped, key) else listOf(scoped)
    }

    suspend fun <T> readState(key: String, serializer: KSerializer<T>, fallback: T, gatewayId: String = ""): T =
        withContext(ioDispatcher) {
            val raw = stateKeys(gatewayId, key).firstNotNullOfOrNull { localDao.get(it)?.json }
            raw?.let { decode(serializer, it) } ?: fallback
        }

    suspend fun <T> writeState(key: String, serializer: KSerializer<T>, value: T, gatewayId: String = "") =
        withContext(ioDispatcher) {
            val scoped = stateKeys(gatewayId, key).first()
            localDao.put(LocalStateEntity(scoped, json.encodeToString(serializer, value), System.currentTimeMillis()))
        }

    suspend fun deleteState(key: String, gatewayId: String = "") = withContext(ioDispatcher) {
        // Delete the owner's fallback first so a removed cursor or send option cannot reappear.
        stateKeys(gatewayId, key).asReversed().forEach { localDao.delete(it) }
    }

    suspend fun <T> read(key: String, serializer: KSerializer<T>, gatewayId: String = ""): T? = withContext(ioDispatcher) {
        try {
            val gw = gatewayId.trim()
            val row = if (gw.isEmpty() && unclaimedLegacy()) {
                cacheDao.get(key)
            } else {
                val owner = claimLegacyNamespace(gw)
                cacheDao.get(TheaterCacheLogic.scopedKey(gw, key)) ?: if (owner) cacheDao.get(key) else null
            }
            row?.let { decode(serializer, it.json) }
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Exception) {
            TheaterLog.w("Cache", "payload_read_failed", err)
            null
        }
    }

    suspend fun <T> load(
        key: String,
        serializer: KSerializer<T>,
        valid: (T) -> Boolean,
        gatewayId: String = "",
        beforeFallback: suspend () -> Unit = {},
        afterWrite: suspend () -> Unit = {},
        beforeCache: suspend () -> T? = { null },
        afterCache: suspend () -> T? = { null },
        online: suspend () -> T,
    ): RepoResult<T> {
        val response = try {
            online().also {
                if (!valid(it)) throw com.ye.zhijiantheater.data.network.GatewayHttpException("网关返回无效数据")
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Exception) {
            if (!TheaterCacheLogic.isOfflineFailure(error)) throw error
            beforeFallback()
            val previous = beforeCache()?.takeIf(valid)?.let { RepoResult<T>(it, RepoSource.Vault, error.message) }
                ?: read(key, serializer, gatewayId)?.takeIf(valid)?.let { RepoResult<T>(it, RepoSource.ResponseCache, error.message) }
                ?: afterCache()?.takeIf(valid)?.let { RepoResult<T>(it, RepoSource.Vault, error.message) }
                ?: throw error
            beforeFallback()
            return previous
        }
        write(key, serializer, response, gatewayId, afterWrite)
        return RepoResult(response)
    }

    suspend fun <T> write(key: String, serializer: KSerializer<T>, value: T, gatewayId: String = "",
        afterWrite: suspend () -> Unit = {}) = withContext(ioDispatcher) {
        bestEffort {
            val gw = gatewayId.trim()
            val target = if (gw.isEmpty() && unclaimedLegacy()) key else {
                claimLegacyNamespace(gw)
                TheaterCacheLogic.scopedKey(gw, key)
            }
            cacheDao.put(CachedPayloadEntity(target, json.encodeToString(serializer, value), System.currentTimeMillis()))
            afterWrite()
        }
    }

    suspend fun writeTheater(response: TheaterResponse, gatewayId: String) = withContext(ioDispatcher) {
        bestEffort {
            snapshotWrites.withLock {
                val project = response.project.id
                val session = response.activeSessionId
                val gw = gatewayId.trim()
                val rawKey = TheaterCacheLogic.stateKey("theater_session", project, session, response.activeSource)
                val useLegacyRaw = gw.isEmpty() && unclaimedLegacy()
                val canonical = if (useLegacyRaw) rawKey else TheaterCacheLogic.scopedKey(gw, rawKey)
                val owner = !useLegacyRaw && claimLegacyNamespace(gw)
                val old = cacheDao.get(canonical) ?: if (owner) cacheDao.get(rawKey) else null
                val merged = TheaterCacheLogic.merge(old?.let { decode(TheaterResponse.serializer(), it.json) }, response)
                val now = System.currentTimeMillis()
                val rows = mutableListOf(CachedPayloadEntity(canonical, json.encodeToString(TheaterResponse.serializer(), merged), now))
                for (alias in listOf("theater:$project", TheaterCacheLogic.stateKey("theater_session_any", project, session))) {
                    val target = if (useLegacyRaw) alias else TheaterCacheLogic.scopedKey(gw, alias)
                    if (target != canonical) rows += CachedPayloadEntity(target, "@ref:$canonical", now)
                }
                cacheDao.putAll(rows)
            }
        }
    }

    internal suspend fun snapshotRow(key: String, canonicalPrefix: String): CachedPayloadEntity? {
        val row = cacheDao.get(key) ?: return null
        if (!row.json.startsWith("@ref:")) return row
        val target = row.json.removePrefix("@ref:")
        return if (target.startsWith(canonicalPrefix)) cacheDao.get(target) else null
    }

    suspend fun readTheater(projectId: String, sessionId: String?, source: String?, gatewayId: String = ""): TheaterResponse? =
        withContext(ioDispatcher) {
            val gw = gatewayId.trim()
            val useLegacyRaw = gw.isEmpty() && unclaimedLegacy()
            val owner = !useLegacyRaw && claimLegacyNamespace(gw)
            val latest = "theater:$projectId"
            val keys = if (sessionId.isNullOrBlank()) listOf(latest) else listOf(
                TheaterCacheLogic.stateKey("theater_session", projectId, sessionId, source.orEmpty()),
                TheaterCacheLogic.stateKey("theater_session_any", projectId, sessionId),
                "theater:$projectId:$source:$sessionId", "theater:$projectId:$sessionId", latest,
            )
            val prefix = TheaterCacheLogic.stateKey("theater_session", projectId) + ":"
            val scopedPrefix = TheaterCacheLogic.scopedKey(gw, prefix)
            suspend fun findSnapshot(candidates: List<String>, canonicalPrefix: String): TheaterResponse? {
                for (key in candidates) {
                    val payload = snapshotRow(key, canonicalPrefix)?.json ?: continue
                    val candidate = decode(TheaterResponse.serializer(), payload) ?: continue
                    if (!candidate.ok || candidate.project.id != projectId) continue
                    if (!sessionId.isNullOrBlank() && candidate.activeSessionId != sessionId) continue
                    if (!source.isNullOrBlank() && candidate.activeSource != source) continue
                    return TheaterCacheLogic.merge(null, candidate)
                }
                return null
            }
            suspend fun lookup(indices: List<String>, canonicalPrefix: String): TheaterResponse? {
                findSnapshot(indices, canonicalPrefix)?.let { return it }
                // An old install may have no session alias. Project latest may also point to another source.
                val matches = when {
                    sessionId.isNullOrBlank() && !source.isNullOrBlank() ->
                        cacheDao.newestKeys(canonicalPrefix, prefixUpperBound(canonicalPrefix), ":${source.length}:$source")
                    !sessionId.isNullOrBlank() && source.isNullOrBlank() -> {
                        val sessionPrefix = "$canonicalPrefix${sessionId.length}:$sessionId:"
                        cacheDao.newestKeys(sessionPrefix, prefixUpperBound(sessionPrefix), "")
                    }
                    else -> return null
                }
                return findSnapshot(matches, canonicalPrefix)
            }
            if (useLegacyRaw) lookup(keys, prefix)
            else lookup(keys.map { TheaterCacheLogic.scopedKey(gw, it) }, scopedPrefix)
                ?: if (owner) lookup(keys, prefix) else null
        }

    suspend fun pruneStaleCache(gatewayId: String = "", nowMs: Long = System.currentTimeMillis(),
        maxAgeMs: Long = DEFAULT_CACHE_TTL_MS) = withContext(ioDispatcher) {
        val cutoff = nowMs - maxAgeMs
        val gw = gatewayId.trim()
        if (gw.isEmpty()) {
            if (!enforcePendingLegacySeal()) cacheDao.pruneLegacyOlderThan(cutoff)
        } else {
            val prefix = TheaterCacheLogic.scopedKey(gw, "")
            cacheDao.pruneOlderThanInRange(cutoff, prefix, prefixUpperBound(prefix), TheaterCacheLogic.scopedKey(gw, "bootstrap"))
            if (!enforcePendingLegacySeal() && localDao.get(OWNER_KEY)?.json == gw) {
                cacheDao.pruneLegacyOlderThan(cutoff)
            }
        }
    }

    private fun <T> decode(serializer: KSerializer<T>, raw: String): T? = try {
        json.decodeFromString(serializer, raw)
    } catch (ce: CancellationException) {
        throw ce
    } catch (err: Exception) {
        TheaterLog.w("Cache", "decode_failed", err)
        null
    }

    private fun prefixUpperBound(prefix: String): String {
        val last = prefix.lastOrNull() ?: return "\uFFFF"
        return prefix.dropLast(1) + (last.code + 1).toChar()
    }

    private suspend fun bestEffort(write: suspend () -> Unit) {
        try {
            write()
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Exception) {
            TheaterLog.w("Cache", "payload_write_failed", err)
        }
    }
}
