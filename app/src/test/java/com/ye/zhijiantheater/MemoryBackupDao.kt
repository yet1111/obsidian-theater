package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.local.*

// Copy-on-write rows let a failed transaction restore the exact pre-call snapshot.
internal class MemoryBackupDao : VaultBackupDao() {
    private val tables = mutableMapOf<Class<*>, List<Any>>()
    var transactions = 0
        private set

    private inline fun <reified T : Any> rows(): List<T> = tables[T::class.java].orEmpty().filterIsInstance<T>()
    private inline fun <reified T : Any> add(values: List<T>) {
        tables[T::class.java] = rows<T>() + values
    }
    private inline fun <reified T : Any> remove(test: (T) -> Boolean) {
        tables[T::class.java] = rows<T>().filterNot(test)
    }

    override suspend fun replaceOwnerWorkspace(replace: suspend () -> Unit, beforeCommitHook: suspend () -> Unit) {
        val previous = tables.toMap()
        transactions++
        try {
            super.replaceOwnerWorkspace(replace, beforeCommitHook)
        } catch (error: Throwable) {
            tables.clear()
            tables.putAll(previous)
            throw error
        }
    }

    fun contents() = tables.toMap()
    override suspend fun occupiedBooks() = (rows<VaultNovelEntity>().map { it.bookId } +
        rows<LocalStateEntity>().filter { it.stateKey.startsWith("vault.owner.") }
            .map { it.stateKey.removePrefix("vault.owner.") }).distinct()
    override suspend fun ownedBookIds(owner: String) = rows<LocalStateEntity>()
        .filter { it.stateKey.startsWith("vault.owner.") && it.json == owner }.map { it.stateKey.removePrefix("vault.owner.") }
    override suspend fun ownedNovels(owner: String) = rows<VaultNovelEntity>().filter { book ->
        rows<LocalStateEntity>().any { it.stateKey == "vault.owner.${book.bookId}" && it.json == owner }
    }
    override suspend fun shelfMetadata(owner: String) = ownedNovels(owner).map {
        ShelfMetadata(
            it.bookId, it.legacyProjectId, it.title, it.name, it.highlightsJson, it.coverBgAssetKey, it.lastUpdatedMs,
            it.heroineAvatarAssetKey, it.playerAvatarAssetKey,
        )
    }
    override suspend fun shelfArtwork(owner: String) = ownedNovels(owner).flatMap { book ->
        readAsset(book.bookId).filter {
            it.assetKey == book.coverBgAssetKey || it.kind in setOf("scene", "gallery", "background", "avatar")
        }
    }
    override suspend fun occupiedRadarKeys() =
        (rows<VaultSessionEntity>().map { "vault.lore.${it.bookId}.${it.sessionId}" } + stateKeys("vault.lore.")).distinct()
    override suspend fun radarOwners(key: String) = rows<VaultSessionEntity>()
        .filter { "vault.lore.${it.bookId}.${it.sessionId}" == key }.map { it.bookId }
    override suspend fun states(keys: List<String>) = rows<LocalStateEntity>().filter { it.stateKey in keys }
    override suspend fun stateKeys(prefix: String) = rows<LocalStateEntity>().map { it.stateKey }.filter { it.startsWith(prefix) }
    override suspend fun deleteStates(keys: List<String>) = remove<LocalStateEntity> { it.stateKey in keys }
    override suspend fun insertStates(rows: List<LocalStateEntity>) {
        val existing = stateKeys("").toMutableSet()
        require(rows.all { existing.add(it.stateKey) })
        add(rows)
    }
    override suspend fun deleteNovel(id: String) = remove<VaultNovelEntity> { it.bookId == id }
    override suspend fun insertNovel(rows: List<VaultNovelEntity>) = add(rows)

    override suspend fun readCharacterCard(id: String) = rows<VaultCharacterCardEntity>().filter { it.bookId == id }
    override suspend fun deleteCharacterCard(id: String) = remove<VaultCharacterCardEntity> { it.bookId == id }
    override suspend fun insertCharacterCard(rows: List<VaultCharacterCardEntity>) = add(rows)

    override suspend fun readLoreEntry(id: String) = rows<VaultLoreEntryEntity>().filter { it.bookId == id }
    override suspend fun deleteLoreEntry(id: String) = remove<VaultLoreEntryEntity> { it.bookId == id }
    override suspend fun insertLoreEntry(rows: List<VaultLoreEntryEntity>) = add(rows)

    override suspend fun readSession(id: String) = rows<VaultSessionEntity>().filter { it.bookId == id }
    override suspend fun deleteSession(id: String) = remove<VaultSessionEntity> { it.bookId == id }
    override suspend fun insertSession(rows: List<VaultSessionEntity>) = add(rows)

    override suspend fun readMessage(id: String) = rows<VaultMessageEntity>().filter { it.bookId == id }
    override suspend fun deleteMessage(id: String) = remove<VaultMessageEntity> { it.bookId == id }
    override suspend fun insertMessage(rows: List<VaultMessageEntity>) = add(rows)

    override suspend fun readArchiveSnapshot(id: String) = rows<VaultArchiveSnapshotEntity>().filter { it.bookId == id }
    override suspend fun deleteArchiveSnapshot(id: String) = remove<VaultArchiveSnapshotEntity> { it.bookId == id }
    override suspend fun insertArchiveSnapshot(rows: List<VaultArchiveSnapshotEntity>) = add(rows)

    override suspend fun readAsset(id: String) = rows<VaultAssetEntity>().filter { it.bookId == id }
    override suspend fun deleteAsset(id: String) = remove<VaultAssetEntity> { it.bookId == id }
    override suspend fun insertAsset(rows: List<VaultAssetEntity>) = add(rows)

    override suspend fun readTurnDraft(id: String, owner: String) = rows<VaultTurnDraftEntity>().filter {
        it.bookId == id && it.ownerKey == owner && it.status in setOf("INTERRUPTED", "STREAMING")
    }
    override suspend fun deleteBookDrafts(owner: String, id: String) = remove<VaultTurnDraftEntity> {
        it.ownerKey == owner && it.bookId == id
    }
    override suspend fun deleteDrafts(owner: String) = remove<VaultTurnDraftEntity> { it.ownerKey == owner }
    override suspend fun insertTurnDraft(rows: List<VaultTurnDraftEntity>) = add(rows)
}
