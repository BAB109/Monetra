package com.expenseflow.domain.repository

import com.expenseflow.core.common.AppResult
import com.expenseflow.core.database.converter.PendingTransactionStatus
import com.expenseflow.domain.model.Expense
import com.expenseflow.domain.model.PendingTransaction
import kotlinx.coroutines.flow.Flow

class DuplicateTransactionException(fingerprint: String) :
    IllegalStateException("Duplicate transaction detected for fingerprint prefix ${fingerprint.take(8)}")

interface PendingTransactionRepository {
    fun observePendingTransactions(): Flow<List<PendingTransaction>>
    fun observePendingCount(): Flow<Int>
    suspend fun recordPendingTransaction(
        amountCents: Long,
        merchant: String?,
        transactionDate: Long,
        sourceApplication: String,
        transactionReference: String?,
        fingerprint: String,
        expiresAt: Long,
    ): AppResult<PendingTransaction>

    suspend fun promoteToExpense(
        pendingId: String,
        title: String,
        amountCents: Long,
        categoryId: String,
        merchant: String?,
        expenseDate: String,
        notes: String?,
    ): AppResult<Expense>

    suspend fun updateStatus(
        pendingId: String,
        expectedCurrentStatus: PendingTransactionStatus,
        newStatus: PendingTransactionStatus,
    ): AppResult<Unit>

    suspend fun deletePendingTransaction(pendingId: String): AppResult<Unit>
    suspend fun clearAllPending(): AppResult<Int>
    suspend fun deleteExpired(): AppResult<Int>
}
