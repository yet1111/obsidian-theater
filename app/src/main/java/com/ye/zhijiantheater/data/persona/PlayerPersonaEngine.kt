package com.ye.zhijiantheater.data.persona

import com.ye.zhijiantheater.data.cardforge.*
import com.ye.zhijiantheater.data.cardimport.*
import com.ye.zhijiantheater.data.relay.DirectRelayTurn
import com.ye.zhijiantheater.data.vault.VaultBlobMutationLock
import com.ye.zhijiantheater.data.vault.VaultBlobStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.nio.file.Files

/** Keeps the sanitized editor image available even if vault GC runs before Save. */
class PersonaAvatarDraft internal constructor(private val owner: String, val previewFile: File) : AutoCloseable {
    internal fun publish(expectedOwner: String, hash: String, blobs: VaultBlobStore) {
        require(owner == expectedOwner)
        previewFile.inputStream().use { blobs.writeVerifiedBlob(hash, it, previewFile.length()) }
    }

    override fun close() { previewFile.delete() }
}

class PlayerPersonaEngine internal constructor(
    private val text: ForgeTextExecutor, private val chat: ForgeChatExecutor, private val images: ForgeImageExecutor,
    private val blobs: VaultBlobStore, private val mutationLock: VaultBlobMutationLock, private val staging: File,
    private val sanitizer: CardImageSanitizer = AndroidCardImageSanitizer,
) {
    internal fun cleanupStaleImages() {
        val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        staging.listFiles()?.filter { it.isFile && it.lastModified() < cutoff }?.forEach { it.delete() }
    }

    suspend fun runInterviewTurn(
        owner: String, model: String, brief: String, history: List<ForgeInterviewMessage>, input: String,
    ): ForgeInterviewTurnResult {
        val turns = buildList {
            if (brief.isNotBlank()) add(DirectRelayTurn("user", "我的主控灵感：$brief"))
            history.takeLast(24).forEach {
                val body = CardForgeInterviewLogic.formatTranscriptForGeneration(listOf(it))
                add(DirectRelayTurn(if (it.role == ForgeInterviewRole.USER) "user" else "assistant", body))
            }
            add(DirectRelayTurn("user", input))
        }
        val raw = chat.completeTurns(owner, model, PlayerPersonaPromptLogic.INTERVIEW, turns, 1536, "low")
        return PlayerPersonaPromptLogic.parseInterview(raw)
    }

    suspend fun generatePersona(owner: String, model: String, brief: String, history: List<ForgeInterviewMessage>): PersonaForgeResult {
        val transcript = CardForgeInterviewLogic.formatTranscriptForGeneration(history, maxChars = Int.MAX_VALUE)
        require(brief.isNotBlank() || transcript.isNotBlank()) { "请填写一句灵感或完成共创问答" }
        val raw = text.complete(owner, model, PlayerPersonaPromptLogic.GENERATE, "$brief\n\n$transcript", 2560, "low")
        return PlayerPersonaPromptLogic.parsePersona(raw)
    }

    suspend fun generateAvatar(
        owner: String,
        prompt: String,
        style: ForgeImageStyle? = null,
        keepDraft: (PersonaAvatarDraft) -> Unit = { it.close() },
    ): String {
        require(prompt.isNotBlank() && prompt.toByteArray().size <= 1200) { "请填写不超过1200字节的头像描述" }
        val composed = if (style == null) prompt else CardForgePromptLogic.buildImagePrompt(prompt, CardImageRole.AVATAR, style)
        val bytes = images.generate(owner, composed, "square")
        return importAvatarFromStream(owner, { bytes.inputStream() }, keepDraft)
    }

    suspend fun importAvatarFromStream(
        owner: String, open: () -> InputStream, keepDraft: (PersonaAvatarDraft) -> Unit = { it.close() },
    ): String = withContext(Dispatchers.IO) {
        val limits = CardImportLimits()
        Files.createDirectories(staging.toPath())
        val raw = File.createTempFile("input-", null, staging)
        try {
            open().use { input -> raw.outputStream().use { input.copyLimited(it, limits.imageBytes) } }
            val clean = File.createTempFile("avatar-", ".jpg", staging)
            var retained = false
            try {
                sanitizer.sanitize(raw, clean, CardImageRole.AVATAR, limits)
                ensureActive()
                mutationLock.withBlobMutation {
                    val hash = clean.inputStream().use { blobs.writeBlob(it, limits.imageBytes).first }
                    keepDraft(PersonaAvatarDraft(owner, clean))
                    retained = true
                    hash
                }
            } finally {
                if (!retained) clean.delete()
            }
        } finally {
            raw.delete()
        }
    }
}
