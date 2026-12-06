package com.ye.zhijiantheater.data.relay

import com.ye.zhijiantheater.data.model.RelayProfile

interface RelayCacheDiagnosticsPort {
    val cacheOwnerKey: String
    suspend fun readRelayCacheSnapshot(target: RelayCacheIdentity): RelayChannelCacheSnapshot
    suspend fun updateRelayCachePreference(
        target: RelayCacheIdentity,
        stickyRoutingPref: RelayCacheHintPref?,
        cacheControlPref: RelayCacheHintPref?,
    ): RelayChannelCacheSnapshot

    suspend fun probeLocalRelayCache(
        profile: RelayProfile,
        modelOverride: String? = null,
        ownerKey: String = cacheOwnerKey,
    ): DirectRelayProbeOutcome
}
