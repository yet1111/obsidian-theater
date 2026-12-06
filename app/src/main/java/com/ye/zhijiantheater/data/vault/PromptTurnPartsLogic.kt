package com.ye.zhijiantheater.data.vault

import com.ye.zhijiantheater.data.local.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class RenderedTurnParts(val prefix: String, val episodeBlock: String, val coreBlock: String, val suffix: String) {
    fun render() = listOf(prefix, episodeBlock, coreBlock, suffix).filter { it.isNotEmpty() }.joinToString("\n\n")
}

internal object PromptTurnPartsLogic {
    fun hasMemory(row: VaultPromptTurnSnapshotEntity) = row.injectedMemoryRefsJson != "[]" || row.injectedCoreStateHash.isNotEmpty()

    fun clean(row: VaultPromptTurnSnapshotEntity, episodes: Boolean): VaultPromptTurnSnapshotEntity? {
        if (!hasMemory(row)) return row
        val parts = try {
            Json.decodeFromString<RenderedTurnParts>(row.renderedPromptPartsJson)
        } catch (invalid: IllegalArgumentException) {
            return null
        }
        if (parts.render() != row.renderedUserText) return null
        val clean = parts.copy(episodeBlock = if (episodes) "" else parts.episodeBlock, coreBlock = "")
        return row.copy(renderedUserText = clean.render(), renderedPromptPartsJson = Json.encodeToString(clean),
            injectedCoreStateHash = "", injectedMemoryRefsJson = if (episodes) "[]" else row.injectedMemoryRefsJson)
    }

    suspend fun revoke(replay: VaultPromptReplayDao, key: SessionScopeKey, episodes: Boolean) {
        replay.clearMemoryDrafts(key.owner, key.book, key.session)
        for (row in replay.listTurnSnapshots(key.owner, key.book, key.session).filter(::hasMemory)) {
            val clean = clean(row, episodes)
            if (clean == null) replay.deleteTurn(row) else replay.upsertTurnSnapshot(clean)
        }
    }
}
