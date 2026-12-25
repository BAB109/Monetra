package com.expenseflow.feature.expenses

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.expenseflow.core.common.AppResult
import com.expenseflow.core.common.Clock
import com.expenseflow.core.common.DateUtils
import com.expenseflow.domain.model.Category
import com.expenseflow.domain.model.Expense
import com.expenseflow.domain.repository.CategoryRepository
import com.expenseflow.domain.repository.ExpenseRepository
import com.expenseflow.domain.repository.ExpenseSortOrder
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ExpenseFilterState(
    val searchQuery: String = "",
    val selectedCategoryId: String? = null,
    val selectedMonth: String? = null,
    val sortOrder: ExpenseSortOrder = ExpenseSortOrder.NEWEST,
)

data class ExpenseListItem(
    val expense: Expense,
    val categoryName: String,
)

data class ExpenseListUiState(
    val isLoading: Boolean = true,
    val items: List<ExpenseListItem> = emptyList(),
    val categories: List<Category> = emptyList(),
    val filter: ExpenseFilterState = ExpenseFilterState(),
    val currentMonth: String = "",
    val errorMessage: String? = null,
    val pendingDeleteExpenseId: String? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ExpenseListViewModel @Inject constructor(
    private val expenseRepository: ExpenseRepository,
    private val categoryRepository: CategoryRepository,
    clock: Clock,
) : ViewModel() {

    private val currentMonth = DateUtils.currentYearMonth(clock)
    private val filterState = MutableStateFlow(ExpenseFilterState())
    private val errorState = MutableStateFlow<String?>(null)
    private val pendingDeleteId = MutableStateFlow<String?>(null)

    init {
        viewModelScope.launch {
            categoryRepository.ensureDefaultCategoriesSeeded()
        }
    }

    private val expensesFlow = filterState.flatMapLatest { filter ->
        expenseRepository.observeFilteredExpenses(
            categoryId = filter.selectedCategoryId,
            monthPrefix = filter.selectedMonth,
            searchQuery = filter.searchQuery,
            sortOrder = filter.sortOrder,
        )
    }

    val uiState: StateFlow<ExpenseListUiState> = combine(
        expensesFlow,
        categoryRepository.observeCategories(),
        filterState,
        errorState,
        pendingDeleteId,
    ) { expenses, categories, filter, error, deleteId ->
        val categoryMap = categories.associateBy { it.id }
        ExpenseListUiState(
            isLoading = false,
            items = expenses.map { exp ->
                ExpenseListItem(
                    expense = exp,
                    categoryName = categoryMap[exp.categoryId]?.name ?: "Uncategorized",
                )
            },
            categories = categories,
            filter = filter,
            currentMonth = currentMonth,
            errorMessage = error,
            pendingDeleteExpenseId = deleteId,
        )
    }
        .catch { t ->
            emit(
                ExpenseListUiState(
                    isLoading = false,
                    currentMonth = currentMonth,
                    errorMessage = t.message ?: "Unable to load expenses.",
                ),
            )
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = ExpenseListUiState(isLoading = true, currentMonth = currentMonth),
        )

    fun onSearchQueryChange(query: String) {
        filterState.update { it.copy(searchQuery = query) }
    }

    fun onCategoryFilterSelected(categoryId: String?) {
        filterState.update { it.copy(selectedCategoryId = categoryId) }
    }

    fun onMonthFilterSelected(month: String?) {
        filterState.update { it.copy(selectedMonth = month) }
    }

    fun onSortOrderSelected(sortOrder: ExpenseSortOrder) {
        filterState.update { it.copy(sortOrder = sortOrder) }
    }

    fun requestDelete(expenseId: String) {
        pendingDeleteId.value = expenseId
    }

    fun dismissDelete() {
        pendingDeleteId.value = null
    }

    fun confirmDelete() {
        val targetId = pendingDeleteId.value ?: return
        pendingDeleteId.value = null
        viewModelScope.launch {
            when (val res = expenseRepository.softDeleteExpense(targetId)) {
                is AppResult.Success -> errorState.value = null
                is AppResult.Error -> errorState.value = res.message
            }
        }
    }
}
