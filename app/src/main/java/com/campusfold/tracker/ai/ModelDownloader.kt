package com.campusfold.tracker.ai

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

object ModelDownloader {

    private const val TAG = "ModelDownloader"
    private const val MAX_RETRY_ATTEMPTS = 3
    private val CONTENT_RANGE_REGEX = Regex("""^bytes\s+(\d+)-(\d+)/(\d+|\*)$""", RegexOption.IGNORE_CASE)

    internal fun parseContentRangeStart(headerValue: String?): Long? {
        val trimmed = headerValue?.trim() ?: return null
        val match = CONTENT_RANGE_REGEX.matchEntire(trimmed) ?: return null
        return match.groupValues.getOrNull(1)?.toLongOrNull()
    }

    private fun validateDownloadUrl(rawUrl: String): URL {
        val url = URL(rawUrl)
        if (!url.protocol.equals("https", ignoreCase = true)) {
            throw SecurityException("Refusing non-HTTPS model download URL scheme: ${url.protocol}")
        }
        val host = url.host.lowercase()
        val isAllowedHost = host == "huggingface.co" ||
            host.endsWith(".huggingface.co") ||
            host == "hf.co" ||
            host.endsWith(".hf.co")
        if (!isAllowedHost) {
            throw SecurityException("Refusing model download from untrusted host: ${url.host}")
        }
        return url
    }

    /**
     * Downloads a model file from Hugging Face with resumable HTTP Range requests,
     * size verification, and pinned SHA-256 verification.
     * On failure, keeps the .tmp file intact so partial downloads are not lost
     * and shows real error messages.
     */
    suspend fun downloadModel(
        context: Context,
        model: AiModelInfo,
        onProgress: (progressPercent: Int, downloadedBytes: Long, totalBytes: Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        if (model.pinnedSha256.isBlank()) {
            val err = "Refusing to download ${model.displayName}: pinned SHA-256 checksum is missing."
            Log.e(TAG, err)
            AiDiagnostics.recordEvent("DOWNLOAD_FAIL", "Missing pinned SHA-256 for ${model.displayName}", err)
            return@withContext Result.failure(SecurityException(err))
        }

        val appContext = context.applicationContext
        val modelsDir = File(appContext.filesDir, "llm_models").apply { mkdirs() }
        val targetFile = File(modelsDir, model.fileName)
        val tempFile = File(modelsDir, "${model.fileName}.tmp")

        // 1. Check if model already downloaded and valid
        if (targetFile.exists() && targetFile.length() > 0) {
            if (model.expectedSizeBytes <= 0 || targetFile.length() == model.expectedSizeBytes) {
                if (verifyFileSha256(targetFile, model.pinnedSha256)) {
                    Log.i(TAG, "Model already downloaded and verified: ${targetFile.absolutePath}")
                    AiDiagnostics.recordEvent(
                        type = "DOWNLOAD_OK",
                        message = "Model already present and verified: ${model.displayName}",
                        details = "Path: ${targetFile.absolutePath}, Size: ${targetFile.length()}"
                    )
                    return@withContext Result.success(targetFile)
                }
            }
        }

        // 2. Check available storage space
        val freeBytes = appContext.filesDir.usableSpace
        val requiredBytes = if (model.expectedSizeBytes > 0) model.expectedSizeBytes else 1_600_000_000L
        if (freeBytes < requiredBytes) {
            val freeMb = freeBytes / (1024 * 1024)
            val reqMb = requiredBytes / (1024 * 1024)
            val err = "Insufficient storage space: $freeMb MB free, but $reqMb MB is required."
            AiDiagnostics.recordEvent("DOWNLOAD_FAIL", "Disk space error for ${model.displayName}", err)
            return@withContext Result.failure(IllegalStateException(err))
        }

        AiDiagnostics.recordEvent(
            type = "DOWNLOAD_START",
            message = "Starting download for ${model.displayName}",
            details = "URL: ${model.downloadUrl}"
        )

        try {
            if (tempFile.exists() && model.expectedSizeBytes > 0 && tempFile.length() > model.expectedSizeBytes) {
                Log.w(TAG, "Deleting oversized .tmp file (${tempFile.length()} > ${model.expectedSizeBytes})")
                tempFile.delete()
            }

            var lastIoError: IOException? = null
            var downloadedSuccess = false

            for (attempt in 1..MAX_RETRY_ATTEMPTS) {
                var activeConnection: HttpURLConnection? = null
                try {
                    var currentUrl = model.downloadUrl
                    var redirectCount = 0
                    val existingBytes = if (tempFile.exists()) tempFile.length() else 0L

                    while (true) {
                        val urlObj = validateDownloadUrl(currentUrl)
                        val conn = (urlObj.openConnection() as HttpURLConnection).apply {
                            instanceFollowRedirects = false
                            connectTimeout = 30000
                            readTimeout = 60000
                            setRequestProperty("User-Agent", "CampusFoldTracker-Android/1.0")
                            if (existingBytes > 0 && (model.expectedSizeBytes <= 0 || existingBytes < model.expectedSizeBytes)) {
                                setRequestProperty("Range", "bytes=$existingBytes-")
                                Log.i(TAG, "Requesting HTTP Range: bytes=$existingBytes- for ${model.displayName} (attempt $attempt)")
                            }
                        }
                        activeConnection = conn
                        conn.connect()

                        val code = conn.responseCode
                        if (code in listOf(HttpURLConnection.HTTP_MOVED_PERM, HttpURLConnection.HTTP_MOVED_TEMP, 307, 308)) {
                            val newLocation = conn.getHeaderField("Location")
                            conn.disconnect()
                            activeConnection = null
                            if (newLocation.isNullOrBlank() || redirectCount++ > 6) {
                                throw IllegalStateException("Too many redirects or missing redirect Location header")
                            }
                            val resolvedUrl = URL(urlObj, newLocation).toString()
                            validateDownloadUrl(resolvedUrl)
                            currentUrl = resolvedUrl
                        } else if (code == HttpURLConnection.HTTP_OK || code == HttpURLConnection.HTTP_PARTIAL) {
                            break
                        } else if (code == 401 || code == 403) {
                            conn.disconnect()
                            activeConnection = null
                            val err = "Access denied (HTTP $code). ${model.displayName} is gated on Hugging Face. Please use 'Import model file' to load weights manually."
                            throw IllegalStateException(err)
                        } else if (code == 408 || code == 429 || code in 500..599) {
                            val msg = "Transient HTTP $code: ${conn.responseMessage}"
                            conn.disconnect()
                            activeConnection = null
                            throw IOException(msg)
                        } else {
                            val err = "Server returned HTTP $code: ${conn.responseMessage}"
                            conn.disconnect()
                            activeConnection = null
                            throw IllegalStateException(err)
                        }
                    }

                    val connection = activeConnection ?: throw IOException("Missing HTTP connection")
                    val responseCode = connection.responseCode
                    val isPartial = responseCode == HttpURLConnection.HTTP_PARTIAL
                    if (isPartial && existingBytes > 0) {
                        val contentRange = connection.getHeaderField("Content-Range")
                        val rangeStart = parseContentRangeStart(contentRange)
                        if (rangeStart == null || rangeStart != existingBytes) {
                            tempFile.delete()
                            throw IOException(
                                "Content-Range mismatch on HTTP 206 (expected start $existingBytes, got '${contentRange ?: "missing"}')"
                            )
                        }
                    }

                    val contentLength = connection.contentLengthLong
                    val totalBytes = when {
                        model.expectedSizeBytes > 0 -> model.expectedSizeBytes
                        isPartial && contentLength > 0 -> existingBytes + contentLength
                        contentLength > 0 -> contentLength
                        else -> -1L
                    }

                    var downloadedBytes = if (isPartial) existingBytes else 0L
                    val appendMode = isPartial && existingBytes > 0

                    connection.inputStream.use { input ->
                        FileOutputStream(tempFile, appendMode).use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var bytesRead: Int
                            var lastReportTime = System.currentTimeMillis()

                            while (input.read(buffer).also { bytesRead = it } != -1) {
                                output.write(buffer, 0, bytesRead)
                                downloadedBytes += bytesRead

                                val now = System.currentTimeMillis()
                                if (now - lastReportTime > 200) {
                                    lastReportTime = now
                                    val progress = if (totalBytes > 0) {
                                        ((downloadedBytes.toDouble() / totalBytes.toDouble()) * 100).toInt().coerceIn(0, 99)
                                    } else 0
                                    onProgress(progress, downloadedBytes, totalBytes)
                                }
                            }
                            output.flush()
                        }
                    }
                    downloadedSuccess = true
                    break
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    lastIoError = e
                    Log.w(TAG, "Transient I/O error on download attempt $attempt/$MAX_RETRY_ATTEMPTS for ${model.displayName}: ${e.message}")
                    if (attempt < MAX_RETRY_ATTEMPTS) {
                        val backoffMs = 1000L * (1L shl (attempt - 1))
                        delay(backoffMs)
                    }
                } finally {
                    activeConnection?.disconnect()
                }
            }

            if (!downloadedSuccess) {
                throw lastIoError ?: IOException("Download failed after $MAX_RETRY_ATTEMPTS attempts")
            }

            // Verification Stage: delete .tmp file on size or SHA-256 mismatch
            val downloadedSize = tempFile.length()
            if (model.expectedSizeBytes > 0 && downloadedSize != model.expectedSizeBytes) {
                tempFile.delete()
                val err = "Download size mismatch for ${model.displayName}: expected ${model.expectedSizeBytes} bytes, but got $downloadedSize bytes. Deleted corrupted .tmp file."
                Log.e(TAG, err)
                AiDiagnostics.recordEvent("DOWNLOAD_FAIL", "Size mismatch for ${model.displayName}", err)
                return@withContext Result.failure(IllegalStateException(err))
            }

            // SHA-256 verification (mandatory; blank pinnedSha256 is rejected upfront)
            val totalForProgress = if (model.expectedSizeBytes > 0) model.expectedSizeBytes else downloadedSize
            onProgress(99, downloadedSize, totalForProgress)
            Log.i(TAG, "Computing SHA-256 hash for downloaded ${model.displayName}...")
            val computedHash = computeSha256Hex(tempFile)
            if (!computedHash.equals(model.pinnedSha256.trim(), ignoreCase = true)) {
                tempFile.delete()
                val err = "SHA-256 verification failed for ${model.displayName}! Expected: ${model.pinnedSha256}, Computed: $computedHash. Deleted corrupted .tmp file."
                Log.e(TAG, err)
                AiDiagnostics.recordEvent("DOWNLOAD_FAIL", "SHA-256 mismatch for ${model.displayName}", err)
                return@withContext Result.failure(SecurityException(err))
            }
            Log.i(TAG, "SHA-256 verified successfully: $computedHash")

            // Move tempFile to targetFile upon full verification
            if (targetFile.exists()) targetFile.delete()
            val renamed = tempFile.renameTo(targetFile)
            if (!renamed) {
                val err = "Failed to finalize downloaded model file from .tmp to target destination."
                AiDiagnostics.recordEvent("DOWNLOAD_FAIL", "File rename error", err)
                return@withContext Result.failure(IllegalStateException(err))
            }

            AiDiagnostics.recordEvent(
                type = "DOWNLOAD_OK",
                message = "Model downloaded and verified successfully: ${model.displayName}",
                details = "Path: ${targetFile.absolutePath}, Size: ${targetFile.length()} bytes"
            )

            onProgress(100, targetFile.length(), targetFile.length())
            Result.success(targetFile)

        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val errorMsg = e.localizedMessage ?: "Unknown download error"
            Log.e(TAG, "Download failed for ${model.displayName}", e)
            AiDiagnostics.recordEvent(
                type = "DOWNLOAD_FAIL",
                message = "Download error for ${model.displayName}: $errorMsg",
                details = "Temp file status at ${tempFile.absolutePath}: ${if (tempFile.exists()) "${tempFile.length()} bytes" else "removed"}"
            )
            Result.failure(e)
        }
    }

    fun computeSha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            var bytesRead: Int
            while (input.read(buffer).also { bytesRead = it } != -1) {
                digest.update(buffer, 0, bytesRead)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun verifyFileSha256(file: File, expectedSha256: String): Boolean {
        return try {
            computeSha256Hex(file).equals(expectedSha256.trim(), ignoreCase = true)
        } catch (e: Exception) {
            Log.e(TAG, "Error hashing file", e)
            false
        }
    }
}
