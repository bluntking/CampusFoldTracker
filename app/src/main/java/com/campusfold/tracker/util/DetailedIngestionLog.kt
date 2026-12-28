package com.campusfold.tracker.util

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.campusfold.tracker.data.pref.AppPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets

/**
 * Rolling app-private JSONL ingestion log (`filesDir/debug_logs/ingestion_log.jsonl`)
 * plus lock-free crash log (`filesDir/debug_logs/crash_log.jsonl`).
 *
 * Logging is opt-in (default off, 24h auto-expiry). Raw message bodies, notification extras,
 * and PDF snippets are redacted with SHA-256 markers before disk persistence unless explicitly
 * opted in, and all export/share paths always strip raw payloads and scrub PII.
 * Bounded to [MAX_ENTRIES] lines and [MAX_BYTES] on disk; RAM retains only up to
 * [MAX_PREVIEW_ENTRIES] summaries.
 */
object DetailedIngestionLog {

    const val MAX_ENTRIES = DetailedIngestionLogCodec.MAX_ENTRIES
    const val MAX_BYTES = DetailedIngestionLogCodec.MAX_BYTES
    const val MAX_STACK_TRACE_CHARS = DetailedIngestionLogCodec.MAX_STACK_TRACE_CHARS
    const val MAX_CRASH_LOG_BYTES = DetailedIngestionLogCodec.MAX_CRASH_LOG_BYTES
    private const val MAX_PREVIEW_ENTRIES = 100
    private const val LOG_DIR_NAME = "debug_logs"
    private const val LOG_FILE_NAME = "ingestion_log.jsonl"
    private const val CRASH_LOG_FILE_NAME = "crash_log.jsonl"

    const val SOURCE_GMAIL_NOTIFICATION = DetailedIngestionLogCodec.SOURCE_GMAIL_NOTIFICATION
    const val SOURCE_SMS_REALTIME = DetailedIngestionLogCodec.SOURCE_SMS_REALTIME
    const val SOURCE_SMS_SCAN = DetailedIngestionLogCodec.SOURCE_SMS_SCAN
    const val SOURCE_STATEMENT_IMPORT = DetailedIngestionLogCodec.SOURCE_STATEMENT_IMPORT
    const val SOURCE_WORKER = DetailedIngestionLogCodec.SOURCE_WORKER
    const val SOURCE_APP_ERROR = DetailedIngestionLogCodec.SOURCE_APP_ERROR
    const val SOURCE_SYSTEM = DetailedIngestionLogCodec.SOURCE_SYSTEM

    /**
     * Optional status provider registered by the notification listener service so
     * [DetailedIngestionLog] does not directly depend on service classes.
     */
    @Volatile
    var listenerConnectedProvider: (() -> Boolean)? = null

    private val mutex = Mutex()
    private val crashFileLock = Any()

    @Volatile
    private var statsInitialized = false
    private var cachedEntryCount = 0
    private var cachedByteSize = 0L

    private val _recentEntriesFlow = MutableStateFlow<List<IngestionLogEntry>>(emptyList())
    val recentEntriesFlow: StateFlow<List<IngestionLogEntry>> = _recentEntriesFlow.asStateFlow()

    private val _statsFlow = MutableStateFlow(LogFileStats())
    val statsFlow: StateFlow<LogFileStats> = _statsFlow.asStateFlow()

    suspend fun ensureLoaded(context: Context) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                ensurePreviewAndStatsLocked(context.applicationContext)
            }
        }
    }

    suspend fun record(
        context: Context?,
        entry: IngestionLogEntry,
        enabledOverride: Boolean? = null,
        includeRawPayloads: Boolean = false
    ) {
        if (context == null) return
        val appContext = context.applicationContext
        val enabled = enabledOverride ?: try {
            AppPreferences(appContext).isDetailedDebugLoggingEnabledSync()
        } catch (_: Exception) {
            false
        }
        if (!enabled) return

        val normalizedEntry = DetailedIngestionLogCodec.redactEntry(
            entry = entry.copy(
                isoTime = if (entry.isoTime.isBlank()) formatIsoTime(entry.timestamp) else entry.isoTime,
                stackTrace = entry.stackTrace?.let { truncateStackTrace(it) }
            ),
            includeRawPayloads = includeRawPayloads
        )
        val jsonLine = normalizedEntry.toJsonLine()
        val lineBytes = (jsonLine + "\n").toByteArray(StandardCharsets.UTF_8)

        withContext(Dispatchers.IO) {
            mutex.withLock {
                try {
                    val file = logFile(appContext)
                    if (!statsInitialized || (!file.exists() && (cachedEntryCount > 0 || cachedByteSize > 0L))) {
                        statsInitialized = false
                        ensurePreviewAndStatsLocked(appContext)
                    }
                    file.parentFile?.mkdirs()

                    val nextCount = cachedEntryCount + 1
                    val nextBytes = cachedByteSize + lineBytes.size

                    if (nextCount > MAX_ENTRIES || nextBytes > MAX_BYTES) {
                        val existing = readRawNonBlankLines(file)
                        val updated = ArrayList<String>(existing.size + 1).apply {
                            addAll(existing)
                            add(jsonLine)
                        }
                        val trimmed = trimLines(updated, MAX_ENTRIES, MAX_BYTES)
                        writeLinesAtomically(file, trimmed)
                        cachedEntryCount = trimmed.size
                        cachedByteSize = DetailedIngestionLogCodec.computeTotalBytes(trimmed)
                    } else {
                        FileOutputStream(file, true).use { fos ->
                            fos.write(lineBytes)
                        }
                        cachedEntryCount = nextCount
                        cachedByteSize = nextBytes
                    }

                    val updatedPreview = buildList(minOf(_recentEntriesFlow.value.size + 1, MAX_PREVIEW_ENTRIES)) {
                        add(normalizedEntry)
                        for (existing in _recentEntriesFlow.value) {
                            if (size >= MAX_PREVIEW_ENTRIES) break
                            add(existing)
                        }
                    }
                    _recentEntriesFlow.value = updatedPreview
                    _statsFlow.value = LogFileStats(entryCount = cachedEntryCount, sizeBytes = cachedByteSize)
                    statsInitialized = true
                } catch (_: Exception) {
                    // Debug logging must never break transaction ingestion.
                }
            }
        }
    }

    suspend fun recordLifecycle(
        context: Context?,
        source: String,
        stage: String,
        summary: String,
        metadata: Map<String, String> = emptyMap(),
        error: String? = null,
        stackTrace: String? = null
    ) {
        if (context == null) return
        val entry = IngestionLogEntry(
            source = source,
            stage = stage,
            summary = summary,
            result = stage,
            error = error,
            stackTrace = stackTrace?.let { truncateStackTrace(it) },
            metadata = metadata.takeIf { it.isNotEmpty() }
        )
        record(context, entry)
    }

    suspend fun recordError(
        context: Context?,
        source: String,
        step: String,
        throwable: Throwable,
        summary: String? = null,
        metadata: Map<String, String> = emptyMap()
    ) {
        if (context == null) return
        val entry = buildErrorEntry(source, step, throwable, summary, metadata)
        record(context, entry)
    }

    /**
     * Lock-free synchronous crash recorder for uncaught exception handlers.
     * Appends directly to `filesDir/debug_logs/crash_log.jsonl` (capped at [MAX_CRASH_LOG_BYTES])
     * without acquiring [mutex] or loading `ingestion_log.jsonl`.
     */
    fun recordErrorBlocking(
        context: Context?,
        source: String,
        step: String,
        throwable: Throwable,
        summary: String? = null,
        metadata: Map<String, String> = emptyMap()
    ) {
        if (context == null) return
        val appContext = context.applicationContext ?: context
        runCatching {
            val rawEntry = buildErrorEntry(source, step, throwable, summary, metadata)
            val scrubbedEntry = DetailedIngestionLogCodec.sanitizeEntryForExport(rawEntry)
            val line = scrubbedEntry.toJsonLine()
            val lineBytes = (line + "\n").toByteArray(StandardCharsets.UTF_8)
            val file = crashLogFile(appContext)
            synchronized(crashFileLock) {
                file.parentFile?.mkdirs()
                if (file.exists() && file.length() + lineBytes.size > MAX_CRASH_LOG_BYTES) {
                    val existing = readRawNonBlankLines(file)
                    val combined = ArrayList<String>(existing.size + 1).apply {
                        addAll(existing)
                        add(line)
                    }
                    val trimmed = trimLines(combined, maxEntries = 200, maxBytes = MAX_CRASH_LOG_BYTES)
                    writeLinesAtomically(file, trimmed, CRASH_LOG_FILE_NAME)
                } else {
                    FileOutputStream(file, true).use { fos ->
                        fos.write(lineBytes)
                        fos.flush()
                    }
                }
            }
        }
    }

    private fun buildErrorEntry(
        source: String,
        step: String,
        throwable: Throwable,
        summary: String?,
        metadata: Map<String, String>
    ): IngestionLogEntry {
        val errorType = throwable.javaClass.simpleName.ifBlank { throwable.javaClass.name }
        val errorMsg = (throwable.localizedMessage ?: throwable.message ?: errorType).trim()
        val combinedMeta = LinkedHashMap<String, String>().apply {
            put("step", step)
            put("errorType", errorType)
            putAll(metadata)
        }
        return IngestionLogEntry(
            source = source,
            stage = "ERROR",
            summary = summary ?: "[$step] $errorType: $errorMsg",
            result = "ERROR",
            error = "$errorType: $errorMsg",
            stackTrace = truncateStackTrace(throwable.stackTraceToString()),
            metadata = combinedMeta
        )
    }

    internal fun truncateStackTrace(raw: String, maxChars: Int = MAX_STACK_TRACE_CHARS): String =
        DetailedIngestionLogCodec.truncateStackTrace(raw, maxChars)

    suspend fun exportToUri(context: Context, uri: Uri): Int {
        val appContext = context.applicationContext
        val loggingEnabled = runCatching {
            AppPreferences(appContext).isDetailedDebugLoggingEnabledSync()
        }.getOrNull()
        return withContext(Dispatchers.IO) {
            mutex.withLock {
                val diskLines = readAndTrimDiskLinesLocked(appContext)
                val sanitizedLines = diskLines.map { DetailedIngestionLogCodec.sanitizeLineForExport(it) }
                    .filter { it.isNotBlank() }
                val header = buildRuntimeHeader(appContext, sanitizedLines.size, loggingEnabled)
                appContext.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write((header + "\n").toByteArray(StandardCharsets.UTF_8))
                    for (line in sanitizedLines) {
                        out.write((line + "\n").toByteArray(StandardCharsets.UTF_8))
                    }
                    out.flush()
                } ?: throw IllegalStateException("Unable to open destination for log export")
                sanitizedLines.size
            }
        }
    }

    suspend fun buildShareableReport(context: Context, maxChars: Int = 200_000): String {
        val appContext = context.applicationContext
        val loggingEnabled = runCatching {
            AppPreferences(appContext).isDetailedDebugLoggingEnabledSync()
        }.getOrNull()
        return withContext(Dispatchers.IO) {
            mutex.withLock {
                val diskLines = readAndTrimDiskLinesLocked(appContext)
                val sanitizedLines = diskLines.map { DetailedIngestionLogCodec.sanitizeLineForExport(it) }
                    .filter { it.isNotBlank() }
                val header = buildRuntimeHeader(appContext, sanitizedLines.size, loggingEnabled)
                if (sanitizedLines.isEmpty()) {
                    return@withLock "$header\n(No ingestion log entries recorded yet.)"
                }

                // Include newest entries first if truncation is needed so recent bugs are preserved.
                val sb = StringBuilder()
                sb.append(header).append('\n')
                val remainingBudget = (maxChars - sb.length).coerceAtLeast(0)
                val selected = ArrayDeque<String>()
                var used = 0
                for (i in sanitizedLines.lastIndex downTo 0) {
                    val line = sanitizedLines[i]
                    val cost = line.length + 1
                    if (used + cost > remainingBudget) break
                    selected.addFirst(line)
                    used += cost
                }
                if (selected.size < sanitizedLines.size) {
                    sb.append("# TRUNCATED: showing newest ${selected.size} of ${sanitizedLines.size} entries (use Export Log for full file)\n")
                }
                for (line in selected) {
                    sb.append(line).append('\n')
                }
                sb.toString().trimEnd()
            }
        }
    }

    suspend fun getLogStats(context: Context): LogFileStats {
        val appContext = context.applicationContext
        return withContext(Dispatchers.IO) {
            mutex.withLock {
                if (!statsInitialized || (!logFile(appContext).exists() && (cachedEntryCount > 0 || cachedByteSize > 0L))) {
                    statsInitialized = false
                    ensurePreviewAndStatsLocked(appContext)
                }
                LogFileStats(entryCount = cachedEntryCount, sizeBytes = cachedByteSize)
            }
        }
    }

    suspend fun clear(context: Context) {
        val appContext = context.applicationContext
        withContext(Dispatchers.IO) {
            mutex.withLock {
                try {
                    val file = logFile(appContext)
                    if (file.exists()) file.delete()
                    val tmp = File(file.parentFile, "$LOG_FILE_NAME.tmp")
                    if (tmp.exists()) tmp.delete()
                } catch (_: Exception) {
                }
                synchronized(crashFileLock) {
                    try {
                        val crashFile = crashLogFile(appContext)
                        if (crashFile.exists()) crashFile.delete()
                        val crashTmp = File(crashFile.parentFile, "$CRASH_LOG_FILE_NAME.tmp")
                        if (crashTmp.exists()) crashTmp.delete()
                    } catch (_: Exception) {
                    }
                }
                cachedEntryCount = 0
                cachedByteSize = 0L
                statsInitialized = true
                _recentEntriesFlow.value = emptyList()
                _statsFlow.value = LogFileStats()
            }
        }
    }

    /**
     * Pure JVM-testable rolling trim preserving the newest lines within both
     * [maxEntries] and [maxBytes] (counting UTF-8 bytes plus `\n` per line).
     */
    fun trimLines(
        lines: List<String>,
        maxEntries: Int = MAX_ENTRIES,
        maxBytes: Long = MAX_BYTES
    ): List<String> = DetailedIngestionLogCodec.trimLines(lines, maxEntries, maxBytes)

    /**
     * Pure JVM-testable metadata header line written at the top of exported JSONL files.
     */
    fun formatExportHeader(
        appVersion: String,
        device: String,
        androidRelease: String,
        sdkInt: Int,
        entryCount: Int,
        exportedAtIso: String = formatIsoTime(System.currentTimeMillis()),
        readSmsGranted: Boolean? = null,
        receiveSmsGranted: Boolean? = null,
        postNotificationsGranted: Boolean? = null,
        notifListenerEnabled: Boolean? = null,
        notifListenerConnected: Boolean? = null,
        detailedLoggingEnabled: Boolean? = null
    ): String = DetailedIngestionLogCodec.formatExportHeader(
        appVersion = appVersion,
        device = device,
        androidRelease = androidRelease,
        sdkInt = sdkInt,
        entryCount = entryCount,
        exportedAtIso = exportedAtIso,
        readSmsGranted = readSmsGranted,
        receiveSmsGranted = receiveSmsGranted,
        postNotificationsGranted = postNotificationsGranted,
        notifListenerEnabled = notifListenerEnabled,
        notifListenerConnected = notifListenerConnected,
        detailedLoggingEnabled = detailedLoggingEnabled
    )

    fun formatIsoTime(epochMillis: Long): String = DetailedIngestionLogCodec.formatIsoTime(epochMillis)

    fun sha256RedactionMarker(value: String): String = DetailedIngestionLogCodec.sha256RedactionMarker(value)

    fun scrubPii(text: String): String = DetailedIngestionLogCodec.scrubPii(text)

    internal fun logFile(context: Context): File =
        File(File(context.filesDir, LOG_DIR_NAME), LOG_FILE_NAME)

    internal fun crashLogFile(context: Context): File =
        File(File(context.filesDir, LOG_DIR_NAME), CRASH_LOG_FILE_NAME)

    private fun readRawNonBlankLines(file: File): List<String> {
        if (!file.exists()) return emptyList()
        return try {
            file.readLines(StandardCharsets.UTF_8)
                .filter { it.isNotBlank() && !it.startsWith("#") }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun readAndTrimDiskLinesLocked(context: Context): List<String> {
        val file = logFile(context)
        val rawLines = readRawNonBlankLines(file)
        val trimmed = trimLines(rawLines, MAX_ENTRIES, MAX_BYTES)
        if (trimmed.size != rawLines.size && file.exists()) {
            runCatching { writeLinesAtomically(file, trimmed) }
        }
        cachedEntryCount = trimmed.size
        cachedByteSize = DetailedIngestionLogCodec.computeTotalBytes(trimmed)
        _statsFlow.value = LogFileStats(entryCount = cachedEntryCount, sizeBytes = cachedByteSize)
        statsInitialized = true
        return trimmed
    }

    private fun ensurePreviewAndStatsLocked(context: Context) {
        if (statsInitialized) return
        val trimmed = readAndTrimDiskLinesLocked(context)
        val preview = ArrayList<IngestionLogEntry>(minOf(trimmed.size, MAX_PREVIEW_ENTRIES))
        for (i in trimmed.lastIndex downTo 0) {
            if (preview.size >= MAX_PREVIEW_ENTRIES) break
            IngestionLogEntry.fromJsonLine(trimmed[i])?.let { entry ->
                preview.add(DetailedIngestionLogCodec.redactEntry(entry, includeRawPayloads = false))
            }
        }
        _recentEntriesFlow.value = preview
    }

    private fun writeLinesAtomically(
        file: File,
        lines: List<String>,
        baseName: String = LOG_FILE_NAME
    ) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "$baseName.tmp")
        FileOutputStream(tmp, false).use { fos ->
            for (line in lines) {
                fos.write((line + "\n").toByteArray(StandardCharsets.UTF_8))
            }
            fos.flush()
        }
        if (file.exists()) file.delete()
        if (!tmp.renameTo(file)) {
            FileOutputStream(file, false).use { fos ->
                for (line in lines) {
                    fos.write((line + "\n").toByteArray(StandardCharsets.UTF_8))
                }
                fos.flush()
            }
            tmp.delete()
        }
    }

    private fun buildRuntimeHeader(
        context: Context,
        entryCount: Int,
        detailedLoggingEnabled: Boolean?
    ): String {
        val versionName = try {
            @Suppress("DEPRECATION")
            val pkg = context.packageManager.getPackageInfo(context.packageName, 0)
            pkg.versionName ?: "unknown"
        } catch (_: Exception) {
            "unknown"
        }
        val device = listOfNotNull(
            Build.MANUFACTURER?.takeIf { it.isNotBlank() },
            Build.MODEL?.takeIf { it.isNotBlank() }
        ).joinToString(" ").ifBlank { "unknown" }
            .replace(Regex("\\s+"), " ")
            .trim()
        val androidRelease = Build.VERSION.RELEASE ?: "unknown"
        val sdkInt = Build.VERSION.SDK_INT
        val readSmsGranted = runCatching {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED
        }.getOrNull()
        val receiveSmsGranted = runCatching {
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED
        }.getOrNull()
        val postNotificationsGranted = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            } else {
                true
            }
        }.getOrNull()
        val notifListenerEnabled = runCatching {
            NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
        }.getOrNull()
        val notifListenerConnected = runCatching {
            listenerConnectedProvider?.invoke()
        }.getOrNull()

        return formatExportHeader(
            appVersion = versionName,
            device = device,
            androidRelease = androidRelease,
            sdkInt = sdkInt,
            entryCount = entryCount,
            readSmsGranted = readSmsGranted,
            receiveSmsGranted = receiveSmsGranted,
            postNotificationsGranted = postNotificationsGranted,
            notifListenerEnabled = notifListenerEnabled,
            notifListenerConnected = notifListenerConnected,
            detailedLoggingEnabled = detailedLoggingEnabled
        )
    }
}
