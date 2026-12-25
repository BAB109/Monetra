package com.expenseflow.data.repository

import androidx.room.withTransaction
import com.expenseflow.core.common.AppResult
import com.expenseflow.core.common.Clock
import com.expenseflow.core.common.DispatcherProvider
import com.expenseflow.core.common.UuidProvider
import com.expenseflow.core.database.ExpenseFlowDatabase
import com.expenseflow.core.database.dao.BudgetDao
import com.expenseflow.core.database.entity.BudgetEntity
import com.expenseflow.data.local.toDomain
import com.expenseflow.domain.model.Budget
import com.expenseflow.domain.repository.BudgetRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import javax.inject.Inject

class BudgetRepositoryImpl @Inject constructor(
    private val database: ExpenseFlowDatabase,
    private val budgetDao: BudgetDao,
    private val uuidProvider: UuidProvider,
    private val clock: Clock,
    private val dispatchers: DispatcherProvider,
) : BudgetRepository {

    override fun observeBudgets(): Flow<List<Budget>> =
        budgetDao.observeAll().map { entities -> entities.map { it.toDomain() } }

    override fun observeBudgetForMonth(month: String): Flow<Budget?> =
        budgetDao.observeByMonth(month).map { it?.toDomain() }

    override suspend fun upsertBudget(month: String, amountCents: Long): AppResult<Budget> =
        withContext(dispatchers.io) {
            try {
                val trimmedMonth = month.trim()
                require(MONTH_REGEX.matches(trimmedMonth)) {
                    "Budget month must follow YYYY-MM format."
                }
                require(amountCents > 0L) {
                    "Budget amount must be greater than zero cents."
                }
                val now = clock.nowEpochMillis()
                val result = database.withTransaction {
                    val existing = budgetDao.getByMonth(trimmedMonth)
                    if (existing == null) {
                        val created = BudgetEntity(
                            id = uuidProvider.randomUuid(),
                            amountCents = amountCents,
                            month = trimmedMonth,
                            createdAt = now,
                            updatedAt = now,
                        )
                        budgetDao.insert(created)
                        created
                    } else {
                        val updated = existing.copy(
                            amountCents = amountCents,
                            updatedAt = now,
                        )
                        budgetDao.update(updated)
                        updated
                    }
                }
                AppResult.Success(result.toDomain())
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                AppResult.Error(t)
            }
        }

    override suspend fun deleteBudget(id: String): AppResult<Unit> =
        withContext(dispatchers.io) {
            try {
                val rows = budgetDao.deleteById(id)
                if (rows == 0) {
                    return@withContext AppResult.Error(NoSuchElementException("Budget not found: $id"))
                }
                AppResult.Success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                AppResult.Error(t)
            }
        }

    companion object {
        private val MONTH_REGEX = Regex("^\\d{4}-\\d{2}$")
    }
}
