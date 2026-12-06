package com.ye.zhijiantheater.data.vault

import com.ye.zhijiantheater.data.local.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable
internal data class CoreWireOp(
    val category: CoreFactCategory, val op: CoreEventOp, val targetId: String? = null, val floor: Int, val quote: String,
    val text: String = "", val name: String = "", val role: String = "", val relation: String = "", val title: String = "",
    val detail: String = "", val actor: String = "", val kind: String = "",
)
internal data class CoreOperation(val category: CoreFactCategory, val op: CoreEventOp, val key: String,
    val payload: CoreEventPayload, val index: Int, val identity: String)
internal data class CoreExtraction(val episode: EpisodePayload, val operations: List<CoreOperation>)

internal object CoreMemoryWireParser {
    private val keys = setOf("category", "op", "targetId", "floor", "quote", "text", "name", "role", "relation",
        "title", "detail", "actor", "kind")
    private val blind = Regex("不知|没说|隐瞒|瞒着|以为|没告诉|未告知|装作不知|还没发现|蒙在鼓里|没察觉")
    private val resolved = Regex("兑现|完成|揭晓|办妥|如约|履约|已还|归还|实现|揭开|达成|如期")
    private val notResolved = Regex("(尚未|还没|并未|没有|未能|不能|无法|未|没|不)(曾|能|如期)?(兑现|完成|揭晓|办妥|归还|实现|达成)")
    private val terms = Regex("[\\p{L}\\p{N}]{2,}")

    fun parse(raw: String, nodes: List<VaultMessageEntity>, credential: String, visible: Map<String, CoreFact>,
        finishReason: String? = null): CoreExtraction {
        require(finishReason == null || finishReason == "stop")
        require(raw.length <= 12288 && (credential.isEmpty() || credential !in raw))
        val body = EpisodeContent.unwrapCodeFence(raw)
        EpisodeContent.requireUniqueKeys(body, maxDepth = 12)
        val obj = Json.parseToJsonElement(body).jsonObject
        scan(obj, credential)
        val ops = obj["coreOps"]?.jsonArray.orEmpty()
        require(ops.size <= 6)
        ops.forEach { require(it is JsonObject && keys.containsAll(it.keys) && it.values.all { field -> field is JsonPrimitive }) }
        val episode = EpisodeContent.parse(JsonObject(obj - "coreOps").toString(), nodes, credential)
        val valid = ops.mapIndexedNotNull { index, item ->
            try {
                val floor = item.jsonObject["floor"] as? JsonPrimitive
                require(floor != null && !floor.isString && floor.intOrNull != null)
                require(item.jsonObject.all { (k, v) -> k == "floor" || (v as? JsonPrimitive)?.isString == true })
                validate(Json.decodeFromJsonElement<CoreWireOp>(item), index, nodes, visible)
            } catch (invalid: IllegalArgumentException) {
                null
            }
        }
        val counts = valid.groupingBy { it.identity }.eachCount()
        return CoreExtraction(episode, valid.filter { counts[it.identity] == 1 })
    }

    private fun scan(node: JsonElement, credential: String, depth: Int = 0) {
        require(depth <= 12)
        fun safe(s: String) = require(CoreKeys.safe(s) && (credential.isEmpty() || credential !in s))
        when (node) {
            is JsonObject -> node.forEach { (key, value) ->
                safe(key)
                scan(value, credential, depth + 1)
            }
            is JsonArray -> node.forEach { scan(it, credential, depth + 1) }
            is JsonPrimitive -> safe(node.content)
        }
    }

    internal fun evidence(payload: CoreEventPayload, category: CoreFactCategory, op: CoreEventOp,
        nodes: List<VaultMessageEntity>, target: CoreEventPayload? = null) {
        val quote = requireNotNull(payload.quote)
        val row = requireNotNull(nodes.getOrNull(requireNotNull(payload.floor) - 1))
        require(CoreKeys.safe(quote) && quote.isNotBlank() && quote.codePointCount(0, quote.length) <= 80 && quote in row.text)
        val normalized = EpisodeContent.normalize(row.text)
        if (category == CoreFactCategory.CAST) require(EpisodeContent.normalize(payload.name) in normalized)
        if (category == CoreFactCategory.KNOWLEDGE) {
            require(EpisodeContent.normalize(payload.actor) in normalized || payload.actor in setOf("女主", "主角"))
            if (payload.kind == "BLIND_SPOT") require(blind.containsMatchIn(quote))
        }
        if (op == CoreEventOp.RESOLVE) {
            val words = terms.findAll(target?.display().orEmpty()).map { it.value }.distinct().count { it in quote }
            require(!notResolved.containsMatchIn(quote) && (resolved.containsMatchIn(quote) || words >= 2))
        }
    }

    private fun validate(w: CoreWireOp, index: Int, nodes: List<VaultMessageEntity>, visible: Map<String, CoreFact>): CoreOperation {
        require(w.op == CoreEventOp.UPSERT || w.op == CoreEventOp.RESOLVE)
        val target = w.targetId?.let { requireNotNull(visible[it]) }
        if (target != null) require(target.event.category == w.category && !target.removed && !target.resolved)
        val value = if (w.op == CoreEventOp.RESOLVE) {
            require(w.category in setOf(CoreFactCategory.ARRANGEMENT, CoreFactCategory.ECHO))
            requireNotNull(target?.value).copy(floor = w.floor, quote = w.quote)
        } else CoreEventPayload(w.text, w.name, w.role, w.relation, w.title, w.detail, w.actor, w.kind,
            w.floor, w.quote).checked(w.category)
        evidence(value, w.category, w.op, nodes, target?.value)
        fun identity(payload: CoreEventPayload) =
            EpisodeContent.normalize(payload.name.ifEmpty { payload.title }.ifEmpty { payload.actor + "|" + payload.text })
        val existing = visible.values.filter { fact ->
            fact.event.category == w.category && fact.value?.let { identity(it) == identity(value) } == true
        }
        require(w.targetId != null || existing.size <= 1)
        val key = w.targetId ?: existing.singleOrNull()?.event?.factKey ?: CoreKeys.allocate(w.category)
        require(CoreKeys.valid(w.category, key))
        val identity = if (key in visible || !CoreKeys.prefix(w.category).endsWith(':')) key else w.category.name + ":" + identity(value)
        return CoreOperation(w.category, w.op, key, value, index, identity)
    }
}
