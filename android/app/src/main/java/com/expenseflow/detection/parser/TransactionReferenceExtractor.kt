package com.expenseflow.detection.parser

import javax.inject.Inject

/**
 * Extracts explicit UPI/payment transaction reference IDs (UTR / Ref / Txn ID).
 * Explicitly avoids capturing account numbers or card numbers.
 */
class TransactionReferenceExtractor @Inject constructor() {

    fun extract(normalizedText: String): String? {
        if (normalizedText.isBlank()) return null

        for (pattern in REF_PATTERNS) {
            val match = pattern.find(normalizedText) ?: continue
            val candidate = match.groupValues[1].trim()
            if (candidate.length in 6..36 && !MASKED_ACCOUNT_OR_CARD_REGEX.matches(candidate)) {
                return candidate
            }
        }
        return null
    }

    companion object {
        private val REF_PATTERNS = listOf(
            Regex("\\b(?:utr|upi\\s*ref(?:erence)?(?:\\s*no\\.?)?|ref(?:erence)?(?:\\s*no\\.?)?|txn\\s*id)\\s*[:#\\-]?\\s*([A-Za-z0-9]{6,36})\\b", RegexOption.IGNORE_CASE),
        )
        private val MASKED_ACCOUNT_OR_CARD_REGEX = Regex("^(?:[xX*]+\\d+|\\d{4})$")
    }
}
