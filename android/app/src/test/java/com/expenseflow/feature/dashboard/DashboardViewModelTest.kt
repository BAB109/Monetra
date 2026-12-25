package com.expenseflow.feature.dashboard

import com.expenseflow.core.common.AppResult
import com.expenseflow.core.common.Clock
import com.expenseflow.core.database.converter.ExpenseSource
import com.expenseflow.domain.model.Category
import com.expenseflow.domain.model.Expense
import com.expenseflow.domain.repository.CategoryRepository
import com.expenseflow.domain.repository.ExpenseRepository
import com.expenseflow.domain.repository.ExpenseSortOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DashboardViewModelTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `dashboard computes monthly totals, category breakdown, and updates reactively`() = runTest {
        val expensesFlow = MutableStateFlow<List<Expense>>(emptyList())
        val categoriesFlow = MutableStateFlow(
            listOf(
                Category("cat-food", "Food & Dining", "restaurant", 1L, 1000L, 1000L),
                Category("cat-trans", "Transport", "directions_car", 2L, 1000L, 1000L),
            ),
        )

        val fakeExpenseRepo = object : ExpenseRepository {
            override fun observeActiveExpenses(): Flow<List<Expense>> =
                expensesFlow.map { list -> list.filter { it.deletedAt == null } }

            override fun observeFilteredExpenses(
                categoryId: String?,
                monthPrefix: String?,
                searchQuery: String?,
                sortOrder: ExpenseSortOrder,
            ): Flow<List<Expense>> = observeActiveExpenses()

            override fun observeActiveExpensesForMonth(monthPrefix: String): Flow<List<Expense>> =
                expensesFlow.map { list ->
                    list.filter { it.deletedAt == null && it.expenseDate.startsWith(monthPrefix) }
                }

            override suspend fun getExpenseById(id: String): AppResult<Expense?> = AppResult.Success(null)
            override suspend fun createExpense(
                title: String,
                amountCents: Long,
                categoryId: String,
                merchant: String?,
                expenseDate: String,
                notes: String?,
                source: ExpenseSource,
                transactionFingerprint: String?,
            ): AppResult<Expense> = error("unused")

            override suspend fun updateExpense(expense: Expense): AppResult<Expense> = error("unused")
            override suspend fun softDeleteExpense(id: String): AppResult<Unit> = error("unused")
        }

        val fakeCategoryRepo = object : CategoryRepository {
            override fun observeCategories(): Flow<List<Category>> = categoriesFlow
            override suspend fun ensureDefaultCategoriesSeeded(): AppResult<Unit> = AppResult.Success(Unit)
            override suspend fun getCategoryById(id: String): AppResult<Category?> = AppResult.Success(null)
            override suspend fun createCategory(name: String, icon: String, color: Long): AppResult<Category> =
                error("unused")
            override suspend fun updateCategory(category: Category): AppResult<Category> = error("unused")
            override suspend fun deleteCategory(id: String): AppResult<Unit> = error("unused")
        }

        val clock = object : Clock {
            override fun nowEpochMillis(): Long = 1_766_560_000_000L // 2025-12-24 UTC
        }

        val viewModel = DashboardViewModel(fakeExpenseRepo, fakeCategoryRepo, clock)
        val collector = backgroundScope.launch(testDispatcher) { viewModel.uiState.collect() }

        assertFalse(viewModel.uiState.value.isLoading)
        assertEquals(0L, viewModel.uiState.value.monthlyTotalCents)

        val currentMonth = viewModel.uiState.value.currentMonth
        expensesFlow.value = listOf(
            Expense("e1", "e1", "Lunch", 1500L, "cat-food", "Cafe", "$currentMonth-10", null, ExpenseSource.MANUAL, null, 1L, 1L, null, null),
            Expense("e2", "e2", "Train", 500L, "cat-trans", null, "$currentMonth-11", null, ExpenseSource.MANUAL, null, 2L, 2L, null, null),
            Expense("e3", "e3", "Old Month", 9000L, "cat-food", null, "2020-01-01", null, ExpenseSource.MANUAL, null, 3L, 3L, null, null),
        )

        val state = viewModel.uiState.value
        assertEquals(2000L, state.monthlyTotalCents)
        assertEquals(2, state.monthlyExpenseCount)
        assertEquals(2, state.categorySummaries.size)
        assertEquals("Food & Dining", state.categorySummaries.first().categoryName)
        assertEquals(1500L, state.categorySummaries.first().totalCents)
        assertEquals(3, state.recentExpenses.size)

        // Soft-delete e1
        expensesFlow.value = expensesFlow.value.map {
            if (it.id == "e1") it.copy(deletedAt = 999L) else it
        }
        assertEquals(500L, viewModel.uiState.value.monthlyTotalCents)
        assertEquals(1, viewModel.uiState.value.monthlyExpenseCount)
        collector.cancel()
    }
}
