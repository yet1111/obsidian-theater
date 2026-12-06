package com.ye.zhijiantheater.data.persona

import com.ye.zhijiantheater.data.model.TheaterResponse
import com.ye.zhijiantheater.data.network.ChatStreamEvent
import com.ye.zhijiantheater.data.vault.VaultRepository
import com.ye.zhijiantheater.data.workspace.Workspace
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

object MacPlayerPersonaOverlay {
    fun applyIdentity(response: TheaterResponse, effective: EffectivePlayerIdentity?): TheaterResponse {
        if (effective == null || effective.source == EffectivePersonaSource.BOOK_NATIVE) return response
        val name = effective.playerName.ifBlank { response.playerName }
        val hasCustomAvatar = effective.avatarUrl.isNotBlank() && effective.avatarUrl != response.playerAvatarUrl
        return response.copy(
            playerName = name,
            playerAvatarUrl = if (hasCustomAvatar) effective.avatarUrl else response.playerAvatarUrl,
            playerAvatarFile = if (hasCustomAvatar) "" else response.playerAvatarFile,
        )
    }

    fun buildWirePayload(effective: EffectivePlayerIdentity?): JsonObject? {
        if (effective == null || effective.source == EffectivePersonaSource.BOOK_NATIVE) return null
        val name = effective.playerName.trim()
        val pronouns = effective.pronouns.trim()
        val text = effective.personaText.trim()
        if (name.isEmpty() && text.isEmpty()) return null
        return buildJsonObject {
            if (name.isNotEmpty()) put("displayName", name)
            if (pronouns.isNotEmpty()) put("pronouns", pronouns)
            if (text.isNotEmpty()) put("personaText", text)
        }
    }

    suspend fun applyToTheater(
        vault: VaultRepository?,
        ownerKey: String,
        projectId: String,
        response: TheaterResponse,
    ): TheaterResponse {
        if (vault == null || ownerKey.isBlank() || Workspace.isLocalOwnerKey(ownerKey)) return response
        val effective = vault.playerPersonaStore.effectiveForMacBook(
            owner = ownerKey,
            projectId = projectId,
            fallbackPlayerName = response.playerName,
            fallbackAvatarUrl = response.playerAvatarUrl,
            fallbackAvatarFile = response.playerAvatarFile,
        )
        return applyIdentity(response, effective)
    }

    fun streamWithPersona(
        vault: VaultRepository?,
        ownerKeyProvider: suspend () -> String,
        projectId: String,
        openStream: (JsonObject?) -> Flow<ChatStreamEvent>,
    ): Flow<ChatStreamEvent> = flow {
        val owner = ownerKeyProvider().trim()
        val wire = if (vault != null && owner.isNotBlank() && !Workspace.isLocalOwnerKey(owner)) {
            val effective = vault.playerPersonaStore.effectiveForMacBook(owner, projectId, "", "", "")
            buildWirePayload(effective)
        } else null
        emitAll(openStream(wire))
    }
}
