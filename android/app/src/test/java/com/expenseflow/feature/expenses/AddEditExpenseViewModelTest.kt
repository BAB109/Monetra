package com.expenseflow.feature.expenses

import androidx.lifecycle.SavedStateHandle
import com.expenseflow.core.common.AppResult
import com.expenseflow.core.common.Clock
import com.expenseflow.core.database.converter.ExpenseSource
import com.expenseflow.domain.model.Category
import com.expenseflow.domain.model.Expense
import com.expenseflow.domain.repository.CategoryRepository
import com.expenseflow.domain.repository.ExpenseRepository
import com.expenseflow.domain.repository.ExpenseSortOrder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AddEditExpenseViewModelTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private val categories = listOf(
        Category("cat-food", "Food & Dining", "restaurant", 1L, 100L, 100L),
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeExpenseRepository : ExpenseRepository {
        val stored = linkedMapOf<String, Expense>()
        var createCalls = 0
        var createGate: CompletableDeferred<Unit>? = null

        override fun observeActiveExpenses(): Flow<List<Expense>> = MutableStateFlow(stored.values.toList())
        override fun observeFilteredExpenses(
            categoryId: String?,
            monthPrefix: String?,
            searchQuery: String?,
            sortOrder: ExpenseSortOrder,
        ): Flow<List<Expense>> = observeActiveExpenses()

        override fun observeActiveExpensesForMonth(monthPrefix: String): Flow<List<Expense>> = observeActiveExpenses()

        override suspend fun getExpenseById(id: String): AppResult<Expense?> = AppResult.Success(stored[id])

        override suspend fun createExpense(
            title: String,
            amountCents: Long,
            categoryId: String,
            merchant: String?,
            expenseDate: String,
            notes: String?,
            source: ExpenseSource,
            transactionFingerprint: String?,
        ): AppResult<Expense> {
            createCalls++
            createGate?.await()
            val exp = Expense("exp-$createCalls", "exp-$createCalls", title, amountCents, categoryId, merchant, expenseDate, notes, source, transactionFingerprint, 100L, 100L, null, null)
            stored[exp.id] = exp
            return AppResult.Success(exp)
        }

        override suspend fun updateExpense(expense: Expense): AppResult<Expense> {
            stored[expense.id] = expense.copy(updatedAt = 200L)
            return AppResult.Success(stored[expense.id]!!)
        }

        override suspend fun softDeleteExpense(id: String): AppResult<Unit> {
            val existing = stored[id] ?: return AppResult.Error(NoSuchElementException())
            stored[id] = existing.copy(deletedAt = 300L)
            return AppResult.Success(Unit)
        }
    }

    private val fakeCategoryRepo = object : CategoryRepository {
        override fun observeCategories(): Flow<List<Category>> = MutableStateFlow(categories)
        override suspend fun ensureDefaultCategoriesSeeded(): AppResult<Unit> = AppResult.Success(Unit)
        override suspend fun getCategoryById(id: String): AppResult<Category?> = AppResult.Success(categories.first())
        override suspend fun createCategory(name: String, icon: String, color: Long) = error("unused")
        override suspend fun updateCategory(category: Category) = error("unused")
        override suspend fun deleteCategory(id: String) = error("unused")
    }

    private val clock = object : Clock {
        override fun nowEpochMillis(): Long = 1_766_560_000_000L
    }

    @Test
    fun `invalid amount and missing title produce validation errors without saving`() = runTest {
        val repo = FakeExpenseRepository()
        val vm = AddEditExpenseViewModel(SavedStateHandle(), repo, fakeCategoryRepo, clock)

        vm.onTitleChange("")
        vm.onAmountChange("0.00")
        vm.saveExpense()

        assertNotNull(vm.uiState.value.titleError)
        assertNotNull(vm.uiState.value.amountError)
        assertEquals(0, repo.createCalls)
    }

    @Test
    fun `duplicate form submission is prevented while save is in flight`() = runTest {
        val repo = FakeExpenseRepository().apply { createGate = CompletableDeferred() }
        val vm = AddEditExpenseViewModel(SavedStateHandle(), repo, fakeCategoryRepo, clock)

        vm.onTitleChange("Coffee")
        vm.onAmountChange("4.50")
        vm.onDateChange("2026-12-24")

        vm.saveExpense()
        assertTrue(vm.uiState.value.isSaving)
        vm.saveExpense() // second rapid tap must be ignored

        repo.createGate?.complete(Unit)
        assertEquals(1, repo.createCalls)
        assertNull(vm.uiState.value.formError)
    }

    @Test
    fun `edit mode prepopulates fields and rejects already soft-deleted expense`() = runTest {
        val repo = FakeExpenseRepository()
        repo.stored["exp-1"] = Expense(
            id = "exp-1",
            clientUuid = "client-1",
            title = "Groceries",
            amountCents = 4250L,
            categoryId = "cat-food",
            merchant = "Market",
            expenseDate = "2026-12-20",
            notes = "Weekly",
            source = ExpenseSource.MANUAL,
            transactionFingerprint = null,
            createdAt = 100L,
            updatedAt = 100L,
            serverVersion = null,
            deletedAt = null,
        )

        val vm = AddEditExpenseViewModel(SavedStateHandle(mapOf("expenseId" to "exp-1")), repo, fakeCategoryRepo, clock)
        assertEquals("Groceries", vm.uiState.value.title)
        assertEquals("42.50", vm.uiState.value.amountText)
        assertEquals("Market", vm.uiState.value.merchant)

        vm.onTitleChange("Groceries Updated")
        vm.saveExpense()
        assertEquals("Groceries Updated", repo.stored["exp-1"]?.title)
        assertEquals("client-1", repo.stored["exp-1"]?.clientUuid)
        assertEquals(100L, repo.stored["exp-1"]?.createdAt)

        // Deleted expense cannot be loaded for editing
        repo.stored["exp-del"] = repo.stored["exp-1"]!!.copy(id = "exp-del", deletedAt = 999L)
        val deletedVm = AddEditExpenseViewModel(SavedStateHandle(mapOf("expenseId" to "exp-del")), repo, fakeCategoryRepo, clock)
        assertNotNull(deletedVm.uiState.value.loadError)
    }
}
