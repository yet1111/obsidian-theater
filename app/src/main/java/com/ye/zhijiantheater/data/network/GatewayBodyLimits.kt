package com.ye.zhijiantheater.data.network

import okhttp3.Response
import java.io.ByteArrayOutputStream

internal const val MAX_GATEWAY_PING_BYTES = 64 * 1024
internal const val MAX_GATEWAY_JSON_BYTES = 16 * 1024 * 1024

internal fun Response.readTextLimited(maxBytes: Int): String {
    val body = this.body ?: return ""
    val declared = body.contentLength()
    if (declared > maxBytes) {
        body.close()
        throw GatewayHttpException("网关响应体积超过安全上限")
    }
    return body.use { respBody ->
        val input = respBody.byteStream()
        val out = ByteArrayOutputStream(minOf(maxBytes, 8192))
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val read = input.read(buf)
            if (read < 0) break
            total += read
            if (total > maxBytes) {
                throw GatewayHttpException("网关响应体积超过安全上限")
            }
            out.write(buf, 0, read)
        }
        out.toString(Charsets.UTF_8.name())
    }
}
