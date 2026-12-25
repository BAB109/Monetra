package com.expenseflow.detection.duplicate

import com.expenseflow.detection.model.ExtractedTransaction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class TransactionFingerprintGeneratorTest {

    private val generator = TransactionFingerprintGenerator()

    @Test
    fun `identical transactions with reference produce identical SHA-256 fingerprints`() {
        val tx1 = ExtractedTransaction(
            amountPaise = 49_950L,
            merchant = "FreshMart",
            transactionDateMillis = 1_766_600_000_000L,
            sourceApplication = "com.google.android.apps.nbu.paisa.user",
            transactionReference = "UTR123456789",
            detectedAtMillis = 1_766_600_001_000L,
        )
        val tx2 = tx1.copy(detectedAtMillis = 1_766_600_090_000L)

        val fp1 = generator.generate(tx1)
        val fp2 = generator.generate(tx2)
        assertEquals(64, fp1.length)
        assertEquals(fp1, fp2)
    }

    @Test
    fun `two legitimate same-amount transactions with different references or timestamps produce distinct fingerprints`() {
        val tx1 = ExtractedTransaction(
            amountPaise = 20_000L,
            merchant = "Coffee House",
            transactionDateMillis = 1_766_600_000_000L,
            sourceApplication = "com.phonepe.app",
            transactionReference = "UTR111111",
            detectedAtMillis = 1_766_600_000_000L,
        )
        val tx2 = tx1.copy(transactionReference = "UTR222222")
        assertNotEquals(generator.generate(tx1), generator.generate(tx2))

        val noRef1 = tx1.copy(transactionReference = null, transactionDateMillis = null, detectedAtMillis = 1_766_600_000_000L)
        val noRef2 = noRef1.copy(detectedAtMillis = 1_766_600_300_000L) // 5 minutes later
        assertNotEquals(generator.generate(noRef1), generator.generate(noRef2))
    }

    @Test
    fun `missing merchant and missing transaction date still produce stable fingerprints`() {
        val tx1 = ExtractedTransaction(
            amountPaise = 15_000L,
            merchant = null,
            transactionDateMillis = null,
            sourceApplication = "net.one97.paytm",
            transactionReference = null,
            detectedAtMillis = 1_766_599_930_000L,
        )
        val tx2 = tx1.copy(detectedAtMillis = 1_766_599_970_000L) // within same 2-min bucket

        assertEquals(generator.generate(tx1), generator.generate(tx2))

        val differentMerchant = tx1.copy(merchant = "Bakery")
        assertNotEquals(generator.generate(tx1), generator.generate(differentMerchant))
    }
}
