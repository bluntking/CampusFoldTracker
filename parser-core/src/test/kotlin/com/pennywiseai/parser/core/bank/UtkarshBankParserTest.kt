package com.pennywiseai.parser.core.bank

import com.pennywiseai.parser.core.TransactionType
import com.pennywiseai.parser.core.test.ExpectedTransaction
import com.pennywiseai.parser.core.test.ParserTestCase
import com.pennywiseai.parser.core.test.ParserTestUtils
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import java.math.BigDecimal

class UtkarshBankParserTest {

    @TestFactory
    fun `utkarsh bank parser handles transactions and non-transactions`(): List<DynamicTest> {
        val parser = UtkarshBankParser()

        val testCases = listOf(
            ParserTestCase(
                name = "SuperCard UPI spend",
                message = "INR 500.00 spent on Utkarsh SuperCard ending 9876 for UPI - Zomato on 12-04-2026.",
                sender = "AD-UTKSPR-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("500.00"),
                    currency = "INR",
                    type = TransactionType.CREDIT,
                    merchant = "Zomato",
                    accountLast4 = "9876",
                    isFromCard = true
                )
            ),
            ParserTestCase(
                name = "SuperCard merchant spend",
                message = "INR 1250.00 spent on Utkarsh SuperCard XX4321 for Amazon on 14-04-2026.",
                sender = "UTKARSH",
                expected = ExpectedTransaction(
                    amount = BigDecimal("1250.00"),
                    currency = "INR",
                    type = TransactionType.CREDIT,
                    merchant = "Amazon",
                    accountLast4 = "4321"
                )
            ),
            ParserTestCase(
                name = "Refund credited preserves INCOME",
                message = "Refund of INR 500.00 credited to your Utkarsh SuperCard ending 9876.",
                sender = "VM-UTKSFB-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("500.00"),
                    currency = "INR",
                    type = TransactionType.INCOME,
                    accountLast4 = "9876",
                    isFromCard = true
                )
            ),
            ParserTestCase(
                name = "Reject OTP message",
                message = "OTP 432156 for Utkarsh SuperCard txn of INR 500.00.",
                sender = "AD-UTKSPR-S",
                shouldParse = false
            ),
            ParserTestCase(
                name = "Reject failed transaction",
                message = "Transaction of INR 500.00 on Utkarsh SuperCard ending 9876 failed.",
                sender = "AD-UTKSPR-S",
                shouldParse = false
            )
        )

        val handleCases = listOf(
            "AD-UTKSPR-S" to true,
            "UTKARSH" to true,
            "VM-UTKSFB-S" to true,
            "HDFCBK" to false,
            "" to false
        )

        return ParserTestUtils.runTestSuite(parser, testCases, handleCases, "Utkarsh Bank Parser")
    }
}
