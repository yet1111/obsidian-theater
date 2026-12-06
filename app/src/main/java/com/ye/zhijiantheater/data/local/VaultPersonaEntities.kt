package com.ye.zhijiantheater.data.local

import androidx.room.Entity
import androidx.room.Index

@Entity(
    tableName = "vault_player_personas",
    primaryKeys = ["ownerKey", "personaId"],
    indices = [Index("ownerKey", "updatedAtMs"), Index("ownerKey", "isDefault")],
)
data class VaultPlayerPersonaEntity(
    val personaId: String,
    val ownerKey: String,
    val displayName: String,
    val tagline: String,
    val pronouns: String,
    val personaText: String,
    val avatarSha256: String,
    val avatarPrompt: String,
    val isDefault: Boolean,
    val createdAtMs: Long,
    val updatedAtMs: Long,
)

@Entity(
    tableName = "vault_book_persona_bindings",
    primaryKeys = ["ownerKey", "bookId"],
    indices = [Index("ownerKey", "personaId")],
)
data class VaultBookPersonaBindingEntity(
    val bookId: String,
    val ownerKey: String,
    val mode: String,
    val personaId: String,
    val updatedAtMs: Long,
)
