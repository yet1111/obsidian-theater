package com.ye.zhijiantheater.data.local

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert

@Dao
interface VaultGalleryDao {
    @Query(
        """SELECT n.* FROM vault_novels n JOIN local_state s ON s.stateKey = 'vault.owner.' || n.bookId
        WHERE s.json = :owner AND (n.bookId = :projectId OR n.legacyProjectId = :projectId)
        ORDER BY n.lastUpdatedMs DESC, n.bookId LIMIT 1""",
    )
    suspend fun findOwnedNovel(projectId: String, owner: String): VaultNovelEntity?

    @Query("SELECT * FROM vault_assets WHERE bookId = :bookId ORDER BY assetKey")
    suspend fun listAssets(bookId: String): List<VaultAssetEntity>

    @Query("SELECT * FROM vault_assets WHERE bookId = :bookId AND fileParam = :fileParam LIMIT 1")
    suspend fun findAssetByFileParam(bookId: String, fileParam: String): VaultAssetEntity?

    @Query("SELECT * FROM vault_assets WHERE bookId = :bookId AND sceneId = :sceneId LIMIT 1")
    suspend fun findAssetBySceneId(bookId: String, sceneId: String): VaultAssetEntity?

    @Upsert
    suspend fun upsertAsset(asset: VaultAssetEntity)

    @Query("UPDATE vault_assets SET label = :label, caption = :caption WHERE bookId = :bookId AND assetKey = :assetKey")
    suspend fun updateAssetLabel(bookId: String, assetKey: String, label: String, caption: String): Int

    @Query("DELETE FROM vault_assets WHERE bookId = :bookId AND assetKey IN (:assetKeys)")
    suspend fun deleteAssets(bookId: String, assetKeys: List<String>): Int

    @Query(
        """UPDATE vault_novels
        SET coverBgAssetKey = :coverBgAssetKey, bgEnabled = :bgEnabled,
            heroineAvatarAssetKey = :heroineAvatarAssetKey, playerAvatarAssetKey = :playerAvatarAssetKey,
            prefsJson = :prefsJson, lastUpdatedMs = :updatedAtMs
        WHERE bookId = :bookId""",
    )
    suspend fun updateNovelMedia(
        bookId: String,
        coverBgAssetKey: String,
        bgEnabled: Boolean,
        heroineAvatarAssetKey: String,
        playerAvatarAssetKey: String,
        prefsJson: String,
        updatedAtMs: Long,
    )

    @Query("SELECT DISTINCT sha256 FROM vault_assets WHERE sha256 != '' UNION " +
        "SELECT DISTINCT avatarSha256 FROM vault_player_personas WHERE avatarSha256 != ''")
    suspend fun referencedHashes(): List<String>

    @Query("SELECT * FROM vault_sessions WHERE bookId = :bookId ORDER BY updatedAtMs DESC")
    suspend fun listSessions(bookId: String): List<VaultSessionEntity>

    @Query("SELECT * FROM vault_messages WHERE bookId = :bookId AND sessionId = :sessionId ORDER BY orderIndex")
    suspend fun listMessages(bookId: String, sessionId: String): List<VaultMessageEntity>
}
