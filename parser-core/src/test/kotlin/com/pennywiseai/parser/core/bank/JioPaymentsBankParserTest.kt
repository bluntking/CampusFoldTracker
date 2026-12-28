package com.pennywiseai.parser.core.bank

import com.pennywiseai.parser.core.TransactionType
import com.pennywiseai.parser.core.test.ExpectedTransaction
import com.pennywiseai.parser.core.test.ParserTestCase
import com.pennywiseai.parser.core.test.ParserTestUtils
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import java.math.BigDecimal

class JioPaymentsBankParserTest {

    @TestFactory
    fun `jio payments bank parser handles transactions and non-transactions`(): List<DynamicTest> {
        val parser = JioPaymentsBankParser()

        val testCases = listOf(
            ParserTestCase(
                name = "UPI credit with available balance",
                message = "Your JPB A/c x4288 is credited with Rs.1670.00 on 11-04-2026 via UPI/CR/700003371002/AMAN KUMAR. Avl. Bal: Rs. 9095.50",
                sender = "VM-JIOPBS-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("1670.00"),
                    currency = "INR",
                    type = TransactionType.INCOME,
                    merchant = "AMAN KUMAR",
                    reference = "700003371002",
                    accountLast4 = "4288",
                    balance = BigDecimal("9095.50")
                )
            ),
            ParserTestCase(
                name = "UPI debit Sent from JPB A/c",
                message = "Rs. 1170.00 Sent from JPB A/c x4288 on 12-04-2026 via UPI/DR/520300007125/ZOMATO. Avl. Bal: Rs. 7925.50",
                sender = "JIOPBS",
                expected = ExpectedTransaction(
                    amount = BigDecimal("1170.00"),
                    currency = "INR",
                    type = TransactionType.EXPENSE,
                    merchant = "ZOMATO",
                    reference = "520300007125",
                    accountLast4 = "4288",
                    balance = BigDecimal("7925.50")
                )
            ),
            ParserTestCase(
                name = "Account debited with balance",
                message = "Your JPB A/c x4288 is debited with Rs. 250.00 on 13-04-2026. Avl. Bal: Rs. 7675.50",
                sender = "VM-JIOPBS-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("250.00"),
                    currency = "INR",
                    type = TransactionType.EXPENSE,
                    accountLast4 = "4288",
                    balance = BigDecimal("7675.50")
                )
            ),
            ParserTestCase(
                name = "Reject OTP message",
                message = "123456 is your OTP for Jio Payments Bank transaction of Rs.500.00.",
                sender = "VM-JIOPBS-S",
                shouldParse = false
            ),
            ParserTestCase(
                name = "Reject failed transaction",
                message = "Your JPB A/c x4288 transaction of Rs.500.00 failed.",
                sender = "VM-JIOPBS-S",
                shouldParse = false
            )
        )

        val handleCases = listOf(
            "VM-JIOPBS-S" to true,
            "JIOPBS" to true,
            "NSDLPB" to false,
            "HDFCBK" to false,
            "" to false
        )

        return ParserTestUtils.runTestSuite(parser, testCases, handleCases, "Jio Payments Bank Parser")
    }
}
