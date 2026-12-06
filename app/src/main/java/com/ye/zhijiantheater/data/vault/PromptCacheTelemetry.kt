package com.ye.zhijiantheater.data.vault

import com.ye.zhijiantheater.data.model.TokenUsage
import com.ye.zhijiantheater.data.relay.DirectRelayAttemptObserver
import com.ye.zhijiantheater.data.relay.DirectRelayCacheContext
import com.ye.zhijiantheater.data.relay.DirectRelayOptionalField
import com.ye.zhijiantheater.data.relay.InMemoryPromptHmacKeyProvider
import com.ye.zhijiantheater.data.relay.PrivateRelayFile
import com.ye.zhijiantheater.data.relay.PromptHmacKeyProvider
import com.ye.zhijiantheater.data.relay.PromptPrefixComparison
import com.ye.zhijiantheater.data.relay.PromptPrefixFingerprintLogic
import com.ye.zhijiantheater.data.relay.PromptPrefixTrace
import com.ye.zhijiantheater.util.TheaterLog
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

@Serializable
private data class PromptTraceStoreDocument(val version: Int, val entries: Map<String, PromptPrefixTrace>)

class PromptCacheTelemetry(
    private val keyProvider: PromptHmacKeyProvider = InMemoryPromptHmacKeyProvider(),
    traceStoreFile: File? = null,
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private class Traces {
        val baselines = linkedMapOf<String, PromptPrefixTrace>()
        var loaded = false
    }
    private val file = traceStoreFile?.canonicalFile
    private val traces = file?.let { stores.computeIfAbsent(it) { Traces() } } ?: Traces()

    internal class PreflightHandle(
        val sessionKey: String,
        override val previousTrace: PromptPrefixTrace?,
        override val logContext: Map<String, String>,
        val expectedHeadMsgId: String = "",
    ) : DirectRelayAttemptObserver {
        var wireTrace: PromptPrefixTrace? = null
            private set
        var comparison: PromptPrefixComparison? = null
            private set
        val strippedFields = mutableSetOf<DirectRelayOptionalField>()

        override fun onFingerprint(trace: PromptPrefixTrace, comparison: PromptPrefixComparison) {
            wireTrace = trace
            this.comparison = comparison
        }

        override fun onDowngraded(statusCode: Int, strippedFields: Set<DirectRelayOptionalField>) {
            this.strippedFields.addAll(strippedFields)
        }
    }

    fun stickyContext(
        ownerKey: String,
        bookId: String,
        sessionId: String,
        promptVersion: Int,
        layoutMode: String,
    ): DirectRelayCacheContext = PromptPrefixFingerprintLogic.deriveStickyCacheContext(
        keyProvider.secretKey(), ownerKey, bookId, sessionId, promptVersion, layoutMode,
    )

    internal fun preparePreflight(
        ownerKey: String,
        bookId: String,
        sessionId: String,
        projectId: String,
        requestId: String,
        headMsgId: String,
        compareAgainstStory: Boolean = true,
    ): PreflightHandle {
        val sessionKey = PromptPrefixFingerprintLogic.hmacHex(
            keyProvider.secretKey(), "session\u0000$ownerKey\u0000$bookId\u0000$sessionId",
        ).take(24)
        val previous = if (!compareAgainstStory) null else synchronized(traces) {
            try {
                ensureLoadedLocked()
                traces.baselines[sessionKey]?.takeIf { headMsgId.isNotBlank() && it.headMsgId == headMsgId }
            } catch (failure: IOException) {
                null
            }
        }
        val logContext = mapOf("projectId" to projectId, "sessionId" to sessionId, "requestId" to requestId)
        return PreflightHandle(sessionKey, previous, logContext, headMsgId)
    }

    internal fun recordTurnOutcome(
        handle: PreflightHandle,
        usage: TokenUsage?,
        committedHead: String?,
        preserveStoryBaseline: Boolean = false,
    ) {
        val wire = handle.wireTrace
        if (committedHead != null && (preserveStoryBaseline || wire != null)) {
            synchronized(traces) {
                ensureLoadedLocked()
                if (preserveStoryBaseline) {
                    val existing = traces.baselines[handle.sessionKey]
                    if (existing != null && handle.expectedHeadMsgId.isNotBlank() && existing.headMsgId == handle.expectedHeadMsgId) {
                        traces.baselines[handle.sessionKey] = existing.copy(headMsgId = committedHead, updatedAtMs = clock())
                        persistLocked()
                    }
                } else if (wire != null) {
                    traces.baselines[handle.sessionKey] = wire.copy(headMsgId = committedHead, updatedAtMs = clock())
                    while (traces.baselines.size > MAX_TRACES) {
                        val oldest = traces.baselines.minByOrNull { it.value.updatedAtMs } ?: break
                        traces.baselines.remove(oldest.key)
                    }
                    persistLocked()
                }
            }
        }
        val input = usage?.input_tokens ?: 0
        val cached = usage?.cache_read_tokens ?: 0
        val totalPrompt = input.toLong() + cached
        val hitPct = if (totalPrompt > 0) (cached * 100.0 / totalPrompt).roundToInt() else -1
        TheaterLog.i("PromptCache", "turn_cache_usage", fields = handle.logContext + mapOf(
            "prefixState" to handle.comparison?.state?.wire,
            "firstDivergedIndex" to handle.comparison?.firstDivergedIndex,
            "inputTokens" to input,
            "cacheReadTokens" to cached,
            "cacheHitPct" to hitPct,
            "outputTokens" to (usage?.output_tokens ?: 0),
            "strippedFields" to handle.strippedFields.joinToString(",") { it.wire }.ifBlank { "none" },
        ))
    }

    private fun ensureLoadedLocked() {
        if (traces.loaded) return
        val raw = file?.let(PrivateRelayFile::read)?.toString(Charsets.UTF_8)
        if (raw != null) {
            try {
                val root = json.parseToJsonElement(raw) as? JsonObject
                if ((root?.get("version") as? JsonPrimitive)?.intOrNull == 2) {
                    traces.baselines.putAll(json.decodeFromString<PromptTraceStoreDocument>(raw).entries)
                }
            } catch (invalid: IllegalArgumentException) {
                // An unusable diagnostic baseline can be replaced after a successful Room commit.
            }
        }
        traces.loaded = true
    }

    private fun persistLocked() {
        val target = file ?: return
        try {
            val document = PromptTraceStoreDocument(2, traces.baselines)
            PrivateRelayFile.replace(target, json.encodeToString(document).toByteArray(Charsets.UTF_8))
        } catch (failure: IOException) {
            TheaterLog.w("PromptCache", "trace_persistence_failed")
        }
    }

    private companion object {
        const val MAX_TRACES = 64
        val stores = ConcurrentHashMap<File, Traces>()
    }
}
