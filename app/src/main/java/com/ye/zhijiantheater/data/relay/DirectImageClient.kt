package com.ye.zhijiantheater.data.relay

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import okio.BufferedSource

data class LocalImageRefPayload(
    val role: String,
    val filename: String,
    val mime: String,
    val bytes: ByteArray,
)

data class DirectImageRequest(
    val protocol: LocalImageProtocol,
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val promptWithRefs: String,
    val promptWithoutRefs: String,
    val aspect: String,
    val refs: List<LocalImageRefPayload> = emptyList(),
    val timeoutMs: Long = 180_000L,
)

data class DirectImageResult(
    val bytes: ByteArray,
    val mime: String,
    val ext: String,
)

private class OneShotRequestBody(private val delegate: RequestBody) : RequestBody() {
    override fun contentType() = delegate.contentType()
    override fun contentLength() = delegate.contentLength()
    override fun isOneShot(): Boolean = true
    override fun writeTo(sink: BufferedSink) = delegate.writeTo(sink)
}

class DirectImageClient(
    baseClient: OkHttpClient = OkHttpClient(),
    private val json: Json = Json { ignoreUnknownKeys = true },
    enforcePublicDownloadDns: Boolean = true,
) {
    private val apiClient = baseClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(45, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .build()

    private val safeDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val resolved = Dns.SYSTEM.lookup(hostname)
            if (resolved.isEmpty() || resolved.any(DirectImageLogic::isDisallowedAddress)) {
                throw UnknownHostException("Blocked non-public image host")
            }
            return resolved
        }
    }

    private val downloadClient = baseClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .apply {
            if (enforcePublicDownloadDns) {
                proxy(Proxy.NO_PROXY)
                dns(safeDns)
            }
        }
        .build()

    suspend fun generateImage(request: DirectImageRequest): DirectImageResult {
        val cleanKey = request.apiKey.trim()
        require(cleanKey.isNotEmpty()) { "尚未配置生图 API Key" }
        val timeout = request.timeoutMs.coerceAtLeast(15_000L)
        return try {
            val rawResponse = when (request.protocol) {
                LocalImageProtocol.OPENAI_IMAGES -> executeOpenAiImages(request, cleanKey, timeout)
                LocalImageProtocol.GEMINI_NATIVE -> executeGeminiNative(request, cleanKey, timeout)
                LocalImageProtocol.OPENAI_CHAT -> executeOpenAiChat(request, cleanKey, timeout)
            }
            val payload = DirectImageLogic.parseImageResponse(request.protocol, rawResponse, json).getOrThrow()
            val bytes = when (payload) {
                is ExtractedImagePayload.InlineBytes -> payload.bytes
                is ExtractedImagePayload.RemoteUrl -> downloadSafeImage(payload.url, timeout)
            }
            val detected = DirectImageLogic.validateImagePayload(bytes)
                ?: throw IOException("接口返回的图片数据不完整或格式无效，已拒绝入库")
            DirectImageResult(bytes, detected.mime, detected.ext)
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Exception) {
            throw IOException(redactSecret(err.message ?: "直连生图失败，请稍后重试", cleanKey))
        }
    }

    suspend fun probeConnection(
        protocol: LocalImageProtocol,
        baseUrl: String,
        apiKey: String,
        timeoutMs: Long = 15_000L,
    ): DirectRelayTestResult {
        val delegateProtocol = when (protocol) {
            LocalImageProtocol.GEMINI_NATIVE -> DirectRelayProtocol.GEMINI
            LocalImageProtocol.OPENAI_IMAGES, LocalImageProtocol.OPENAI_CHAT -> DirectRelayProtocol.OPENAI
        }
        val modelFilter = when (protocol) {
            LocalImageProtocol.GEMINI_NATIVE -> RelayModelListFilter.IMAGE_GEMINI_NATIVE
            LocalImageProtocol.OPENAI_IMAGES -> RelayModelListFilter.IMAGE_OPENAI_IMAGES
            LocalImageProtocol.OPENAI_CHAT -> RelayModelListFilter.IMAGE_OPENAI_CHAT
        }
        val cleanUrl = DirectImageLogic.buildImageEndpointUrl(protocol, baseUrl, forModelsProbe = true)
            .removeSuffix("/models")
        return DirectRelayClient(apiClient, json).testConnection(
            delegateProtocol, cleanUrl, apiKey, timeoutMs, modelFilter = modelFilter,
        )
    }

    private suspend fun executeOpenAiImages(
        request: DirectImageRequest,
        apiKey: String,
        timeoutMs: Long,
    ): String {
        val siliconFlow = DirectImageLogic.isSiliconFlowHost(request.baseUrl)
        val useEdits = !siliconFlow && DirectImageLogic.shouldUseEditsEndpoint(request.model, request.refs.isNotEmpty())
        val size = DirectImageLogic.resolveOpenAiImageSize(request.model, request.aspect, siliconFlow)
        if (useEdits) {
            val editsUrl = DirectImageLogic.buildImageEndpointUrl(
                LocalImageProtocol.OPENAI_IMAGES,
                request.baseUrl,
                request.model,
                useEdits = true,
            )
            val multipart = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("model", request.model)
                .addFormDataPart("prompt", request.promptWithRefs)
                .addFormDataPart("size", size)
                .addFormDataPart("n", "1")
                .apply {
                    val partName = if (request.refs.size > 1) "image[]" else "image"
                    for (ref in request.refs) {
                        addFormDataPart(
                            partName,
                            ref.filename,
                            ref.bytes.toRequestBody(ref.mime.toMediaType()),
                        )
                    }
                }
                .build()
            val req = Request.Builder().url(editsUrl).post(OneShotRequestBody(multipart))
                .header("Authorization", "Bearer $apiKey")
                .header("Accept", "application/json")
                .build()
            val attempt = executeApiCall(req, timeoutMs)
            if (attempt.code in 200..299) return attempt.body
            if (attempt.code !in setOf(404, 405, 501)) {
                throw IOException(DirectImageLogic.extractApiErrorMessage(attempt.body, attempt.code, apiKey, json))
            }
        }
        val genUrl = DirectImageLogic.buildImageEndpointUrl(
            LocalImageProtocol.OPENAI_IMAGES,
            request.baseUrl,
            request.model,
            useEdits = false,
        )
        val sfRef = if (siliconFlow) request.refs.firstOrNull() else null
        val bodyObj = buildJsonObject {
            put("model", request.model)
            put("prompt", if (sfRef != null) request.promptWithRefs else request.promptWithoutRefs)
            if (siliconFlow) {
                put("image_size", size)
                put("batch_size", 1)
                if (sfRef != null) {
                    val b64 = Base64.getEncoder().encodeToString(sfRef.bytes)
                    put("image", "data:${sfRef.mime};base64,$b64")
                }
            } else {
                put("size", size)
                put("n", 1)
            }
        }
        val reqBody = OneShotRequestBody(
            bodyObj.toString().toByteArray(Charsets.UTF_8).toRequestBody("application/json".toMediaType()),
        )
        val req = Request.Builder().url(genUrl).post(reqBody)
            .header("Authorization", "Bearer $apiKey")
            .header("Accept", "application/json")
            .build()
        val res = executeApiCall(req, timeoutMs)
        if (res.code !in 200..299) {
            throw IOException(DirectImageLogic.extractApiErrorMessage(res.body, res.code, apiKey, json))
        }
        return res.body
    }

    private suspend fun executeGeminiNative(
        request: DirectImageRequest,
        apiKey: String,
        timeoutMs: Long,
    ): String {
        val url = DirectImageLogic.buildImageEndpointUrl(
            LocalImageProtocol.GEMINI_NATIVE,
            request.baseUrl,
            request.model,
        )
        val parts = buildJsonArray {
            for (ref in request.refs) {
                add(buildJsonObject {
                    put("inlineData", buildJsonObject {
                        put("mimeType", ref.mime)
                        put("data", Base64.getEncoder().encodeToString(ref.bytes))
                    })
                })
            }
            add(buildJsonObject {
                put("text", if (request.refs.isNotEmpty()) request.promptWithRefs else request.promptWithoutRefs)
            })
        }
        val bodyObj = buildJsonObject {
            put("contents", JsonArray(listOf(buildJsonObject {
                put("role", "user")
                put("parts", parts)
            })))
            put("generationConfig", buildJsonObject {
                put("responseModalities", JsonArray(listOf(JsonPrimitive("TEXT"), JsonPrimitive("IMAGE"))))
                put("imageConfig", buildJsonObject {
                    put("aspectRatio", ScenePromptLogic.aspectRatioString(request.aspect))
                })
            })
        }
        val reqBody = OneShotRequestBody(
            bodyObj.toString().toByteArray(Charsets.UTF_8).toRequestBody("application/json".toMediaType()),
        )
        val req = Request.Builder().url(url).post(reqBody)
            .header("x-goog-api-key", apiKey)
            .header("Accept", "application/json")
            .build()
        val res = executeApiCall(req, timeoutMs)
        if (res.code !in 200..299) {
            throw IOException(DirectImageLogic.extractApiErrorMessage(res.body, res.code, apiKey, json))
        }
        return res.body
    }

    private suspend fun executeOpenAiChat(
        request: DirectImageRequest,
        apiKey: String,
        timeoutMs: Long,
    ): String {
        val url = DirectImageLogic.buildImageEndpointUrl(
            LocalImageProtocol.OPENAI_CHAT,
            request.baseUrl,
            request.model,
        )
        val userContent = if (request.refs.isNotEmpty()) {
            buildJsonArray {
                add(buildJsonObject {
                    put("type", "text")
                    put("text", request.promptWithRefs)
                })
                for (ref in request.refs) {
                    val b64 = Base64.getEncoder().encodeToString(ref.bytes)
                    add(buildJsonObject {
                        put("type", "image_url")
                        put("image_url", buildJsonObject {
                            put("url", "data:${ref.mime};base64,$b64")
                        })
                    })
                }
            }
        } else {
            JsonPrimitive(request.promptWithoutRefs)
        }
        val bodyObj = buildJsonObject {
            put("model", request.model)
            put("stream", false)
            if (DirectImageLogic.isOpenRouterHost(request.baseUrl)) {
                put("modalities", JsonArray(listOf(JsonPrimitive("image"), JsonPrimitive("text"))))
            }
            put("messages", JsonArray(listOf(buildJsonObject {
                put("role", "user")
                put("content", userContent)
            })))
        }
        val reqBody = OneShotRequestBody(
            bodyObj.toString().toByteArray(Charsets.UTF_8).toRequestBody("application/json".toMediaType()),
        )
        val req = Request.Builder().url(url).post(reqBody)
            .header("Authorization", "Bearer $apiKey")
            .header("Accept", "application/json")
            .build()
        val res = executeApiCall(req, timeoutMs)
        if (res.code !in 200..299) {
            throw IOException(DirectImageLogic.extractApiErrorMessage(res.body, res.code, apiKey, json))
        }
        return res.body
    }

    private data class ApiCallResult(val code: Int, val body: String)

    private suspend fun executeApiCall(request: Request, timeoutMs: Long): ApiCallResult {
        val call = apiClient.newCall(request)
        call.timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS)
        return runCancellableCall(call) { response ->
            if (response.code in 300..399) {
                throw IOException("生图接口返回重定向（HTTP ${response.code}），已拒绝转发密钥，请核对最终地址")
            }
            val bytes = readBoundedBytes(response, DirectImageLogic.MAX_API_JSON_BYTES, "生图接口响应")
            ApiCallResult(response.code, bytes.toString(Charsets.UTF_8))
        }
    }

    private suspend fun downloadSafeImage(initialUrl: String, timeoutMs: Long): ByteArray {
        var current = DirectImageLogic.validateImageDownloadUrl(initialUrl).getOrThrow()
        for (hop in 0..2) {
            val req = Request.Builder().url(current).get().build()
            val call = downloadClient.newCall(req)
            call.timeout().timeout(timeoutMs.coerceAtMost(60_000L), TimeUnit.MILLISECONDS)
            val step = runCancellableCall(call) { response ->
                if (response.code in 300..399) {
                    val loc = response.header("Location")?.trim().orEmpty()
                    val resolved = response.request.url.resolve(loc)?.toString().orEmpty()
                    null to DirectImageLogic.validateImageDownloadUrl(resolved).getOrThrow()
                } else {
                    if (!response.isSuccessful) throw IOException("下载生成图片失败（HTTP ${response.code}）")
                    readBoundedBytes(response, DirectImageLogic.MAX_IMAGE_BYTES, "生成图片") to null
                }
            }
            step.first?.let { return it }
            current = step.second ?: throw IOException("下载生成图片时发生无效跳转")
        }
        throw IOException("下载生成图片重定向次数过多")
    }

    private suspend fun <T> runCancellableCall(call: Call, handler: (Response) -> T): T = supervisorScope {
        val worker = async(Dispatchers.IO) { call.execute().use(handler) }
        try {
            worker.await()
        } finally {
            call.cancel()
        }
    }

    private fun readBoundedBytes(response: Response, maxBytes: Int, label: String): ByteArray {
        val body = response.body ?: throw IOException("${label}为空")
        val contentLength = body.contentLength()
        if (contentLength > maxBytes.toLong()) throw IOException("${label}超出安全大小上限")
        return readBoundedSource(body.source(), maxBytes, label)
    }

    private fun readBoundedSource(source: BufferedSource, maxBytes: Int, label: String): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = source.read(buf)
            if (read < 0) break
            total += read
            if (total > maxBytes) throw IOException("${label}超出安全大小上限")
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }
}
