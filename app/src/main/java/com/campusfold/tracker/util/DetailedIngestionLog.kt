package com.campusfold.tracker.util

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.ContextCompat
import com.campusfold.tracker.data.pref.AppPreferences
import com.campusfold.tracker.service.GmailNotificationListenerService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

data class LogFileStats(
    val entryCount: Int = 0,
    val sizeBytes: Long = 0L
)

data class NotificationMetaLog(
    val packageName: String = "",
    val key: String = "",
    val id: Int = 0,
    val tag: String? = null,
    val groupKey: String? = null,
    val flags: Int = 0,
    val isGroupSummary: Boolean = false,
    val postTime: Long = 0L,
    val hasChildNotificationsInGroup: Boolean = false
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("packageName", packageName)
        put("key", key)
        put("id", id)
        putOptString("tag", tag)
        putOptString("groupKey", groupKey)
        put("flags", flags)
        put("isGroupSummary", isGroupSummary)
        put("postTime", postTime)
        put("hasChildNotificationsInGroup", hasChildNotificationsInGroup)
    }

    companion object {
        fun fromJsonObject(obj: JSONObject): NotificationMetaLog = NotificationMetaLog(
            packageName = obj.optString("packageName", ""),
            key = obj.optString("key", ""),
            id = obj.optInt("id", 0),
            tag = obj.optNullableString("tag"),
            groupKey = obj.optNullableString("groupKey"),
            flags = obj.optInt("flags", 0),
            isGroupSummary = obj.optBoolean("isGroupSummary", false),
            postTime = obj.optLong("postTime", 0L),
            hasChildNotificationsInGroup = obj.optBoolean("hasChildNotificationsInGroup", false)
        )
    }
}

data class RawMessageLog(
    val sender: String = "",
    val subject: String? = null,
    val body: String = "",
    val timestamp: Long = 0L,
    val sourceId: String? = null
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("sender", sender)
        putOptString("subject", subject)
        put("body", body)
        put("timestamp", timestamp)
        putOptString("sourceId", sourceId)
    }

    companion object {
        fun fromJsonObject(obj: JSONObject): RawMessageLog = RawMessageLog(
            sender = obj.optString("sender", ""),
            subject = obj.optNullableString("subject"),
            body = obj.optString("body", ""),
            timestamp = obj.optLong("timestamp", 0L),
            sourceId = obj.optNullableString("sourceId")
        )
    }
}

data class ClassificationLog(
    val outcome: String = "",
    val detectedBank: String? = null,
    val detail: String = "",
    val scanAllSenders: Boolean = false,
    val customSendersCount: Int = 0
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("outcome", outcome)
        putOptString("detectedBank", detectedBank)
        put("detail", detail)
        put("scanAllSenders", scanAllSenders)
        put("customSendersCount", customSendersCount)
    }

    companion object {
        fun fromJsonObject(obj: JSONObject): ClassificationLog = ClassificationLog(
            outcome = obj.optString("outcome", ""),
            detectedBank = obj.optNullableString("detectedBank"),
            detail = obj.optString("detail", ""),
            scanAllSenders = obj.optBoolean("scanAllSenders", false),
            customSendersCount = obj.optInt("customSendersCount", 0)
        )
    }
}

data class ExtractionLog(
    val resultType: String = "",
    val parserId: String? = null,
    val amountPaise: Long? = null,
    val direction: String? = null,
    val type: String? = null,
    val bankName: String? = null,
    val accountLast4: String? = null,
    val instrumentType: String? = null,
    val merchantRaw: String? = null,
    val reference: String? = null,
    val timestamp: Long? = null,
    val confidence: Float? = null,
    val ignoreOrUnparsedReason: String? = null
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("resultType", resultType)
        putOptString("parserId", parserId)
        putOptLong("amountPaise", amountPaise)
        putOptString("direction", direction)
        putOptString("type", type)
        putOptString("bankName", bankName)
        putOptString("accountLast4", accountLast4)
        putOptString("instrumentType", instrumentType)
        putOptString("merchantRaw", merchantRaw)
        putOptString("reference", reference)
        putOptLong("timestamp", timestamp)
        putOptFloat("confidence", confidence)
        putOptString("ignoreOrUnparsedReason", ignoreOrUnparsedReason)
    }

    companion object {
        fun fromJsonObject(obj: JSONObject): ExtractionLog = ExtractionLog(
            resultType = obj.optString("resultType", ""),
            parserId = obj.optNullableString("parserId"),
            amountPaise = obj.optNullableLong("amountPaise"),
            direction = obj.optNullableString("direction"),
            type = obj.optNullableString("type"),
            bankName = obj.optNullableString("bankName"),
            accountLast4 = obj.optNullableString("accountLast4"),
            instrumentType = obj.optNullableString("instrumentType"),
            merchantRaw = obj.optNullableString("merchantRaw"),
            reference = obj.optNullableString("reference"),
            timestamp = obj.optNullableLong("timestamp"),
            confidence = obj.optNullableFloat("confidence"),
            ignoreOrUnparsedReason = obj.optNullableString("ignoreOrUnparsedReason")
        )
    }
}

data class ResolutionLog(
    val accountId: Long? = null,
    val accountDisplayName: String? = null,
    val accountBankKey: String? = null,
    val accountLast4: String? = null,
    val accountWasCreated: Boolean = false,
    val isUnassignedFallback: Boolean = false,
    val vendorDisplayName: String? = null,
    val categoryId: Long? = null,
    val isBlocked: Boolean = false,
    val blockingRuleId: Long? = null
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        putOptLong("accountId", accountId)
        putOptString("accountDisplayName", accountDisplayName)
        putOptString("accountBankKey", accountBankKey)
        putOptString("accountLast4", accountLast4)
        put("accountWasCreated", accountWasCreated)
        put("isUnassignedFallback", isUnassignedFallback)
        putOptString("vendorDisplayName", vendorDisplayName)
        putOptLong("categoryId", categoryId)
        put("isBlocked", isBlocked)
        putOptLong("blockingRuleId", blockingRuleId)
    }

    companion object {
        fun fromJsonObject(obj: JSONObject): ResolutionLog = ResolutionLog(
            accountId = obj.optNullableLong("accountId"),
            accountDisplayName = obj.optNullableString("accountDisplayName"),
            accountBankKey = obj.optNullableString("accountBankKey"),
            accountLast4 = obj.optNullableString("accountLast4"),
            accountWasCreated = obj.optBoolean("accountWasCreated", false),
            isUnassignedFallback = obj.optBoolean("isUnassignedFallback", false),
            vendorDisplayName = obj.optNullableString("vendorDisplayName"),
            categoryId = obj.optNullableLong("categoryId"),
            isBlocked = obj.optBoolean("isBlocked", false),
            blockingRuleId = obj.optNullableLong("blockingRuleId")
        )
    }
}

data class DedupCandidateLog(
    val txId: Long = 0L,
    val accountId: Long? = null,
    val amountPaise: Long = 0L,
    val timestamp: Long = 0L,
    val diffSeconds: Long = 0L,
    val type: String = "",
    val merchant: String = "",
    val ref: String? = null,
    val matchDecision: String = ""
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("txId", txId)
        putOptLong("accountId", accountId)
        put("amountPaise", amountPaise)
        put("timestamp", timestamp)
        put("diffSeconds", diffSeconds)
        put("type", type)
        put("merchant", merchant)
        putOptString("ref", ref)
        put("matchDecision", matchDecision)
    }

    companion object {
        fun fromJsonObject(obj: JSONObject): DedupCandidateLog = DedupCandidateLog(
            txId = obj.optLong("txId", 0L),
            accountId = obj.optNullableLong("accountId"),
            amountPaise = obj.optLong("amountPaise", 0L),
            timestamp = obj.optLong("timestamp", 0L),
            diffSeconds = obj.optLong("diffSeconds", 0L),
            type = obj.optString("type", ""),
            merchant = obj.optString("merchant", ""),
            ref = obj.optNullableString("ref"),
            matchDecision = obj.optString("matchDecision", "")
        )
    }
}

data class DedupLog(
    val bodyHash: String = "",
    val matchedBy: String = "NONE",
    val candidatesChecked: List<DedupCandidateLog> = emptyList(),
    val action: String = "NEW"
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("bodyHash", bodyHash)
        put("matchedBy", matchedBy)
        put("candidatesChecked", JSONArray().apply {
            for (c in candidatesChecked) put(c.toJsonObject())
        })
        put("action", action)
    }

    companion object {
        fun fromJsonObject(obj: JSONObject): DedupLog {
            val arr = obj.optJSONArray("candidatesChecked")
            val candidates = if (arr != null) {
                buildList(arr.length()) {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { add(DedupCandidateLog.fromJsonObject(it)) }
                    }
                }
            } else emptyList()
            return DedupLog(
                bodyHash = obj.optString("bodyHash", ""),
                matchedBy = obj.optString("matchedBy", "NONE"),
                candidatesChecked = candidates,
                action = obj.optString("action", "NEW")
            )
        }
    }
}

data class IngestionLogEntry(
    val id: String = UUID.randomUUID().toString(),
    val timestamp: Long = System.currentTimeMillis(),
    val isoTime: String = "",
    val source: String,
    val stage: String,
    val summary: String = "",
    val notificationMeta: NotificationMetaLog? = null,
    val rawExtras: Map<String, String>? = null,
    val rawMessage: RawMessageLog? = null,
    val classification: ClassificationLog? = null,
    val extraction: ExtractionLog? = null,
    val resolution: ResolutionLog? = null,
    val dedup: DedupLog? = null,
    val result: String? = null,
    val transactionId: Long? = null,
    val error: String? = null,
    val stackTrace: String? = null,
    val metadata: Map<String, String>? = null
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("id", id)
        put("timestamp", timestamp)
        put("isoTime", isoTime.ifBlank { DetailedIngestionLog.formatIsoTime(timestamp) })
        put("source", source)
        put("stage", stage)
        put("summary", summary)
        notificationMeta?.let { put("notificationMeta", it.toJsonObject()) }
        rawExtras?.let { extras ->
            val extrasObj = JSONObject()
            for ((k, v) in extras) extrasObj.put(k, v)
            put("rawExtras", extrasObj)
        }
        rawMessage?.let { put("rawMessage", it.toJsonObject()) }
        classification?.let { put("classification", it.toJsonObject()) }
        extraction?.let { put("extraction", it.toJsonObject()) }
        resolution?.let { put("resolution", it.toJsonObject()) }
        dedup?.let { put("dedup", it.toJsonObject()) }
        putOptString("result", result)
        putOptLong("transactionId", transactionId)
        putOptString("error", error)
        putOptString("stackTrace", stackTrace?.takeIf { it.isNotEmpty() })
        metadata?.takeIf { it.isNotEmpty() }?.let { meta ->
            val metaObj = JSONObject()
            for ((k, v) in meta) metaObj.put(k, v)
            put("metadata", metaObj)
        }
    }

    fun toJsonLine(): String = toJsonObject().toString()

    companion object {
        fun fromJsonLine(line: String): IngestionLogEntry? {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) return null
            return try {
                val obj = JSONObject(trimmed)
                val extrasMap = obj.optJSONObject("rawExtras")?.let { extrasObj ->
                    val map = LinkedHashMap<String, String>()
                    val keys = extrasObj.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        if (!extrasObj.isNull(key)) {
                            map[key] = extrasObj.optString(key, "")
                        }
                    }
                    map
                }
                val metaMap = obj.optJSONObject("metadata")?.let { metaObj ->
                    val map = LinkedHashMap<String, String>()
                    val keys = metaObj.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        if (!metaObj.isNull(key)) {
                            map[key] = metaObj.optString(key, "")
                        }
                    }
                    map.takeIf { it.isNotEmpty() }
                }
                IngestionLogEntry(
                    id = obj.optString("id", UUID.randomUUID().toString()),
                    timestamp = obj.optLong("timestamp", 0L),
                    isoTime = obj.optString("isoTime", ""),
                    source = obj.optString("source", DetailedIngestionLog.SOURCE_SYSTEM),
                    stage = obj.optString("stage", ""),
                    summary = obj.optString("summary", ""),
                    notificationMeta = obj.optJSONObject("notificationMeta")?.let(NotificationMetaLog::fromJsonObject),
                    rawExtras = extrasMap,
                    rawMessage = obj.optJSONObject("rawMessage")?.let(RawMessageLog::fromJsonObject),
                    classification = obj.optJSONObject("classification")?.let(ClassificationLog::fromJsonObject),
                    extraction = obj.optJSONObject("extraction")?.let(ExtractionLog::fromJsonObject),
                    resolution = obj.optJSONObject("resolution")?.let(ResolutionLog::fromJsonObject),
                    dedup = obj.optJSONObject("dedup")?.let(DedupLog::fromJsonObject),
                    result = obj.optNullableString("result"),
                    transactionId = obj.optNullableLong("transactionId"),
                    error = obj.optNullableString("error"),
                    stackTrace = obj.optNullableString("stackTrace"),
                    metadata = metaMap
                )
            } catch (_: Exception) {
                null
            }
        }
    }
}

class IngestionTraceBuilder(val source: String) {
    var notificationMeta: NotificationMetaLog? = null
    var rawExtras: Map<String, String>? = null
    var rawMessage: RawMessageLog? = null
    var classification: ClassificationLog? = null
    var extraction: ExtractionLog? = null
    var resolution: ResolutionLog? = null
    val dedupCandidates: MutableList<DedupCandidateLog> = mutableListOf()
    var dedupBodyHash: String = ""
    var dedupMatchedBy: String = "NONE"
    var dedupAction: String = "NEW"
    var transactionId: Long? = null
    var result: String? = null
    var error: String? = null
    var stackTrace: String? = null
    val metadata: MutableMap<String, String> = mutableMapOf()

    fun build(stage: String, summary: String = ""): IngestionLogEntry {
        val now = System.currentTimeMillis()
        val hasDedup = dedupBodyHash.isNotEmpty() ||
            dedupCandidates.isNotEmpty() ||
            dedupMatchedBy != "NONE" ||
            dedupAction != "NEW"

        return IngestionLogEntry(
            timestamp = now,
            isoTime = DetailedIngestionLog.formatIsoTime(now),
            source = source,
            stage = stage,
            summary = summary,
            notificationMeta = notificationMeta,
            rawExtras = rawExtras?.toMap(),
            rawMessage = rawMessage,
            classification = classification,
            extraction = extraction,
            resolution = resolution,
            dedup = if (hasDedup) {
                DedupLog(
                    bodyHash = dedupBodyHash,
                    matchedBy = dedupMatchedBy,
                    candidatesChecked = dedupCandidates.toList(),
                    action = dedupAction
                )
            } else null,
            result = result,
            transactionId = transactionId,
            error = error,
            stackTrace = stackTrace?.let { DetailedIngestionLog.truncateStackTrace(it) },
            metadata = metadata.takeIf { it.isNotEmpty() }?.toMap()
        )
    }
}

/**
 * Rolling app-private JSONL ingestion log (`filesDir/debug_logs/ingestion_log.jsonl`).
 *
 * Keeps full raw notification/SMS/email payloads and resolution/dedup traces locally
 * (excluded from Android backups) so parsing bugs can be diagnosed from exported logs.
 * Bounded to [MAX_ENTRIES] lines and [MAX_BYTES] total file size.
 */
object DetailedIngestionLog {

    const val MAX_ENTRIES = 500
    const val MAX_BYTES = 5 * 1024 * 1024L
    const val MAX_STACK_TRACE_CHARS = 16_000
    private const val MAX_PREVIEW_ENTRIES = 100
    private const val LOG_DIR_NAME = "debug_logs"
    private const val LOG_FILE_NAME = "ingestion_log.jsonl"

    const val SOURCE_GMAIL_NOTIFICATION = "GMAIL_NOTIFICATION"
    const val SOURCE_SMS_REALTIME = "SMS_REALTIME"
    const val SOURCE_SMS_SCAN = "SMS_SCAN"
    const val SOURCE_STATEMENT_IMPORT = "STATEMENT_IMPORT"
    const val SOURCE_WORKER = "WORKER"
    const val SOURCE_APP_ERROR = "APP_ERROR"
    const val SOURCE_SYSTEM = "SYSTEM"

    private val mutex = Mutex()
    private var loadedFromDisk = false
    private val cachedLines = ArrayList<String>()
    private var cachedByteSize = 0L

    private val _recentEntriesFlow = MutableStateFlow<List<IngestionLogEntry>>(emptyList())
    val recentEntriesFlow: StateFlow<List<IngestionLogEntry>> = _recentEntriesFlow.asStateFlow()

    private val _statsFlow = MutableStateFlow(LogFileStats())
    val statsFlow: StateFlow<LogFileStats> = _statsFlow.asStateFlow()

    suspend fun ensureLoaded(context: Context) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                ensureLoadedLocked(context.applicationContext)
            }
        }
    }

    suspend fun record(
        context: Context?,
        entry: IngestionLogEntry,
        enabledOverride: Boolean? = null
    ) {
        if (context == null) return
        val appContext = context.applicationContext
        val enabled = enabledOverride ?: try {
            AppPreferences(appContext).isDetailedDebugLoggingEnabledSync()
        } catch (_: Exception) {
            true
        }
        if (!enabled) return

        val normalizedEntry = entry.copy(
            isoTime = if (entry.isoTime.isBlank()) formatIsoTime(entry.timestamp) else entry.isoTime,
            stackTrace = entry.stackTrace?.let { truncateStackTrace(it) }
        )
        val jsonLine = normalizedEntry.toJsonLine()
        val lineBytes = (jsonLine + "\n").toByteArray(StandardCharsets.UTF_8)

        withContext(Dispatchers.IO) {
            mutex.withLock {
                try {
                    ensureLoadedLocked(appContext)
                    val file = logFile(appContext)
                    file.parentFile?.mkdirs()

                    cachedLines.add(jsonLine)
                    cachedByteSize += lineBytes.size

                    if (cachedLines.size > MAX_ENTRIES || cachedByteSize > MAX_BYTES) {
                        val trimmed = trimLines(cachedLines, MAX_ENTRIES, MAX_BYTES)
                        cachedLines.clear()
                        cachedLines.addAll(trimmed)
                        cachedByteSize = computeTotalBytes(cachedLines)
                        writeLinesAtomically(file, cachedLines)
                    } else {
                        FileOutputStream(file, true).use { fos ->
                            fos.write(lineBytes)
                        }
                    }

                    val updatedPreview = buildList(minOf(_recentEntriesFlow.value.size + 1, MAX_PREVIEW_ENTRIES)) {
                        add(normalizedEntry)
                        for (existing in _recentEntriesFlow.value) {
                            if (size >= MAX_PREVIEW_ENTRIES) break
                            add(existing)
                        }
                    }
                    _recentEntriesFlow.value = updatedPreview
                    _statsFlow.value = LogFileStats(entryCount = cachedLines.size, sizeBytes = cachedByteSize)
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
        val errorType = throwable.javaClass.simpleName.ifBlank { throwable.javaClass.name }
        val errorMsg = (throwable.localizedMessage ?: throwable.message ?: errorType).trim()
        val combinedMeta = LinkedHashMap<String, String>().apply {
            put("step", step)
            put("errorType", errorType)
            putAll(metadata)
        }
        val entry = IngestionLogEntry(
            source = source,
            stage = "ERROR",
            summary = summary ?: "[$step] $errorType: $errorMsg",
            result = "ERROR",
            error = "$errorType: $errorMsg",
            stackTrace = truncateStackTrace(throwable.stackTraceToString()),
            metadata = combinedMeta
        )
        record(context, entry)
    }

    /**
     * Best-effort synchronous error recorder for uncaught exception handlers.
     * Never throws and bounds waiting time so process teardown cannot hang.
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
        runCatching {
            runBlocking {
                withTimeoutOrNull(1_500L) {
                    recordError(
                        context = context,
                        source = source,
                        step = step,
                        throwable = throwable,
                        summary = summary,
                        metadata = metadata
                    )
                }
            }
        }
    }

    internal fun truncateStackTrace(raw: String, maxChars: Int = MAX_STACK_TRACE_CHARS): String {
        if (maxChars <= 0) return ""
        if (raw.length <= maxChars) return raw
        val suffix = "\n... [truncated ${raw.length - maxChars} chars]"
        val keep = (maxChars - suffix.length).coerceAtLeast(0)
        return raw.take(keep) + suffix
    }

    suspend fun exportToUri(context: Context, uri: Uri): Int {
        val appContext = context.applicationContext
        val loggingEnabled = runCatching {
            AppPreferences(appContext).isDetailedDebugLoggingEnabledSync()
        }.getOrNull()
        return withContext(Dispatchers.IO) {
            mutex.withLock {
                ensureLoadedLocked(appContext)
                val linesSnapshot = cachedLines.toList()
                val header = buildRuntimeHeader(appContext, linesSnapshot.size, loggingEnabled)
                appContext.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write((header + "\n").toByteArray(StandardCharsets.UTF_8))
                    for (line in linesSnapshot) {
                        out.write((line + "\n").toByteArray(StandardCharsets.UTF_8))
                    }
                    out.flush()
                } ?: throw IllegalStateException("Unable to open destination for log export")
                linesSnapshot.size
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
                ensureLoadedLocked(appContext)
                val linesSnapshot = cachedLines.toList()
                val header = buildRuntimeHeader(appContext, linesSnapshot.size, loggingEnabled)
                if (linesSnapshot.isEmpty()) {
                    return@withLock "$header\n(No ingestion log entries recorded yet.)"
                }

                // Include newest entries first if truncation is needed so recent bugs are preserved.
                val sb = StringBuilder()
                sb.append(header).append('\n')
                val remainingBudget = (maxChars - sb.length).coerceAtLeast(0)
                val selected = ArrayDeque<String>()
                var used = 0
                for (i in linesSnapshot.lastIndex downTo 0) {
                    val line = linesSnapshot[i]
                    val cost = line.length + 1
                    if (used + cost > remainingBudget) break
                    selected.addFirst(line)
                    used += cost
                }
                if (selected.size < linesSnapshot.size) {
                    sb.append("# TRUNCATED: showing newest ${selected.size} of ${linesSnapshot.size} entries (use Export Log for full file)\n")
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
                ensureLoadedLocked(appContext)
                LogFileStats(entryCount = cachedLines.size, sizeBytes = cachedByteSize)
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
                cachedLines.clear()
                cachedByteSize = 0L
                loadedFromDisk = true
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
    ): List<String> {
        if (maxEntries <= 0 || maxBytes <= 0L || lines.isEmpty()) return emptyList()
        val nonBlank = lines.filter { it.isNotBlank() }
        if (nonBlank.isEmpty()) return emptyList()

        val kept = ArrayDeque<String>()
        var totalBytes = 0L
        for (i in nonBlank.lastIndex downTo 0) {
            if (kept.size >= maxEntries) break
            val line = nonBlank[i]
            val lineBytes = (line.toByteArray(StandardCharsets.UTF_8).size + 1).toLong()
            if (totalBytes + lineBytes > maxBytes) break
            kept.addFirst(line)
            totalBytes += lineBytes
        }
        return kept.toList()
    }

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
    ): String {
        val obj = JSONObject().apply {
            put("app", "CampusFold")
            put("appVersion", appVersion)
            put("device", device)
            put("androidRelease", androidRelease)
            put("sdkInt", sdkInt)
            put("entryCount", entryCount)
            put("exportedAt", exportedAtIso)
            put("format", "jsonl")
            readSmsGranted?.let { put("readSmsGranted", it) }
            receiveSmsGranted?.let { put("receiveSmsGranted", it) }
            postNotificationsGranted?.let { put("postNotificationsGranted", it) }
            notifListenerEnabled?.let { put("notifListenerEnabled", it) }
            notifListenerConnected?.let { put("notifListenerConnected", it) }
            detailedLoggingEnabled?.let { put("detailedLoggingEnabled", it) }
        }
        return "# HEADER $obj"
    }

    fun formatIsoTime(epochMillis: Long): String {
        return Instant.ofEpochMilli(epochMillis)
            .atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
    }

    private fun logFile(context: Context): File =
        File(File(context.filesDir, LOG_DIR_NAME), LOG_FILE_NAME)

    private fun ensureLoadedLocked(context: Context) {
        if (loadedFromDisk) return
        val file = logFile(context)
        cachedLines.clear()
        cachedByteSize = 0L
        if (file.exists()) {
            try {
                val rawLines = file.readLines(StandardCharsets.UTF_8)
                    .filter { it.isNotBlank() && !it.startsWith("#") }
                val trimmed = trimLines(rawLines, MAX_ENTRIES, MAX_BYTES)
                cachedLines.addAll(trimmed)
                cachedByteSize = computeTotalBytes(cachedLines)
                if (trimmed.size != rawLines.size) {
                    writeLinesAtomically(file, cachedLines)
                }
            } catch (_: Exception) {
            }
        }
        val preview = ArrayList<IngestionLogEntry>(minOf(cachedLines.size, MAX_PREVIEW_ENTRIES))
        for (i in cachedLines.lastIndex downTo 0) {
            if (preview.size >= MAX_PREVIEW_ENTRIES) break
            IngestionLogEntry.fromJsonLine(cachedLines[i])?.let(preview::add)
        }
        _recentEntriesFlow.value = preview
        _statsFlow.value = LogFileStats(entryCount = cachedLines.size, sizeBytes = cachedByteSize)
        loadedFromDisk = true
    }

    private fun writeLinesAtomically(file: File, lines: List<String>) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "$LOG_FILE_NAME.tmp")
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

    private fun computeTotalBytes(lines: List<String>): Long {
        var total = 0L
        for (line in lines) {
            total += (line.toByteArray(StandardCharsets.UTF_8).size + 1).toLong()
        }
        return total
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
            GmailNotificationListenerService.isEnabled(context)
        }.getOrNull()
        val notifListenerConnected = runCatching {
            GmailNotificationListenerService.isConnected.value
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

private fun JSONObject.putOptString(key: String, value: String?) {
    if (value != null) put(key, value)
}

private fun JSONObject.putOptLong(key: String, value: Long?) {
    if (value != null) put(key, value)
}

private fun JSONObject.putOptInt(key: String, value: Int?) {
    if (value != null) put(key, value)
}

private fun JSONObject.putOptFloat(key: String, value: Float?) {
    if (value != null) put(key, value.toDouble())
}

private fun JSONObject.optNullableString(key: String): String? =
    if (has(key) && !isNull(key)) optString(key) else null

private fun JSONObject.optNullableLong(key: String): Long? =
    if (has(key) && !isNull(key)) optLong(key) else null

private fun JSONObject.optNullableInt(key: String): Int? =
    if (has(key) && !isNull(key)) optInt(key) else null

private fun JSONObject.optNullableFloat(key: String): Float? =
    if (has(key) && !isNull(key)) {
        val raw = optDouble(key)
        if (raw.isNaN()) null else raw.toFloat()
    } else null
