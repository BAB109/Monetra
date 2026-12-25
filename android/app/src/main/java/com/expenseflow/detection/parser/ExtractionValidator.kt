package com.expenseflow.detection.parser

import com.expenseflow.detection.model.ExtractedTransaction
import com.expenseflow.detection.model.ExtractionOutcome
import com.expenseflow.detection.model.TransactionClassification
import javax.inject.Inject

/**
 * Validates extracted transaction fields and ensures no sensitive account/card numbers leak into fields.
 */
class ExtractionValidator @Inject constructor() {

    fun validate(transaction: ExtractedTransaction): ExtractionOutcome {
        if (transaction.amountPaise !in 1L..AmountExtractor.MAX_PAISE) {
            return ExtractionOutcome.Rejected(TransactionClassification.UNKNOWN, "Amount out of valid bounds")
        }
        if (transaction.sourceApplication.isBlank()) {
            return ExtractionOutcome.Rejected(TransactionClassification.UNKNOWN, "Missing source application")
        }
        if (transaction.detectedAtMillis <= 0L) {
            return ExtractionOutcome.Rejected(TransactionClassification.UNKNOWN, "Invalid detection timestamp")
        }

        val safeMerchant = transaction.merchant?.trim()?.takeIf {
            it.length in 2..80 && !CARD_OR_ACCOUNT_REGEX.containsMatchIn(it)
        }
        val safeRef = transaction.transactionReference?.trim()?.takeIf {
            it.length in 6..36 && !CARD_OR_ACCOUNT_REGEX.containsMatchIn(it)
        }

        return ExtractionOutcome.Accepted(
            transaction.copy(
                merchant = safeMerchant,
                transactionReference = safeRef,
            ),
        )
    }

    companion object {
        private val CARD_OR_ACCOUNT_REGEX = Regex("\\b(?:a/c|acct|card|xx\\d{4}|\\d{12,19})\\b", RegexOption.IGNORE_CASE)
    }
}
