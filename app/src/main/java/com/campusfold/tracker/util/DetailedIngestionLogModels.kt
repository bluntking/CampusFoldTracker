package com.campusfold.tracker.util

import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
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
        put("isoTime", isoTime.ifBlank { DetailedIngestionLogCodec.formatIsoTime(timestamp) })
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
                    source = obj.optString("source", DetailedIngestionLogCodec.SOURCE_SYSTEM),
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
            isoTime = DetailedIngestionLogCodec.formatIsoTime(now),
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
            stackTrace = stackTrace?.let { DetailedIngestionLogCodec.truncateStackTrace(it) },
            metadata = metadata.takeIf { it.isNotEmpty() }?.toMap()
        )
    }
}

/**
 * Pure-Kotlin JSONL codecs, line trimmers, PII scrubbers, and redaction helpers for [DetailedIngestionLog].
 * Contains zero Android framework or service dependencies so unit tests and domain helpers stay decoupled.
 */
object DetailedIngestionLogCodec {

    const val MAX_ENTRIES = 500
    const val MAX_BYTES = 5 * 1024 * 1024L
    const val MAX_STACK_TRACE_CHARS = 16_000
    const val MAX_CRASH_LOG_BYTES = 256 * 1024L

    const val SOURCE_GMAIL_NOTIFICATION = "GMAIL_NOTIFICATION"
    const val SOURCE_SMS_REALTIME = "SMS_REALTIME"
    const val SOURCE_SMS_SCAN = "SMS_SCAN"
    const val SOURCE_STATEMENT_IMPORT = "STATEMENT_IMPORT"
    const val SOURCE_WORKER = "WORKER"
    const val SOURCE_APP_ERROR = "APP_ERROR"
    const val SOURCE_SYSTEM = "SYSTEM"

    private val EMAIL_REGEX = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
    private val UPI_ID_REGEX = Regex("""\b[A-Za-z0-9._-]{2,}@[A-Za-z][A-Za-z0-9._-]{1,}\b""")
    private val CURRENCY_REGEX = Regex("""(?:Rs\.?|INR|₹)\s*[\d,]+(?:\.\d{1,2})?""", RegexOption.IGNORE_CASE)
    private val ACCOUNT_REF_REGEX = Regex(
        """(?i)\b(?:a/c|acct|account|card|upi|ref|utr|rrn)\s*(?:no\.?|num)?[:\s#-]*(?:xx|x+|\*+|•+)?[A-Za-z0-9*-]{3,}"""
    )
    private val MASKED_TAIL_REGEX = Regex("""(?i)(?:\b(?:xx+|x{2,})|\*{2,}|•{2,})\d{2,6}\b""")
    private val ENDING_DIGITS_REGEX = Regex("""(?i)\bending\s+(?:in\s+)?\d{4}\b""")
    private val LONG_DIGITS_REGEX = Regex("""(?<!\d)\d{10,}(?!\d)""")

    fun sha256RedactionMarker(value: String): String {
        if (value.isEmpty()) return ""
        if (value.startsWith("[sha256:") && value.endsWith("]")) return value
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(StandardCharsets.UTF_8))
        val hex12 = buildString(12) {
            for (i in 0 until 6) {
                val b = digest[i].toInt() and 0xFF
                append(((b ushr 4) and 0xF).toString(16))
                append((b and 0xF).toString(16))
            }
        }
        return "[sha256:$hex12 len=${value.length}]"
    }

    fun redactEntry(entry: IngestionLogEntry, includeRawPayloads: Boolean = false): IngestionLogEntry {
        if (includeRawPayloads) return entry

        val redactedRawMessage = entry.rawMessage?.let { raw ->
            raw.copy(
                body = if (raw.body.isEmpty()) "" else sha256RedactionMarker(raw.body)
            )
        }
        val redactedExtras = entry.rawExtras?.takeIf { it.isNotEmpty() }?.mapValues { (_, value) ->
            if (value.isEmpty()) "" else sha256RedactionMarker(value)
        }
        val redactedMetadata = entry.metadata?.let { meta ->
            val updated = LinkedHashMap<String, String>(meta.size)
            for ((key, value) in meta) {
                updated[key] = if (key == "pdfTextSnippet" && value.isNotEmpty()) {
                    sha256RedactionMarker(value)
                } else {
                    value
                }
            }
            updated
        }

        return entry.copy(
            rawMessage = redactedRawMessage,
            rawExtras = redactedExtras,
            metadata = redactedMetadata
        )
    }

    fun scrubPii(text: String): String {
        if (text.isEmpty()) return text
        return text
            .replace(EMAIL_REGEX, "[REDACTED_EMAIL]")
            .replace(UPI_ID_REGEX, "[REDACTED_UPI]")
            .replace(CURRENCY_REGEX, "[REDACTED_AMOUNT]")
            .replace(ENDING_DIGITS_REGEX, "[REDACTED_ACCOUNT]")
            .replace(MASKED_TAIL_REGEX, "[REDACTED_ACCOUNT]")
            .replace(LONG_DIGITS_REGEX, "[REDACTED_NUM]")
            .replace(ACCOUNT_REF_REGEX, "[REDACTED_ACCOUNT]")
    }

    fun sanitizeEntryForExport(entry: IngestionLogEntry): IngestionLogEntry {
        val redacted = redactEntry(entry, includeRawPayloads = false)
        val sanitizedRawMessage = redacted.rawMessage?.let { raw ->
            raw.copy(
                sender = scrubPii(raw.sender),
                subject = raw.subject?.let { s ->
                    if (s.startsWith("[sha256:") && s.endsWith("]")) s else scrubPii(s)
                },
                body = if (raw.body.isEmpty() || (raw.body.startsWith("[sha256:") && raw.body.endsWith("]"))) {
                    raw.body
                } else {
                    sha256RedactionMarker(raw.body)
                },
                sourceId = raw.sourceId?.let(::scrubPii)
            )
        }
        val sanitizedMeta = redacted.metadata?.let { meta ->
            val filtered = LinkedHashMap<String, String>()
            for ((key, value) in meta) {
                if (key == "pdfTextSnippet" || key == "headerPreview") continue
                filtered[key] = scrubPii(value)
            }
            filtered.takeIf { it.isNotEmpty() }
        }

        return redacted.copy(
            summary = scrubPii(redacted.summary),
            notificationMeta = redacted.notificationMeta?.let { meta ->
                meta.copy(
                    key = scrubPii(meta.key),
                    tag = meta.tag?.let(::scrubPii),
                    groupKey = meta.groupKey?.let(::scrubPii)
                )
            },
            rawExtras = null,
            rawMessage = sanitizedRawMessage,
            classification = redacted.classification?.let { cls ->
                cls.copy(detail = scrubPii(cls.detail))
            },
            extraction = redacted.extraction?.let { ext ->
                ext.copy(
                    amountPaise = null,
                    accountLast4 = ext.accountLast4?.takeIf { it.isNotBlank() }?.let { "XXXX" },
                    merchantRaw = ext.merchantRaw?.let(::scrubPii),
                    reference = ext.reference?.takeIf { it.isNotBlank() }?.let { "[REDACTED_REF]" },
                    ignoreOrUnparsedReason = ext.ignoreOrUnparsedReason?.let(::scrubPii)
                )
            },
            resolution = redacted.resolution?.let { res ->
                res.copy(
                    accountDisplayName = res.accountDisplayName?.let(::scrubPii),
                    accountLast4 = res.accountLast4?.takeIf { it.isNotBlank() }?.let { "XXXX" },
                    vendorDisplayName = res.vendorDisplayName?.let(::scrubPii)
                )
            },
            dedup = redacted.dedup?.let { d ->
                d.copy(
                    candidatesChecked = d.candidatesChecked.map { c ->
                        c.copy(
                            amountPaise = 0L,
                            merchant = scrubPii(c.merchant),
                            ref = c.ref?.takeIf { it.isNotBlank() }?.let { "[REDACTED_REF]" },
                            matchDecision = scrubPii(c.matchDecision)
                        )
                    }
                )
            },
            error = redacted.error?.let(::scrubPii),
            stackTrace = redacted.stackTrace?.let(::scrubPii),
            metadata = sanitizedMeta
        )
    }

    fun sanitizeLineForExport(line: String): String {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return ""
        val parsed = IngestionLogEntry.fromJsonLine(trimmed)
        return if (parsed != null) {
            sanitizeEntryForExport(parsed).toJsonLine()
        } else {
            scrubPii(trimmed)
        }
    }

    fun truncateStackTrace(raw: String, maxChars: Int = MAX_STACK_TRACE_CHARS): String {
        if (maxChars <= 0) return ""
        if (raw.length <= maxChars) return raw
        val suffix = "\n... [truncated ${raw.length - maxChars} chars]"
        val keep = (maxChars - suffix.length).coerceAtLeast(0)
        return raw.take(keep) + suffix
    }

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

    fun computeTotalBytes(lines: List<String>): Long {
        var total = 0L
        for (line in lines) {
            total += (line.toByteArray(StandardCharsets.UTF_8).size + 1).toLong()
        }
        return total
    }
}

private fun JSONObject.putOptString(key: String, value: String?) {
    if (value != null) put(key, value)
}

private fun JSONObject.putOptLong(key: String, value: Long?) {
    if (value != null) put(key, value)
}

private fun JSONObject.putOptFloat(key: String, value: Float?) {
    if (value != null) put(key, value.toDouble())
}

private fun JSONObject.optNullableString(key: String): String? =
    if (has(key) && !isNull(key)) optString(key) else null

private fun JSONObject.optNullableLong(key: String): Long? =
    if (has(key) && !isNull(key)) optLong(key) else null

private fun JSONObject.optNullableFloat(key: String): Float? =
    if (has(key) && !isNull(key)) {
        val raw = optDouble(key)
        if (raw.isNaN()) null else raw.toFloat()
    } else null
