package com.ye.zhijiantheater.data.local

import androidx.room.*

enum class CoreFactCategory { STOP_POINT, RELATION, ARRANGEMENT, CAST, ECHO, KNOWLEDGE }
enum class CoreEventOp { UPSERT, RESOLVE, REMOVE, RELEASE_AUTO }
enum class CoreEventOrigin { AUTO, MANUAL }
enum class CoreEventStatus { ACTIVE, STALE, USER_DELETED }

@Entity(
    tableName = "vault_core_events",
    primaryKeys = ["ownerKey", "bookId", "sessionId", "eventId"],
    foreignKeys = [
        ForeignKey(entity = VaultNovelEntity::class, parentColumns = ["bookId"],
            childColumns = ["bookId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = VaultSessionEntity::class, parentColumns = ["bookId", "sessionId"],
            childColumns = ["bookId", "sessionId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = VaultMessageEntity::class, parentColumns = ["bookId", "sessionId", "msgId"],
            childColumns = ["bookId", "sessionId", "anchorMsgId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = VaultEpisodeEntity::class, parentColumns = ["ownerKey", "bookId", "sessionId", "cardId"],
            childColumns = ["ownerKey", "bookId", "sessionId", "episodeCardId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [
        Index(value = ["ownerKey", "bookId", "sessionId", "seq"], unique = true),
        Index(value = ["ownerKey", "bookId", "sessionId", "episodeCardId", "episodeRevision", "opIndex"], unique = true),
        Index(value = ["bookId", "sessionId", "anchorMsgId"]),
        Index(value = ["ownerKey", "bookId", "sessionId", "episodeCardId"]),
        Index(value = ["ownerKey", "bookId", "sessionId", "factKey", "seq"]),
    ],
)
data class VaultCoreEventEntity(
    val ownerKey: String,
    val bookId: String,
    val sessionId: String,
    val eventId: String,
    val anchorMsgId: String,
    val episodeCardId: String?,
    val episodeRevision: Long?,
    val sourceHash: String,
    val seq: Long,
    val opIndex: Int,
    val category: CoreFactCategory,
    val factKey: String,
    val op: CoreEventOp,
    val origin: CoreEventOrigin,
    val status: CoreEventStatus,
    val payloadJson: String?,
    val createdAtMs: Long,
    val updatedAtMs: Long,
)

@Entity(
    tableName = "vault_episode_core_inputs",
    primaryKeys = ["ownerKey", "bookId", "sessionId", "consumerCardId", "sourceEventId"],
    foreignKeys = [
        ForeignKey(entity = VaultEpisodeEntity::class, parentColumns = ["ownerKey", "bookId", "sessionId", "cardId"],
            childColumns = ["ownerKey", "bookId", "sessionId", "consumerCardId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = VaultCoreEventEntity::class, parentColumns = ["ownerKey", "bookId", "sessionId", "eventId"],
            childColumns = ["ownerKey", "bookId", "sessionId", "sourceEventId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [
        Index(value = ["ownerKey", "bookId", "sessionId", "sourceEventId"]),
    ],
)
data class VaultEpisodeCoreInputEntity(
    val ownerKey: String,
    val bookId: String,
    val sessionId: String,
    val consumerCardId: String,
    val sourceEventId: String,
)
