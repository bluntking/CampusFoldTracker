package com.pennywiseai.parser.core.bank

import com.pennywiseai.parser.core.TransactionType
import com.pennywiseai.parser.core.test.ExpectedTransaction
import com.pennywiseai.parser.core.test.ParserTestCase
import com.pennywiseai.parser.core.test.ParserTestUtils
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import java.math.BigDecimal

class CityUnionBankParserTest {

    @TestFactory
    fun `city union bank parser handles transactions and non-transactions`(): List<DynamicTest> {
        val parser = CityUnionBankParser()

        val testCases = listOf(
            ParserTestCase(
                name = "UPI debit transfer",
                message = "Your a/c no. XXXXXXXXXXX1234 is debited for Rs.111.00 on 01-09-2025 and credited to a/c no. YYYYYYYYYYY5678 (UPI Ref no 123456789012)",
                sender = "JK-CUBLTD-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("111.00"),
                    currency = "INR",
                    type = TransactionType.EXPENSE,
                    merchant = "UPI Transfer to A/C XX5678",
                    reference = "123456789012",
                    accountLast4 = "1234"
                )
            ),
            ParserTestCase(
                name = "UPI credit transfer naming both accounts",
                message = "Your a/c no. XXXXXXXXXXX5555 is credited for Rs.500.00 on 03-05-2026 and debited from a/c no. XXXXXXXXXXX6666 (UPI Ref no 987654321098) -CUB",
                sender = "JX-CUBANK-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("500.00"),
                    currency = "INR",
                    type = TransactionType.INCOME,
                    merchant = "UPI Transfer from A/C XX6666",
                    reference = "987654321098",
                    accountLast4 = "5555"
                )
            ),
            ParserTestCase(
                name = "NEFT credit with available balance",
                message = "Savings No XXXXXXXXXXX4321 credited with INR 1110.00 towards BY NEFT TRF:ACME CORP: on 01-SEP-2025. Avl Bal 2500.00",
                sender = "JK-CUBLTD-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("1110.00"),
                    currency = "INR",
                    type = TransactionType.INCOME,
                    merchant = "NEFT - ACME CORP",
                    accountLast4 = "4321",
                    balance = BigDecimal("2500.00")
                )
            ),
            ParserTestCase(
                name = "Reject OTP message",
                message = "Your OTP for City Union Bank txn of Rs.111.00 is 456789.",
                sender = "JK-CUBLTD-S",
                shouldParse = false
            ),
            ParserTestCase(
                name = "Reject failed transaction",
                message = "Your City Union Bank txn of Rs.111.00 failed due to insufficient balance.",
                sender = "JK-CUBLTD-S",
                shouldParse = false
            )
        )

        val handleCases = listOf(
            "JK-CUBLTD-S" to true,
            "JX-CUBANK-S" to true,
            "CUB" to true,
            "HDFCBK" to false,
            "" to false
        )

        return ParserTestUtils.runTestSuite(parser, testCases, handleCases, "City Union Bank Parser")
    }
}
