package com.campusfold.tracker.statement

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Reads a user-picked SAF document (CSV, TSV, or PDF — including password-protected PDFs)
 * completely on-device and routes it through [StatementParserRegistry].
 *
 * PDF passwords are held strictly in memory for the duration of [parse] and are never
 * logged or persisted.
 */
object StatementFileReader {

    private val PDF_MAGIC_BYTES = byteArrayOf('%'.code.toByte(), 'P'.code.toByte(), 'D'.code.toByte(), 'F'.code.toByte(), '-'.code.toByte())

    @Volatile
    private var pdfBoxInitialized = false

    private fun ensurePdfBoxInitialized(context: Context) {
        if (!pdfBoxInitialized) {
            synchronized(this) {
                if (!pdfBoxInitialized) {
                    PDFBoxResourceLoader.init(context.applicationContext)
                    pdfBoxInitialized = true
                }
            }
        }
    }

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

    fun parse(context: Context, uri: Uri, password: String? = null): StatementParseResult {
        val bytes = try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                input.readBytes()
            } ?: return StatementParseResult.Error("Unable to open the selected file.")
        } catch (e: SecurityException) {
            return StatementParseResult.Error("Permission denied while reading the file.")
        } catch (e: Exception) {
            return StatementParseResult.Error("Failed to read file: ${e.message ?: "unknown error"}")
        }

        if (bytes.isEmpty()) {
            return StatementParseResult.UnsupportedFormat("The selected file is empty.")
        }

        val mimeType = try {
            context.contentResolver.getType(uri)?.lowercase(Locale.ROOT).orEmpty()
        } catch (_: Exception) {
            ""
        }
        val displayName = resolveDisplayName(context, uri).lowercase(Locale.ROOT)
        val isPdf = hasPdfMagicBytes(bytes) || mimeType == "application/pdf" || displayName.endsWith(".pdf")

        return if (isPdf) {
            parsePdfBytes(context, bytes, password)
        } else {
            val looksTextual = mimeType.startsWith("text/") ||
                mimeType.contains("csv") ||
                mimeType.contains("tab-separated") ||
                displayName.endsWith(".csv") ||
                displayName.endsWith(".tsv") ||
                displayName.endsWith(".txt") ||
                isLikelyUtf8Text(bytes)

            if (!looksTextual) {
                return StatementParseResult.UnsupportedFormat(
                    "Unsupported file type. Please choose a CSV, TSV, or PDF bank statement."
                )
            }
            val text = String(bytes, StandardCharsets.UTF_8)
            parseCsvText(text)
        }
    }

    fun parseCsvText(text: String): StatementParseResult {
        val cleaned = CsvTokenizer.stripBom(text)
        if (cleaned.isBlank()) {
            return StatementParseResult.UnsupportedFormat("The CSV/TSV file contains no data.")
        }
        val rows = CsvTokenizer.parse(cleaned)
        val rawLines = cleaned.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val statement = StatementParserRegistry.parseCsv(rows, rawLines)
            ?: return StatementParseResult.UnsupportedFormat(
                "Could not recognize this CSV/TSV statement format. Currently supported: Axis Bank Savings/Current and Credit Card statements."
            )
        if (statement.rows.isEmpty()) {
            return StatementParseResult.Error("No valid transactions were found in this statement.")
        }
        return StatementParseResult.Success(statement)
    }

    fun parsePdfText(text: String): StatementParseResult {
        if (text.isBlank()) {
            return StatementParseResult.UnsupportedFormat(
                "No readable text found in this PDF. Scanned image-only PDFs are not supported yet."
            )
        }
        val statement = StatementParserRegistry.parsePdfText(text)
            ?: return StatementParseResult.UnsupportedFormat(
                "Could not recognize this PDF statement format. Currently supported: Axis Bank Savings/Current and Credit Card statements."
            )
        if (statement.rows.isEmpty()) {
            return StatementParseResult.Error("No valid transactions were found in this PDF statement.")
        }
        return StatementParseResult.Success(statement)
    }

    private fun parsePdfBytes(context: Context, bytes: ByteArray, password: String?): StatementParseResult {
        return try {
            ensurePdfBoxInitialized(context)
            PDDocument.load(
                ByteArrayInputStream(bytes),
                password ?: "",
                MemoryUsageSetting.setupTempFileOnly()
            ).use { document ->
                val stripper = PDFTextStripper().apply {
                    sortByPosition = true
                }
                val extractedText = stripper.getText(document)
                parsePdfText(extractedText)
            }
        } catch (_: InvalidPasswordException) {
            StatementParseResult.PasswordRequired(wrongPassword = !password.isNullOrEmpty())
        } catch (e: Exception) {
            StatementParseResult.Error("Failed to parse PDF: ${e.message ?: "unknown error"}")
        }
    }

    private fun hasPdfMagicBytes(bytes: ByteArray): Boolean {
        if (bytes.size < PDF_MAGIC_BYTES.size) return false
        for (i in PDF_MAGIC_BYTES.indices) {
            if (bytes[i] != PDF_MAGIC_BYTES[i]) return false
        }
        return true
    }

    private fun isLikelyUtf8Text(bytes: ByteArray): Boolean {
        val sampleSize = minOf(bytes.size, 1024)
        var nullCount = 0
        for (i in 0 until sampleSize) {
            if (bytes[i] == 0.toByte()) nullCount++
        }
        return nullCount == 0
    }
}
