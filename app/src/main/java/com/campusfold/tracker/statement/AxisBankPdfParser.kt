package com.campusfold.tracker.statement

import com.pennywiseai.parser.core.ParsedTransaction
import com.pennywiseai.parser.core.TransactionType
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.temporal.ChronoField
import java.util.Locale

/**
 * Clean [PdfStatementParser] implementation for Axis Bank Savings and Current account PDFs.
 *
 * Handles real-world Axis PDF quirks:
 * - Does NOT reject statements just because a security footer mentions "Credit Card" or "Card No"
 * - Supports optional leading `S.No.` / `SRL NO` integer before the transaction date
 * - Supports `dd-MM-yyyy`, `dd/MM/yyyy`, `dd-MM-yy`, `dd/MM/yy`, `dd-MMM-yyyy`, `dd-MMM-yy`, `dd MMM yyyy`
 * - Handles `Transaction Date` + optional `Value Date`
 * - Handles separate Debit/Credit + Balance, single Amount + DR/CR + Balance, and
 *   running-balance delta inference (seeded from `Opening Balance`, chronological or reverse-chronological)
 * - Accepts trailing branch name text (e.g. `KOTHRUD PUNE`, `CHENNAI MAIN`) or numeric SOL/`Init. Br` code
 * - Extracts clean merchant + RRN from UPI/IMPS/NEFT/RTGS/ATM/POS narrations
 */
class AxisBankPdfParser : PdfStatementParser {

    override fun canHandle(text: String): Boolean {
        val lower = text.lowercase(Locale.ROOT)
        if (!lower.contains("axis")) return false

        val savingsHits = SAVINGS_MARKERS.count { lower.contains(it) }
        val ccOnlyHits = CC_ONLY_MARKERS.count { lower.contains(it) }

        // Only reject when strong CC-only statement markers appear without Savings markers.
        if (ccOnlyHits > 0 && savingsHits < 2) return false
        return savingsHits >= 1
    }

    override fun parse(text: String): List<ParsedTransaction> {
        if (text.isBlank()) return emptyList()
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')

        val accountLast4 = ParsedTransactionAdapter.extractAccountLast4(lines.take(50).joinToString("\n"))
            ?: ParsedTransactionAdapter.extractAccountLast4(text.take(2500))

        var openingBalance: BigDecimal? = null
        val blocks = mutableListOf<String>()
        val currentBlock = StringBuilder()

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty()) {
                // Flush if the buffered row already contains monetary columns (keeps blank-separated footers out)
                if (currentBlock.isNotEmpty() && MONEY_TOKEN_REGEX.containsMatchIn(currentBlock)) {
                    flushBlock(currentBlock, blocks)
                }
                continue
            }

            if (OPENING_BALANCE_LINE.containsMatchIn(line) && !LEADING_TX_DATE.containsMatchIn(line)) {
                flushBlock(currentBlock, blocks)
                extractLastMoney(line)?.let { openingBalance = it.signedBigDecimal() }
                continue
            }

            if (PAGE_NOISE_REGEX.containsMatchIn(line) || DATELESS_SUMMARY_REGEX.containsMatchIn(line)) {
                flushBlock(currentBlock, blocks)
                continue
            }

            if (LEADING_TX_DATE.containsMatchIn(line)) {
                flushBlock(currentBlock, blocks)
                currentBlock.append(line)
            } else if (currentBlock.isNotEmpty()) {
                // Stop appending prose/disclaimer lines after a row that already has its amount/balance columns.
                if (MONEY_TOKEN_REGEX.containsMatchIn(currentBlock) &&
                    !MONEY_TOKEN_REGEX.containsMatchIn(line) &&
                    (line.endsWith(':') || line.endsWith('.') || line.length > 55)
                ) {
                    flushBlock(currentBlock, blocks)
                } else {
                    currentBlock.append(' ').append(line)
                }
            }
        }
        flushBlock(currentBlock, blocks)

        if (blocks.isEmpty()) return emptyList()

        val rawRows = mutableListOf<RawAxisRow>()
        for (block in blocks) {
            val stripped = stripLeadingSerial(block)
            val dateMatch = LEADING_DATE_ONLY.find(stripped) ?: continue
            val afterDate = stripped.substring(dateMatch.range.last + 1).trim()
            val afterDateLower = afterDate.lowercase(Locale.ROOT)

            if (afterDateLower.startsWith("opening balance") ||
                afterDateLower.startsWith("balance b/f") ||
                afterDateLower.startsWith("brought forward")
            ) {
                extractLastMoney(afterDate)?.let { openingBalance = it.signedBigDecimal() }
                continue
            }
            if (afterDateLower.startsWith("closing balance") ||
                afterDateLower.startsWith("balance c/f") ||
                afterDateLower.startsWith("carried forward") ||
                afterDateLower.startsWith("transaction total")
            ) {
                continue
            }

            parseBlock(dateMatch.groupValues[1], afterDate)?.let(rawRows::add)
        }

        if (rawRows.isEmpty()) return emptyList()

        // Infer missing DR/CR direction from running balance deltas (chronological or reverse).
        val newestFirst = rawRows.size >= 2 && rawRows.first().date.isAfter(rawRows.last().date)
        val ordered = if (newestFirst) rawRows.asReversed() else rawRows
        val resolvedTypes = arrayOfNulls<TransactionType>(rawRows.size)

        var prevBalance: BigDecimal? = openingBalance
        for ((idx, row) in ordered.withIndex()) {
            val type = when {
                row.explicitType != null -> row.explicitType
                row.balance != null && prevBalance != null -> {
                    val delta = row.balance.subtract(prevBalance)
                    when {
                        delta.compareTo(row.amount) == 0 -> TransactionType.INCOME
                        delta.compareTo(row.amount.negate()) == 0 -> TransactionType.EXPENSE
                        else -> inferDirectionFromNarration(row.description)
                    }
                }
                else -> inferDirectionFromNarration(row.description)
            }
            val origIdx = if (newestFirst) rawRows.lastIndex - idx else idx
            resolvedTypes[origIdx] = type
            if (row.balance != null) {
                prevBalance = row.balance
            }
        }

        return rawRows.mapIndexed { idx, row ->
            val type = resolvedTypes[idx] ?: TransactionType.EXPENSE
            val (merchant, reference) = extractMerchantAndRef(row.description)
            val dateStr = row.date.format(ISO_DATE)
            val balSuffix = row.balance?.let { " · balance ${it.toPlainString()}" }.orEmpty()
            ParsedTransaction(
                amount = row.amount,
                type = type,
                merchant = merchant,
                reference = reference,
                accountLast4 = accountLast4,
                balance = row.balance,
                smsBody = "$dateStr$balSuffix\n${row.description}",
                sender = AXIS_PDF_SENDER,
                timestamp = row.date.atTime(LocalTime.NOON).atZone(IST).toInstant().toEpochMilli(),
                bankName = BANK_NAME
            )
        }
    }

    private data class RawAxisRow(
        val date: LocalDate,
        val description: String,
        val amount: BigDecimal,
        val explicitType: TransactionType?,
        val balance: BigDecimal?
    )

    private data class MoneyToken(
        val absValue: BigDecimal,
        val isCredit: Boolean?,
        val isNegative: Boolean
    ) {
        fun signedBigDecimal(): BigDecimal =
            if (isNegative || isCredit == false) absValue.negate() else absValue
    }

    private fun parseBlock(dateToken: String, rawBody: String): RawAxisRow? {
        val date = parseDate(dateToken) ?: return null

        var body = rawBody.trim()
        // Optional second date (Value Date)
        LEADING_DATE_ONLY.find(body)?.let { valueDateMatch ->
            if (valueDateMatch.range.first == 0) {
                body = body.substring(valueDateMatch.range.last + 1).trim()
            }
        }

        val allMoney = MONEY_TOKEN_REGEX.findAll(body).toList()
        if (allMoney.isEmpty()) return null

        val lastMoney = allMoney.last()
        val trailingAfterBalance = body.substring(lastMoney.range.last + 1).trim()
        if (!isValidTrailingBranchOrCode(trailingAfterBalance)) {
            return null
        }

        // Gather contiguous trailing monetary tokens (separated only by whitespace, '-', '--', 'CR', or 'DR').
        val trailingMoney = mutableListOf(lastMoney)
        for (idx in (allMoney.size - 2) downTo 0) {
            val prev = allMoney[idx]
            val between = body.substring(prev.range.last + 1, trailingMoney.last().range.first).trim()
            if (between.isEmpty() || between == "-" || between == "--" ||
                between.equals("CR", ignoreCase = true) || between.equals("DR", ignoreCase = true)
            ) {
                trailingMoney.add(prev)
            } else {
                break
            }
        }
        trailingMoney.reverse()

        val amount: BigDecimal
        var explicitType: TransactionType? = null
        val balance: BigDecimal?
        val descEnd = trailingMoney.first().range.first

        when {
            trailingMoney.size >= 3 -> {
                val debit = parseMoney(trailingMoney[trailingMoney.size - 3].value)
                val credit = parseMoney(trailingMoney[trailingMoney.size - 2].value)
                balance = parseMoney(trailingMoney.last().value)?.signedBigDecimal()
                when {
                    debit != null && debit.absValue.signum() > 0 && (credit == null || credit.absValue.signum() == 0) -> {
                        amount = debit.absValue
                        explicitType = TransactionType.EXPENSE
                    }
                    credit != null && credit.absValue.signum() > 0 && (debit == null || debit.absValue.signum() == 0) -> {
                        amount = credit.absValue
                        explicitType = TransactionType.INCOME
                    }
                    else -> return null
                }
            }
            trailingMoney.size == 2 -> {
                val amtTok = parseMoney(trailingMoney[0].value) ?: return null
                if (amtTok.absValue.signum() <= 0) return null
                amount = amtTok.absValue
                balance = parseMoney(trailingMoney[1].value)?.signedBigDecimal()

                explicitType = when (amtTok.isCredit) {
                    true -> TransactionType.INCOME
                    false -> TransactionType.EXPENSE
                    null -> {
                        val between = body.substring(trailingMoney[0].range.last + 1, trailingMoney[1].range.first)
                            .trim().uppercase(Locale.ROOT)
                        when (between) {
                            "CR" -> TransactionType.INCOME
                            "DR" -> TransactionType.EXPENSE
                            else -> null
                        }
                    }
                }
            }
            else -> {
                val amtTok = parseMoney(trailingMoney[0].value) ?: return null
                if (amtTok.absValue.signum() <= 0) return null
                amount = amtTok.absValue
                balance = null
                explicitType = when (amtTok.isCredit) {
                    true -> TransactionType.INCOME
                    false -> TransactionType.EXPENSE
                    null -> null
                }
            }
        }

        val description = body.substring(0, descEnd)
            .trim()
            .replace(TRAILING_DR_CR_REGEX, "")
            .replace(TRAILING_DASH_REGEX, "")
            .replace(WHITESPACE_COLLAPSE, " ")
            .trim()

        if (description.isBlank()) return null

        return RawAxisRow(
            date = date,
            description = description,
            amount = amount,
            explicitType = explicitType,
            balance = balance
        )
    }

    private fun isValidTrailingBranchOrCode(trailing: String): Boolean {
        if (trailing.isEmpty()) return true
        if (TRAILING_CODE_OR_DIR_REGEX.matches(trailing)) return true
        // Accept short branch names (e.g. "KOTHRUD PUNE", "CHENNAI MAIN", "MUMBAI - FORT").
        if (trailing.length > 42) return false
        if (trailing.any { it == '.' || it == ';' || it == ':' || it == '?' || it == '!' }) return false
        val words = trailing.split(WHITESPACE_COLLAPSE).filter { it.isNotEmpty() }
        if (words.size > 5) return false
        return BRANCH_NAME_REGEX.matches(trailing)
    }

    private fun extractMerchantAndRef(description: String): Pair<String, String?> {
        val clean = description.trim().replace(WHITESPACE_COLLAPSE, " ")
        var ref: String? = null
        var merchant: String? = null

        UPI_MODE_REF_MERCHANT.find(clean)?.let { m ->
            ref = m.groupValues[1].trim()
            merchant = m.groupValues[2].trim()
        }
        if (merchant == null) {
            UPI_MERCHANT_REF.find(clean)?.let { m ->
                val cand = m.groupValues[1].trim()
                if (cand.uppercase(Locale.ROOT) !in setOf("P2M", "P2A", "P2P")) {
                    merchant = cand
                    ref = m.groupValues[2].trim()
                }
            }
        }
        if (merchant == null) {
            IMPS_P2X.find(clean)?.let { m ->
                ref = m.groupValues[1].trim()
                merchant = m.groupValues[2].trim()
            }
        }
        if (merchant == null) {
            NEFT_RTGS.find(clean)?.let { m ->
                ref = m.groupValues[1].trim()
                merchant = m.groupValues[2].trim()
            }
        }
        if (merchant == null) {
            POS_WITH_REF.find(clean)?.let { m ->
                ref = m.groupValues[1].trim()
                merchant = m.groupValues[2].trim()
            }
        }
        if (merchant == null && ATM_HINT.containsMatchIn(clean)) {
            ref = GENERIC_12_DIGIT_RRN.find(clean)?.groupValues?.get(1)
            merchant = "ATM Withdrawal"
        }
        if (ref.isNullOrBlank()) {
            ref = GENERIC_REF_LABEL.find(clean)?.groupValues?.get(1)?.trim()
                ?: GENERIC_12_DIGIT_RRN.find(clean)?.groupValues?.get(1)?.trim()
        }

        val finalMerchant = (merchant ?: clean)
            .replace(TRAILING_UPI_NOISE, "")
            .trim('/', '-', ',', ';', '.', ' ')
            .take(80)
            .ifBlank { clean.take(80) }

        return finalMerchant to ref?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.isNotBlank() }
    }

    private fun inferDirectionFromNarration(description: String): TransactionType {
        val upper = description.uppercase(Locale.ROOT)
        return if (CREDIT_HINTS.any { upper.contains(it) }) TransactionType.INCOME else TransactionType.EXPENSE
    }

    private fun stripLeadingSerial(line: String): String =
        LEADING_SERIAL_PREFIX.replaceFirst(line, "").trim()

    private fun flushBlock(current: StringBuilder, blocks: MutableList<String>) {
        if (current.isNotEmpty()) {
            blocks.add(current.toString())
            current.setLength(0)
        }
    }

    private fun extractLastMoney(line: String): MoneyToken? =
        MONEY_TOKEN_REGEX.findAll(line).lastOrNull()?.value?.let(::parseMoney)

    private fun parseMoney(raw: String): MoneyToken? {
        var s = raw.trim()
        var isCredit: Boolean? = null
        CR_DR_SUFFIX.find(s)?.let { m ->
            isCredit = m.groupValues[1].uppercase(Locale.ROOT) == "CR"
            s = s.substring(0, m.range.first).trim()
        }
        s = CURRENCY_PREFIX.replace(s, "").trim()
        var isNegative = false
        if (s.startsWith("-")) {
            isNegative = true
            s = s.substring(1).trim()
        }
        val normalized = s.replace(",", "")
        val value = normalized.toBigDecimalOrNull() ?: return null
        return MoneyToken(absValue = value.abs(), isCredit = isCredit, isNegative = isNegative)
    }

    private fun parseDate(raw: String): LocalDate? {
        val normalized = raw.trim()
            .replace(WHITESPACE_COLLAPSE, " ")
            .split(DATE_SPLIT_REGEX)
            .joinToString(
                separator = when {
                    raw.contains('/') -> "/"
                    raw.contains('-') -> "-"
                    else -> " "
                }
            ) { part ->
                if (part.length == 3 && part.all { it.isLetter() }) {
                    part.lowercase(Locale.ROOT).replaceFirstChar { it.titlecase(Locale.ROOT) }
                } else {
                    part
                }
            }
        for (fmt in DATE_FORMATTERS) {
            runCatching { return LocalDate.parse(normalized, fmt) }
        }
        return null
    }

    private companion object {
        const val BANK_NAME = "Axis Bank"
        const val AXIS_PDF_SENDER = "Axis Bank PDF"
        val IST: ZoneId = ZoneId.of("Asia/Kolkata")
        val ISO_DATE: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE

        val SAVINGS_MARKERS = listOf(
            "tran date",
            "transaction date",
            "particulars",
            "init. br",
            "opening balance",
            "savings account",
            "current account",
            "statement of axis account",
            "statement of account",
            "chqno",
            "chq no",
            "sol id",
            "branch name"
        )

        val CC_ONLY_MARKERS = listOf(
            "total payment due",
            "total amount due",
            "minimum payment due",
            "minimum amount due",
            "credit card statement",
            "edge rewards",
            "reward points summary"
        )

        val LEADING_TX_DATE = Regex(
            """^\s*(?:\d{1,5}\s+)?(\d{1,2}[-/]\d{1,2}[-/]\d{2,4}|\d{1,2}[-\s][A-Za-z]{3}[-\s]\d{2,4})\b"""
        )
        val LEADING_SERIAL_PREFIX = Regex(
            """^\s*\d{1,5}\s+(?=\d{1,2}[-/]\d{1,2}[-/]\d{2,4}|\d{1,2}[-\s][A-Za-z]{3}[-\s]\d{2,4})"""
        )
        val LEADING_DATE_ONLY = Regex(
            """^\s*(\d{1,2}[-/]\d{1,2}[-/]\d{2,4}|\d{1,2}[-\s][A-Za-z]{3}[-\s]\d{2,4})\b"""
        )

        val MONEY_TOKEN_REGEX = Regex(
            """(?:(?i:INR|Rs\.?|₹)\s*)?-?(?:\d{1,3}(?:,\d{2,3})+|\d+)\.\d{2}(?:\s*(?i:CR|DR)\.?)?"""
        )
        val CURRENCY_PREFIX = Regex("""(?i)\b(?:INR|RS)(?:\.|\b)|₹""")
        val CR_DR_SUFFIX = Regex("""(?i)\s*(CR|DR)\.?$""")
        val BRANCH_NAME_REGEX = Regex("""^[A-Za-z0-9&\-\s/()]+$""")
        val TRAILING_CODE_OR_DIR_REGEX = Regex("""(?i)^(?:CR|DR|\d{1,6})$""")
        val TRAILING_DR_CR_REGEX = Regex("""\s+(?:DR|CR)\s*$""", RegexOption.IGNORE_CASE)
        val TRAILING_DASH_REGEX = Regex("""\s+-\s*$""")
        val DATE_SPLIT_REGEX = Regex("[-/\\s]+")
        val WHITESPACE_COLLAPSE = Regex("""\s+""")

        val OPENING_BALANCE_LINE = Regex("""(?i)\b(?:opening\s+balance|balance\s+b/f|brought\s+forward)\b""")
        val DATELESS_SUMMARY_REGEX = Regex(
            """(?i)^(?:closing\s+balance|transaction\s+total|total\b|carried\s+forward|balance\s+c/f)"""
        )
        val PAGE_NOISE_REGEX = Regex(
            """(?i)^(?:page\s+\d+\s+of\s+\d+|statement\s+of\s+(?:axis\s+)?account|legends?\s*:|unless\s+the\s+constituent|registered\s+office|axis\s+bank\s+ltd|this\s+is\s+a\s+system\s+generated|computer\s+generated|do\s+not\s+click\s+on\s+links|copyright\s+axis|important\s+(?:security\s+)?notice|never\s+share\s+your|disclaimer\s*:|note\s*:|for\s+.*\s+queries|customer\s+care|toll\s*free|(?:s\.?\s*no\.?\s+)?tran(?:saction)?\s+date\s+.*particulars|-{4,}|_{4,}|\*{4,}|end\s+of\s+statement)"""
        )

        val UPI_MODE_REF_MERCHANT = Regex("""(?i)\bUPI/(?:P2M|P2A|P2P)/(\d{9,16})/([^/]+)""")
        val UPI_MERCHANT_REF = Regex("""(?i)\bUPI/([^/\d][^/]*)/(\d{9,16})(?:/|$)""")
        val IMPS_P2X = Regex("""(?i)\bIMPS/(?:(?:P2A|P2M|P2P)/)?([A-Z0-9]{6,20})/([^/]+)""")
        val NEFT_RTGS = Regex("""(?i)\b(?:NEFT|RTGS)(?:/|\s*-\s*)([A-Z0-9]{6,24})(?:/|\s*-\s*)([^/\-]+)""")
        val POS_WITH_REF = Regex("""(?i)\b(?:POS|ECOM\s*PUR|PUR)[/\s-]+(\d{6,16})[/\s-]+(.+)""")
        val ATM_HINT = Regex("""(?i)\b(?:ATM[-/\s]*(?:WDL|CASH)?|ATW|NFS/CASH\s*WDL|CASH\s*WDL)\b""")
        val GENERIC_REF_LABEL = Regex("""(?i)\b(?:RRN|UTR|REF(?:\s*NO\.?)?|TXN(?:\s*ID)?)\s*[:#/-]?\s*([A-Z0-9]{8,22})\b""")
        val GENERIC_12_DIGIT_RRN = Regex("""\b(\d{12})\b""")
        val TRAILING_UPI_NOISE = Regex(
            """(?i)\s*/\s*(?:sent|payment|upi|paid|from.*|to.*|na|okaxis|okhdfcbank|okicici|oksbi|ybl|ibl|axl|paytm)$"""
        )

        val CREDIT_HINTS = listOf(
            "/CR/", " BY ", "CREDIT", "REFUND", "REVERSAL", "SALARY", "INTEREST", "CASHBACK", "DEPOSIT", "RECEIVED"
        )

        val DATE_FORMATTERS: List<DateTimeFormatter> = listOf(
            DateTimeFormatter.ofPattern("dd-MM-yyyy", Locale.ROOT),
            DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ROOT),
            DateTimeFormatter.ofPattern("d-M-yyyy", Locale.ROOT),
            DateTimeFormatter.ofPattern("d/M/yyyy", Locale.ROOT),
            DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ROOT),
            DateTimeFormatter.ofPattern("dd-MMM-yyyy", Locale.ROOT),
            DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ROOT),
            DateTimeFormatter.ofPattern("d-MMM-yyyy", Locale.ROOT),
            DateTimeFormatterBuilder().parseCaseInsensitive()
                .appendPattern("dd-MM-").appendValueReduced(ChronoField.YEAR, 2, 2, 2000).toFormatter(Locale.ROOT),
            DateTimeFormatterBuilder().parseCaseInsensitive()
                .appendPattern("dd/MM/").appendValueReduced(ChronoField.YEAR, 2, 2, 2000).toFormatter(Locale.ROOT),
            DateTimeFormatterBuilder().parseCaseInsensitive()
                .appendPattern("dd-MMM-").appendValueReduced(ChronoField.YEAR, 2, 2, 2000).toFormatter(Locale.ROOT),
            DateTimeFormatterBuilder().parseCaseInsensitive()
                .appendPattern("dd MMM ").appendValueReduced(ChronoField.YEAR, 2, 2, 2000).toFormatter(Locale.ROOT)
        )
    }
}
