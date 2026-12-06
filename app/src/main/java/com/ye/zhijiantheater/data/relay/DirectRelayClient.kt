package com.ye.zhijiantheater.data.relay

import com.ye.zhijiantheater.util.TheaterLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

data class DirectRelayTestResult(
    val ok: Boolean, val latencyMs: Int = 0, val models: List<String> = emptyList(), val statusCode: Int? = null,
    val diagnostic: ByokDiagnostic? = null, val errorMessage: String = "", val filteredOutCount: Int = 0,
)

class DirectRelayClient(
    baseClient: OkHttpClient = OkHttpClient(),
    private val json: Json = Json { ignoreUnknownKeys = true },
    val capabilities: RelayCapabilityMemory = InMemoryRelayCapabilityStore(),
    private val keyProvider: PromptHmacKeyProvider = InMemoryPromptHmacKeyProvider(),
) {
    private val client = baseClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private class ProbeHttpError(val status: Int, val bodyText: String) : IOException("HTTP $status")

    private class RetryableFieldRejection(
        val status: Int,
        val rejectedFields: Set<DirectRelayOptionalField>,
        val error: IOException,
    )

    // OkHttp can replay a 503 with Retry-After: 0 even when connection retries are disabled.
    // Deliver the first HTTP failure before its follow-up interceptor can start another exchange.
    private val probeClient = client.newBuilder().addNetworkInterceptor { chain ->
        val response = chain.proceed(chain.request())
        if (response.isSuccessful) response else response.use { throw probeHttpError(it) }
    }.build()

    private fun probeHttpError(response: Response) =
        ProbeHttpError(response.code, response.peekBody(64 * 1024L).string())

    suspend fun testConnection(
        protocol: DirectRelayProtocol,
        baseUrl: String,
        apiKey: String,
        timeoutMs: Long = 15_000,
        modelFilter: RelayModelListFilter = RelayModelListFilter.CHAT,
    ): DirectRelayTestResult {
        val start = System.nanoTime()
        fun latency() = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        fun failed(diagnostic: ByokDiagnostic, status: Int? = null) = DirectRelayTestResult(false, latency(),
            statusCode = status, diagnostic = diagnostic, errorMessage = diagnostic.explanation)
        return try {
            require(timeoutMs > 0)
            requireSafeRelayTarget("", baseUrl, apiKey)
            val request = Request.Builder().url(buildEndpointUrl(protocol, baseUrl, action = "models")).get().apply {
                buildAuthHeaders(protocol, apiKey).forEach { (name, value) -> header(name, value) }
            }.build()
            val call = probeClient.newCall(request)
            call.timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS)
            supervisorScope {
                val reader = async(Dispatchers.IO) {
                    call.execute().use { response ->
                        if (!response.isSuccessful) throw probeHttpError(response)
                        try {
                            val raw = response.body?.source()?.readRelayJson().orEmpty()
                            val parsed = RelayModelFilterLogic.parseAndFilter(protocol, raw, apiKey, json, modelFilter)
                            DirectRelayTestResult(
                                true, latency(), parsed.models, response.code, filteredOutCount = parsed.filteredOutCount,
                            )
                        } catch (invalid: Exception) {
                            failed(ByokErrorTranslator.translateException(invalid, apiKey), response.code)
                        }
                    }
                }
                try {
                    reader.await()
                } finally {
                    call.cancel()
                }
            }
        } catch (http: ProbeHttpError) {
            failed(ByokErrorTranslator.translateHttp(http.status, http.bodyText, apiKey), http.status)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (invalid: Exception) {
            failed(ByokErrorTranslator.translateException(invalid, apiKey))
        }
    }

    fun streamChat(
        request: DirectRelayRequest,
        apiKey: String,
        observer: DirectRelayAttemptObserver? = null,
    ): Flow<DirectRelayEvent> = channelFlow<Result<DirectRelayEvent>> {
        var evidence: RelayCapabilityAttempt? = null
        var lastTrace: PromptPrefixTrace? = null
        try {
            requireSafeRelayTarget(request.modelId, request.profile.baseUrl, apiKey)
            val ctx = request.cacheContext
            val channel = RelayChannelKey.of(ctx?.ownerKey.orEmpty(), request.profile)
            val protocol = channel.protocol
            val url = buildEndpointUrl(protocol, request.profile.baseUrl, modelId = request.modelId)
            requireSafeRelayTarget(request.modelId, url, apiKey)
            val authHeaders = buildAuthHeaders(protocol, apiKey)
            val secret = withContext(Dispatchers.IO) { keyProvider.secretKey() }
            val attempt = if (ctx != null) {
                val forced = ctx.explicitOptionalFields.orEmpty().takeIf { ctx.probeForceFields }.orEmpty()
                capabilities.beginRequest(RelayCacheIdentity(channel, request.modelId), apiKey, forced)
            } else null
            evidence = attempt
            var active = DirectRelayCachePolicy.resolveOptionalFields(
                protocol, channel.endpointUrl, request.modelId, ctx, attempt?.preference, attempt?.capability,
            )
            val finished = withTimeoutOrNull(request.timeoutMs) {
                val limit = if (request.attempts == RelayAttempts.SINGLE) 1 else MAX_CHAT_ATTEMPTS
                for (number in 1..limit) {
                    val body = buildRequestBody(request, active)
                    val post = Request.Builder().url(url).post(OneShotJsonBody(body)).apply {
                        authHeaders.forEach { (name, value) -> header(name, value) }
                        buildSessionHeaders(ctx, active).forEach { (name, value) -> header(name, value) }
                    }.build()
                    val fields = RelayWireFields.from(body, protocol, post.headers)
                    val trace = logRelayPreflight(secret, request, body, fields, number, observer)
                    lastTrace = trace
                    val parser = DirectRelayParser(protocol, json, apiKey) { send(Result.success(it)) }
                    val transport = if (request.attempts == RelayAttempts.SINGLE) probeClient else client
                    val rejection = readCallOrRejection(transport.newCall(post), parser, apiKey, fields) { hasCacheReadMetric ->
                        if (attempt != null) capabilities.recordAccepted(attempt, fields.sent)
                        observer?.onAccepted(hasCacheReadMetric)
                    } ?: break
                    if (attempt != null) capabilities.recordRejected(attempt, rejection.rejectedFields)
                    observer?.onDowngraded(rejection.status, rejection.rejectedFields)
                    TheaterLog.w("DirectRelay", "optional_field_downgraded", fields = mapOf(
                        "endpointTag" to trace.endpointTag,
                        "modelTag" to trace.modelTag,
                        "status" to rejection.status,
                        "stripped" to rejection.rejectedFields.joinToString(",") { it.wire },
                        "retried" to (number < limit),
                    ))
                    if (number == limit) throw rejection.error
                    active = fields.sent - rejection.rejectedFields
                }
                true
            }
            if (finished == null) {
                throw DirectRelayFailureException(DirectRelayFailureCategory.TIMEOUT, -1, "中转站续写超时，已自动终止")
            }
        } catch (err: CancellationException) {
            throw err
        } catch (err: Exception) {
            val failure = DirectRelayErrorLogic.fromTransportException(err)
            TheaterLog.w("DirectRelay", "stream_failed", err, fields = buildMap {
                lastTrace?.let {
                    put("endpointTag", it.endpointTag)
                    put("modelTag", it.modelTag)
                    put("protocol", it.protocol)
                }
                put("category", failure.category.wire)
                if (failure.httpStatus > 0) put("httpStatus", failure.httpStatus)
            })
            // Queue the failure behind accepted deltas so the draft writer can persist its final safe prefix.
            send(Result.failure(failure))
        } finally {
            evidence?.let { attempt ->
                capabilities.endRequest(attempt)
                withContext(NonCancellable) {
                    try {
                        capabilities.flush()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        TheaterLog.w("DirectRelay", "capability_persistence_failed")
                    }
                }
            }
        }
    }.map { it.getOrThrow() }

    private class OneShotJsonBody(body: JsonObject) : RequestBody() {
        private val bytes = body.toString().toByteArray(Charsets.UTF_8)
        override fun contentType() = "application/json".toMediaType()
        override fun contentLength() = bytes.size.toLong()
        override fun isOneShot() = true
        override fun writeTo(sink: BufferedSink) {
            sink.write(bytes)
        }
    }

    private suspend fun readCallOrRejection(
        call: Call,
        parser: DirectRelayParser,
        apiKey: String,
        fields: RelayWireFields,
        onAccepted: (Boolean) -> Unit,
    ): RetryableFieldRejection? = supervisorScope {
        // The awaiting coroutine remains cancellable even while the IO worker is in a blocking socket read.
        val reader = async(Dispatchers.IO) {
            try {
                call.execute().use { response ->
                    val code = response.code
                    if (code in 300..399) {
                        throw DirectRelayErrorLogic.fromHttpStatus(code, "", apiKey, json)
                    }
                    if (!response.isSuccessful) {
                        val raw = try {
                            response.body?.source()?.readRelayJson().orEmpty()
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (readErr: Exception) {
                            throw DirectRelayErrorLogic.fromHttpBodyReadFailure(code, readErr)
                        }
                        val error = DirectRelayErrorLogic.fromHttpStatus(code, raw, apiKey, json)
                        val rejected = RelayFieldRejectionLogic.detect(code, raw, fields, json)
                        if (rejected.isNotEmpty()) return@async RetryableFieldRejection(code, rejected, error)
                        throw error
                    }
                    val body = response.body ?: throw DirectRelayFailureException(
                        DirectRelayFailureCategory.EMPTY_BODY, -1, "中转站返回空响应",
                    )
                    val contentType = response.header("Content-Type") ?: body.contentType()?.toString().orEmpty()
                    val isPlainJson = !contentType.contains("text/event-stream", ignoreCase = true) &&
                        contentType.contains("application/json", ignoreCase = true)
                    parser.read(body.source(), isPlainJson, onAccepted)
                    null
                }
            } catch (err: CancellationException) {
                throw err
            } catch (err: Exception) {
                throw DirectRelayErrorLogic.fromTransportException(err)
            }
        }
        try {
            reader.await()
        } catch (err: CancellationException) {
            call.cancel()
            throw err
        }
    }

    suspend fun completeText(
        request: DirectRelayRequest,
        apiKey: String,
        observer: DirectRelayAttemptObserver? = null,
    ): DirectRelayCompletionResult {
        val text = StringBuilder()
        var done: DirectRelayEvent.Done? = null
        streamChat(request, apiKey, observer).collect { event ->
            when (event) {
                is DirectRelayEvent.Delta -> text.append(event.text)
                is DirectRelayEvent.Done -> done = event
                is DirectRelayEvent.Interrupted -> throw DirectRelayFailureException(event.category, event.httpStatus, event.reason)
                DirectRelayEvent.Thinking -> Unit
            }
        }
        return DirectRelayCompletionResult(text.toString().trim(), done?.usage, done?.finishReason)
    }

    private companion object {
        const val MAX_CHAT_ATTEMPTS = 3
    }
}
