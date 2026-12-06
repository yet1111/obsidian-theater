package com.ye.zhijiantheater.data.backup

import com.ye.zhijiantheater.data.local.VaultPlayerPersonaEntity
import com.ye.zhijiantheater.data.persona.PersonaForgeResult
import com.ye.zhijiantheater.data.vault.VaultBlobStore
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

data class BackupInspectSummary(
    val bundleId: String,
    val createdAtMs: Long,
    val bookCount: Int,
    val blobCount: Int,
    val payloadBytes: Long,
    val blobBytes: Long,
    val payloadSha256: String,
    val profile: BackupKdfProfile,
)

@Serializable
internal enum class BackupSessionSource { @SerialName("local") LOCAL }

@Serializable
internal enum class BackupDevice { @SerialName("android") ANDROID }

@Serializable
internal enum class BackupDraftStatus { INTERRUPTED }

@Serializable
internal data class BackupBook(
    val novel: BackupNovel,
    val cards: List<BackupCharacterCard>,
    val lore: List<BackupLoreEntry>,
    val sessions: List<BackupSession>,
    val messages: List<BackupMessage>,
    val snapshots: List<BackupArchiveSnapshot>,
    val assets: List<BackupAsset>,
    val drafts: List<BackupTurnDraft>,
    val episodes: List<BackupEpisode> = emptyList(),
    val coreEvents: List<BackupCoreEvent> = emptyList(), val episodeCoreInputs: List<BackupEpisodeCoreInput> = emptyList(),
)

@Serializable
internal data class BackupPayload(
    val books: List<BackupBook>, val states: List<BackupState>,
    val personas: List<BackupPlayerPersona> = emptyList(), val personaBindings: List<BackupBookPersonaBinding> = emptyList(),
)

internal fun BackupPayload.requiredFormatVersion() = when {
    books.any { it.coreEvents.isNotEmpty() || it.episodeCoreInputs.isNotEmpty() } -> 3
    books.any { it.episodes.isNotEmpty() } -> 2
    else -> 1
}

enum class BackupRestoreMode { REPLACE, MERGE }

@Serializable
internal data class BackupPlayerPersona(
    val personaId: String, val displayName: String, val tagline: String, val pronouns: String,
    val personaText: String, val avatarSha256: String, val avatarPrompt: String,
    val isDefault: Boolean, val createdAtMs: Long, val updatedAtMs: Long,
) {
    fun draft() = PersonaForgeResult(displayName, tagline, pronouns, personaText, avatarPrompt)
    fun entity(owner: String, id: String, default: Boolean) = VaultPlayerPersonaEntity(
        id, owner, displayName, tagline, pronouns, personaText, avatarSha256, avatarPrompt, default, createdAtMs, updatedAtMs,
    )
}

internal fun VaultPlayerPersonaEntity.portable() = BackupPlayerPersona(
    personaId, displayName, tagline, pronouns, personaText, avatarSha256, avatarPrompt, isDefault, createdAtMs, updatedAtMs,
)

@Serializable
internal data class BackupBookPersonaBinding(val bookId: String, val mode: String, val personaId: String, val updatedAtMs: Long)

@Serializable
internal data class BackupBlob(val sha256: String, val sizeBytes: Long, val mime: String)

@Serializable
internal data class BackupManifest(
    val bundleId: String,
    val formatVersion: Int,
    val createdAtMs: Long,
    val bookCount: Int,
    val blobCount: Int,
    val payloadSha256: String,
    val payloadBytes: Long,
    val blobs: List<BackupBlob>,
) {
    fun summary(header: BackupHeader): BackupInspectSummary {
        require(formatVersion in 1..3 && bundleId == header.bundleId && createdAtMs >= 0L)
        require(bookCount in 0..MAX_BOOKS && blobCount == blobs.size && blobCount <= MAX_BLOBS)
        require(payloadBytes in 1..MAX_PAYLOAD_BYTES && validHash.matches(payloadSha256))
        require(blobs.map { it.sha256 }.distinct().size == blobCount)
        require(blobs.all { validHash.matches(it.sha256) && it.sizeBytes in 0..VaultBlobStore.DEFAULT_MAX_BLOB_BYTES })
        val blobBytes = blobs.sumOf { it.sizeBytes }
        require(blobBytes + payloadBytes <= MAX_TOTAL_BYTES)
        return BackupInspectSummary(bundleId, createdAtMs, bookCount, blobCount, payloadBytes, blobBytes, payloadSha256, header.profile)
    }
}

internal const val MAX_BOOKS = 4096
internal const val MAX_BLOBS = 1024
internal const val MAX_PAYLOAD_BYTES = 32L * 1024 * 1024
internal const val MAX_TOTAL_BYTES = 2L * 1024 * 1024 * 1024
internal const val MAX_ROWS = 100_000
internal val validHash = Regex("[0-9a-f]{64}")

internal fun ByteArray.hex(): String {
    val alphabet = "0123456789abcdef"
    return buildString(size * 2) {
        for (byte in this@hex) {
            append(alphabet[(byte.toInt() and 255) ushr 4])
            append(alphabet[byte.toInt() and 15])
        }
    }
}
