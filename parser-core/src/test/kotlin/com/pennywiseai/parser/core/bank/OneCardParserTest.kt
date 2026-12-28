package com.pennywiseai.parser.core.bank

import com.pennywiseai.parser.core.TransactionType
import com.pennywiseai.parser.core.test.ExpectedTransaction
import com.pennywiseai.parser.core.test.ParserTestCase
import com.pennywiseai.parser.core.test.ParserTestUtils
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import java.math.BigDecimal

class OneCardParserTest {

    @TestFactory
    fun `onecard parser handles spends, refunds, and non-transactions`(): List<DynamicTest> {
        val parser = OneCardParser()

        val testCases = listOf(
            ParserTestCase(
                name = "General OneCard spend",
                message = "You've made a transaction of Rs. 799.00 on Swiggy on card ending 4455.",
                sender = "CP-OneCrd-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("799.00"),
                    currency = "INR",
                    type = TransactionType.CREDIT,
                    merchant = "Swiggy",
                    accountLast4 = "4455",
                    isFromCard = true
                )
            ),
            ParserTestCase(
                name = "Fuel spend on OneCard",
                message = "You've fueled up for Rs. 1200.00 at IndianOil Station on card ending 4455.",
                sender = "ONECRD",
                expected = ExpectedTransaction(
                    amount = BigDecimal("1200.00"),
                    currency = "INR",
                    type = TransactionType.CREDIT,
                    merchant = "IndianOil Station",
                    accountLast4 = "4455",
                    isFromCard = true
                )
            ),
            ParserTestCase(
                name = "Refund credited preserves INCOME",
                message = "A refund of Rs. 799.00 from Swiggy on 12-04-2026 has been credited to your OneCard ending 4455.",
                sender = "AD-ONECARD-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("799.00"),
                    currency = "INR",
                    type = TransactionType.INCOME,
                    merchant = "Swiggy",
                    accountLast4 = "4455",
                    isFromCard = true
                )
            ),
            ParserTestCase(
                name = "Reject statement due notice",
                message = "Your OneCard statement for Rs. 5000.00 is generated. Due date is 20-05-2026.",
                sender = "CP-OneCrd-S",
                shouldParse = false
            ),
            ParserTestCase(
                name = "Reject OTP message",
                message = "OTP 123456 for OneCard transaction of Rs. 799.00.",
                sender = "CP-OneCrd-S",
                shouldParse = false
            ),
            ParserTestCase(
                name = "Reject declined transaction",
                message = "Transaction of Rs. 799.00 on OneCard ending 4455 was declined.",
                sender = "CP-OneCrd-S",
                shouldParse = false
            )
        )

        val handleCases = listOf(
            "CP-OneCrd-S" to true,
            "ONECRD" to true,
            "AD-ONECARD-S" to true,
            "HDFCBK" to false,
            "" to false
        )

        return ParserTestUtils.runTestSuite(parser, testCases, handleCases, "OneCard Parser")
    }
}
