package com.expenseflow.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.expenseflow.core.database.converter.PendingTransactionStatus
import com.expenseflow.core.database.entity.PendingTransactionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface PendingTransactionDao {

    @Query("SELECT * FROM pending_transactions WHERE status = :status ORDER BY detected_at DESC")
    fun observeByStatus(status: PendingTransactionStatus = PendingTransactionStatus.PENDING): Flow<List<PendingTransactionEntity>>

    @Query("SELECT COUNT(*) FROM pending_transactions WHERE status = :status")
    fun observeCountByStatus(status: PendingTransactionStatus = PendingTransactionStatus.PENDING): Flow<Int>

    @Query("SELECT * FROM pending_transactions WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): PendingTransactionEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: PendingTransactionEntity)

    @Query("UPDATE pending_transactions SET status = :newStatus WHERE id = :id AND status = :expectedCurrentStatus")
    suspend fun transitionStatus(
        id: String,
        expectedCurrentStatus: PendingTransactionStatus,
        newStatus: PendingTransactionStatus,
    ): Int

    @Query("DELETE FROM pending_transactions WHERE id = :id")
    suspend fun deleteById(id: String): Int

    @Query("DELETE FROM pending_transactions WHERE status = :status")
    suspend fun deleteAllByStatus(status: PendingTransactionStatus = PendingTransactionStatus.PENDING): Int

    @Query("DELETE FROM pending_transactions WHERE status = :status AND expires_at <= :nowEpochMillis")
    suspend fun deleteExpired(
        nowEpochMillis: Long,
        status: PendingTransactionStatus = PendingTransactionStatus.PENDING,
    ): Int
}
