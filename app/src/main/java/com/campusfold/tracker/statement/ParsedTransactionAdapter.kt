package com.campusfold.tracker.statement

import com.campusfold.tracker.data.entity.TransactionType as AppTransactionType
import com.campusfold.tracker.parser.model.Direction
import com.pennywiseai.parser.core.ParsedTransaction
import com.pennywiseai.parser.core.TransactionType as CoreTransactionType
import java.math.BigDecimal
import java.math.RoundingMode
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Pure mapper converting PennyWise AI's [ParsedTransaction] rows into CampusFold's
 * [ParsedStatement] / [ParsedStatementRow] models using exact [BigDecimal] paise math.
 *
 * Also hosts shared pure helpers ([normalizeReference], [formatLocalDateKey], [extractAccountLast4])
 * previously provided by `StatementNarrationHelper`.
 */
object ParsedTransactionAdapter {

    private val HUNDRED_SHIFT = 2
    private val WHITESPACE_COLLAPSE = Regex("""\s+""")

    private val ACCOUNT_LAST4_PATTERNS = listOf(
        Regex("""(?i)(?:card|account|a/c|acct)\s*(?:no\.?|number|num)?\s*[:\-]?\s*(?:\d{4,6}[\s\-]*)?[xX*•]+(?:[xX*•\s\-]*[xX*•])?[\s\-]*(\d{4})\b"""),
        Regex("""(?i)[xX*•]{4,}[\s\-]*(\d{4})\b"""),
        Regex("""(?i)(?:account|a/c|acct)\s*(?:no\.?|number|num|ending\s*(?:in|with))\s*[:\-]?\s*(\d{4,})\b"""),
        Regex("""(?i)(?:card\s*(?:no\.?|number)?|ending\s*(?:in|with))\s*[:\-]?\s*(\d{4})\b""")
    )

    private val BANK_HINTS = listOf(
        "axis" to "Axis Bank",
        "hdfc" to "HDFC Bank",
        "icici" to "ICICI Bank",
        "state bank" to "State Bank of India",
        "sbi" to "State Bank of India",
        "punjab national" to "Punjab National Bank",
        "pnb" to "Punjab National Bank",
        "kotak" to "Kotak Mahindra Bank",
        "indusind" to "IndusInd Bank",
        "idfc" to "IDFC FIRST Bank",
        "yes bank" to "Yes Bank",
        "federal" to "Federal Bank",
        "slice" to "Slice",
        "paytm" to "Paytm",
        "phonepe" to "PhonePe",
        "google pay" to "Google Pay",
        "gpay" to "Google Pay",
        "baroda" to "Bank of Baroda",
        "canara" to "Canara Bank",
        "union bank" to "Union Bank of India"
    )

    fun toParsedStatement(
        transactions: List<ParsedTransaction>,
        fallbackBankName: String = "Bank",
        statementType: StatementType = StatementType.SAVINGS,
        accountLast4Hint: String? = null,
        warnings: List<String> = emptyList(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): ParsedStatement {
        val seen = HashMap<String, Int>()
        val rows = transactions.mapNotNull { tx ->
            if (tx.type == CoreTransactionType.BALANCE_UPDATE) return@mapNotNull null
            val amountPaise = bigDecimalToPaiseExact(tx.amount.abs()) ?: return@mapNotNull null
            if (amountPaise <= 0L) return@mapNotNull null

            val direction = mapDirection(tx.type)
            val description = tx.smsBody.trim().ifBlank { tx.merchant.orEmpty() }
            val suggestedType = mapSuggestedType(tx.type, tx.merchant.orEmpty(), description)
            val reference = normalizeReference(tx.reference)
            val runningBalance = tx.balance?.let(::bigDecimalToPaiseExact)
            val merchantRaw = tx.merchant?.trim()?.takeIf { it.isNotEmpty() }
                ?: if (direction == Direction.CREDIT) "Credit" else "Debit"

            val dateKey = formatLocalDateKey(tx.timestamp, zoneId)
            val normDesc = description.replace(WHITESPACE_COLLAPSE, " ").uppercase(Locale.ROOT)
            val baseKey = "$dateKey|$amountPaise|${direction.name}|$normDesc|${reference.orEmpty()}"
            val occ = seen.getOrDefault(baseKey, 0)
            seen[baseKey] = occ + 1

            ParsedStatementRow(
                dateMillis = tx.timestamp,
                description = description,
                amountPaise = amountPaise,
                direction = direction,
                suggestedType = suggestedType,
                merchantRaw = merchantRaw,
                reference = reference,
                runningBalancePaise = runningBalance,
                rowFingerprint = computeFingerprint(dateKey, amountPaise, direction, normDesc, reference, occ)
            )
        }

        val resolvedBankName = transactions.firstNotNullOfOrNull { it.bankName.takeIf(String::isNotBlank) }
            ?: fallbackBankName
        val resolvedLast4 = accountLast4Hint?.takeIf { it.isNotBlank() }
            ?: transactions.firstNotNullOfOrNull { it.accountLast4?.takeIf(String::isNotBlank) }
        val resolvedStatementType = if (transactions.isNotEmpty() && transactions.all { it.isFromCard }) {
            StatementType.CREDIT_CARD
        } else {
            statementType
        }

        val closingRow = findClosingBalanceRow(rows)
        val periodStart = rows.minOfOrNull { it.dateMillis }
        val periodEnd = rows.maxOfOrNull { it.dateMillis }

        return ParsedStatement(
            bankName = resolvedBankName,
            statementType = resolvedStatementType,
            accountLast4 = resolvedLast4,
            periodStartMillis = periodStart,
            periodEndMillis = periodEnd,
            closingBalancePaise = closingRow?.runningBalancePaise,
            closingBalanceAsOfMillis = closingRow?.dateMillis,
            rows = rows,
            warnings = warnings
        )
    }

    fun bigDecimalToPaiseExact(value: BigDecimal): Long? {
        return runCatching {
            value.movePointRight(HUNDRED_SHIFT)
                .setScale(0, RoundingMode.HALF_UP)
                .longValueExact()
        }.getOrNull()
    }

    fun normalizeReference(ref: String?): String? =
        ref?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.isNotBlank() }

    fun formatLocalDateKey(epochMillis: Long, zoneId: ZoneId = ZoneId.systemDefault()): String =
        Instant.ofEpochMilli(epochMillis)
            .atZone(zoneId)
            .toLocalDate()
            .format(DateTimeFormatter.ISO_LOCAL_DATE)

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

    fun detectBankNameHint(text: String): String? {
        val lower = text.lowercase(Locale.ROOT)
        return BANK_HINTS.firstOrNull { (key, _) ->
            if (key.length <= 3) Regex("""\b${Regex.escape(key)}\b""").containsMatchIn(lower)
            else lower.contains(key)
        }?.second
    }

    private fun mapDirection(coreType: CoreTransactionType): Direction = when (coreType) {
        CoreTransactionType.INCOME -> Direction.CREDIT
        CoreTransactionType.EXPENSE,
        CoreTransactionType.CREDIT,
        CoreTransactionType.TRANSFER,
        CoreTransactionType.INVESTMENT,
        CoreTransactionType.BALANCE_UPDATE -> Direction.DEBIT
    }

    private fun mapSuggestedType(
        coreType: CoreTransactionType,
        merchant: String,
        description: String
    ): AppTransactionType {
        val upper = "$merchant $description".uppercase(Locale.ROOT)
        return when (coreType) {
            CoreTransactionType.INCOME -> {
                if (listOf("REFUND", "REVERSAL", "CASHBACK", "CHARGEBACK").any { upper.contains(it) }) {
                    AppTransactionType.REFUND
                } else {
                    AppTransactionType.INCOME
                }
            }
            CoreTransactionType.TRANSFER -> AppTransactionType.OWN_TRANSFER
            CoreTransactionType.INVESTMENT -> AppTransactionType.INVESTMENT
            CoreTransactionType.EXPENSE,
            CoreTransactionType.CREDIT,
            CoreTransactionType.BALANCE_UPDATE -> when {
                upper.contains("ATM-WDL") || upper.contains("ATM WDL") || upper.contains("ATW/") || upper.contains("CASH WDL") -> AppTransactionType.ATM
                listOf("CRED CLUB", "CREDIT CARD BILL", "CC BILL", "CARD PAYMENT").any { upper.contains(it) } -> AppTransactionType.CC_BILL_TRANSFER
                Regex("""\b(EMI|NACH|AUTO\s*DEBIT|ACH-DR)\b""").containsMatchIn(upper) -> AppTransactionType.EMI
                else -> AppTransactionType.EXPENSE
            }
        }
    }

    private fun findClosingBalanceRow(rows: List<ParsedStatementRow>): ParsedStatementRow? {
        val withBalance = rows.filter { it.runningBalancePaise != null }
        if (withBalance.isEmpty()) return null
        val first = withBalance.first()
        val last = withBalance.last()
        val newestFirst = if (first.dateMillis != last.dateMillis) {
            first.dateMillis > last.dateMillis
        } else if (withBalance.size >= 2) {
            val second = withBalance[1]
            val a = first.runningBalancePaise!!
            val b = second.runningBalancePaise!!
            val firstSigned = if (first.direction == Direction.CREDIT) first.amountPaise else -first.amountPaise
            val secondSigned = if (second.direction == Direction.CREDIT) second.amountPaise else -second.amountPaise
            (b - a) != secondSigned && (a - b) == firstSigned
        } else {
            false
        }
        return if (newestFirst) first else last
    }

    private fun computeFingerprint(
        dateKey: String,
        amountPaise: Long,
        direction: Direction,
        normalizedDesc: String,
        normalizedRef: String?,
        occurrenceIndex: Int
    ): String {
        val payload = "stmt|$dateKey|$amountPaise|${direction.name}|$normalizedDesc|${normalizedRef.orEmpty()}|$occurrenceIndex"
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = digest.digest(payload.toByteArray(StandardCharsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(Locale.ROOT, it) }
    }
}
