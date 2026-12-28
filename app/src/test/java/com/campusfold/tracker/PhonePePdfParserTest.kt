package com.campusfold.tracker

import com.campusfold.tracker.statement.PhonePePdfParser
import com.pennywiseai.parser.core.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

class PhonePePdfParserTest {

    private val parser = PhonePePdfParser()
    private val ist = TimeZone.getTimeZone("Asia/Kolkata")
    private val dateFormat = SimpleDateFormat("MMM dd, yyyy", Locale.ENGLISH).apply {
        timeZone = ist
    }

    private fun epochForIstDate(text: String): Long = dateFormat.parse(text)!!.time

    @Test
    fun `detects PhonePe statements only`() {
        assertTrue(parser.canHandle("PhonePe Transaction Statement\nDEBIT ₹250.00"))
        assertTrue(parser.canHandle("Phone Pe Statement"))
        assertFalse(parser.canHandle("Google Pay Statement\nUPI Transaction ID: 123"))
    }

    @Test
    fun `anchored amount extraction ignores Rs or R character class garbage and keeps real amount`() {
        val text = """
            PhonePe Transaction Statement
            DEBIT ₹1,250.50
            Paid to R. S. Electronics
            Transaction ID: T250115123456
            Jan 15, 2025

            CREDIT Rs. 2,500
            Received from S. R. Sharma
            UTR No: 501234567890
            Jan 16, 2025
        """.trimIndent()

        val txs = parser.parse(text)
        assertEquals(2, txs.size)

        assertEquals(BigDecimal("1250.50"), txs[0].amount)
        assertEquals(TransactionType.EXPENSE, txs[0].type)
        assertEquals("R. S. Electronics", txs[0].merchant)
        assertEquals("T250115123456", txs[0].reference)
        assertEquals(epochForIstDate("Jan 15, 2025"), txs[0].timestamp)

        assertEquals(BigDecimal("2500"), txs[1].amount)
        assertEquals(TransactionType.INCOME, txs[1].type)
        assertEquals("S. R. Sharma", txs[1].merchant)
        assertEquals("501234567890", txs[1].reference)
        assertEquals(epochForIstDate("Jan 16, 2025"), txs[1].timestamp)
    }

    @Test
    fun `merchant extraction does not drop names starting with R, s, or dots when Paid to prefix is absent`() {
        val text = """
            PhonePe Statement
            DEBIT
            R. S. Book Depot
            ₹350.00
            Transaction ID: T250118000111
            18 Jan, 2025

            CREDIT
            ₹400.00
            S. K. Traders
            UTR No: 998877665544
            19 Jan, 2025
        """.trimIndent()

        val txs = parser.parse(text)
        assertEquals(2, txs.size)
        // Line 2 is merchant name "R. S. Book Depot" — must NOT be rejected by old [₹Rs.\d,]+ bug
        assertEquals("R. S. Book Depot", txs[0].merchant)
        assertEquals(BigDecimal("350.00"), txs[0].amount)
        // Line 2 is "₹400.00" — genuine amount line, must NOT be misread as merchant name
        assertEquals(null, txs[1].merchant)
        assertEquals(BigDecimal("400.00"), txs[1].amount)
    }

    @Test
    fun `skips blocks with unparseable timestamps instead of stamping System currentTimeMillis`() {
        val text = """
            PhonePe Transaction Statement
            DEBIT ₹500.00
            Paid to Valid Cafe
            Transaction ID: T250201111111
            Feb 01, 2025

            DEBIT ₹999.00
            Paid to Missing Date Shop
            Transaction ID: T250201222222
            Date: Not-A-Date

            CREDIT ₹750.00
            Received from No Date At All
            Transaction ID: T250201333333
        """.trimIndent()

        val txs = parser.parse(text)
        assertEquals(1, txs.size)
        assertEquals("Valid Cafe", txs[0].merchant)
        assertEquals(epochForIstDate("Feb 01, 2025"), txs[0].timestamp)
    }
}
