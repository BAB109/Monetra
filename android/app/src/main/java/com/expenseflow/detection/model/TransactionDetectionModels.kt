package com.expenseflow.detection.model

enum class TransactionClassification {
    OUTGOING_SUCCESS,
    INCOMING,
    FAILED,
    PENDING,
    CANCELLED,
    OTP,
    BALANCE_UPDATE,
    PROMOTIONAL,
    UNKNOWN,
}

data class RawNotificationInput(
    val packageName: String,
    val title: String?,
    val text: String?,
    val bigText: String?,
    val postedAtMillis: Long,
)

data class ExtractedTransaction(
    val amountPaise: Long,
    val merchant: String?,
    val transactionDateMillis: Long?,
    val sourceApplication: String,
    val transactionReference: String?,
    val detectedAtMillis: Long,
)

sealed interface ExtractionOutcome {
    data class Accepted(val transaction: ExtractedTransaction) : ExtractionOutcome
    data class Rejected(
        val classification: TransactionClassification,
        val reason: String,
    ) : ExtractionOutcome
}
