package com.ye.zhijiantheater.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "vault_character_cards")
data class VaultCharacterCardEntity(
    @PrimaryKey val bookId: String, val sourceFormat: String, val specVersion: String,
    val cardFingerprint: String, val creator: String, val tagsJson: String, val alternateGreetingsJson: String,
    val extensionsSummaryJson: String, val importedAtMs: Long,
)

@Entity(tableName = "vault_turn_drafts", primaryKeys = ["ownerKey", "bookId", "sessionId", "requestId"],
    indices = [Index(value = ["ownerKey", "bookId", "sessionId", "status"])])
data class VaultTurnDraftEntity(
    val ownerKey: String, val bookId: String, val sessionId: String, val requestId: String, val turnId: String,
    val attempt: Int, val seq: Int, val mode: String, val targetMsgId: String, val targetUserMsgId: String,
    val expectedHeadMsgId: String, val preallocUserMsgId: String, val preallocAssistantMsgId: String,
    val userText: String, val partialText: String, val model: String, val status: String, val errorReason: String,
    val updatedAtMs: Long,
    @androidx.room.ColumnInfo(defaultValue = "0") val expectedHistoryEpoch: Long = 0,
)
