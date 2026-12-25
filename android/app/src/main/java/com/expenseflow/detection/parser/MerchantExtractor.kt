package com.expenseflow.detection.parser

import javax.inject.Inject

/**
 * Extracts merchant or payee name only when explicit contextual markers exist.
 * Never invents a merchant name.
 */
class MerchantExtractor @Inject constructor() {

    fun extract(normalizedText: String): String? {
        if (normalizedText.isBlank()) return null

        for (pattern in MERCHANT_PATTERNS) {
            val match = pattern.find(normalizedText) ?: continue
            val candidate = cleanMerchant(match.groupValues[1])
            if (candidate != null) return candidate
        }
        return null
    }

    private fun cleanMerchant(raw: String): String? {
        var cleaned = raw.trim()
            .trimEnd('.', ',', ';', ':')
            .trim()

        // Strip trailing clauses like "on 24-12-2026", "via UPI", "Ref 1234", "using Card"
        cleaned = TRAILING_CLAUSE_REGEX.replace(cleaned, "").trim()
        if (cleaned.length < 2 || cleaned.length > 80) return null
        if (NON_MERCHANT_REGEX.matches(cleaned)) return null
        if (SENSITIVE_HINT_REGEX.containsMatchIn(cleaned)) return null
        return cleaned
    }

    companion object {
        private val MERCHANT_PATTERNS = listOf(
            Regex("\\b(?:paid\\s+to|sent\\s+to|transferred\\s+to|payment\\s+to)\\s+([A-Za-z0-9&'._ -]{2,80})", RegexOption.IGNORE_CASE),
            Regex("\\b(?:spent\\s+at|purchased\\s+at|at)\\s+([A-Za-z0-9&'._ -]{2,80})", RegexOption.IGNORE_CASE),
            Regex("\\bmerchant\\s*[:\\-]\\s*([A-Za-z0-9&'._ -]{2,80})", RegexOption.IGNORE_CASE),
            Regex("\\bto\\s+([A-Za-z0-9&'._ -]{2,60})(?=\\s+(?:on|via|using|ref|utr|txn|for)\\b|[.,;]|$)", RegexOption.IGNORE_CASE),
        )

        private val TRAILING_CLAUSE_REGEX = Regex(
            "\\s+(?:on|via|using|from|ref|utr|txn|upi|for|successful).*$",
            RegexOption.IGNORE_CASE,
        )
        private val NON_MERCHANT_REGEX = Regex("^(?:your|account|card|upi|bank|inr|rs|a/c)$", RegexOption.IGNORE_CASE)
        private val SENSITIVE_HINT_REGEX = Regex("\\b\\d{6,}\\b")
    }
}
