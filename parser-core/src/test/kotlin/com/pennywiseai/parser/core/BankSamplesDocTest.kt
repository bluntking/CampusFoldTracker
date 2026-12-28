package com.pennywiseai.parser.core

import com.pennywiseai.parser.core.bank.BankParserFactory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.math.BigDecimal

/**
 * Validates that anonymized SMS samples harvested from `parser-core/src/test/kotlin`
 * compile/parse cleanly via the live [BankParserFactory], pass anonymization and quality
 * gates, and achieve broad parser coverage across registered bank parsers.
 */
class BankSamplesDocTest {

    private data class Sample(
        val bank: String,
        val sender: String,
        val message: String,
        val currency: String,
        val amount: String,
        val type: String,
        val merchant: String?,
        val accountLast4: String?,
        val reference: String?,
        val balance: String?,
    ) {
        /** More populated fields = a richer representative sample. */
        val richness: Int
            get() = listOf(merchant, accountLast4, reference, balance).count { it != null }
    }

    private fun repoRoot(): File {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").exists()) return dir
            dir = dir.parentFile
        }
        error("Could not locate the repository root")
    }

    /** Unescapes a Kotlin double-quoted literal's contents. */
    private fun unescape(raw: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c == '\\' && i + 1 < raw.length) {
                when (val n = raw[i + 1]) {
                    'n' -> sb.append('\n')
                    't' -> sb.append('\t')
                    'r' -> sb.append('\r')
                    '"' -> sb.append('"')
                    '\\' -> sb.append('\\')
                    '$' -> sb.append('$')
                    else -> sb.append(n)
                }
                i += 2
            } else {
                sb.append(c); i++
            }
        }
        return sb.toString()
    }

    // --- Quality gates -------------------------------------------------------------

    /** Merchant that is really an account reference, or otherwise not a name. */
    private fun merchantLooksWrong(m: String?): Boolean {
        if (m == null) return false
        val t = m.trim()
        return t.isEmpty() ||
            t.length < 2 ||
            Regex("""^(a/c|acct?|account|ac)\b""", RegexOption.IGNORE_CASE).containsMatchIn(t) ||
            Regex("""^[\dxX*•\s.-]+$""").matches(t)
    }

    /** Last-4 has to actually be trailing digits (masking chars allowed). */
    private fun last4LooksWrong(v: String?): Boolean {
        if (v == null) return false
        return !Regex("""^[\dxX*•]{2,6}$""").matches(v.trim())
    }

    /** Test fixtures use sentinels like 999999999; they read as broken in a sample. */
    private fun balanceLooksLikePlaceholder(v: String?): Boolean {
        if (v == null) return false
        val digits = v.substringBefore('.').trimStart('-')
        return digits.length > 8 || Regex("""^(9{5,}|0+)$""").matches(digits)
    }

    // --- Anonymization gate --------------------------------------------------------

    private val personalEmailPattern = Regex(
        """[\w.+-]+@(?:gmail|googlemail|yahoo|ymail|outlook|hotmail|live|icloud|proton(?:mail)?|rediffmail|aol|zoho)\.[a-z.]+""",
        RegexOption.IGNORE_CASE,
    )

    private fun containsPersonalData(message: String): Boolean =
        personalEmailPattern.containsMatchIn(message)

    // `message = "..."` / `sender = "..."`, tolerating escaped quotes inside.
    private val messageRe = Regex("""message\s*=\s*"((?:[^"\\]|\\.)*)"""")
    private val senderRe = Regex("""sender\s*=\s*"((?:[^"\\]|\\.)*)"""")

    /** Test-case constructors in the suite. `SimpleTestCase` orders its arguments
     *  sender-then-message; `ParserTestCase` does the opposite. */
    private val caseHeads = listOf("ParserTestCase(", "SimpleTestCase(")

    /**
     * Returns the span of one balanced `(...)` argument list starting at [open], skipping
     * over string literals so a bracket inside a message body can't end the block early.
     */
    private fun blockEnd(source: String, open: Int): Int {
        var depth = 0
        var i = open
        var inString = false
        while (i < source.length) {
            val c = source[i]
            when {
                inString && c == '\\' -> i++
                c == '"' -> inString = !inString
                inString -> {}
                c == '(' -> depth++
                c == ')' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
            i++
        }
        return -1
    }

    /**
     * Pairs each message with the sender declared in the SAME test-case block.
     */
    private fun harvest(source: String): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        for (head in caseHeads) {
            var from = 0
            while (true) {
                val start = source.indexOf(head, from)
                if (start < 0) break
                val open = start + head.length - 1
                val end = blockEnd(source, open)
                if (end < 0) break
                from = end + 1

                val block = source.substring(open, end)
                val msg = messageRe.find(block)?.groupValues?.get(1)?.let(::unescape) ?: continue
                val sender = senderRe.find(block)?.groupValues?.get(1)?.let(::unescape) ?: continue
                if (sender.isNotBlank()) out.add(sender to msg)
            }
        }
        return out
    }

    private fun buildSamples(): Map<String, Sample> {
        val testRoot = File(repoRoot(), "parser-core/src/test/kotlin")
        val best = mutableMapOf<String, Sample>()

        testRoot.walkTopDown().filter { it.extension == "kt" }.forEach { file ->
            harvest(file.readText()).forEach { (sender, message) ->
                if (message.length !in 40..260 || message.contains('\n')) return@forEach
                if (containsPersonalData(message)) return@forEach
                val parser = BankParserFactory.getParser(sender) ?: return@forEach
                val parsed = runCatching { parser.parse(message, sender, FIXED_TIMESTAMP) }
                    .getOrNull() ?: return@forEach

                if (parsed.amount.signum() <= 0) return@forEach
                if (merchantLooksWrong(parsed.merchant)) return@forEach
                if (last4LooksWrong(parsed.accountLast4)) return@forEach

                val balance = parsed.balance?.toPlainString()
                    ?.takeUnless { balanceLooksLikePlaceholder(it) }

                val sample = Sample(
                    bank = parser.getBankName(),
                    sender = sender,
                    message = message,
                    currency = parsed.currency ?: parser.getCurrency(),
                    amount = parsed.amount.toPlainString(),
                    type = parsed.type.name,
                    merchant = parsed.merchant,
                    accountLast4 = parsed.accountLast4,
                    reference = parsed.reference,
                    balance = balance,
                )

                val current = best[sample.bank]
                val better = current == null ||
                    sample.richness > current.richness ||
                    (sample.richness == current.richness && sample.message < current.message)
                if (better) best[sample.bank] = sample
            }
        }
        return best.toSortedMap()
    }

    @Test
    fun `harvest never pairs a message with another block's sender`() {
        val source = """
            val a = listOf(
                ParserTestCase(
                    name = "uob",
                    message = "UOB: Card transaction 3,200.00 THB at AMAZON Bal 22,400.00 THB",
                    sender = "UOB",
                    expected = ExpectedTransaction(amount = BigDecimal("3200.00")),
                ),
                SimpleTestCase(
                    bankName = "CIMB Thai",
                    sender = "CIMB",
                    message = "CIMB: Transfer received 6,000.00 THB A/C x5566",
                ),
            )
        """.trimIndent()

        val senderOf = harvest(source).associate { (sender, message) -> message to sender }
        assertEquals(2, senderOf.size, "both test-case shapes should be harvested")
        assertEquals(
            "UOB",
            senderOf.entries.first { it.key.startsWith("UOB:") }.value,
            "a UOB message must stay paired with the UOB sender"
        )
        assertEquals(
            "CIMB",
            senderOf.entries.first { it.key.startsWith("CIMB:") }.value,
            "a CIMB message must stay paired with the CIMB sender"
        )
    }

    @Test
    fun `harvested bank samples parse cleanly and meet anonymization, quality, and coverage gates`() {
        val registeredCount = BankParserFactory.getAllParsers().size
        val samples = buildSamples()

        assertTrue(samples.isNotEmpty(), "Expected harvested bank samples to be non-empty")
        assertTrue(
            samples.size >= registeredCount / 2,
            "Expected harvested samples (${samples.size}) to cover at least half of registered parsers ($registeredCount)"
        )

        samples.values.forEach { sample ->
            assertTrue(sample.bank.isNotBlank(), "Sample bank name must be non-blank")
            assertTrue(sample.sender.isNotBlank(), "Sample sender must be non-blank")
            assertTrue(sample.currency.isNotBlank(), "Sample currency must be non-blank")
            assertTrue(
                BigDecimal(sample.amount) > BigDecimal.ZERO,
                "Sample amount for ${sample.bank} must be positive"
            )
            assertFalse(
                containsPersonalData(sample.message),
                "Sample for ${sample.bank} failed anonymization gate"
            )
            assertFalse(
                merchantLooksWrong(sample.merchant),
                "Sample merchant '${sample.merchant}' for ${sample.bank} failed quality gate"
            )
            assertFalse(
                last4LooksWrong(sample.accountLast4),
                "Sample accountLast4 '${sample.accountLast4}' for ${sample.bank} failed quality gate"
            )
            assertFalse(
                balanceLooksLikePlaceholder(sample.balance),
                "Sample balance '${sample.balance}' for ${sample.bank} failed placeholder gate"
            )

            val parser = BankParserFactory.getParser(sample.sender)
            assertNotNull(parser, "BankParserFactory must resolve parser for '${sample.sender}'")
            val reparsed = parser!!.parse(sample.message, sample.sender, FIXED_TIMESTAMP)
            assertNotNull(reparsed, "Harvested sample for ${sample.bank} must re-parse via BankParserFactory")
            assertEquals(sample.bank, reparsed!!.bankName)
            assertEquals(sample.currency, reparsed.currency)
            assertEquals(BigDecimal(sample.amount), reparsed.amount)
            assertEquals(sample.type, reparsed.type.name)
            assertEquals(sample.merchant, reparsed.merchant)
            assertEquals(sample.accountLast4, reparsed.accountLast4)
            assertEquals(sample.reference, reparsed.reference)
        }
    }

    private companion object {
        const val FIXED_TIMESTAMP = 1_750_000_000_000L
    }
}
