package com.ye.zhijiantheater.data.vault

import androidx.room.withTransaction
import com.ye.zhijiantheater.data.TheaterCacheLogic
import com.ye.zhijiantheater.data.TheaterCacheStore
import com.ye.zhijiantheater.data.local.LocalStateEntity
import com.ye.zhijiantheater.data.local.OfflineDb
import com.ye.zhijiantheater.data.model.GalleryItem
import com.ye.zhijiantheater.data.model.HighlightItem
import com.ye.zhijiantheater.data.model.NovelSummary
import com.ye.zhijiantheater.data.model.ProjectMeta
import com.ye.zhijiantheater.data.model.SceneItem
import com.ye.zhijiantheater.data.model.VolumeColophonCard
import com.ye.zhijiantheater.data.prologue.PrologueCatalog
import com.ye.zhijiantheater.data.workspace.Workspace
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal data class SavedQuote(
    val title: String,
    val quote: HighlightItem,
    val heroineName: String = "",
    val coverPath: String = "",
)
internal data class SavedStill(
    val title: String,
    val caption: String,
    val path: String,
    val time: Long,
    val projectId: String = "",
    val fileParam: String = "",
    val sceneId: String? = null,
    val isBackdrop: Boolean = false,
    val isHeroineAvatar: Boolean = false,
    val isPlayerAvatar: Boolean = false,
)
internal data class SavedBookCardRef(
    val projectId: String,
    val title: String,
    val lastUpdatedMs: Long,
)
internal data class SavedCardLoreItem(
    val title: String,
    val category: String,
    val keywords: List<String>,
    val content: String,
    val enabled: Boolean,
)
internal data class SavedBookCardDetail(
    val projectId: String,
    val title: String,
    val heroineName: String,
    val playerName: String,
    val sourceLabel: String,
    val tags: List<String>,
    val geminiMd: String,
    val loreEntries: List<SavedCardLoreItem>,
    val openingGreeting: String,
    val alternateGreetings: List<String>,
    val canRename: Boolean,
)
internal data class HomeTreasury(
    val quotes: List<SavedQuote>,
    val stills: List<SavedStill>,
    val colophons: List<VolumeColophonCard>,
    val cardBooks: List<SavedBookCardRef> = emptyList(),
)

@Serializable
private data class CachedTreasuryMedia(
    val ok: Boolean = false,
    val project: ProjectMeta = ProjectMeta(),
    val highlights: List<HighlightItem> = emptyList(),
    val scenes: List<SceneItem> = emptyList(),
    val gallery: List<GalleryItem> = emptyList(),
    val bgImageFile: String = "",
    val heroineAvatarFile: String = "",
    val playerAvatarFile: String = "",
)

internal class HomeTreasuryRepository(
    private val db: OfflineDb, private val json: Json, private val cache: TheaterCacheStore,
) {
    private val dao = db.vaultBackupDao()
    private val states = db.localStateDao()

    suspend fun load(workspace: Workspace, shelf: List<NovelSummary>): HomeTreasury {
        val owner = workspace.ownerKey
        val (rows, artwork) = db.withTransaction {
            dao.shelfMetadata(owner).associateBy { it.legacyProjectId.ifBlank { it.bookId } } to
                dao.shelfArtwork(owner).groupBy { it.bookId }
        }
        val quotes = mutableListOf<SavedQuote>()
        val stills = mutableListOf<SavedStill>()
        val cards = mutableListOf<VolumeColophonCard>()
        val cardBooks = mutableListOf<SavedBookCardRef>()
        val listed = shelf.mapTo(mutableSetOf()) { it.id }
        val books = shelf + rows.filterKeys { it !in listed }.map { (id, row) ->
            NovelSummary(id = id, title = row.title.ifBlank { row.name }, lastUpdatedMs = row.lastUpdatedMs)
        }
        val colophons = bookStates(owner, books, "colophons")
        val namespaces = if (workspace is Workspace.Mac) cache.stateKeys(owner, "") else emptyList()
        for (book in books) {
            val title = book.title.ifBlank { book.name }
            val row = rows[book.id]
            val snapshot = cachedMedia(book.id, namespaces, row?.lastUpdatedMs ?: 0L)
            val highlights = snapshot?.highlights ?: row?.let { decodeList<HighlightItem>(it.highlightsJson) }.orEmpty()
            val assets = artwork[row?.bookId].orEmpty()
            val cover = book.coverBgUrl.ifBlank { assets.find { it.assetKey == row?.coverBgAssetKey }?.downloadPath.orEmpty() }
            val heroine = book.heroineName
            quotes += highlights.map { SavedQuote(title, it, heroine, cover) }
            val coverFile = VaultReadModelMapper.parseImageQuery(cover)?.second.orEmpty()
            val images = buildList {
                snapshot?.let { snap ->
                    snap.scenes.forEach { sc ->
                        val ref = "scene:${sc.id}"
                        add(
                            SavedStill(
                                title = title,
                                caption = sc.caption.ifBlank { "剧照" },
                                path = sc.fullUrl.ifBlank { sc.thumbUrl },
                                time = sc.createdAt,
                                projectId = book.id,
                                sceneId = sc.id,
                                isBackdrop = snap.bgImageFile == ref,
                                isHeroineAvatar = snap.heroineAvatarFile == ref,
                                isPlayerAvatar = snap.playerAvatarFile == ref,
                            ),
                        )
                    }
                    snap.gallery.forEach { g ->
                        add(
                            SavedStill(
                                title = title,
                                caption = g.label.ifBlank { g.filename },
                                path = g.fullUrl.ifBlank { g.thumbUrl },
                                time = book.lastUpdatedMs,
                                projectId = book.id,
                                fileParam = g.filename,
                                isBackdrop = snap.bgImageFile == g.filename,
                                isHeroineAvatar = snap.heroineAvatarFile == g.filename,
                                isPlayerAvatar = snap.playerAvatarFile == g.filename,
                            ),
                        )
                    }
                }
                if (snapshot == null) {
                    assets.filter { it.downloadPath.isNotBlank() }.forEach { asset ->
                        val fallbackCaption = when (asset.kind) {
                            "background" -> "书封底图"
                            "avatar" -> "角色立绘"
                            "scene" -> "剧照"
                            else -> asset.fileParam.ifBlank { "图库图片" }
                        }
                        add(
                            SavedStill(
                                title = title,
                                caption = asset.caption.ifBlank { asset.label }.ifBlank { fallbackCaption },
                                path = asset.downloadPath,
                                time = row?.lastUpdatedMs ?: book.lastUpdatedMs,
                                projectId = book.id,
                                fileParam = asset.fileParam.takeIf { asset.kind != "scene" }.orEmpty(),
                                sceneId = asset.sceneId.takeIf { asset.kind == "scene" && it.isNotBlank() },
                                isBackdrop = asset.assetKey == row?.coverBgAssetKey,
                                isHeroineAvatar = asset.assetKey == row?.heroineAvatarAssetKey,
                                isPlayerAvatar = asset.assetKey == row?.playerAvatarAssetKey,
                            ),
                        )
                    }
                }
                if (cover.isNotBlank() && snapshot == null) {
                    add(
                        SavedStill(
                            title = title,
                            caption = "封面",
                            path = cover,
                            time = book.lastUpdatedMs,
                            projectId = book.id,
                            fileParam = coverFile.takeUnless { it.startsWith("scene:") }.orEmpty(),
                            sceneId = coverFile.takeIf { it.startsWith("scene:") }?.removePrefix("scene:"),
                            isBackdrop = true,
                        ),
                    )
                }
            }
            if (row != null) {
                cardBooks += SavedBookCardRef(book.id, title, row.lastUpdatedMs.coerceAtLeast(book.lastUpdatedMs))
            }
            stills += images.filter { it.path.isNotBlank() }.distinctBy { it.path }
            val raw = colophons[book.id]
            if (raw != null) cards += decodeList<VolumeColophonCard>(raw).map {
                it.copy(projectId = book.id, novelTitle = it.novelTitle.ifBlank { title })
            }
        }
        return HomeTreasury(quotes, stills, cards, cardBooks)
    }

    private suspend fun cachedMedia(id: String, namespaces: List<String>, vaultTime: Long): CachedTreasuryMedia? {
        for (namespace in namespaces) {
            val canonical = namespace + TheaterCacheLogic.stateKey("theater_session", id) + ":"
            val row = cache.snapshotRow("${namespace}theater:$id", canonical) ?: continue
            if (row.updatedAt < vaultTime) return null
            val media = try {
                json.decodeFromString<CachedTreasuryMedia>(row.json)
            } catch (invalid: IllegalArgumentException) {
                continue
            }
            if (media.ok && media.project.id == id) return media
        }
        return null
    }

    suspend fun readingTimes(workspace: Workspace, books: List<NovelSummary>): Map<String, Long> =
        bookStates(workspace.ownerKey, books, "last_exit").mapNotNull { (id, raw) -> raw.toLongOrNull()?.let { id to it } }.toMap()

    private suspend fun bookStates(owner: String, books: List<NovelSummary>, kind: String): Map<String, String> {
        val prefixes = cache.stateKeys(owner, kind)
        val keys = books.associate { book ->
            book.id to prefixes.map { it + TheaterCacheLogic.stateKey("", book.id) }
        }
        val rows = keys.values.flatten().distinct().chunked(400).flatMap { dao.states(it) }.associateBy { it.stateKey }
        return keys.mapNotNull { (id, names) -> names.firstNotNullOfOrNull { rows[it]?.json }?.let { id to it } }.toMap()
    }

    private inline fun <reified T> decodeList(raw: String): List<T> =
        try { json.decodeFromString<List<T>>(raw) } catch (invalid: IllegalArgumentException) { emptyList() }

    suspend fun deleteColophon(workspace: Workspace, card: VolumeColophonCard) {
        val keys = cache.stateKeys(workspace.ownerKey, TheaterCacheLogic.stateKey("colophons", card.projectId))
        db.withTransaction {
            val raw = keys.firstNotNullOfOrNull { states.get(it)?.json } ?: return@withTransaction
            val cards = json.decodeFromString<List<VolumeColophonCard>>(raw)
            val remaining = cards.filterNot { it.id == card.id }
            states.put(LocalStateEntity(keys.first(), json.encodeToString(remaining), System.currentTimeMillis()))
        }
    }

    suspend fun loadBookCardDetail(workspace: Workspace, projectId: String): SavedBookCardDetail? = db.withTransaction {
        val novel = db.vaultDao().findOwnedNovel(projectId, workspace.ownerKey) ?: return@withTransaction null
        val card = db.vaultM2Dao().findCard(novel.bookId)
        val loreEntries = db.vaultDao().listLoreEntries(novel.bookId).map { entry ->
            SavedCardLoreItem(
                title = entry.title.ifBlank { entry.entryId },
                category = entry.category,
                keywords = decodeList<String>(entry.keywordsJson).filter(String::isNotBlank),
                content = entry.content.trim(),
                enabled = entry.enabled,
            )
        }
        val sessions = db.vaultDao().listSessions(novel.bookId).sortedBy { it.createdAtMs }
        val opening = sessions.firstNotNullOfOrNull { session ->
            db.vaultDao().listMessages(novel.bookId, session.sessionId)
                .firstOrNull { !it.tombstone && it.role == "assistant" && it.text.isNotBlank() }
                ?.text?.trim()
        }.orEmpty()
        val tags = card?.tagsJson?.let { decodeList<String>(it) }.orEmpty().filter(String::isNotBlank)
        val alternates = card?.alternateGreetingsJson?.let { decodeList<String>(it) }.orEmpty()
            .map(String::trim).filter(String::isNotBlank)
        val sourceLabel = when (card?.sourceFormat?.uppercase()) {
            "FORGE" -> "AI 人设工坊"
            "JSON", "PNG", "CHARX" -> "导入角色卡（${card.sourceFormat}）"
            else -> if (novel.bookId.startsWith("prologue_")) "内置序章" else "本机书目"
        }
        SavedBookCardDetail(
            projectId = novel.legacyProjectId.ifBlank { novel.bookId },
            title = novel.title.ifBlank { novel.name },
            heroineName = novel.heroineName,
            playerName = novel.playerName,
            sourceLabel = sourceLabel,
            tags = tags,
            geminiMd = novel.geminiMd.orEmpty().trim(),
            loreEntries = loreEntries,
            openingGreeting = opening,
            alternateGreetings = alternates,
            canRename = workspace is Workspace.Local,
        )
    }

    suspend fun renameBook(workspace: Workspace.Local, projectId: String, rawTitle: String): String {
        val clean = normalizeBookTitle(rawTitle)
        db.withTransaction {
            val novel = requireNotNull(db.vaultDao().findOwnedNovel(projectId, workspace.ownerKey)) {
                "书目不存在或归属已变更"
            }
            db.vaultDao().upsertNovel(
                novel.copy(title = clean, name = clean, lastUpdatedMs = System.currentTimeMillis()),
            )
        }
        return clean
    }

    suspend fun deleteBook(workspace: Workspace.Local, project: String) {
        val deleted = deleteOwnedVaultBook(db, workspace.ownerKey, project)
        require(deleted) { "书目已移除或归属已变更" }
    }

    companion object {
        const val MAX_BOOK_TITLE_LENGTH = 40

        fun normalizeBookTitle(raw: String): String {
            val clean = raw.replace(Regex("[\\r\\n\\t]+"), " ").replace(Regex(" {2,}"), " ").trim()
            require(clean.isNotEmpty()) { "书名不能为空" }
            require(clean.length <= MAX_BOOK_TITLE_LENGTH) { "书名请控制在 $MAX_BOOK_TITLE_LENGTH 字以内" }
            return clean
        }
    }
}
