/*
 * Ported and adapted from sarim2000/pennywiseai-tracker (AGPL-3.0).
 */
package com.campusfold.tracker

import com.campusfold.tracker.statement.PaytmPdfParser
import com.pennywiseai.parser.core.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

class PaytmPdfParserTest {

    private val parser = PaytmPdfParser()
    private val ist = TimeZone.getTimeZone("Asia/Kolkata")
    private val dateFormat = SimpleDateFormat("dd MMM yyyy hh:mm a", Locale.ENGLISH).apply {
        timeZone = ist
    }

    private fun epochForIstDate(text: String): Long = dateFormat.parse(text)!!.time

    private val statementText = """
        Page  of 1 3
        For any queries,
        Contact Us
        SAMPLE USER
        9876543210, null
        Paytm Statement for
        18 JUL'25 - 17 JUL'26
        Total Money Paid
        - Rs.10,500.77
        Passbook Payments History
        17 Jul
        8:24 PM
        Money sent to Alice Smith
         UPI ID: alicesmith@okbank  on
        UPI Ref No: 310000000001
        Note: Badminton
        26th July meetup
         Tag:
        # Money Transfer
        State Bank
        Of India - 17
        - Rs.220
        14 Jul
        3:59 PM
        Money sent to Ramesh Chandrakant
        Patil
        UPI ID: 9876500001@kotak
        UPI Ref No: 610000000003
         Tag:
        # Money Transfer
        State Bank
        Of India - 17
        - Rs.300
        30 Jun
        2:28 AM
        Money unblocked for Sample Jewels Limited IPO
        UPI Ref No: 654000000004
        State Bank
        Of India - 17
        Rs.13,800
        28 Jun
        9:08 AM
        Money sent to Bob Kumar
         UPI ID: bobkumar@okbank  on
        UPI Ref No: 609000000005
        Note: Badminton
        28 Jun
         Tag:
        # Money Transfer
        State Bank
        Of India - 17
        - Rs.186
        20 Jul
        6:30 PM
        Received from Sample Labs Pvt Ltd
        UPI ID: refunds.samplelabs@axisbank
        UPI Ref No: 559000000010
        State Bank
        Of India - 17
        + Rs.200
        12 Jun
        8:54 AM
        Money sent to Ravi Verma  Tag: State Bank - Rs.2,187
        UPI ID: 9876500002@ibl  on
        UPI Ref No: 208000000011
        # Food Of India - 17
    """.trimIndent()

    @Test
    fun `detects Paytm statements only`() {
        assertTrue(parser.canHandle(statementText))
        assertFalse(parser.canHandle("Google Pay Statement\nUPI Transaction ID: 123"))
    }

    @Test
    fun `parses transactions skips mandates wraps merchants and infers year boundary`() {
        val txs = parser.parse(statementText)
        assertEquals(5, txs.size)
        assertTrue(txs.none { it.amount == BigDecimal("13800") })

        assertEquals("Alice Smith", txs[0].merchant)
        assertEquals(TransactionType.EXPENSE, txs[0].type)
        assertEquals(BigDecimal("220"), txs[0].amount)
        assertEquals("310000000001", txs[0].reference)
        assertEquals("State Bank Of India", txs[0].bankName)
        assertEquals("17", txs[0].accountLast4)
        assertEquals(epochForIstDate("17 Jul 2026 08:24 PM"), txs[0].timestamp)

        assertEquals("Ramesh Chandrakant Patil", txs[1].merchant)
        assertEquals("Bob Kumar", txs[2].merchant)
        assertEquals(epochForIstDate("28 Jun 2026 09:08 AM"), txs[2].timestamp)

        assertEquals("Sample Labs Pvt Ltd", txs[3].merchant)
        assertEquals(TransactionType.INCOME, txs[3].type)
        assertEquals(epochForIstDate("20 Jul 2025 06:30 PM"), txs[3].timestamp)

        assertEquals("Ravi Verma", txs[4].merchant)
        assertEquals(BigDecimal("2187"), txs[4].amount)
        assertEquals("17", txs[4].accountLast4)
        assertNotNull(txs[4].bankName)
        assertTrue(txs.all { it.sender == "Paytm PDF" })
    }
}
