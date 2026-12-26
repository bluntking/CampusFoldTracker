/*
 * Ported and adapted from sarim2000/pennywiseai-tracker (AGPL-3.0).
 */
package com.campusfold.tracker

import com.campusfold.tracker.statement.IciciBankPdfParser
import com.pennywiseai.parser.core.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class IciciBankPdfParserTest {

    private val parser = IciciBankPdfParser()
    private val statement = "ICICI Bank Limited\nStatement of Transactions\n" +
        javaClass.getResource("/statements/icici_savings_sample.txt")!!.readText()
    private val parsed by lazy { parser.parse(statement) }

    private fun dateOf(millis: Long): LocalDate =
        Instant.ofEpochMilli(millis).atZone(ZoneId.of("Asia/Kolkata")).toLocalDate()

    @Test
    fun `recognises ICICI statements only`() {
        assertTrue(parser.canHandle(statement))
        assertFalse(parser.canHandle("Google Pay transaction statement"))
    }

    @Test
    fun `every row is found with direction from running balance`() {
        assertEquals(23, parsed.size)
        assertEquals(BigDecimal("100.00"), parsed.first().amount)
        assertEquals(LocalDate.of(2025, 10, 17), dateOf(parsed.first().timestamp))
        assertEquals(BigDecimal("10.00"), parsed.last().amount)
        assertEquals(LocalDate.of(2025, 10, 25), dateOf(parsed.last().timestamp))

        val interest = parsed.first { it.amount == BigDecimal("600.00") }
        assertEquals(TransactionType.INCOME, interest.type)
        assertEquals("Interest", interest.merchant)
        assertEquals(20, parsed.count { it.type == TransactionType.EXPENSE })
        assertEquals(3, parsed.count { it.type == TransactionType.INCOME })
    }

    @Test
    fun `merchant comes from UPI, card and VSI particulars`() {
        assertEquals("MERCHANT 13", parsed[0].merchant)
        assertEquals("MERCHANT 01", parsed[1].merchant)
        assertEquals("MERCHANT 07", parsed[7].merchant)
        assertEquals("MERCHANT 11", parsed[11].merchant)
        assertEquals("MERCHANT 16", parsed[21].merchant)
    }

    @Test
    fun `opening balance settles first row direction`() {
        val withOpening = statement.replace(
            "VIN/MERCHANT 13\n17-10-2025",
            "B/F 1,25,100.00\nVIN/MERCHANT 13\n17-10-2025"
        )
        assertEquals(TransactionType.EXPENSE, parser.parse(withOpening).first().type)
    }

    @Test
    fun `identical rows on different dates get different duplicate hashes`() {
        val text = """
            ICICI Bank Limited
            DATE
            PARTICULARS
            DEPOSITS
            WITHDRAWALS
            BALANCE
            Int on FD/RD XXX1406 Tds:0.Int:600 and
            25-10-2025
            600.00
            1,00,600.00
            Int on FD/RD XXX1406 Tds:0.Int:600 and
            25-11-2025
            600.00
            1,01,200.00
        """.trimIndent()
        val rows = parser.parse(text)
        assertEquals(2, rows.size)
        assertTrue(rows.all { it.type == TransactionType.INCOME })
        assertTrue(rows[0].generateTransactionId() != rows[1].generateTransactionId())
    }
}
