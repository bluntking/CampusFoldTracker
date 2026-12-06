package com.pennywiseai.parser.core.bank

import com.pennywiseai.parser.core.TransactionType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.util.Locale

class ParserRegressionStage3Test {

    @Test
    fun `PARSE-5 CharlesSchwabParser matches multi-char dollar prefixes before USD`() {
        val parser = CharlesSchwabParser()
        val ts = 1_750_000_000_000L

        // Message has both "$" (for extractAmount) and "C$"/"A$"/"S$" so extractCurrency must match multi-char prefix first
        val cad = parser.parse("A $50.00 debit card transaction at STORE C$50.00 was debited from account ending 5678.", "SCHWAB", ts)
        assertNotNull(cad)
        assertEquals("CAD", cad!!.currency)

        val aud = parser.parse("A $50.00 debit card transaction at STORE A$50.00 was debited from account ending 5678.", "SCHWAB", ts)
        assertNotNull(aud)
        assertEquals("AUD", aud!!.currency)

        val sgd = parser.parse("A $50.00 debit card transaction at STORE S$50.00 was debited from account ending 5678.", "SCHWAB", ts)
        assertNotNull(sgd)
        assertEquals("SGD", sgd!!.currency)

        val usd = parser.parse("A $50.00 debit card transaction was debited from account ending 5678.", "SCHWAB", ts)
        assertNotNull(usd)
        assertEquals("USD", usd!!.currency)
        assertEquals(BigDecimal("50.00"), usd.amount)
    }

    @Test
    fun `PARSE-6 BPCEParser handles dot, comma, and space thousands separators`() {
        val parser = BPCEParser()
        val ts = 1_750_000_000_000L

        val usFormat = parser.parse(
            "Caisse d'Epargne: nous vous confirmons la réalisation de votre virement instantané de 1,234.56 EUR du 01/12/2025 vers TEST",
            "38015",
            ts
        )
        assertNotNull(usFormat)
        assertEquals(BigDecimal("1234.56"), usFormat!!.amount)

        val euDotFormat = parser.parse(
            "Caisse d'Epargne: nous vous confirmons la réalisation de votre virement instantané de 1.234,56 EUR du 01/12/2025 vers TEST",
            "38015",
            ts
        )
        assertNotNull(euDotFormat)
        assertEquals(BigDecimal("1234.56"), euDotFormat!!.amount)

        val frSpaceFormat = parser.parse(
            "Caisse d'Epargne: nous vous confirmons la réalisation de votre virement instantané de 1 234,56 EUR du 01/12/2025 vers TEST",
            "38015",
            ts
        )
        assertNotNull(frSpaceFormat)
        assertEquals(BigDecimal("1234.56"), frSpaceFormat!!.amount)
    }

    @Test
    fun `PARSE-7 Turkish locale does not break ASCII keyword matching`() {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            val ts = 1_750_000_000_000L

            val hdfc = HDFCBankParser().parse(
                "INR 500.00 debited from A/c XX1234 on 01-01-26 to SWIGGY. UPI Ref 123456789012.",
                "HDFCBK",
                ts
            )
            assertNotNull(hdfc, "HDFCBankParser should parse under tr-TR locale")
            assertEquals(TransactionType.EXPENSE, hdfc!!.type)

            val ippb = IPPBParser().parse(
                "Your IPPB A/c X1234 is CREDITED with Rs.250.00 on 12-03-2026.",
                "AX-IPBMSG-S",
                ts
            )
            assertNotNull(ippb, "IPPBParser should parse under tr-TR locale")
            assertEquals(TransactionType.INCOME, ippb!!.type)
        } finally {
            Locale.setDefault(original)
        }
    }

    @Test
    fun `PARSE-8 EverestBankParser does not greedily match arbitrary 7-10 digit senders`() {
        val parser = EverestBankParser()
        assertFalse(parser.canHandle("1234567"))
        assertFalse(parser.canHandle("69248400"))
        assertTrue(parser.canHandle("9812345678"))
        assertTrue(parser.canHandle("EBL_ALERT"))
    }

    @Test
    fun `PARSE-9 BankParser rejects zero and negative amounts`() {
        val parser = HDFCBankParser()
        val ts = 1_750_000_000_000L

        val zeroTx = parser.parse(
            "INR 0.00 debited from A/c XX1234 on 01-01-26 to TEST.",
            "HDFCBK",
            ts
        )
        assertNull(zeroTx, "Zero amount transaction should be rejected")
    }

    @Test
    fun `PARSE-10 DiscoverCardParser merchant regex does not suffer ReDoS`() {
        val parser = DiscoverCardParser()
        val adversarial = "Discover Card Alert: A transaction of $25.00 at " +
            "WORD ".repeat(200) +
            "without_terminator"
        val startNs = System.nanoTime()
        parser.parse(adversarial, "347268", 1_750_000_000_000L)
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000
        assertTrue(elapsedMs < 500, "Expected fast regex execution, took ${elapsedMs}ms")
    }
}
