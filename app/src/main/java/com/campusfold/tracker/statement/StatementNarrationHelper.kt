package com.campusfold.tracker.statement

import com.campusfold.tracker.data.entity.TransactionType
import com.campusfold.tracker.parser.model.Direction
import java.math.BigDecimal
import java.math.RoundingMode
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.temporal.ChronoField
import java.util.Locale

data class NarrationDetails(
    val merchantRaw: String,
    val reference: String?,
    val suggestedType: TransactionType
)

data class ParsedAmount(
    val absPaise: Long,
    val isCredit: Boolean?,
    val isNegative: Boolean
)

/**
 * Shared narration, money, date, and fingerprinting helpers for bank/card statement parsers.
 * All money conversion uses [BigDecimal] to guarantee exact integer paise arithmetic with zero float drift.
 */
object StatementNarrationHelper {

    private val HUNDRED = BigDecimal(100)

    // UPI formats:
    //   UPI/P2M/666113532290/DD STORE/...
    //   UPI/P2A/218606473101/KAVYA KOH/KKBK/Sent
    //   UPI/P2P/123456789012/JOHN DOE/...
    //   UPI/SWIGGY/123456789012/UPI/...
    //   UPIAR/123456789012/CR/MERCHANT/...
    private val UPI_MODE_REF_MERCHANT = Regex(
        """(?i)\bUPI/(?:P2M|P2A|P2P)/(\d{9,16})/([^/]+)""",
        RegexOption.IGNORE_CASE
    )
    private val UPI_MERCHANT_REF = Regex(
        """(?i)\bUPI/([^/\d][^/]*)/(\d{9,16})(?:/|$)"""
    )
    private val UPI_REF_FIRST = Regex(
        """(?i)\bUPI(?:AR|AB|DR|CR)?/(\d{9,16})/(?:(?:CR|DR|P2M|P2A|P2P)/)?([^/]+)"""
    )

    // IMPS / NEFT / RTGS
    private val IMPS_P2X_PATTERN = Regex(
        """(?i)\bIMPS/(?:P2A|P2M|P2P)/([A-Z0-9]{6,20})/([^/]+)"""
    )
    private val IMPS_GENERIC_PATTERN = Regex(
        """(?i)\bIMPS/([A-Z0-9]{6,20})/([^/]+)"""
    )
    private val NEFT_PATTERN = Regex(
        """(?i)\bNEFT(?:/|\s*-\s*)([A-Z0-9]{6,24})(?:/|\s*-\s*)([^/\-]+)"""
    )
    private val RTGS_PATTERN = Regex(
        """(?i)\bRTGS(?:/|\s*-\s*)([A-Z0-9]{6,24})(?:/|\s*-\s*)([^/\-]+)"""
    )

    // ATM / POS
    private val ATM_PATTERN = Regex(
        """(?i)\b(?:ATM[-/\s]*(?:WDL|CASH)?|ATW|NFS/CASH\s*WDL)[/\s-]*(?:(\d{6,16})[/\s-]+)?(.+)?"""
    )
    private val POS_PATTERN = Regex(
        """(?i)\b(?:POS|ECOM\s*PUR|PUR)[/\s-]+(\d{6,16})[/\s-]+(.+)"""
    )
    private val POS_NO_REF_PATTERN = Regex(
        """(?i)\bPOS\s+(.+)"""
    )

    // Generic reference fallbacks
    private val GENERIC_REF_LABEL = Regex(
        """(?i)\b(?:RRN|UTR|REF(?:\s*NO\.?)?|TXN(?:\s*ID)?)\s*[:#/-]?\s*([A-Z0-9]{8,22})\b"""
    )
    private val GENERIC_12_DIGIT_RRN = Regex("""\b(\d{12})\b""")

    private val WHITESPACE_COLLAPSE = Regex("""\s+""")
    private val TRAILING_UPI_NOISE = Regex(
        """(?i)\s*/\s*(?:sent|payment|upi|paid|from.*|to.*|na|okaxis|okhdfcbank|okicici|oksbi|ybl|ibl|axl|paytm)$"""
    )
    private val CURRENCY_TOKEN = Regex("""(?i)\b(?:INR|RS)(?:\.|\b)|₹""")
    private val CR_DR_SUFFIX = Regex("""(?i)\s*(CR|DR)\.?$""")

    private val DATE_FORMATTERS: List<DateTimeFormatter> = listOf(
        DateTimeFormatter.ofPattern("dd-MM-yyyy", Locale.ROOT),
        DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ROOT),
        DateTimeFormatter.ofPattern("d-M-yyyy", Locale.ROOT),
        DateTimeFormatter.ofPattern("d/M/yyyy", Locale.ROOT),
        DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.ROOT),
        DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ROOT),
        DateTimeFormatter.ofPattern("dd-MMM-yyyy", Locale.ROOT),
        DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ROOT),
        DateTimeFormatter.ofPattern("d-MMM-yyyy", Locale.ROOT),
        DateTimeFormatterBuilder()
            .parseCaseInsensitive()
            .appendPattern("dd-MM-")
            .appendValueReduced(ChronoField.YEAR, 2, 2, 2000)
            .toFormatter(Locale.ROOT),
        DateTimeFormatterBuilder()
            .parseCaseInsensitive()
            .appendPattern("dd/MM/")
            .appendValueReduced(ChronoField.YEAR, 2, 2, 2000)
            .toFormatter(Locale.ROOT),
        DateTimeFormatterBuilder()
            .parseCaseInsensitive()
            .appendPattern("dd MMM ")
            .appendValueReduced(ChronoField.YEAR, 2, 2, 2000)
            .toFormatter(Locale.ROOT),
        DateTimeFormatterBuilder()
            .parseCaseInsensitive()
            .appendPattern("dd-MMM-")
            .appendValueReduced(ChronoField.YEAR, 2, 2, 2000)
            .toFormatter(Locale.ROOT)
    )

    private val ACCOUNT_LAST4_PATTERNS = listOf(
        Regex("""(?i)(?:card|account|a/c|acct)\s*(?:no\.?|number)?\s*[:\-]?\s*(?:\d{4,6}[\s\-]*)?[xX*]+(?:[xX*\s\-]*[xX*])?[\s\-]*(\d{4})\b"""),
        Regex("""(?i)[xX*]{4,}[\s\-]*(\d{4})\b"""),
        Regex("""(?i)(?:account|a/c|acct)\s*(?:no\.?|number|ending\s*(?:in|with))\s*[:\-]?\s*(\d{4,})\b"""),
        Regex("""(?i)(?:card\s*(?:no\.?|number)?|ending\s*(?:in|with))\s*[:\-]?\s*(\d{4})\b""")
    )

    /**
     * Parses a rupee string into exact signed Long paise using [BigDecimal].
     *
     * Handles Indian grouping (`1,23,456.78`), optional `INR`/`Rs.`/`₹`,
     * trailing `CR`/`DR` (note: DR does NOT negate here because callers use [parseAmountWithCrDr]
     * when CR/DR carries direction semantics), and parenthesized negatives `(500.00)`.
     */
    fun rupeesStrToPaise(raw: String?): Long? {
        val parsed = parseAmountWithCrDr(raw) ?: return null
        return if (parsed.isNegative) -parsed.absPaise else parsed.absPaise
    }

    /**
     * Parses a rupee string returning absolute paise, optional CR/DR flag (`true` = CR, `false` = DR),
     * and whether the raw value was explicitly negative (`-` or parentheses).
     */
    fun parseAmountWithCrDr(raw: String?): ParsedAmount? {
        if (raw.isNullOrBlank()) return null
        var s = raw.trim()
        if (s == "-" || s == "--" || s.equals("NA", ignoreCase = true) || s.equals("N/A", ignoreCase = true)) {
            return null
        }

        var isCredit: Boolean? = null
        val crDrMatch = CR_DR_SUFFIX.find(s)
        if (crDrMatch != null) {
            isCredit = crDrMatch.groupValues[1].uppercase(Locale.ROOT) == "CR"
            s = s.substring(0, crDrMatch.range.first).trim()
        }

        s = CURRENCY_TOKEN.replace(s, "").trim()

        var isNegative = false
        if (s.startsWith("(") && s.endsWith(")")) {
            isNegative = true
            s = s.substring(1, s.length - 1).trim()
        }
        if (s.startsWith("-")) {
            isNegative = true
            s = s.substring(1).trim()
        } else if (s.startsWith("+")) {
            s = s.substring(1).trim()
        }

        // Remove commas and internal spaces used for grouping
        val normalized = s.replace(",", "").replace(" ", "")
        if (normalized.isEmpty()) return null
        if (!normalized.matches(Regex("""^\d+(?:\.\d{1,4})?$"""))) return null

        return try {
            val bd = BigDecimal(normalized)
                .multiply(HUNDRED)
                .setScale(0, RoundingMode.HALF_UP)
            ParsedAmount(
                absPaise = bd.longValueExact(),
                isCredit = isCredit,
                isNegative = isNegative
            )
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Parses a date string into start-of-day epoch millis in [zoneId].
     */
    fun parseDateToStartOfDayMillis(raw: String?, zoneId: ZoneId = ZoneId.systemDefault()): Long? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw.trim()
            .replace(WHITESPACE_COLLAPSE, " ")
            .replace(Regex("""(?i)(\d{1,2})(st|nd|rd|th)\b"""), "$1")
            .trim()
        // Allow trailing time suffix (e.g., "22-10-2026 14:30:00") by taking leading date token if needed
        val dateToken = Regex("""^(\d{1,2}[-/]\d{1,2}[-/]\d{2,4}|\d{4}-\d{2}-\d{2}|\d{1,2}[\s-][A-Za-z]{3}[\s-]\d{2,4})""")
            .find(cleaned)?.value ?: cleaned

        val normalizedMonth = dateToken.split(Regex("[-/\\s]+"))
            .joinToString(
                separator = when {
                    dateToken.contains('/') -> "/"
                    dateToken.contains('-') -> "-"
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
            try {
                val localDate = LocalDate.parse(normalizedMonth, fmt)
                return localDate.atStartOfDay(zoneId).toInstant().toEpochMilli()
            } catch (_: Exception) {
                // try next formatter
            }
        }
        return null
    }

    /**
     * Extracts clean merchant name, optional reference/RRN, and suggested [TransactionType]
     * from a bank or credit card statement narration line.
     */
    fun parseNarration(
        description: String,
        direction: Direction,
        isCreditCard: Boolean = false
    ): NarrationDetails {
        val clean = description.trim().replace(WHITESPACE_COLLAPSE, " ")
        var reference: String? = null
        var merchant: String? = null

        UPI_MODE_REF_MERCHANT.find(clean)?.let { m ->
            reference = m.groupValues[1].trim()
            merchant = m.groupValues[2].trim()
        }
        if (merchant == null) {
            UPI_MERCHANT_REF.find(clean)?.let { m ->
                val candidate = m.groupValues[1].trim()
                if (!candidate.equals("P2M", ignoreCase = true) &&
                    !candidate.equals("P2A", ignoreCase = true) &&
                    !candidate.equals("P2P", ignoreCase = true)
                ) {
                    merchant = candidate
                    reference = m.groupValues[2].trim()
                }
            }
        }
        if (merchant == null) {
            UPI_REF_FIRST.find(clean)?.let { m ->
                reference = m.groupValues[1].trim()
                merchant = m.groupValues[2].trim()
            }
        }
        if (merchant == null) {
            IMPS_P2X_PATTERN.find(clean)?.let { m ->
                reference = m.groupValues[1].trim()
                merchant = m.groupValues[2].trim()
            }
        }
        if (merchant == null) {
            IMPS_GENERIC_PATTERN.find(clean)?.let { m ->
                reference = m.groupValues[1].trim()
                merchant = m.groupValues[2].trim()
            }
        }
        if (merchant == null) {
            NEFT_PATTERN.find(clean)?.let { m ->
                reference = m.groupValues[1].trim()
                merchant = m.groupValues[2].trim()
            }
        }
        if (merchant == null) {
            RTGS_PATTERN.find(clean)?.let { m ->
                reference = m.groupValues[1].trim()
                merchant = m.groupValues[2].trim()
            }
        }
        if (merchant == null && isAtmDescription(clean)) {
            val m = ATM_PATTERN.find(clean)
            if (m != null) {
                reference = m.groupValues[1].takeIf { it.isNotBlank() }
                merchant = m.groupValues[2].takeIf { it.isNotBlank() }?.let { "ATM $it" } ?: "ATM Withdrawal"
            } else {
                merchant = "ATM Withdrawal"
            }
        }
        if (merchant == null) {
            POS_PATTERN.find(clean)?.let { m ->
                reference = m.groupValues[1].trim()
                merchant = m.groupValues[2].trim()
            }
        }
        if (merchant == null) {
            POS_NO_REF_PATTERN.find(clean)?.let { m ->
                merchant = m.groupValues[1].trim()
            }
        }

        if (reference.isNullOrBlank()) {
            reference = GENERIC_REF_LABEL.find(clean)?.groupValues?.get(1)?.trim()
                ?: GENERIC_12_DIGIT_RRN.find(clean)?.groupValues?.get(1)?.trim()
        }

        val normalizedRef = normalizeReference(reference)
        val rawMerchant = sanitizeMerchant(merchant ?: clean)
        val suggestedType = classifyType(clean, direction, isCreditCard)

        return NarrationDetails(
            merchantRaw = rawMerchant.ifBlank { if (direction == Direction.CREDIT) "Credit" else "Debit" },
            reference = normalizedRef,
            suggestedType = suggestedType
        )
    }

    fun normalizeReference(ref: String?): String? {
        val cleaned = ref?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.isNotBlank() }
        return cleaned
    }

    fun formatLocalDateKey(epochMillis: Long, zoneId: ZoneId = ZoneId.systemDefault()): String {
        return Instant.ofEpochMilli(epochMillis)
            .atZone(zoneId)
            .toLocalDate()
            .format(DateTimeFormatter.ISO_LOCAL_DATE)
    }

    /**
     * Deterministic SHA-256 fingerprint for idempotent re-import and deduplication.
     */
    fun computeRowFingerprint(
        dateMillis: Long,
        amountPaise: Long,
        direction: Direction,
        description: String,
        reference: String?,
        occurrenceIndex: Int,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): String {
        val dateKey = formatLocalDateKey(dateMillis, zoneId)
        val normDesc = description.trim().replace(WHITESPACE_COLLAPSE, " ").uppercase(Locale.ROOT)
        val normRef = normalizeReference(reference) ?: ""
        val payload = "stmt|$dateKey|$amountPaise|${direction.name}|$normDesc|$normRef|$occurrenceIndex"
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = digest.digest(payload.toByteArray(StandardCharsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(Locale.ROOT, it) }
    }

    /**
     * Assigns sequential occurrence indices for identical rows within the same statement
     * and computes a unique [ParsedStatementRow.rowFingerprint] for each.
     */
    fun withOccurrenceFingerprints(
        rows: List<ParsedStatementRow>,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<ParsedStatementRow> {
        val counts = mutableMapOf<String, Int>()
        return rows.map { row ->
            val dateKey = formatLocalDateKey(row.dateMillis, zoneId)
            val normDesc = row.description.trim().replace(WHITESPACE_COLLAPSE, " ").uppercase(Locale.ROOT)
            val normRef = normalizeReference(row.reference) ?: ""
            val baseKey = "$dateKey|${row.amountPaise}|${row.direction.name}|$normDesc|$normRef"
            val occ = counts.getOrDefault(baseKey, 0)
            counts[baseKey] = occ + 1
            row.copy(
                rowFingerprint = computeRowFingerprint(
                    dateMillis = row.dateMillis,
                    amountPaise = row.amountPaise,
                    direction = row.direction,
                    description = row.description,
                    reference = row.reference,
                    occurrenceIndex = occ,
                    zoneId = zoneId
                )
            )
        }
    }

    fun extractAccountLast4(text: String): String? {
        for (pattern in ACCOUNT_LAST4_PATTERNS) {
            val match = pattern.find(text)
            if (match != null) {
                val digits = match.groupValues[1].filter { it.isDigit() }
                if (digits.length >= 4) return digits.takeLast(4)
            }
        }
        return null
    }

    private fun isAtmDescription(clean: String): Boolean {
        val upper = clean.uppercase(Locale.ROOT)
        return upper.contains("ATM-WDL") ||
            upper.contains("ATM WDL") ||
            upper.contains("ATM/") ||
            upper.startsWith("ATW/") ||
            upper.contains("NFS/CASH WDL") ||
            upper.contains("CASH WDL") ||
            upper.contains("ATM CASH")
    }

    private fun sanitizeMerchant(raw: String): String {
        var s = raw.trim().replace(WHITESPACE_COLLAPSE, " ")
        s = TRAILING_UPI_NOISE.replace(s, "").trim()
        s = s.trim('/', '-', ',', ';', '.')
        // Trim trailing state/bank suffixes often tacked onto Axis POS/UPI narrations if very noisy
        s = s.replace(Regex("""(?i)\s+(?:sent|paid)$"""), "").trim()
        return s.take(80)
    }

    private fun classifyType(description: String, direction: Direction, isCreditCard: Boolean): TransactionType {
        val upper = description.uppercase(Locale.ROOT)

        if (isCreditCard) {
            return if (direction == Direction.CREDIT) {
                val isBillPayment = listOf(
                    "THANK YOU",
                    "BBPS",
                    "CRED ",
                    "CRED/",
                    "CREDAPP",
                    "PAYMENT RECEIVED",
                    "PYMT",
                    "AUTOPAY",
                    "AUTO PAY",
                    "BILL PAY",
                    "BILLDESK",
                    "NEFT",
                    "IMPS",
                    "RTGS",
                    "NETBANKING",
                    "MB PAYMENT",
                    "IB PAYMENT"
                ).any { upper.contains(it) } || upper == "CRED"
                if (isBillPayment) TransactionType.CC_BILL_TRANSFER else TransactionType.REFUND
            } else {
                if (upper.contains("EMI") || upper.contains("INSTALLMENT") || upper.contains("INSTALMENT")) {
                    TransactionType.EMI
                } else {
                    TransactionType.EXPENSE
                }
            }
        }

        // Savings / Current account classification
        if (direction == Direction.CREDIT) {
            val isRefund = listOf(
                "REFUND",
                "REVERSAL",
                "REV/",
                "REV-",
                "CASHBACK",
                "CASH BACK",
                "CHARGEBACK"
            ).any { upper.contains(it) }
            if (isRefund) return TransactionType.REFUND

            if (upper.contains("OWN ACCOUNT") || upper.contains("SELF TRANSFER") || upper.contains("SELF TRF")) {
                return TransactionType.OWN_TRANSFER
            }
            return TransactionType.INCOME
        } else {
            if (isAtmDescription(upper)) return TransactionType.ATM

            if (upper.contains("OWN ACCOUNT") || upper.contains("SELF TRANSFER") || upper.contains("SELF TRF")) {
                return TransactionType.OWN_TRANSFER
            }

            val isCcBill = listOf(
                "CRED CLUB",
                "CRED/",
                "CRED ",
                "CREDIT CARD",
                "CC BILL",
                "AXIS BANK CARD",
                "BBPSCC",
                "CARD PAYMENT",
                "CARD BILL"
            ).any { upper.contains(it) }
            if (isCcBill) return TransactionType.CC_BILL_TRANSFER

            val isEmi = Regex("""\b(EMI|NACH|ECS|AUTO\s*DEBIT|ACH-DR|ACH/)\b""").containsMatchIn(upper)
            if (isEmi) return TransactionType.EMI

            val isInvestment = listOf(
                "MUTUAL FUND",
                "ZERODHA",
                "GROWW",
                "UPSTOX",
                "KUVERA",
                "INDMONEY",
                "COIN ",
                "ICCL",
                "NSCCL",
                "BSE STAR",
                "SIP ",
                "NPS ",
                "PPF ",
                "FIXED DEPOSIT"
            ).any { upper.contains(it) }
            if (isInvestment) return TransactionType.INVESTMENT

            return TransactionType.EXPENSE
        }
    }
}
