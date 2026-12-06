package com.ye.zhijiantheater.data.network

import okhttp3.HttpUrl

internal object GatewayRelayExportLogic {
    fun requireSecureClaimUrl(url: HttpUrl) {
        if (!url.isHttps && url.host !in setOf("127.0.0.1", "localhost", "::1")) {
            throw GatewayHttpException("仅支持通过 HTTPS 或 USB 本地隧道导出密钥")
        }
    }
}
