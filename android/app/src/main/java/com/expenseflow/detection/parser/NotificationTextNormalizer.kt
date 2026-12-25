package com.expenseflow.detection.parser

import com.expenseflow.detection.model.RawNotificationInput
import javax.inject.Inject

/**
 * Normalizes notification title and body strictly in memory without persisting or logging.
 */
class NotificationTextNormalizer @Inject constructor() {

    fun normalize(input: RawNotificationInput): String {
        val title = cleanPart(input.title)
        val body = cleanPart(input.bigText).ifEmpty { cleanPart(input.text) }

        return when {
            title.isEmpty() && body.isEmpty() -> ""
            title.isEmpty() -> body
            body.isEmpty() -> title
            body.startsWith(title, ignoreCase = true) -> body
            else -> "$title. $body"
        }
    }

    private fun cleanPart(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return raw
            .replace(ZERO_WIDTH_REGEX, "")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
    }

    companion object {
        private val ZERO_WIDTH_REGEX = Regex("[\\u200B-\\u200D\\uFEFF]")
        private val WHITESPACE_REGEX = Regex("\\s+")
    }
}
