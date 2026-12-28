package com.pennywiseai.parser.core.bank

import com.pennywiseai.parser.core.TransactionType
import com.pennywiseai.parser.core.test.ExpectedTransaction
import com.pennywiseai.parser.core.test.ParserTestCase
import com.pennywiseai.parser.core.test.ParserTestUtils
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import java.math.BigDecimal

class JKBankParserTest {

    @TestFactory
    fun `jk bank parser handles transactions and non-transactions`(): List<DynamicTest> {
        val parser = JKBankParser()

        val testCases = listOf(
            ParserTestCase(
                name = "Debit with merchant, UPI ref, and available balance",
                message = "Your A/c XX4321 has been debited by Rs.350.00 at Amazon on 05-05-2026. UPI Ref: 115458170728. Avl Bal: Rs.8500.00",
                sender = "AD-JKBANK-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("350.00"),
                    currency = "INR",
                    type = TransactionType.EXPENSE,
                    merchant = "Amazon",
                    reference = "115458170728",
                    accountLast4 = "4321",
                    balance = BigDecimal("8500.00")
                )
            ),
            ParserTestCase(
                name = "UPI credit with available balance",
                message = "Your A/c XX4321 has been credited by INR 1500.00 via UPI from Rahul Sharma on 06-05-2026. UPI Ref: 215458170729. Available Bal is INR 10000.00 Cr",
                sender = "JKBANK",
                expected = ExpectedTransaction(
                    amount = BigDecimal("1500.00"),
                    currency = "INR",
                    type = TransactionType.INCOME,
                    merchant = "Rahul Sharma",
                    reference = "215458170729",
                    accountLast4 = "4321",
                    balance = BigDecimal("10000.00")
                )
            ),
            ParserTestCase(
                name = "IMPS fund transfer credit",
                message = "IMPS Fund transfer: Amt received from ACME ADVISORS having A/C No. XX9988 credited to your A/c XX4321 for INR 2500.00 RRN No.1234567890",
                sender = "AX-JKB-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("2500.00"),
                    currency = "INR",
                    type = TransactionType.INCOME,
                    merchant = "ACME ADVISORS",
                    reference = "1234567890"
                )
            ),
            ParserTestCase(
                name = "Reject OTP message",
                message = "Your OTP is 123456 for JK Bank transaction of INR 350.00.",
                sender = "AD-JKBANK-S",
                shouldParse = false
            ),
            ParserTestCase(
                name = "Reject failed transaction",
                message = "Your A/c XX4321 debit of INR 350.00 failed due to insufficient balance.",
                sender = "AD-JKBANK-S",
                shouldParse = false
            ),
            ParserTestCase(
                name = "Reject RTGS confirmation duplicate notice",
                message = "Your RTGS Txn with UTR JKBH12345 has been credited on 06-05-2026 for INR 5000.00.",
                sender = "AD-JKBANK-S",
                shouldParse = false
            )
        )

        val handleCases = listOf(
            "AD-JKBANK-S" to true,
            "JKBANK" to true,
            "AX-JKB-S" to true,
            "JKBNK" to true,
            "HDFCBK" to false,
            "" to false
        )

        return ParserTestUtils.runTestSuite(parser, testCases, handleCases, "JK Bank Parser")
    }
}
