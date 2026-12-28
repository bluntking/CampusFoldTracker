/*
 * Ported from sarim2000/pennywiseai-tracker (AGPL-3.0).
 * Original path: app/src/main/java/com/pennywiseai/tracker/data/statement/GPayPdfParser.kt
 */
package com.campusfold.tracker.statement

import android.util.Log
import com.pennywiseai.parser.core.ParsedTransaction
import com.pennywiseai.parser.core.TransactionType
import java.math.BigDecimal
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Parses Google Pay PDF statement exports into [ParsedTransaction] objects.
 */
class GPayPdfParser : PdfStatementParser {

    companion object {
        private const val TAG = "GPayPdfParser"
        private const val DATE_FORMAT_PATTERN = "dd MMM, yyyy hh:mm a"
        private val NBSP_REGEX = Regex("""\p{Zs}""")
        private val WHITESPACE_COLLAPSE = Regex("""\s+""")
        private val SPLIT_ANCHOR_AMOUNT_REGEX = Regex("""\s+((?:₹|Rs\.?)\s*[0-9][0-9,]*(?:\.[0-9]{1,2})?)$""")
    }

    private val IST = TimeZone.getTimeZone("Asia/Kolkata")

    private val merchantAnchorRegex = Regex("""^Paid\s+to\s+(.+)$""", RegexOption.IGNORE_CASE)
    private val receivedAnchorRegex = Regex("""^Received\s+from\s+(.+)$""", RegexOption.IGNORE_CASE)
    private val bankAccountLineRegex = Regex("""^Paid\s+(?:by|to)\s+(.+?)\s+(\d{4})$""", RegexOption.IGNORE_CASE)
    private val upiIdRegex = Regex("""UPI\s+Transaction\s+ID[:\s]+(\d+)""", RegexOption.IGNORE_CASE)
    private val amountRegex = Regex("""^(?:₹|Rs\.?)\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)$""")

    private val dateLineRegex = Regex("""^(\d{1,2})\s+(\w{3}),?$""")
    private val fullDateLineRegex = Regex("""^(\d{1,2}\s+\w{3},\s+20\d{2})$""")
    private val datePrefixedRowRegex = Regex("""^(\d{1,2}\s+\w{3},\s+20\d{2})\s+(.+)$""")
    private val yearLineRegex = Regex("""^(20\d{2})$""")
    private val timeLineRegex = Regex("""^(\d{1,2}:\d{2})\s*([AaPp][Mm])(?:\s+(.+))?$""")

    override fun canHandle(text: String): Boolean {
        val lower = text.lowercase(Locale.ROOT)
        return ("google pay" in lower || "gpay" in lower) && "upi transaction id" in lower
    }

    override fun parse(text: String): List<ParsedTransaction> {
        val blocks = splitIntoBlocks(text.replace(NBSP_REGEX, " "))
        return blocks.mapIndexedNotNull { index, block -> parseBlock(block, index) }
    }

    private fun splitIntoBlocks(text: String): List<String> {
        val blocks = mutableListOf<String>()
        val current = StringBuilder()
        var pendingDate: String? = null
        var pendingYear: String? = null
        var pendingTime: String? = null
        var inBlock = false
        var awaitingAccount = false

        for (rawLine in text.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue

            val isDate = dateLineRegex.matches(line)
            val isFullDate = fullDateLineRegex.matches(line)
            val isYear = yearLineRegex.matches(line)
            val isTime = timeLineRegex.matches(line)

            val datePrefixedRow = datePrefixedRowRegex.find(line)
            if (datePrefixedRow != null) {
                val fullDate = datePrefixedRow.groupValues[1]
                val rest = datePrefixedRow.groupValues[2].trim()
                val rowParts = splitAnchorAndAmount(rest)
                if (isTransactionAnchor(rowParts.anchorLine)) {
                    awaitingAccount = false
                    if (inBlock && current.isNotEmpty()) {
                        blocks.add(current.toString().trim())
                        current.clear()
                    }
                    current.appendLine(fullDate)
                    current.appendLine(rowParts.anchorLine)
                    rowParts.amountLine?.let { current.appendLine(it) }
                    pendingDate = null
                    pendingYear = null
                    pendingTime = null
                    inBlock = true
                    continue
                }
            }

            if (awaitingAccount && pendingDate == null && bankAccountLineRegex.matches(line)) {
                current.appendLine(line)
                awaitingAccount = false
                continue
            }

            if (isTransactionAnchor(line)) {
                awaitingAccount = false
                if (inBlock && current.isNotEmpty()) {
                    blocks.add(current.toString().trim())
                    current.clear()
                }
                pendingDate?.let { current.appendLine(it) }
                pendingYear?.let { current.appendLine(it) }
                pendingTime?.let { current.appendLine(it) }
                pendingDate = null
                pendingYear = null
                pendingTime = null
                current.appendLine(line)
                inBlock = true
                continue
            }

            if (isDate) { pendingDate = line; continue }
            if (isFullDate) { pendingDate = line; pendingYear = null; continue }
            if (isYear) { pendingYear = line; continue }
            if (isTime && inBlock && !timeLineRegex.find(line)?.groupValues?.getOrNull(3).isNullOrBlank()) {
                current.appendLine(line)
                if (upiIdRegex.containsMatchIn(line)) awaitingAccount = true
                continue
            }
            if (isTime) { pendingTime = line; continue }

            if (inBlock) {
                current.appendLine(line)
                if (upiIdRegex.containsMatchIn(line)) awaitingAccount = true
            }
        }

        if (current.isNotEmpty()) blocks.add(current.toString().trim())
        return blocks
    }

    private fun isTransactionAnchor(line: String): Boolean =
        receivedAnchorRegex.matches(line) || merchantAnchorRegex.matches(line)

    private fun parseBlock(block: String, index: Int): ParsedTransaction? {
        val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val anchorLine = lines.firstOrNull { isTransactionAnchor(it) } ?: return null
        val isExpense = merchantAnchorRegex.matches(anchorLine)
        val type = if (isExpense) TransactionType.EXPENSE else TransactionType.INCOME
        val merchant = extractMerchant(anchorLine, isExpense) ?: return null
        val amount = extractAmount(lines) ?: return null
        val timestamp = extractTimestamp(lines, merchant)
        if (timestamp == null) {
            Log.w(TAG, "Skipping GPay PDF block #$index for '$merchant' with unparseable timestamp")
            return null
        }
        val upiId = lines.firstNotNullOfOrNull { upiIdRegex.find(it)?.groupValues?.get(1) }
        val account = extractAccountInfo(lines.drop(lines.indexOf(anchorLine) + 1))

        return ParsedTransaction(
            amount = amount,
            type = type,
            merchant = merchant,
            reference = upiId,
            accountLast4 = account.last4,
            balance = null,
            smsBody = block,
            sender = "GPay PDF",
            timestamp = timestamp,
            bankName = account.bankName ?: "Google Pay"
        )
    }

    private fun extractMerchant(anchorLine: String, isExpense: Boolean): String? {
        val regex = if (isExpense) merchantAnchorRegex else receivedAnchorRegex
        return regex.find(anchorLine)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun extractAmount(lines: List<String>): BigDecimal? {
        for (line in lines) {
            val raw = amountRegex.find(line)?.groupValues?.get(1) ?: continue
            val amount = raw.replace(",", "").toBigDecimalOrNull()
            if (amount != null) return amount
        }
        return null
    }

    private fun extractTimestamp(lines: List<String>, merchant: String): Long? {
        var dateLine: String? = null
        var yearLine: String? = null
        var timeLine: String? = null

        for (line in lines) {
            when {
                dateLine == null && (dateLineRegex.matches(line) || fullDateLineRegex.matches(line)) -> dateLine = line
                yearLine == null && yearLineRegex.matches(line) -> yearLine = line
                timeLine == null && timeLineRegex.matches(line) -> {
                    val match = timeLineRegex.find(line)
                    timeLine = listOfNotNull(
                        match?.groupValues?.getOrNull(1),
                        match?.groupValues?.getOrNull(2)
                    ).joinToString(" ")
                }
            }
            if (dateLine != null && (yearLine != null || fullDateLineRegex.matches(dateLine)) && timeLine != null) break
        }

        if (dateLine == null || timeLine == null || (yearLine == null && !fullDateLineRegex.matches(dateLine))) {
            Log.w(TAG, "Incomplete timestamp for '$merchant'")
            return null
        }

        val dateClean = dateLine.trimEnd(',', ' ')
        val timeClean = timeLine.replace(WHITESPACE_COLLAPSE, " ").uppercase(Locale.ROOT)
        val combined = if (fullDateLineRegex.matches(dateLine)) {
            "$dateClean $timeClean"
        } else {
            "$dateClean, $yearLine $timeClean"
        }

        return try {
            SimpleDateFormat(DATE_FORMAT_PATTERN, Locale.ENGLISH).apply {
                timeZone = IST
                isLenient = false
            }.parse(combined)?.time
        } catch (_: Exception) {
            null
        }
    }

    private fun splitAnchorAndAmount(value: String): RowParts {
        val amountMatch = SPLIT_ANCHOR_AMOUNT_REGEX
            .find(value)
            ?: return RowParts(value.trim(), null)
        return RowParts(value.substring(0, amountMatch.range.first).trim(), amountMatch.groupValues[1].trim())
    }

    private fun extractAccountInfo(lines: List<String>): AccountInfo {
        val accountLine = lines.firstOrNull { bankAccountLineRegex.matches(it) } ?: return AccountInfo(null, null)
        val match = bankAccountLineRegex.find(accountLine)
        return AccountInfo(
            bankName = match?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() },
            last4 = match?.groupValues?.getOrNull(2)?.trim()
        )
    }

    private data class AccountInfo(val bankName: String?, val last4: String?)
    private data class RowParts(val anchorLine: String, val amountLine: String?)
}
