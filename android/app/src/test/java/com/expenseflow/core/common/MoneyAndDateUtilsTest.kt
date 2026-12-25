package com.expenseflow.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MoneyAndDateUtilsTest {

    @Test
    fun `parseAmountToCents parses valid decimals and rejects invalid amounts`() {
        assertEquals(1250L, MoneyUtils.parseAmountToCents("12.50"))
        assertEquals(1250L, MoneyUtils.parseAmountToCents("12.5"))
        assertEquals(10000L, MoneyUtils.parseAmountToCents("100"))
        assertEquals(1L, MoneyUtils.parseAmountToCents("0.01"))
        assertEquals(MoneyUtils.MAX_AMOUNT_CENTS, MoneyUtils.parseAmountToCents("10000000.00"))

        assertNull(MoneyUtils.parseAmountToCents("0"))
        assertNull(MoneyUtils.parseAmountToCents("0.00"))
        assertNull(MoneyUtils.parseAmountToCents("-5.00"))
        assertNull(MoneyUtils.parseAmountToCents("12.345"))
        assertNull(MoneyUtils.parseAmountToCents("abc"))
        assertNull(MoneyUtils.parseAmountToCents(""))
        assertNull(MoneyUtils.parseAmountToCents("10000000.01"))
    }

    @Test
    fun `formatCents and formatCentsForInput format integer cents accurately`() {
        assertEquals("₹1,23,456.78", MoneyUtils.formatCents(12345678L))
        assertEquals("₹0.05", MoneyUtils.formatCents(5L))
        assertEquals("12.50", MoneyUtils.formatCentsForInput(1250L))
    }

    @Test
    fun `isValidIsoDate validates strict calendar dates`() {
        assertTrue(DateUtils.isValidIsoDate("2026-12-24"))
        assertFalse(DateUtils.isValidIsoDate("2026-02-30"))
        assertFalse(DateUtils.isValidIsoDate("24-12-2026"))
        assertFalse(DateUtils.isValidIsoDate(""))
    }
}
