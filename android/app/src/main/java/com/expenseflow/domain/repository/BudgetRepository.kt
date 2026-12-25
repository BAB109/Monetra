package com.expenseflow.domain.repository

import com.expenseflow.core.common.AppResult
import com.expenseflow.domain.model.Budget
import kotlinx.coroutines.flow.Flow

interface BudgetRepository {
    fun observeBudgets(): Flow<List<Budget>>
    fun observeBudgetForMonth(month: String): Flow<Budget?>
    suspend fun upsertBudget(month: String, amountCents: Long): AppResult<Budget>
    suspend fun deleteBudget(id: String): AppResult<Unit>
}
