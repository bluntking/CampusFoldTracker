package com.pennywiseai.parser.core.bank

import com.pennywiseai.parser.core.TransactionType
import com.pennywiseai.parser.core.test.ExpectedTransaction
import com.pennywiseai.parser.core.test.ParserTestCase
import com.pennywiseai.parser.core.test.ParserTestUtils
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import java.math.BigDecimal

class IndianOverseasBankParserTest {

    @TestFactory
    fun `indian overseas bank parser handles transactions and non-transactions`(): List<DynamicTest> {
        val parser = IndianOverseasBankParser()

        val testCases = listOf(
            ParserTestCase(
                name = "UPI credit with payer and reference",
                message = "Your a/c no. XXXXX1234 is credited by Rs.906.00 on 2025-08-28 17, from JOHN DOE-9999999999@upi(UPI Ref no 560699645381).Payer Remark - Paid via Supe -IOB",
                sender = "VA-IOBCHN-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("906.00"),
                    currency = "INR",
                    type = TransactionType.INCOME,
                    merchant = "UPI - JOHN DOE (9999999999@upi)",
                    reference = "560699645381",
                    accountLast4 = "1234"
                )
            ),
            ParserTestCase(
                name = "UPI debit transaction",
                message = "Your a/c no. XXXXX5678 is debited by Rs.450.00 on 15-04-2026 to Swiggy, (UPI Ref no 660699645382) -IOB",
                sender = "AX-IOB-S",
                expected = ExpectedTransaction(
                    amount = BigDecimal("450.00"),
                    currency = "INR",
                    type = TransactionType.EXPENSE,
                    merchant = "Swiggy",
                    reference = "660699645382",
                    accountLast4 = "5678"
                )
            ),
            ParserTestCase(
                name = "Reject OTP message",
                message = "OTP for IOB transaction of Rs.906.00 is 112233.",
                sender = "VA-IOBCHN-S",
                shouldParse = false
            ),
            ParserTestCase(
                name = "Reject failed transaction",
                message = "Your IOB a/c XXXXX1234 debit of Rs.450.00 failed.",
                sender = "VA-IOBCHN-S",
                shouldParse = false
            )
        )

        val handleCases = listOf(
            "VA-IOBCHN-S" to true,
            "AX-IOB-S" to true,
            "HDFCBK" to false,
            "" to false
        )

        return ParserTestUtils.runTestSuite(parser, testCases, handleCases, "Indian Overseas Bank Parser")
    }
}
