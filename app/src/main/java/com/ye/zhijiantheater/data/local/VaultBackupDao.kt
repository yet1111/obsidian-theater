package com.ye.zhijiantheater.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction

data class ShelfMetadata(
    val bookId: String, val legacyProjectId: String, val title: String, val name: String,
    val highlightsJson: String, val coverBgAssetKey: String, val lastUpdatedMs: Long,
    val heroineAvatarAssetKey: String = "", val playerAvatarAssetKey: String = "",
)

@Dao
abstract class VaultBackupDao {
    @Query("""SELECT n.bookId, n.legacyProjectId, n.title, n.name, n.highlightsJson, n.coverBgAssetKey, n.lastUpdatedMs,
        n.heroineAvatarAssetKey, n.playerAvatarAssetKey
        FROM vault_novels n JOIN local_state s ON s.stateKey='vault.owner.' || n.bookId WHERE s.json=:owner
        ORDER BY n.lastUpdatedMs DESC, n.bookId""")
    abstract suspend fun shelfMetadata(owner: String): List<ShelfMetadata>

    @Query("""SELECT a.* FROM vault_assets a JOIN vault_novels n ON n.bookId=a.bookId
        JOIN local_state s ON s.stateKey='vault.owner.' || n.bookId
        WHERE s.json=:owner AND (a.assetKey=n.coverBgAssetKey OR a.kind IN ('scene','gallery','background','avatar'))""")
    abstract suspend fun shelfArtwork(owner: String): List<VaultAssetEntity>

    @Transaction
    open suspend fun readSnapshot(read: suspend () -> Unit) = read()

    @Transaction
    open suspend fun replaceOwnerWorkspace(replace: suspend () -> Unit, beforeCommitHook: suspend () -> Unit = {}) {
        replace()
        beforeCommitHook()
    }

    @Query("SELECT bookId FROM vault_novels UNION SELECT substr(stateKey,13) FROM local_state WHERE stateKey GLOB 'vault.owner.*'")
    abstract suspend fun occupiedBooks(): List<String>

    @Query("SELECT substr(stateKey,13) FROM local_state WHERE stateKey GLOB 'vault.owner.*' AND json=:owner")
    abstract suspend fun ownedBookIds(owner: String): List<String>

    @Query("SELECT n.* FROM vault_novels n JOIN local_state s ON s.stateKey='vault.owner.' || n.bookId " +
        "WHERE s.json=:owner ORDER BY n.bookId")
    abstract suspend fun ownedNovels(owner: String): List<VaultNovelEntity>

    @Query("SELECT 'vault.lore.' || bookId || '.' || sessionId FROM vault_sessions " +
        "UNION SELECT stateKey FROM local_state WHERE stateKey GLOB 'vault.lore.*'")
    abstract suspend fun occupiedRadarKeys(): List<String>

    @Query("SELECT bookId FROM vault_sessions WHERE 'vault.lore.' || bookId || '.' || sessionId=:key")
    abstract suspend fun radarOwners(key: String): List<String>

    @Query("SELECT * FROM local_state WHERE stateKey IN (:keys)")
    abstract suspend fun states(keys: List<String>): List<LocalStateEntity>

    @Query("SELECT stateKey FROM local_state WHERE substr(stateKey,1,length(:prefix))=:prefix")
    abstract suspend fun stateKeys(prefix: String): List<String>

    @Query("DELETE FROM local_state WHERE stateKey IN (:keys)")
    abstract suspend fun deleteStates(keys: List<String>)

    @Insert abstract suspend fun insertStates(rows: List<LocalStateEntity>)

    @Query("DELETE FROM vault_novels WHERE bookId=:id")
    abstract suspend fun deleteNovel(id: String)

    @Insert abstract suspend fun insertNovel(rows: List<VaultNovelEntity>)

    @Query("SELECT * FROM vault_character_cards WHERE bookId=:id")
    abstract suspend fun readCharacterCard(id: String): List<VaultCharacterCardEntity>

    @Query("DELETE FROM vault_character_cards WHERE bookId=:id")
    abstract suspend fun deleteCharacterCard(id: String)

    @Insert abstract suspend fun insertCharacterCard(rows: List<VaultCharacterCardEntity>)

    @Query("SELECT * FROM vault_lore_entries WHERE bookId=:id")
    abstract suspend fun readLoreEntry(id: String): List<VaultLoreEntryEntity>

    @Query("DELETE FROM vault_lore_entries WHERE bookId=:id")
    abstract suspend fun deleteLoreEntry(id: String)

    @Insert abstract suspend fun insertLoreEntry(rows: List<VaultLoreEntryEntity>)

    @Query("SELECT * FROM vault_sessions WHERE bookId=:id")
    abstract suspend fun readSession(id: String): List<VaultSessionEntity>

    @Query("DELETE FROM vault_sessions WHERE bookId=:id")
    abstract suspend fun deleteSession(id: String)

    @Insert abstract suspend fun insertSession(rows: List<VaultSessionEntity>)

    @Query("SELECT * FROM vault_messages WHERE bookId=:id")
    abstract suspend fun readMessage(id: String): List<VaultMessageEntity>

    @Query("DELETE FROM vault_messages WHERE bookId=:id")
    abstract suspend fun deleteMessage(id: String)

    @Insert abstract suspend fun insertMessage(rows: List<VaultMessageEntity>)

    @Query("SELECT * FROM vault_archive_snapshots WHERE bookId=:id")
    abstract suspend fun readArchiveSnapshot(id: String): List<VaultArchiveSnapshotEntity>

    @Query("DELETE FROM vault_archive_snapshots WHERE bookId=:id")
    abstract suspend fun deleteArchiveSnapshot(id: String)

    @Insert abstract suspend fun insertArchiveSnapshot(rows: List<VaultArchiveSnapshotEntity>)

    @Query("SELECT * FROM vault_assets WHERE bookId=:id")
    abstract suspend fun readAsset(id: String): List<VaultAssetEntity>

    @Query("DELETE FROM vault_assets WHERE bookId=:id")
    abstract suspend fun deleteAsset(id: String)

    @Insert abstract suspend fun insertAsset(rows: List<VaultAssetEntity>)

    @Query("SELECT * FROM vault_turn_drafts WHERE bookId=:id AND ownerKey=:owner AND status IN ('STREAMING','INTERRUPTED','CONFLICT')")
    abstract suspend fun readTurnDraft(id: String, owner: String): List<VaultTurnDraftEntity>

    @Query("DELETE FROM vault_turn_drafts WHERE ownerKey=:owner AND bookId=:id")
    abstract suspend fun deleteBookDrafts(owner: String, id: String)

    @Query("DELETE FROM vault_turn_drafts WHERE ownerKey=:owner")
    abstract suspend fun deleteDrafts(owner: String)

    @Insert abstract suspend fun insertTurnDraft(rows: List<VaultTurnDraftEntity>)
}
