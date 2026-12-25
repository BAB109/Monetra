package com.expenseflow.domain.repository

import com.expenseflow.core.common.AppResult
import com.expenseflow.core.database.converter.ExpenseSource
import com.expenseflow.domain.model.Expense
import kotlinx.coroutines.flow.Flow

enum class ExpenseSortOrder {
    NEWEST,
    OLDEST,
    AMOUNT_DESC,
    AMOUNT_ASC,
}

interface ExpenseRepository {
    fun observeActiveExpenses(): Flow<List<Expense>>
    fun observeFilteredExpenses(
        categoryId: String? = null,
        monthPrefix: String? = null,
        searchQuery: String? = null,
        sortOrder: ExpenseSortOrder = ExpenseSortOrder.NEWEST,
    ): Flow<List<Expense>>

    fun observeActiveExpensesForMonth(monthPrefix: String): Flow<List<Expense>>
    suspend fun getExpenseById(id: String): AppResult<Expense?>
    suspend fun createExpense(
        title: String,
        amountCents: Long,
        categoryId: String,
        merchant: String?,
        expenseDate: String,
        notes: String?,
        source: ExpenseSource = ExpenseSource.MANUAL,
        transactionFingerprint: String? = null,
    ): AppResult<Expense>

    suspend fun updateExpense(expense: Expense): AppResult<Expense>
    suspend fun softDeleteExpense(id: String): AppResult<Unit>
}
