package com.ye.zhijiantheater.data.vault

import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.model.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

data class VaultBookWrite(
    val novel: VaultNovelEntity, val lore: List<VaultLoreEntryEntity>, val retainedLore: Set<String>,
    val sessions: List<Pair<VaultSessionEntity, List<VaultMessageEntity>>>,
    val head: VaultArchiveSnapshotEntity?, val history: List<VaultArchiveSnapshotEntity>,
)

internal fun SyncAssetItem.entity(bookId: String, ready: Boolean) = VaultAssetEntity(bookId, assetKey, kind,
    fileParam, label, group, mime, sha256, sizeBytes, downloadPath, sceneId, msgId, caption, ready)

private fun SyncBundleTextBlob.resolveContent(previous: String?): String? = when {
    sha256.isEmpty() -> null
    unchanged -> previous
    else -> content
}

internal fun buildBookWrite(
    book: SyncManifestBook, old: VaultNovelEntity?, bundle: SyncBundleResponse, json: Json,
): VaultBookWrite {
    val id = book.bookId
    val n = bundle.novel
    val novel = VaultNovelEntity(id, book.legacyProjectId, book.archetype, n.name, n.title, n.heroineName, n.playerName,
        n.stage, n.stageLabel, n.storyDate, n.version, n.stopPoint, n.suggestedChapterTitle, n.heroineAvatarAssetKey,
        n.playerAvatarAssetKey, n.coverBgAssetKey, n.bgEnabled, bundle.archive.rev, json.encodeToString(book.archiveFileHashes),
        bundle.gemini.sha256, book.geminiBytes, bundle.gemini.resolveContent(old?.geminiMd),
        bundle.agents.sha256, bundle.agents.resolveContent(old?.agentsMd),
        bundle.lore.manifestHash, n.prefs.toString(), n.moment?.toString(), n.highlights.toString(), n.lastUpdatedMs)
    val lore = bundle.lore.entries.map { e ->
        VaultLoreEntryEntity(id, e.entryId, e.file, e.title, e.category, e.priority, e.minStage, e.maxStage,
            json.encodeToString(e.keywords), json.encodeToString(e.regexPatterns), json.encodeToString(e.excludeRegex),
            e.minScore, e.keywordWeight, e.reminder, e.content, e.contentSha256, e.metaSha256, e.sizeBytes)
    }
    val summaries = book.sessions.associateBy { it.sessionId }
    val sessions = bundle.sessions.items.map { s ->
        val summary = summaries.getValue(s.sessionId)
        val session = VaultSessionEntity(id, s.sessionId, s.source, s.title, s.model, s.archived, s.turns, summary.messageCount,
            summary.headMsgId, s.createdAtMs, s.updatedAtMs, s.recapSnapshot, s.recapVersion, s.recapStoryDate, s.contentSha256)
        session to s.messages.mapIndexed { index, m -> VaultMessageEntity(id, s.sessionId, m.id, index, m.parentId, m.role,
            m.text, m.time, m.tsMs, m.sourceDevice, m.isOoc, m.kind, m.tombstone, m.model, m.requestId, m.turnId,
            m.activeVariantId, json.encodeToString(m.variants), m.usage?.let { json.encodeToString(it) }, m.saveSummary) }
    }
    val history = bundle.archive.history.map { h -> VaultArchiveSnapshotEntity(id, h.newRev, version = h.newVersion,
        saveId = h.saveId, opId = h.opId, parentRev = h.parentRev, coversUpToMsgId = h.coversUpToMsgId,
        coveredTurnRefsJson = json.encodeToString(h.coveredTurnRefs), sourceDevice = h.sourceDevice, createdAtMs = h.createdAtMs) }
    val archive = bundle.archive
    val head = if (archive.unchanged) null else (history.find { it.rev == archive.rev } ?:
        VaultArchiveSnapshotEntity(id, archive.rev, createdAtMs = bundle.generatedAtMs))
        .copy(isHead = true, filesJson = json.encodeToString(archive.files), version = archive.version)
    return VaultBookWrite(novel, lore, book.loreEntries.map { it.entryId }.toSet(), sessions, head, history)
}

internal fun VaultNovelEntity.withArchiveFrom(local: VaultNovelEntity) = copy(
    archiveRev = local.archiveRev, archiveFileHashesJson = local.archiveFileHashesJson,
    version = local.version, stage = local.stage, stageLabel = local.stageLabel, storyDate = local.storyDate,
    stopPoint = local.stopPoint, momentJson = local.momentJson, lastUpdatedMs = maxOf(lastUpdatedMs, local.lastUpdatedMs),
)
