/*
 * Ported from sarim2000/pennywiseai-tracker (AGPL-3.0).
 * Original path: app/src/main/java/com/pennywiseai/tracker/data/statement/PhonePePdfParser.kt
 */
package com.campusfold.tracker.statement

import android.util.Log
import com.pennywiseai.parser.core.ParsedTransaction
import com.pennywiseai.parser.core.TransactionType
import java.math.BigDecimal
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

class PhonePePdfParser : PdfStatementParser {

    companion object {
        private const val TAG = "PhonePePdfParser"
        private val PHONEPE_KEYWORDS = listOf("phonepe", "phone pe")

        private val DATE_FORMATS = listOf(
            SimpleDateFormat("MMM dd, yyyy", Locale.ENGLISH),
            SimpleDateFormat("dd MMM, yyyy", Locale.ENGLISH),
            SimpleDateFormat("MMM dd yyyy", Locale.ENGLISH),
            SimpleDateFormat("dd MMM yyyy", Locale.ENGLISH)
        ).onEach {
            it.timeZone = TimeZone.getTimeZone("Asia/Kolkata")
            it.isLenient = false
        }

        private val AMOUNT_PATTERN = Regex("""(?:₹|Rs\.?|INR)\s*([\d,]+(?:\.\d{1,2})?)""", RegexOption.IGNORE_CASE)
        private val NON_MERCHANT_AMOUNT_LINE = Regex("""^(?:(?:₹|Rs\.?|INR)\s*\d[\d,]*(?:\.\d{1,2})?.*|\d[\d,.\s]*)$""", RegexOption.IGNORE_CASE)
        private val TXN_ID_PATTERN = Regex("""(?:Transaction\s+ID|UTR(?:\s+No)?)[:\s]*([A-Za-z0-9]+)""", RegexOption.IGNORE_CASE)
        private val DATE_PATTERN = Regex("""(\d{1,2}\s+\w{3}[,]?\s+\d{4}|\w{3}\s+\d{1,2}[,]?\s+\d{4})""")
        private val MERCHANT_PATTERN = Regex("""(?:Paid\s+to|Sent\s+to|Transferred\s+to|Received\s+from)\s+(.+?)(?:\n|$)""", RegexOption.IGNORE_CASE)
    }

    override fun canHandle(text: String): Boolean {
        val lower = text.lowercase(Locale.ROOT)
        return PHONEPE_KEYWORDS.any { it in lower }
    }

    override fun parse(text: String): List<ParsedTransaction> {
        val transactions = mutableListOf<ParsedTransaction>()
        for (block in splitIntoTransactionBlocks(text)) {
            parseBlock(block)?.let(transactions::add)
        }
        return transactions
    }

    private fun splitIntoTransactionBlocks(text: String): List<String> {
        val blocks = mutableListOf<String>()
        var currentBlock = StringBuilder()
        var inTransaction = false
        var awaitingPartyAfterHeader = false

        for (line in text.lines()) {
            val trimmed = line.trim()
            val isDebit = trimmed.equals("DEBIT", ignoreCase = true) || trimmed.startsWith("DEBIT ", ignoreCase = true)
            val isCredit = trimmed.equals("CREDIT", ignoreCase = true) || trimmed.startsWith("CREDIT ", ignoreCase = true)
            val isPaidTo = trimmed.startsWith("Paid to", ignoreCase = true) ||
                trimmed.startsWith("Sent to", ignoreCase = true) ||
                trimmed.startsWith("Transferred to", ignoreCase = true)
            val isReceivedFrom = trimmed.startsWith("Received from", ignoreCase = true)
            val hasTxnOrDate = TXN_ID_PATTERN.containsMatchIn(trimmed) ||
                trimmed.contains("Transaction ID", ignoreCase = true) ||
                trimmed.contains("UTR", ignoreCase = true) ||
                DATE_PATTERN.containsMatchIn(trimmed)

            when {
                isDebit || isCredit -> {
                    if (inTransaction && currentBlock.isNotEmpty()) {
                        blocks.add(currentBlock.toString())
                        currentBlock = StringBuilder()
                    }
                    inTransaction = true
                    awaitingPartyAfterHeader = !MERCHANT_PATTERN.containsMatchIn(trimmed) && !hasTxnOrDate
                }
                isPaidTo || isReceivedFrom -> {
                    if (inTransaction && currentBlock.isNotEmpty() && !awaitingPartyAfterHeader) {
                        blocks.add(currentBlock.toString())
                        currentBlock = StringBuilder()
                    }
                    inTransaction = true
                    awaitingPartyAfterHeader = false
                }
                inTransaction && hasTxnOrDate -> {
                    awaitingPartyAfterHeader = false
                }
            }
            if (inTransaction) {
                currentBlock.appendLine(line)
            }
        }
        if (currentBlock.isNotEmpty()) blocks.add(currentBlock.toString())
        return blocks
    }

    private fun parseBlock(block: String): ParsedTransaction? {
        val amount = extractAmount(block) ?: return null
        val type = extractTransactionType(block) ?: return null
        val merchant = extractMerchant(block)
        val reference = TXN_ID_PATTERN.find(block)?.groupValues?.get(1)
        val timestamp = extractTimestamp(block)
        if (timestamp == null) {
            Log.w(TAG, "Skipping PhonePe PDF block with unparseable timestamp for merchant='${merchant ?: "unknown"}'")
            return null
        }

        return ParsedTransaction(
            amount = amount,
            type = type,
            merchant = merchant?.trim(),
            reference = reference,
            accountLast4 = null,
            balance = null,
            smsBody = block.trim(),
            sender = "PhonePe PDF",
            timestamp = timestamp,
            bankName = "PhonePe"
        )
    }

    private fun extractAmount(block: String): BigDecimal? {
        val anchoredLine = block.lines().firstOrNull { line ->
            val upper = line.uppercase(Locale.ROOT)
            (upper.contains("DEBIT") || upper.contains("CREDIT")) && AMOUNT_PATTERN.containsMatchIn(line)
        }
        val match = anchoredLine?.let { AMOUNT_PATTERN.findAll(it).lastOrNull() }
            ?: AMOUNT_PATTERN.findAll(block).lastOrNull()
            ?: return null
        return try {
            BigDecimal(match.groupValues[1].replace(",", ""))
        } catch (_: NumberFormatException) {
            null
        }
    }

    private fun extractTransactionType(block: String): TransactionType? {
        val firstLine = block.lines().firstOrNull()?.trim()?.uppercase(Locale.ROOT) ?: return null
        return when {
            firstLine.startsWith("DEBIT") -> TransactionType.EXPENSE
            firstLine.startsWith("CREDIT") -> TransactionType.INCOME
            firstLine.startsWith("PAID TO") || firstLine.startsWith("SENT TO") || firstLine.startsWith("TRANSFERRED TO") -> TransactionType.EXPENSE
            firstLine.startsWith("RECEIVED FROM") -> TransactionType.INCOME
            block.contains("DEBIT", ignoreCase = true) -> TransactionType.EXPENSE
            block.contains("CREDIT", ignoreCase = true) -> TransactionType.INCOME
            else -> null
        }
    }

    private fun extractMerchant(block: String): String? {
        MERCHANT_PATTERN.find(block)?.let { return it.groupValues[1].trim() }
        val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.size >= 2) {
            val secondLine = lines[1]
            if (!NON_MERCHANT_AMOUNT_LINE.matches(secondLine) &&
                !secondLine.startsWith("Transaction", ignoreCase = true) &&
                !secondLine.startsWith("UTR", ignoreCase = true)
            ) {
                return secondLine
            }
        }
        return null
    }

    private fun extractTimestamp(block: String): Long? {
        val dateStr = DATE_PATTERN.find(block)?.groupValues?.get(1)?.trim() ?: return null
        for (format in DATE_FORMATS) {
            try {
                synchronized(format) {
                    return format.parse(dateStr)?.time
                }
            } catch (_: Exception) {
                continue
            }
        }
        return null
    }
}
