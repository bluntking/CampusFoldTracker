package com.pennywiseai.parser.core.bank

import com.pennywiseai.parser.core.TransactionType
import com.pennywiseai.parser.core.test.ExpectedTransaction
import com.pennywiseai.parser.core.test.ParserTestUtils
import com.pennywiseai.parser.core.test.SimpleTestCase
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import java.math.BigDecimal

class UntestedIndianBankParsersTest {

    @TestFactory
    fun `previously untested Indian bank parsers handle valid transactions and reject non-transactions`(): List<DynamicTest> {
        val cases = listOf(
            // 1. DBS Bank
            SimpleTestCase(
                bankName = "DBS Bank",
                sender = "JD-DBSBNK-S",
                currency = "INR",
                message = "Your DBS account no ********1234 is debited with INR 450.00 on 15-03-2026 towards Swiggy. Avl Bal INR 12,340.50.",
                expected = ExpectedTransaction(
                    amount = BigDecimal("450.00"),
                    currency = "INR",
                    type = TransactionType.EXPENSE,
                    accountLast4 = "1234"
                ),
                description = "DBS Bank debit"
            ),
            SimpleTestCase(
                bankName = "DBS Bank",
                sender = "JD-DBSBNK-S",
                currency = "INR",
                message = "Your OTP for DBS transaction of INR 450.00 is 123456. Do not share with anyone.",
                shouldParse = false,
                description = "DBS Bank OTP rejected"
            ),

            // 2. IDBI Bank
            SimpleTestCase(
                bankName = "IDBI Bank",
                sender = "AD-IDBIBK-S",
                currency = "INR",
                message = "IDBI Bank Acct XX1234 debited for Rs 1040.00 on 10-04-2026; Zomato credited. UPI Ref 123456789012.",
                expected = ExpectedTransaction(
                    amount = BigDecimal("1040.00"),
                    currency = "INR",
                    type = TransactionType.EXPENSE,
                    accountLast4 = "1234"
                ),
                description = "IDBI Bank UPI debit"
            ),

            // 3. Indian Overseas Bank
            SimpleTestCase(
                bankName = "Indian Overseas Bank",
                sender = "VA-IOBCHN-S",
                currency = "INR",
                message = "Your a/c no. XXXXX92 is credited by Rs.906.00 on 2025-08-28 17, from SIDDHANT SIN-7737219900@su(UPI Ref no 560699645381).Payer Remark - Paid via Supe -IOB",
                expected = ExpectedTransaction(
                    amount = BigDecimal("906.00"),
                    currency = "INR",
                    type = TransactionType.INCOME
                ),
                description = "Indian Overseas Bank UPI credit"
            ),

            // 4. India Post Payments Bank (IPPB)
            SimpleTestCase(
                bankName = "India Post Payments Bank",
                sender = "AX-IPBMSG-S",
                currency = "INR",
                message = "Your IPPB A/c X1234 is debited by Rs.250.00 on 12-03-2026 via UPI. Avl Bal Rs.436.91.",
                expected = ExpectedTransaction(
                    amount = BigDecimal("250.00"),
                    currency = "INR",
                    type = TransactionType.EXPENSE,
                    accountLast4 = "1234",
                    balance = BigDecimal("436.91")
                ),
                description = "IPPB debit"
            ),

            // 5. Jio Payments Bank
            SimpleTestCase(
                bankName = "Jio Payments Bank",
                sender = "VM-JIOPBS-S",
                currency = "INR",
                message = "Your Jio Payments Bank A/c XX5678 is credited with Rs.1670.00 on 11-04-2026.",
                expected = ExpectedTransaction(
                    amount = BigDecimal("1670.00"),
                    currency = "INR",
                    type = TransactionType.INCOME
                ),
                description = "Jio Payments Bank credit"
            ),

            // 6. JK Bank
            SimpleTestCase(
                bankName = "JK Bank",
                sender = "AD-JKBANK-S",
                currency = "INR",
                message = "Your A/c XX4321 is debited by Rs.350.00 on 05-05-2026 at Amazon. Avl Bal Rs.8500.00.",
                expected = ExpectedTransaction(
                    amount = BigDecimal("350.00"),
                    currency = "INR",
                    type = TransactionType.EXPENSE,
                    accountLast4 = "4321"
                ),
                description = "JK Bank debit"
            ),

            // 7. LazyPay
            SimpleTestCase(
                bankName = "LazyPay",
                sender = "BP-LZYPAY-S",
                currency = "INR",
                message = "Rs. 299.00 for txn TXN512924131 on Zepto Marketplace Pvt Ltd was successful via LazyPay.",
                expected = ExpectedTransaction(
                    amount = BigDecimal("299.00"),
                    currency = "INR",
                    type = TransactionType.CREDIT,
                    merchant = "Zepto"
                ),
                description = "LazyPay BNPL spend"
            ),

            // 8. OneCard (spend -> CREDIT, refund -> INCOME)
            SimpleTestCase(
                bankName = "OneCard",
                sender = "CP-OneCrd-S",
                currency = "INR",
                message = "You've made a transaction of Rs. 799.00 on Swiggy on card ending 4455.",
                expected = ExpectedTransaction(
                    amount = BigDecimal("799.00"),
                    currency = "INR",
                    type = TransactionType.CREDIT,
                    accountLast4 = "4455"
                ),
                description = "OneCard spend"
            ),
            SimpleTestCase(
                bankName = "OneCard",
                sender = "CP-OneCrd-S",
                currency = "INR",
                message = "A refund of Rs. 799.00 from Swiggy has been credited to your OneCard ending 4455.",
                expected = ExpectedTransaction(
                    amount = BigDecimal("799.00"),
                    currency = "INR",
                    type = TransactionType.INCOME,
                    accountLast4 = "4455"
                ),
                description = "OneCard refund preserves INCOME (PARSE-1)"
            ),

            // 9. Utkarsh Bank (spend -> CREDIT, refund -> INCOME)
            SimpleTestCase(
                bankName = "Utkarsh Bank",
                sender = "AD-UTKSPR-S",
                currency = "INR",
                message = "INR 500.00 spent on Utkarsh SuperCard ending 9876 for UPI - Zomato on 12-04-2026.",
                expected = ExpectedTransaction(
                    amount = BigDecimal("500.00"),
                    currency = "INR",
                    type = TransactionType.CREDIT,
                    merchant = "Zomato",
                    accountLast4 = "9876"
                ),
                description = "Utkarsh SuperCard spend"
            ),
            SimpleTestCase(
                bankName = "Utkarsh Bank",
                sender = "AD-UTKSPR-S",
                currency = "INR",
                message = "Refund of INR 500.00 credited to your Utkarsh SuperCard ending 9876.",
                expected = ExpectedTransaction(
                    amount = BigDecimal("500.00"),
                    currency = "INR",
                    type = TransactionType.INCOME,
                    accountLast4 = "9876"
                ),
                description = "Utkarsh SuperCard refund preserves INCOME (PARSE-1)"
            )
        )

        return ParserTestUtils.runFactoryTestSuite(cases, "Untested Indian Bank Parsers")
    }
}
