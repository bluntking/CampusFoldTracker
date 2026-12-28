package com.pennywiseai.parser.core.bank

import com.pennywiseai.parser.core.TransactionType
import com.pennywiseai.parser.core.test.ExpectedTransaction
import com.pennywiseai.parser.core.test.ParserTestCase
import com.pennywiseai.parser.core.test.ParserTestUtils
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import java.math.BigDecimal

class UnionBankParserTest {

    @TestFactory
    fun `union bank parser handles transactions and non-transactions`(): List<DynamicTest> {
        val parser = UnionBankParser()

        val testCases = listOf(
            ParserTestCase(
                name = "Mobile banking debit with colon Rs format",
                message = "A/c *1234 Debited for Rs:100.00 on 11-08-2025 18:28:02 by Mob Bk ref no 123456789000 Avl Bal Rs:12345.67",
                sender = "AX-UNIONB-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("100.00"),
                    currency = "INR",
                    type = TransactionType.EXPENSE,
                    merchant = "Mobile Banking Transfer",
                    reference = "123456789000",
                    accountLast4 = "1234",
                    balance = BigDecimal("12345.67")
                )
            ),
            ParserTestCase(
                name = "UPI debit carrying Never Share OTP warning still parses",
                message = "A/c *5678 Debited for Rs:450.00 on 12-08-2025 by UPI/Swiggy ref no 987654321000 Avl Bal Rs:8000.00. Never Share OTP/PIN/CVV",
                sender = "VM-UNIONB-T",
                expected = ExpectedTransaction(
                    amount = BigDecimal("450.00"),
                    currency = "INR",
                    type = TransactionType.EXPENSE,
                    merchant = "Swiggy",
                    reference = "987654321000",
                    accountLast4 = "5678",
                    balance = BigDecimal("8000.00")
                )
            ),
            ParserTestCase(
                name = "Credit transaction with balance",
                message = "A/c *1234 Credited for Rs:2500.00 on 15-08-2025 from Acme Corp on 15-08-2025 ref no 555666777888 Avl Bal Rs:14845.67",
                sender = "UNIONBANK",
                expected = ExpectedTransaction(
                    amount = BigDecimal("2500.00"),
                    currency = "INR",
                    type = TransactionType.INCOME,
                    merchant = "Acme Corp",
                    reference = "555666777888",
                    accountLast4 = "1234",
                    balance = BigDecimal("14845.67")
                )
            ),
            ParserTestCase(
                name = "Reject genuine OTP message",
                message = "654321 is your OTP for Union Bank transaction of Rs:500.00. Never Share OTP/PIN/CVV.",
                sender = "AX-UNIONB-S",
                shouldParse = false
            ),
            ParserTestCase(
                name = "Reject failed transaction",
                message = "Your Union Bank A/c *1234 debit of Rs:500.00 failed.",
                sender = "AX-UNIONB-S",
                shouldParse = false
            )
        )

        val handleCases = listOf(
            "AX-UNIONB-S" to true,
            "VM-UNIONB-T" to true,
            "UNIONBANK" to true,
            "UBOI" to true,
            "HDFCBK" to false,
            "" to false
        )

        return ParserTestUtils.runTestSuite(parser, testCases, handleCases, "Union Bank of India Parser")
    }
}
