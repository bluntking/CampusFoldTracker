package com.campusfold.tracker.statement

import com.campusfold.tracker.parser.model.Direction
import java.util.Locale

/**
 * Parser for Axis Bank Credit Card statements (CSV/TSV and PDF text).
 */
object AxisCreditCardStatementParser : BankStatementParser {

    override val id: String = "axis_credit_card"
    override val bankName: String = "Axis Bank"

    private val CC_MARKERS = listOf(
        "credit card",
        "total payment due",
        "total amount due",
        "minimum payment due",
        "minimum amount due",
        "merchant category",
        "card no",
        "card number"
    )

    private val TOTAL_DUE_REGEX = Regex(
        """(?i)(?:total\s+payment\s+due|total\s+amount\s+due)\s*[:\-]?\s*(?:INR|Rs\.?|₹)?\s*([\d,]+(?:\.\d{1,2})?)\s*(CR|DR)?"""
    )

    private val STATEMENT_DATE_REGEX = Regex(
        """(?i)(?:statement\s+(?:generation\s+)?date|billing\s+date)\s*[:\-]?\s*(\d{1,2}[-/\s][A-Za-z0-9]{2,3}[-/\s]\d{2,4})"""
    )

    private val PERIOD_REGEX = Regex(
        """(?i)(?:statement\s+period|period)\s*[:\-]?\s*(\d{1,2}[-/\s][A-Za-z0-9]{2,3}[-/\s]\d{2,4})\s+(?:to\s*:?|[-–])\s*(\d{1,2}[-/\s][A-Za-z0-9]{2,3}[-/\s]\d{2,4})"""
    )

    private val PDF_TX_LINE_REGEX = Regex(
        """^\s*(\d{1,2}[-/]\d{1,2}[-/]\d{2,4}|\d{1,2}\s+[A-Za-z]{3}\s+\d{2,4})\s+(.+?)\s+(?:(?i:INR|Rs\.?|₹)\s*)?((?:\d{1,3}(?:,\d{2,3})+|\d+)\.\d{2})\s*(CR|DR|Cr|Dr)?\.?\s*$"""
    )

    private val NOISE_SECTION_MARKERS = listOf(
        "edge rewards",
        "reward points summary",
        "points earned",
        "points redeemed",
        "gst summary",
        "important information",
        "how to pay",
        "terms and conditions",
        "terms & conditions",
        "end of statement",
        "most important terms"
    )

    private val SKIP_DESC_MARKERS = listOf(
        "statement date",
        "payment due date",
        "minimum payment due",
        "minimum amount due",
        "total payment due",
        "total amount due",
        "credit limit",
        "available credit limit",
        "available cash limit",
        "previous balance"
    )

    override fun canParseCsv(headersAndPreamble: List<String>): Boolean {
        val joined = headersAndPreamble.joinToString("\n").lowercase(Locale.ROOT)
        val hasAxis = joined.contains("axis")
        val markerHits = CC_MARKERS.count { joined.contains(it) }
        return (hasAxis && markerHits >= 1) || (joined.contains("merchant category") && joined.contains("amount"))
    }

    override fun canParsePdfText(text: String): Boolean {
        val lower = text.lowercase(Locale.ROOT)
        if (!lower.contains("axis")) return false
        return CC_MARKERS.any { lower.contains(it) }
    }

    override fun parseCsv(rows: List<List<String>>, rawLines: List<String>): ParsedStatement? {
        if (rows.isEmpty()) return null

        val headerIndex = rows.indexOfFirst { isHeaderRow(it) }
        if (headerIndex < 0) return null

        val headerRow = rows[headerIndex].map { normalizeHeader(it) }
        val fullText = buildString {
            rawLines.forEach { appendLine(it) }
        }
        val lowerFull = fullText.lowercase(Locale.ROOT)
        if (!lowerFull.contains("axis") && !lowerFull.contains("merchant category") && !lowerFull.contains("credit card")) {
            return null
        }

        val dateCol = findColumn(headerRow, "date", "tran date", "txn date", "transaction date")
        val descCol = findColumn(headerRow, "transaction details", "description", "particulars", "merchant", "narration")
        val categoryCol = findColumn(headerRow, "merchant category", "category")
        val debitCol = findColumn(headerRow, "debit", "debits", "dr amount")
        val creditCol = findColumn(headerRow, "credit", "credits", "cr amount")
        val amountCol = findColumn(headerRow, "amount (inr)", "amount(inr)", "amount", "txn amount", "billing amount")
        val crDrCol = findColumn(headerRow, "dr/cr", "cr/dr", "debit/credit", "type", "indicator")

        if (dateCol < 0 || descCol < 0 || (debitCol < 0 && creditCol < 0 && amountCol < 0)) {
            return null
        }

        val accountLast4 = StatementNarrationHelper.extractAccountLast4(
            rows.take(headerIndex).joinToString("\n") { it.joinToString(" ") }
        ) ?: StatementNarrationHelper.extractAccountLast4(fullText.take(2000))

        val (periodStart, periodEnd) = extractPeriod(fullText)
        val statementDate = extractStatementDate(fullText) ?: periodEnd
        var closingDuePaise = extractTotalPaymentDue(fullText)

        val warnings = mutableListOf<String>()
        val parsedRows = mutableListOf<ParsedStatementRow>()

        for (i in (headerIndex + 1) until rows.size) {
            val row = rows[i]
            if (row.all { it.isBlank() }) continue

            val joinedLower = row.joinToString(" ").trim().lowercase(Locale.ROOT)
            if (joinedLower.contains("total payment due") || joinedLower.contains("total amount due")) {
                closingDuePaise = closingDuePaise ?: extractTotalPaymentDue(row.joinToString(" "))
                continue
            }
            if (SKIP_DESC_MARKERS.any { joinedLower.startsWith(it) }) continue

            val rawDate = row.getOrNull(dateCol)?.trim().orEmpty()
            if (rawDate.isEmpty()) continue
            val dateMillis = StatementNarrationHelper.parseDateToStartOfDayMillis(rawDate)
            if (dateMillis == null) {
                warnings.add("Skipped row ${i + 1}: unrecognized date '$rawDate'")
                continue
            }

            val rawDesc = row.getOrNull(descCol)?.trim().orEmpty()
            if (rawDesc.isEmpty()) continue
            val merchantCat = categoryCol.takeIf { it >= 0 }?.let { row.getOrNull(it)?.trim() }.orEmpty()
            val fullDesc = if (merchantCat.isNotEmpty() && !rawDesc.contains(merchantCat, ignoreCase = true)) {
                "$rawDesc ($merchantCat)"
            } else {
                rawDesc
            }

            val amountAndDir = parseCsvAmountAndDirection(row, debitCol, creditCol, amountCol, crDrCol, rawDesc)
            if (amountAndDir == null || amountAndDir.first <= 0L) {
                warnings.add("Skipped row ${i + 1}: missing or zero amount")
                continue
            }

            val (amountPaise, direction) = amountAndDir
            val narration = StatementNarrationHelper.parseNarration(rawDesc, direction, isCreditCard = true)

            parsedRows.add(
                ParsedStatementRow(
                    dateMillis = dateMillis,
                    description = fullDesc,
                    amountPaise = amountPaise,
                    direction = direction,
                    suggestedType = narration.suggestedType,
                    merchantRaw = narration.merchantRaw,
                    reference = narration.reference,
                    runningBalancePaise = null,
                    rowFingerprint = ""
                )
            )
        }

        val fingerprinted = StatementNarrationHelper.withOccurrenceFingerprints(parsedRows)
        return ParsedStatement(
            bankName = bankName,
            statementType = StatementType.CREDIT_CARD,
            accountLast4 = accountLast4,
            periodStartMillis = periodStart,
            periodEndMillis = periodEnd,
            closingBalancePaise = closingDuePaise,
            closingBalanceAsOfMillis = statementDate ?: fingerprinted.maxOfOrNull { it.dateMillis },
            rows = fingerprinted,
            warnings = warnings
        )
    }

    override fun parsePdfText(text: String): ParsedStatement? {
        if (text.isBlank()) return null

        val accountLast4 = StatementNarrationHelper.extractAccountLast4(text)
        val (periodStart, periodEnd) = extractPeriod(text)
        val statementDate = extractStatementDate(text) ?: periodEnd
        val closingDuePaise = extractTotalPaymentDue(text)

        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val parsedRows = mutableListOf<ParsedStatementRow>()
        val warnings = mutableListOf<String>()
        var inFooterNoise = false

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val lower = line.lowercase(Locale.ROOT)

            if (NOISE_SECTION_MARKERS.any { lower.startsWith(it) || lower == it }) {
                inFooterNoise = true
                continue
            }
            if (inFooterNoise) {
                // Allow resuming only if a clear transaction header reappears on next page
                if (lower.contains("transaction details") && lower.contains("amount")) {
                    inFooterNoise = false
                }
                continue
            }
            if (lower.startsWith("page ") && lower.contains(" of ")) continue
            if (lower.contains("gst") && lower.contains("cgst")) continue

            val match = PDF_TX_LINE_REGEX.matchEntire(line) ?: continue
            val dateStr = match.groupValues[1]
            val desc = match.groupValues[2].trim().replace(Regex("""\s+"""), " ")
            val amtStr = match.groupValues[3]
            val crDrStr = match.groupValues[4].trim().uppercase(Locale.ROOT)

            val descLower = desc.lowercase(Locale.ROOT)
            if (SKIP_DESC_MARKERS.any { descLower.contains(it) }) continue

            val dateMillis = StatementNarrationHelper.parseDateToStartOfDayMillis(dateStr) ?: continue
            val parsedAmt = StatementNarrationHelper.parseAmountWithCrDr(amtStr) ?: continue
            if (parsedAmt.absPaise <= 0L) continue

            val direction = when {
                crDrStr == "CR" -> Direction.CREDIT
                crDrStr == "DR" -> Direction.DEBIT
                isLikelyCreditEntry(desc) -> Direction.CREDIT
                else -> Direction.DEBIT
            }

            val narration = StatementNarrationHelper.parseNarration(desc, direction, isCreditCard = true)
            parsedRows.add(
                ParsedStatementRow(
                    dateMillis = dateMillis,
                    description = desc,
                    amountPaise = parsedAmt.absPaise,
                    direction = direction,
                    suggestedType = narration.suggestedType,
                    merchantRaw = narration.merchantRaw,
                    reference = narration.reference,
                    runningBalancePaise = null,
                    rowFingerprint = ""
                )
            )
        }

        if (parsedRows.isEmpty()) return null

        val fingerprinted = StatementNarrationHelper.withOccurrenceFingerprints(parsedRows)
        return ParsedStatement(
            bankName = bankName,
            statementType = StatementType.CREDIT_CARD,
            accountLast4 = accountLast4,
            periodStartMillis = periodStart,
            periodEndMillis = periodEnd,
            closingBalancePaise = closingDuePaise,
            closingBalanceAsOfMillis = statementDate ?: fingerprinted.maxOfOrNull { it.dateMillis },
            rows = fingerprinted,
            warnings = warnings
        )
    }

    private fun parseCsvAmountAndDirection(
        row: List<String>,
        debitCol: Int,
        creditCol: Int,
        amountCol: Int,
        crDrCol: Int,
        description: String
    ): Pair<Long, Direction>? {
        if (debitCol >= 0 || creditCol >= 0) {
            val debit = debitCol.takeIf { it >= 0 }?.let { StatementNarrationHelper.parseAmountWithCrDr(row.getOrNull(it)) }
            val credit = creditCol.takeIf { it >= 0 }?.let { StatementNarrationHelper.parseAmountWithCrDr(row.getOrNull(it)) }
            if (debit != null && debit.absPaise > 0L) return debit.absPaise to Direction.DEBIT
            if (credit != null && credit.absPaise > 0L) return credit.absPaise to Direction.CREDIT
            if (amountCol < 0) return null
        }

        val amount = StatementNarrationHelper.parseAmountWithCrDr(row.getOrNull(amountCol)) ?: return null
        if (amount.absPaise <= 0L) return null
        val indicator = crDrCol.takeIf { it >= 0 }?.let { row.getOrNull(it)?.trim()?.uppercase(Locale.ROOT) }.orEmpty()

        val direction = when {
            indicator.startsWith("CR") || indicator == "C" || indicator.contains("CREDIT") -> Direction.CREDIT
            indicator.startsWith("DR") || indicator == "D" || indicator.contains("DEBIT") -> Direction.DEBIT
            amount.isCredit == true -> Direction.CREDIT
            amount.isCredit == false -> Direction.DEBIT
            amount.isNegative -> Direction.CREDIT
            isLikelyCreditEntry(description) -> Direction.CREDIT
            else -> Direction.DEBIT
        }
        return amount.absPaise to direction
    }

    private fun isLikelyCreditEntry(description: String): Boolean {
        val upper = description.uppercase(Locale.ROOT)
        return upper.contains("THANK YOU") ||
            upper.contains("PAYMENT RECEIVED") ||
            upper.contains("CASHBACK") ||
            upper.contains("REFUND") ||
            upper.contains("REVERSAL")
    }

    private fun extractTotalPaymentDue(text: String): Long? {
        val match = TOTAL_DUE_REGEX.find(text) ?: return null
        val parsed = StatementNarrationHelper.parseAmountWithCrDr(match.groupValues[1]) ?: return null
        val suffix = match.groupValues[2].uppercase(Locale.ROOT)
        // A CR balance on a credit card statement means the card is in surplus (negative owed).
        return if (suffix == "CR") -parsed.absPaise else parsed.absPaise
    }

    private fun extractStatementDate(text: String): Long? {
        val match = STATEMENT_DATE_REGEX.find(text) ?: return null
        return StatementNarrationHelper.parseDateToStartOfDayMillis(match.groupValues[1])
    }

    private fun extractPeriod(text: String): Pair<Long?, Long?> {
        val match = PERIOD_REGEX.find(text) ?: return null to null
        val start = StatementNarrationHelper.parseDateToStartOfDayMillis(match.groupValues[1])
        val end = StatementNarrationHelper.parseDateToStartOfDayMillis(match.groupValues[2])
        return start to end
    }

    private fun isHeaderRow(row: List<String>): Boolean {
        val normalized = row.map { normalizeHeader(it) }
        val hasDate = normalized.any { it in setOf("date", "tran date", "txn date", "transaction date") }
        val hasDesc = normalized.any { it in setOf("transaction details", "description", "particulars", "merchant", "narration") }
        val hasAmount = normalized.any {
            it.contains("amount") || it == "debit" || it == "credit" || it == "debits" || it == "credits"
        }
        return hasDate && hasDesc && hasAmount
    }

    private fun normalizeHeader(raw: String): String =
        raw.trim().lowercase(Locale.ROOT).replace(Regex("""\s+"""), " ")

    private fun findColumn(headers: List<String>, vararg aliases: String): Int {
        for (alias in aliases) {
            val exact = headers.indexOfFirst { it == alias }
            if (exact >= 0) return exact
        }
        for (alias in aliases) {
            val partial = headers.indexOfFirst { it.contains(alias) }
            if (partial >= 0) return partial
        }
        return -1
    }
}
