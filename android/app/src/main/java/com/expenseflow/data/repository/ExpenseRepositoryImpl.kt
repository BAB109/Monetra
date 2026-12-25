package com.expenseflow.data.repository

import androidx.room.withTransaction
import com.expenseflow.core.common.AppResult
import com.expenseflow.core.common.Clock
import com.expenseflow.core.common.DateUtils
import com.expenseflow.core.common.DispatcherProvider
import com.expenseflow.core.common.MoneyUtils
import com.expenseflow.core.common.UuidProvider
import com.expenseflow.core.database.ExpenseFlowDatabase
import com.expenseflow.core.database.converter.ExpenseSource
import com.expenseflow.core.database.converter.SyncState
import com.expenseflow.core.database.dao.ExpenseDao
import com.expenseflow.core.database.dao.SyncMetadataDao
import com.expenseflow.core.database.entity.ExpenseEntity
import com.expenseflow.core.database.entity.SyncMetadataEntity
import com.expenseflow.data.local.toDomain
import com.expenseflow.data.local.toEntity
import com.expenseflow.domain.model.Expense
import com.expenseflow.domain.repository.ExpenseRepository
import com.expenseflow.domain.repository.ExpenseSortOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import javax.inject.Inject

class ExpenseRepositoryImpl @Inject constructor(
    private val database: ExpenseFlowDatabase,
    private val expenseDao: ExpenseDao,
    private val syncMetadataDao: SyncMetadataDao,
    private val uuidProvider: UuidProvider,
    private val clock: Clock,
    private val dispatchers: DispatcherProvider,
) : ExpenseRepository {

    override fun observeActiveExpenses(): Flow<List<Expense>> =
        expenseDao.observeActiveExpenses().map { entities -> entities.map { it.toDomain() } }

    override fun observeFilteredExpenses(
        categoryId: String?,
        monthPrefix: String?,
        searchQuery: String?,
        sortOrder: ExpenseSortOrder,
    ): Flow<List<Expense>> = expenseDao.observeFilteredExpenses(
        categoryId = categoryId?.trim()?.takeIf { it.isNotEmpty() },
        monthPrefix = monthPrefix?.trim()?.takeIf { it.isNotEmpty() },
        searchQuery = searchQuery?.trim()?.takeIf { it.isNotEmpty() },
        sortOrder = sortOrder.name,
    ).map { entities -> entities.map { it.toDomain() } }

    override fun observeActiveExpensesForMonth(monthPrefix: String): Flow<List<Expense>> =
        expenseDao.observeActiveByMonth(monthPrefix.trim()).map { entities ->
            entities.map { it.toDomain() }
        }

    override suspend fun getExpenseById(id: String): AppResult<Expense?> =
        withContext(dispatchers.io) {
            try {
                AppResult.Success(expenseDao.getById(id)?.toDomain())
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                AppResult.Error(t)
            }
        }

    override suspend fun createExpense(
        title: String,
        amountCents: Long,
        categoryId: String,
        merchant: String?,
        expenseDate: String,
        notes: String?,
        source: ExpenseSource,
        transactionFingerprint: String?,
    ): AppResult<Expense> = withContext(dispatchers.io) {
        try {
            validateExpenseFields(title, amountCents, expenseDate, notes)
            val id = uuidProvider.randomUuid()
            val now = clock.nowEpochMillis()
            val entity = ExpenseEntity(
                id = id,
                clientUuid = id,
                title = title.trim(),
                amountCents = amountCents,
                categoryId = categoryId,
                merchant = merchant?.trim()?.takeIf { it.isNotEmpty() },
                expenseDate = expenseDate.trim(),
                notes = notes?.trim()?.takeIf { it.isNotEmpty() },
                source = source,
                transactionFingerprint = transactionFingerprint,
                createdAt = now,
                updatedAt = now,
                serverVersion = null,
                deletedAt = null,
            )

            database.withTransaction {
                expenseDao.insert(entity)
                syncMetadataDao.upsert(
                    SyncMetadataEntity(
                        localExpenseId = id,
                        remoteExpenseId = null,
                        syncState = SyncState.PENDING_CREATE,
                        lastSyncedServerVersion = null,
                        deletedAt = null,
                        pendingIdempotencyKey = uuidProvider.randomUuid(),
                        retryCount = 0,
                        conflictServerPayload = null,
                    ),
                )
            }
            AppResult.Success(entity.toDomain())
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            AppResult.Error(t)
        }
    }

    override suspend fun updateExpense(expense: Expense): AppResult<Expense> =
        withContext(dispatchers.io) {
            try {
                validateExpenseFields(expense.title, expense.amountCents, expense.expenseDate, expense.notes)
                val now = clock.nowEpochMillis()
                var persisted: ExpenseEntity? = null

                database.withTransaction {
                    val existing = expenseDao.getById(expense.id)
                        ?: throw NoSuchElementException("Expense not found: ${expense.id}")
                    if (existing.deletedAt != null) {
                        throw IllegalStateException("Deleted expenses cannot be edited.")
                    }

                    val updatedEntity = existing.copy(
                        title = expense.title.trim(),
                        amountCents = expense.amountCents,
                        categoryId = expense.categoryId,
                        merchant = expense.merchant?.trim()?.takeIf { it.isNotEmpty() },
                        expenseDate = expense.expenseDate.trim(),
                        notes = expense.notes?.trim()?.takeIf { it.isNotEmpty() },
                        updatedAt = now,
                    )
                    val rows = expenseDao.update(updatedEntity)
                    if (rows == 0) {
                        throw NoSuchElementException("Expense not found: ${expense.id}")
                    }
                    persisted = updatedEntity
                    val existingSync = syncMetadataDao.getByLocalExpenseId(expense.id)
                    val nextState = when (existingSync?.syncState) {
                        SyncState.PENDING_CREATE, null -> SyncState.PENDING_CREATE
                        else -> SyncState.PENDING_UPDATE
                    }
                    syncMetadataDao.upsert(
                        SyncMetadataEntity(
                            localExpenseId = expense.id,
                            remoteExpenseId = existingSync?.remoteExpenseId,
                            syncState = nextState,
                            lastSyncedServerVersion = existingSync?.lastSyncedServerVersion,
                            deletedAt = null,
                            pendingIdempotencyKey = existingSync?.pendingIdempotencyKey
                                ?: uuidProvider.randomUuid(),
                            retryCount = existingSync?.retryCount ?: 0,
                            conflictServerPayload = existingSync?.conflictServerPayload,
                        ),
                    )
                }
                AppResult.Success(persisted!!.toDomain())
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                AppResult.Error(t)
            }
        }

    override suspend fun softDeleteExpense(id: String): AppResult<Unit> =
        withContext(dispatchers.io) {
            try {
                val now = clock.nowEpochMillis()
                database.withTransaction {
                    val rows = expenseDao.softDelete(id = id, deletedAt = now, updatedAt = now)
                    if (rows == 0) {
                        throw NoSuchElementException("Active expense not found: $id")
                    }
                    val existingSync = syncMetadataDao.getByLocalExpenseId(id)
                    if (existingSync == null || existingSync.remoteExpenseId == null) {
                        syncMetadataDao.deleteByLocalExpenseId(id)
                    } else {
                        syncMetadataDao.upsert(
                            existingSync.copy(
                                syncState = SyncState.PENDING_DELETE,
                                deletedAt = now,
                                pendingIdempotencyKey = uuidProvider.randomUuid(),
                                retryCount = 0,
                            ),
                        )
                    }
                }
                AppResult.Success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                AppResult.Error(t)
            }
        }

    private fun validateExpenseFields(
        title: String,
        amountCents: Long,
        expenseDate: String,
        notes: String?,
    ) {
        val trimmedTitle = title.trim()
        require(trimmedTitle.isNotEmpty() && trimmedTitle.length <= 120) {
            "Expense title must be between 1 and 120 characters."
        }
        require(amountCents in 1L..MoneyUtils.MAX_AMOUNT_CENTS) {
            "Expense amount must be between ₹0.01 and ₹1,00,00,000.00."
        }
        require(DateUtils.isValidIsoDate(expenseDate)) {
            "Expense date must be a valid YYYY-MM-DD date."
        }
        if (notes != null) {
            require(notes.trim().length <= 500) {
                "Notes must be 500 characters or less."
            }
        }
    }
}
