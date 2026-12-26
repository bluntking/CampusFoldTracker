/*
 * Ported and adapted from sarim2000/pennywiseai-tracker (AGPL-3.0).
 * Original path: app/src/main/java/com/pennywiseai/tracker/data/statement/PdfTextExtractor.kt
 *
 * Adapted with optional sortByPosition fallback and MemoryUsageSetting.setupTempFileOnly()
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

object PdfTextExtractor {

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
     * Text of the PDF at [uri]. Bank statements are often password-protected:
     * without the right [password] this throws [PdfPasswordRequiredException].
     * The password is only used in memory to open the file; it is never stored or logged.
     */
    fun extractText(
        context: Context,
        uri: Uri,
        password: String? = null,
        sortByPosition: Boolean = false
    ): String {
        ensureInitialized(context)

        val inputStream = context.contentResolver.openInputStream(uri)
            ?: throw IllegalArgumentException("Cannot open PDF at $uri")

        return inputStream.use { stream ->
            extractTextFromBytes(context, stream.readBytes(), password, sortByPosition)
        }
    }

    fun extractTextFromBytes(
        context: Context,
        bytes: ByteArray,
        password: String? = null,
        sortByPosition: Boolean = false
    ): String {
        ensureInitialized(context)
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
}

/** The PDF is locked; [wrongPassword] is true when a non-empty password didn't open it. */
class PdfPasswordRequiredException(val wrongPassword: Boolean) : Exception("PDF is password-protected")
