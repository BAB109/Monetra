package com.expenseflow.tracker.parser

data class ParsedTransaction(
    val title: String,
    val amount: Double,
    val rawText: String
)

object TransactionNotificationParser {

    private val DEBIT_KEYWORDS = listOf(
        "debited", "spent", "paid", "sent", "purchased", "charged", "payment", "withdrawn", "txn"
    )

    // Matches currency amounts like $12.50, ₹450.00, Rs. 1,200.50, INR 500, USD 25.00
    private val AMOUNT_REGEX = Regex(
        """(?:[$₹]|rs\.?|inr|usd)\s*([0-9]{1,3}(?:,[0-9]{3})*(?:\.[0-9]{1,2})?|[0-9]+(?:\.[0-9]{1,2})?)""",
        RegexOption.IGNORE_CASE
    )

    private val MERCHANT_REGEX = Regex(
        """(?:at|to|for|towards)\s+([A-Za-z0-9 &._'-]{2,40})""",
        RegexOption.IGNORE_CASE
    )

    fun parse(notifTitle: String?, notifText: String?): ParsedTransaction? {
        val combined = listOfNotNull(notifTitle, notifText)
            .joinToString(" - ")
            .trim()
        if (combined.isBlank()) return null

        val lower = combined.lowercase()
        val hasDebitKeyword = DEBIT_KEYWORDS.any { lower.contains(it) }
        val amountMatch = AMOUNT_REGEX.find(combined) ?: return null
        if (!hasDebitKeyword) return null

        val rawNum = amountMatch.groupValues[1].replace(",", "")
        val amount = rawNum.toDoubleOrNull() ?: return null
        if (amount <= 0.0) return null

        val merchant = MERCHANT_REGEX.find(combined)?.groupValues?.getOrNull(1)?.trim()
        val cleanTitle = when {
            !merchant.isNullOrBlank() -> merchant
            !notifTitle.isNullOrBlank() -> notifTitle.trim().take(80)
            else -> "Tracked Notification Expense"
        }

        return ParsedTransaction(
            title = cleanTitle,
            amount = amount,
            rawText = combined.take(400)
        )
    }
}
