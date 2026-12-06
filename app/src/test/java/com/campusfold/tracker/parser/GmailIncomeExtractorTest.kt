package com.campusfold.tracker.parser

import com.campusfold.tracker.data.entity.TransactionType
import com.campusfold.tracker.parser.model.Direction
import com.campusfold.tracker.parser.model.ExtractionResult
import com.campusfold.tracker.parser.model.MessageSource
import com.campusfold.tracker.parser.model.RawMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GmailIncomeExtractorTest {

    @Test
    fun `hdfc html salary credit email is parsed as INCOME not EXPENSE`() {
        val raw = RawMessage(
            source = MessageSource.EMAIL,
            sender = "alerts@hdfcbank.net",
            subject = "Rs. 64,500.00 credited to your HDFC Bank A/c XX4821",
            body = """
                <html><body>
                <p>Dear Customer,</p>
                <p>Rs. 64,500.00 has been credited to your Account XX4821 on 06-12-2026 by NEFT from ACME LABS.</p>
                <p>Make UPI spends rewarding. Charges may apply if not initiated by you.</p>
                </body></html>
            """.trimIndent(),
            timestamp = 1796540000000L,
            sourceId = "msg_1"
        )

        val result = MessageExtractor.extract(raw)
        assertTrue("Expected Transaction result, got $result", result is ExtractionResult.Transaction)
        val tx = (result as ExtractionResult.Transaction).transaction
        assertEquals(Direction.CREDIT, tx.direction)
        assertEquals(TransactionType.INCOME, tx.type)
        assertEquals(6450000L, tx.amountPaise)
    }

    @Test
    fun `icici credit email with generic body uses subject credit signal`() {
        val raw = RawMessage(
            source = MessageSource.EMAIL,
            sender = "credit_alerts@icicibank.com",
            subject = "INR 12,000.00 credited to your ICICI Bank Account XX1104",
            body = "<p>Dear Customer, Transaction of INR 12,000.00 on Account XX1104 from RAHUL SHARMA is successful.</p>",
            timestamp = 1796540000000L,
            sourceId = "msg_2"
        )

        val result = MessageExtractor.extract(raw)
        assertTrue("Expected Transaction result, got $result", result is ExtractionResult.Transaction)
        val tx = (result as ExtractionResult.Transaction).transaction
        assertEquals(Direction.CREDIT, tx.direction)
        assertEquals(TransactionType.INCOME, tx.type)
        assertEquals(1200000L, tx.amountPaise)
    }

    @Test
    fun `axis bank debit email is still parsed as EXPENSE`() {
        val raw = RawMessage(
            source = MessageSource.EMAIL,
            sender = "alerts@axisbank.com",
            subject = "INR 492.00 was debited from your Axis Bank A/c",
            body = "<p>Amount Debited: INR 492.00</p><p>Account Number: XX2003</p><p>Transaction Info: UPI/P2M/666113532290/UBER</p>",
            timestamp = 1796540000000L,
            sourceId = "msg_3"
        )

        val result = MessageExtractor.extract(raw)
        assertTrue("Expected Transaction result, got $result", result is ExtractionResult.Transaction)
        val tx = (result as ExtractionResult.Transaction).transaction
        assertEquals(Direction.DEBIT, tx.direction)
        assertEquals(TransactionType.EXPENSE, tx.type)
        assertEquals(49200L, tx.amountPaise)
    }
}
