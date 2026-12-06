package com.ye.zhijiantheater.data.vault

import com.ye.zhijiantheater.data.local.*
import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
internal data class CoreEventPayload(
    val text: String = "", val name: String = "", val role: String = "", val relation: String = "",
    val title: String = "", val detail: String = "", val actor: String = "", val kind: String = "",
    val floor: Int? = null, val quote: String? = null, val removedThreadHashes: List<String> = emptyList(),
) {
    fun display() = listOf(name, role, relation, title, detail, actor, kind, text).filter(String::isNotBlank).joinToString(" · ")
    fun threadHashes() = (removedThreadHashes + listOf(text, title, detail).filter(String::isNotBlank)
        .map(EpisodeContent::threadHash)).distinct()

    fun checkRemoval() {
        require(this == CoreEventPayload(removedThreadHashes = removedThreadHashes))
        require(removedThreadHashes.size in 1..3 && removedThreadHashes.all { it.matches(Regex("[a-f0-9]{64}")) })
    }

    fun checked(category: CoreFactCategory): CoreEventPayload {
        require(removedThreadHashes.isEmpty())
        val values = listOf(text, name, role, relation, title, detail, actor, kind)
        require(values.all { it.length <= 240 && it == it.trim() && CoreKeys.safe(it) })
        when (category) {
            CoreFactCategory.CAST -> require(name.isNotBlank() && listOf(text, title, detail, actor, kind).all(String::isEmpty))
            CoreFactCategory.ECHO -> require(title.isNotBlank() && listOf(text, name, role, relation, actor, kind).all(String::isEmpty))
            CoreFactCategory.KNOWLEDGE -> require(actor.isNotBlank() && text.isNotBlank() && kind in setOf("KNOWN", "BLIND_SPOT")
                && listOf(title, detail, name, role, relation).all(String::isEmpty))
            else -> require(text.isNotBlank() && values.drop(1).all(String::isEmpty))
        }
        return this
    }
}

internal object CoreKeys {
    fun safe(s: String) = s.codePoints().noneMatch { it in 0xD800..0xDFFF || Character.isISOControl(it) }
    fun prefix(category: CoreFactCategory) = when (category) {
        CoreFactCategory.STOP_POINT -> "stop_point"
        CoreFactCategory.RELATION -> "relation"
        CoreFactCategory.ARRANGEMENT -> "arr:"
        CoreFactCategory.CAST -> "cast:"
        CoreFactCategory.ECHO -> "echo:"
        CoreFactCategory.KNOWLEDGE -> "know:"
    }
    fun valid(category: CoreFactCategory, key: String): Boolean {
        val prefix = prefix(category)
        return if (prefix.endsWith(':')) key.startsWith(prefix) && key.removePrefix(prefix).matches(Regex("[a-f0-9]{12}"))
        else key == prefix
    }
    fun allocate(category: CoreFactCategory): String {
        val prefix = prefix(category)
        return if (prefix.endsWith(':')) prefix + UUID.randomUUID().toString().replace("-", "").take(12) else prefix
    }
}

internal data class CoreFact(val event: VaultCoreEventEntity, val value: CoreEventPayload?, val resolved: Boolean, val removed: Boolean)
internal data class CoreEditContext(val ticket: Pair<String, Long>, val scope: SessionScopeKey, val headMsgId: String,
    val headHash: String, val historyEpoch: Long, val factKey: String, val expectedSeq: Long)
internal data class CoreInput(val text: String, val fingerprint: String, val facts: Map<String, CoreFact>) {
    val eventIds get() = facts.values.map { it.event.eventId }
}
internal sealed interface CoreDossierState {
    data object InvalidBranch : CoreDossierState
    data object BaselineFallback : CoreDossierState
    data class Live(val snapshot: CoreMemorySnapshot) : CoreDossierState
}

internal data class CoreDossierScope(
    val ownerKey: String,
    val bookId: String,
    val sessionId: String,
    val headMsgId: String,
    val headHash: String,
    val historyEpoch: Long,
)

internal data class CoreStaleManualItem(
    val event: VaultCoreEventEntity,
    val payload: CoreEventPayload,
)

internal data class CoreDossierView(
    val scope: CoreDossierScope,
    val state: CoreDossierState,
    val canEdit: Boolean,
    val emptySession: Boolean,
    val archived: Boolean,
    val staleManualItems: List<CoreStaleManualItem> = emptyList(),
)
