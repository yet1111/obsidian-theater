package com.ye.zhijiantheater.data.cardimport

import com.ye.zhijiantheater.data.local.VaultLoreEntryEntity
import java.io.*
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

open class CardImportException(message: String, cause: Exception? = null) : IOException(message, cause)
internal class InvalidCardContentException(message: String, cause: Exception? = null) : CardImportException(message, cause)
internal fun invalid(message: String): Nothing = throw CardImportException(message)
data class CardImportLimits(
    val inputBytes: Long = 64L shl 20, val jsonBytes: Int = 2 shl 20, val zipEntries: Int = 256,
    val zipBytes: Long = 96L shl 20, val imageBytes: Long = 16L shl 20,
    val avatarEdge: Int = 512, val coverEdge: Int = 1080, val maxPixels: Long = 64_000_000,
)
data class CardImportWarning(val field: String, val message: String)
data class ImportedLoreItem(val entry: VaultLoreEntryEntity)
enum class CardImageRole(val key: String, val kind: String, val fileParam: String) {
    AVATAR("heroine", "avatar", "heroine_avatar.jpg"), COVER("cover", "background", "cover_bg.jpg")
}
data class ImportedCardAsset(val role: CardImageRole, val sanitized: File, val sha256: String)
data class ImportedCharacterCard(
    val name: String, val player: String, val specVersion: String, val fingerprint: String,
    val creator: String, val tags: List<String>, val extensionsSummaryJson: String,
    val geminiMd: String, val firstGreeting: String, val alternateGreetings: List<String>,
    val lore: List<ImportedLoreItem>, val files: Map<String,String>, val archiveRev: String,
    val assetUris: Map<CardImageRole,String>, val warnings: List<CardImportWarning>,
    val bookTitle: String = name,
)
class CardImportPreview internal constructor(val card: ImportedCharacterCard, val sourceFormat: String,
    val assets: List<ImportedCardAsset>, private val staging: File) : Closeable {
    val warnings get() = card.warnings
    override fun close() { staging.deleteRecursively() }
}

internal fun InputStream.copyLimited(output: OutputStream?, limit: Long): Long {
    var total = 0L
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        val count = read(buffer)
        if (count < 0) return total
        total += count
        if (total > limit) invalid("导入数据超过大小限制")
        output?.write(buffer, 0, count)
    }
}
internal fun utf8(bytes: ByteArray): String = try {
    Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
} catch (invalid: CharacterCodingException) {
    throw InvalidCardContentException("卡片文本不是 UTF-8", invalid)
}
