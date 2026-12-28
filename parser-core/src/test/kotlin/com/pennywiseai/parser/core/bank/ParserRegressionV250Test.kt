package com.pennywiseai.parser.core.bank

import com.pennywiseai.parser.core.TransactionType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class ParserRegressionV250Test {

    private val timestamp = 1_750_000_000_000L

    @Test
    fun `PARSE-1 declined and failed messages are rejected while explicit reversal credits still parse`() {
        assertNull(
            HDFCBankParser().parse(
                "Rs. 1,250.00 debited from HDFC Bank A/c XX1234 was declined due to insufficient funds.",
                "AD-HDFCBK-S",
                timestamp
            ),
            "Declined HDFC message must be rejected"
        )
        assertNull(
            AxisBankParser().parse(
                "INR 500.00 debited from A/c no. XX1234 failed due to technical failure.",
                "AX-AXISBK-S",
                timestamp
            ),
            "Failed Axis message must be rejected"
        )
        assertNull(
            ICICIBankParser().parse(
                "Your ICICI Bank Credit Card XX1234 spent Rs. 999.00 at Amazon was unsuccessful and declined.",
                "VM-ICICIT-S",
                timestamp
            ),
            "Unsuccessful ICICI message must be rejected"
        )
        assertNull(
            DBSBankParser().parse(
                "Your DBS account no ********1234 debited with INR 450.00 was cancelled.",
                "JD-DBSBNK-S",
                timestamp
            ),
            "Cancelled DBS message must be rejected"
        )

        val reversalCredit = AxisBankParser().parse(
            "INR 450.00 reversed due to error has been credited back to your Axis Bank A/c XX1234.",
            "AX-AXISBK-S",
            timestamp
        )
        assertNotNull(reversalCredit, "Explicit reversal credit should still parse")
        assertEquals(BigDecimal("450.00"), reversalCredit!!.amount)
        assertEquals(TransactionType.INCOME, reversalCredit.type)

        val refundCredit = HDFCBankParser().parse(
            "Rs. 500.00 refunded on 10-04-2026 has been credited to your HDFC Bank A/c XX1234.",
            "AD-HDFCBK-S",
            timestamp
        )
        assertNotNull(refundCredit, "Refund credit should still parse")
        assertEquals(BigDecimal("500.00"), refundCredit!!.amount)
        assertEquals(TransactionType.INCOME, refundCredit.type)
    }

    @Test
    fun `PARSE-3 credit card refund and reversal messages return INCOME in Axis, Kotak, and SBI`() {
        val axisRefund = AxisBankParser().parse(
            "INR 1,299.00 refunded from Amazon Pay credited to Card no. XX5678. Avl Limit: INR 51299.00",
            "AX-AXISBK-S",
            timestamp
        )
        assertNotNull(axisRefund)
        assertEquals(TransactionType.INCOME, axisRefund!!.type)
        assertEquals(BigDecimal("1299.00"), axisRefund.amount)
        assertEquals("5678", axisRefund.accountLast4)

        val axisReversal = AxisBankParser().parse(
            "INR 500.00 reversed on Axis Bank Credit Card XX1234. Avl Lmt INR 25000.00",
            "AX-AXISBK-S",
            timestamp
        )
        assertNotNull(axisReversal)
        assertEquals(TransactionType.INCOME, axisReversal!!.type)

        val kotakRefund = KotakBankParser().parse(
            "INR 750.00 from Swiggy refunded to your Kotak Credit Card x5236. Avl limit INR 73733.02",
            "VM-KOTAKB-S",
            timestamp
        )
        assertNotNull(kotakRefund)
        assertEquals(TransactionType.INCOME, kotakRefund!!.type)
        assertEquals(BigDecimal("750.00"), kotakRefund.amount)
        assertEquals("Swiggy", kotakRefund.merchant)
        assertEquals("5236", kotakRefund.accountLast4)

        val kotakReversal = KotakBankParser().parse(
            "INR 320.00 reversed to your Kotak Credit Card x5236. Avl Lmt INR 74053.02",
            "VM-KOTAKB-S",
            timestamp
        )
        assertNotNull(kotakReversal)
        assertEquals(TransactionType.INCOME, kotakReversal!!.type)

        val sbiRefund = SBIBankParser().parse(
            "Rs.650.00 credited to your SBI Credit Card ending 4321 as refund at Amazon on 15/04/26. Your available limit is Rs.45,000.00.",
            "SBICRD",
            timestamp
        )
        assertNotNull(sbiRefund)
        assertEquals(TransactionType.INCOME, sbiRefund!!.type)
        assertEquals(BigDecimal("650.00"), sbiRefund.amount)
        assertEquals("4321", sbiRefund.accountLast4)

        val sbiReversal = SBIBankParser().parse(
            "Rs.300.00 reversed and credited to your card ending 4321 on SBI Credit Card. Your available limit is Rs.45,300.00.",
            "SBICRD",
            timestamp
        )
        assertNotNull(sbiReversal)
        assertEquals(TransactionType.INCOME, sbiReversal!!.type)
    }

    @Test
    fun `PARSE-4 word-boundary investment keywords do not false-match ordinary merchant names`() {
        val hdfc = HDFCBankParser()

        val falseMatchMerchants = listOf(
            "Sense Cafe",
            "Obsessive Audio",
            "Oxford Bookstore",
            "Bedford Cafe",
            "Gossip Lounge"
        )
        falseMatchMerchants.forEach { merchant ->
            val parsed = hdfc.parse(
                "Rs.500.00 debited from A/c XX1234 on 10-04-26 to $merchant. UPI Ref 123456789012.",
                "AD-HDFCBK-S",
                timestamp
            )
            assertNotNull(parsed, "Expected expense parse for merchant '$merchant'")
            assertEquals(
                TransactionType.EXPENSE,
                parsed!!.type,
                "Merchant '$merchant' must not false-match investment keyword"
            )
        }

        val sipParsed = hdfc.parse(
            "Rs.5000.00 debited from A/c XX1234 on 10-04-26 for SIP Zerodha. UPI Ref 123456789015.",
            "AD-HDFCBK-S",
            timestamp
        )
        assertNotNull(sipParsed)
        assertEquals(TransactionType.INVESTMENT, sipParsed!!.type)

        val nseParsed = hdfc.parse(
            "Rs.2500.00 debited from A/c XX1234 on 10-04-26 towards NSE trade. UPI Ref 123456789016.",
            "AD-HDFCBK-S",
            timestamp
        )
        assertNotNull(nseParsed)
        assertEquals(TransactionType.INVESTMENT, nseParsed!!.type)

        val indusInd = IndusIndBankParser()
        val indusOxford = indusInd.parse(
            "INR 1200.00 debited from IndusInd Account 20XXXXX1234 towards Oxford Bookstore on 10-04-26.",
            "VM-INDUSB-S",
            timestamp
        )
        assertNotNull(indusOxford)
        assertEquals(TransactionType.EXPENSE, indusOxford!!.type)

        val indusBedford = indusInd.parse(
            "INR 450.00 debited from IndusInd Account 20XXXXX1234 towards Bedford Cafe on 10-04-26.",
            "VM-INDUSB-S",
            timestamp
        )
        assertNotNull(indusBedford)
        assertEquals(TransactionType.EXPENSE, indusBedford!!.type)

        val indusFixedDeposit = indusInd.parse(
            "INR 10000.00 debited from IndusInd Account 20XXXXX1234 towards fixed deposit creation on 10-04-26.",
            "VM-INDUSB-S",
            timestamp
        )
        assertNotNull(indusFixedDeposit)
        assertEquals(TransactionType.INVESTMENT, indusFixedDeposit!!.type)

        val indusFdOpened = indusInd.parse(
            "INR 15000.00 debited from IndusInd Account 20XXXXX1234 for FD opened on 10-04-26.",
            "VM-INDUSB-S",
            timestamp
        )
        assertNotNull(indusFdOpened)
        assertEquals(TransactionType.INVESTMENT, indusFdOpened!!.type)
    }

    @Test
    fun `PARSE-8 LazyPayParser rejects declined, failed, OTP, and non-transaction messages`() {
        val parser = LazyPayParser()
        val nonTransactions = listOf(
            "Payment of Rs. 299.00 for txn TXN111 on Swiggy was declined via LazyPay.",
            "Payment of Rs. 299.00 for txn TXN112 on Zepto failed via LazyPay.",
            "Your LazyPay payment of Rs. 299.00 could not be processed.",
            "Your LazyPay payment of Rs. 299.00 was cancelled.",
            "123456 is the OTP for your LazyPay payment of Rs. 299.00.",
            "Merchant has requested payment of Rs. 299.00 via LazyPay."
        )

        nonTransactions.forEach { msg ->
            assertNull(
                parser.parse(msg, "BP-LZYPAY-S", timestamp),
                "LazyPayParser must reject non-transaction message: $msg"
            )
        }
    }

    @Test
    fun `PARSE-11 HDFCBankParser rejects payment alert when OTP, declined, request, or future markers exist`() {
        val parser = HDFCBankParser()

        val rejectedAlerts = listOf(
            "Payment Alert: 123456 is your OTP for Rs. 500.00 on HDFC Bank Card XX1234.",
            "Payment Alert: Rs. 500.00 on HDFC Bank Card XX1234 was declined due to insufficient funds.",
            "Payment Alert: Rs. 500.00 will be debited from HDFC Bank A/c XX1234 on 20-04-26.",
            "Payment Alert: merchant@upi has requested Rs. 500.00 from your HDFC Bank A/c XX1234."
        )
        rejectedAlerts.forEach { msg ->
            assertNull(
                parser.parse(msg, "AD-HDFCBK-S", timestamp),
                "HDFCBankParser must reject non-transaction payment alert: $msg"
            )
        }

        val validAlert = parser.parse(
            "Payment Alert: Rs. 500.00 debited from HDFC Bank A/c XX1234 towards Netflix on 10-04-26.",
            "AD-HDFCBK-S",
            timestamp
        )
        assertNotNull(validAlert, "Valid HDFC payment alert should parse")
        assertEquals(BigDecimal("500.00"), validAlert!!.amount)
        assertEquals(TransactionType.EXPENSE, validAlert.type)
    }

    @Test
    fun `PARSE-12 SBIBankParser and DOPBankParser preserve rupee symbol amounts`() {
        val sbi = SBIBankParser()
        val sbiDebit = sbi.parse(
            "Your A/c XX1234 is debited by ₹450.00 on 10-04-26 at Swiggy. Avl Bal ₹8,500.00.",
            "AD-SBIBK-S",
            timestamp
        )
        assertNotNull(sbiDebit)
        assertEquals(BigDecimal("450.00"), sbiDebit!!.amount)
        assertEquals(TransactionType.EXPENSE, sbiDebit.type)
        assertEquals("1234", sbiDebit.accountLast4)

        // SBI Card RCS style with Mathematical Sans-Serif Unicode characters + ₹
        val sbiStyled = sbi.parse(
            "𝖸𝗈𝗎𝗋 𝖠/𝖼 𝖷𝖷1234 𝗂𝗌 𝖼𝗋𝖾𝖽𝗂𝗍𝖾𝖽 𝗐𝗂𝗍𝗁 ₹1,250.50 𝗈𝗇 10-04-26.",
            "AD-SBIBK-S",
            timestamp
        )
        assertNotNull(sbiStyled)
        assertEquals(BigDecimal("1250.50"), sbiStyled!!.amount)
        assertEquals(TransactionType.INCOME, sbiStyled.type)
        assertEquals("1234", sbiStyled.accountLast4)

        val dop = DOPBankParser()
        val dopDebit = dop.parse(
            "Account No. XXXXXXXX1234 DEBIT with amount ₹350.00 on 10-04-26. Balance: ₹2,500.00. [REF123]",
            "DOPBNK",
            timestamp
        )
        assertNotNull(dopDebit)
        assertEquals(BigDecimal("350.00"), dopDebit!!.amount)
        assertEquals(TransactionType.EXPENSE, dopDebit.type)
        assertEquals("1234", dopDebit.accountLast4)
        assertEquals(BigDecimal("2500.00"), dopDebit.balance)
        assertEquals("REF123", dopDebit.reference)

        val dopCredit = dop.parse(
            "Account No. XXXXXXXX1234 CREDIT with amount ₹1,500.00 on 11-04-26. Balance: ₹4,000.00. [REF124]",
            "DOPBNK",
            timestamp
        )
        assertNotNull(dopCredit)
        assertEquals(BigDecimal("1500.00"), dopCredit!!.amount)
        assertEquals(TransactionType.INCOME, dopCredit.type)
        assertEquals("1234", dopCredit.accountLast4)
        assertEquals(BigDecimal("4000.00"), dopCredit.balance)
        assertEquals("REF124", dopCredit.reference)
    }
}
