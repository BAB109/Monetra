package com.expenseflow.feature.pending

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.expenseflow.core.common.AppResult
import com.expenseflow.core.common.MoneyUtils
import com.expenseflow.core.database.converter.PendingTransactionStatus
import com.expenseflow.domain.model.PendingTransaction
import com.expenseflow.domain.repository.PendingTransactionRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject

data class PendingTransactionCardModel(
    val id: String,
    val formattedAmount: String,
    val merchantLabel: String,
    val transactionDateLabel: String,
    val detectedAtLabel: String,
    val sourceApplication: String,
    val transactionReference: String?,
)

data class UntrackedTransactionsUiState(
    val isLoading: Boolean = true,
    val items: List<PendingTransactionCardModel> = emptyList(),
    val errorMessage: String? = null,
    val pendingDismissId: String? = null,
    val isDismissing: Boolean = false,
)

sealed interface UntrackedTransactionsEvent {
    data class Message(val text: String) : UntrackedTransactionsEvent
}

@HiltViewModel
class UntrackedTransactionsViewModel @Inject constructor(
    private val pendingTransactionRepository: PendingTransactionRepository,
) : ViewModel() {

    private val errorState = MutableStateFlow<String?>(null)
    private val pendingDismissIdState = MutableStateFlow<String?>(null)
    private val isDismissingState = MutableStateFlow(false)

    private val _events = Channel<UntrackedTransactionsEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    val uiState: StateFlow<UntrackedTransactionsUiState> = combine(
        pendingTransactionRepository.observePendingTransactions(),
        errorState,
        pendingDismissIdState,
        isDismissingState,
    ) { transactions, error, dismissId, isDismissing ->
        val sorted = transactions.sortedByDescending { it.detectedAt }
        UntrackedTransactionsUiState(
            isLoading = false,
            items = sorted.map { it.toCardModel() },
            errorMessage = error,
            pendingDismissId = dismissId,
            isDismissing = isDismissing,
        )
    }
        .catch { t ->
            emit(
                UntrackedTransactionsUiState(
                    isLoading = false,
                    errorMessage = t.message ?: "Unable to load untracked transactions.",
                ),
            )
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = UntrackedTransactionsUiState(isLoading = true),
        )

    fun requestDismiss(pendingId: String) {
        if (isDismissingState.value) return
        pendingDismissIdState.value = pendingId
    }

    fun cancelDismiss() {
        pendingDismissIdState.value = null
    }

    fun confirmDismiss() {
        val targetId = pendingDismissIdState.value ?: return
        if (isDismissingState.value) return

        pendingDismissIdState.value = null
        isDismissingState.value = true
        viewModelScope.launch {
            when (
                val res = pendingTransactionRepository.updateStatus(
                    pendingId = targetId,
                    expectedCurrentStatus = PendingTransactionStatus.PENDING,
                    newStatus = PendingTransactionStatus.DISMISSED,
                )
            ) {
                is AppResult.Success -> {
                    errorState.value = null
                    _events.send(UntrackedTransactionsEvent.Message("Transaction dismissed"))
                }
                is AppResult.Error -> {
                    errorState.value = res.message
                    _events.send(UntrackedTransactionsEvent.Message("Failed to dismiss transaction"))
                }
            }
            isDismissingState.value = false
        }
    }

    fun clearError() {
        errorState.value = null
    }

    companion object {
        internal fun PendingTransaction.toCardModel(): PendingTransactionCardModel {
            val merchantLabel = merchant?.trim()?.takeIf { it.isNotEmpty() } ?: "Unknown merchant"
            val txDateLabel = if (transactionDate > 0L) {
                DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                    .format(Date(transactionDate))
            } else {
                "Date unavailable"
            }
            val detectedLabel = if (detectedAt > 0L) {
                DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                    .format(Date(detectedAt))
            } else {
                "Detection time unavailable"
            }
            return PendingTransactionCardModel(
                id = id,
                formattedAmount = MoneyUtils.formatCents(amountCents),
                merchantLabel = merchantLabel,
                transactionDateLabel = txDateLabel,
                detectedAtLabel = detectedLabel,
                sourceApplication = sourceApplication,
                transactionReference = transactionReference,
            )
        }
    }
}
