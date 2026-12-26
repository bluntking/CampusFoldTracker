package com.campusfold.tracker.statement

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.campusfold.tracker.util.DetailedIngestionLog
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Reads a user-picked SAF document (CSV, TSV, XLSX, or PDF — including password-protected PDFs)
 * completely on-device and routes it through PennyWise AI's statement stack + [AxisBankPdfParser].
 *
 * PDF passwords are held strictly in memory for the duration of [parse] and are NEVER
 * logged or persisted.
 */
object StatementFileReader {

    private val PDF_MAGIC = byteArrayOf(0x25, 0x50, 0x44, 0x46, 0x2D) // %PDF-
    private val XLSX_MAGIC = byteArrayOf(0x50, 0x4B, 0x03, 0x04)
    private val LEGACY_XLS_MAGIC = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte())

    private const val PDF_SNIPPET_LIMIT = 2_000

    fun resolveDisplayName(context: Context, uri: Uri): String {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx)?.takeIf { it.isNotBlank() } else null
                } else null
            } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "statement"
        } catch (_: Exception) {
            "statement"
        }
    }

    suspend fun parse(
        context: Context,
        uri: Uri,
        password: String? = null,
        savedMappings: Map<String, StatementColumnMapping> = emptyMap()
    ): StatementParseResult {
        val displayName = resolveDisplayName(context, uri)
        val mimeType = runCatching { context.contentResolver.getType(uri)?.lowercase(Locale.ROOT) }.getOrNull().orEmpty()

        val bytes = try {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: run {
                    logEvent(context, "ERROR", "Failed to open stream for $displayName", mapOf("fileName" to displayName, "mimeType" to mimeType))
                    return StatementParseResult.Error("Unable to open the selected file.")
                }
        } catch (e: SecurityException) {
            DetailedIngestionLog.recordError(
                context, DetailedIngestionLog.SOURCE_STATEMENT_IMPORT, "FILE_OPEN", e,
                "Permission denied reading $displayName", mapOf("fileName" to displayName, "mimeType" to mimeType)
            )
            return StatementParseResult.Error("Permission denied while reading the file.")
        } catch (e: Exception) {
            DetailedIngestionLog.recordError(
                context, DetailedIngestionLog.SOURCE_STATEMENT_IMPORT, "FILE_OPEN", e,
                "Failed reading $displayName", mapOf("fileName" to displayName, "mimeType" to mimeType)
            )
            return StatementParseResult.Error("Failed to read file: ${e.message ?: "unknown error"}")
        }

        val baseMeta = linkedMapOf(
            "fileName" to displayName,
            "mimeType" to mimeType,
            "byteSize" to bytes.size.toString(),
            "magicBytesHex" to magicBytesHex(bytes)
        )

        if (bytes.isEmpty()) {
            logEvent(context, "UNSUPPORTED_FORMAT", "Empty file: $displayName", baseMeta)
            return StatementParseResult.UnsupportedFormat("The selected file is empty.")
        }

        val lowerName = displayName.lowercase(Locale.ROOT)
        val isPdf = bytes.startsWith(PDF_MAGIC) || mimeType == "application/pdf" || lowerName.endsWith(".pdf")
        if (isPdf) {
            return parsePdfBytes(context, bytes, password, displayName, baseMeta)
        }

        val isXlsx = bytes.startsWith(XLSX_MAGIC) || lowerName.endsWith(".xlsx") ||
            mimeType.contains("spreadsheetml")
        val isLegacyXls = bytes.startsWith(LEGACY_XLS_MAGIC) || lowerName.endsWith(".xls")
        if (isLegacyXls && !isXlsx) {
            val msg = "Legacy .xls files are not supported. Save your statement as .xlsx or .csv and try again."
            logEvent(context, "UNSUPPORTED_FORMAT", msg, baseMeta)
            return StatementParseResult.UnsupportedFormat(msg)
        }

        val looksTextual = mimeType.startsWith("text/") ||
            mimeType.contains("csv") ||
            mimeType.contains("tab-separated") ||
            lowerName.endsWith(".csv") ||
            lowerName.endsWith(".tsv") ||
            lowerName.endsWith(".txt") ||
            isLikelyUtf8Text(bytes)

        if (!isXlsx && !looksTextual) {
            val msg = "Unsupported file type. Please choose a CSV, TSV, XLSX, or PDF bank statement."
            logEvent(context, "UNSUPPORTED_FORMAT", msg, baseMeta)
            return StatementParseResult.UnsupportedFormat(msg)
        }

        return try {
            val rows = StatementTableParser.readTable(bytes)
            if (rows.isEmpty()) {
                val msg = "The spreadsheet contains no readable rows."
                logEvent(context, "UNSUPPORTED_FORMAT", msg, baseMeta)
                return StatementParseResult.UnsupportedFormat(msg)
            }

            val savedMatch = StatementTableParser.findSavedMapping(rows, savedMappings)
            val suggested = savedMatch ?: StatementTableParser.guessMapping(rows)
            val headerRow = suggested.headerRow.coerceIn(0, rows.lastIndex)
            val headerSig = StatementTableParser.signature(rows[headerRow])
            val preamble = StatementTableParser.preamble(rows, headerRow)
            val last4Hint = suggested.accountLast4 ?: ParsedTransactionAdapter.extractAccountLast4(preamble)
            val bankHint = suggested.accountBankName ?: ParsedTransactionAdapter.detectBankNameHint("$displayName\n$preamble")

            baseMeta["rowCount"] = rows.size.toString()
            baseMeta["headerRow"] = headerRow.toString()
            baseMeta["headerPreview"] = rows[headerRow].take(12).joinToString(" | ").take(400)
            baseMeta["matchedSavedMapping"] = (savedMatch != null).toString()
            logEvent(context, "TABLE_DETECTED", "Detected table in $displayName (${rows.size} rows)", baseMeta)

            StatementParseResult.TableNeedsMapping(
                fileName = displayName,
                rows = rows,
                suggestedMapping = suggested,
                preamble = preamble,
                headerSignature = headerSig,
                matchedSavedMapping = savedMatch != null,
                accountLast4Hint = last4Hint,
                bankNameHint = bankHint
            )
        } catch (e: StatementTableParser.LegacyXlsException) {
            logEvent(context, "UNSUPPORTED_FORMAT", e.message ?: "Legacy .xls unsupported", baseMeta)
            StatementParseResult.UnsupportedFormat(
                "Legacy .xls files are not supported. Save your statement as .xlsx or .csv and try again."
            )
        } catch (e: XlsxReader.Date1904Exception) {
            logEvent(context, "UNSUPPORTED_FORMAT", e.message ?: "1904 date system unsupported", baseMeta)
            StatementParseResult.UnsupportedFormat(e.message ?: "Unsupported workbook date system.")
        } catch (e: StatementTableParser.TooManyRowsException) {
            logEvent(context, "UNSUPPORTED_FORMAT", e.message ?: "Too many rows", baseMeta)
            StatementParseResult.UnsupportedFormat(e.message ?: "Too many rows in spreadsheet.")
        } catch (e: Exception) {
            DetailedIngestionLog.recordError(
                context, DetailedIngestionLog.SOURCE_STATEMENT_IMPORT, "TABLE_READ", e,
                "Failed reading spreadsheet $displayName", baseMeta
            )
            StatementParseResult.Error("Failed to read spreadsheet: ${e.message ?: "unknown error"}")
        }
    }

    fun parseTableWithMapping(
        rows: List<List<String>>,
        mapping: StatementColumnMapping,
        preamble: String,
        fileName: String
    ): StatementParseResult {
        if (!mapping.isComplete) {
            return StatementParseResult.Error("Select at least a Date column and an Amount (or Debit/Credit) column.")
        }
        return try {
            val bankName = mapping.accountBankName?.takeIf { it.isNotBlank() }
                ?: ParsedTransactionAdapter.detectBankNameHint("$fileName\n$preamble")
                ?: "Bank"
            val last4 = mapping.accountLast4?.takeIf { it.isNotBlank() }
                ?: ParsedTransactionAdapter.extractAccountLast4(preamble)
            val account = StatementAccount(bankName = bankName, last4 = last4, currency = "INR")
            val result = StatementTableParser.parse(rows, mapping, account)
            if (result.transactions.isEmpty()) {
                return StatementParseResult.Error(
                    "No valid transactions found with the selected column mapping. Check the Date column, date format, and Amount columns."
                )
            }
            val warnings = if (result.skippedRows > 0) {
                listOf("${result.skippedRows} non-transaction or blank rows were skipped.")
            } else emptyList()

            val statementType = if (("$fileName\n$preamble").lowercase(Locale.ROOT).contains("credit card")) {
                StatementType.CREDIT_CARD
            } else {
                StatementType.SAVINGS
            }
            val statement = ParsedTransactionAdapter.toParsedStatement(
                transactions = result.transactions,
                fallbackBankName = bankName,
                statementType = statementType,
                accountLast4Hint = last4,
                warnings = warnings
            )
            StatementParseResult.Success(statement)
        } catch (e: Exception) {
            StatementParseResult.Error("Failed to parse spreadsheet rows: ${e.message ?: "unknown error"}")
        }
    }

    fun parsePdfText(text: String, sourceLabel: String = "PDF"): StatementParseResult {
        if (text.isBlank()) {
            return StatementParseResult.UnsupportedFormat(
                "No readable text found in this PDF. Scanned image-only PDFs are not supported yet."
            )
        }
        val parser = PdfParserFactory.getParser(text)
            ?: return StatementParseResult.UnsupportedFormat(
                "Could not recognize this PDF statement format ($sourceLabel). Supported PDFs: Axis Bank, GPay, PhonePe, Paytm, Slice, and ICICI."
            )
        val transactions = parser.parse(text)
        if (transactions.isEmpty()) {
            return StatementParseResult.Error("No valid transactions were found in this PDF statement (${parser.javaClass.simpleName}).")
        }
        val statement = ParsedTransactionAdapter.toParsedStatement(
            transactions = transactions,
            fallbackBankName = transactions.firstOrNull()?.bankName ?: "Bank",
            statementType = StatementType.SAVINGS,
            accountLast4Hint = ParsedTransactionAdapter.extractAccountLast4(text.take(2500))
        )
        return StatementParseResult.Success(statement)
    }

    private suspend fun parsePdfBytes(
        context: Context,
        bytes: ByteArray,
        password: String?,
        displayName: String,
        meta: MutableMap<String, String>
    ): StatementParseResult {
        return try {
            // Try standard extraction order first, then fall back to sortByPosition=true for column-aligned bank PDFs.
            val primaryText = PdfTextExtractor.extractTextFromBytes(context, bytes, password, sortByPosition = false)
            val primaryParser = PdfParserFactory.getParser(primaryText)
            val primaryTxns = primaryParser?.parse(primaryText).orEmpty()

            val chosenText: String
            val chosenParser: PdfStatementParser?
            val chosenTxns: List<com.pennywiseai.parser.core.ParsedTransaction>
            val sortByPosUsed: Boolean

            if (primaryTxns.isNotEmpty()) {
                chosenText = primaryText
                chosenParser = primaryParser
                chosenTxns = primaryTxns
                sortByPosUsed = false
            } else {
                val sortedText = PdfTextExtractor.extractTextFromBytes(context, bytes, password, sortByPosition = true)
                val sortedParser = PdfParserFactory.getParser(sortedText)
                val sortedTxns = sortedParser?.parse(sortedText).orEmpty()
                if (sortedTxns.isNotEmpty() || primaryParser == null) {
                    chosenText = sortedText
                    chosenParser = sortedParser
                    chosenTxns = sortedTxns
                    sortByPosUsed = true
                } else {
                    chosenText = primaryText
                    chosenParser = primaryParser
                    chosenTxns = primaryTxns
                    sortByPosUsed = false
                }
            }

            meta["sortByPosition"] = sortByPosUsed.toString()
            meta["parserMatched"] = chosenParser?.javaClass?.simpleName ?: "NONE"
            meta["parsedRowCount"] = chosenTxns.size.toString()
            meta["pdfTextSnippet"] = chosenText.take(PDF_SNIPPET_LIMIT)

            if (chosenText.isBlank()) {
                val msg = "No readable text found in this PDF. Scanned image-only PDFs are not supported yet."
                logEvent(context, "UNSUPPORTED_FORMAT", msg, meta)
                return StatementParseResult.UnsupportedFormat(msg)
            }
            if (chosenParser == null) {
                val msg = "Could not recognize this PDF statement format. Supported PDFs: Axis Bank, GPay, PhonePe, Paytm, Slice, and ICICI."
                logEvent(context, "UNSUPPORTED_FORMAT", msg, meta)
                return StatementParseResult.UnsupportedFormat(msg)
            }
            if (chosenTxns.isEmpty()) {
                val msg = "No valid transactions were found in this PDF statement (${chosenParser.javaClass.simpleName})."
                logEvent(context, "ERROR", msg, meta)
                return StatementParseResult.Error(msg)
            }

            val statement = ParsedTransactionAdapter.toParsedStatement(
                transactions = chosenTxns,
                fallbackBankName = chosenTxns.firstOrNull()?.bankName ?: "Bank",
                statementType = StatementType.SAVINGS,
                accountLast4Hint = ParsedTransactionAdapter.extractAccountLast4(chosenText.take(2500))
            )
            logEvent(
                context,
                "SUCCESS",
                "Parsed $displayName with ${chosenParser.javaClass.simpleName} (${statement.rows.size} rows)",
                meta
            )
            StatementParseResult.Success(statement)
        } catch (e: PdfPasswordRequiredException) {
            meta["wrongPassword"] = e.wrongPassword.toString()
            // NEVER log the password itself.
            logEvent(context, "PASSWORD_REQUIRED", "Password required for $displayName (wrongPassword=${e.wrongPassword})", meta)
            StatementParseResult.PasswordRequired(wrongPassword = e.wrongPassword)
        } catch (e: Exception) {
            DetailedIngestionLog.recordError(
                context, DetailedIngestionLog.SOURCE_STATEMENT_IMPORT, "PDF_PARSE", e,
                "Failed parsing PDF $displayName", meta
            )
            StatementParseResult.Error("Failed to parse PDF: ${e.message ?: "unknown error"}")
        }
    }

    private suspend fun logEvent(
        context: Context,
        stage: String,
        summary: String,
        metadata: Map<String, String>
    ) {
        DetailedIngestionLog.recordLifecycle(
            context = context,
            source = DetailedIngestionLog.SOURCE_STATEMENT_IMPORT,
            stage = stage,
            summary = summary,
            metadata = metadata
        )
    }

    private fun ByteArray.startsWith(prefix: ByteArray): Boolean {
        if (size < prefix.size) return false
        for (i in prefix.indices) {
            if (this[i] != prefix[i]) return false
        }
        return true
    }

    private fun magicBytesHex(bytes: ByteArray): String =
        bytes.take(8).joinToString(" ") { "%02X".format(Locale.ROOT, it) }

    private fun isLikelyUtf8Text(bytes: ByteArray): Boolean {
        val sampleSize = minOf(bytes.size, 1024)
        for (i in 0 until sampleSize) {
            if (bytes[i] == 0.toByte()) return false
        }
        return true
    }
}
