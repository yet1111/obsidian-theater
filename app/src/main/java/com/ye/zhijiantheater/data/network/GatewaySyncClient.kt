package com.ye.zhijiantheater.data.network

import com.ye.zhijiantheater.data.model.*
import com.ye.zhijiantheater.data.vault.SyncBundleQuery
import com.ye.zhijiantheater.data.vault.VaultSyncPort
import com.ye.zhijiantheater.data.vault.VaultPushLogic
import com.ye.zhijiantheater.data.savecore.SaveCoreErrorCode
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class GatewaySyncClient internal constructor(
    private val activeBaseUrl: StateFlow<String>, private val pinnedGatewayId: StateFlow<String>,
    private val calls: Call.Factory, private val json: Json,
) : VaultSyncPort {
    constructor(gateway: GatewayClient) : this(
        gateway.activeBaseUrl, gateway.pinnedGatewayId, Call.Factory { gateway.httpClient.newCall(it) }, gateway.json,
    )

    override fun currentGatewayId() = pinnedGatewayId.value

    private fun endpoint(path: String) = (activeBaseUrl.value.trimEnd('/') + path).toHttpUrl()

    override suspend fun fetchManifest(bookId: String?, projectId: String?): SyncManifestResponse {
        val url = endpoint("/__app_api/sync/manifest").newBuilder()
        bookId?.let { url.addQueryParameter("bookId", it) }
        projectId?.let { url.addQueryParameter("project", it) }
        return decode<SyncManifestResponse>(Request.Builder().url(url.build()).build()).also {
            if (it.gatewayId != pinnedGatewayId.value) throw GatewayHttpException("金库网关身份不匹配")
        }
    }

    override suspend fun pushBook(request: SyncPushRequest): SyncPushResponse {
        val gateway = currentGatewayId()
        val body = VaultPushLogic.encodeRequest(request).toRequestBody("application/json".toMediaType())
        val post = Request.Builder().url(endpoint("/__app_api/sync/push")).post(body).build()
        require(gateway.isNotBlank() && currentGatewayId() == gateway)
        return decode<SyncPushResponse>(post).also {
            if (it.gatewayId != gateway || gateway != currentGatewayId()) throw GatewayHttpException("金库网关身份不匹配")
        }
    }

    override suspend fun fetchBundle(request: SyncBundleQuery): SyncBundleResponse {
        val url = endpoint("/__app_api/sync/bundle").newBuilder().addQueryParameter("bookId", request.bookId)
            .addQueryParameter("skipAssets", "1")
        mapOf("sinceArchiveRev" to request.sinceArchiveRev, "sinceGeminiSha256" to request.sinceGeminiSha256,
            "sinceAgentsSha256" to request.sinceAgentsSha256, "sinceLoreManifestHash" to request.sinceLoreManifestHash,
            "loreIds" to request.loreIds.joinToString(","), "sessionIds" to request.sessionIds.joinToString(",")
        ).forEach { (key, value) -> value?.let { url.addQueryParameter(key, it) } }
        return decode(Request.Builder().url(url.build()).build())
    }

    override suspend fun downloadAssetBlob(downloadPath: String, expectedSha256: String,
        writeBlob: (String, InputStream) -> File): File {
        require(downloadPath.startsWith("/__app_api/image?") && ".." !in downloadPath &&
            downloadPath.none { it == '\r' || it == '\n' }) { "无效的资产路径" }
        return execute(Request.Builder().url(endpoint(downloadPath)).build()) { writeBlob(expectedSha256, it.byteStream()) }
    }

    override suspend fun prepareRelayExport(profileIds: List<String>?): RelayExportPrepareResponse {
        val url = endpoint("/__app_api/sync/relay-export/prepare")
        GatewayRelayExportLogic.requireSecureClaimUrl(url)
        return decode<RelayExportPrepareResponse>(post(url, buildJsonObject {
            put("confirmExplicitExport", true)
            profileIds?.let { put("profileIds", JsonArray(it.map(::JsonPrimitive))) }
        })).also { checkExportIdentity(it.gatewayId) }
    }

    override suspend fun claimRelayExport(exportToken: String, confirmPhrase: String): RelayExportClaimResponse {
        val url = endpoint("/__app_api/sync/relay-export/claim")
        GatewayRelayExportLogic.requireSecureClaimUrl(url)
        return decode<RelayExportClaimResponse>(post(url, buildJsonObject {
            put("exportToken", exportToken)
            put("confirmPhrase", confirmPhrase)
        })).also { checkExportIdentity(it.gatewayId) }
    }

    private fun checkExportIdentity(gatewayId: String) {
        if (gatewayId.isNotEmpty() && gatewayId != currentGatewayId()) throw GatewayHttpException("金库网关身份不匹配")
    }

    private fun post(url: HttpUrl, body: JsonObject) = Request.Builder().url(url)
        .post(body.toString().toRequestBody("application/json".toMediaType())).build()

    private suspend inline fun <reified T> decode(request: Request): T = execute(request) { body ->
        try {
            json.decodeFromString<T>(body.string())
        } catch (malformed: IllegalArgumentException) {
            throw GatewayHttpException("同步响应格式错误")
        }
    }

    private suspend fun <T> execute(request: Request, read: (ResponseBody) -> T): T =
        suspendCancellableCoroutine { continuation ->
            val call = calls.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(IOException("同步网络请求失败"))
                }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        val result = response.use {
                            if (it.code in listOf(401, 403)) throw GatewayAuthException("请重新配对网关")
                            if (!it.isSuccessful) throw httpError(it)
                            read(it.body ?: throw GatewayHttpException("同步响应为空"))
                        }
                        continuation.resume(result)
                    } catch (error: Exception) {
                        continuation.resumeWithException(error)
                    }
                }
            })
        }

    private fun httpError(response: Response): GatewayHttpException {
        val code = try {
            (json.parseToJsonElement(response.peekBody(4096).string()) as? JsonObject)
                ?.get("error")?.let { (it as? JsonPrimitive)?.content }
        } catch (invalid: IllegalArgumentException) { null }
        // Only protocol constants can reach diagnostics. A gateway may echo a submitted secret.
        val label = when (code) {
            "INVALID_BOOK_ID", "BOOK_NOT_FOUND", "EXPORT_TOKEN_EXPIRED", "INVALID_CONFIRM_PHRASE",
            "INVALID_PUSH_REQUEST", "SESSION_CONFLICT", "NODE_CONFLICT", "OP_ID_CONFLICT", "EXTERNAL_CONFLICT",
            "REV_MISMATCH", "FORK_BASE_UNAVAILABLE", "SESSION_TOO_LARGE", "PUSH_CANCELLED" -> code
            else -> code?.takeIf { name -> SaveCoreErrorCode.entries.any { it.name == name } } ?: "同步请求失败"
        }
        return GatewayHttpException("$label（HTTP ${response.code}）")
    }
}
