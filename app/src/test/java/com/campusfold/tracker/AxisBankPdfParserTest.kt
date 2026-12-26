package com.campusfold.tracker

import com.campusfold.tracker.statement.AxisBankPdfParser
import com.campusfold.tracker.statement.ParsedTransactionAdapter
import com.campusfold.tracker.statement.PdfParserFactory
import com.pennywiseai.parser.core.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class AxisBankPdfParserTest {

    private val parser = AxisBankPdfParser()
    private val ist = ZoneId.of("Asia/Kolkata")

    private fun dateOf(millis: Long): LocalDate =
        Instant.ofEpochMilli(millis).atZone(ist).toLocalDate()

    @Test
    fun acceptsSavingsPdfEvenWhenSecurityFooterMentionsCreditCard() {
        val pdfText = """
            AXIS BANK LTD
            Statement of Axis Account No : XXXXXXXXXXXX2003
            From : 01-10-2026 To : 31-10-2026
            S.No.  Tran Date   Particulars                                   Debit      Credit     Balance       Init. Br
            1      01-Oct-26   UPI/P2M/666113532290/METRO SUPERMARKET        350.00                10,000.00     KOTHRUD PUNE
            2      03-Oct-26   UPI/P2A/888112233445/JORDAN LEE/HDFC/Sent                1,500.00   11,500.00     CHENNAI MAIN

            Important Security Notice:
            Never share your OTP, Debit Card or Credit Card No, CVV, or Internet Banking password with anyone.
            For Credit Card queries call 1860-419-5555.
        """.trimIndent()

        assertTrue(parser.canHandle(pdfText))
        assertTrue(PdfParserFactory.getParser(pdfText) is AxisBankPdfParser)

        val txns = parser.parse(pdfText)
        assertEquals(2, txns.size)

        assertEquals(BigDecimal("350.00"), txns[0].amount)
        assertEquals(TransactionType.EXPENSE, txns[0].type)
        assertEquals("METRO SUPERMARKET", txns[0].merchant)
        assertEquals("666113532290", txns[0].reference)
        assertEquals("2003", txns[0].accountLast4)
        assertEquals("Axis Bank", txns[0].bankName)
        assertEquals(LocalDate.of(2026, 10, 1), dateOf(txns[0].timestamp))

        assertEquals(BigDecimal("1500.00"), txns[1].amount)
        assertEquals(TransactionType.INCOME, txns[1].type)
        assertEquals("JORDAN LEE", txns[1].merchant)
        assertEquals("888112233445", txns[1].reference)
        assertEquals(BigDecimal("11500.00"), txns[1].balance)
    }

    @Test
    fun rejectsCreditCardOnlyStatementWithoutSavingsMarkers() {
        val ccPdf = """
            AXIS BANK
            Credit Card Statement
            Card Number: 4514 XXXX XXXX 9876
            Total Payment Due: Rs. 8,349.50
            Minimum Payment Due: Rs. 420.00
            EDGE REWARDS Summary
        """.trimIndent()

        assertFalse(parser.canHandle(ccPdf))
    }

    @Test
    fun parsesWrappedUpiNarrationValueDateAndNumericBranchCode() {
        val pdfText = """
            AXIS BANK
            Statement of Account No : 9180100123452003
            Tran Date   Value Date  Particulars                                Amount      Balance        Init. Br
            05-10-2026  05-10-2026  UPI/P2M/666113532290/FRESH
                                    SUPERMARKET BANGALORE                      19.99 DR    12,345.67 CR   214
            08/10/2026  08/10/2026  NEFT/N987654321/ACME STIPEND               25,000.00 CR 37,345.67 CR  214
            10 MMM 2026             INVALID
            10 Oct 2026             POS 445566778899 COFFEE DAY                250.50 DR   37,095.17 CR   214
        """.trimIndent()

        val txns = parser.parse(pdfText)
        assertEquals(3, txns.size)

        assertEquals("2003", txns[0].accountLast4)
        assertEquals(BigDecimal("19.99"), txns[0].amount)
        assertEquals(TransactionType.EXPENSE, txns[0].type)
        assertEquals("FRESH SUPERMARKET BANGALORE", txns[0].merchant)
        assertEquals("666113532290", txns[0].reference)

        assertEquals(BigDecimal("25000.00"), txns[1].amount)
        assertEquals(TransactionType.INCOME, txns[1].type)
        assertEquals("ACME STIPEND", txns[1].merchant)
        assertEquals("N987654321", txns[1].reference)

        assertEquals(BigDecimal("250.50"), txns[2].amount)
        assertEquals(TransactionType.EXPENSE, txns[2].type)
        assertEquals("445566778899", txns[2].reference)

        // Verify exact paise conversion via ParsedTransactionAdapter
        val adapted = ParsedTransactionAdapter.toParsedStatement(txns)
        assertEquals(1999L, adapted.rows[0].amountPaise)
        assertEquals(2500000L, adapted.rows[1].amountPaise)
        assertEquals(3709517L, adapted.closingBalancePaise)
        assertNotNull(adapted.rows[0].rowFingerprint)
    }

    @Test
    fun infersDirectionFromRunningBalanceInChronologicalOrder() {
        val pdfText = """
            AXIS BANK
            Statement of Axis Account No : XXXXXXXXXXXX7788
            Tran Date  Particulars                 Amount       Balance      Init. Br
            01-10-2026 OPENING BALANCE                          10,000.00    214
            02-10-2026 MISC TRANSFER A             250.00       9,750.00     MUMBAI MAIN
            03-10-2026 MISC TRANSFER B             1,000.00     10,750.00    MUMBAI MAIN
        """.trimIndent()

        val txns = parser.parse(pdfText)
        assertEquals(2, txns.size)
        assertEquals(TransactionType.EXPENSE, txns[0].type)
        assertEquals(TransactionType.INCOME, txns[1].type)
        assertEquals(BigDecimal("10750.00"), txns[1].balance)
    }

    @Test
    fun infersDirectionFromRunningBalanceInReverseChronologicalOrder() {
        val pdfText = """
            AXIS BANK
            Statement of Axis Account No : XXXXXXXXXXXX4455
            Tran Date  Particulars                 Amount       Balance      Init. Br
            05-10-2026 MISC TRANSFER B             1,000.00     10,750.00    DELHI
            02-10-2026 MISC TRANSFER A             250.00       9,750.00     DELHI
            01-10-2026 OPENING BALANCE                          10,000.00    DELHI
        """.trimIndent()

        val txns = parser.parse(pdfText)
        assertEquals(2, txns.size)
        assertEquals(TransactionType.INCOME, txns[0].type)
        assertEquals(TransactionType.EXPENSE, txns[1].type)

        val adapted = ParsedTransactionAdapter.toParsedStatement(txns)
        assertEquals(1075000L, adapted.closingBalancePaise)
    }
}
