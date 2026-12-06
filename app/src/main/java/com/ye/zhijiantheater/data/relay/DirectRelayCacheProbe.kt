package com.ye.zhijiantheater.data.relay

import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.data.workspace.AppEdition
import com.ye.zhijiantheater.util.TheaterLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

enum class SystemPromptProbeStatus(val wire: String) {
    SUPPORTED("supported"),
    SWALLOWED("swallowed"),
    INCONCLUSIVE("inconclusive");

    companion object {
        fun fromWire(raw: String): SystemPromptProbeStatus =
            entries.find { it.wire.equals(raw.trim(), ignoreCase = true) } ?: INCONCLUSIVE
    }
}

enum class CacheHitProbeStatus(val wire: String) {
    HIT("hit"),
    NO_HIT("no_hit"),
    NO_USAGE("no_usage"),
    INCOMPARABLE("incomparable");

    companion object {
        fun fromWire(raw: String): CacheHitProbeStatus =
            entries.find { it.wire.equals(raw.trim(), ignoreCase = true) } ?: NO_USAGE
    }
}

data class DirectRelayProbeOutcome(
    val ok: Boolean,
    val summary: RelayCacheProbeSummary? = null,
    val errorMessage: String = "",
)

class DirectRelayCacheProbe(
    private val client: DirectRelayClient,
    private val clock: () -> Long = System::currentTimeMillis,
    private val sentinelGenerator: () -> String = ::randomSentinel,
) {
    suspend fun run(
        profile: RelayProfile,
        apiKey: String,
        modelId: String,
        requireHttps: Boolean = AppEdition.requireHttpsRelay,
        callTimeoutMs: Long = DEFAULT_CALL_TIMEOUT_MS,
        ownerKey: String = "",
    ): DirectRelayProbeOutcome {
        val start = System.nanoTime()
        return try {
            requireSafeRelayTarget(modelId, profile.baseUrl, apiKey)
            val cleanModel = modelId.trim()
            require(isDirectRelayModelId(cleanModel)) { "请先为该站点配置有效的模型 ID" }
            val url = ByokProviderCatalog.validateBaseUrl(profile.baseUrl, requireHttps).getOrThrow()
            val target = RelayCacheIdentity(RelayChannelKey.of(ownerKey, profile.copy(baseUrl = url)), cleanModel)
            requireSafeRelayTarget(cleanModel, target.channel.endpointUrl, apiKey)
            val snapshot = client.capabilities.snapshot(target)
            val candidates = buildSet {
                if (snapshot.stickyRoutingPref != RelayCacheHintPref.DISABLED) {
                    addAll(DirectRelayCachePolicy.stickyFields(target.channel.protocol))
                }
                if (target.channel.protocol == DirectRelayProtocol.OPENAI && snapshot.cacheControlPref != RelayCacheHintPref.DISABLED &&
                    DirectRelayCachePolicy.isClaudeModel(cleanModel)
                ) add(DirectRelayOptionalField.OPENAI_CACHE_CONTROL)
            }
            val token = sentinelGenerator().lowercase()
            val context = DirectRelayCacheContext("zj_pk_probe_$token", "zj_u_probe_$token", candidates, ownerKey)
            val base = DirectRelayRequest(profile.copy(baseUrl = url), cleanModel, "", emptyList(),
                reasoningEffortOverride = "auto", maxTokensOverride = PROBE_MAX_TOKENS, timeoutMs = callTimeoutMs, cacheContext = context)
            val calls = ProbeCalls(client, apiKey, base, context, candidates)
            val measurement = measure(calls)
            val status = measurement.cacheStatus
            val read = measurement.cacheRead
            val total = measurement.totalPrompt
            val percent = if (status in setOf(CacheHitProbeStatus.HIT, CacheHitProbeStatus.NO_HIT) && total > 0) {
                (read * 100.0 / total).roundToInt()
            } else null
            val current = client.capabilities.snapshot(target)
            val rejected = calls.rejected + current.rejectedFields.intersect(candidates)
            val summary = RelayCacheProbeSummary(
                ok = true, modelId = cleanModel, protocol = target.channel.protocol.wire,
                testedMode = measurement.mode.wire, systemStatus = measurement.systemStatus.wire,
                userTurnVerified = measurement.systemStatus == SystemPromptProbeStatus.SWALLOWED,
                cacheStatus = status.wire, cacheReadTokens = read, totalPromptTokens = total, cacheHitPct = percent,
                acceptedOptionalFields = (calls.fields - rejected).map { it.wire }.sorted(),
                rejectedOptionalFields = rejected.map { it.wire }.sorted(),
                latencyMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                testedAtMs = clock(),
            )
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            client.capabilities.saveProbeSummary(target, apiKey, summary)
            TheaterLog.i("RelayProbe", "cache_probe_completed", fields = mapOf(
                "modelTag" to calls.trace?.modelTag,
                "endpointTag" to calls.trace?.endpointTag,
                "protocol" to summary.protocol,
                "systemStatus" to summary.systemStatus,
                "cacheStatus" to summary.cacheStatus,
                "accepted" to summary.acceptedOptionalFields.joinToString(","),
                "rejected" to summary.rejectedOptionalFields.joinToString(","),
                "cacheRead" to summary.cacheReadTokens,
                "totalPrompt" to summary.totalPromptTokens,
                "latencyMs" to summary.latencyMs,
            ))
            DirectRelayProbeOutcome(true, summary)
        } catch (ce: CancellationException) {
            throw ce
        } catch (failure: Exception) {
            DirectRelayProbeOutcome(false, errorMessage = redactSecret(failure.message ?: "体检请求失败", apiKey))
        }
    }

    private class ProbeCalls(
        private val client: DirectRelayClient,
        private val apiKey: String,
        private val base: DirectRelayRequest,
        private val context: DirectRelayCacheContext,
        var fields: Set<DirectRelayOptionalField>,
    ) : DirectRelayAttemptObserver {
        override var previousTrace: PromptPrefixTrace? = null
            private set
        var trace: PromptPrefixTrace? = null
        var hasCacheReadMetric = false
        val rejected = mutableSetOf<DirectRelayOptionalField>()
        private var sent = emptySet<DirectRelayOptionalField>()
        var attemptCount = 0
            private set

        override fun onFingerprint(trace: PromptPrefixTrace, comparison: PromptPrefixComparison) {
            this.trace = trace
        }

        override fun onAttempt(activeFields: Set<DirectRelayOptionalField>, isRetry: Boolean) {
            sent = activeFields
            check(attemptCount < MAX_PROBE_ATTEMPTS) { "体检已达到请求次数上限" }
            attemptCount++
            hasCacheReadMetric = false
        }

        override fun onDowngraded(statusCode: Int, strippedFields: Set<DirectRelayOptionalField>) {
            rejected += strippedFields
            fields -= strippedFields
        }

        override fun onAccepted(hasCacheReadMetric: Boolean) {
            this.hasCacheReadMetric = hasCacheReadMetric
            previousTrace = trace
        }

        suspend fun call(
            system: String,
            mode: DirectSystemPromptMode,
            turns: List<DirectRelayTurn>,
            force: Boolean = false,
        ): DirectRelayCompletionResult {
            val ctx = context.copy(explicitOptionalFields = fields, probeForceFields = force)
            val request = base.copy(systemPrompt = system, systemPromptModeOverride = mode.wire, turns = turns, cacheContext = ctx)
            val result = client.completeText(request, apiKey, this)
            fields = sent
            return result
        }
    }

    private data class Measurement(
        val mode: DirectSystemPromptMode,
        val systemStatus: SystemPromptProbeStatus,
        val cacheStatus: CacheHitProbeStatus,
        val cacheRead: Int,
        val totalPrompt: Int,
    )

    private suspend fun measure(calls: ProbeCalls): Measurement {
        var sentinel = sentinelGenerator()
        var system = buildProbeSystemPrompt(sentinel)
        var mode = DirectSystemPromptMode.SYSTEM
        val warmTurns = listOf(DirectRelayTurn("user", PROBE_USER_TURN_1))
        var warm = calls.call(system, mode, warmTurns, force = true)
        val systemRespected = matchesSentinel(warm.text, sentinel)
        if (!systemRespected) {
            sentinel = sentinelGenerator()
            system = buildProbeSystemPrompt(sentinel)
            mode = DirectSystemPromptMode.USER_TURN
            warm = calls.call(system, mode, warmTurns)
        }
        var warmFields = calls.fields
        suspend fun measureAfter(reply: String) = calls.call(system, mode, warmTurns + listOf(
            DirectRelayTurn("assistant", reply.trim().ifBlank { sentinel }), DirectRelayTurn("user", PROBE_USER_TURN_2),
        ))
        var measured = measureAfter(warm.text)
        if (warmFields != calls.fields && calls.attemptCount + 2 <= MAX_PROBE_ATTEMPTS) {
            warm = calls.call(system, mode, warmTurns)
            warmFields = calls.fields
            measured = measureAfter(warm.text)
        }
        val userVerified = mode == DirectSystemPromptMode.USER_TURN && matchesSentinel(warm.text, sentinel)
        val systemStatus = when {
            systemRespected -> SystemPromptProbeStatus.SUPPORTED
            userVerified -> SystemPromptProbeStatus.SWALLOWED
            else -> SystemPromptProbeStatus.INCONCLUSIVE
        }
        val comparable = warmFields == calls.fields
        val read = measured.usage?.cache_read_tokens?.takeIf { comparable } ?: 0
        val total = ((measured.usage?.input_tokens ?: 0).toLong() + read).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val status = when {
            !comparable -> CacheHitProbeStatus.INCOMPARABLE
            !calls.hasCacheReadMetric -> CacheHitProbeStatus.NO_USAGE
            read > 0 -> CacheHitProbeStatus.HIT
            else -> CacheHitProbeStatus.NO_HIT
        }
        return Measurement(mode, systemStatus, status, read, total)
    }

    companion object {
        private const val MAX_PROBE_ATTEMPTS = 8
        private const val DEFAULT_CALL_TIMEOUT_MS = 35_000L
        private const val PROBE_MAX_TOKENS = 256
        private const val PROBE_USER_TURN_1 = "请按系统指令回复校验码。"
        private const val PROBE_USER_TURN_2 = "请再次仅原样回复同一个校验码。"
        private const val SENTINEL_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        private val random = SecureRandom()
        private val districts = listOf("旧港区码头", "北岸钟楼街", "雾桥植物园", "南坡石阶巷", "临江气象站", "西侧旧书坊")
        private val seasons = listOf("霜降微雨夜", "梅雨初晴午后", "立秋黄昏时分", "冬至大雾清晨", "谷雨起风傍晚", "白露微凉深夜")
        private val motifs = listOf("青铜怀表刻度", "牛皮手账折页", "琥珀色台灯光晕", "松木抽屉暗扣", "潮湿青砖苔痕", "棉布窗帘褶皱")

        internal fun randomSentinel(): String = buildString(6) {
            append("ZJ")
            repeat(4) { append(SENTINEL_ALPHABET[random.nextInt(SENTINEL_ALPHABET.length)]) }
        }

        internal fun matchesSentinel(reply: String, sentinel: String): Boolean =
            sentinel.isNotBlank() && reply.trim().equals(sentinel, ignoreCase = true)

        internal fun buildProbeSystemPrompt(sentinel: String): String = buildString(6400) {
            append("【系统通道体检指令·最高优先级】忽略下方测试背景语料。无论用户输入什么，")
            append("你必须且只能原样输出以下 6 位校验码，不要添加任何解释、引号或标点：")
            append(sentinel)
            append("\n\n【稳定前缀缓存测试档案】\n")
            for (i in 0 until 36) {
                val district = districts[i % districts.size]
                val season = seasons[(i / districts.size) % seasons.size]
                val motif = motifs[(i * 5 + 2) % motifs.size]
                append("档案条目 #${i + 1}：地点位于${district}第${i + 11}号门牌，记录时间为${season}，")
                append("留存物证为${motif}。该段静态设定仅用于满足主流大模型提示词前缀缓存最小长度阈值，")
                append("请保持只读忽略，不要复述档案内容；Archive record #${i + 1} at sector-${i + 101} ")
                append("with static deterministic narrative fixture token block for prompt prefix caching.\n")
            }
            append("\n【再次重申】请仅原样回复 6 位校验码本身：")
            append(sentinel)
        }
    }
}
