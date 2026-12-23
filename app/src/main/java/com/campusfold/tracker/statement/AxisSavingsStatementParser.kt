package com.campusfold.tracker.statement

import com.campusfold.tracker.parser.model.Direction
import java.util.Locale

/**
 * Parser for Axis Bank Savings and Current account statements (CSV/TSV and PDF text).
 */
object AxisSavingsStatementParser : BankStatementParser {

    override val id: String = "axis_savings"
    override val bankName: String = "Axis Bank"

    private val CC_EXCLUDE_MARKERS = listOf(
        "credit card",
        "total payment due",
        "total amount due",
        "minimum payment due",
        "minimum amount due",
        "card number",
        "card no"
    )

    private val PERIOD_REGEX = Regex(
        """(?i)(?:period|from)\s*[:\-]?\s*(\d{1,2}[-/\s][A-Za-z0-9]{2,3}[-/\s]\d{2,4})\s+(?:to\s*:?|[-–])\s*(\d{1,2}[-/\s][A-Za-z0-9]{2,3}[-/\s]\d{2,4})"""
    )

    private val CLOSING_BALANCE_LINE_REGEX = Regex(
        """(?i)\bclosing\s+balance\b[^\d\-()]*([\-()]?(?:INR|Rs\.?|₹)?\s*[\d,]+(?:\.\d{1,2})?\)?(?:\s*(?:CR|DR))?)"""
    )

    private val LEADING_DATE_REGEX = Regex(
        """^\s*(\d{1,2}[-/]\d{1,2}[-/]\d{2,4}|\d{1,2}\s+[A-Za-z]{3}\s+\d{2,4})\b"""
    )

    private val TRAILING_BRANCH_CODE_REGEX = Regex("""\s+(\d{1,5})\s*$""")

    // Matches a monetary value with 2 decimal digits (optionally with Indian grouping, INR/Rs/₹, and trailing CR/DR)
    private val MONEY_TOKEN_REGEX = Regex(
        """(?:(?i:INR|Rs\.?|₹)\s*)?-?(?:\d{1,3}(?:,\d{2,3})+|\d+)\.\d{2}(?:\s*(?i:CR|DR)\.?)?"""
    )

    private val PAGE_NOISE_REGEX = Regex(
        """(?i)^(?:page\s+\d+\s+of\s+\d+|statement\s+of\s+(?:axis\s+)?account|legends?\s*:|unless\s+the\s+constituent|registered\s+office|axis\s+bank\s+ltd|this\s+is\s+a\s+system\s+generated|computer\s+generated|tran\s+date\s+.*particulars|-{4,}|_{4,}|\*{4,}|end\s+of\s+statement)"""
    )

    private val SUMMARY_STOP_REGEX = Regex(
        """(?i)^(?:opening\s+balance|closing\s+balance|transaction\s+total|total\b|brought\s+forward|carried\s+forward|balance\s+b/f|balance\s+c/f)"""
    )

    override fun canParseCsv(headersAndPreamble: List<String>): Boolean {
        val joined = headersAndPreamble.joinToString("\n").lowercase(Locale.ROOT)
        val hasAxis = joined.contains("axis")
        val hasHeader = hasSavingsHeaderColumns(joined)
        if (!hasAxis && !hasHeader) return false
        if (CC_EXCLUDE_MARKERS.any { joined.contains(it) }) return false
        return hasAxis || joined.contains("tran date") || joined.contains("init. br") || joined.contains("chqno")
    }

    override fun canParsePdfText(text: String): Boolean {
        val lower = text.lowercase(Locale.ROOT)
        if (!lower.contains("axis")) return false
        if (CC_EXCLUDE_MARKERS.any { lower.contains(it) }) return false
        val savingsMarkers = listOf(
            "tran date",
            "particulars",
            "statement of axis account",
            "statement of account",
            "init. br",
            "chqno",
            "chq no",
            "opening balance",
            "closing balance"
        )
        return savingsMarkers.count { lower.contains(it) } >= 2
    }

    override fun parseCsv(rows: List<List<String>>, rawLines: List<String>): ParsedStatement? {
        if (rows.isEmpty()) return null

        val headerIndex = rows.indexOfFirst { isHeaderRow(it) }
        if (headerIndex < 0) return null

        val headerRow = rows[headerIndex].map { normalizeHeader(it) }
        val preambleText = buildString {
            rawLines.take(headerIndex.coerceAtMost(25) + 5).forEach { appendLine(it) }
            rows.take(headerIndex).forEach { row -> appendLine(row.joinToString(" ")) }
        }
        val lowerPreamble = preambleText.lowercase(Locale.ROOT)
        if (CC_EXCLUDE_MARKERS.any { lowerPreamble.contains(it) }) return null

        val dateCol = findColumn(headerRow, "tran date", "txn date", "transaction date", "date")
        val particularsCol = findColumn(headerRow, "particulars", "transaction particulars", "description", "narration", "details")
        val debitCol = findColumn(headerRow, "debit", "withdrawal", "withdrawal amt", "dr amount", "debit amount")
        val creditCol = findColumn(headerRow, "credit", "deposit", "deposit amt", "cr amount", "credit amount")
        val amountCol = if (debitCol < 0 && creditCol < 0) findColumn(headerRow, "amount", "txn amount") else -1
        val typeCol = findColumn(headerRow, "dr/cr", "cr/dr", "type", "txn type")
        val balanceCol = findColumn(headerRow, "balance", "running balance", "closing balance", "avl balance")
        val refCol = findColumn(headerRow, "chqno", "chq no", "cheque no", "ref no", "reference", "utr", "rrn")

        if (dateCol < 0 || particularsCol < 0 || (debitCol < 0 && creditCol < 0 && amountCol < 0)) {
            return null
        }

        val statementType = if (lowerPreamble.contains("current account")) StatementType.CURRENT else StatementType.SAVINGS
        val accountLast4 = StatementNarrationHelper.extractAccountLast4(preambleText)
        val (periodStart, periodEnd) = extractPeriod(preambleText)

        val warnings = mutableListOf<String>()
        val parsedRows = mutableListOf<ParsedStatementRow>()
        var footerClosingBalancePaise: Long? = null

        for (i in (headerIndex + 1) until rows.size) {
            val row = rows[i]
            if (row.all { it.isBlank() }) continue

            val joinedLower = row.joinToString(" ").trim().lowercase(Locale.ROOT)
            if (joinedLower.contains("closing balance")) {
                extractClosingBalanceFromRow(row, balanceCol, debitCol, creditCol, amountCol)?.let {
                    footerClosingBalancePaise = it
                }
                continue
            }
            if (SUMMARY_STOP_REGEX.containsMatchIn(joinedLower) || PAGE_NOISE_REGEX.containsMatchIn(joinedLower)) {
                continue
            }

            val rawDate = row.getOrNull(dateCol)?.trim().orEmpty()
            if (rawDate.isEmpty()) continue
            val dateMillis = StatementNarrationHelper.parseDateToStartOfDayMillis(rawDate)
            if (dateMillis == null) {
                warnings.add("Skipped row ${i + 1}: unrecognized date '$rawDate'")
                continue
            }

            val particulars = row.getOrNull(particularsCol)?.trim().orEmpty()
            if (particulars.isEmpty()) continue
            val particularsLower = particulars.lowercase(Locale.ROOT)
            if (particularsLower.contains("closing balance")) {
                extractClosingBalanceFromRow(row, balanceCol, debitCol, creditCol, amountCol)?.let {
                    footerClosingBalancePaise = it
                }
                continue
            }
            if (SUMMARY_STOP_REGEX.containsMatchIn(particularsLower)) {
                continue
            }

            val amountAndDir = parseCsvAmountAndDirection(row, debitCol, creditCol, amountCol, typeCol)
            if (amountAndDir == null || amountAndDir.first <= 0L) {
                warnings.add("Skipped row ${i + 1}: missing or zero amount")
                continue
            }

            val (amountPaise, direction) = amountAndDir
            val runningBalance = balanceCol.takeIf { it >= 0 }?.let { idx ->
                parseBalanceCell(row.getOrNull(idx))
            }
            val narration = StatementNarrationHelper.parseNarration(particulars, direction, isCreditCard = false)
            val explicitRef = refCol.takeIf { it >= 0 }?.let { idx ->
                row.getOrNull(idx)?.trim()?.takeIf { it.isNotEmpty() && it != "-" && it != "0" && it != "000000" }
            }
            val finalRef = narration.reference ?: StatementNarrationHelper.normalizeReference(explicitRef)

            parsedRows.add(
                ParsedStatementRow(
                    dateMillis = dateMillis,
                    description = particulars,
                    amountPaise = amountPaise,
                    direction = direction,
                    suggestedType = narration.suggestedType,
                    merchantRaw = narration.merchantRaw,
                    reference = finalRef,
                    runningBalancePaise = runningBalance,
                    rowFingerprint = ""
                )
            )
        }

        val fingerprintedRows = StatementNarrationHelper.withOccurrenceFingerprints(parsedRows)
        val (closingBalance, closingAsOf) = resolveClosingBalance(
            rows = fingerprintedRows,
            explicitFooterBalance = footerClosingBalancePaise,
            periodEndMillis = periodEnd
        )

        return ParsedStatement(
            bankName = bankName,
            statementType = statementType,
            accountLast4 = accountLast4,
            periodStartMillis = periodStart,
            periodEndMillis = periodEnd,
            closingBalancePaise = closingBalance,
            closingBalanceAsOfMillis = closingAsOf,
            rows = fingerprintedRows,
            warnings = warnings
        )
    }

    override fun parsePdfText(text: String): ParsedStatement? {
        if (text.isBlank()) return null
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')

        val headerArea = lines.take(40).joinToString("\n")
        val lowerHeader = headerArea.lowercase(Locale.ROOT)
        if (CC_EXCLUDE_MARKERS.any { lowerHeader.contains(it) }) return null

        val statementType = if (lowerHeader.contains("current account")) StatementType.CURRENT else StatementType.SAVINGS
        val accountLast4 = StatementNarrationHelper.extractAccountLast4(headerArea)
            ?: StatementNarrationHelper.extractAccountLast4(text.take(2000))
        val (periodStart, periodEnd) = extractPeriod(headerArea)
            .let { if (it.first != null || it.second != null) it else extractPeriod(text.take(2500)) }

        var explicitClosingBalancePaise: Long? = null
        CLOSING_BALANCE_LINE_REGEX.findAll(text).lastOrNull()?.let { match ->
            explicitClosingBalancePaise = parseBalanceCell(match.groupValues[1])
        }

        // Accumulate multi-line transaction blocks starting with a leading date.
        val blocks = mutableListOf<String>()
        val currentBlock = StringBuilder()

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue

            if (PAGE_NOISE_REGEX.containsMatchIn(line)) {
                if (currentBlock.isNotEmpty()) {
                    blocks.add(currentBlock.toString())
                    currentBlock.setLength(0)
                }
                continue
            }

            if (SUMMARY_STOP_REGEX.containsMatchIn(line)) {
                if (currentBlock.isNotEmpty()) {
                    blocks.add(currentBlock.toString())
                    currentBlock.setLength(0)
                }
                continue
            }

            if (LEADING_DATE_REGEX.containsMatchIn(line)) {
                if (currentBlock.isNotEmpty()) {
                    blocks.add(currentBlock.toString())
                    currentBlock.setLength(0)
                }
                currentBlock.append(line)
            } else if (currentBlock.isNotEmpty()) {
                currentBlock.append(' ').append(line)
            }
        }
        if (currentBlock.isNotEmpty()) {
            blocks.add(currentBlock.toString())
        }

        if (blocks.isEmpty()) return null

        val warnings = mutableListOf<String>()
        val rawParsed = mutableListOf<RawPdfRow>()
        var openingBalancePaise: Long? = null

        for (block in blocks) {
            val withoutDate = LEADING_DATE_REGEX.replaceFirst(block, "").trim()
            val withoutDateLower = withoutDate.lowercase(Locale.ROOT)
            if (withoutDateLower.startsWith("opening balance") ||
                withoutDateLower.startsWith("balance b/f") ||
                withoutDateLower.startsWith("brought forward")
            ) {
                MONEY_TOKEN_REGEX.findAll(withoutDate).lastOrNull()?.value?.let { balToken ->
                    openingBalancePaise = parseBalanceCell(balToken)
                }
                continue
            }
            if (withoutDateLower.startsWith("closing balance") ||
                withoutDateLower.startsWith("balance c/f") ||
                withoutDateLower.startsWith("carried forward") ||
                withoutDateLower.startsWith("transaction total")
            ) {
                if (withoutDateLower.startsWith("closing balance")) {
                    MONEY_TOKEN_REGEX.findAll(withoutDate).lastOrNull()?.value?.let { balToken ->
                        explicitClosingBalancePaise = parseBalanceCell(balToken)
                    }
                }
                continue
            }

            val parsed = parsePdfBlock(block)
            if (parsed != null) {
                rawParsed.add(parsed)
            } else {
                // Only warn if the block looks like it had monetary values
                if (MONEY_TOKEN_REGEX.containsMatchIn(block)) {
                    warnings.add("Skipped PDF line: ${block.take(60)}")
                }
            }
        }

        if (rawParsed.isEmpty()) return null

        // Determine chronological direction to infer missing DR/CR from running balance deltas.
        val isReverseChronological = rawParsed.size >= 2 && rawParsed.first().dateMillis > rawParsed.last().dateMillis
        val orderedForDelta = if (isReverseChronological) rawParsed.asReversed() else rawParsed
        val directionByIndex = mutableMapOf<Int, Direction>()

        var prevBalance: Long? = openingBalancePaise
        for ((idx, item) in orderedForDelta.withIndex()) {
            val resolvedDir = when {
                item.explicitDirection != null -> item.explicitDirection
                item.runningBalancePaise != null && prevBalance != null -> {
                    val delta = item.runningBalancePaise - prevBalance
                    when {
                        delta == item.amountPaise -> Direction.CREDIT
                        delta == -item.amountPaise -> Direction.DEBIT
                        else -> inferDirectionFromNarration(item.description)
                    }
                }
                else -> inferDirectionFromNarration(item.description)
            }
            val originalIdx = if (isReverseChronological) rawParsed.lastIndex - idx else idx
            directionByIndex[originalIdx] = resolvedDir
            if (item.runningBalancePaise != null) {
                prevBalance = item.runningBalancePaise
            }
        }

        val parsedRows = rawParsed.mapIndexed { idx, item ->
            val dir = directionByIndex[idx] ?: Direction.DEBIT
            val narration = StatementNarrationHelper.parseNarration(item.description, dir, isCreditCard = false)
            ParsedStatementRow(
                dateMillis = item.dateMillis,
                description = item.description,
                amountPaise = item.amountPaise,
                direction = dir,
                suggestedType = narration.suggestedType,
                merchantRaw = narration.merchantRaw,
                reference = narration.reference,
                runningBalancePaise = item.runningBalancePaise,
                rowFingerprint = ""
            )
        }

        val fingerprintedRows = StatementNarrationHelper.withOccurrenceFingerprints(parsedRows)
        val (closingBalance, closingAsOf) = resolveClosingBalance(
            rows = fingerprintedRows,
            explicitFooterBalance = explicitClosingBalancePaise,
            periodEndMillis = periodEnd
        )

        return ParsedStatement(
            bankName = bankName,
            statementType = statementType,
            accountLast4 = accountLast4,
            periodStartMillis = periodStart,
            periodEndMillis = periodEnd,
            closingBalancePaise = closingBalance,
            closingBalanceAsOfMillis = closingAsOf,
            rows = fingerprintedRows,
            warnings = warnings
        )
    }

    private data class RawPdfRow(
        val dateMillis: Long,
        val description: String,
        val amountPaise: Long,
        val explicitDirection: Direction?,
        val runningBalancePaise: Long?
    )

    private fun parsePdfBlock(block: String): RawPdfRow? {
        val dateMatch = LEADING_DATE_REGEX.find(block) ?: return null
        val dateMillis = StatementNarrationHelper.parseDateToStartOfDayMillis(dateMatch.groupValues[1]) ?: return null

        var body = block.substring(dateMatch.range.last + 1).trim()
        // Optional second date (Value Date)
        LEADING_DATE_REGEX.find(body)?.let { valueDateMatch ->
            if (valueDateMatch.range.first == 0) {
                body = body.substring(valueDateMatch.range.last + 1).trim()
            }
        }

        // Remove trailing Init. Br branch code if present (pure short integer right after the balance)
        val allMoney = MONEY_TOKEN_REGEX.findAll(body).toList()
        if (allMoney.isEmpty()) return null

        val lastMoney = allMoney.last()
        val afterLast = body.substring(lastMoney.range.last + 1).trim()
        val cleanAfterLast = if (TRAILING_BRANCH_CODE_REGEX.matches(" $afterLast") || afterLast.isEmpty()) {
            ""
        } else {
            // Unexpected trailing text after the last monetary token (likely not a clean bank row)
            if (afterLast.length > 10) return null
            afterLast
        }
        if (cleanAfterLast.isNotEmpty() && !cleanAfterLast.matches(Regex("""(?i)^(?:CR|DR|\d{1,5})$"""))) {
            return null
        }

        // Keep only the contiguous trailing monetary tokens (amount [+ optional 2nd column] + running balance)
        val trailingMoney = mutableListOf(lastMoney)
        for (idx in (allMoney.size - 2) downTo 0) {
            val prev = allMoney[idx]
            val between = body.substring(prev.range.last + 1, trailingMoney.last().range.first).trim()
            if (between.isEmpty() || between == "-" || between == "--" || between.equals("CR", true) || between.equals("DR", true)) {
                trailingMoney.add(prev)
            } else {
                break
            }
        }
        trailingMoney.reverse()

        val balanceParsed: ParsedAmount?
        val amountPaise: Long
        var explicitDirection: Direction? = null
        val descEndIndex = trailingMoney.first().range.first

        when {
            trailingMoney.size >= 3 -> {
                // Separate debit, credit, balance columns
                val debitCandidate = StatementNarrationHelper.parseAmountWithCrDr(trailingMoney[trailingMoney.size - 3].value)
                val creditCandidate = StatementNarrationHelper.parseAmountWithCrDr(trailingMoney[trailingMoney.size - 2].value)
                balanceParsed = StatementNarrationHelper.parseAmountWithCrDr(trailingMoney.last().value)

                when {
                    debitCandidate != null && debitCandidate.absPaise > 0L && (creditCandidate == null || creditCandidate.absPaise == 0L) -> {
                        amountPaise = debitCandidate.absPaise
                        explicitDirection = Direction.DEBIT
                    }
                    creditCandidate != null && creditCandidate.absPaise > 0L && (debitCandidate == null || debitCandidate.absPaise == 0L) -> {
                        amountPaise = creditCandidate.absPaise
                        explicitDirection = Direction.CREDIT
                    }
                    else -> return null
                }
            }
            trailingMoney.size == 2 -> {
                val txAmt = StatementNarrationHelper.parseAmountWithCrDr(trailingMoney[0].value) ?: return null
                if (txAmt.absPaise <= 0L) return null
                amountPaise = txAmt.absPaise
                balanceParsed = StatementNarrationHelper.parseAmountWithCrDr(trailingMoney[1].value)

                explicitDirection = when {
                    txAmt.isCredit == true -> Direction.CREDIT
                    txAmt.isCredit == false -> Direction.DEBIT
                    else -> {
                        // Also check standalone DR/CR token right between amount and balance
                        val between = body.substring(trailingMoney[0].range.last + 1, trailingMoney[1].range.first).trim().uppercase(Locale.ROOT)
                        when (between) {
                            "CR" -> Direction.CREDIT
                            "DR" -> Direction.DEBIT
                            else -> null
                        }
                    }
                }
            }
            else -> {
                val txAmt = StatementNarrationHelper.parseAmountWithCrDr(trailingMoney[0].value) ?: return null
                if (txAmt.absPaise <= 0L) return null
                amountPaise = txAmt.absPaise
                balanceParsed = null
                explicitDirection = when (txAmt.isCredit) {
                    true -> Direction.CREDIT
                    false -> Direction.DEBIT
                    null -> null
                }
            }
        }

        val description = body.substring(0, descEndIndex)
            .trim()
            .replace(Regex("""\s+(?:DR|CR)\s*$""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s+-\s*$"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()

        if (description.isBlank()) return null

        val runningBalancePaise = balanceParsed?.let { bal ->
            when {
                bal.isCredit == false && !bal.isNegative -> -bal.absPaise
                bal.isNegative -> -bal.absPaise
                else -> bal.absPaise
            }
        }

        return RawPdfRow(
            dateMillis = dateMillis,
            description = description,
            amountPaise = amountPaise,
            explicitDirection = explicitDirection,
            runningBalancePaise = runningBalancePaise
        )
    }

    private fun inferDirectionFromNarration(description: String): Direction {
        val upper = description.uppercase(Locale.ROOT)
        val creditHints = listOf("/CR/", " BY ", "CREDIT", "REFUND", "REVERSAL", "SALARY", "INTEREST", "CASHBACK", "DEPOSIT", "RECEIVED")
        return if (creditHints.any { upper.contains(it) }) Direction.CREDIT else Direction.DEBIT
    }

    private fun parseCsvAmountAndDirection(
        row: List<String>,
        debitCol: Int,
        creditCol: Int,
        amountCol: Int,
        typeCol: Int
    ): Pair<Long, Direction>? {
        if (debitCol >= 0 || creditCol >= 0) {
            val debit = debitCol.takeIf { it >= 0 }?.let { StatementNarrationHelper.parseAmountWithCrDr(row.getOrNull(it)) }
            val credit = creditCol.takeIf { it >= 0 }?.let { StatementNarrationHelper.parseAmountWithCrDr(row.getOrNull(it)) }
            if (debit != null && debit.absPaise > 0L) {
                return debit.absPaise to Direction.DEBIT
            }
            if (credit != null && credit.absPaise > 0L) {
                return credit.absPaise to Direction.CREDIT
            }
            return null
        }

        val amount = StatementNarrationHelper.parseAmountWithCrDr(row.getOrNull(amountCol)) ?: return null
        if (amount.absPaise <= 0L) return null
        val typeText = typeCol.takeIf { it >= 0 }?.let { row.getOrNull(it)?.trim()?.uppercase(Locale.ROOT) }.orEmpty()
        val direction = when {
            typeText.startsWith("CR") || typeText == "C" || typeText.contains("CREDIT") -> Direction.CREDIT
            typeText.startsWith("DR") || typeText == "D" || typeText.contains("DEBIT") -> Direction.DEBIT
            amount.isCredit == true -> Direction.CREDIT
            amount.isCredit == false -> Direction.DEBIT
            amount.isNegative -> Direction.DEBIT
            else -> inferDirectionFromNarration(row.joinToString(" "))
        }
        return amount.absPaise to direction
    }

    private fun parseBalanceCell(raw: String?): Long? {
        val parsed = StatementNarrationHelper.parseAmountWithCrDr(raw) ?: return null
        return if (parsed.isNegative || parsed.isCredit == false) -parsed.absPaise else parsed.absPaise
    }

    private fun extractClosingBalanceFromRow(
        row: List<String>,
        balanceCol: Int,
        debitCol: Int,
        creditCol: Int,
        amountCol: Int
    ): Long? {
        balanceCol.takeIf { it >= 0 }?.let { parseBalanceCell(row.getOrNull(it)) }?.let { return it }
        for (idx in listOf(creditCol, debitCol, amountCol)) {
            if (idx >= 0) {
                parseBalanceCell(row.getOrNull(idx))?.let { return it }
            }
        }
        return row.asReversed().firstNotNullOfOrNull { parseBalanceCell(it) }
    }

    private fun resolveClosingBalance(
        rows: List<ParsedStatementRow>,
        explicitFooterBalance: Long?,
        periodEndMillis: Long?
    ): Pair<Long?, Long?> {
        if (rows.isEmpty()) return explicitFooterBalance to periodEndMillis

        val isReverseChronological = rows.size >= 2 && rows.first().dateMillis > rows.last().dateMillis
        val closingRow = if (isReverseChronological) {
            rows.firstOrNull { it.runningBalancePaise != null }
        } else {
            rows.lastOrNull { it.runningBalancePaise != null }
        }
        val balance = explicitFooterBalance ?: closingRow?.runningBalancePaise
        val asOf = closingRow?.dateMillis ?: periodEndMillis ?: rows.maxOfOrNull { it.dateMillis }
        return balance to asOf
    }

    private fun extractPeriod(text: String): Pair<Long?, Long?> {
        val match = PERIOD_REGEX.find(text) ?: return null to null
        val start = StatementNarrationHelper.parseDateToStartOfDayMillis(match.groupValues[1])
        val end = StatementNarrationHelper.parseDateToStartOfDayMillis(match.groupValues[2])
        return start to end
    }

    private fun hasSavingsHeaderColumns(lower: String): Boolean {
        val hasDate = lower.contains("tran date") || lower.contains("txn date") || lower.contains("transaction date")
        val hasDesc = lower.contains("particulars") || lower.contains("narration") || lower.contains("description")
        val hasAmt = lower.contains("debit") || lower.contains("withdrawal") || lower.contains("credit") || lower.contains("deposit")
        val hasBal = lower.contains("balance")
        return hasDate && hasDesc && hasAmt && hasBal
    }

    private fun isHeaderRow(row: List<String>): Boolean {
        val normalized = row.map { normalizeHeader(it) }
        val hasDate = normalized.any { it in setOf("tran date", "txn date", "transaction date", "date") }
        val hasParticulars = normalized.any { it in setOf("particulars", "transaction particulars", "description", "narration", "details") }
        val hasAmount = normalized.any {
            it in setOf("debit", "credit", "withdrawal", "withdrawal amt", "deposit", "deposit amt", "amount", "txn amount", "dr amount", "cr amount", "debit amount", "credit amount")
        }
        return hasDate && hasParticulars && hasAmount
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
