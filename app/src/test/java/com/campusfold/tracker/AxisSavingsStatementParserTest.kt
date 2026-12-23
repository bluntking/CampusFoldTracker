package com.campusfold.tracker

import com.campusfold.tracker.data.entity.TransactionType
import com.campusfold.tracker.parser.model.Direction
import com.campusfold.tracker.statement.AxisSavingsStatementParser
import com.campusfold.tracker.statement.CsvTokenizer
import com.campusfold.tracker.statement.StatementNarrationHelper
import com.campusfold.tracker.statement.StatementParserRegistry
import com.campusfold.tracker.statement.StatementType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AxisSavingsStatementParserTest {

    @Test
    fun exactPaiseArithmeticViaBigDecimal() {
        assertEquals(1999L, StatementNarrationHelper.rupeesStrToPaise("19.99"))
        assertEquals(12345678L, StatementNarrationHelper.rupeesStrToPaise("1,23,456.78"))
        assertEquals(50000L, StatementNarrationHelper.rupeesStrToPaise("INR 500.00"))
        assertEquals(25050L, StatementNarrationHelper.rupeesStrToPaise("Rs. 250.50"))
        assertEquals(9995L, StatementNarrationHelper.rupeesStrToPaise("₹99.95"))
        assertEquals(-50000L, StatementNarrationHelper.rupeesStrToPaise("(500.00)"))
        assertEquals(-1234L, StatementNarrationHelper.rupeesStrToPaise("-12.34"))
        assertEquals(123456L, StatementNarrationHelper.rupeesStrToPaise("1,234.56 CR"))
        assertNull(StatementNarrationHelper.rupeesStrToPaise("-"))
    }

    @Test
    fun parsesAxisSavingsCsvWithPreambleAndExtractsAllFields() {
        val csv = """
            Name :- ALEX MORGAN
            Statement of Account No : XXXXXXXXXXXX2003
            Period : 01-10-2026 to 22-12-2026

            Tran Date,Value Date,CHQNO,Particulars,Debit,Credit,Balance,Init. Br
            01-10-2026,01-10-2026,-,OPENING BALANCE,,,,214
            02-10-2026,02-10-2026,-,UPI/P2M/666113532290/DD STORE/UPI/Axis,19.99,,123456.78,214
            05-10-2026,05-10-2026,-,UPI/P2A/218606473101/KAVYA KOH/KKBK/Sent,,1500.00,124956.78,214
            08-10-2026,08-10-2026,-,ATM-WDL/123456789/CAMPUS ATM,2000.00,,122956.78,214
            10-10-2026,10-10-2026,-,NEFT/N987654321/ACME STIPEND,,25000.00,147956.78,214
            12-10-2026,12-10-2026,-,UPI/P2M/555444333222/CRED CLUB/Axis,4000.00,,143956.78,214
            15-10-2026,15-10-2026,-,CLOSING BALANCE,,,143956.78,214
        """.trimIndent()

        val rows = CsvTokenizer.parse(csv)
        val rawLines = csv.lines()
        val parsed = StatementParserRegistry.parseCsv(rows, rawLines)
        assertNotNull(parsed)
        parsed!!

        assertEquals("Axis Bank", parsed.bankName)
        assertEquals(StatementType.SAVINGS, parsed.statementType)
        assertEquals("2003", parsed.accountLast4)
        assertNotNull(parsed.periodStartMillis)
        assertNotNull(parsed.periodEndMillis)
        assertEquals(5, parsed.rows.size)
        assertEquals(14395678L, parsed.closingBalancePaise)
        assertTrue(parsed.warnings.isEmpty())

        val r0 = parsed.rows[0]
        assertEquals(1999L, r0.amountPaise)
        assertEquals(Direction.DEBIT, r0.direction)
        assertEquals(TransactionType.EXPENSE, r0.suggestedType)
        assertEquals("666113532290", r0.reference)
        assertEquals("DD STORE", r0.merchantRaw)
        assertEquals(12345678L, r0.runningBalancePaise)
        assertTrue(r0.rowFingerprint.isNotBlank())

        val r1 = parsed.rows[1]
        assertEquals(150000L, r1.amountPaise)
        assertEquals(Direction.CREDIT, r1.direction)
        assertEquals(TransactionType.INCOME, r1.suggestedType)
        assertEquals("218606473101", r1.reference)
        assertEquals("KAVYA KOH", r1.merchantRaw)

        val r2 = parsed.rows[2]
        assertEquals(TransactionType.ATM, r2.suggestedType)
        assertEquals(200000L, r2.amountPaise)

        val r3 = parsed.rows[3]
        assertEquals(TransactionType.INCOME, r3.suggestedType)
        assertEquals("N987654321", r3.reference)
        assertEquals("ACME STIPEND", r3.merchantRaw)

        val r4 = parsed.rows[4]
        assertEquals(TransactionType.CC_BILL_TRANSFER, r4.suggestedType)
    }

    @Test
    fun parsesReverseChronologicalCsvAndPicksLatestClosingBalance() {
        val csv = """
            Statement of Account No : XXXXXXXXXXXX4455
            Tran Date,Particulars,Debit,Credit,Balance
            20-10-2026,UPI/P2M/111222333444/ZOMATO,300.00,,9700.00
            15-10-2026,UPI/P2M/555666777888/SWIGGY,200.00,,10000.00
        """.trimIndent()

        val parsed = AxisSavingsStatementParser.parseCsv(CsvTokenizer.parse(csv), csv.lines())
        assertNotNull(parsed)
        assertEquals(970000L, parsed!!.closingBalancePaise)
        assertEquals("4455", parsed.accountLast4)
    }

    @Test
    fun parsesAxisSavingsPdfTextWithWrappedLinesHeadersAndDrCr() {
        val pdfText = """
            AXIS BANK LTD
            Statement of Axis Account No : XXXXXXXXXXXX2003
            From : 01-10-2026 To : 31-10-2026
            Page 1 of 2

            Tran Date  Chq No  Particulars                                Amount      Balance     Init. Br
            01-10-2026         UPI/P2M/666113532290/METRO
                               SUPERMARKET BANGALORE                      350.00 DR   10,000.00 CR  214
            03-10-2026         UPI/P2A/888112233445/JORDAN LEE/
                               HDFC/Sent                                  1,500.00 CR 11,500.00 CR  214
            Page 2 of 2
            Tran Date  Chq No  Particulars                                Amount      Balance     Init. Br
            05-10-2026         POS 445566778899 COFFEE DAY
                               CAMPUS                                     19.99 DR    11,480.01 CR  214
            Closing Balance : INR 11,480.01 CR
            Unless the constituent notifies the bank immediately of any discrepancy...
        """.trimIndent()

        assertTrue(AxisSavingsStatementParser.canParsePdfText(pdfText))
        val parsed = StatementParserRegistry.parsePdfText(pdfText)
        assertNotNull(parsed)
        parsed!!

        assertEquals("2003", parsed.accountLast4)
        assertEquals(3, parsed.rows.size)
        assertEquals(1148001L, parsed.closingBalancePaise)

        assertEquals(35000L, parsed.rows[0].amountPaise)
        assertEquals(Direction.DEBIT, parsed.rows[0].direction)
        assertEquals("666113532290", parsed.rows[0].reference)
        assertEquals("METRO SUPERMARKET BANGALORE", parsed.rows[0].merchantRaw)

        assertEquals(150000L, parsed.rows[1].amountPaise)
        assertEquals(Direction.CREDIT, parsed.rows[1].direction)
        assertEquals("888112233445", parsed.rows[1].reference)
        assertEquals("JORDAN LEE", parsed.rows[1].merchantRaw)

        assertEquals(1999L, parsed.rows[2].amountPaise)
        assertEquals(Direction.DEBIT, parsed.rows[2].direction)
        assertEquals("445566778899", parsed.rows[2].reference)
    }

    @Test
    fun infersDirectionFromRunningBalanceDeltaWhenDrCrOmittedInPdf() {
        val pdfText = """
            AXIS BANK
            Statement of Axis Account No : XXXXXXXXXXXX7788
            Tran Date  Particulars                          Amount       Balance
            01-10-2026 OPENING BALANCE                                   10,000.00
            02-10-2026 MISC TRANSFER A                      250.00       9,750.00
            03-10-2026 MISC TRANSFER B                      1,000.00     10,750.00
        """.trimIndent()

        val parsed = AxisSavingsStatementParser.parsePdfText(pdfText)
        assertNotNull(parsed)
        assertEquals(2, parsed!!.rows.size)
        assertEquals(Direction.DEBIT, parsed.rows[0].direction)
        assertEquals(Direction.CREDIT, parsed.rows[1].direction)
        assertEquals(1075000L, parsed.closingBalancePaise)
    }

    @Test
    fun identicalRowsInSameStatementReceiveDistinctFingerprints() {
        val csv = """
            Statement of Account No : XXXXXXXXXXXX2003
            Tran Date,Particulars,Debit,Credit,Balance
            02-10-2026,CHAI TAPRI,20.00,,980.00
            02-10-2026,CHAI TAPRI,20.00,,960.00
        """.trimIndent()

        val parsed = AxisSavingsStatementParser.parseCsv(CsvTokenizer.parse(csv), csv.lines())!!
        assertEquals(2, parsed.rows.size)
        assertTrue(parsed.rows[0].rowFingerprint != parsed.rows[1].rowFingerprint)
    }
}
