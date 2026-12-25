package com.expenseflow.detection.duplicate

import com.expenseflow.core.common.AppResult
import com.expenseflow.detection.ExtractedTransactionSink
import com.expenseflow.detection.model.ExtractedTransaction
import com.expenseflow.detection.model.ExtractionOutcome
import com.expenseflow.detection.parser.ExtractionValidator
import com.expenseflow.domain.repository.NotificationMonitoringRepository
import com.expenseflow.domain.repository.PendingTransactionRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RoomExtractedTransactionSink @Inject constructor(
    private val validator: ExtractionValidator,
    private val fingerprintGenerator: TransactionFingerprintGenerator,
    private val pendingTransactionRepository: PendingTransactionRepository,
    private val monitoringRepository: NotificationMonitoringRepository,
) : ExtractedTransactionSink {

    override suspend fun onTransactionExtracted(transaction: ExtractedTransaction) {
        val validated = when (val res = validator.validate(transaction)) {
            is ExtractionOutcome.Accepted -> res.transaction
            is ExtractionOutcome.Rejected -> return
        }

        val fingerprint = fingerprintGenerator.generate(validated)
        val expiryDays = try {
            monitoringRepository.config.first().pendingExpiryDays
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            com.expenseflow.domain.model.NotificationMonitoringConfig.DEFAULT_PENDING_EXPIRY_DAYS
        }

        val effectiveTransactionDate = validated.transactionDateMillis ?: validated.detectedAtMillis
        val expiresAt = validated.detectedAtMillis + expiryDays.toLong() * MILLIS_PER_DAY

        // amountPaise maps 1:1 to PendingTransaction.amountCents (both represent 1/100 currency subunits).
        when (
            pendingTransactionRepository.recordPendingTransaction(
                amountCents = validated.amountPaise,
                merchant = validated.merchant,
                transactionDate = effectiveTransactionDate,
                sourceApplication = validated.sourceApplication,
                transactionReference = validated.transactionReference,
                fingerprint = fingerprint,
                expiresAt = expiresAt,
            )
        ) {
            is AppResult.Success -> Unit
            is AppResult.Error -> Unit // Duplicate or DB constraint errors are handled safely without logging PII.
        }
    }

    companion object {
        const val MILLIS_PER_DAY = 24L * 60L * 60L * 1000L
    }
}
