package com.ye.zhijiantheater.data.backup

import com.ye.zhijiantheater.data.TheaterCacheLogic
import com.ye.zhijiantheater.data.local.LocalStateEntity
import com.ye.zhijiantheater.data.model.*
import com.ye.zhijiantheater.data.prologue.PrologueProgress
import com.ye.zhijiantheater.data.prologue.deletedPrologueKey
import com.ye.zhijiantheater.data.prologue.prologueProgressKey
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal enum class BackupStateKind(val wire: String, val ids: Int) {
    @SerialName("colophons") COLOPHONS("colophons", 1),
    @SerialName("anchor") ANCHOR("anchor", 2),
    @SerialName("lore_entries") LORE_ENTRIES("lore_entries", 1),
    @SerialName("draft") DRAFT("draft", 1),
    @SerialName("typography") TYPOGRAPHY("typography", 1),
    @SerialName("note") NOTE("note", 1),
    @SerialName("pins") PINS("pins", 1),
    @SerialName("last_exit") LAST_EXIT("last_exit", 1),
    @SerialName("action_phrases") ACTION_PHRASES("action_phrases", 0),
    @SerialName("prologue_progress") PROLOGUE("prologue_progress", 2),
    @SerialName("prologue_deleted") PROLOGUE_DELETED("prologue_deleted", 1),
    @SerialName("vault.lore") RADAR("vault.lore", 2),
}

@Serializable
internal data class BackupStateKey(val kind: BackupStateKind, val projectId: String = "", val sessionId: String = "") {
    fun raw(): String = when (kind.ids) {
        0 -> kind.wire
        1 -> TheaterCacheLogic.stateKey(kind.wire, projectId)
        else -> TheaterCacheLogic.stateKey(kind.wire, projectId, sessionId)
    }

    fun stored(owner: String): String = when (kind) {
        BackupStateKind.PROLOGUE -> prologueProgressKey(owner, projectId, sessionId)
        BackupStateKind.PROLOGUE_DELETED -> deletedPrologueKey(owner, projectId)
        BackupStateKind.RADAR -> "vault.lore.$projectId.$sessionId"
        else -> TheaterCacheLogic.scopedKey(owner, raw())
    }

    fun validate() {
        require((kind.ids >= 1) == projectId.isNotEmpty() && (kind.ids == 2) == sessionId.isNotEmpty())
    }
}

@Serializable
internal data class BackupState(val key: BackupStateKey, val json: String, val updatedAt: Long) {
    fun entity(owner: String, project: String): LocalStateEntity {
        val restored = key.copy(projectId = project)
        return LocalStateEntity(restored.stored(owner), restored.portableValue(json), updatedAt)
    }
}

internal val sourceJson = Json { ignoreUnknownKeys = true }

internal inline fun <reified T> typedValue(raw: String): String {
    // Preserve the original spelling of valid known fields. Project older/future rows through the wire schema.
    return try {
        Json.decodeFromString<T>(raw)
        raw
    } catch (_: IllegalArgumentException) {
        Json.encodeToString(sourceJson.decodeFromString<T>(raw))
    }
}

internal fun BackupStateKey.portableValue(raw: String): String = when (kind) {
    BackupStateKind.COLOPHONS -> Json.encodeToString(sourceJson.decodeFromString<List<VolumeColophonCard>>(raw).map {
        it.copy(projectId = projectId, coverImageUrl = "")
    })
    BackupStateKind.ANCHOR -> typedValue<ReadingAnchor?>(raw)
    BackupStateKind.LORE_ENTRIES -> typedValue<List<LocalLoreEntry>>(raw)
    BackupStateKind.DRAFT, BackupStateKind.NOTE -> typedValue<String>(raw)
    BackupStateKind.TYPOGRAPHY -> typedValue<LocalTypographyStyle>(raw)
    BackupStateKind.PINS -> typedValue<List<MemoryPinItem>>(raw)
    BackupStateKind.LAST_EXIT -> typedValue<Long>(raw)
    BackupStateKind.ACTION_PHRASES -> typedValue<List<String>>(raw)
    BackupStateKind.PROLOGUE -> typedValue<PrologueProgress>(raw)
    BackupStateKind.PROLOGUE_DELETED -> {
        require(sourceJson.decodeFromString<Boolean>(raw))
        "true"
    }
    BackupStateKind.RADAR -> typedValue<Map<String, Int>>(raw)
}

internal fun parseCacheState(raw: String): BackupStateKey? {
    val kind = BackupStateKind.entries.find { it.wire == raw.substringBefore(':') } ?: return null
    if (kind == BackupStateKind.PROLOGUE || kind == BackupStateKind.PROLOGUE_DELETED || kind == BackupStateKind.RADAR) return null
    val ids = mutableListOf<String>()
    var pos = kind.wire.length
    repeat(kind.ids) {
        if (pos >= raw.length || raw[pos] != ':') return null
        val end = raw.indexOf(':', pos + 1)
        if (end < 0) return null
        val length = raw.substring(pos + 1, end).toIntOrNull() ?: return null
        if (length <= 0 || length > raw.length - end - 1) return null
        pos = end + 1 + length
        ids += raw.substring(end + 1, pos)
    }
    if (pos != raw.length) return null
    return BackupStateKey(kind, ids.getOrNull(0).orEmpty(), ids.getOrNull(1).orEmpty()).takeIf { it.raw() == raw }
}

internal fun stateKeysFor(book: BackupBook): Sequence<BackupStateKey> = sequence {
    for (kind in BackupStateKind.entries) {
        if (kind == BackupStateKind.PROLOGUE_DELETED) continue
        val id = book.novel.bookId
        when (kind.ids) {
            1 -> yield(BackupStateKey(kind, id))
            2 -> for (session in book.sessions) yield(BackupStateKey(kind, id, session.sessionId))
        }
    }
}
