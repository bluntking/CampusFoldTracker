/*
 * Ported and adapted from sarim2000/pennywiseai-tracker (AGPL-3.0).
 * Original path: app/src/main/java/com/pennywiseai/tracker/data/statement/PdfTextExtractor.kt
 *
 * Adapted with temp-file streaming, size caps, and MemoryUsageSetting.setupTempFileOnly()
 * for large bank statement PDFs. PDF passwords are never logged or persisted.
 */
package com.campusfold.tracker.statement

import android.content.Context
import android.net.Uri
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream

object PdfTextExtractor {

    const val MAX_PDF_BYTES = 25L * 1024L * 1024L

    @Volatile
    private var initialized = false

    private fun ensureInitialized(context: Context) {
        if (!initialized) {
            synchronized(this) {
                if (!initialized) {
                    PDFBoxResourceLoader.init(context.applicationContext)
                    initialized = true
                }
            }
        }
    }

    /**
     * Streams the PDF at [uri] into a bounded temporary cache file (deleted in `finally`)
     * and extracts text using PDFBox temp-file-backed memory settings.
     */
    fun extractText(
        context: Context,
        uri: Uri,
        password: String? = null,
        sortByPosition: Boolean = false
    ): String {
        ensureInitialized(context)
        val tempFile = copyUriToCappedTempFile(context, uri, MAX_PDF_BYTES)
        return try {
            extractTextFromFile(context, tempFile, password, sortByPosition)
        } finally {
            runCatching { tempFile.delete() }
        }
    }

    fun extractTextFromFile(
        context: Context,
        file: File,
        password: String? = null,
        sortByPosition: Boolean = false
    ): String {
        return withPdfDocument(context, file, password) { extractPass ->
            extractPass(sortByPosition)
        }
    }

    fun <T> withPdfDocument(
        context: Context,
        file: File,
        password: String? = null,
        block: ((sortByPosition: Boolean) -> String) -> T
    ): T {
        ensureInitialized(context)
        if (file.length() > MAX_PDF_BYTES) {
            throw PdfFileTooLargeException()
        }
        val document = try {
            PDDocument.load(
                file,
                password ?: "",
                MemoryUsageSetting.setupTempFileOnly()
            )
        } catch (_: InvalidPasswordException) {
            throw PdfPasswordRequiredException(wrongPassword = !password.isNullOrEmpty())
        }
        return document.use { doc ->
            block { sortByPosition ->
                PDFTextStripper().apply {
                    this.sortByPosition = sortByPosition
                }.getText(doc)
            }
        }
    }

    fun extractTextFromBytes(
        context: Context,
        bytes: ByteArray,
        password: String? = null,
        sortByPosition: Boolean = false
    ): String {
        ensureInitialized(context)
        if (bytes.size.toLong() > MAX_PDF_BYTES) {
            throw PdfFileTooLargeException()
        }
        val document = try {
            PDDocument.load(
                ByteArrayInputStream(bytes),
                password ?: "",
                MemoryUsageSetting.setupTempFileOnly()
            )
        } catch (_: InvalidPasswordException) {
            throw PdfPasswordRequiredException(wrongPassword = !password.isNullOrEmpty())
        }
        return document.use { doc ->
            PDFTextStripper().apply {
                this.sortByPosition = sortByPosition
            }.getText(doc)
        }
    }

    internal fun copyUriToCappedTempFile(
        context: Context,
        uri: Uri,
        maxBytes: Long = MAX_PDF_BYTES
    ): File {
        val inputStream = context.contentResolver.openInputStream(uri)
            ?: throw IllegalArgumentException("Cannot open PDF at $uri")
        val cacheDir = context.cacheDir
        if (!cacheDir.exists()) cacheDir.mkdirs()
        val tempFile = File.createTempFile("cf_stmt_", ".pdf", cacheDir)
        var succeeded = false
        try {
            inputStream.use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(8192)
                    var total = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > maxBytes) {
                            throw PdfFileTooLargeException()
                        }
                        output.write(buffer, 0, n)
                    }
                    output.flush()
                }
            }
            succeeded = true
            return tempFile
        } finally {
            if (!succeeded) {
                runCatching { tempFile.delete() }
            }
        }
    }
}

/** The PDF exceeds the maximum allowed statement size. */
class PdfFileTooLargeException(
    message: String = "PDF file exceeds the 25 MB limit."
) : IllegalArgumentException(message)

/** The PDF is locked; [wrongPassword] is true when a non-empty password didn't open it. */
class PdfPasswordRequiredException(val wrongPassword: Boolean) : Exception("PDF is password-protected")
