/*
 * Ported and adapted from sarim2000/pennywiseai-tracker (AGPL-3.0).
 */
package com.campusfold.tracker

import com.campusfold.tracker.statement.GPayPdfParser
import com.pennywiseai.parser.core.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

class GPayPdfParserTest {

    private val parser = GPayPdfParser()
    private val ist = TimeZone.getTimeZone("Asia/Kolkata")
    private val dateFormat = SimpleDateFormat("dd MMM, yyyy hh:mm a", Locale.ENGLISH).apply {
        timeZone = ist
    }

    private fun epochForIstDate(text: String): Long = dateFormat.parse(text)!!.time

    private val statementText = """
        Google Pay Statement
        01 Sep,
        2025
        03:02 PM
        Paid to Starbucks
        ₹450
        UPI Transaction ID: 123456789012
        Paid by HDFC Bank 1234
        02 Sep,
        2025
        11:30 AM
        Received from Alice
        ₹2,000
        UPI Transaction ID: 223456789012
        Paid to HDFC Bank 1234
        03 Sep,
        2025
        07:45 PM
        Paid to Amazon
        ₹1,250.50
        UPI Transaction ID: 323456789012
        Paid by HDFC Bank 1234
    """.trimIndent()

    private val tableLayoutStatementText = """
        Transaction statement
        Date & time               Transaction details                                      Amount

        15 Oct, 2025              Paid to SAMPLE MERCHANT A                               ₹12.34
        11:08 AM                  UPI Transaction ID: 123456789012
                                       Paid by Example Bank 1234

        16 Oct, 2025              Received from SAMPLE SENDER                            ₹567.89
        09:41 AM                  UPI Transaction ID: 223456789012
                                       Paid to Example Bank 1234

        16 Oct, 2025              Paid to SAMPLE MERCHANT B                                ₹42.00
        11:13 AM                  UPI Transaction ID: 323456789012
                                       Paid by Example Bank 1234
    """.trimIndent()

    @Test
    fun `parser handles the fixture`() {
        assertTrue(parser.canHandle(statementText))
    }

    @Test
    fun `parses all three transactions with correct timestamps and fields`() {
        val txs = parser.parse(statementText)
        assertEquals(3, txs.size)

        assertEquals(epochForIstDate("01 Sep, 2025 03:02 PM"), txs[0].timestamp)
        assertEquals(epochForIstDate("02 Sep, 2025 11:30 AM"), txs[1].timestamp)
        assertEquals(epochForIstDate("03 Sep, 2025 07:45 PM"), txs[2].timestamp)
        assertNotEquals(txs[2].timestamp, txs[1].timestamp)

        assertEquals("Starbucks", txs[0].merchant)
        assertEquals(TransactionType.EXPENSE, txs[0].type)
        assertEquals(BigDecimal("450"), txs[0].amount)
        assertEquals("1234", txs[0].accountLast4)

        assertEquals("Alice", txs[1].merchant)
        assertEquals(TransactionType.INCOME, txs[1].type)
        assertEquals(BigDecimal("2000"), txs[1].amount)

        assertEquals("Amazon", txs[2].merchant)
        assertEquals(TransactionType.EXPENSE, txs[2].type)
        assertEquals(BigDecimal("1250.50"), txs[2].amount)
    }

    @Test
    fun `parses table layout extracted from Google Pay PDF`() {
        val txs = parser.parse(tableLayoutStatementText)
        assertEquals(3, txs.size)
        assertEquals("SAMPLE MERCHANT A", txs[0].merchant)
        assertEquals(BigDecimal("12.34"), txs[0].amount)
        assertEquals("123456789012", txs[0].reference)
        assertEquals("SAMPLE SENDER", txs[1].merchant)
        assertEquals(TransactionType.INCOME, txs[1].type)
        assertEquals("SAMPLE MERCHANT B", txs[2].merchant)
    }

    private fun assertIssue1100Fixture(name: String) {
        val text = javaClass.getResource("/statements/$name")!!.readText()
        assertTrue(parser.canHandle(text))
        val txs = parser.parse(text)
        assertEquals(8, txs.size)
        assertEquals(
            listOf(
                "SAMPLE CAFE", "Google Pay rewards", "SAMPLE GROCERY", "SAMPLE FRIEND",
                "CARD SHOP 2024", "SAMPLE PHARMACY", "SAMPLE FRIEND", "BANK CAFE 1234"
            ),
            txs.map { it.merchant }
        )
        assertEquals(
            listOf("500", "2", "1250.50", "3000", "99", "245.75", "150", "80").map(::BigDecimal),
            txs.map { it.amount }
        )
        assertEquals((1..8).map { "10000000000$it" }, txs.map { it.reference })
        txs.forEach {
            assertEquals("1234", it.accountLast4)
            assertEquals("State Bank of India", it.bankName)
        }
    }

    @Test
    fun `issue 1100 - cell-ordered statement`() = assertIssue1100Fixture("gpay_statement_cells.txt")

    @Test
    fun `issue 1100 - row-per-line statement`() = assertIssue1100Fixture("gpay_statement_rows.txt")
}
