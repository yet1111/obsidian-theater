package com.ye.zhijiantheater.data

import com.ye.zhijiantheater.data.local.ConnectionConfig
import com.ye.zhijiantheater.data.network.GatewayIdentityLogic
import com.ye.zhijiantheater.data.model.TheaterResponse
import com.ye.zhijiantheater.data.network.GatewayAuthException
import com.ye.zhijiantheater.data.network.GatewayHttpException
import kotlinx.serialization.SerializationException
import java.io.IOException

internal object TheaterCacheLogic {
    const val MAX_MESSAGES = 400

    fun isOfflineFailure(error: Exception): Boolean =
        error is IOException && error !is GatewayHttpException &&
            error !is GatewayAuthException && error !is SerializationException

    fun shouldSealLegacy(previous: String, old: ConnectionConfig,
        url: String, key: String): Boolean = previous.isBlank() && old.accessKey.isNotBlank() &&
        (key != old.accessKey || !GatewayIdentityLogic.isSavedOrigin(url, old.primaryUrl, old.lanUrl))

    fun scopedKey(gatewayId: String, rawKey: String): String {
        val gw = gatewayId.trim()
        return "gw:${gw.length}:$gw:$rawKey"
    }

    fun stateKey(kind: String, vararg ids: String): String =
        kind + ids.joinToString("") { ":${it.length}:$it" }

    fun merge(old: TheaterResponse?, response: TheaterResponse): TheaterResponse {
        val previous = old?.takeIf {
            it.project.id == response.project.id && it.activeSessionId == response.activeSessionId &&
                it.activeSource == response.activeSource
        }
        val overlap = response.messages.firstOrNull()?.id?.let { id ->
            previous?.messages?.indexOfFirst { it.id == id }
        } ?: -1
        val merged = if (response.hasMore && previous != null && overlap > 0) {
            response.copy(messages = previous.messages.take(overlap) + response.messages, hasMore = previous.hasMore)
        } else {
            response
        }
        return merged.copy(
            messages = merged.messages.takeLast(MAX_MESSAGES),
            hasMore = merged.hasMore || merged.messages.size > MAX_MESSAGES,
        )
    }
}
