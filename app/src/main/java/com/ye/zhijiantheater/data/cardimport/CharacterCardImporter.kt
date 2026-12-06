package com.ye.zhijiantheater.data.cardimport

import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.model.TheaterPrefs
import com.ye.zhijiantheater.data.prologue.prologueImagePath
import com.ye.zhijiantheater.data.savecore.*
import com.ye.zhijiantheater.data.vault.*
import com.ye.zhijiantheater.data.workspace.Workspace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.*
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID

class CharacterCardImporter(
    private val dao: VaultM2Dao, private val blobs: VaultBlobStore, private val mutationLock: VaultBlobMutationLock,
    private val workspace: () -> Workspace, private val sanitizer: CardImageSanitizer = AndroidCardImageSanitizer,
    private val limits: CardImportLimits = CardImportLimits(),
) {
    suspend fun inspect(openStream: () -> InputStream, fileNameHint: String, stagingDir: File): CardImportPreview {
        var preview: CardImportPreview? = null
        try {
            return inspectToDirectory(openStream, fileNameHint, stagingDir) { preview = it }
        } catch (error: kotlinx.coroutines.CancellationException) {
            preview?.close()
            throw error
        }
    }

    private suspend fun inspectToDirectory(openStream: () -> InputStream, fileNameHint: String, stagingDir: File,
        onReady: (CardImportPreview) -> Unit): CardImportPreview = withContext(Dispatchers.IO) {
            Files.createDirectories(stagingDir.toPath())
            val temp = Files.createTempDirectory(stagingDir.toPath(), "card-").toFile()
            var retained = false
            try {
                val source = temp.resolve("input")
                openStream().use { input -> source.outputStream().use { input.copyLimited(it, limits.inputBytes) } }
                val magic = source.inputStream().use { input -> ByteArray(8).also { input.read(it) } }
                val format = when {
                    magic.contentEquals(PngCardChunkParser.signature) -> "PNG"
                    magic[0] == 80.toByte() && magic[1] == 75.toByte() -> "CHARX"
                    magic[0] == 0xFF.toByte() && magic[1] == 0xD8.toByte() && magic[2] == 0xFF.toByte() ->
                        invalid("所选图片为 JPG，请挑选未压缩的 PNG 角色卡原图")
                    magic[0] == 'R'.code.toByte() && magic[1] == 'I'.code.toByte() &&
                        magic[2] == 'F'.code.toByte() && magic[3] == 'F'.code.toByte() ->
                        invalid("所选图片不是 PNG，请挑选未压缩的 PNG 角色卡原图")
                    fileNameHint.endsWith(".charx", true) || fileNameHint.endsWith(".png", true) -> invalid("文件格式与签名不符")
                    else -> "JSON"
                }
                val contents = when (format) {
                    "CHARX" -> {
                        val parsed = CharxCardParser.read(source, temp, limits)
                        val imgs = parsed.images
                        val enriched = if (CardImageRole.COVER !in imgs && CardImageRole.AVATAR in imgs) {
                            imgs + (CardImageRole.COVER to imgs.getValue(CardImageRole.AVATAR))
                        } else imgs
                        parsed.copy(images = enriched)
                    }
                    "PNG" -> CharxContents(
                        source.inputStream().buffered().use { PngCardChunkParser.parse(it, limits) },
                        mapOf(CardImageRole.AVATAR to source, CardImageRole.COVER to source),
                    )
                    else -> {
                        if (source.length() > limits.jsonBytes) invalid("角色卡 JSON 越限")
                        CharxContents(CharacterCardNormalizer.normalize(utf8(source.readBytes())), emptyMap())
                    }
                }
                val assets = contents.images.map { (role, image) ->
                    if (image.length() > limits.imageBytes) invalid("卡片原图过大")
                    val clean = temp.resolve(role.fileParam)
                    sanitizer.sanitize(image, clean, role, limits)
                    val digest = MessageDigest.getInstance("SHA-256")
                    java.security.DigestInputStream(clean.inputStream(), digest).use { it.copyLimited(null, limits.imageBytes) }
                    ImportedCardAsset(role, clean, digest.digest().joinToString("") { "%02x".format(it) })
                }
                contents.images.values.distinct().forEach { it.delete() }
                source.delete()
                CardImportPreview(contents.card, format, assets, temp).also {
                    onReady(it)
                    retained = true
                }
            } catch (e: CardImportException) {
                throw e
            } catch (e: IllegalArgumentException) {
                throw CardImportException("角色卡容器或字段无效", e)
            } catch (e: IOException) {
                throw CardImportException("无法读取角色卡", e)
            } finally { if (!retained) temp.deleteRecursively() }
        }

    suspend fun commit(preview: CardImportPreview, ownerKey: String, selectedGreetingIndex: Int = 0): VaultNovelEntity =
        withContext(Dispatchers.IO) {
            preview.use {
                val card = preview.card
                val greeting = (listOf(card.firstGreeting) + card.alternateGreetings).getOrNull(selectedGreetingIndex)
                    ?: invalid("开场白序号无效")
                val id = "card_" + UUID.randomUUID().toString().replace("-", "")
                val sid = "local_" + UUID.randomUUID().toString().replace("-", "").take(12)
                val now = System.currentTimeMillis()
                val assets = preview.assets.map { asset ->
                    VaultAssetEntity(id, asset.role.key, asset.role.kind, asset.role.fileParam, mime = "image/jpeg",
                        sha256 = asset.sha256, sizeBytes = asset.sanitized.length(), localReady = true,
                        downloadPath = prologueImagePath(id, asset.role.fileParam))
                }
                val cover = assets.find { it.kind == "background" }
                val prefs = TheaterPrefs(
                    bgEnabled = cover != null,
                    bgOpacity = 0.42f,
                    bgFit = "cover",
                    bgImage = cover?.fileParam.orEmpty(),
                    mobileBgImage = cover?.fileParam.orEmpty(),
                    layoutMode = "bubble",
                    bubbleStyle = "crystal",
                    fontFamily = "sans",
                    dialogueAccent = true,
                    nightDim = false,
                )
                val novel = VaultNovelEntity(
                    id, id, BookArchetype.CLASSIC_DUAL.wire, card.name, card.bookTitle.ifBlank { card.name },
                    card.name, card.player, stage = 1, stageLabel = "开场", version = 1, archiveRev = card.archiveRev,
                    archiveFileHashesJson = Json.encodeToString(card.files.mapValues { SaveCore.sha256Hex(it.value) }),
                    geminiMd = card.geminiMd, geminiBytes = card.geminiMd.toByteArray().size.toLong(),
                    geminiSha256 = SaveCore.sha256Hex(card.geminiMd),
                    bgEnabled = cover != null,
                    coverBgAssetKey = cover?.assetKey.orEmpty(),
                    heroineAvatarAssetKey = assets.find { it.kind == "avatar" }?.assetKey.orEmpty(),
                    prefsJson = Json.encodeToString(prefs),
                    lastUpdatedMs = now,
                )
                val opening = greeting.takeIf(String::isNotBlank)?.let { text ->
                    VaultMessageEntity(id, sid, "m_" + UUID.randomUUID(), role = "assistant", text = text,
                        kind = CARD_GREETING_KIND, sourceDevice = "android", tsMs = now)
                }
                val session = VaultSessionEntity(id, sid, "local", "开场", headMsgId = opening?.msgId.orEmpty(),
                    messageCount = if (opening == null) 0 else 1, createdAtMs = now, updatedAtMs = now)
                val metadata = VaultCharacterCardEntity(id, preview.sourceFormat, card.specVersion, card.fingerprint,
                    card.creator, Json.encodeToString(card.tags), Json.encodeToString(card.alternateGreetings),
                    card.extensionsSummaryJson, now)
                val snapshot = VaultArchiveSnapshotEntity(id, card.archiveRev, true, 1, Json.encodeToString(card.files),
                    sourceDevice = "android", createdAtMs = now)
                mutationLock.withBlobMutation {
                    fun checkOwner() {
                        require((workspace() as? Workspace.Local)?.ownerKey == ownerKey) { "请选择本机工作区" }
                    }
                    checkOwner()
                    for (asset in preview.assets) asset.sanitized.inputStream().use { input ->
                        blobs.writeVerifiedBlob(asset.sha256, input, limits.imageBytes)
                    }
                    checkOwner()
                    dao.insertImportedCardBook(LocalStateEntity("vault.owner.$id", ownerKey, now), novel, metadata,
                        card.lore.map { item -> item.entry.copy(bookId = id) }, snapshot, session, opening, assets)
                }
                novel
            }
        }
}
