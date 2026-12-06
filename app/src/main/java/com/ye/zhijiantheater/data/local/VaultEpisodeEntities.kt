package com.ye.zhijiantheater.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index

enum class EpisodeStatus { PENDING, CLAIMED, DISPATCHED, READY, FAILED, STALE, USER_DELETED }

@Entity(
    tableName = "vault_episodes",
    primaryKeys = ["ownerKey", "bookId", "sessionId", "cardId"],
    foreignKeys = [
        ForeignKey(entity = VaultNovelEntity::class, parentColumns = ["bookId"], childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = VaultSessionEntity::class, parentColumns = ["bookId", "sessionId"],
            childColumns = ["bookId", "sessionId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = VaultMessageEntity::class, parentColumns = ["bookId", "sessionId", "msgId"],
            childColumns = ["bookId", "sessionId", "startUserId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = VaultMessageEntity::class, parentColumns = ["bookId", "sessionId", "msgId"],
            childColumns = ["bookId", "sessionId", "endAssistantId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [
        Index(value = ["ownerKey", "bookId", "sessionId", "startUserId", "endAssistantId"], unique = true),
        Index(value = ["bookId", "sessionId", "startUserId"]),
        Index(value = ["bookId", "sessionId", "endAssistantId"]),
    ],
)
data class VaultEpisodeEntity(
    val ownerKey: String, val bookId: String, val sessionId: String, val cardId: String,
    val startUserId: String, val endAssistantId: String, val sourceHash: String,
    val revision: Long, val status: EpisodeStatus, val updatedAtMs: Long,
    val claimToken: String? = null, val leaseUntilMs: Long? = null,
    val humanEdited: Boolean = false, val payloadJson: String? = null,
    @androidx.room.ColumnInfo(defaultValue = "0") val extractRevision: Long = 0,
)

@Entity(
    tableName = "vault_episode_keywords",
    primaryKeys = ["ownerKey", "bookId", "sessionId", "cardId", "normalizedKeyword"],
    foreignKeys = [ForeignKey(entity = VaultEpisodeEntity::class, parentColumns = ["ownerKey", "bookId", "sessionId", "cardId"],
        childColumns = ["ownerKey", "bookId", "sessionId", "cardId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["ownerKey", "bookId", "sessionId", "normalizedKeyword", "cardId"])],
)
data class VaultEpisodeKeywordEntity(
    val ownerKey: String, val bookId: String, val sessionId: String, val cardId: String, val normalizedKeyword: String,
)
