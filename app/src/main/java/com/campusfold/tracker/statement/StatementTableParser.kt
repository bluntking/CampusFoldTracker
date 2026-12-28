/*
 * Ported and adapted from sarim2000/pennywiseai-tracker (AGPL-3.0).
 * Original path: app/src/main/java/com/pennywiseai/tracker/data/statement/StatementTable.kt
 *
 * Adapted to use org.json.JSONObject instead of kotlinx.serialization so CampusFold
 * needs no extra serialization Gradle plugin.
 */
package com.campusfold.tracker.statement

import com.opencsv.CSVReaderBuilder
import com.opencsv.RFC4180ParserBuilder
import com.pennywiseai.parser.core.ParsedTransaction
import com.pennywiseai.parser.core.TransactionType
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.StringReader
import java.math.BigDecimal
import java.math.MathContext
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.text.ParsePosition
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * How a bank's spreadsheet statement maps onto transactions: which row holds
 * the column names and which column is which. Saved per header signature in
 * DataStore via [StatementTableParser.encodeMappings] / [StatementTableParser.decodeMappings].
 */
data class StatementColumnMapping(
    val headerRow: Int = 0,
    val dateColumn: Int = NONE,
    /** One of [StatementTableParser.DATE_FORMATS]; null = detect from the column. */
    val dateFormat: String? = null,
    val descriptionColumn: Int = NONE,
    /** Single signed amount (with an optional Dr/Cr [typeColumn])… */
    val amountColumn: Int = NONE,
    val typeColumn: Int = NONE,
    /** …or separate debit and credit columns. */
    val debitColumn: Int = NONE,
    val creditColumn: Int = NONE,
    val balanceColumn: Int = NONE,
    /** Cheque/UTR/reference number; a UPI/IMPS/NEFT reference in the narration is used when absent. */
    val referenceColumn: Int = NONE,
    val accountBankName: String? = null,
    val accountLast4: String? = null
) {
    val usesDebitCredit: Boolean get() = debitColumn != NONE || creditColumn != NONE
    val isComplete: Boolean get() = dateColumn != NONE && (amountColumn != NONE || usesDebitCredit)

    companion object {
        const val NONE = -1
    }
}

data class StatementAccount(val bankName: String, val last4: String?, val currency: String = "INR")

/** A cell's amount; [negative] is null when nothing (sign, Dr/Cr, brackets) marked it. */
data class CellAmount(val value: BigDecimal, val negative: Boolean?)

data class TableParseResult(val transactions: List<ParsedTransaction>, val skippedRows: Int)

/** Pure: spreadsheet rows + a [StatementColumnMapping] -> transactions. */
object StatementTableParser {

    /** Formats offered in the picker, in auto-detect priority (day-first before month-first). */
    val DATE_FORMATS = listOf(
        "dd/MM/yyyy", "dd-MM-yyyy", "dd.MM.yyyy", "dd/MM/yy", "dd-MM-yy",
        "dd-MMM-yy", "dd-MMM-yyyy", "dd MMM yyyy", "dd MMM yy", "dd/MMM/yyyy",
        "yyyy-MM-dd", "yyyy/MM/dd", "MM/dd/yyyy", "MMM dd, yyyy"
    )

    const val EXCEL_SERIAL = "excel-serial"
    private val YEARS = 1990..2100
    private val YEAR_APOSTROPHE = Regex("""['\u2018\u2019](?=\d{2}(?!\d))""")

    const val STATEMENT_SENDER = "STATEMENT"
    private const val HEADER_SCAN_ROWS = 50
    private const val MAX_MERCHANT = 60
    private val REFERENCE = Regex("""(?<!\d)\d{12}(?!\d)""")
    private val CHANNEL_REFERENCE = Regex("""^(?:UPI|IMPS|NEFT|RTGS)[/\-: ]+([A-Za-z0-9]*\d[A-Za-z0-9]{5,})""", RegexOption.IGNORE_CASE)
    private val REFERENCE_TOKEN = Regex("""[A-Za-z0-9]{6,32}""")
    private val DIRECTION_HEADERS = listOf("dr/cr", "cr/dr", "dr / cr", "cr / dr", "debit/credit", "credit/debit")
    private val WHITESPACE = Regex("""\s+""")
    private val CHANNELS = setOf("UPI", "IMPS", "NEFT", "RTGS", "POS", "ACH", "NACH", "BIL", "VIN", "MMT", "CMS", "INF")
    private val IFSC = Regex("""[A-Z]{4}0[A-Z0-9]{6}""")
    private val LEADING_MINUS = Regex("""^[^\d]*-""")
    private val TRAILING_DR_CR = Regex("""(?i)(?<![a-z])(dr|cr)\.?(?:\s*\(\d+\))*\s*$""")
    private val FIRST_NUMERIC_TOKEN = Regex("""\d[\d.,]*|\.\d+""")
    private val PLAIN_NUMBER = Regex("""[+-]?\d{1,20}(\.\d{1,20})?([eE][+-]?\d{1,2})?""")
    private val EXPONENT = Regex("""\d[eE][+-]?\d""")
    private const val MAX_INTEGER_DIGITS = 13

    // ── Reading ──────────────────────────────────────────────────────────────

    class LegacyXlsException :
        IllegalArgumentException("Legacy .xls files are not supported. Save your statement as .xlsx or .csv and try again.")

    /** .xlsx (zip) or CSV text, told apart by content, not by file name. */
    fun readTable(bytes: ByteArray): List<List<String>> = when {
        bytes.startsWith(0x50, 0x4B, 0x03, 0x04) -> XlsxReader.readRows(ByteArrayInputStream(bytes))
        bytes.startsWith(0xD0, 0xCF, 0x11, 0xE0) -> throw LegacyXlsException()
        else -> readCsv(decodeCsvText(bytes))
    }

    internal fun decodeCsvText(bytes: ByteArray): String {
        if (bytes.startsWith(0xFF, 0xFE)) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE).removePrefix("\uFEFF")
        }
        if (bytes.startsWith(0xFE, 0xFF)) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE).removePrefix("\uFEFF")
        }
        val offset = if (bytes.startsWith(0xEF, 0xBB, 0xBF)) 3 else 0
        return try {
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(bytes, offset, bytes.size - offset)).toString().removePrefix("\uFEFF")
        } catch (_: CharacterCodingException) {
            String(bytes, offset, bytes.size - offset, Charset.forName("windows-1252")).removePrefix("\uFEFF")
        }
    }

    fun readCsv(text: String): List<List<String>> {
        val separator = detectSeparator(text.lineSequence().take(30).joinToString("\n"))
        val reader = CSVReaderBuilder(StringReader(text))
            .withCSVParser(RFC4180ParserBuilder().withSeparator(separator).build())
            .build()
        val rows = reader.use { r ->
            generateSequence { r.readNext() }.take(XlsxReader.MAX_ROWS + 1).map { it.toList() }.toList()
        }
        if (rows.size > XlsxReader.MAX_ROWS) throw TooManyRowsException()
        return rows
    }

    internal fun detectSeparator(sample: String): Char {
        val counts = IntArray(3)
        var quoted = false
        for (ch in sample) {
            when {
                ch == '"' -> quoted = !quoted
                quoted -> Unit
                ch == ',' -> counts[0]++
                ch == ';' -> counts[1]++
                ch == '\t' -> counts[2]++
            }
        }
        return ",;\t"[counts.indices.maxBy { counts[it] }]
    }

    class TooManyRowsException :
        IllegalArgumentException("This statement has more than ${XlsxReader.MAX_ROWS} rows. Export a shorter period and import that.")

    private fun ByteArray.startsWith(vararg magic: Int) =
        size >= magic.size && magic.indices.all { this[it] == magic[it].toByte() }

    // ── Header + mapping ────────────────────────────────────────────────────

    fun signature(row: List<String>): String =
        row.map { it.trim().lowercase(Locale.ROOT).replace(WHITESPACE, " ") }
            .dropLastWhile { it.isEmpty() }
            .joinToString("|")

    fun findSavedMapping(rows: List<List<String>>, saved: Map<String, StatementColumnMapping>): StatementColumnMapping? {
        if (saved.isEmpty()) return null
        for (i in 0 until minOf(HEADER_SCAN_ROWS, rows.size)) {
            val sig = signature(rows[i])
            if (sig.isNotEmpty()) saved[sig]?.let { return it.copy(headerRow = i) }
        }
        return null
    }

    fun preamble(rows: List<List<String>>, headerRow: Int): String =
        rows.take(headerRow).joinToString("\n") { row -> row.filter { it.isNotBlank() }.joinToString(" ") }

    fun namesAccount(preamble: String, last4: String): Boolean {
        if (last4.length < 3 || last4.any { !it.isDigit() }) return false
        val digits = Regex.escape(last4)
        return Regex("""(?<![A-Za-z])[Xx*•][Xx*• ]*+$digits(?!\d)""").containsMatchIn(preamble) ||
            Regex("""(?i)(?:a/c|acc(?:oun)?t|acct|card)(?: ?(?:no|number|num)\b| ending(?: in)?)?\.?[ :#-]*[Xx*•.\d -]*?$digits(?!\d)""")
                .containsMatchIn(preamble)
    }

    fun guessHeaderRow(rows: List<List<String>>): Int {
        val scan = rows.take(HEADER_SCAN_ROWS)
        scan.indexOfFirst { row ->
            row.count { it.isNotBlank() } >= 3 && row.any { "date" in it.lowercase(Locale.ROOT) }
        }.takeIf { it >= 0 }?.let { return it }
        return scan.indices.maxByOrNull { scan[it].count { c -> c.isNotBlank() } } ?: 0
    }

    fun guessMapping(rows: List<List<String>>, headerRow: Int = guessHeaderRow(rows)): StatementColumnMapping {
        val header = rows.getOrNull(headerRow).orEmpty().map { it.trim().lowercase(Locale.ROOT) }
        fun find(vararg keys: String, exact: Set<String> = emptySet()): Int =
            keys.firstNotNullOfOrNull { k -> header.indexOfFirst { k in it }.takeIf { it >= 0 } }
                ?: header.indexOfFirst { it in exact }.takeIf { it >= 0 }
                ?: StatementColumnMapping.NONE

        val debit = find("debit", "withdrawal", "paid out", exact = setOf("dr"))
        val credit = find("credit", "deposit", "paid in", exact = setOf("cr"))
        val separate = debit != StatementColumnMapping.NONE && credit != StatementColumnMapping.NONE && debit != credit
        return StatementColumnMapping(
            headerRow = headerRow,
            dateColumn = find("transaction date", "txn date", "tran date", "date"),
            descriptionColumn = find("narration", "description", "particulars", "details", "remarks"),
            amountColumn = if (separate) StatementColumnMapping.NONE else find("amount", "amt"),
            typeColumn = if (separate) StatementColumnMapping.NONE else guessTypeColumn(rows, headerRow, header),
            debitColumn = if (separate) debit else StatementColumnMapping.NONE,
            creditColumn = if (separate) credit else StatementColumnMapping.NONE,
            balanceColumn = find("balance"),
            referenceColumn = find("utr", "ref no", "ref.", "reference", "chq", "cheque", "ref")
        )
    }

    private fun guessTypeColumn(rows: List<List<String>>, headerRow: Int, header: List<String>): Int =
        header.indices.firstOrNull { i ->
            when {
                DIRECTION_HEADERS.any { it in header[i] } -> holdsDirections(rows, headerRow, i, outOfTen = 0)
                "type" in header[i] -> holdsDirections(rows, headerRow, i, outOfTen = 9)
                else -> false
            }
        } ?: StatementColumnMapping.NONE

    private fun holdsDirections(rows: List<List<String>>, headerRow: Int, column: Int, outOfTen: Int): Boolean {
        val cells = rows.drop(headerRow + 1).map { it.cell(column) }.filter { it.isNotBlank() }.take(200)
        val directions = cells.count { directionWord(it) != null }
        return directions > 0 && directions * 10 >= cells.size * outOfTen
    }

    internal fun directionWord(raw: String): Boolean? =
        when (raw.trim().lowercase(Locale.ROOT).replace(".", "")) {
            "dr", "d", "debit", "withdrawal" -> true
            "cr", "c", "credit", "deposit" -> false
            else -> null
        }

    fun encodeMappings(mappings: Map<String, StatementColumnMapping>): String {
        val root = JSONObject()
        for ((sig, mapping) in mappings) {
            val obj = JSONObject().apply {
                put("headerRow", mapping.headerRow)
                put("dateColumn", mapping.dateColumn)
                if (mapping.dateFormat != null) put("dateFormat", mapping.dateFormat)
                put("descriptionColumn", mapping.descriptionColumn)
                put("amountColumn", mapping.amountColumn)
                put("typeColumn", mapping.typeColumn)
                put("debitColumn", mapping.debitColumn)
                put("creditColumn", mapping.creditColumn)
                put("balanceColumn", mapping.balanceColumn)
                put("referenceColumn", mapping.referenceColumn)
                if (mapping.accountBankName != null) put("accountBankName", mapping.accountBankName)
                if (mapping.accountLast4 != null) put("accountLast4", mapping.accountLast4)
            }
            root.put(sig, obj)
        }
        return root.toString()
    }

    fun decodeMappings(raw: String?): Map<String, StatementColumnMapping> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val root = JSONObject(raw)
            val result = LinkedHashMap<String, StatementColumnMapping>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val sig = keys.next()
                val obj = root.optJSONObject(sig) ?: continue
                result[sig] = StatementColumnMapping(
                    headerRow = obj.optInt("headerRow", 0),
                    dateColumn = obj.optInt("dateColumn", StatementColumnMapping.NONE),
                    dateFormat = if (obj.has("dateFormat") && !obj.isNull("dateFormat")) obj.optString("dateFormat").takeIf(String::isNotBlank) else null,
                    descriptionColumn = obj.optInt("descriptionColumn", StatementColumnMapping.NONE),
                    amountColumn = obj.optInt("amountColumn", StatementColumnMapping.NONE),
                    typeColumn = obj.optInt("typeColumn", StatementColumnMapping.NONE),
                    debitColumn = obj.optInt("debitColumn", StatementColumnMapping.NONE),
                    creditColumn = obj.optInt("creditColumn", StatementColumnMapping.NONE),
                    balanceColumn = obj.optInt("balanceColumn", StatementColumnMapping.NONE),
                    referenceColumn = obj.optInt("referenceColumn", StatementColumnMapping.NONE),
                    accountBankName = if (obj.has("accountBankName") && !obj.isNull("accountBankName")) obj.optString("accountBankName").takeIf(String::isNotBlank) else null,
                    accountLast4 = if (obj.has("accountLast4") && !obj.isNull("accountLast4")) obj.optString("accountLast4").takeIf(String::isNotBlank) else null
                )
            }
            result
        }.getOrElse { emptyMap() }
    }

    // ── Cells ────────────────────────────────────────────────────────────────

    fun parseAmount(raw: String?): CellAmount? {
        var s = raw?.trim()?.replace('\u00A0', ' ').orEmpty()
        if (s.isEmpty()) return null
        if (PLAIN_NUMBER.matches(s)) {
            val n = BigDecimal(s)
            if (n.precision() - n.scale() > MAX_INTEGER_DIGITS) return null
            val money = n.round(MathContext(15)).stripTrailingZeros().let { if (it.scale() < 2) it.setScale(2) else it }
            return CellAmount(money.abs(), if (n.signum() < 0) true else if (s.startsWith("+")) false else null)
        }
        if (EXPONENT.containsMatchIn(s)) return null
        var negative: Boolean? = null
        TRAILING_DR_CR.find(s)?.let { match ->
            negative = match.groupValues[1].equals("dr", ignoreCase = true)
            s = s.substring(0, match.range.first)
        }
        s = s.trim()
        if (negative == null) {
            if (s.startsWith("(") && s.endsWith(")")) negative = true
            else if (LEADING_MINUS.containsMatchIn(s) || s.endsWith("-")) negative = true
            else if (s.startsWith("+")) negative = false
        }
        var digits = FIRST_NUMERIC_TOKEN.find(s)?.value?.trimEnd('.', ',') ?: return null
        if (digits.none { it.isDigit() }) return null
        val lastComma = digits.lastIndexOf(',')
        val lastDot = digits.lastIndexOf('.')
        digits = if (lastComma > lastDot && digits.length - lastComma - 1 in 1..2) {
            digits.replace(".", "").replace(',', '.')
        } else {
            digits.replace(",", "")
        }
        val value = digits.toBigDecimalOrNull() ?: return null
        if (value.precision() - value.scale() > MAX_INTEGER_DIGITS) return null
        return CellAmount(value, negative)
    }

    private val formatterCache = ConcurrentHashMap<String, DateTimeFormatter>()

    private fun formatter(pattern: String): DateTimeFormatter = formatterCache.getOrPut(pattern) {
        val lenient = pattern.replace("dd", "d").replace(Regex("""(?<!M)MM(?!M)"""), "M")
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(lenient).toFormatter(Locale.ENGLISH)
    }

    fun parseDate(raw: String?, pattern: String?): LocalDate? {
        val text = raw?.trim().orEmpty().replace(YEAR_APOSTROPHE, "")
        if (text.isEmpty() || pattern == null) return null
        if (pattern == EXCEL_SERIAL) {
            val serial = text.toDoubleOrNull()?.takeIf { it in SERIAL_RANGE } ?: return null
            return EXCEL_EPOCH.plusDays(serial.toLong())
        }
        val position = ParsePosition(0)
        val parsed = runCatching { formatter(pattern).parse(text, position) }.getOrNull() ?: return null
        if (position.errorIndex >= 0) return null
        val rest = text.substring(position.index)
        if (rest.isNotEmpty() && !rest[0].isWhitespace() && rest[0] != 'T' && rest[0] != ',') return null
        return runCatching { LocalDate.from(parsed) }.getOrNull()?.takeIf { it.year in YEARS }
    }

    fun detectDateFormat(cells: List<String>): String? {
        val filled = cells.filter { it.isNotBlank() }.take(200)
        if (filled.isEmpty()) return null
        if (filled.count { it.trim().toDoubleOrNull() != null } * 2 > filled.size) return EXCEL_SERIAL
        val sample = filled.filter { it.trim().toDoubleOrNull() == null }
        return DATE_FORMATS
            .map { f -> f to sample.count { parseDate(it, f) != null } }
            .filter { it.second > 0 }
            .maxByOrNull { it.second }?.first
    }

    // ── Rows -> transactions ────────────────────────────────────────────────

    fun effectiveDateFormat(rows: List<List<String>>, mapping: StatementColumnMapping): String? =
        mapping.dateFormat ?: detectDateFormat(rows.drop(mapping.headerRow + 1).map { it.cell(mapping.dateColumn) })

    fun parse(rows: List<List<String>>, mapping: StatementColumnMapping, account: StatementAccount): TableParseResult {
        val format = effectiveDateFormat(rows, mapping)
        val seen = HashMap<String, Int>()
        var skipped = 0
        val parsed = rows.drop(mapping.headerRow + 1).mapNotNull { row ->
            if (row.all { it.isBlank() }) return@mapNotNull null
            val txn = parseRow(row, mapping, format, account, seen)
            if (txn == null) skipped++
            txn
        }
        val dates = parsed.map { dateOf(it) }
        val isolated = (if (dates.size < 3) emptySet() else isolatedDates(dates.sorted()))
            .takeIf { set -> dates.count { it in set } * 4 < dates.size }
            .orEmpty()
        val transactions = parsed.filterIndexed { i, _ -> dates[i] !in isolated }
        return TableParseResult(transactions, skipped + parsed.size - transactions.size)
    }

    fun dateOf(row: ParsedTransaction): LocalDate =
        Instant.ofEpochMilli(row.timestamp).atZone(ZoneId.systemDefault()).toLocalDate()

    private fun isolatedDates(sorted: List<LocalDate>): Set<LocalDate> {
        fun farApart(a: LocalDate?, b: LocalDate?) = a == null || b == null || ChronoUnit.DAYS.between(a, b) > ISOLATION_DAYS
        return sorted.indices
            .filter { i -> farApart(sorted.getOrNull(i - 1), sorted[i]) && farApart(sorted[i], sorted.getOrNull(i + 1)) }
            .mapTo(HashSet()) { sorted[it] }
    }

    private fun parseRow(
        row: List<String>,
        mapping: StatementColumnMapping,
        format: String?,
        account: StatementAccount,
        seen: MutableMap<String, Int>
    ): ParsedTransaction? {
        val date = parseDate(row.cell(mapping.dateColumn), format) ?: return null
        val (amount, type) = amountAndType(row, mapping) ?: return null
        val balance = parseAmount(row.cell(mapping.balanceColumn))?.let { if (it.negative == true) it.value.negate() else it.value }
        val description = row.cell(mapping.descriptionColumn).trim().replace(WHITESPACE, " ")

        val direction = if (type == TransactionType.INCOME) "Cr" else "Dr"
        val key = listOf(date, description, amount.toPlainString(), direction, balance?.toPlainString(), account.bankName, account.last4)
            .joinToString("|")
        val occurrence = seen.merge(key, 1, Int::plus)!! - 1
        val body = buildString {
            append("$date · $description · $direction ${amount.toPlainString()}")
            balance?.let { append(" · balance ${it.toPlainString()}") }
            append(" · ${account.bankName}${account.last4?.let { " $it" }.orEmpty()}")
            if (occurrence > 0) append(" · #${occurrence + 1}")
        }

        return ParsedTransaction(
            amount = amount,
            type = type,
            merchant = merchantFrom(description),
            reference = referenceFrom(row.cell(mapping.referenceColumn), description),
            accountLast4 = account.last4,
            balance = balance,
            smsBody = body,
            sender = STATEMENT_SENDER,
            timestamp = date.atTime(LocalTime.NOON).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
            bankName = account.bankName,
            currency = account.currency
        )
    }

    internal fun merchantFrom(description: String): String? {
        val parts = description.split('/').map { it.trim() }.filter { it.isNotEmpty() }
        val payee = if (parts.size >= 2 && parts[0].uppercase(Locale.ROOT) in CHANNELS) {
            parts.drop(1).firstOrNull { p -> p.any(Char::isLetter) && '@' !in p && !IFSC.matches(p) }
        } else {
            null
        }
        return (payee ?: description).take(MAX_MERCHANT).ifBlank { null }
    }

    internal fun referenceFrom(referenceCell: String, description: String): String? {
        referenceCell.trim().takeIf { REFERENCE_TOKEN.matches(it) && it.any(Char::isDigit) }?.let { return it }
        CHANNEL_REFERENCE.find(description)?.let { return it.groupValues[1] }
        return REFERENCE.findAll(description).lastOrNull()?.value
    }

    private fun amountAndType(row: List<String>, mapping: StatementColumnMapping): Pair<BigDecimal, TransactionType>? {
        if (mapping.usesDebitCredit) {
            val debit = parseAmount(row.cell(mapping.debitColumn))?.value?.abs()
            val credit = parseAmount(row.cell(mapping.creditColumn))?.value?.abs()
            return when {
                debit != null && debit.signum() > 0 -> debit to TransactionType.EXPENSE
                credit != null && credit.signum() > 0 -> credit to TransactionType.INCOME
                else -> null
            }
        }
        val cell = parseAmount(row.cell(mapping.amountColumn)) ?: return null
        if (cell.value.signum() == 0) return null
        val typed = directionWord(row.cell(mapping.typeColumn))
        val debit = typed ?: cell.negative ?: return null
        val type = if (debit) TransactionType.EXPENSE else TransactionType.INCOME
        return cell.value.abs() to type
    }

    private fun List<String>.cell(index: Int): String = if (index < 0) "" else getOrNull(index).orEmpty()

    private val EXCEL_EPOCH: LocalDate = LocalDate.of(1899, 12, 30)
    private val SERIAL_RANGE: ClosedFloatingPointRange<Double> =
        ChronoUnit.DAYS.between(EXCEL_EPOCH, LocalDate.of(YEARS.first, 1, 1)).toDouble()
            .rangeTo(ChronoUnit.DAYS.between(EXCEL_EPOCH, LocalDate.of(YEARS.last, 12, 31)).toDouble())
    private const val ISOLATION_DAYS = 366L
}
