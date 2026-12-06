package com.ye.zhijiantheater.data.network

import com.ye.zhijiantheater.data.local.ConnectionConfig
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException

internal object GatewayIdentityLogic {
    fun matches(pinnedId: String, candidateId: String): Boolean =
        pinnedId.isNotBlank() && candidateId.isNotBlank() && pinnedId == candidateId

    fun isLoopback(url: String): Boolean =
        url.toHttpUrlOrNull()?.host in setOf("127.0.0.1", "localhost")

    fun canonicalOrigin(url: String): String? = url.trim().toHttpUrlOrNull()?.let {
        "${it.scheme}://${it.host}:${it.port}"
    }

    fun sameOrigin(first: String, second: String): Boolean {
        val origin = canonicalOrigin(first) ?: return false
        return origin == canonicalOrigin(second)
    }

    fun isSavedOrigin(url: String, primaryUrl: String, lanUrl: String): Boolean {
        val origin = canonicalOrigin(url) ?: return false
        return origin == canonicalOrigin(primaryUrl) || origin == canonicalOrigin(lanUrl)
    }

    fun acceptsNotification(sourceId: String?, pinnedId: String): Boolean {
        val pin = pinnedId.trim()
        val src = sourceId?.trim().orEmpty()
        return if (pin.isEmpty()) src.isEmpty() else src == pin
    }

    fun requireCurrentSavedKey(config: ConnectionConfig, pinnedId: String, submittedKey: String) {
        if (config.gatewayId.trim() != pinnedId || config.accessKey != submittedKey) throw SavedKeyGatewayMismatchException()
    }

    fun canMigrate(accessKey: String, pinnedId: String, candidateId: String, trusted: Boolean): Boolean =
        accessKey.isNotBlank() && pinnedId.isBlank() && candidateId.isNotBlank() && trusted

    fun nonConnectionFailure(error: Throwable?): Exception? = (error as? Exception)?.takeUnless {
        it is IOException && it !is GatewayHttpException && it !is GatewayAuthException
    }
}
