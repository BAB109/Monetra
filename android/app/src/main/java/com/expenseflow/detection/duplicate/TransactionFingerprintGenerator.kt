package com.expenseflow.detection.duplicate

import com.expenseflow.detection.model.ExtractedTransaction
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Generates a deterministic, privacy-preserving SHA-256 fingerprint from structured
 * extracted fields (never from raw notification text).
 */
@Singleton
class TransactionFingerprintGenerator @Inject constructor() {

    fun generate(transaction: ExtractedTransaction): String {
        val sourceApp = transaction.sourceApplication.trim().lowercase()
        val amount = transaction.amountPaise
        val reference = transaction.transactionReference?.trim()?.uppercase()

        val canonical = if (!reference.isNullOrEmpty()) {
            "REF|$sourceApp|$reference|$amount"
        } else {
            val merchant = transaction.merchant?.trim()?.lowercase().orEmpty().ifEmpty { "<none>" }
            val effectiveMillis = transaction.transactionDateMillis ?: transaction.detectedAtMillis
            val bucket = if (transaction.transactionDateMillis != null) {
                effectiveMillis / EXPLICIT_DATE_BUCKET_MS
            } else {
                effectiveMillis / DETECTION_WINDOW_BUCKET_MS
            }
            "NOREF|$sourceApp|$amount|$merchant|$bucket"
        }

        val digest = MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { byte -> "%02x".format(byte) }
    }

    companion object {
        private const val EXPLICIT_DATE_BUCKET_MS = 60_000L
        private const val DETECTION_WINDOW_BUCKET_MS = 120_000L
    }
}
