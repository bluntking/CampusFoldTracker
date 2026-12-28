package com.pennywiseai.parser.core.bank

import com.pennywiseai.parser.core.TransactionType
import com.pennywiseai.parser.core.test.ExpectedTransaction
import com.pennywiseai.parser.core.test.ParserTestCase
import com.pennywiseai.parser.core.test.ParserTestUtils
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import java.math.BigDecimal

class AirtelPaymentsBankParserTest {

    @TestFactory
    fun `airtel payments bank parser handles transactions and non-transactions`(): List<DynamicTest> {
        val parser = AirtelPaymentsBankParser()

        val testCases = listOf(
            ParserTestCase(
                name = "Credit to Airtel Payments Bank account",
                message = "Airtel Payments Bank a/c XX1234 is credited with Rs.200.00. Txn ID: 560992310006. Call 180023400 for help",
                sender = "AD-AIRBNK-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("200.00"),
                    currency = "INR",
                    type = TransactionType.INCOME,
                    merchant = "Airtel Payments Bank Transaction",
                    reference = "560992310006",
                    accountLast4 = "1234"
                )
            ),
            ParserTestCase(
                name = "Debit from Airtel Payments Bank account with balance",
                message = "Rs. 25.00 debited from Airtel Payments Bank a/c XX1234 Txn ID 560992310007 Bal:150.50 Call 180023400 for help",
                sender = "XX-AIRBNK-T",
                expected = ExpectedTransaction(
                    amount = BigDecimal("25.00"),
                    currency = "INR",
                    type = TransactionType.EXPENSE,
                    merchant = "Airtel Payments Bank Transaction",
                    reference = "560992310007",
                    accountLast4 = "1234",
                    balance = BigDecimal("150.50")
                )
            ),
            ParserTestCase(
                name = "Debit with masked Txn ID",
                message = "Rs. 5.00 debited from Airtel Payments Bank a/c Txn ID xxxxxxxx Bal:15.56 Call 180023400 for help",
                sender = "AIRBNK",
                expected = ExpectedTransaction(
                    amount = BigDecimal("5.00"),
                    currency = "INR",
                    type = TransactionType.EXPENSE,
                    merchant = "Airtel Payments Bank Transaction",
                    balance = BigDecimal("15.56")
                )
            ),
            ParserTestCase(
                name = "Reject OTP message",
                message = "123456 is the OTP for your Airtel Payments Bank transaction of Rs.500.00. Do not share.",
                sender = "AD-AIRBNK-S",
                shouldParse = false
            ),
            ParserTestCase(
                name = "Reject failed transaction message",
                message = "Rs. 100.00 transaction failed on Airtel Payments Bank a/c XX1234.",
                sender = "AD-AIRBNK-S",
                shouldParse = false
            )
        )

        val handleCases = listOf(
            "AD-AIRBNK-S" to true,
            "XX-AIRBNK-T" to true,
            "AIRBNK" to true,
            "AIRTEL-S" to false,
            "HDFCBK" to false,
            "" to false
        )

        return ParserTestUtils.runTestSuite(parser, testCases, handleCases, "Airtel Payments Bank Parser")
    }
}
