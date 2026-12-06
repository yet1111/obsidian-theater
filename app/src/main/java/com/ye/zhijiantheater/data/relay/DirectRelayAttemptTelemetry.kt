package com.ye.zhijiantheater.data.relay

import com.ye.zhijiantheater.util.TheaterLog
import kotlinx.serialization.json.JsonObject

internal fun logRelayPreflight(
    key: ByteArray,
    request: DirectRelayRequest,
    body: JsonObject,
    fields: RelayWireFields,
    attemptNumber: Int,
    observer: DirectRelayAttemptObserver?,
): PromptPrefixTrace {
    val trace = PromptPrefixFingerprintLogic.buildTrace(key, request, body, request.cacheContext?.promptVersion ?: 0)
    val comparison = PromptPrefixFingerprintLogic.compare(observer?.previousTrace, trace)
    observer?.onFingerprint(trace, comparison)
    val isRetry = attemptNumber > 1
    observer?.onAttempt(fields.sent, isRetry)
    TheaterLog.i("PromptCache", "preflight_fingerprint", fields = observer?.logContext.orEmpty() + mapOf(
        "attempt" to attemptNumber,
        "isRetry" to isRetry,
        "protocol" to trace.protocol,
        "layoutMode" to trace.layoutMode,
        "promptVersion" to trace.promptVersion,
        "endpointTag" to trace.endpointTag,
        "modelTag" to trace.modelTag,
        "configChanges" to comparison.configChanges.joinToString(",") { it.name.lowercase() }.ifBlank { "none" },
        "prefixState" to comparison.state.wire,
        "prevBlocks" to comparison.prevBlockCount,
        "currBlocks" to comparison.currBlockCount,
        "sharedPrefix" to comparison.sharedPrefixBlocks,
        "firstDivergedIndex" to comparison.firstDivergedIndex,
        "divergedRole" to comparison.divergedRole,
        "systemHmac" to comparison.systemHmac,
        "prefixHmac" to comparison.prefixHmac,
        "tailHmac" to comparison.tailHmac,
        "windowHmacs" to comparison.windowHmacs,
        "optionalFields" to fields.sent.joinToString(",") { it.wire }.ifBlank { "none" },
    ))
    return trace
}
