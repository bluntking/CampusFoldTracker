package com.campusfold.tracker.statement

/**
 * Extensible parser interface for bank/card statements in CSV/TSV or PDF text form.
 * Implementations are pure Kotlin (no Android framework dependencies) so they can be
 * thoroughly unit-tested on the JVM.
 */
interface BankStatementParser {
    val id: String
    val bankName: String
    fun canParseCsv(headersAndPreamble: List<String>): Boolean = false
    fun parseCsv(rows: List<List<String>>, rawLines: List<String>): ParsedStatement? = null
    fun canParsePdfText(text: String): Boolean = false
    fun parsePdfText(text: String): ParsedStatement? = null
}
