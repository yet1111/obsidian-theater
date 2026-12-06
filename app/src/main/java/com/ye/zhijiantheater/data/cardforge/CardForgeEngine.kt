package com.ye.zhijiantheater.data.cardforge

import com.ye.zhijiantheater.data.cardimport.AndroidCardImageSanitizer
import com.ye.zhijiantheater.data.cardimport.CardImageRole
import com.ye.zhijiantheater.data.cardimport.CardImageSanitizer
import com.ye.zhijiantheater.data.cardimport.CardImportException
import com.ye.zhijiantheater.data.cardimport.CardImportLimits
import com.ye.zhijiantheater.data.cardimport.CardImportPreview
import com.ye.zhijiantheater.data.cardimport.ImportedCardAsset
import com.ye.zhijiantheater.data.cardimport.copyLimited
import com.ye.zhijiantheater.data.local.VaultNovelEntity
import com.ye.zhijiantheater.data.relay.DirectRelayTurn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.security.DigestInputStream
import java.security.MessageDigest

internal fun interface ForgeTextExecutor {
    suspend fun complete(
        ownerKey: String, modelSelection: String, systemPrompt: String, userPrompt: String, maxTokens: Int, reasoningEffort: String?,
    ): String
}

internal fun interface ForgeImageExecutor {
    suspend fun generate(ownerKey: String, prompt: String, aspect: String): ByteArray
}

internal fun interface ForgeChatExecutor {
    suspend fun completeTurns(
        ownerKey: String, modelSelection: String, systemPrompt: String, turns: List<DirectRelayTurn>,
        maxTokens: Int, reasoningEffort: String?,
    ): String
}

internal fun interface ForgeCardCommitter {
    suspend fun commit(preview: CardImportPreview, ownerKey: String, selectedGreetingIndex: Int): VaultNovelEntity
}

class CardForgeEngine internal constructor(
    stagingRoot: File,
    private val textExecutor: ForgeTextExecutor,
    private val imageExecutor: ForgeImageExecutor,
    private val committer: ForgeCardCommitter,
    private val onCommitted: () -> Unit,
    private val sanitizer: CardImageSanitizer = AndroidCardImageSanitizer,
    private val limits: CardImportLimits = CardImportLimits(),
    private val chatExecutor: ForgeChatExecutor = ForgeChatExecutor { owner, model, system, turns, budget, effort ->
        val dialogue = turns.joinToString("\n\n") { "${it.role}: ${it.content}" }
        textExecutor.complete(owner, model, system, dialogue, budget, effort)
    },
) {
    private val staging = CardForgeStaging(stagingRoot)

    suspend fun runInterviewTurn(
        ownerKey: String, modelSelection: String, history: List<ForgeInterviewMessage>, brief: ForgeBrief, userInput: String,
    ): ForgeInterviewTurnResult = withContext(Dispatchers.Default) {
        val turns = CardForgeInterviewLogic.buildInterviewTurns(history, brief, userInput)
        ensureActive()
        val systemPrompt = CardForgeInterviewLogic.buildInterviewSystemPrompt()
        val raw = chatExecutor.completeTurns(ownerKey, modelSelection, systemPrompt, turns, 2048, "low")
        ensureActive()
        CardForgeInterviewLogic.parseInterviewTurn(raw)
    }

    suspend fun generateOutline(
        ownerKey: String, modelSelection: String, brief: ForgeBrief, previous: ForgeOutline? = null, revisionNote: String = "",
        interviewNotes: String = "",
    ): ForgeOutline = withContext(Dispatchers.Default) {
        val pair = CardForgePromptLogic.buildOutlinePrompts(brief, previous, revisionNote, interviewNotes)
        val raw = textExecutor.complete(ownerKey, modelSelection, pair.systemPrompt, pair.userPrompt, 2048, "low")
        ensureActive()
        CardForgeParserLogic.parseOutline(raw, brief, previous)
    }

    suspend fun generateCard(
        ownerKey: String, modelSelection: String, brief: ForgeBrief, outline: ForgeOutline? = null,
        previous: ForgeCardDraft? = null, revisionNote: String = "", interviewNotes: String = "",
    ): ForgeCardDraft = withContext(Dispatchers.Default) {
        val pair = CardForgePromptLogic.buildCardPrompts(brief, outline, previous, revisionNote, interviewNotes)
        val tokenBudget = if (brief.effectiveLoreCount > 8) 12288 else 8192
        val raw = textExecutor.complete(ownerKey, modelSelection, pair.systemPrompt, pair.userPrompt, tokenBudget, null)
        ensureActive()
        CardForgeParserLogic.parseCardDraft(raw, brief, outline, previous)
    }

    suspend fun generateDraftImage(
        ownerKey: String, sessionStagingDir: File, role: CardImageRole, prompt: String,
        style: ForgeImageStyle, syncAvatarFromCover: Boolean = false,
    ): Map<CardImageRole, ImportedCardAsset> {
        withContext(Dispatchers.IO) { staging.requireSession(sessionStagingDir) }
        val composed = CardForgePromptLogic.buildImagePrompt(prompt, role, style)
        val aspect = when (role) {
            CardImageRole.COVER -> "portrait"
            CardImageRole.AVATAR -> "square"
        }
        val bytes = imageExecutor.generate(ownerKey, composed, aspect)
        return importDraftImageFromStream(sessionStagingDir, role, { bytes.inputStream() }, syncAvatarFromCover)
    }

    suspend fun importDraftImageFromStream(
        sessionStagingDir: File, role: CardImageRole, openStream: () -> InputStream, syncAvatarFromCover: Boolean = false,
    ): Map<CardImageRole, ImportedCardAsset> {
        val context = currentCoroutineContext()
        var imageDir: File? = null
        var delivered = false
        try {
            val assets = runInterruptible(Dispatchers.IO) {
                val dir = staging.newImageDirectory(sessionStagingDir).also { imageDir = it }
                val raw = dir.resolve("raw")
                openStream().use { input -> raw.outputStream().use { input.copyLimited(it, limits.imageBytes) } }
                val roles = if (role == CardImageRole.COVER && syncAvatarFromCover) listOf(role, CardImageRole.AVATAR) else listOf(role)
                val result = roles.associateWith { target ->
                    context.ensureActive()
                    val file = dir.resolve(target.fileParam)
                    sanitizer.sanitize(raw, file, target, limits)
                    val hash = file.inputStream().use { hashAndCopy(it) }
                    ImportedCardAsset(target, file, hash)
                }
                Files.delete(raw.toPath())
                result
            }
            delivered = true
            return assets
        } finally {
            if (!delivered) imageDir?.let(staging::discard)
        }
    }

    suspend fun commitDraft(
        ownerKey: String, draft: ForgeCardDraft, assets: Map<CardImageRole, ImportedCardAsset>, selectedGreetingIndex: Int = 0,
    ): VaultNovelEntity = withContext(Dispatchers.IO) {
        val card = CardForgeParserLogic.toImportedCard(draft)
        val commitStaging = staging.newCommit()
        try {
            val copies = assets.map { (role, asset) ->
                ensureActive()
                if (role != asset.role) throw CardImportException("工坊图片角色不匹配")
                val source = staging.requireAsset(asset.sanitized)
                val target = commitStaging.resolve(role.fileParam)
                val hash = Files.newInputStream(source, NOFOLLOW_LINKS).use { input ->
                    target.outputStream().use { output -> hashAndCopy(input, output) }
                }
                if (hash != asset.sha256) throw CardImportException("工坊图片已改变，请重新选取")
                ImportedCardAsset(role, target, hash)
            }
            ensureActive()
            val preview = CardImportPreview(card, "FORGE", copies, commitStaging)
            committer.commit(preview, ownerKey, selectedGreetingIndex).also { onCommitted() }
        } finally {
            staging.discard(commitStaging)
        }
    }

    private fun hashAndCopy(input: InputStream, output: OutputStream? = null): String {
        val digest = MessageDigest.getInstance("SHA-256")
        DigestInputStream(input, digest).copyLimited(output, limits.imageBytes)
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun createSessionStagingDir(): File = staging.newSession()

    fun cleanupStagingDir(dir: File?) = staging.cleanupSession(dir)

    fun cleanupAllStaleStaging() = staging.cleanupStale()
}
