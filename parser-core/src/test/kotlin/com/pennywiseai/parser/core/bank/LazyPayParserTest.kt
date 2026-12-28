package com.pennywiseai.parser.core.bank

import com.pennywiseai.parser.core.TransactionType
import com.pennywiseai.parser.core.test.ExpectedTransaction
import com.pennywiseai.parser.core.test.ParserTestCase
import com.pennywiseai.parser.core.test.ParserTestUtils
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import java.math.BigDecimal

class LazyPayParserTest {

    @TestFactory
    fun `lazypay parser handles transactions and rejects non-transactions`(): List<DynamicTest> {
        val parser = LazyPayParser()

        val testCases = listOf(
            ParserTestCase(
                name = "BNPL spend at Zepto",
                message = "Rs. 299.00 for txn TXN512924131 on Zepto Marketplace Pvt Ltd was successful via LazyPay.",
                sender = "BP-LZYPAY-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("299.00"),
                    currency = "INR",
                    type = TransactionType.CREDIT,
                    merchant = "Zepto",
                    reference = "TXN512924131"
                )
            ),
            ParserTestCase(
                name = "BNPL spend at Swiggy",
                message = "Payment of Rs. 450.50 for txn TXN998877665 on Swiggy was successful via LazyPay.",
                sender = "JM-LZYPAY-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("450.50"),
                    currency = "INR",
                    type = TransactionType.CREDIT,
                    merchant = "Swiggy",
                    reference = "TXN998877665"
                )
            ),
            ParserTestCase(
                name = "LazyPay statement repayment",
                message = "Thanks for your payment of Rs. 1500.00 against your LazyPay statement.",
                sender = "LAZYPAY",
                expected = ExpectedTransaction(
                    amount = BigDecimal("1500.00"),
                    currency = "INR",
                    type = TransactionType.CREDIT,
                    merchant = "LazyPay Repayment"
                )
            ),
            ParserTestCase(
                name = "Reject failed LazyPay transaction",
                message = "Your LazyPay transaction of Rs. 299.00 could not be processed due to a failure.",
                sender = "BP-LZYPAY-S",
                shouldParse = false
            ),
            ParserTestCase(
                name = "Reject declined LazyPay payment",
                message = "Your LazyPay payment of Rs. 299.00 was declined.",
                sender = "BP-LZYPAY-S",
                shouldParse = false
            ),
            ParserTestCase(
                name = "Reject OTP message",
                message = "123456 is the OTP for your LazyPay payment of Rs. 299.00.",
                sender = "BP-LZYPAY-S",
                shouldParse = false
            ),
            ParserTestCase(
                name = "Reject promotional offer",
                message = "Get cashback offer on LazyPay! Explore more deals today.",
                sender = "BP-LZYPAY-S",
                shouldParse = false
            )
        )

        val handleCases = listOf(
            "BP-LZYPAY-S" to true,
            "JM-LZYPAY-S" to true,
            "LAZYPAY" to true,
            "HDFCBK" to false,
            "" to false
        )

        return ParserTestUtils.runTestSuite(parser, testCases, handleCases, "LazyPay Parser")
    }
}
