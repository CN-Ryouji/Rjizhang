package com.oentap.ledger.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.oentap.ledger.data.entity.AccountEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface AccountDao {

    @Insert
    suspend fun insert(entity: AccountEntity): Long

    @Update
    suspend fun update(entity: AccountEntity)

    @Query("SELECT * FROM account WHERE isDelete = 0 ORDER BY \"order\", id")
    fun observe(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM account WHERE isDelete = 0 ORDER BY \"order\", id")
    suspend fun all(): List<AccountEntity>

    @Query("SELECT * FROM account WHERE id = :id")
    suspend fun find(id: Long): AccountEntity?

    @Query("SELECT * FROM account WHERE id = :id")
    fun observeById(id: Long): Flow<AccountEntity?>

    @Query("SELECT * FROM account WHERE type = :type AND isDelete = 0 ORDER BY \"order\", id")
    suspend fun byType(type: Int): List<AccountEntity>

    @Query("UPDATE account SET balance = :balance WHERE id = :id")
    suspend fun updateBalance(id: Long, balance: Double)

    @Query("UPDATE account SET isDelete = 1, deleteState = :state WHERE id = :id")
    suspend fun softDelete(id: Long, state: Int)

    @Query("SELECT COUNT(*) FROM account WHERE isDelete = 0")
    suspend fun count(): Long
}
