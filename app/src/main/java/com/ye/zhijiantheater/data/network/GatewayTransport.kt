package com.ye.zhijiantheater.data.network

import com.ye.zhijiantheater.util.TheaterLog
import com.ye.zhijiantheater.data.local.AppPreferences
import com.ye.zhijiantheater.data.local.ConnectionConfig
import com.ye.zhijiantheater.data.model.PingResponse
import com.ye.zhijiantheater.data.model.BootstrapResponse
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.ConnectException
import java.net.UnknownHostException
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.TimeUnit

enum class TransportMode {
    USB,
    WIFI,
    OFFLINE,
}

private data class AuthSnapshot(
    val accessKey: String,
    val trustedOrigins: Set<String>,
    val imageGatewayId: String = "",
    val imageOrigins: Set<String> = emptySet(),
    val identityGeneration: Long = 0L,
)

internal data class ImageGatewayRequest(val gatewayId: String, val sharedOrigin: Boolean)

private fun AuthSnapshot.accepts(image: ImageGatewayRequest, origin: String): Boolean {
    if (image.gatewayId != imageGatewayId) return false
    if (image.sharedOrigin) return origin in imageOrigins
    return origin != "http://127.0.0.1:8788" || imageGatewayId.isEmpty() || origin in imageOrigins
}

internal class RequestAttempt(val headersStarted: AtomicBoolean = AtomicBoolean(false))

internal interface GatewayConnectionPreferences {
    suspend fun current(): ConnectionConfig
    suspend fun saveConnection(primaryUrl: String, lanUrl: String, accessKey: String, gatewayId: String, legacySealRequired: Boolean = false)
    suspend fun setGatewayId(gatewayId: String)
    suspend fun updateLanUrl(lanUrl: String)
}

private class AppGatewayConnectionPreferences(private val prefs: AppPreferences) : GatewayConnectionPreferences {
    override suspend fun current() = prefs.current()
    override suspend fun saveConnection(primaryUrl: String, lanUrl: String, accessKey: String, gatewayId: String, legacySealRequired: Boolean) =
        prefs.saveConnection(primaryUrl, lanUrl, accessKey, gatewayId, legacySealRequired)
    override suspend fun setGatewayId(gatewayId: String) = prefs.setGatewayId(gatewayId)
    override suspend fun updateLanUrl(lanUrl: String) = prefs.updateLanUrl(lanUrl)
}

internal class GatewayTransport(private val prefs: GatewayConnectionPreferences) {
    constructor(prefs: AppPreferences) : this(AppGatewayConnectionPreferences(prefs))

    val json: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    @Volatile
    var lastMdnsUrl: String? = null
    private val connectionMutex = Mutex()
    private var lastProbeFinishedNs = 0L
    private var lastProbeError: Exception? = null

    val mediaTypeJson = "application/json; charset=utf-8".toMediaType()

    /**
     * Single immutable credential snapshot: interceptor reads it atomically so key & trusted origin
     * set can never drift or cross-contaminate during concurrent updates.
     */
    @Volatile
    private var authSnapshot = AuthSnapshot(
        accessKey = "",
        trustedOrigins = setOf("http://127.0.0.1:8788"),
    )

    private val _pinnedGatewayId = MutableStateFlow("")
    val pinnedGatewayId: StateFlow<String> = _pinnedGatewayId.asStateFlow()

    private val _activeBaseUrl = MutableStateFlow("http://127.0.0.1:8788")
    val activeBaseUrl: StateFlow<String> = _activeBaseUrl.asStateFlow()

    private val _transportMode = MutableStateFlow(TransportMode.OFFLINE)
    val transportMode: StateFlow<TransportMode> = _transportMode.asStateFlow()

    /**
     * Strictly unauthenticated probe client for `/__app_api/ping`.
     * Never attaches credentials and never follows redirects.
     */
    private val publicProbeClientQuick: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(1200, TimeUnit.MILLISECONDS)
        .readTimeout(1500, TimeUnit.MILLISECONDS)
        .callTimeout(2000, TimeUnit.MILLISECONDS)
        .build()

    private val publicProbeClientNormal: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(3500, TimeUnit.MILLISECONDS)
        .readTimeout(4500, TimeUnit.MILLISECONDS)
        .callTimeout(6000, TimeUnit.MILLISECONDS)
        .build()

    /** Isolated pairing bootstrap client: no auth interceptor, no redirects, generous model-refresh timeout. */
    private val pairingBootstrapClient: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .build()

    /**
     * Authenticated client used for REST API & Coil image loading.
     * Redirects disabled so custom auth headers cannot leak across origins.
     */
    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .retryOnConnectionFailure(false)
        .eventListenerFactory { _ ->
            object : EventListener() {
                override fun requestHeadersStart(call: Call) {
                    call.request().tag(RequestAttempt::class.java)?.headersStarted?.set(true)
                }
            }
        }
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val orig = chain.request()
            val snap = authSnapshot
            val origin = canonicalOrigin(orig.url)
            val image = orig.tag(ImageGatewayRequest::class.java)
            if (image != null && !snap.accepts(image, origin)) throw IOException("图片网关已切换")
            val authAllowed = if (image != null && snap.imageGatewayId.isNotEmpty()) {
                origin in snap.imageOrigins
            } else {
                origin in snap.trustedOrigins
            }
            val req = if (snap.accessKey.isNotBlank() && authAllowed) {
                orig.newBuilder()
                    .header("Authorization", "Bearer ${snap.accessKey}")
                    .header("X-Agy-App-Key", snap.accessKey)
                    .build()
            } else {
                orig
            }
            chain.proceed(req).also { response ->
                val latest = authSnapshot
                if (image != null && (latest.identityGeneration != snap.identityGeneration || !latest.accepts(image, origin))) {
                    response.close()
                    throw IOException("图片网关已切换")
                }
            }
        }
        .build()

    private val idempotentGetClient: OkHttpClient = httpClient.newBuilder()
        .retryOnConnectionFailure(true)
        .build()

    private val longActionClient: OkHttpClient = httpClient.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(185, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    // Gateway emits SSE `: keepalive` every 15s (chat) / 20s (bus); 55s readTimeout reliably
    // detects silent half-open TCP drops without cutting legitimate long thinking turns!
    private val sseClient: OkHttpClient = httpClient.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(55, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    private fun canonicalOrigin(url: HttpUrl): String =
        "${url.scheme.lowercase()}://${url.host.lowercase()}:${url.port}"

    fun canonicalOriginOf(baseUrl: String): String? = GatewayIdentityLogic.canonicalOrigin(baseUrl)

    suspend fun syncCredentialsFromPrefs() = connectionMutex.withLock {
        syncCredentialsLocked()
    }

    private suspend fun syncCredentialsLocked() {
        val cfg = prefs.current()
        _pinnedGatewayId.value = cfg.gatewayId.trim()
        replaceAuthSnapshot(cfg.primaryUrl, cfg.lanUrl, cfg.accessKey, cfg.gatewayId)
    }

    private fun replaceAuthSnapshot(baseUrl: String, lanUrl: String, accessKey: String, gatewayId: String) {
        val configured = listOfNotNull(canonicalOriginOf(baseUrl), canonicalOriginOf(lanUrl)).toSet()
        val gw = gatewayId.trim()
        val old = authSnapshot
        val active = canonicalOriginOf(_activeBaseUrl.value)
        val imageOrigins = if (gw.isNotEmpty() && old.imageGatewayId == gw && active != null && active in old.imageOrigins)
            configured + active else configured
        val generation = if (old.imageGatewayId == gw) old.identityGeneration else old.identityGeneration + 1
        authSnapshot = AuthSnapshot(accessKey.trim(), configured + "http://127.0.0.1:8788", gw, imageOrigins, generation)
        lastProbeFinishedNs = 0L
        lastProbeError = null
    }

    private fun installCredentials(baseUrl: String, lanUrl: String, accessKey: String, gatewayId: String = "") {
        replaceAuthSnapshot(baseUrl, lanUrl, accessKey, gatewayId)
        val clean = baseUrl.trim().trimEnd('/')
        if (clean.isNotBlank()) _activeBaseUrl.value = clean
    }

    suspend fun updateRuntimeCredentials(baseUrl: String, lanUrl: String, accessKey: String) =
        connectionMutex.withLock {
            installCredentials(baseUrl, lanUrl, accessKey)
        }

    suspend fun commitPairing(pairing: VerifiedPairing, legacySealRequired: Boolean = false, isCurrent: () -> Boolean = { true }) = connectionMutex.withLock {
        if (!isCurrent()) throw CancellationException("配对请求已过期")
        // Once disk commits, install its matching runtime snapshot before releasing the lock.
        withContext(NonCancellable) {
            prefs.saveConnection(pairing.primaryUrl, pairing.lanUrl, pairing.accessKey, pairing.gatewayId, legacySealRequired)
            installCredentials(pairing.primaryUrl, pairing.lanUrl, pairing.accessKey, pairing.gatewayId)
            _pinnedGatewayId.value = pairing.gatewayId.trim()
            TheaterLog.i("Gateway", "pairing_committed")
            lastMdnsUrl = null
            changeMode(if (GatewayIdentityLogic.isLoopback(pairing.primaryUrl)) TransportMode.USB else TransportMode.WIFI)
        }
    }

    private fun changeMode(mode: TransportMode) {
        if (_transportMode.value != mode) {
            _transportMode.value = mode
            TheaterLog.i("Gateway", "transport_changed", mapOf("status" to mode.name))
        }
    }

    /** Upgrade only a previously configured origin; discovery never establishes trust. */
    suspend fun migrateLegacyIdentity(usbPort: Int = 8788) = connectionMutex.withLock {
        val cfg = prefs.current()
        _pinnedGatewayId.value = cfg.gatewayId.trim()
        if (cfg.accessKey.isBlank() || cfg.gatewayId.isNotBlank()) return@withLock
        val trusted = listOf(cfg.primaryUrl, cfg.lanUrl, "http://127.0.0.1:$usbPort")
        for (candidate in trusted.filter(String::isNotBlank).distinct()) {
            val ping = probe(candidate, quick = true).getOrNull() ?: continue
            if (!GatewayIdentityLogic.canMigrate(cfg.accessKey, cfg.gatewayId, ping.gatewayId, trusted = true)) continue
            val boot = try {
                bootstrapWithCredentials(candidate, cfg.accessKey, refreshModels = false)
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                TheaterLog.w("Gateway", "identity_migration_auth_failed", err)
                continue
            }
            if (!boot.ok || !GatewayIdentityLogic.matches(ping.gatewayId, boot.gatewayId)) continue
            withContext(NonCancellable) {
                prefs.setGatewayId(boot.gatewayId)
                _pinnedGatewayId.value = boot.gatewayId.trim()
                replaceAuthSnapshot(cfg.primaryUrl, cfg.lanUrl, cfg.accessKey, boot.gatewayId)
            }
            TheaterLog.i("Gateway", "identity_migrated")
            return@withLock
        }
    }

    private fun authorizePairedHttpsOrigin(baseUrl: String) {
        val origin = canonicalOriginOf(baseUrl) ?: return
        // Only pin HTTPS origins discovered over trusted USB ADB loopback (HTTPS-only)
        if (!origin.startsWith("https://")) return
        val cur = authSnapshot
        authSnapshot = cur.copy(trustedOrigins = cur.trustedOrigins + origin, imageOrigins = cur.imageOrigins + origin)
    }

    fun isPinnedImageOrigin(url: String, gatewayId: String): Boolean {
        val snapshot = authSnapshot
        return gatewayId.isNotBlank() && gatewayId == snapshot.imageGatewayId &&
            canonicalOriginOf(url) in snapshot.imageOrigins
    }

    fun resolveImageUrl(pathOrUrl: String): String {
        val trimmed = pathOrUrl.trim()
        if (trimmed.isBlank()) return ""
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) return trimmed
        val base = _activeBaseUrl.value.trimEnd('/')
        return if (trimmed.startsWith("/")) "$base$trimmed" else "$base/$trimmed"
    }

    /** A child observes cancellation immediately, even while its parent blocks inside OkHttp. */
    private suspend fun watchCallCancellation(call: Call): Job =
        CoroutineScope(currentCoroutineContext()).launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                call.cancel()
            }
        }

    private suspend fun <T> executeCancellable(call: Call, block: (Response) -> T): T {
        val watcher = watchCallCancellation(call)
        return try {
            currentCoroutineContext().ensureActive()
            val result = call.execute().use(block)
            currentCoroutineContext().ensureActive()
            result
        } catch (ce: CancellationException) {
            throw ce
        } catch (io: IOException) {
            // OkHttp reports cancellation as IOException; keep coroutine cancellation authoritative.
            currentCoroutineContext().ensureActive()
            throw io
        } finally {
            watcher.cancel()
        }
    }

    /**
     * Unauthenticated gateway probe. NEVER leaks credentials or mutates trustedOrigins.
     */
    suspend fun ping(baseUrl: String, quick: Boolean = true): Result<PingResponse> {
        val result = probe(baseUrl, quick)
        val pinnedId = prefs.current().gatewayId
        return result.fold(
            onSuccess = { response ->
                if (pinnedId.isBlank() || GatewayIdentityLogic.matches(pinnedId, response.gatewayId)) {
                    Result.success(response)
                } else {
                    Result.failure(GatewayHttpException("网关身份不匹配，请核对配对信息"))
                }
            },
            onFailure = { Result.failure(it) },
        )
    }

    suspend fun probePairing(baseUrl: String): PingResponse = probe(baseUrl, quick = false).getOrThrow()

    private suspend fun probe(baseUrl: String, quick: Boolean): Result<PingResponse> = withContext(Dispatchers.IO) {
        try {
            val clean = baseUrl.trim().trimEnd('/')
            if (clean.isBlank()) return@withContext Result.failure(IllegalArgumentException("网关地址为空"))
            val client = if (quick) publicProbeClientQuick else publicProbeClientNormal
            val req = Request.Builder().url("$clean/__app_api/ping").get().build()
            val parsed = executeCancellable(client.newCall(req)) { resp ->
                if (!resp.isSuccessful) throw GatewayHttpException("HTTP ${resp.code}")
                val text = resp.readTextLimited(MAX_GATEWAY_PING_BYTES)
                val p = try {
                    json.decodeFromString<PingResponse>(text)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: SerializationException) {
                    throw GatewayHttpException("目标地址不是指尖剧场网关")
                }
                if (!p.ok || p.app != "zhijian-theater") throw GatewayHttpException("目标地址不是指尖剧场网关")
                p
            }
            Result.success(parsed)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun resolveConnection(mdnsUrl: String? = null): String {
        if (!mdnsUrl.isNullOrBlank()) lastMdnsUrl = mdnsUrl.trim().trimEnd('/')
        return connectionMutex.withLock {
            val elapsed = System.nanoTime() - lastProbeFinishedNs
            if (lastProbeFinishedNs != 0L && elapsed < TimeUnit.MILLISECONDS.toNanos(1500)) {
                lastProbeError?.let { throw it }
                return@withLock _activeBaseUrl.value
            }
            try {
                resolveConnectionNow(lastMdnsUrl).also {
                    lastProbeError = null
                    lastProbeFinishedNs = System.nanoTime()
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Exception) {
                lastProbeError = error
                lastProbeFinishedNs = System.nanoTime()
                throw error
            }
        }
    }

    private suspend fun resolveConnectionNow(mdnsUrl: String?): String {
        syncCredentialsLocked()
        val cfg = prefs.current()
        var probeError: Exception? = null

        suspend fun probeCandidate(url: String, quick: Boolean): PingResponse? {
            val result = ping(url, quick)
            GatewayIdentityLogic.nonConnectionFailure(result.exceptionOrNull())?.let { probeError = it }
            return result.getOrNull()
        }

        // 1. Always probe USB loopback first (trusted physical ADB cable tunnel)
        val usbUrl = "http://127.0.0.1:8788"
        val usbPing = probeCandidate(usbUrl, quick = true)
        if (usbPing != null && GatewayIdentityLogic.matches(cfg.gatewayId, usbPing.gatewayId)) {
            authSnapshot = authSnapshot.copy(imageOrigins = authSnapshot.imageOrigins + usbUrl)
            _activeBaseUrl.value = usbUrl
            changeMode(TransportMode.USB)
            if (usbPing.lanIp.isNotBlank()) {
                val lan = "https://${usbPing.lanIp}:${usbPing.httpsPort}"
                authorizePairedHttpsOrigin(lan)
                if (lan != cfg.lanUrl) {
                    prefs.updateLanUrl(lan)
                }
            }
            return usbUrl
        }

        // Probe saved addresses first, verifying saved gatewayId to prevent LAN IP takeover spoofing.
        val identity = cfg.gatewayId
        val candidates = linkedSetOf<String>()
        if (cfg.lanUrl.isNotBlank()) candidates += cfg.lanUrl.trimEnd('/')
        if (cfg.primaryUrl.isNotBlank() && canonicalOriginOf(cfg.primaryUrl) != canonicalOriginOf(usbUrl)) {
            candidates += cfg.primaryUrl.trimEnd('/')
        }
        for (candidate in candidates) {
            val res = probeCandidate(candidate, quick = false) ?: continue
            if (!GatewayIdentityLogic.matches(identity, res.gatewayId)) continue
            _activeBaseUrl.value = candidate
            changeMode(if (GatewayIdentityLogic.isLoopback(candidate)) TransportMode.USB else TransportMode.WIFI)
            return candidate
        }
        if (!mdnsUrl.isNullOrBlank()) {
            val candidate = mdnsUrl.trim().trimEnd('/')
            val discovered = ping(candidate, quick = false).getOrNull()
            if (discovered != null && GatewayIdentityLogic.matches(identity, discovered.gatewayId)) {
                prefs.updateLanUrl(candidate)
                syncCredentialsLocked()
                _activeBaseUrl.value = candidate
                changeMode(TransportMode.WIFI)
                return candidate
            }
        }

        changeMode(TransportMode.OFFLINE)
        probeError?.let { throw it }
        throw IOException("未连上 Mac 网关（请确认 USB 已连线或手机与 Mac 处于同一 Wi-Fi）")
    }

    /** Isolated, online authentication: no active credentials, failover, or response cache. */
    suspend fun bootstrapWithCredentials(baseUrl: String, accessKey: String, refreshModels: Boolean = true): BootstrapResponse =
        withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/__app_api/bootstrap?refreshModels=${if (refreshModels) 1 else 0}")
                .header("Authorization", "Bearer $accessKey")
                .header("X-Agy-App-Key", accessKey)
                .header("Cache-Control", "no-cache, no-store")
                .get()
                .build()
            executeCancellable(pairingBootstrapClient.newCall(request)) { response ->
                if (response.code == 401 || response.code == 403) {
                    throw GatewayAuthException("网关密钥无效或已更换，请重新配对")
                }
                if (!response.isSuccessful) throw GatewayHttpException("配对失败（HTTP ${response.code}）")
                json.decodeFromString<BootstrapResponse>(response.readTextLimited(MAX_GATEWAY_JSON_BYTES))
            }
        }

    /** Only safe reads or a write proven to have sent no headers may be replayed. */
    private suspend fun <T> executeWithFailover(
        client: OkHttpClient,
        idempotent: Boolean,
        request: (String) -> Request,
        decode: (Response) -> T,
    ): T {
        val failedBase = _activeBaseUrl.value
        val attempt = RequestAttempt()
        try {
            val req = request(failedBase).newBuilder().tag(RequestAttempt::class.java, attempt).build()
            return executeCancellable(client.newCall(req), decode)
        } catch (ce: CancellationException) {
            throw ce
        } catch (io: IOException) {
            if (io is GatewayAuthException || io is GatewayHttpException || io is DuplicateChatRequestException) throw io
            val connectionFailure = io is ConnectException || io is UnknownHostException || io is SocketTimeoutException
            if (!idempotent && (attempt.headersStarted.get() || !connectionFailure)) throw io
            try {
                if (_activeBaseUrl.value == failedBase) resolveConnection(lastMdnsUrl)
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                TheaterLog.w("GatewayTransport", "failover_resolution_failed", err)
                throw io
            }
            val sameBaseRetryable = idempotent && (io is java.io.EOFException || io is java.net.SocketException)
            if (_activeBaseUrl.value == failedBase && !sameBaseRetryable) throw io
            // Exactly one replay; any second failure is returned to the caller unchanged.
            return executeCancellable(client.newCall(request(_activeBaseUrl.value)), decode)
        }
    }

    internal suspend inline fun <reified T> getJson(path: String): T = withContext(Dispatchers.IO) {
        executeWithFailover(idempotentGetClient, idempotent = true, request = { base ->
            Request.Builder().url("${base.trimEnd('/')}$path").get().build()
        }) { resp ->
            if (resp.code == 401 || resp.code == 403) {
                throw GatewayAuthException("网关密钥无效或已更换，请重新配对")
            }
            val raw = resp.readTextLimited(MAX_GATEWAY_JSON_BYTES)
            if (!resp.isSuccessful) {
                throw GatewayHttpException(extractError(raw) ?: "请求失败（HTTP ${resp.code}）")
            }
            json.decodeFromString<T>(raw)
        }
    }

    internal suspend inline fun <reified T> postJson(
        path: String,
        body: JsonObject,
        longTimeout: Boolean = false,
        allowStructuredError: Boolean = false,
        idempotent: Boolean = false,
    ): T = withContext(Dispatchers.IO) {
        val payload = json.encodeToString(JsonObject.serializer(), body)
        val client = if (longTimeout) longActionClient else httpClient
        executeWithFailover(client, idempotent, request = { base ->
            Request.Builder().url("${base.trimEnd('/')}$path")
                .post(payload.toRequestBody(mediaTypeJson)).build()
        }) { resp ->
            if (resp.code == 401 || resp.code == 403) {
                throw GatewayAuthException("网关密钥无效或已更换，请重新配对")
            }
            val raw = resp.readTextLimited(MAX_GATEWAY_JSON_BYTES)
            if (!resp.isSuccessful) {
                if (allowStructuredError) {
                    runCatching { json.decodeFromString<T>(raw) }.getOrNull()?.let { return@executeWithFailover it }
                }
                throw GatewayHttpException(extractError(raw) ?: "请求失败（HTTP ${resp.code}）")
            }
            json.decodeFromString<T>(raw)
        }
    }

    fun extractError(raw: String): String? = runCatching {
        json.parseToJsonElement(raw).jsonObject["error"]?.jsonPrimitive?.contentOrNull
    }.getOrNull()

    fun newSseCall(req: Request): Call = sseClient.newCall(req)

    suspend fun <T> executeSse(req: Request, block: suspend (Response) -> T): T {
        val call = newSseCall(req)
        val watcher = watchCallCancellation(call)
        return try {
            currentCoroutineContext().ensureActive()
            call.execute().use { block(it) }
        } catch (ce: CancellationException) {
            throw ce
        } catch (io: IOException) {
            currentCoroutineContext().ensureActive()
            throw io
        } finally {
            watcher.cancel()
        }
    }
}
