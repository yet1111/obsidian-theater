package com.ye.zhijiantheater.data.workspace

import com.ye.zhijiantheater.BuildConfig

object AppEdition {
    val isPublicEdition = BuildConfig.PUBLIC_EDITION
    val allowMacGateway = BuildConfig.ALLOW_MAC_GATEWAY
    val requireHttpsRelay = isPublicEdition
    val defaultFallbackModelId = BuildConfig.DEFAULT_FALLBACK_MODEL_ID
    val defaultFallbackModelLabel = BuildConfig.DEFAULT_FALLBACK_MODEL_LABEL
    val defaultFallbackShortLabel = BuildConfig.DEFAULT_FALLBACK_SHORT_LABEL
    val defaultPrimaryUrl = BuildConfig.DEFAULT_PRIMARY_URL
}
