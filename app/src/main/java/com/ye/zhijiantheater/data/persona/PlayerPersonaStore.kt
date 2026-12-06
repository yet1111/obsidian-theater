package com.ye.zhijiantheater.data.persona

import androidx.room.withTransaction
import com.ye.zhijiantheater.data.local.OfflineDb
import com.ye.zhijiantheater.data.local.VaultBookPersonaBindingEntity
import com.ye.zhijiantheater.data.local.VaultNovelEntity
import com.ye.zhijiantheater.data.local.VaultPlayerPersonaEntity
import com.ye.zhijiantheater.data.vault.VaultBlobMutationLock
import com.ye.zhijiantheater.data.vault.VaultBlobStore
import com.ye.zhijiantheater.data.workspace.Workspace
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

typealias PlayerIdentityResolver = suspend (String, VaultNovelEntity) -> EffectivePlayerIdentity?

data class PersonaLibrary(
    val personas: List<VaultPlayerPersonaEntity>,
    val boundBookCounts: Map<String, Int>,
    val binding: VaultBookPersonaBindingEntity?,
    val effective: EffectivePlayerIdentity?,
)

class PlayerPersonaStore(
    private val db: OfflineDb, private val blobs: VaultBlobStore, private val mutationLock: VaultBlobMutationLock,
) {
    private val dao get() = db.vaultPersonaDao()

    suspend fun effective(owner: String, novel: VaultNovelEntity): EffectivePlayerIdentity = db.withTransaction {
        val binding = dao.binding(owner, novel.bookId)
        val specific = binding?.takeIf { it.mode == BookPersonaBindingMode.SPECIFIC.wire }?.let { dao.findPersona(owner, it.personaId) }
        val asset = novel.playerAvatarAssetKey.takeIf(String::isNotEmpty)?.let { key ->
            db.vaultDao().listAssets(novel.bookId).find { it.assetKey == key }
        }
        PlayerPersonaPromptLogic.resolve(novel, asset, binding, specific, dao.findDefault(owner))
    }

    suspend fun library(
        owner: String,
        book: String?,
        fallbackPlayerName: String = "",
        fallbackAvatarUrl: String = "",
        fallbackAvatarFile: String = "",
    ): PersonaLibrary = db.withTransaction {
        val novel = book?.let { db.vaultDao().findOwnedNovel(it, owner) }
        val resolvedBookId = resolveBindingBookId(owner, book, novel)
        val counts = dao.bindings(owner).filter { it.mode == BookPersonaBindingMode.SPECIFIC.wire }.groupingBy { it.personaId }.eachCount()
        val personas = dao.listPersonas(owner)
        val binding = resolvedBookId?.let { dao.binding(owner, it) }
        val effective = when {
            novel != null -> effective(owner, novel)
            resolvedBookId != null -> effectiveForRemote(owner, binding, fallbackPlayerName, fallbackAvatarUrl, fallbackAvatarFile)
            else -> null
        }
        PersonaLibrary(personas, personas.associate { it.personaId to (counts[it.personaId] ?: 0) }, binding, effective)
    }

    suspend fun effectiveForMacBook(
        owner: String,
        projectId: String,
        fallbackPlayerName: String,
        fallbackAvatarUrl: String,
        fallbackAvatarFile: String,
    ): EffectivePlayerIdentity = db.withTransaction {
        val novel = db.vaultDao().findOwnedNovel(projectId, owner)
        val resolvedBookId = resolveBindingBookId(owner, projectId, novel) ?: projectId.trim()
        val binding = dao.binding(owner, resolvedBookId)
        effectiveForRemote(owner, binding, fallbackPlayerName, fallbackAvatarUrl, fallbackAvatarFile)
    }

    private suspend fun effectiveForRemote(
        owner: String,
        binding: VaultBookPersonaBindingEntity?,
        fallbackPlayerName: String,
        fallbackAvatarUrl: String,
        fallbackAvatarFile: String,
    ): EffectivePlayerIdentity {
        val specific = binding?.takeIf { it.mode == BookPersonaBindingMode.SPECIFIC.wire }
            ?.let { dao.findPersona(owner, it.personaId) }
        return PlayerPersonaPromptLogic.resolveForRemoteBook(
            fallbackPlayerName = fallbackPlayerName,
            fallbackAvatarUrl = fallbackAvatarUrl,
            fallbackAvatarFile = fallbackAvatarFile,
            binding = binding,
            specific = specific,
            default = dao.findDefault(owner),
        )
    }

    suspend fun save(
        owner: String, existingId: String?, draft: PersonaForgeResult, avatarHash: String, staged: PersonaAvatarDraft?,
        creationId: UUID = UUID.randomUUID(),
        isDefaultOverride: Boolean? = null,
    ): String = withContext(Dispatchers.IO) {
        draft.validated()
        val id = existingId ?: creationId.toString()
        mutationLock.withBlobMutation {
            val previous = db.withTransaction {
                val old = dao.findPersona(owner, id)
                if (existingId != null) requireNotNull(old) { "面具已移除" }
                if (avatarHash.isNotEmpty() && avatarHash != old?.avatarSha256) {
                    requireNotNull(staged).publish(owner, avatarHash, blobs)
                }
                val isDefault = isDefaultOverride ?: (old?.isDefault == true)
                if (isDefault) dao.clearDefault(owner)
                val now = System.currentTimeMillis()
                dao.savePersona(VaultPlayerPersonaEntity(id, owner, draft.displayName, draft.tagline, draft.pronouns, draft.personaText,
                    avatarHash, draft.avatarPrompt, isDefault, old?.createdAtMs ?: now, now))
                old?.avatarSha256
            }
            if (!previous.isNullOrEmpty() && previous != avatarHash) prune()
        }
        id
    }

    suspend fun delete(owner: String, id: String) = withContext(Dispatchers.IO) {
        mutationLock.withBlobMutation {
            dao.deletePersona(owner, id)
            prune()
        }
    }

    private suspend fun prune() = blobs.pruneUnreferenced(db.vaultDao().referencedSha256s())

    suspend fun setDefault(owner: String, id: String) = dao.setDefault(owner, id)
    suspend fun clearDefault(owner: String) = dao.clearDefault(owner)

    suspend fun bind(owner: String, book: String, mode: BookPersonaBindingMode, personaId: String? = null) = db.withTransaction {
        val novel = db.vaultDao().findOwnedNovel(book, owner)
        val resolvedBookId = requireNotNull(resolveBindingBookId(owner, book, novel)) { "本工作区没有这本书" }
        val id = if (mode == BookPersonaBindingMode.SPECIFIC) requireNotNull(personaId) else ""
        dao.saveBinding(VaultBookPersonaBindingEntity(resolvedBookId, owner, mode.wire, id, System.currentTimeMillis()))
    }

    companion object {
        internal fun resolveBindingBookId(owner: String, book: String?, ownedNovel: VaultNovelEntity?): String? {
            if (ownedNovel != null) return ownedNovel.bookId
            val clean = book?.trim().orEmpty()
            return if (clean.isNotEmpty() && !Workspace.isLocalOwnerKey(owner)) clean else null
        }
    }
}
