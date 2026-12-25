package com.expenseflow.data.repository

import android.database.sqlite.SQLiteConstraintException
import androidx.room.withTransaction
import com.expenseflow.core.common.AppResult
import com.expenseflow.core.common.Clock
import com.expenseflow.core.common.DispatcherProvider
import com.expenseflow.core.common.MoneyUtils
import com.expenseflow.core.common.UuidProvider
import com.expenseflow.core.database.ExpenseFlowDatabase
import com.expenseflow.core.database.converter.ExpenseSource
import com.expenseflow.core.database.converter.PendingTransactionStatus
import com.expenseflow.core.database.converter.SyncState
import com.expenseflow.core.database.dao.ExpenseDao
import com.expenseflow.core.database.dao.PendingTransactionDao
import com.expenseflow.core.database.dao.SyncMetadataDao
import com.expenseflow.core.database.entity.ExpenseEntity
import com.expenseflow.core.database.entity.PendingTransactionEntity
import com.expenseflow.core.database.entity.SyncMetadataEntity
import com.expenseflow.data.local.toDomain
import com.expenseflow.domain.model.Expense
import com.expenseflow.domain.model.PendingTransaction
import com.expenseflow.domain.repository.DuplicateTransactionException
import com.expenseflow.domain.repository.PendingTransactionRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import javax.inject.Inject

class PendingTransactionRepositoryImpl @Inject constructor(
    private val database: ExpenseFlowDatabase,
    private val pendingTransactionDao: PendingTransactionDao,
    private val expenseDao: ExpenseDao,
    private val syncMetadataDao: SyncMetadataDao,
    private val uuidProvider: UuidProvider,
    private val clock: Clock,
    private val dispatchers: DispatcherProvider,
) : PendingTransactionRepository {

    override fun observePendingTransactions(): Flow<List<PendingTransaction>> =
        pendingTransactionDao.observeByStatus(PendingTransactionStatus.PENDING)
            .map { entities -> entities.map { it.toDomain() } }

    override fun observePendingCount(): Flow<Int> =
        pendingTransactionDao.observeCountByStatus(PendingTransactionStatus.PENDING)

    override suspend fun recordPendingTransaction(
        amountCents: Long,
        merchant: String?,
        transactionDate: Long,
        sourceApplication: String,
        transactionReference: String?,
        fingerprint: String,
        expiresAt: Long,
    ): AppResult<PendingTransaction> = withContext(dispatchers.io) {
        try {
            require(amountCents in 1L..MoneyUtils.MAX_AMOUNT_CENTS) {
                "Pending transaction amount must be between 1 and ${MoneyUtils.MAX_AMOUNT_CENTS} subunits."
            }
            require(sourceApplication.isNotBlank()) { "Source application is required." }
            require(fingerprint.isNotBlank()) { "Transaction fingerprint is required." }

            val now = clock.nowEpochMillis()
            val entity = PendingTransactionEntity(
                id = uuidProvider.randomUuid(),
                amountCents = amountCents,
                merchant = merchant?.trim()?.takeIf { it.isNotEmpty() },
                transactionDate = transactionDate,
                sourceApplication = sourceApplication.trim(),
                transactionReference = transactionReference?.trim()?.takeIf { it.isNotEmpty() },
                fingerprint = fingerprint,
                status = PendingTransactionStatus.PENDING,
                detectedAt = now,
                expiresAt = expiresAt,
            )

            database.withTransaction {
                if (expenseDao.existsByFingerprint(fingerprint)) {
                    throw DuplicateTransactionException(fingerprint)
                }
                try {
                    pendingTransactionDao.insert(entity)
                } catch (e: SQLiteConstraintException) {
                    throw DuplicateTransactionException(fingerprint)
                }
            }
            AppResult.Success(entity.toDomain())
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            AppResult.Error(t)
        }
    }

    override suspend fun promoteToExpense(
        pendingId: String,
        title: String,
        amountCents: Long,
        categoryId: String,
        merchant: String?,
        expenseDate: String,
        notes: String?,
    ): AppResult<Expense> = withContext(dispatchers.io) {
        try {
            require(title.trim().isNotEmpty() && title.trim().length <= 120) {
                "Expense title must be between 1 and 120 characters."
            }
            require(amountCents > 0L) { "Expense amount must be greater than zero cents." }

            val now = clock.nowEpochMillis()
            val expenseId = uuidProvider.randomUuid()

            val created = database.withTransaction {
                val pending = pendingTransactionDao.getById(pendingId)
                    ?: throw NoSuchElementException("Pending transaction not found: $pendingId")

                val transitioned = pendingTransactionDao.transitionStatus(
                    id = pendingId,
                    expectedCurrentStatus = PendingTransactionStatus.PENDING,
                    newStatus = PendingTransactionStatus.ADDED,
                )
                if (transitioned == 0) {
                    throw IllegalStateException("Pending transaction $pendingId cannot be promoted from ${pending.status}")
                }

                val expenseEntity = ExpenseEntity(
                    id = expenseId,
                    clientUuid = expenseId,
                    title = title.trim(),
                    amountCents = amountCents,
                    categoryId = categoryId,
                    merchant = merchant?.trim()?.takeIf { it.isNotEmpty() },
                    expenseDate = expenseDate.trim(),
                    notes = notes?.trim()?.takeIf { it.isNotEmpty() },
                    source = ExpenseSource.DETECTED,
                    transactionFingerprint = pending.fingerprint,
                    createdAt = now,
                    updatedAt = now,
                    serverVersion = null,
                    deletedAt = null,
                )
                expenseDao.insert(expenseEntity)

                syncMetadataDao.upsert(
                    SyncMetadataEntity(
                        localExpenseId = expenseId,
                        remoteExpenseId = null,
                        syncState = SyncState.PENDING_CREATE,
                        lastSyncedServerVersion = null,
                        deletedAt = null,
                        pendingIdempotencyKey = uuidProvider.randomUuid(),
                        retryCount = 0,
                        conflictServerPayload = null,
                    ),
                )
                expenseEntity
            }
            AppResult.Success(created.toDomain())
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            AppResult.Error(t)
        }
    }

    override suspend fun updateStatus(
        pendingId: String,
        expectedCurrentStatus: PendingTransactionStatus,
        newStatus: PendingTransactionStatus,
    ): AppResult<Unit> = withContext(dispatchers.io) {
        try {
            val rows = pendingTransactionDao.transitionStatus(pendingId, expectedCurrentStatus, newStatus)
            if (rows == 0) {
                return@withContext AppResult.Error(
                    IllegalStateException("Pending transaction $pendingId not in state $expectedCurrentStatus"),
                )
            }
            AppResult.Success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            AppResult.Error(t)
        }
    }

    override suspend fun deletePendingTransaction(pendingId: String): AppResult<Unit> =
        withContext(dispatchers.io) {
            try {
                val rows = pendingTransactionDao.deleteById(pendingId)
                if (rows == 0) {
                    return@withContext AppResult.Error(NoSuchElementException("Pending transaction not found: $pendingId"))
                }
                AppResult.Success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                AppResult.Error(t)
            }
        }

    override suspend fun clearAllPending(): AppResult<Int> =
        withContext(dispatchers.io) {
            try {
                AppResult.Success(pendingTransactionDao.deleteAllByStatus(PendingTransactionStatus.PENDING))
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                AppResult.Error(t)
            }
        }

    override suspend fun deleteExpired(): AppResult<Int> =
        withContext(dispatchers.io) {
            try {
                AppResult.Success(pendingTransactionDao.deleteExpired(clock.nowEpochMillis()))
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                AppResult.Error(t)
            }
        }
}
