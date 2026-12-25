package com.expenseflow.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.expenseflow.core.database.entity.ExpenseEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ExpenseDao {

    @Query("SELECT * FROM expenses WHERE deleted_at IS NULL ORDER BY expense_date DESC, created_at DESC")
    fun observeActiveExpenses(): Flow<List<ExpenseEntity>>

    @Query(
        """
        SELECT * FROM expenses
        WHERE deleted_at IS NULL
          AND (:categoryId IS NULL OR category_id = :categoryId)
          AND (:monthPrefix IS NULL OR expense_date LIKE :monthPrefix || '%')
          AND (:searchQuery IS NULL OR title LIKE '%' || :searchQuery || '%' OR merchant LIKE '%' || :searchQuery || '%')
        ORDER BY
          CASE WHEN :sortOrder = 'NEWEST' THEN expense_date END DESC,
          CASE WHEN :sortOrder = 'NEWEST' THEN created_at END DESC,
          CASE WHEN :sortOrder = 'OLDEST' THEN expense_date END ASC,
          CASE WHEN :sortOrder = 'OLDEST' THEN created_at END ASC,
          CASE WHEN :sortOrder = 'AMOUNT_DESC' THEN amount_cents END DESC,
          CASE WHEN :sortOrder = 'AMOUNT_ASC' THEN amount_cents END ASC,
          created_at DESC
        """,
    )
    fun observeFilteredExpenses(
        categoryId: String?,
        monthPrefix: String?,
        searchQuery: String?,
        sortOrder: String,
    ): Flow<List<ExpenseEntity>>

    @Query("SELECT * FROM expenses WHERE deleted_at IS NULL AND expense_date LIKE :monthPrefix || '%' ORDER BY expense_date DESC, created_at DESC")
    fun observeActiveByMonth(monthPrefix: String): Flow<List<ExpenseEntity>>

    @Query("SELECT * FROM expenses WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ExpenseEntity?

    @Query("SELECT * FROM expenses WHERE client_uuid = :clientUuid LIMIT 1")
    suspend fun getByClientUuid(clientUuid: String): ExpenseEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM expenses WHERE transaction_fingerprint = :fingerprint)")
    suspend fun existsByFingerprint(fingerprint: String): Boolean

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(expense: ExpenseEntity)

    @Update
    suspend fun update(expense: ExpenseEntity): Int

    @Query("UPDATE expenses SET deleted_at = :deletedAt, updated_at = :updatedAt WHERE id = :id AND deleted_at IS NULL")
    suspend fun softDelete(id: String, deletedAt: Long, updatedAt: Long): Int
}
