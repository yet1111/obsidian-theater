package com.ye.zhijiantheater.ui

import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.data.relay.CacheHitProbeStatus
import com.ye.zhijiantheater.data.relay.DirectRelayCachePolicy
import com.ye.zhijiantheater.data.relay.DirectRelayProtocol
import com.ye.zhijiantheater.data.relay.DirectSystemPromptMode
import com.ye.zhijiantheater.data.relay.RelayCacheIdentity
import com.ye.zhijiantheater.data.relay.RelayCacheProbeSummary
import com.ye.zhijiantheater.data.relay.RelayChannelCacheSnapshot
import com.ye.zhijiantheater.data.relay.RelayChannelKey
import com.ye.zhijiantheater.data.relay.SystemPromptProbeStatus
import com.ye.zhijiantheater.data.relay.parseRelayModelId

internal object RelayCacheDiagnosticsLogic {
    const val probeCost = "约 2～8 次极短请求，含不兼容字段降级、重新预热和复测"

    fun scopeNotice(isLocalWorkspace: Boolean): String? =
        if (isLocalWorkspace) null else "缓存策略与体检仅本机直连 / 离线金库生效"

    fun model(profile: RelayProfile, override: String?): String =
        override?.trim()?.takeIf(String::isNotBlank) ?: profile.defaultModel.trim().ifBlank {
            profile.models.firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        }

    fun identity(owner: String, profile: RelayProfile, selected: String?): RelayCacheIdentity? {
        if (owner.isBlank() || profile.id.isBlank()) return null
        val protocol = DirectRelayProtocol.fromWireOrNull(profile.protocol) ?: return null
        val url = DirectRelayCachePolicy.normalizeChannelEndpoint(protocol, profile.baseUrl) ?: return null
        return RelayCacheIdentity(RelayChannelKey(owner, profile.id, protocol, url), model(profile, selected))
    }

    fun current(state: TheaterUiState, id: String): RelayCacheIdentity? {
        val profile = state.relay.relays.firstOrNull { it.id == id } ?: return null
        val selected = state.connection.config.selectedModel.ifBlank {
            if (state.route == AppRoute.THEATER) state.session.theater?.activeModel.orEmpty() else ""
        }
        val upstream = parseRelayModelId(selected)?.takeIf { profile.enabled && it.first == id }?.second
        return identity(state.connection.workspace.ownerKey, profile, upstream)
    }

    fun snapshotNotice(snapshot: Async<RelayChannelCacheSnapshot>): String? = when (snapshot) {
        Async.Idle, is Async.Loading -> "正在读取该渠道的缓存策略…"
        is Async.Error -> "缓存策略读取或保存失败：" + snapshot.message
        is Async.Success -> null
    }

    fun recommendation(summary: RelayCacheProbeSummary, currentMode: String): String {
        val userTurn = DirectSystemPromptMode.fromWireOrDefault(currentMode) == DirectSystemPromptMode.USER_TURN
        return when (SystemPromptProbeStatus.fromWire(summary.systemStatus)) {
            SystemPromptProbeStatus.SWALLOWED -> if (userTurn) "该站会吞掉标准 system，当前已开启「首轮对话注入」且实测生效。"
                else "该站会吞掉标准 system，建议切换为已验证的「首轮对话注入」。"
            SystemPromptProbeStatus.INCONCLUSIVE -> "回复未严格匹配校验码，建议实聊核验。"
            SystemPromptProbeStatus.SUPPORTED -> when (CacheHitProbeStatus.fromWire(summary.cacheStatus)) {
                CacheHitProbeStatus.HIT -> "标准 system 生效，本次命中缓存。"
                CacheHitProbeStatus.NO_HIT -> "标准 system 生效，接口明确返回缓存命中 0 tok。"
                CacheHitProbeStatus.NO_USAGE -> "标准 system 生效，接口未返回缓存计数字段。"
                CacheHitProbeStatus.INCOMPARABLE -> "标准 system 生效，复测前缀仍有变化，无法比较缓存命中。"
            }
        }
    }
}
