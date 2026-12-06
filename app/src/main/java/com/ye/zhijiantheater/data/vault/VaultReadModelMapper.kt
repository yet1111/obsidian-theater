package com.ye.zhijiantheater.data.vault

import com.ye.zhijiantheater.data.persona.EffectivePlayerIdentity
import com.ye.zhijiantheater.data.RepoResult
import com.ye.zhijiantheater.data.RepoSource
import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.model.*
import com.ye.zhijiantheater.data.relay.SceneMetaCodec
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object VaultReadModelMapper {
    fun pickFresherOfflineTheater(
        cached: TheaterResponse?, vault: TheaterResponse?, requestedLimit: Int,
    ): RepoResult<TheaterResponse>? {
        if (vault == null) return cached?.let { RepoResult(it, RepoSource.ResponseCache) }
        if (cached != null) {
            fun cachedResult(): RepoResult<TheaterResponse> {
                val same = cached.playerName == vault.playerName && cached.playerAvatarUrl == vault.playerAvatarUrl &&
                    cached.playerAvatarFile == vault.playerAvatarFile
                val active = if (same) cached else cached.copy(playerName = vault.playerName, playerAvatarUrl = vault.playerAvatarUrl,
                    playerAvatarFile = vault.playerAvatarFile)
                return RepoResult(active, RepoSource.ResponseCache)
            }
            val cacheTime = cached.messages.maxOfOrNull { it.tsMs } ?: 0L
            val vaultTime = vault.messages.maxOfOrNull { it.tsMs } ?: 0L
            if (cached.activeSessionId == vault.activeSessionId) {
                if (cacheTime > vaultTime || (cacheTime == vaultTime &&
                        cached.totalMessages > vault.totalMessages && requestedLimit <= cached.messages.size)) {
                    return cachedResult()
                }
            } else if (cacheTime > vaultTime) {
                return cachedResult()
            }
        }
        return RepoResult(vault, RepoSource.Vault)
    }

    fun parseImageQuery(urlOrPath: String): Pair<String, String>? {
        if (urlOrPath.any { it.isISOControl() } || ".." in urlOrPath || '\\' in urlOrPath) return null
        val address = if (urlOrPath.startsWith("/__app_api/image?")) "http://localhost$urlOrPath" else urlOrPath
        val url = address.toHttpUrlOrNull() ?: return null
        if (url.encodedPath != "/__app_api/image") return null
        fun parameter(name: String) = url.queryParameterValues(name).singleOrNull()?.takeIf {
            it.isNotBlank() && ".." !in it && it.none(Char::isISOControl)
        }
        return (parameter("project") ?: return null) to (parameter("file") ?: return null)
    }

    fun toOfflineBootstrap(
        novels: List<VaultNovelEntity>, sessionsByBook: Map<String, List<VaultSessionEntity>>,
        assetsByBook: Map<String, List<VaultAssetEntity>>, maskedRelays: List<RelayProfile>, gatewayId: String,
    ) = BootstrapResponse(ok = true, gatewayId = gatewayId, relays = maskedRelays,
        novels = novels.sortedByDescending { it.lastUpdatedMs }.map { n ->
            val assets = assetsByBook[n.bookId].orEmpty().associateBy { it.assetKey }
            val sessions = sessionsByBook[n.bookId].orEmpty()
            NovelSummary(id = n.projectId, name = n.name, title = n.title, heroineName = n.heroineName,
                playerName = n.playerName, stage = n.stage, stageLabel = n.stageLabel, storyDate = n.storyDate,
                version = n.version, stopPoint = n.stopPoint, suggestedChapterTitle = n.suggestedChapterTitle,
                heroineAvatarUrl = assets[n.heroineAvatarAssetKey]?.downloadPath.orEmpty(),
                coverBgUrl = assets[n.coverBgAssetKey]?.downloadPath.orEmpty(),
                appSessionCount = sessions.count { it.source == "app" }, desktopSessionCount = sessions.count { it.source == "desktop" },
                lastUpdatedMs = n.lastUpdatedMs)
        })

    private val VaultNovelEntity.projectId get() = legacyProjectId.ifBlank { bookId }

    private inline fun <reified T> Json.decode(raw: String?, fallback: T): T = try {
        raw?.let { decodeFromString<T>(it) } ?: fallback
    } catch (invalid: IllegalArgumentException) {
        fallback
    }

    internal fun activeSession(ordered: List<VaultSessionEntity>, requestedSessionId: String?, requestedSource: String?): VaultSessionEntity? {
        val candidates = ordered.filter { requestedSource.isNullOrBlank() || it.source == requestedSource }
        return if (requestedSessionId.isNullOrBlank()) candidates.firstOrNull { !it.archived } ?: candidates.firstOrNull()
            else candidates.find { it.sessionId == requestedSessionId }
    }

    suspend fun toOfflineTheater(
        novel: VaultNovelEntity, loreEntries: List<VaultLoreEntryEntity>, sessions: List<VaultSessionEntity>,
        requestedSessionId: String?, requestedSource: String?, messagesLoader: suspend (String) -> List<VaultMessageEntity>,
        assets: List<VaultAssetEntity>, json: Json, limit: Int, standaloneMode: Boolean = false,
        loreLastHitTurns: Map<String, Int> = emptyMap(),
        effectiveIdentity: EffectivePlayerIdentity? = null,
    ): TheaterResponse {
        val ordered = sessions.sortedByDescending { it.updatedAtMs }
        val active = activeSession(ordered, requestedSessionId, requestedSource)
        val all = active?.let { messagesLoader(it.sessionId) }.orEmpty()
        val messages = if (active?.source == "local") StandaloneSessionTreeLogic.resolveActiveChain(all, active.headMsgId)
            else all.filterNot { it.tombstone }.sortedBy { it.orderIndex }
        val page = messages.takeLast(limit.coerceAtLeast(0))
        val byKey = assets.associateBy { it.assetKey }
        val heroine = byKey[novel.heroineAvatarAssetKey]
        val player = byKey[novel.playerAvatarAssetKey]
        val bg = byKey[novel.coverBgAssetKey]
        val lore = if (standaloneMode) LocalLorebookEngine.buildLoreOverview(novel, loreEntries, active?.turns ?: 0, loreLastHitTurns, json)
            else offlineLore(novel, loreEntries, json)
        return TheaterResponse(ok = true, canSend = standaloneMode && active?.source == "local", isGenerating = false, activeTaskId = "",
            project = ProjectMeta(novel.projectId, novel.name, novel.title, novel.version, novel.storyDate,
                novel.stage, novel.stageLabel, novel.suggestedChapterTitle),
            heroineName = novel.heroineName, playerName = effectiveIdentity?.playerName ?: novel.playerName,
            heroineAvatarUrl = heroine?.downloadPath.orEmpty(),
            heroineAvatarFile = heroine?.fileParam.orEmpty(),
            playerAvatarUrl = effectiveIdentity?.avatarUrl ?: player?.downloadPath.orEmpty(),
            playerAvatarFile = effectiveIdentity?.avatarFileParam ?: player?.fileParam.orEmpty(), bgEnabled = novel.bgEnabled,
            bgImageFile = bg?.fileParam.orEmpty(), bgImageUrl = bg?.downloadPath.orEmpty(),
            prefs = json.decode(novel.prefsJson, TheaterPrefs()), moment = json.decode(novel.momentJson, null as StoryMoment?),
            highlights = json.decode(novel.highlightsJson, emptyList<HighlightItem>()),
            lore = lore,
            gallery = assets.filter { it.kind != "scene" && it.downloadPath.isNotBlank() && it.fileParam.isNotBlank() }
                .sortedBy {
                    when (it.kind) {
                        "gallery" -> 0
                        "background" -> 1
                        "avatar" -> 2
                        else -> 3
                    }
                }
                .distinctBy { it.fileParam }
                .map {
                    val label = it.label.ifBlank {
                        it.caption.ifBlank {
                            when (it.kind) {
                                "background" -> "书封底图"
                                "avatar" -> "角色立绘"
                                else -> it.fileParam
                            }
                        }
                    }
                    val group = it.group.ifBlank {
                        when (it.kind) {
                            "background" -> "书封"
                            "avatar" -> "立绘"
                            else -> "图库"
                        }
                    }
                    GalleryItem(it.fileParam, label, group, it.sizeBytes, it.downloadPath, it.downloadPath)
                },
            scenes = assets.filter { it.kind == "scene" }.map {
                val meta = SceneMetaCodec.decode(it.group)
                SceneItem(
                    id = it.sceneId,
                    msgId = it.msgId,
                    style = meta.style,
                    framing = meta.framing,
                    aspect = meta.aspect,
                    caption = it.caption,
                    thumbUrl = it.downloadPath,
                    fullUrl = it.downloadPath,
                    createdAt = meta.createdAt,
                )
            }.sortedWith(compareByDescending<SceneItem> { it.createdAt }.thenByDescending { it.id }),
            sessions = ordered.map { UnifiedSession(id = it.sessionId, source = it.source, title = it.title, model = it.model,
                archived = it.archived, turns = it.turns, lastModifiedMs = it.updatedAtMs, canSend = standaloneMode && it.source == "local") },
            activeSessionId = active?.sessionId.orEmpty(), activeSource = active?.source ?: requestedSource ?: "app",
            activeModel = active?.model.orEmpty(), totalMessages = messages.size, hasMore = page.size < messages.size,
            recap = if (messages.isEmpty()) StoryRecap(active?.recapSnapshot?.ifBlank { novel.stopPoint } ?: novel.stopPoint,
                active?.recapVersion ?: novel.version, active?.recapStoryDate?.ifBlank { novel.storyDate } ?: novel.storyDate) else null,
            health = OfflineSessionHealthLogic.compute(novel, loreEntries, active, messages),
            messages = if (active?.source == "local") StandaloneSessionTreeLogic.projectMessagesWithVariants(all, page, json)
                else page.map { it.toTheaterMessage(json) })
    }

    private fun offlineLore(novel: VaultNovelEntity, entries: List<VaultLoreEntryEntity>, json: Json): LoreOverview {
        val cards = entries.map { entry ->
            val detail = toOfflineLoreDetail(novel, entry, json)
            LoreCardItem(id = entry.entryId, file = entry.file, title = entry.title, category = entry.category,
                priority = entry.priority, minStage = entry.minStage, maxStage = entry.maxStage,
                inStage = (novel.stage ?: 0) in entry.minStage..entry.maxStage, sizeBytes = entry.sizeBytes,
                keywords = detail.keywords, regexCount = detail.regexCount, reminder = entry.reminder,
                enabled = entry.enabled, constant = entry.constant)
        }
        return LoreOverview(totalCount = cards.size, inStageCount = cards.count { it.inStage }, cards = cards)
    }

    fun toOfflineLoreDetail(novel: VaultNovelEntity, entry: VaultLoreEntryEntity, json: Json) =
        LoreEntryDetailResponse(ok = true, projectId = novel.projectId, id = entry.entryId, file = entry.file,
            title = entry.title, category = entry.category, priority = entry.priority, minStage = entry.minStage,
            maxStage = entry.maxStage, keywords = json.decode(entry.keywordsJson, emptyList<String>()),
            regexCount = json.decode(entry.regexPatternsJson, emptyList<String>()).size, reminder = entry.reminder,
            content = entry.content, sizeBytes = entry.sizeBytes)

    fun computeBookDelta(
        manifestBook: SyncManifestBook, localNovel: VaultNovelEntity?, localLore: List<VaultLoreEntryEntity>,
        localSessions: List<VaultSessionEntity>, hasBlob: (String) -> Boolean,
    ): VaultBookSyncDelta {
        val book = manifestBook
        val lore = localLore.associateBy { it.entryId }
        val sessions = localSessions.associateBy { it.sessionId }
        val changedLore = book.loreEntries.filter { remote ->
            val row = lore[remote.entryId]
            row?.contentSha256 != remote.contentSha256 || row.metaSha256 != remote.metaSha256
        }.map { it.entryId }
        val removed = lore.keys - book.loreEntries.map { it.entryId }.toSet()
        val changedSessions = book.sessions.filter {
            val row = sessions[it.sessionId]
            row == null || row.contentSha256 != it.contentSha256 || row.title != it.title || row.source != it.source ||
                row.archived != it.archived || row.model != it.model || row.updatedAtMs != it.updatedAtMs ||
                row.turns != it.turns || row.headMsgId != it.headMsgId || row.messageCount != it.messageCount
        }.map { it.sessionId }
        val removedSessionIds = localSessions.filterNot { it.source == "local" }.map { it.sessionId }.toSet() -
            book.sessions.map { it.sessionId }.toSet()
        val n = localNovel
        val changed = n == null || changedLore.isNotEmpty() || removed.isNotEmpty() || changedSessions.isNotEmpty() ||
            n.archiveRev != book.archiveRev || n.geminiSha256 != book.geminiSha256 || n.agentsSha256 != book.agentsSha256 ||
            (book.geminiSha256.isEmpty() && n.geminiMd != null) || (book.agentsSha256.isEmpty() && n.agentsMd != null) ||
            n.loreManifestHash != book.loreManifestHash || n.lastUpdatedMs != book.lastUpdatedMs ||
            n.legacyProjectId != book.legacyProjectId || n.archetype != book.archetype || n.name != book.name ||
            n.title != book.title || n.heroineName != book.heroineName || n.playerName != book.playerName ||
            n.stage != book.stage || n.stageLabel != book.stageLabel || n.storyDate != book.storyDate ||
            n.version != book.version || n.stopPoint != book.stopPoint || n.suggestedChapterTitle != book.suggestedChapterTitle ||
            n.bgEnabled != book.bgEnabled || n.heroineAvatarAssetKey != book.heroineAvatarAssetKey ||
            n.playerAvatarAssetKey != book.playerAvatarAssetKey || n.coverBgAssetKey != book.coverBgAssetKey
        return VaultBookSyncDelta(changed, n?.archiveRev, n?.geminiSha256, n?.agentsSha256,
            n?.loreManifestHash?.takeUnless { it == book.loreManifestHash && changedLore.isNotEmpty() },
            changedLore, removed, changedSessions, removedSessionIds, book.assets.filterNot { hasBlob(it.sha256) })
    }
}

data class VaultBookSyncDelta(
    val needsBundle: Boolean, val sinceArchiveRev: String?, val sinceGeminiSha256: String?,
    val sinceAgentsSha256: String?, val sinceLoreManifestHash: String?, val changedLoreIds: List<String>,
    val removedLoreIds: Set<String>, val changedSessionIds: List<String>, val removedSessionIds: Set<String>,
    val missingAssets: List<SyncAssetItem>,
) {
    val isNoOp get() = !needsBundle && removedSessionIds.isEmpty() && missingAssets.isEmpty()
}
