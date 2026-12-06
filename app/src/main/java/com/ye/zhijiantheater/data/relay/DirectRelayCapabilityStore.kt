package com.ye.zhijiantheater.data.relay

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable

@Serializable
data class RelayCacheProbeSummary(
    val ok: Boolean,
    val modelId: String,
    val protocol: String,
    val testedMode: String,
    val systemStatus: String,
    val userTurnVerified: Boolean = false,
    val cacheStatus: String,
    val cacheReadTokens: Int = 0,
    val totalPromptTokens: Int = 0,
    val cacheHitPct: Int? = null,
    val acceptedOptionalFields: List<String> = emptyList(),
    val rejectedOptionalFields: List<String> = emptyList(),
    val latencyMs: Int = 0,
    val testedAtMs: Long = 0L,
)

@Serializable
data class ChannelHintPreference(
    val channel: RelayChannelKey,
    val stickyRoutingPref: String = RelayCacheHintPref.AUTO.wire,
    val cacheControlPref: String = RelayCacheHintPref.AUTO.wire,
    val updatedAtMs: Long = 0L,
)

@Serializable
data class ChannelModelCapability(
    val identity: RelayCacheIdentity,
    val verifiedFields: Set<String> = emptySet(),
    val rejectedFields: Set<String> = emptySet(),
    val lastProbe: RelayCacheProbeSummary? = null,
    val updatedAtMs: Long = 0L,
) {
    fun verifiedFieldSet(): Set<DirectRelayOptionalField> =
        verifiedFields.mapNotNullTo(linkedSetOf(), DirectRelayOptionalField::fromWireOrNull)

    fun rejectedFieldSet(): Set<DirectRelayOptionalField> =
        rejectedFields.mapNotNullTo(linkedSetOf(), DirectRelayOptionalField::fromWireOrNull)
}

data class RelayChannelCacheSnapshot(
    val stickyRoutingPref: RelayCacheHintPref = RelayCacheHintPref.AUTO,
    val cacheControlPref: RelayCacheHintPref = RelayCacheHintPref.AUTO,
    val verifiedFields: Set<DirectRelayOptionalField> = emptySet(),
    val rejectedFields: Set<DirectRelayOptionalField> = emptySet(),
    val lastProbe: RelayCacheProbeSummary? = null,
)

class RelayCapabilityAttempt internal constructor(
    internal val target: RelayCacheIdentity,
    val preference: ChannelHintPreference?,
    val capability: ChannelModelCapability?,
    internal val baselineGen: Map<DirectRelayOptionalField, Long>,
    internal val probeFields: Set<DirectRelayOptionalField>,
)

interface RelayCapabilityMemory {
    suspend fun snapshot(target: RelayCacheIdentity): RelayChannelCacheSnapshot
    suspend fun setPreferences(
        channel: RelayChannelKey,
        stickyRoutingPref: RelayCacheHintPref? = null,
        cacheControlPref: RelayCacheHintPref? = null,
    )
    suspend fun beginRequest(
        target: RelayCacheIdentity,
        apiKey: String,
        forceFields: Set<DirectRelayOptionalField>,
    ): RelayCapabilityAttempt
    fun recordAccepted(attempt: RelayCapabilityAttempt, fields: Set<DirectRelayOptionalField>)
    fun recordRejected(attempt: RelayCapabilityAttempt, fields: Set<DirectRelayOptionalField>)
    fun endRequest(attempt: RelayCapabilityAttempt)
    suspend fun flush()
    suspend fun saveProbeSummary(target: RelayCacheIdentity, apiKey: String, summary: RelayCacheProbeSummary)
}

internal data class CapabilityStoreDocument(
    val preferences: List<ChannelHintPreference>,
    val capabilities: List<ChannelModelCapability>,
)

internal class RelayCapabilityStoreEngine(
    private val clock: () -> Long,
    private val loadInitial: () -> CapabilityStoreDocument?,
    private val persist: (CapabilityStoreDocument) -> Unit,
) : RelayCapabilityMemory {
    private val preferences = mutableMapOf<RelayChannelKey, ChannelHintPreference>()
    private val capabilities = LinkedHashMap<RelayCacheIdentity, ChannelModelCapability>(16, 0.75f, true)
    private class Epochs {
        val fields = mutableMapOf<DirectRelayOptionalField, Long>()
        var requests = 0
    }
    private val epochs = mutableMapOf<RelayCacheIdentity, Epochs>()
    private var generation = 0L
    private var revision = 0L
    private var persistedRevision = 0L
    private val writer = Mutex()
    @Volatile private var loaded = false

    private suspend fun ensureLoaded() {
        if (loaded) return
        withContext(Dispatchers.IO) {
            synchronized(this@RelayCapabilityStoreEngine) {
                if (!loaded) {
                    val doc = loadInitial()
                    doc?.preferences?.forEach { preferences[it.channel] = it }
                    doc?.capabilities?.forEach { capabilities[it.identity] = it }
                    prune()
                    loaded = true
                }
            }
        }
    }

    private fun prune() {
        while (capabilities.size > 128) {
            val oldest = capabilities.keys.first()
            capabilities.remove(oldest)
            epochs[oldest]?.let { active ->
                if (active.requests == 0) epochs.remove(oldest)
                else DirectRelayOptionalField.entries.forEach { active.fields[it] = ++generation }
            }
        }
    }

    override suspend fun flush() = withContext(Dispatchers.IO) {
        writer.withLock {
            val (version, doc) = synchronized(this@RelayCapabilityStoreEngine) {
                if (persistedRevision == revision) return@withLock
                revision to CapabilityStoreDocument(preferences.values.toList(), capabilities.values.toList())
            }
            persist(doc)
            persistedRevision = version
        }
    }

    private fun accessed(target: RelayCacheIdentity): ChannelModelCapability? {
        val previousLast = capabilities.entries.lastOrNull()?.key
        return capabilities[target]?.also { if (target != previousLast) revision++ }
    }

    override suspend fun snapshot(target: RelayCacheIdentity): RelayChannelCacheSnapshot {
        ensureLoaded()
        val snapshot = synchronized(this) {
            val pref = preferences[target.channel]
            val cap = accessed(target)
            RelayChannelCacheSnapshot(
                RelayCacheHintPref.fromWireOrDefault(pref?.stickyRoutingPref),
                RelayCacheHintPref.fromWireOrDefault(pref?.cacheControlPref),
                cap?.verifiedFieldSet().orEmpty(), cap?.rejectedFieldSet().orEmpty(), cap?.lastProbe,
            )
        }
        flush()
        return snapshot
    }

    override suspend fun setPreferences(
        channel: RelayChannelKey,
        stickyRoutingPref: RelayCacheHintPref?,
        cacheControlPref: RelayCacheHintPref?,
    ) {
        requireSafeRelayTarget("", channel.endpointUrl, "")
        ensureLoaded()
        synchronized(this) {
            val prev = preferences[channel] ?: ChannelHintPreference(channel)
            preferences[channel] = prev.copy(
                stickyRoutingPref = stickyRoutingPref?.wire ?: prev.stickyRoutingPref,
                cacheControlPref = cacheControlPref?.wire ?: prev.cacheControlPref,
                updatedAtMs = clock(),
            )
            if (cacheControlPref == RelayCacheHintPref.ENABLED) {
                val control = DirectRelayOptionalField.OPENAI_CACHE_CONTROL
                epochs.filterKeys { it.channel == channel }.values.forEach { it.fields[control] = ++generation }
                for ((target, cap) in capabilities.entries.toList()) {
                    if (target.channel == channel && control.wire in cap.rejectedFields) {
                        capabilities[target] = cap.copy(rejectedFields = cap.rejectedFields - control.wire, updatedAtMs = clock())
                    }
                }
            }
            revision++
        }
        flush()
    }

    override suspend fun beginRequest(
        target: RelayCacheIdentity,
        apiKey: String,
        forceFields: Set<DirectRelayOptionalField>,
    ): RelayCapabilityAttempt {
        requireSafeRelayTarget(target.modelId, target.channel.endpointUrl, apiKey)
        ensureLoaded()
        return synchronized(this) {
            val current = epochs.getOrPut(target, ::Epochs)
            forceFields.forEach { current.fields[it] = ++generation }
            current.requests++
            RelayCapabilityAttempt(target, preferences[target.channel], accessed(target), current.fields.toMap(), forceFields.toSet())
        }
    }

    @Synchronized
    override fun endRequest(attempt: RelayCapabilityAttempt) {
        val target = attempt.target
        val current = epochs[target] ?: return
        current.requests--
        if (current.requests == 0 && target !in capabilities) epochs.remove(target)
    }

    override fun recordAccepted(attempt: RelayCapabilityAttempt, fields: Set<DirectRelayOptionalField>) =
        record(attempt, fields, accepted = true)

    override fun recordRejected(attempt: RelayCapabilityAttempt, fields: Set<DirectRelayOptionalField>) =
        record(attempt, fields, accepted = false)

    @Synchronized
    private fun record(attempt: RelayCapabilityAttempt, fields: Set<DirectRelayOptionalField>, accepted: Boolean) {
        val current = epochs[attempt.target] ?: return
        val fresh = fields.filter { current.fields[it] == attempt.baselineGen[it] }
        if (fresh.isEmpty()) return
        for (field in fresh) {
            if (!accepted || field in attempt.probeFields) current.fields[field] = ++generation
        }
        val wires = fresh.map { it.wire }.toSet()
        val prev = accessed(attempt.target) ?: ChannelModelCapability(attempt.target)
        val verified = if (accepted) prev.verifiedFields + wires else prev.verifiedFields - wires
        val rejected = if (accepted) prev.rejectedFields - wires else prev.rejectedFields + wires
        if (verified != prev.verifiedFields || rejected != prev.rejectedFields) {
            capabilities[attempt.target] = prev.copy(verifiedFields = verified, rejectedFields = rejected, updatedAtMs = clock())
            revision++
            prune()
        }
    }

    override suspend fun saveProbeSummary(target: RelayCacheIdentity, apiKey: String, summary: RelayCacheProbeSummary) {
        require(summary.modelId == target.modelId && summary.protocol == target.channel.protocol.wire)
        requireSafeRelayTarget(summary.modelId, target.channel.endpointUrl, apiKey)
        ensureLoaded()
        val caller = currentCoroutineContext()
        synchronized(this) {
            caller.ensureActive()
            val prev = capabilities[target] ?: ChannelModelCapability(target)
            capabilities[target] = prev.copy(lastProbe = summary, updatedAtMs = clock())
            revision++
            prune()
        }
        flush()
    }
}

class InMemoryRelayCapabilityStore(clock: () -> Long = System::currentTimeMillis) :
    RelayCapabilityMemory by RelayCapabilityStoreEngine(clock, { null }, {})
