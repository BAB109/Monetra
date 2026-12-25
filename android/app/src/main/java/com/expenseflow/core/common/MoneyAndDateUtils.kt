package com.expenseflow.core.common

import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

object MoneyUtils {
    const val MAX_AMOUNT_CENTS = 1_000_000_000L // $10,000,000.00
    private val AMOUNT_REGEX = Regex("^\\d{1,8}(\\.\\d{1,2})?$")

    /**
     * Parses a user-entered decimal string into integer cents without floating-point arithmetic.
     * Returns null if malformed, zero, negative, or exceeding MAX_AMOUNT_CENTS.
     */
    fun parseAmountToCents(raw: String): Long? {
        val trimmed = raw.trim()
        if (!AMOUNT_REGEX.matches(trimmed)) return null

        val parts = trimmed.split('.')
        val wholeDollars = parts[0].toLongOrNull() ?: return null
        val fractionalCents = when (parts.size) {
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

        val totalCents = wholeDollars * 100L + fractionalCents
        if (totalCents <= 0L || totalCents > MAX_AMOUNT_CENTS) return null
        return totalCents
    }

    fun formatCents(cents: Long): String {
        val negative = cents < 0
        val absCents = kotlin.math.abs(cents)
        val whole = absCents / 100L
        val frac = absCents % 100L
        val wholeFormatted = formatIndianInteger(whole)
        val prefix = if (negative) "-₹" else "₹"
        return "$prefix$wholeFormatted.${frac.toString().padStart(2, '0')}"
    }

    private fun formatIndianInteger(value: Long): String {
        val digits = value.toString()
        if (digits.length <= 3) return digits
        val lastThree = digits.takeLast(3)
        val remaining = digits.dropLast(3)
        val groupedRemaining = remaining.reversed().chunked(2).joinToString(",").reversed()
        return "$groupedRemaining,$lastThree"
    }

    fun formatCentsForInput(cents: Long): String {
        val whole = cents / 100L
        val frac = cents % 100L
        return "$whole.${frac.toString().padStart(2, '0')}"
    }
}

object DateUtils {
    private val STRICT_DATE_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("uuuu-MM-dd", Locale.US)
            .withResolverStyle(ResolverStyle.STRICT)

    private val MONTH_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM", Locale.US)

    fun isValidIsoDate(raw: String): Boolean {
        return try {
            LocalDate.parse(raw.trim(), STRICT_DATE_FORMATTER)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun todayIsoDate(clock: Clock, zoneId: ZoneId = ZoneId.systemDefault()): String {
        return Instant.ofEpochMilli(clock.nowEpochMillis())
            .atZone(zoneId)
            .toLocalDate()
            .format(DateTimeFormatter.ISO_LOCAL_DATE)
    }

    fun currentYearMonth(clock: Clock, zoneId: ZoneId = ZoneId.systemDefault()): String {
        return Instant.ofEpochMilli(clock.nowEpochMillis())
            .atZone(zoneId)
            .toLocalDate()
            .format(MONTH_FORMATTER)
    }
}
