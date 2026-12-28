package com.pennywiseai.parser.core.bank

import com.pennywiseai.parser.core.TransactionType
import com.pennywiseai.parser.core.test.ExpectedTransaction
import com.pennywiseai.parser.core.test.ParserTestCase
import com.pennywiseai.parser.core.test.ParserTestUtils
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import java.math.BigDecimal

class AMEXBankParserTest {

    @TestFactory
    fun `amex bank parser handles spends, refunds, and non-transactions`(): List<DynamicTest> {
        val parser = AMEXBankParser()

        val testCases = listOf(
            ParserTestCase(
                name = "AMEX card spend with masked card number",
                message = "Alert: You've spent INR 1,017.70 on your AMEX card ** 91000 at VOUCHER PLAT on 20 August 2025",
                sender = "TX-AMEXIN-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("1017.70"),
                    currency = "INR",
                    type = TransactionType.CREDIT,
                    merchant = "VOUCHER PLAT",
                    accountLast4 = "1000"
                )
            ),
            ParserTestCase(
                name = "AMEX card spend with ending 4 digits",
                message = "Alert: You've spent INR 2,500.00 on your AMEX card ending 4321 at Amazon India on 15 April 2026",
                sender = "AMEXIN",
                expected = ExpectedTransaction(
                    amount = BigDecimal("2500.00"),
                    currency = "INR",
                    type = TransactionType.CREDIT,
                    merchant = "Amazon India",
                    accountLast4 = "4321",
                    isFromCard = true
                )
            ),
            ParserTestCase(
                name = "AMEX refund preserves INCOME",
                message = "Refund of INR 1,017.70 from VOUCHER PLAT on 22 April 2026 has been credited to your AMEX card ending 4321",
                sender = "TX-AMEXIN-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("1017.70"),
                    currency = "INR",
                    type = TransactionType.INCOME,
                    merchant = "VOUCHER PLAT",
                    accountLast4 = "4321",
                    isFromCard = true
                )
            ),
            ParserTestCase(
                name = "Reject SafeKey One-Time Password",
                message = "Your Amex SafeKey One-Time Password for INR 213.50, at TEST MERCHANT is 000000. Valid for 10 mins for Card ending 1111.",
                sender = "TX-MYAMEX-S",
                shouldParse = false
            ),
            ParserTestCase(
                name = "Reject promotional offer message",
                message = "Exclusive AMEX membership offer: earn reward points on spends of INR 5,000.",
                sender = "TX-AMEXIN-S",
                shouldParse = false
            ),
            ParserTestCase(
                name = "Reject declined transaction",
                message = "Your AMEX card ending 4321 transaction of INR 500.00 was declined.",
                sender = "TX-AMEXIN-S",
                shouldParse = false
            )
        )

        val handleCases = listOf(
            "TX-AMEXIN-S" to true,
            "TX-MYAMEX-S" to true,
            "AMEXIN" to true,
            "AMEX" to true,
            "HDFCBK" to false,
            "" to false
        )

        return ParserTestUtils.runTestSuite(parser, testCases, handleCases, "AMEX Bank Parser")
    }
}
