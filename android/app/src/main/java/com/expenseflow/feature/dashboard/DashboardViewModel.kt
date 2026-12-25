package com.expenseflow.feature.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.expenseflow.core.common.Clock
import com.expenseflow.core.common.DateUtils
import com.expenseflow.domain.model.Expense
import com.expenseflow.domain.repository.CategoryRepository
import com.expenseflow.domain.repository.ExpenseRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class CategorySpendingSummary(
    val categoryId: String,
    val categoryName: String,
    val totalCents: Long,
    val count: Int,
)

data class RecentExpenseItem(
    val expense: Expense,
    val categoryName: String,
)

data class DashboardUiState(
    val isLoading: Boolean = true,
    val currentMonth: String = "",
    val monthlyTotalCents: Long = 0L,
    val monthlyExpenseCount: Int = 0,
    val categorySummaries: List<CategorySpendingSummary> = emptyList(),
    val recentExpenses: List<RecentExpenseItem> = emptyList(),
    val errorMessage: String? = null,
)

@HiltViewModel
class DashboardViewModel @Inject constructor(
    expenseRepository: ExpenseRepository,
    private val categoryRepository: CategoryRepository,
    clock: Clock,
) : ViewModel() {

    private val currentMonth = DateUtils.currentYearMonth(clock)

    init {
        viewModelScope.launch {
            categoryRepository.ensureDefaultCategoriesSeeded()
        }
    }

    val uiState: StateFlow<DashboardUiState> = combine(
        expenseRepository.observeActiveExpensesForMonth(currentMonth),
        expenseRepository.observeActiveExpenses(),
        categoryRepository.observeCategories(),
    ) { monthExpenses, allActiveExpenses, categories ->
        val categoryMap = categories.associateBy { it.id }

        val monthlyTotal = monthExpenses.sumOf { it.amountCents }
        val categorySummaries = monthExpenses
            .groupBy { it.categoryId }
            .map { (catId, list) ->
                CategorySpendingSummary(
                    categoryId = catId,
                    categoryName = categoryMap[catId]?.name ?: "Uncategorized",
                    totalCents = list.sumOf { it.amountCents },
                    count = list.size,
                )
            }
            .sortedByDescending { it.totalCents }

        val recent = allActiveExpenses.take(5).map { exp ->
            RecentExpenseItem(
                expense = exp,
                categoryName = categoryMap[exp.categoryId]?.name ?: "Uncategorized",
            )
        }

        DashboardUiState(
            isLoading = false,
            currentMonth = currentMonth,
            monthlyTotalCents = monthlyTotal,
            monthlyExpenseCount = monthExpenses.size,
            categorySummaries = categorySummaries,
            recentExpenses = recent,
        )
    }
        .catch { t ->
            emit(
                DashboardUiState(
                    isLoading = false,
                    currentMonth = currentMonth,
                    errorMessage = t.message ?: "Unable to load dashboard data.",
                ),
            )
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = DashboardUiState(isLoading = true, currentMonth = currentMonth),
        )
}
