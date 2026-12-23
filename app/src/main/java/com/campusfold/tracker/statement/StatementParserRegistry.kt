package com.campusfold.tracker.statement

/**
 * Central registry of supported [BankStatementParser] implementations.
 *
 * Credit Card parsers are registered before Savings/Current parsers for the same bank
 * because CC statements often contain the bank name plus card-specific markers that
 * should take priority.
 */
object StatementParserRegistry {

    private val parsers: List<BankStatementParser> = listOf(
        AxisCreditCardStatementParser,
        AxisSavingsStatementParser
    )

    fun registeredParsers(): List<BankStatementParser> = parsers

    fun parseCsv(rows: List<List<String>>, rawLines: List<String>): ParsedStatement? {
        val headersAndPreamble = buildList {
            rawLines.take(40).forEach { line ->
                if (line.isNotBlank()) add(line)
            }
            rows.take(25).forEach { row ->
                val joined = row.joinToString(" | ") { it.trim() }.trim()
                if (joined.isNotEmpty()) add(joined)
            }
        }
        for (parser in parsers) {
            if (parser.canParseCsv(headersAndPreamble)) {
                val parsed = parser.parseCsv(rows, rawLines)
                if (parsed != null) return parsed
            }
        }
        // Fallback pass: allow a parser to inspect full rows even if preamble heuristics missed
        for (parser in parsers) {
            val parsed = parser.parseCsv(rows, rawLines)
            if (parsed != null && parsed.rows.isNotEmpty()) return parsed
        }
        return null
    }

    fun parsePdfText(text: String): ParsedStatement? {
        if (text.isBlank()) return null
        for (parser in parsers) {
            if (parser.canParsePdfText(text)) {
                val parsed = parser.parsePdfText(text)
                if (parsed != null) return parsed
            }
        }
        return null
    }
}
