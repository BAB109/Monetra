package com.expenseflow.detection.parser

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.ResolverStyle
import java.util.Locale
import javax.inject.Inject

/**
 * Extracts explicit transaction date/time when present in the notification text.
 * Returns null when absent; never invents a transaction timestamp.
 */
class DateTimeExtractor @Inject constructor() {

    fun extractMillis(normalizedText: String, zoneId: ZoneId = ZoneId.systemDefault()): Long? {
        if (normalizedText.isBlank()) return null

        val date = extractDate(normalizedText) ?: return null
        val time = extractTime(normalizedText) ?: LocalTime.MIDNIGHT
        return LocalDateTime.of(date, time).atZone(zoneId).toInstant().toEpochMilli()
    }

    private fun extractDate(text: String): LocalDate? {
        for ((regex, formatter) in DATE_FORMATS) {
            val match = regex.find(text) ?: continue
            val parsed = runCatching { LocalDate.parse(match.value.trim(), formatter) }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }

    private fun extractTime(text: String): LocalTime? {
        val match = TIME_REGEX.find(text) ?: return null
        val raw = match.value.trim().uppercase(Locale.US)
        for (formatter in TIME_FORMATS) {
            val parsed = runCatching { LocalTime.parse(raw, formatter) }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }

    companion object {
        private val DATE_FORMATS: List<Pair<Regex, DateTimeFormatter>> = listOf(
            Regex("\\b\\d{4}-\\d{2}-\\d{2}\\b") to
                DateTimeFormatter.ofPattern("uuuu-MM-dd", Locale.US).withResolverStyle(ResolverStyle.STRICT),
            Regex("\\b\\d{2}/\\d{2}/\\d{4}\\b") to
                DateTimeFormatter.ofPattern("dd/MM/uuuu", Locale.US).withResolverStyle(ResolverStyle.STRICT),
            Regex("\\b\\d{2}-\\d{2}-\\d{4}\\b") to
                DateTimeFormatter.ofPattern("dd-MM-uuuu", Locale.US).withResolverStyle(ResolverStyle.STRICT),
            Regex("\\b\\d{2}\\s+[A-Za-z]{3}\\s+\\d{4}\\b") to
                DateTimeFormatterBuilder()
                    .parseCaseInsensitive()
                    .appendPattern("dd MMM uuuu")
                    .toFormatter(Locale.US)
                    .withResolverStyle(ResolverStyle.STRICT),
        )

        private val TIME_REGEX = Regex("\\b\\d{1,2}:\\d{2}(?::\\d{2})?(?:\\s*[AP]M)?\\b", RegexOption.IGNORE_CASE)
        private val TIME_FORMATS = listOf(
            DateTimeFormatter.ofPattern("h:mm a", Locale.US),
            DateTimeFormatter.ofPattern("hh:mm a", Locale.US),
            DateTimeFormatter.ofPattern("H:mm:ss", Locale.US),
            DateTimeFormatter.ofPattern("H:mm", Locale.US),
        )
    }
}
