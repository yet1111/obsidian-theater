package com.ye.zhijiantheater.data.cardforge

import com.ye.zhijiantheater.data.relay.DirectImageClient
import com.ye.zhijiantheater.data.relay.DirectImageRequest
import com.ye.zhijiantheater.data.relay.DirectRelayClient
import com.ye.zhijiantheater.data.relay.DirectRelayErrorLogic
import com.ye.zhijiantheater.data.relay.DirectRelayFailureCategory
import com.ye.zhijiantheater.data.relay.DirectRelayRequest
import com.ye.zhijiantheater.data.relay.DirectRelayTurn
import com.ye.zhijiantheater.data.relay.parseRelayModelId
import com.ye.zhijiantheater.data.relay.requireSafeRelayTarget
import com.ye.zhijiantheater.data.vault.VaultImageRelayStore
import com.ye.zhijiantheater.data.vault.VaultRelayCredentialStore
import kotlinx.coroutines.CancellationException

internal fun forgeTextExecutor(
    credentials: VaultRelayCredentialStore,
    relayClient: DirectRelayClient,
): ForgeTextExecutor {
    val chat = forgeChatExecutor(credentials, relayClient)
    return ForgeTextExecutor { ownerKey, modelSelection, systemPrompt, userPrompt, maxTokens, reasoningEffort ->
        chat.completeTurns(ownerKey, modelSelection, systemPrompt, listOf(DirectRelayTurn("user", userPrompt)), maxTokens, reasoningEffort)
    }
}

internal fun forgeChatExecutor(
    credentials: VaultRelayCredentialStore,
    relayClient: DirectRelayClient,
) = ForgeChatExecutor { ownerKey, modelSelection, systemPrompt, turns, maxTokens, reasoningEffort ->
    val (profileId, modelId) = parseRelayModelId(modelSelection)
        ?: throw CardForgeException(DirectRelayFailureCategory.INVALID_CONFIG, "请选择有效的本机中转模型")
    val credential = callForgeRelay(key = "", safeContext = "无法读取本机中转凭据，请检查通道设置") {
        credentials.resolveLocalCredential(ownerKey, profileId)
    }?.takeIf { it.profile.enabled }
        ?: throw CardForgeException(DirectRelayFailureCategory.INVALID_CONFIG, "尚未配置可用的本机中转凭据")
    callForgeRelay(credential.apiKey) {
        requireSafeRelayTarget(modelId, credential.profile.baseUrl, credential.apiKey)
        val request = DirectRelayRequest(
            profile = credential.profile,
            modelId = modelId,
            systemPrompt = systemPrompt,
            turns = turns,
            maxTokensOverride = maxTokens,
            reasoningEffortOverride = reasoningEffort,
            cacheContext = null,
        )
        relayClient.completeText(request, credential.apiKey).text
    }
}

internal fun forgeImageExecutor(
    imageRelayStore: VaultImageRelayStore?,
    imageClient: DirectImageClient,
) = ForgeImageExecutor { ownerKey, prompt, aspect ->
    val relay = try {
        imageRelayStore?.resolve(ownerKey)
    } catch (ce: CancellationException) {
        throw ce
    } catch (error: Exception) {
        null
    } ?: throw CardForgeException(DirectRelayFailureCategory.INVALID_CONFIG, "尚未配置本机直连生图通道")
    callForgeRelay(relay.apiKey) {
        requireSafeRelayTarget(relay.model, relay.baseUrl, relay.apiKey)
        val request = DirectImageRequest(
            protocol = relay.protocol,
            baseUrl = relay.baseUrl,
            apiKey = relay.apiKey,
            model = relay.model,
            promptWithRefs = prompt,
            promptWithoutRefs = prompt,
            aspect = aspect,
            refs = emptyList(),
        )
        imageClient.generateImage(request).bytes
    }
}

private suspend fun <T> callForgeRelay(key: String, safeContext: String? = null, call: suspend () -> T): T = try {
    call()
} catch (ce: CancellationException) {
    throw ce
} catch (error: Exception) {
    val failure = DirectRelayErrorLogic.classify(error, rawMessage = safeContext ?: error.message, apiKey = key)
    throw CardForgeException(failure.category, safeContext ?: failure.safeMessage)
}
