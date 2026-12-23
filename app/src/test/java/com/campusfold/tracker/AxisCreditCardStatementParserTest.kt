package com.campusfold.tracker

import com.campusfold.tracker.data.entity.TransactionType
import com.campusfold.tracker.parser.model.Direction
import com.campusfold.tracker.statement.AxisCreditCardStatementParser
import com.campusfold.tracker.statement.AxisSavingsStatementParser
import com.campusfold.tracker.statement.CsvTokenizer
import com.campusfold.tracker.statement.StatementParserRegistry
import com.campusfold.tracker.statement.StatementType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AxisCreditCardStatementParserTest {

    @Test
    fun parsesAxisCreditCardCsvWithSpendRefundAndBillPayment() {
        val csv = """
            AXIS BANK Credit Card Statement
            Card No : XXXX XXXX XXXX 1234
            Statement Period : 15-09-2026 to 14-10-2026
            Statement Date : 14-10-2026
            Total Payment Due : INR 12,450.75

            Date,Transaction Details,Merchant Category,Amount (INR),Debit/Credit
            18-09-2026,SWIGGY BANGALORE,FOOD,450.50,Dr
            20-09-2026,AMAZON REFUND,SHOPPING,300.00,Cr
            25-09-2026,BBPS PAYMENT RECEIVED THANK YOU,PAYMENT,10000.00,Cr
            01-10-2026,LAPTOP EMI 03/06,ELECTRONICS,5250.25,Dr
        """.trimIndent()

        val rows = CsvTokenizer.parse(csv)
        val rawLines = csv.lines()
        assertTrue(AxisCreditCardStatementParser.canParseCsv(rawLines))
        assertFalse(AxisSavingsStatementParser.canParseCsv(rawLines))

        val parsed = StatementParserRegistry.parseCsv(rows, rawLines)
        assertNotNull(parsed)
        parsed!!

        assertEquals("Axis Bank", parsed.bankName)
        assertEquals(StatementType.CREDIT_CARD, parsed.statementType)
        assertEquals("1234", parsed.accountLast4)
        assertEquals(1245075L, parsed.closingBalancePaise)
        assertEquals(4, parsed.rows.size)

        val spend = parsed.rows[0]
        assertEquals(45050L, spend.amountPaise)
        assertEquals(Direction.DEBIT, spend.direction)
        assertEquals(TransactionType.EXPENSE, spend.suggestedType)

        val refund = parsed.rows[1]
        assertEquals(30000L, refund.amountPaise)
        assertEquals(Direction.CREDIT, refund.direction)
        assertEquals(TransactionType.REFUND, refund.suggestedType)

        val payment = parsed.rows[2]
        assertEquals(1000000L, payment.amountPaise)
        assertEquals(Direction.CREDIT, payment.direction)
        assertEquals(TransactionType.CC_BILL_TRANSFER, payment.suggestedType)

        val emi = parsed.rows[3]
        assertEquals(525025L, emi.amountPaise)
        assertEquals(Direction.DEBIT, emi.direction)
        assertEquals(TransactionType.EMI, emi.suggestedType)
    }

    @Test
    fun parsesAxisCreditCardPdfTextAndIgnoresRewardsAndGstFooters() {
        val pdfText = """
            AXIS BANK
            Credit Card Statement
            Card Number: 4514 XXXX XXXX 9876
            Statement Period: 16/09/2026 to 15/10/2026
            Statement Date: 15/10/2026
            Total Payment Due: Rs. 8,349.50
            Minimum Payment Due: Rs. 420.00

            DATE        TRANSACTION DETAILS                 MERCHANT CATEGORY      AMOUNT (INR)
            18/09/2026  ZOMATO ONLINE ORDER                 DINING                   649.50 Dr
            21/09/2026  CRED PAYMENT RECEIVED               PAYMENT                5,000.00 Cr
            24/09/2026  FLIPKART CASHBACK                   SHOPPING                 150.00 Cr
            29/09/2026  UBER INDIA SYSTEMS                  TRANSPORT                299.00 Dr

            EDGE REWARDS
            Points Earned: 450
            15/10/2026  Points Redeemed Adjustment                                  100.00 Cr
            GST Summary
            CGST @ 9% + SGST @ 9%
        """.trimIndent()

        assertTrue(AxisCreditCardStatementParser.canParsePdfText(pdfText))
        assertFalse(AxisSavingsStatementParser.canParsePdfText(pdfText))

        val parsed = StatementParserRegistry.parsePdfText(pdfText)
        assertNotNull(parsed)
        parsed!!

        assertEquals(StatementType.CREDIT_CARD, parsed.statementType)
        assertEquals("9876", parsed.accountLast4)
        assertEquals(834950L, parsed.closingBalancePaise)
        assertEquals(4, parsed.rows.size)

        assertEquals(64950L, parsed.rows[0].amountPaise)
        assertEquals(Direction.DEBIT, parsed.rows[0].direction)
        assertEquals(TransactionType.EXPENSE, parsed.rows[0].suggestedType)

        assertEquals(500000L, parsed.rows[1].amountPaise)
        assertEquals(Direction.CREDIT, parsed.rows[1].direction)
        assertEquals(TransactionType.CC_BILL_TRANSFER, parsed.rows[1].suggestedType)

        assertEquals(15000L, parsed.rows[2].amountPaise)
        assertEquals(Direction.CREDIT, parsed.rows[2].direction)
        assertEquals(TransactionType.REFUND, parsed.rows[2].suggestedType)

        assertEquals(29900L, parsed.rows[3].amountPaise)
        assertEquals(Direction.DEBIT, parsed.rows[3].direction)
        assertEquals(TransactionType.EXPENSE, parsed.rows[3].suggestedType)
    }

    @Test
    fun creditCardCsvWithInlineCrSuffixInAmountColumn() {
        val csv = """
            Axis Bank Credit Card
            Card No : XXXX XXXX XXXX 5555
            Date,Transaction Details,Merchant Category,Amount (INR)
            01/10/2026,NETFLIX.COM,ENTERTAINMENT,649.00
            03/10/2026,NETFLIX REFUND,ENTERTAINMENT,649.00 Cr
            05/10/2026,NEFT PAYMENT RECEIVED,PAYMENT,2,000.00 Cr
        """.trimIndent()

        // Use quoted value for comma inside amount
        val cleanCsv = csv.replace("2,000.00 Cr", "\"2,000.00 Cr\"")
        val parsed = StatementParserRegistry.parseCsv(CsvTokenizer.parse(cleanCsv), cleanCsv.lines())
        assertNotNull(parsed)
        assertEquals(3, parsed!!.rows.size)
        assertEquals(Direction.DEBIT, parsed.rows[0].direction)
        assertEquals(Direction.CREDIT, parsed.rows[1].direction)
        assertEquals(TransactionType.REFUND, parsed.rows[1].suggestedType)
        assertEquals(Direction.CREDIT, parsed.rows[2].direction)
        assertEquals(TransactionType.CC_BILL_TRANSFER, parsed.rows[2].suggestedType)
        assertEquals(200000L, parsed.rows[2].amountPaise)
    }
}
