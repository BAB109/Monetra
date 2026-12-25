package com.expenseflow.detection.classifier

import com.expenseflow.detection.model.TransactionClassification
import javax.inject.Inject

/**
 * Rule-based, fail-closed classifier.
 * Only explicit successful outgoing payments return OUTGOING_SUCCESS.
 */
class TransactionClassifier @Inject constructor() {

    fun classify(normalizedText: String): TransactionClassification {
        if (normalizedText.isBlank()) return TransactionClassification.UNKNOWN
        val lower = normalizedText.lowercase()

        if (OTP_PATTERNS.any { it.containsMatchIn(lower) }) {
            return TransactionClassification.OTP
        }
        if (FAILED_PATTERNS.any { it.containsMatchIn(lower) }) {
            return TransactionClassification.FAILED
        }
        if (CANCELLED_PATTERNS.any { it.containsMatchIn(lower) }) {
            return TransactionClassification.CANCELLED
        }
        if (PENDING_PATTERNS.any { it.containsMatchIn(lower) }) {
            return TransactionClassification.PENDING
        }
        if (PROMOTIONAL_PATTERNS.any { it.containsMatchIn(lower) }) {
            return TransactionClassification.PROMOTIONAL
        }
        if (INCOMING_PATTERNS.any { it.containsMatchIn(lower) }) {
            return TransactionClassification.INCOMING
        }

        val hasOutgoingSuccess = OUTGOING_SUCCESS_PATTERNS.any { it.containsMatchIn(lower) }
        if (!hasOutgoingSuccess && BALANCE_PATTERNS.any { it.containsMatchIn(lower) }) {
            return TransactionClassification.BALANCE_UPDATE
        }

        return if (hasOutgoingSuccess) {
            TransactionClassification.OUTGOING_SUCCESS
        } else {
            TransactionClassification.UNKNOWN
        }
    }

    companion object {
        private val OTP_PATTERNS = listOf(
            Regex("\\botp\\b"),
            Regex("\\bone[-\\s]?time password\\b"),
            Regex("\\bverification code\\b"),
            Regex("\\bdo not share\\b"),
            Regex("\\bmpin\\b"),
            Regex("\\bauth(?:entication)? code\\b"),
        )

        private val FAILED_PATTERNS = listOf(
            Regex("\\bfailed\\b"),
            Regex("\\bdeclined\\b"),
            Regex("\\bunsuccessful\\b"),
            Regex("\\brejected\\b"),
            Regex("\\bcould not be completed\\b"),
            Regex("\\btransaction error\\b"),
            Regex("\\breversed\\b"),
        )

        private val CANCELLED_PATTERNS = listOf(
            Regex("\\bcancell?ed\\b"),
        )

        private val PENDING_PATTERNS = listOf(
            Regex("\\bpending\\b"),
            Regex("\\bprocessing\\b"),
            Regex("\\bin progress\\b"),
            Regex("\\bawaiting\\b"),
            Regex("\\binitiated\\b"),
        )

        private val PROMOTIONAL_PATTERNS = listOf(
            Regex("\\bcashback\\b"),
            Regex("\\bdiscount\\b"),
            Regex("\\boffer\\b"),
            Regex("\\bpromo\\b"),
            Regex("\\bwin\\s+(?:up\\s+to|flat)\\b"),
            Regex("\\bflat\\s+\\d+%\\s+off\\b"),
            Regex("\\bapply now\\b"),
            Regex("\\blimited time\\b"),
        )

        private val INCOMING_PATTERNS = listOf(
            Regex("\\breceived\\b"),
            Regex("\\bcredited\\b"),
            Regex("\\brefund(?:ed)?\\b"),
            Regex("\\bdeposited\\b"),
            Regex("\\badded to your\\b"),
            Regex("\\byou got\\b"),
            Regex("\\bpaid you\\b"),
        )

        private val BALANCE_PATTERNS = listOf(
            Regex("\\bavailable bal(?:ance)?\\b"),
            Regex("\\bavail\\.?\\s*bal\\b"),
            Regex("\\bavbl\\.?\\s*bal\\b"),
            Regex("\\baccount balance\\b"),
            Regex("\\bupdated balance\\b"),
            Regex("\\bbalance is\\b"),
        )

        private val OUTGOING_SUCCESS_PATTERNS = listOf(
            Regex("\\bpaid\\b"),
            Regex("\\bdebited\\b"),
            Regex("\\bspent\\b"),
            Regex("\\bsent\\b"),
            Regex("\\btransferred\\b"),
            Regex("\\bpurchased\\b"),
            Regex("\\bcharged\\b"),
            Regex("\\bpayment\\s+(?:of|for)\\b"),
        )
    }
}
