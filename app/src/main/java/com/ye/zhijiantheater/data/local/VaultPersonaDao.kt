package com.ye.zhijiantheater.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

private const val ORDERED = "SELECT * FROM vault_player_personas WHERE ownerKey=:owner ORDER BY isDefault DESC, updatedAtMs DESC, personaId"

@Dao
abstract class VaultPersonaDao {
    @Query(ORDERED)
    abstract suspend fun listPersonas(owner: String): List<VaultPlayerPersonaEntity>

    @Query(ORDERED)
    abstract fun observePersonas(owner: String): Flow<List<VaultPlayerPersonaEntity>>

    @Query("SELECT * FROM vault_player_personas WHERE ownerKey=:owner AND personaId=:id")
    abstract suspend fun findPersona(owner: String, id: String): VaultPlayerPersonaEntity?

    @Query("SELECT * FROM vault_player_personas WHERE ownerKey=:owner AND isDefault=1 LIMIT 1")
    abstract suspend fun findDefault(owner: String): VaultPlayerPersonaEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM vault_player_personas WHERE ownerKey=:owner AND personaId=:id)")
    abstract suspend fun containsId(owner: String, id: String): Boolean

    @Insert
    protected abstract suspend fun insertPersona(row: VaultPlayerPersonaEntity)

    @Update
    protected abstract suspend fun updatePersona(row: VaultPlayerPersonaEntity)

    @Transaction
    open suspend fun savePersona(row: VaultPlayerPersonaEntity) {
        if (row.isDefault) clearDefault(row.ownerKey)
        if (findPersona(row.ownerKey, row.personaId) == null) insertPersona(row) else updatePersona(row)
    }

    @Query("UPDATE vault_player_personas SET isDefault=0 WHERE ownerKey=:owner AND isDefault=1")
    abstract suspend fun clearDefault(owner: String)

    @Transaction
    open suspend fun setDefault(owner: String, id: String) {
        val row = requireNotNull(findPersona(owner, id)) { "面具已移除" }
        clearDefault(owner)
        updatePersona(row.copy(isDefault = true))
    }

    @Query("DELETE FROM vault_player_personas WHERE ownerKey=:owner AND personaId=:id")
    protected abstract suspend fun deleteRow(owner: String, id: String)

    @Query("DELETE FROM vault_book_persona_bindings WHERE ownerKey=:owner AND mode='specific' AND personaId=:id")
    protected abstract suspend fun deleteSpecific(owner: String, id: String)

    @Transaction
    open suspend fun deletePersona(owner: String, id: String) {
        deleteSpecific(owner, id)
        deleteRow(owner, id)
    }

    @Query("SELECT * FROM vault_book_persona_bindings WHERE ownerKey=:owner AND bookId=:book")
    abstract suspend fun binding(owner: String, book: String): VaultBookPersonaBindingEntity?

    @Query("SELECT * FROM vault_book_persona_bindings WHERE ownerKey=:owner ORDER BY bookId")
    abstract suspend fun bindings(owner: String): List<VaultBookPersonaBindingEntity>

    @Insert
    protected abstract suspend fun insertBinding(row: VaultBookPersonaBindingEntity)

    @Transaction
    open suspend fun saveBinding(row: VaultBookPersonaBindingEntity) {
        require(row.mode in setOf("specific", "book_native", "follow_default"))
        if (row.mode == "specific") requireNotNull(findPersona(row.ownerKey, row.personaId)) else require(row.personaId.isEmpty())
        deleteBinding(row.ownerKey, row.bookId)
        insertBinding(row)
    }

    @Query("DELETE FROM vault_book_persona_bindings WHERE ownerKey=:owner AND bookId=:book")
    abstract suspend fun deleteBinding(owner: String, book: String)

    @Query("DELETE FROM vault_player_personas WHERE ownerKey=:owner")
    protected abstract suspend fun clearPersonas(owner: String)

    @Query("DELETE FROM vault_book_persona_bindings WHERE ownerKey=:owner")
    protected abstract suspend fun clearBindings(owner: String)

    @Transaction
    open suspend fun clearOwner(owner: String) {
        clearBindings(owner)
        clearPersonas(owner)
    }

    @Query("SELECT COUNT(*) FROM vault_book_persona_bindings WHERE ownerKey=:owner AND mode='specific' AND personaId=:id")
    abstract suspend fun countBooksBoundTo(owner: String, id: String): Int

    @Query("SELECT DISTINCT avatarSha256 FROM vault_player_personas WHERE avatarSha256 != ''")
    abstract suspend fun referencedAvatarHashes(): List<String>
}
