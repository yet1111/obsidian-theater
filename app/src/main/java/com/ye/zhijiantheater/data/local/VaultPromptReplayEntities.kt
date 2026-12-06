package com.ye.zhijiantheater.data.local

import androidx.room.Entity
import androidx.room.Index

@Entity(
    tableName = "vault_prompt_sessions",
    primaryKeys = ["ownerKey", "bookId", "sessionId"],
)
data class VaultPromptSessionEntity(
    val ownerKey: String,
    val bookId: String,
    val sessionId: String,
    val promptVersion: Int,
    val layoutMode: String,
    val frozenSystemPrompt: String,
    val staticGeminiSha256: String,
    val frozenArchiveRev: String,
    val updatedAtMs: Long,
)

@Entity(
    tableName = "vault_prompt_turn_snapshots",
    primaryKeys = ["ownerKey", "bookId", "sessionId", "assistantMsgId"],
    indices = [Index(value = ["ownerKey", "bookId", "sessionId", "parentUserMsgId"])],
)
data class VaultPromptTurnSnapshotEntity(
    val ownerKey: String,
    val bookId: String,
    val sessionId: String,
    val assistantMsgId: String,
    val parentUserMsgId: String,
    val promptVersion: Int,
    val renderedUserText: String,
    val injectedLoreIdsJson: String,
    val trimAnchorMsgId: String,
    val coveredArchiveRev: String,
    val updatedAtMs: Long,
    @androidx.room.ColumnInfo(defaultValue = "'[]'") val injectedMemoryRefsJson: String = "[]",
    @androidx.room.ColumnInfo(defaultValue = "''") val injectedCoreStateHash: String = "",
    @androidx.room.ColumnInfo(defaultValue = "''") val renderedPromptPartsJson: String = "",
)

@Entity(
    tableName = "vault_prompt_draft_snapshots",
    primaryKeys = ["ownerKey", "bookId", "sessionId", "requestId"],
)
data class VaultPromptDraftSnapshotEntity(
    val ownerKey: String,
    val bookId: String,
    val sessionId: String,
    val requestId: String,
    val promptVersion: Int,
    val layoutMode: String,
    val frozenSystemPrompt: String,
    val staticGeminiSha256: String,
    val frozenArchiveRev: String,
    val parentUserMsgId: String,
    val renderedUserText: String,
    val injectedLoreIdsJson: String,
    val trimAnchorMsgId: String,
    val coveredArchiveRev: String,
    val updatedAtMs: Long,
    val appliedNotesCount: Int = 0,
    @androidx.room.ColumnInfo(defaultValue = "'[]'") val injectedMemoryRefsJson: String = "[]",
    @androidx.room.ColumnInfo(defaultValue = "''") val injectedCoreStateHash: String = "",
    @androidx.room.ColumnInfo(defaultValue = "''") val renderedPromptPartsJson: String = "",
)
