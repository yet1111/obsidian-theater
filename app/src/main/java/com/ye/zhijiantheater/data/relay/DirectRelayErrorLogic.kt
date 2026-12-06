package com.ye.zhijiantheater.data.relay

import com.ye.zhijiantheater.data.network.SseFrameLimitException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** Typed direct-relay failure carrying only local safe message and structured metadata (never raw upstream body/cause). */
internal class DirectRelayFailureException(
    val category: DirectRelayFailureCategory,
    val httpStatus: Int = -1,
    message: String,
) : IOException(message)

enum class DirectRelayFailureCategory(val wire: String) {
    HTTP_ERROR("http_error"),
    REDIRECT("redirect"),
    TIMEOUT("timeout"),
    STREAM_EOF("stream_eof"),
    EMPTY_BODY("empty_body"),
    JSON_PARSE("json_parse"),
    PROVIDER_STREAM_ERROR("provider_stream_error"),
    INVALID_CONFIG("invalid_config"),
    BRANCH_CONFLICT("branch_conflict"),
    NETWORK_IO("network_io"),
    CANCELLED("cancelled"),
    UNKNOWN("unknown"),
}

data class DirectRelayFailureInfo(
    val category: DirectRelayFailureCategory,
    val httpStatus: Int,
    val safeMessage: String,
)

object DirectRelayErrorLogic {
    private val knownErrorCodes = setOf(
        "rate_limit_exceeded", "insufficient_quota", "billing_hard_limit_reached", "invalid_api_key",
        "authentication_error", "permission_error", "model_not_found", "context_length_exceeded",
        "invalid_request_error", "server_error", "overloaded_error", "service_unavailable",
        "bad_gateway", "gateway_timeout", "timeout", "upstream_busy", "content_filter",
        "resource_exhausted", "unauthenticated", "permission_denied", "not_found",
        "invalid_argument", "unavailable", "deadline_exceeded", "internal",
    )

    internal fun fromHttpStatus(code: Int, rawBody: String, apiKey: String, json: Json): DirectRelayFailureException {
        if (code in 300..399) {
            return DirectRelayFailureException(
                DirectRelayFailureCategory.REDIRECT,
                code,
                "中转站返回重定向（HTTP $code），已拒绝转发密钥，请核对最终地址",
            )
        }
        val safeCode = extractWhitelistedCode(rawBody, json)
        val diag = ByokErrorTranslator.translateHttp(code, rawBody, apiKey, isModelsProbe = false)
        val suffix = safeCode?.let { "（$it）" }.orEmpty()
        return DirectRelayFailureException(
            DirectRelayFailureCategory.HTTP_ERROR,
            code,
            "中转站报错（HTTP $code$suffix）：${diag.title}",
        )
    }

    internal fun fromHttpBodyReadFailure(code: Int, err: Exception): DirectRelayFailureException {
        if (err is DirectRelayFailureException && err.category == DirectRelayFailureCategory.STREAM_EOF) {
            return DirectRelayFailureException(
                DirectRelayFailureCategory.HTTP_ERROR,
                code,
                "中转站报错（HTTP $code）：响应体积过大",
            )
        }
        return DirectRelayFailureException(
            DirectRelayFailureCategory.HTTP_ERROR,
            code,
            "中转站报错（HTTP $code）：错误响应读取中断",
        )
    }

    internal fun fromProviderStreamError(error: JsonElement): DirectRelayFailureException {
        val code = extractWhitelistedCodeFromElement(error)
        val detail = if (code != null) "中转站流式返回错误（$code），请重试或切换渠道" else "中转站流式返回错误，请重试或切换渠道"
        return DirectRelayFailureException(DirectRelayFailureCategory.PROVIDER_STREAM_ERROR, -1, detail)
    }

    internal fun fromTransportException(err: Exception): DirectRelayFailureException {
        if (err is DirectRelayFailureException) return err
        if (err is SocketTimeoutException || err is InterruptedIOException) {
            return DirectRelayFailureException(DirectRelayFailureCategory.TIMEOUT, -1, "中转站响应超时，请稍后重试")
        }
        if (err is SseFrameLimitException) {
            return DirectRelayFailureException(DirectRelayFailureCategory.STREAM_EOF, -1, "流式事件超过安全上限")
        }
        return when (err) {
            is UnknownHostException -> DirectRelayFailureException(
                DirectRelayFailureCategory.NETWORK_IO, -1, "无法解析中转站域名，请检查网络或配置",
            )
            is ConnectException -> DirectRelayFailureException(
                DirectRelayFailureCategory.NETWORK_IO, -1, "无法连接中转站服务器，请检查网络或切换渠道",
            )
            is SSLException -> DirectRelayFailureException(
                DirectRelayFailureCategory.NETWORK_IO, -1, "中转站安全连接（TLS）握手失败",
            )
            is IllegalArgumentException -> DirectRelayFailureException(
                DirectRelayFailureCategory.INVALID_CONFIG, -1, "中转配置参数无效，请检查接口设置",
            )
            else -> DirectRelayFailureException(
                DirectRelayFailureCategory.NETWORK_IO, -1, "中转连接中断，请检查网络后重试",
            )
        }
    }

    fun classify(
        error: Throwable,
        rawMessage: String? = error.message,
        apiKey: String = "",
        fallback: String = "直连生成中断",
    ): DirectRelayFailureInfo {
        if (error is CancellationException) {
            return DirectRelayFailureInfo(DirectRelayFailureCategory.CANCELLED, -1, "直连生成已中止")
        }
        if (error is DirectRelayFailureException) {
            val safe = redactSecret(error.message.orEmpty(), apiKey).trim().take(220).ifEmpty { fallback }
            return DirectRelayFailureInfo(error.category, error.httpStatus, safe)
        }
        if (error is SocketTimeoutException || error is InterruptedIOException) {
            return DirectRelayFailureInfo(DirectRelayFailureCategory.TIMEOUT, -1, "中转站响应超时，请稍后重试")
        }
        if (error is UnknownHostException || error is ConnectException || error is SSLException) {
            val typed = fromTransportException(error as Exception)
            return DirectRelayFailureInfo(typed.category, -1, typed.message.orEmpty())
        }
        val clean = redactSecret(rawMessage.orEmpty(), apiKey).trim().take(220).ifEmpty { fallback }
        val category = when {
            "超时" in clean -> DirectRelayFailureCategory.TIMEOUT
            "重定向" in clean -> DirectRelayFailureCategory.REDIRECT
            "提前结束" in clean || "超过安全上限" in clean -> DirectRelayFailureCategory.STREAM_EOF
            "返回空正文" in clean || "返回空响应" in clean -> DirectRelayFailureCategory.EMPTY_BODY
            "解析中转站" in clean -> DirectRelayFailureCategory.JSON_PARSE
            "流式返回错误" in clean -> DirectRelayFailureCategory.PROVIDER_STREAM_ERROR
            "会话分支已变化" in clean || "提交冲突" in clean || "已被接管" in clean || "已被另一回合接管" in clean ->
                DirectRelayFailureCategory.BRANCH_CONFLICT
            "中转配置" in clean || "中转凭据" in clean || "中转模型" in clean || "敏感凭据" in clean ->
                DirectRelayFailureCategory.INVALID_CONFIG
            error is IOException -> DirectRelayFailureCategory.NETWORK_IO
            else -> DirectRelayFailureCategory.UNKNOWN
        }
        return DirectRelayFailureInfo(category, -1, clean)
    }

    private fun extractWhitelistedCode(rawBody: String, json: Json): String? {
        val obj = try {
            json.parseToJsonElement(rawBody) as? JsonObject
        } catch (invalid: SerializationException) {
            null
        } ?: return null
        return extractWhitelistedCodeFromElement(obj["error"] ?: obj)
    }

    private fun extractWhitelistedCodeFromElement(element: JsonElement): String? {
        val obj = element as? JsonObject ?: return null
        for (key in listOf("code", "type", "status")) {
            val raw = (obj[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim() ?: continue
            val lower = raw.lowercase()
            if (lower in knownErrorCodes) return lower
        }
        return null
    }
}
