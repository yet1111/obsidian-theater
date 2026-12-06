package com.ye.zhijiantheater

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal object GatewayImageCacheLogic {
    fun requestKey(url: String, gatewayId: String, sharedOrigin: Boolean): String? {
        if (sharedOrigin || gatewayId.isBlank()) return relativeKey(url, gatewayId)
        val originKey = relativeKey(url) ?: return null
        return "gw:${gatewayId.length}:$gatewayId:$originKey"
    }

    fun relativeKey(url: String, gatewayId: String = ""): String? {
        val parsed = url.toHttpUrlOrNull() ?: return null
        if (!parsed.encodedPath.startsWith("/__app_api/")) return null
        val relative = parsed.encodedPath + (parsed.encodedQuery?.let { "?$it" } ?: "")
        val gw = gatewayId.trim()
        if (gw.isNotEmpty()) return "gw:${gw.length}:$gw:$relative"
        val origin = parsed.newBuilder().username("").password("").encodedPath("/").query(null).fragment(null)
            .build().toString().removeSuffix("/")
        return "origin:${origin.length}:$origin:$relative"
    }
}
