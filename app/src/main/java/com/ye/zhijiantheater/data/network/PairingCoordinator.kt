package com.ye.zhijiantheater.data.network

import com.ye.zhijiantheater.data.model.BootstrapResponse
import com.ye.zhijiantheater.data.model.PingResponse
import com.ye.zhijiantheater.data.workspace.Workspace
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class VerifiedPairing(
    val primaryUrl: String,
    val lanUrl: String,
    val accessKey: String,
    val gatewayId: String,
    val bootstrap: BootstrapResponse,
)

/** Both requests use temporary credentials. Only a fully validated result may commit. */
internal class PairingCoordinator(
    private val probe: suspend (String) -> PingResponse,
    private val bootstrap: suspend (String, String) -> BootstrapResponse,
    private val commit: suspend (VerifiedPairing, () -> Boolean) -> Unit,
) {
    private val mutex = Mutex()

    suspend fun pair(url: String, accessKey: String, savedGatewayId: String = "", keyFromSavedConfig: Boolean = false,
        isCurrent: () -> Boolean): VerifiedPairing? =
        pair(url, accessKey, savedGatewayId, keyFromSavedConfig, { _, save -> save() }, isCurrent)

    suspend fun pair(
        url: String,
        accessKey: String,
        savedGatewayId: String = "",
        keyFromSavedConfig: Boolean = false,
        aroundCommit: suspend (VerifiedPairing, suspend () -> Unit) -> Unit,
        isCurrent: () -> Boolean,
    ): VerifiedPairing? = mutex.withLock {
        val cleanUrl = url.trim().trimEnd('/').ifBlank { "http://127.0.0.1:8788" }
        val cleanKey = accessKey.trim()
        require(cleanKey.isNotBlank()) { "请输入网关密钥" }
        require(GatewayIdentityLogic.canonicalOrigin(cleanUrl) != null) { "请输入有效网关地址" }
        val ping = probe(cleanUrl)
        check(ping.ok && ping.app == "zhijian-theater" && ping.gatewayId.isNotBlank()) { "网关身份无效" }
        if (savedGatewayId.isNotBlank() && keyFromSavedConfig && !GatewayIdentityLogic.matches(savedGatewayId, ping.gatewayId)) {
            throw SavedKeyGatewayMismatchException()
        }
        val response = bootstrap(cleanUrl, cleanKey)
        if (!response.ok) throw GatewayHttpException(response.error ?: "配对验证失败")
        check(GatewayIdentityLogic.matches(ping.gatewayId, response.gatewayId)) { "配对过程中网关身份发生变化" }
        currentCoroutineContext().ensureActive()
        if (!isCurrent()) return@withLock null
        val lan = if (GatewayIdentityLogic.isLoopback(cleanUrl)) {
            if (ping.lanIp.isNotBlank()) "https://${ping.lanIp}:${ping.httpsPort}" else ""
        } else {
            cleanUrl
        }
        val verified = VerifiedPairing(cleanUrl, lan, cleanKey, ping.gatewayId, response)
        if (Workspace.isLocalOwnerKey(verified.gatewayId)) throw GatewayHttpException("网关身份使用了保留前缀")
        aroundCommit(verified) { commit(verified, isCurrent) }
        verified
    }
}
