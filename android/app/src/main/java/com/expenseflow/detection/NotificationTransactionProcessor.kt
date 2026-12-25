package com.expenseflow.detection

import com.expenseflow.core.common.Clock
import com.expenseflow.detection.model.ExtractionOutcome
import com.expenseflow.detection.model.RawNotificationInput
import com.expenseflow.detection.model.TransactionClassification
import com.expenseflow.detection.parser.BankCardAlertParsingStrategy
import com.expenseflow.detection.parser.ExtractionValidator
import com.expenseflow.detection.parser.NotificationTextNormalizer
import com.expenseflow.detection.parser.UpiWalletParsingStrategy
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class NotificationTransactionProcessor @Inject constructor(
    private val normalizer: NotificationTextNormalizer,
    private val upiStrategy: UpiWalletParsingStrategy,
    private val bankCardStrategy: BankCardAlertParsingStrategy,
    private val validator: ExtractionValidator,
    private val sink: ExtractedTransactionSink,
    private val clock: Clock,
) {

    suspend fun process(input: RawNotificationInput): ExtractionOutcome {
        val normalized = normalizer.normalize(input)
        if (normalized.isEmpty()) {
            return ExtractionOutcome.Rejected(TransactionClassification.UNKNOWN, "Empty notification")
        }

        val strategy = if (upiStrategy.supports(input.packageName)) upiStrategy else bankCardStrategy
        val rawOutcome = strategy.parse(
            input = input,
            normalizedText = normalized,
            detectedAtMillis = clock.nowEpochMillis(),
        )

        val validatedOutcome = when (rawOutcome) {
            is ExtractionOutcome.Accepted -> validator.validate(rawOutcome.transaction)
            is ExtractionOutcome.Rejected -> rawOutcome
        }

        if (validatedOutcome is ExtractionOutcome.Accepted) {
            sink.onTransactionExtracted(validatedOutcome.transaction)
        }
        return validatedOutcome
    }
}
