package com.expenseflow.detection.parser

import javax.inject.Inject

sealed interface AmountExtractionResult {
    data class Valid(val amountPaise: Long) : AmountExtractionResult
    data object Missing : AmountExtractionResult
    data object AmbiguousMultipleAmounts : AmountExtractionResult
    data object Invalid : AmountExtractionResult
}

/**
 * Extracts INR amounts (₹, Rs., Rs, INR) into integer paise without floating-point arithmetic.
 * Rejects negative, zero, unreasonably large, or ambiguous multi-amount notifications.
 */
class AmountExtractor @Inject constructor() {

    fun extract(normalizedText: String): AmountExtractionResult {
        if (normalizedText.isBlank()) return AmountExtractionResult.Missing

        val matches = CURRENCY_AMOUNT_REGEX.findAll(normalizedText).toList()
        if (matches.isEmpty()) return AmountExtractionResult.Missing
        if (matches.size > 1) return AmountExtractionResult.AmbiguousMultipleAmounts

        val match = matches.first()
        val fullMatchStart = match.range.first
        if (fullMatchStart > 0 && normalizedText[fullMatchStart - 1] == '-') {
            return AmountExtractionResult.Invalid
        }

        val signGroup = match.groupValues[1]
        if (signGroup == "-") return AmountExtractionResult.Invalid

        val rawNumber = match.groupValues[2].replace(",", "")
        val paise = parseDecimalToPaise(rawNumber) ?: return AmountExtractionResult.Invalid
        return AmountExtractionResult.Valid(paise)
    }

    private fun parseDecimalToPaise(raw: String): Long? {
        if (!PURE_DECIMAL_REGEX.matches(raw)) return null
        val parts = raw.split('.')
        val rupees = parts[0].toLongOrNull() ?: return null
        val paisePart = when (parts.size) {
            1 -> 0L
            2 -> {
                val frac = parts[1]
                when (frac.length) {
                    1 -> (frac.toLongOrNull() ?: return null) * 10L
                    2 -> frac.toLongOrNull() ?: return null
                    else -> return null
                }
            }
            else -> return null
        }
        val totalPaise = rupees * 100L + paisePart
        if (totalPaise <= 0L || totalPaise > MAX_PAISE) return null
        return totalPaise
    }

    companion object {
        const val MAX_PAISE = 1_000_000_000L // ₹1,00,00,000.00
        private val CURRENCY_AMOUNT_REGEX = Regex(
            pattern = "(?:₹|rs\\.?|inr)\\s*(-?)([0-9][0-9,]*(?:\\.[0-9]{1,2})?)",
            option = RegexOption.IGNORE_CASE,
        )
        private val PURE_DECIMAL_REGEX = Regex("^\\d{1,8}(?:\\.\\d{1,2})?$")
    }
}
