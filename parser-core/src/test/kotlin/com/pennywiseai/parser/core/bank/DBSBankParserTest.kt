package com.pennywiseai.parser.core.bank

import com.pennywiseai.parser.core.TransactionType
import com.pennywiseai.parser.core.test.ExpectedTransaction
import com.pennywiseai.parser.core.test.ParserTestCase
import com.pennywiseai.parser.core.test.ParserTestUtils
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import java.math.BigDecimal

class DBSBankParserTest {

    @TestFactory
    fun `dbs bank parser handles transactions and non-transactions`(): List<DynamicTest> {
        val parser = DBSBankParser()

        val testCases = listOf(
            ParserTestCase(
                name = "Debit with merchant and current balance",
                message = "Your DBS account no ********1234 is debited with INR 450.00 at Swiggy on 15-03-2026. Current Balance is INR37888.45",
                sender = "JD-DBSBNK-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("450.00"),
                    currency = "INR",
                    type = TransactionType.EXPENSE,
                    merchant = "Swiggy",
                    accountLast4 = "1234",
                    balance = BigDecimal("37888.45")
                )
            ),
            ParserTestCase(
                name = "Credit with sender and balance",
                message = "Your DBS account no ********5678 is credited with INR 2500.00 from Acme Corp on 16-03-2026. Balance: INR 40388.45",
                sender = "DBSBANK",
                expected = ExpectedTransaction(
                    amount = BigDecimal("2500.00"),
                    currency = "INR",
                    type = TransactionType.INCOME,
                    merchant = "Acme Corp",
                    accountLast4 = "5678",
                    balance = BigDecimal("40388.45")
                )
            ),
            ParserTestCase(
                name = "Reject OTP message",
                message = "Your OTP for DBS transaction of INR 450.00 is 123456. Do not share with anyone.",
                sender = "JD-DBSBNK-S",
                shouldParse = false
            ),
            ParserTestCase(
                name = "Reject declined transaction",
                message = "Your DBS account no ********1234 debit of INR 450.00 was declined due to insufficient funds.",
                sender = "JD-DBSBNK-S",
                shouldParse = false
            )
        )

        val handleCases = listOf(
            "JD-DBSBNK-S" to true,
            "DBSBANK" to true,
            "AX-DBS-T" to true,
            "HDFCBK" to false,
            "" to false
        )

        return ParserTestUtils.runTestSuite(parser, testCases, handleCases, "DBS Bank Parser")
    }
}
