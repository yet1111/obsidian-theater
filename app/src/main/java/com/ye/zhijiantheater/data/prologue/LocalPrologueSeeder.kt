package com.ye.zhijiantheater.data.prologue

import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.model.TheaterPrefs
import com.ye.zhijiantheater.data.savecore.BookArchetype
import com.ye.zhijiantheater.data.savecore.SaveCore
import com.ye.zhijiantheater.data.vault.VaultBlobStore
import com.ye.zhijiantheater.data.workspace.Workspace
import com.ye.zhijiantheater.data.vault.VaultBlobMutationLock
import java.security.MessageDigest
import java.io.InputStream
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

fun prologueImagePath(project: String, file: String): String {
    fun encode(value: String) = URLEncoder.encode(value, "UTF-8")
    return "/__app_api/image?project=${encode(project)}&file=${encode(file)}"
}

internal fun deletedPrologueKey(owner: String, project: String) = "prologue_deleted:${owner.length}:$owner:$project"

fun prologueProgressKey(ownerKey: String, bookId: String, sessionId: String) =
    "prologue_progress:${ownerKey.length}:$ownerKey:${bookId.length}:$bookId:$sessionId"

class LocalPrologueSeeder(private val dao: VaultDao, private val blobStore: VaultBlobStore, private val json: Json,
    private val assetOpener: (String) -> InputStream? = { null }, private val clock: () -> Long = System::currentTimeMillis,
    private val mutationLock: VaultBlobMutationLock = VaultBlobMutationLock()) {
    suspend fun ensureSeeded(ownerKey: String) = withContext(Dispatchers.IO) {
        require(Workspace.isLocalOwnerKey(ownerKey))
        for (book in PrologueCatalog.books) seed(ownerKey, book)
    }

    private suspend fun seed(owner: String, book: PrologueBookSpec) {
        val existing = dao.findOwnedNovel(book.bookId, owner)
        if (existing == null && dao.vaultState(deletedPrologueKey(owner, book.bookId)) != null) return
        val id = existing?.bookId ?: if (dao.findNovel(book.bookId) == null) book.bookId else "$owner:${book.bookId}"
        val ready = dao.listAssets(id).filter { it.localReady && blobStore.hasBlob(it.sha256) }.map { it.assetKey }
        val prepared = listOf(book.coverAsset, book.avatarAsset).filter { it.assetKey !in ready }.mapNotNull { spec ->
            assetOpener(spec.assetPath)?.use { stream ->
                val bytes = stream.readBytes()
                val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
                VaultAssetEntity(id, spec.assetKey, spec.kind, spec.fileParam, mime = spec.mime, sha256 = hash,
                    sizeBytes = bytes.size.toLong(), downloadPath = prologueImagePath(book.bookId, spec.fileParam),
                    localReady = true) to bytes
            }
        }
        val assets = prepared.map { it.first }
        if (existing != null && assets.isEmpty()) return
        val prefs = TheaterPrefs(bgEnabled = assets.any { it.assetKey == book.coverAsset.assetKey }, bgOpacity = 0.42f,
            bgFit = "cover", bgImage = book.coverAsset.fileParam, mobileBgImage = book.coverAsset.fileParam, fontSize = "md",
            fontFamily = "sans", dialogueAccent = true, nightDim = false, layoutMode = "bubble", bubbleStyle = "crystal")
        val files = mapOf("record.md" to book.initialRecordMd, "state.json" to book.initialStateJson)
        val rev = SaveCore.canonicalRev(files)
        val now = clock()
        val opening = opening(book, id, now)
        val novel = VaultNovelEntity(id, book.bookId, BookArchetype.CLASSIC_DUAL.wire, book.title, book.title,
            book.heroineName, book.playerName, 1, book.stageLabel, book.storyDate, 1, book.stopPoint,
            coverBgAssetKey = book.coverAsset.assetKey, heroineAvatarAssetKey = book.avatarAsset.assetKey,
            bgEnabled = prefs.bgEnabled, prefsJson = json.encodeToString(prefs), archiveRev = rev, geminiMd = book.geminiMd,
            archiveFileHashesJson = json.encodeToString(files.mapValues { SaveCore.sha256Hex(it.value) }),
            geminiSha256 = SaveCore.sha256Hex(book.geminiMd), geminiBytes = book.geminiMd.toByteArray().size.toLong(), lastUpdatedMs = now)
        val session = VaultSessionEntity(id, opening.sessionId, "local", "序章", messageCount = 1,
            headMsgId = opening.msgId, createdAtMs = now, updatedAtMs = now)
        mutationLock.withBlobMutation {
            if (dao.vaultState(deletedPrologueKey(owner, book.bookId)) != null && dao.findOwnedNovel(book.bookId, owner) == null) {
                return@withBlobMutation
            }
            for ((asset, bytes) in prepared) bytes.inputStream().use { blobStore.writeVerifiedBlob(asset.sha256, it) }
            dao.seedPrologueBook(novel, VaultArchiveSnapshotEntity(id, rev, true, 1, json.encodeToString(files),
                sourceDevice = "android", createdAtMs = now), session, opening, assets,
                LocalStateEntity("vault.owner.$id", owner, now), progress(book, owner, opening.sessionId, now))
        }
    }

    private fun opening(book: PrologueBookSpec, id: String, now: Long) =
        VaultMessageEntity(id, "local_${book.bookId}", "m_open_${book.bookId}", role = "assistant",
            text = book.openingProse, tsMs = now, sourceDevice = "android", model = "prologue")

    private fun progress(book: PrologueBookSpec, owner: String, session: String, now: Long) =
        LocalStateEntity(prologueProgressKey(owner, book.bookId, session), json.encodeToString(PrologueProgress(book.rootNodeId)), now)

    suspend fun resetPrologueSession(ownerKey: String, bookId: String): Boolean {
        val book = PrologueCatalog.find(bookId) ?: return false
        val id = dao.findOwnedNovel(bookId, ownerKey)?.bookId ?: return false
        val now = clock()
        val opening = opening(book, id, now)
        return dao.resetPrologueSession(ownerKey, opening, progress(book, ownerKey, opening.sessionId, now))
    }
}
