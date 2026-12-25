package com.expenseflow.detection.parser

import com.expenseflow.detection.classifier.TransactionClassifier
import com.expenseflow.detection.model.ExtractedTransaction
import com.expenseflow.detection.model.ExtractionOutcome
import com.expenseflow.detection.model.RawNotificationInput
import com.expenseflow.detection.model.TransactionClassification
import javax.inject.Inject

interface AppParsingStrategy {
    fun supports(packageName: String): Boolean
    fun parse(
        input: RawNotificationInput,
        normalizedText: String,
        detectedAtMillis: Long,
    ): ExtractionOutcome
}

class UpiWalletParsingStrategy @Inject constructor(
    private val classifier: TransactionClassifier,
    private val amountExtractor: AmountExtractor,
    private val merchantExtractor: MerchantExtractor,
    private val dateTimeExtractor: DateTimeExtractor,
    private val referenceExtractor: TransactionReferenceExtractor,
) : AppParsingStrategy {

    override fun supports(packageName: String): Boolean = packageName in SUPPORTED_UPI_PACKAGES

    override fun parse(
        input: RawNotificationInput,
        normalizedText: String,
        detectedAtMillis: Long,
    ): ExtractionOutcome {
        val classification = classifier.classify(normalizedText)
        if (classification != TransactionClassification.OUTGOING_SUCCESS) {
            return ExtractionOutcome.Rejected(classification, "Not an outgoing successful payment")
        }

        val amount = when (val res = amountExtractor.extract(normalizedText)) {
            is AmountExtractionResult.Valid -> res.amountPaise
            AmountExtractionResult.Missing -> {
                return ExtractionOutcome.Rejected(TransactionClassification.UNKNOWN, "Missing amount")
            }
            AmountExtractionResult.AmbiguousMultipleAmounts -> {
                return ExtractionOutcome.Rejected(TransactionClassification.UNKNOWN, "Multiple amounts found")
            }
            AmountExtractionResult.Invalid -> {
                return ExtractionOutcome.Rejected(TransactionClassification.UNKNOWN, "Invalid amount")
            }
        }

        return ExtractionOutcome.Accepted(
            ExtractedTransaction(
                amountPaise = amount,
                merchant = merchantExtractor.extract(normalizedText),
                transactionDateMillis = dateTimeExtractor.extractMillis(normalizedText),
                sourceApplication = input.packageName,
                transactionReference = referenceExtractor.extract(normalizedText),
                detectedAtMillis = detectedAtMillis,
            ),
        )
    }

    companion object {
        private val SUPPORTED_UPI_PACKAGES = setOf(
            "com.google.android.apps.nbu.paisa.user",
            "com.phonepe.app",
            "net.one97.paytm",
            "in.org.npci.upiapp",
            "com.amazon.mShop.android.shopping",
        )
    }
}

class BankCardAlertParsingStrategy @Inject constructor(
    private val classifier: TransactionClassifier,
    private val amountExtractor: AmountExtractor,
    private val merchantExtractor: MerchantExtractor,
    private val dateTimeExtractor: DateTimeExtractor,
    private val referenceExtractor: TransactionReferenceExtractor,
) : AppParsingStrategy {

    override fun supports(packageName: String): Boolean = true

    override fun parse(
        input: RawNotificationInput,
        normalizedText: String,
        detectedAtMillis: Long,
    ): ExtractionOutcome {
        val classification = classifier.classify(normalizedText)
        if (classification != TransactionClassification.OUTGOING_SUCCESS) {
            return ExtractionOutcome.Rejected(classification, "Not an outgoing successful payment")
        }

        // Bank/card alerts must contain explicit debit/spent/card/upi cues and a single unambiguous amount.
        val hasPaymentContext = BANK_ALERT_CUE.containsMatchIn(normalizedText)
        if (!hasPaymentContext) {
            return ExtractionOutcome.Rejected(TransactionClassification.UNKNOWN, "Lacks payment context")
        }

        val amount = when (val res = amountExtractor.extract(normalizedText)) {
            is AmountExtractionResult.Valid -> res.amountPaise
            AmountExtractionResult.Missing -> {
                return ExtractionOutcome.Rejected(TransactionClassification.UNKNOWN, "Missing amount")
            }
            AmountExtractionResult.AmbiguousMultipleAmounts -> {
                return ExtractionOutcome.Rejected(TransactionClassification.UNKNOWN, "Multiple amounts found")
            }
            AmountExtractionResult.Invalid -> {
                return ExtractionOutcome.Rejected(TransactionClassification.UNKNOWN, "Invalid amount")
            }
        }

        return ExtractionOutcome.Accepted(
            ExtractedTransaction(
                amountPaise = amount,
                merchant = merchantExtractor.extract(normalizedText),
                transactionDateMillis = dateTimeExtractor.extractMillis(normalizedText),
                sourceApplication = input.packageName,
                transactionReference = referenceExtractor.extract(normalizedText),
                detectedAtMillis = detectedAtMillis,
            ),
        )
    }

    companion object {
        private val BANK_ALERT_CUE = Regex(
            "\\b(?:upi|card|a/c|acct|account|wallet|debited|spent|paid|purchased|charged)\\b",
            RegexOption.IGNORE_CASE,
        )
    }
}
