package com.expenseflow.detection

import com.expenseflow.core.common.Clock
import com.expenseflow.detection.classifier.TransactionClassifier
import com.expenseflow.detection.model.ExtractedTransaction
import com.expenseflow.detection.model.ExtractionOutcome
import com.expenseflow.detection.model.RawNotificationInput
import com.expenseflow.detection.model.TransactionClassification
import com.expenseflow.detection.parser.AmountExtractor
import com.expenseflow.detection.parser.BankCardAlertParsingStrategy
import com.expenseflow.detection.parser.DateTimeExtractor
import com.expenseflow.detection.parser.ExtractionValidator
import com.expenseflow.detection.parser.MerchantExtractor
import com.expenseflow.detection.parser.NotificationTextNormalizer
import com.expenseflow.detection.parser.TransactionReferenceExtractor
import com.expenseflow.detection.parser.UpiWalletParsingStrategy
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NotificationTransactionProcessorTest {

    private class RecordingSink : ExtractedTransactionSink {
        val items = mutableListOf<ExtractedTransaction>()
        override suspend fun onTransactionExtracted(transaction: ExtractedTransaction) {
            items.add(transaction)
        }
    }

    private fun buildHarness(): Pair<NotificationTransactionProcessor, RecordingSink> {
        val sink = RecordingSink()
        val classifier = TransactionClassifier()
        val amount = AmountExtractor()
        val merchant = MerchantExtractor()
        val date = DateTimeExtractor()
        val ref = TransactionReferenceExtractor()
        val clock = object : Clock {
            override fun nowEpochMillis(): Long = 1_766_600_000_000L
        }
        val processor = NotificationTransactionProcessor(
            normalizer = NotificationTextNormalizer(),
            upiStrategy = UpiWalletParsingStrategy(classifier, amount, merchant, date, ref),
            bankCardStrategy = BankCardAlertParsingStrategy(classifier, amount, merchant, date, ref),
            validator = ExtractionValidator(),
            sink = sink,
            clock = clock,
        )
        return processor to sink
    }

    @Test
    fun `successful UPI payment extracts paise, merchant, date, and reference`() = runTest {
        val (processor, sink) = buildHarness()
        val input = RawNotificationInput(
            packageName = "com.google.android.apps.nbu.paisa.user",
            title = "Payment successful",
            text = "Paid ₹1,245.50 to FreshMart Groceries on 24-12-2026 14:30 via UPI. Ref: UTR987654321",
            bigText = null,
            postedAtMillis = 1_766_599_000_000L,
        )

        val outcome = processor.process(input)
        assertTrue(outcome is ExtractionOutcome.Accepted)
        val tx = (outcome as ExtractionOutcome.Accepted).transaction
        assertEquals(124_550L, tx.amountPaise)
        assertEquals("FreshMart Groceries", tx.merchant)
        assertNotNull(tx.transactionDateMillis)
        assertEquals("UTR987654321", tx.transactionReference)
        assertEquals("com.google.android.apps.nbu.paisa.user", tx.sourceApplication)
        assertEquals(1, sink.items.size)
    }

    @Test
    fun `successful card payment from bank app extracts paise and merchant without card number`() = runTest {
        val (processor, sink) = buildHarness()
        val input = RawNotificationInput(
            packageName = "com.synthetic.bank.alerts",
            title = "Card Alert",
            text = "Rs. 899.00 spent on your Credit Card XX0000 at Metro Books on 24/12/2026. Txn ID: TXN11223344",
            bigText = null,
            postedAtMillis = 1_766_599_000_000L,
        )

        val outcome = processor.process(input)
        assertTrue(outcome is ExtractionOutcome.Accepted)
        val tx = (outcome as ExtractionOutcome.Accepted).transaction
        assertEquals(89_900L, tx.amountPaise)
        assertEquals("Metro Books", tx.merchant)
        assertEquals("TXN11223344", tx.transactionReference)
        assertEquals(1, sink.items.size)
    }

    @Test
    fun `different INR currency formats parse accurately`() = runTest {
        val (processor, _) = buildHarness()
        val cases = listOf(
            "Paid ₹450 to Cafe" to 45_000L,
            "Paid Rs. 450.5 to Cafe" to 45_050L,
            "Debited INR 12,000.75 at Electronics Store" to 1_200_075L,
            "Paid Rs 99.05 to Bakery" to 9_905L,
        )

        for ((body, expectedPaise) in cases) {
            val outcome = processor.process(
                RawNotificationInput("com.phonepe.app", "Payment", body, null, 1L),
            )
            assertTrue("Expected Accepted for: $body", outcome is ExtractionOutcome.Accepted)
            assertEquals(expectedPaise, (outcome as ExtractionOutcome.Accepted).transaction.amountPaise)
        }
    }

    @Test
    fun `optional merchant, reference, and date remain null when absent`() = runTest {
        val (processor, _) = buildHarness()
        val input = RawNotificationInput(
            packageName = "net.one97.paytm",
            title = "Payment done",
            text = "Paid ₹250.00 successfully",
            bigText = null,
            postedAtMillis = 1L,
        )

        val outcome = processor.process(input)
        assertTrue(outcome is ExtractionOutcome.Accepted)
        val tx = (outcome as ExtractionOutcome.Accepted).transaction
        assertEquals(25_000L, tx.amountPaise)
        assertNull(tx.merchant)
        assertNull(tx.transactionReference)
        assertNull(tx.transactionDateMillis)
    }

    @Test
    fun `non-outgoing and unsafe notifications are rejected fail-closed`() = runTest {
        val (processor, sink) = buildHarness()
        val rejectedFixtures = listOf(
            "Your OTP is 482910 for Rs. 500 transaction. Do not share." to TransactionClassification.OTP,
            "You received ₹1,500.00 from Alex via UPI" to TransactionClassification.INCOMING,
            "Rs. 500.00 credited to your account" to TransactionClassification.INCOMING,
            "Payment of ₹750.00 to Cafe failed" to TransactionClassification.FAILED,
            "Payment of ₹300.00 is pending confirmation" to TransactionClassification.PENDING,
            "Your order payment of ₹400 was cancelled" to TransactionClassification.CANCELLED,
            "Your available balance is ₹25,000.00" to TransactionClassification.BALANCE_UPDATE,
            "Win up to ₹500 cashback on your next payment! Limited time offer" to TransactionClassification.PROMOTIONAL,
            "Hello, your monthly statement is ready to view" to TransactionClassification.UNKNOWN,
            "Paid successfully to Coffee House" to TransactionClassification.UNKNOWN, // missing amount
            "Paid ₹500.00 to Store. Avl Bal ₹10,000.00" to TransactionClassification.UNKNOWN, // multiple amounts
            "Paid ₹0.00 to Store" to TransactionClassification.UNKNOWN, // zero amount
            "Paid ₹-150.00 to Store" to TransactionClassification.UNKNOWN, // negative amount
            "Paid ₹999999999.00 to Store" to TransactionClassification.UNKNOWN, // unreasonably large
        )

        for ((body, expectedClassification) in rejectedFixtures) {
            val outcome = processor.process(
                RawNotificationInput("com.google.android.apps.nbu.paisa.user", null, body, null, 1L),
            )
            assertTrue("Expected Rejected for: $body", outcome is ExtractionOutcome.Rejected)
            assertEquals(
                "Wrong classification for: $body",
                expectedClassification,
                (outcome as ExtractionOutcome.Rejected).classification,
            )
        }
        assertTrue(sink.items.isEmpty())
    }
}
