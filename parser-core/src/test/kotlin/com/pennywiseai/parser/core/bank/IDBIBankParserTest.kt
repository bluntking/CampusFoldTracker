package com.pennywiseai.parser.core.bank

import com.pennywiseai.parser.core.TransactionType
import com.pennywiseai.parser.core.test.ExpectedTransaction
import com.pennywiseai.parser.core.test.ParserTestCase
import com.pennywiseai.parser.core.test.ParserTestUtils
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import java.math.BigDecimal

class IDBIBankParserTest {

    @TestFactory
    fun `idbi bank parser handles transactions and non-transactions`(): List<DynamicTest> {
        val parser = IDBIBankParser()

        val testCases = listOf(
            ParserTestCase(
                name = "UPI debit transaction",
                message = "IDBI Bank Acct XX1234 debited for Rs 1040.00 on 10-04-2026; Zomato credited. UPI:521687538121 Bal Rs 3694.38.",
                sender = "AD-IDBIBK-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("1040.00"),
                    currency = "INR",
                    type = TransactionType.EXPENSE,
                    merchant = "Zomato",
                    reference = "521687538121",
                    accountLast4 = "1234",
                    balance = BigDecimal("3694.38")
                )
            ),
            ParserTestCase(
                name = "AutoPay debit towards merchant",
                message = "Your account XX5678 has been debited with Rs 59.00 towards Netflix for AutoPay on 11-04-2026. RRN 519766155631",
                sender = "IDBIBANK",
                expected = ExpectedTransaction(
                    amount = BigDecimal("59.00"),
                    currency = "INR",
                    type = TransactionType.EXPENSE,
                    merchant = "Netflix",
                    reference = "519766155631",
                    accountLast4 = "5678"
                )
            ),
            ParserTestCase(
                name = "Credit transaction",
                message = "IDBI Bank Acct XX1234 credited with Rs 1500.00 on 12-04-2026 from Employer Payroll on 12-04-2026. RRN 619766155632 Bal Rs 5194.38.",
                sender = "VM-IDBI-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("1500.00"),
                    currency = "INR",
                    type = TransactionType.INCOME,
                    merchant = "Employer Payroll",
                    reference = "619766155632",
                    accountLast4 = "1234",
                    balance = BigDecimal("5194.38")
                )
            ),
            ParserTestCase(
                name = "Reject OTP message",
                message = "OTP is 654321 for IDBI Bank txn of Rs 500.00. Never share OTP.",
                sender = "AD-IDBIBK-S",
                shouldParse = false
            ),
            ParserTestCase(
                name = "Reject failed transaction",
                message = "IDBI Bank Acct XX1234 debit of Rs 500.00 failed.",
                sender = "AD-IDBIBK-S",
                shouldParse = false
            )
        )

        val handleCases = listOf(
            "AD-IDBIBK-S" to true,
            "IDBIBANK" to true,
            "VM-IDBI-S" to true,
            "HDFCBK" to false,
            "" to false
        )

        return ParserTestUtils.runTestSuite(parser, testCases, handleCases, "IDBI Bank Parser")
    }
}
