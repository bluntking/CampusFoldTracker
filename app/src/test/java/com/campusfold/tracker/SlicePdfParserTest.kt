/*
 * Ported and adapted from sarim2000/pennywiseai-tracker (AGPL-3.0).
 */
package com.campusfold.tracker

import com.campusfold.tracker.statement.SlicePdfParser
import com.pennywiseai.parser.core.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class SlicePdfParserTest {

    private val parser = SlicePdfParser()

    private val statement = """
        01 Jan '26 - 31 Jan '26
        1/1
        Mr TEST PERSON
        Customer ID 100000000001
        Account SAVINGS
        A/C number 999900005678
        IFSC NESF0000999
        Opening balance Total credits Interest earned Total debits Closing balance
        + + - =
        ₹10,000 ₹6,000 ₹1.23 ₹5,679.1 ₹10,322.13
        DATE DETAILS REF NO. AMOUNT BALANCE
        02 Jan '26 Interest Cr. for 01-Jan-2026 111122223333 ₹1.23 ₹10,001.23
        02 Jan '26 Transfer from Holiday fund atom 444455556 ₹6,000 ₹16,001.23
        02 Jan '26 UPI-Debit-999900001111-SOME MERCHA
        NT NAME-ABCD0EFGH11-somevpa@bank-Paid V
        ia Elements
        2026010212345678 -₹5,000 ₹11,001.23
        03 Jan '26 Auto save to Daily saver atom 444455557 -₹100 ₹10,901.23
        03 Jan '26 Round ups 444455558 -₹18.2 ₹10,883.03
        04 Jan '26 UPI-Debit-999900002222-OTHER SHOP-WXYZ0AB1234-shop@upi-123456 2026010412345679 -₹560.9 ₹10,322.13
        Generated on 31 Jan '26
        Need help? Contact our support team at help@slice.bank.in or +91-0000000000 slice small finance bank
    """.trimIndent()

    @Test
    fun `handles slice statements only`() {
        assertTrue(parser.canHandle(statement))
        assertFalse(parser.canHandle("Paid to Somewhere UPI transaction ID 123 google pay"))
        assertFalse(parser.canHandle("28 Nov 2026\nPaid to Someone\nslice small finance bank 1234\nDone via Navi"))
    }

    @Test
    fun `parses rows pot transfers multiline upi and skips summary`() {
        val txns = parser.parse(statement)
        assertEquals(6, txns.size)

        assertEquals(BigDecimal("1.23"), txns[0].amount)
        assertEquals(TransactionType.INCOME, txns[0].type)
        assertEquals("5678", txns[0].accountLast4)
        assertEquals("Slice", txns[0].bankName)
        assertEquals(1767335400000L, txns[0].timestamp)

        assertEquals(TransactionType.TRANSFER, txns[1].type)
        assertEquals("Holiday fund", txns[1].merchant)
        assertEquals(TransactionType.TRANSFER, txns[3].type)
        assertEquals("Daily saver", txns[3].merchant)
        assertEquals(TransactionType.TRANSFER, txns[4].type)

        assertEquals("SOME MERCHA NT NAME", txns[2].merchant)
        assertEquals("2026010212345678", txns[2].reference)
        assertEquals("OTHER SHOP", txns[5].merchant)
        assertNull(txns.firstOrNull { it.smsBody.contains("Opening balance") })
    }

    @Test
    fun `transaction straddling a page boundary is not dropped`() {
        val straddling = """
            A/C number 999900005678
            DATE DETAILS REF NO. AMOUNT BALANCE
            05 Jan '26 UPI-Debit-999900004444-SPLIT ACROSS
            Generated on 31 Jan '26
            Need help? Contact our support team at help@slice.bank.in or +91-0000000000 slice small finance bank
            01 Jan '26 - 31 Jan '26
            2/2
            DATE DETAILS REF NO. AMOUNT BALANCE
            PAGES SHOP-WXYZ0AB1234-y@upi-2
            2026010512345681 -₹300 ₹9,501.23
        """.trimIndent()
        val txns = parser.parse(straddling)
        assertEquals(1, txns.size)
        assertEquals("SPLIT ACROSS PAGES SHOP", txns[0].merchant)
        assertEquals(BigDecimal("300"), txns[0].amount)
    }
}
