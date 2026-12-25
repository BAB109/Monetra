package com.expenseflow.feature.expenses

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.expenseflow.core.common.AppResult
import com.expenseflow.core.common.Clock
import com.expenseflow.core.common.DateUtils
import com.expenseflow.core.common.MoneyUtils
import com.expenseflow.domain.model.Category
import com.expenseflow.domain.model.Expense
import com.expenseflow.domain.repository.CategoryRepository
import com.expenseflow.domain.repository.ExpenseRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AddEditExpenseUiState(
    val isEditMode: Boolean = false,
    val isLoading: Boolean = false,
    val isSaving: Boolean = false,
    val loadError: String? = null,
    val formError: String? = null,
    val title: String = "",
    val titleError: String? = null,
    val amountText: String = "",
    val amountError: String? = null,
    val selectedCategoryId: String = "",
    val categoryError: String? = null,
    val dateText: String = "",
    val dateError: String? = null,
    val merchant: String = "",
    val notes: String = "",
    val notesError: String? = null,
    val categories: List<Category> = emptyList(),
    val showDeleteConfirmation: Boolean = false,
)

sealed interface AddEditExpenseEvent {
    data object Saved : AddEditExpenseEvent
    data object Deleted : AddEditExpenseEvent
}

@HiltViewModel
class AddEditExpenseViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val expenseRepository: ExpenseRepository,
    private val categoryRepository: CategoryRepository,
    private val clock: Clock,
) : ViewModel() {

    private val expenseId: String? = savedStateHandle.get<String>("expenseId")?.takeIf { it.isNotBlank() }
    private var loadedExpense: Expense? = null

    private val _uiState = MutableStateFlow(
        AddEditExpenseUiState(
            isEditMode = expenseId != null,
            isLoading = expenseId != null,
            dateText = DateUtils.todayIsoDate(clock),
        ),
    )
    val uiState: StateFlow<AddEditExpenseUiState> = _uiState.asStateFlow()

    private val _events = Channel<AddEditExpenseEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    init {
        viewModelScope.launch {
            categoryRepository.ensureDefaultCategoriesSeeded()
            categoryRepository.observeCategories().collect { cats ->
                _uiState.update { state ->
                    val defaultCatId = if (state.selectedCategoryId.isBlank() && cats.isNotEmpty()) {
                        cats.first().id
                    } else {
                        state.selectedCategoryId
                    }
                    state.copy(categories = cats, selectedCategoryId = defaultCatId)
                }
            }
        }

        if (expenseId != null) {
            loadExistingExpense(expenseId)
        }
    }

    private fun loadExistingExpense(id: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, loadError = null) }
            when (val res = expenseRepository.getExpenseById(id)) {
                is AppResult.Success -> {
                    val expense = res.data
                    if (expense == null || expense.deletedAt != null) {
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                loadError = "This expense was deleted or could not be found.",
                            )
                        }
                    } else {
                        loadedExpense = expense
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                title = expense.title,
                                amountText = MoneyUtils.formatCentsForInput(expense.amountCents),
                                selectedCategoryId = expense.categoryId,
                                dateText = expense.expenseDate,
                                merchant = expense.merchant.orEmpty(),
                                notes = expense.notes.orEmpty(),
                            )
                        }
                    }
                }
                is AppResult.Error -> {
                    _uiState.update {
                        it.copy(isLoading = false, loadError = res.message)
                    }
                }
            }
        }
    }

    fun onTitleChange(value: String) {
        _uiState.update { it.copy(title = value, titleError = null, formError = null) }
    }

    fun onAmountChange(value: String) {
        _uiState.update { it.copy(amountText = value, amountError = null, formError = null) }
    }

    fun onCategorySelected(categoryId: String) {
        _uiState.update { it.copy(selectedCategoryId = categoryId, categoryError = null, formError = null) }
    }

    fun onDateChange(value: String) {
        _uiState.update { it.copy(dateText = value, dateError = null, formError = null) }
    }

    fun onMerchantChange(value: String) {
        _uiState.update { it.copy(merchant = value, formError = null) }
    }

    fun onNotesChange(value: String) {
        _uiState.update { it.copy(notes = value, notesError = null, formError = null) }
    }

    fun requestDeleteConfirmation() {
        _uiState.update { it.copy(showDeleteConfirmation = true) }
    }

    fun dismissDeleteConfirmation() {
        _uiState.update { it.copy(showDeleteConfirmation = false) }
    }

    fun saveExpense() {
        val current = _uiState.value
        if (current.isSaving || current.isLoading || current.loadError != null) return

        val trimmedTitle = current.title.trim()
        val parsedCents = MoneyUtils.parseAmountToCents(current.amountText)
        val validCategory = current.categories.any { it.id == current.selectedCategoryId }
        val validDate = DateUtils.isValidIsoDate(current.dateText)
        val trimmedNotes = current.notes.trim()

        val titleError = when {
            trimmedTitle.isEmpty() -> "Title is required."
            trimmedTitle.length > 120 -> "Title must be 120 characters or less."
            else -> null
        }
        val amountError = if (parsedCents == null) {
            "Enter a valid amount between ₹0.01 and ₹1,00,00,000.00."
        } else {
            null
        }
        val categoryError = if (!validCategory) "Please select a valid category." else null
        val dateError = if (!validDate) "Enter a valid date (YYYY-MM-DD)." else null
        val notesError = if (trimmedNotes.length > 500) "Notes must be 500 characters or less." else null

        if (titleError != null || amountError != null || categoryError != null || dateError != null || notesError != null) {
            _uiState.update {
                it.copy(
                    titleError = titleError,
                    amountError = amountError,
                    categoryError = categoryError,
                    dateError = dateError,
                    notesError = notesError,
                )
            }
            return
        }

        _uiState.update { it.copy(isSaving = true, formError = null) }

        viewModelScope.launch {
            val result = if (current.isEditMode) {
                val existing = loadedExpense
                if (existing == null) {
                    AppResult.Error(IllegalStateException("Expense not loaded."))
                } else {
                    expenseRepository.updateExpense(
                        existing.copy(
                            title = trimmedTitle,
                            amountCents = parsedCents!!,
                            categoryId = current.selectedCategoryId,
                            merchant = current.merchant.trim().takeIf { it.isNotEmpty() },
                            expenseDate = current.dateText.trim(),
                            notes = trimmedNotes.takeIf { it.isNotEmpty() },
                        ),
                    )
                }
            } else {
                expenseRepository.createExpense(
                    title = trimmedTitle,
                    amountCents = parsedCents!!,
                    categoryId = current.selectedCategoryId,
                    merchant = current.merchant.trim().takeIf { it.isNotEmpty() },
                    expenseDate = current.dateText.trim(),
                    notes = trimmedNotes.takeIf { it.isNotEmpty() },
                )
            }

            when (result) {
                is AppResult.Success -> {
                    _uiState.update { it.copy(isSaving = false) }
                    _events.send(AddEditExpenseEvent.Saved)
                }
                is AppResult.Error -> {
                    _uiState.update { it.copy(isSaving = false, formError = result.message) }
                }
            }
        }
    }

    fun confirmDeleteExpense() {
        val id = expenseId ?: return
        val current = _uiState.value
        if (current.isSaving) return

        _uiState.update { it.copy(isSaving = true, showDeleteConfirmation = false, formError = null) }
        viewModelScope.launch {
            when (val res = expenseRepository.softDeleteExpense(id)) {
                is AppResult.Success -> {
                    _uiState.update { it.copy(isSaving = false) }
                    _events.send(AddEditExpenseEvent.Deleted)
                }
                is AppResult.Error -> {
                    _uiState.update { it.copy(isSaving = false, formError = res.message) }
                }
            }
        }
    }
}
