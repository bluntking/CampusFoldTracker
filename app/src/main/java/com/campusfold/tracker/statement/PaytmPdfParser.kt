/*
 * Ported from sarim2000/pennywiseai-tracker (AGPL-3.0).
 * Original path: app/src/main/java/com/pennywiseai/tracker/data/statement/PaytmPdfParser.kt
 */
package com.campusfold.tracker.statement

import android.util.Log
import com.pennywiseai.parser.core.ParsedTransaction
import com.pennywiseai.parser.core.TransactionType
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * Parses Paytm UPI statement PDF exports into [ParsedTransaction] objects.
 */
class PaytmPdfParser : PdfStatementParser {

    companion object {
        private const val TAG = "PaytmPdfParser"
        private val CUT_AT_REGEX = Regex("""\s+(?:Note:|Tag:)|\s*[+-]\s*Rs\.""")
        private val WHITESPACE_COLLAPSE = Regex("""\s+""")
    }

    private val IST = TimeZone.getTimeZone("Asia/Kolkata")

    private val dateTimeFormat = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() = SimpleDateFormat("dd MMM yyyy hh:mm a", Locale.ENGLISH).apply {
            timeZone = IST
            isLenient = false
        }
    }

    private val dateLineRegex = Regex("""^(\d{1,2})\s+([A-Za-z]{3})$""")
    private val timeLineRegex = Regex("""^(\d{1,2}:\d{2})\s*([AaPp][Mm])$""")
    private val signedAmountRegex = Regex("""^([+-])\s*Rs\.?\s*([\d,]+(?:\.\d{1,2})?)$""")
    private val inlineAmountRegex = Regex("""([+-])\s*Rs\.?\s*([\d,]+(?:\.\d{1,2})?)\s*$""")
    private val upiRefRegex = Regex("""UPI\s+Ref\s+No[:\s]+(\d+)""", RegexOption.IGNORE_CASE)
    private val statementPeriodRegex = Regex(
        """(\d{1,2})\s+([A-Za-z]{3})'(\d{2})\s*-\s*(\d{1,2})\s+([A-Za-z]{3})'(\d{2})"""
    )
    private val accountLineRegex = Regex("""^(.+?)\s*-\s*(\d{1,4})$""")
    private val CATEGORY_MARKER = Regex("""^#\s*\S+\s+""")

    private val anchorPrefixes = listOf(
        "Cashback received from",
        "Money sent to",
        "Received from",
        "Paid to",
        "Paid for",
        "Recharge of",
        "Automatic payment for",
        "Automatic payment of",
        "Purchase of"
    )

    private val skipAnchorPrefixes = listOf(
        "Money blocked for",
        "Money unblocked for"
    )

    private val headerPrefixes = listOf(
        "Page ",
        "For any queries",
        "Contact Us",
        "Passbook Payments History",
        "All payments done by you",
        "Date &",
        "Transaction Details"
    )

    override fun canHandle(text: String): Boolean {
        val lower = text.lowercase(Locale.ROOT)
        return "paytm" in lower && "upi ref no" in lower
    }

    override fun parse(text: String): List<ParsedTransaction> {
        val period = extractStatementPeriod(text)
        val blocks = splitIntoBlocks(text)
        return blocks.mapIndexedNotNull { index, block -> parseBlock(block, index, period) }
    }

    private fun splitIntoBlocks(text: String): List<String> {
        val blocks = mutableListOf<String>()
        val current = StringBuilder()
        var pendingDate: String? = null
        var inBlock = false

        for (rawLine in text.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (isHeaderLine(line)) continue

            if (dateLineRegex.matches(line)) {
                pendingDate = line
                continue
            }

            if (timeLineRegex.matches(line) && pendingDate != null) {
                if (inBlock && current.isNotEmpty()) {
                    blocks.add(current.toString().trim())
                    current.clear()
                }
                current.appendLine(pendingDate)
                current.appendLine(line)
                pendingDate = null
                inBlock = true
                continue
            }

            pendingDate = null
            if (inBlock) current.appendLine(line)
        }

        if (current.isNotEmpty()) blocks.add(current.toString().trim())
        return blocks
    }

    private fun isHeaderLine(line: String): Boolean {
        if (line == "Time") return true
        return headerPrefixes.any { line.startsWith(it, ignoreCase = true) }
    }

    private fun parseBlock(block: String, @Suppress("UNUSED_PARAMETER") index: Int, period: StatementPeriod?): ParsedTransaction? {
        val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.size < 3) return null

        val dateLine = lines[0]
        val timeLine = lines[1]
        val anchorLine = lines[2]

        if (skipAnchorPrefixes.any { anchorLine.startsWith(it, ignoreCase = true) }) return null

        val amountMatch = lines.firstNotNullOfOrNull { signedAmountRegex.find(it) }
            ?: lines.firstNotNullOfOrNull { inlineAmountRegex.find(it) }
            ?: return null

        val type = if (amountMatch.groupValues[1] == "+") TransactionType.INCOME else TransactionType.EXPENSE
        val amount = amountMatch.groupValues[2].replace(",", "").toBigDecimalOrNull() ?: return null

        val merchant = extractMerchant(lines)
        val upiRef = lines.firstNotNullOfOrNull { upiRefRegex.find(it)?.groupValues?.get(1) }
        val account = extractAccountInfo(lines)
        val timestamp = extractTimestamp(dateLine, timeLine, period)
        if (timestamp == null) {
            Log.w(TAG, "Skipping Paytm PDF block for '$merchant' with unparseable timestamp ('$dateLine' '$timeLine')")
            return null
        }

        return ParsedTransaction(
            amount = amount,
            type = type,
            merchant = merchant,
            reference = upiRef,
            accountLast4 = account.last4,
            balance = null,
            smsBody = block,
            sender = "Paytm PDF",
            timestamp = timestamp,
            bankName = account.bankName ?: "Paytm"
        )
    }

    private fun extractMerchant(lines: List<String>): String {
        val anchorLine = lines[2]
        val prefix = anchorPrefixes.firstOrNull { anchorLine.startsWith(it, ignoreCase = true) }
        var merchant = if (prefix != null) anchorLine.substring(prefix.length).trim() else anchorLine

        val cutAt = CUT_AT_REGEX.find(merchant)
        if (cutAt != null) {
            return merchant.substring(0, cutAt.range.first).replace(WHITESPACE_COLLAPSE, " ").trim()
        }

        var i = 3
        while (i < lines.size && i <= 4 && isMerchantContinuation(lines[i])) {
            merchant = "$merchant ${lines[i]}"
            i++
        }
        return merchant.replace(WHITESPACE_COLLAPSE, " ").trim()
    }

    private fun isMerchantContinuation(line: String): Boolean {
        if (line.startsWith("UPI ID", ignoreCase = true)) return false
        if (line.startsWith("UPI Ref", ignoreCase = true)) return false
        if (line.startsWith("Note:", ignoreCase = true)) return false
        if (line.startsWith("Tag:", ignoreCase = true)) return false
        if (line.startsWith("#")) return false
        if (line.startsWith("Order ID", ignoreCase = true)) return false
        if (line.startsWith("Rs.", ignoreCase = true)) return false
        if (signedAmountRegex.matches(line)) return false
        return true
    }

    private fun extractAccountInfo(lines: List<String>): AccountInfo {
        val amountIndex = lines.indexOfFirst { signedAmountRegex.matches(it) }
        if (amountIndex >= 1) {
            val candidates = lines.subList(maxOf(3, amountIndex - 2), amountIndex)
            accountFrom(candidates.joinToString(" "))?.let { return it }
        }
        for (i in lines.indices.reversed()) {
            if (i < 3) break
            val line = lines[i]
            if (line.startsWith("UPI", ignoreCase = true)) continue
            if (line.startsWith("Order ID", ignoreCase = true)) continue
            accountFrom(line.replace(CATEGORY_MARKER, ""))?.let { return it }
        }
        return AccountInfo(null, null)
    }

    private fun accountFrom(text: String): AccountInfo? {
        val cleaned = text.replace(WHITESPACE_COLLAPSE, " ").trim()
        val match = accountLineRegex.find(cleaned) ?: return null
        val bankName = match.groupValues[1].trim().takeIf { it.isNotEmpty() }
        val last4 = match.groupValues[2].trim()
        return AccountInfo(bankName, last4)
    }

    private data class StatementPeriod(val startYear: Int, val endYear: Int, val endEpoch: Long)

    private fun extractStatementPeriod(text: String): StatementPeriod? {
        val match = statementPeriodRegex.find(text) ?: return null
        val (startDay, startMon, startYy, endDay, endMon, endYy) = match.destructured
        val startYear = 2000 + (startYy.toIntOrNull() ?: return null)
        val endYear = 2000 + (endYy.toIntOrNull() ?: return null)
        val endEpoch = parseDateTime("$endDay ${normalizeMonth(endMon)} $endYear 11:59 PM") ?: return null
        // Validate startDay/startMon lightly? Kept matching PennyWise behavior.
        startDay.length
        startMon.length
        return StatementPeriod(startYear, endYear, endEpoch)
    }

    private fun extractTimestamp(dateLine: String, timeLine: String, period: StatementPeriod?): Long? {
        val dateMatch = dateLineRegex.find(dateLine) ?: return null
        val timeMatch = timeLineRegex.find(timeLine) ?: return null

        val day = dateMatch.groupValues[1]
        val month = normalizeMonth(dateMatch.groupValues[2])
        val time = "${timeMatch.groupValues[1]} ${timeMatch.groupValues[2].uppercase(Locale.ROOT)}"

        val endYear = period?.endYear ?: Calendar.getInstance(IST).get(Calendar.YEAR)
        var timestamp = parseDateTime("$day $month $endYear $time") ?: return null

        if (period != null && timestamp > period.endEpoch) {
            timestamp = parseDateTime("$day $month ${period.startYear} $time") ?: return null
        }
        return timestamp
    }

    private fun parseDateTime(text: String): Long? = try {
        dateTimeFormat.get()!!.parse(text)?.time
    } catch (_: Exception) {
        null
    }

    private fun normalizeMonth(raw: String): String =
        raw.lowercase(Locale.ROOT).replaceFirstChar { it.uppercase(Locale.ROOT) }

    private data class AccountInfo(val bankName: String?, val last4: String?)
}
