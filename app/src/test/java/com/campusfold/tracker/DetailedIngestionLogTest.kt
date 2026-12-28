package com.campusfold.tracker

import android.content.Context
import android.content.ContextWrapper
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import com.campusfold.tracker.data.pref.AppPreferences
import com.campusfold.tracker.data.pref.dataStore
import com.campusfold.tracker.util.ClassificationLog
import com.campusfold.tracker.util.DedupCandidateLog
import com.campusfold.tracker.util.DetailedIngestionLog
import com.campusfold.tracker.util.DetailedIngestionLogCodec
import com.campusfold.tracker.util.ExtractionLog
import com.campusfold.tracker.util.IngestionLogEntry
import com.campusfold.tracker.util.IngestionTraceBuilder
import com.campusfold.tracker.util.NotificationMetaLog
import com.campusfold.tracker.util.RawMessageLog
import com.campusfold.tracker.util.ResolutionLog
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files

class DetailedIngestionLogTest {

    @Test
    fun roundTripsFullNestedEntryViaJsonLine() {
        val builder = IngestionTraceBuilder(DetailedIngestionLog.SOURCE_GMAIL_NOTIFICATION).apply {
            notificationMeta = NotificationMetaLog(
                packageName = "com.google.android.gm",
                key = "0|com.google.android.gm|123|tag|101",
                id = 123,
                tag = "alert_tag",
                groupKey = "g_axis",
                flags = 512,
                isGroupSummary = false,
                postTime = 1766650000000L,
                hasChildNotificationsInGroup = true
            )
            rawExtras = linkedMapOf(
                "title" to "Burgundy Alerts - Axis Bank",
                "bigText" to "INR 4,994.85 was credited to your A/c no. XX2003."
            )
            rawMessage = RawMessageLog(
                sender = "Burgundy Alerts - Axis Bank",
                subject = "INR 4,994.85 credited",
                body = "Full body with newline\nand footer",
                timestamp = 1766650000000L,
                sourceId = "gmail_notif_abcdef1234567890"
            )
            classification = ClassificationLog(
                outcome = "MATCHED",
                detectedBank = "Axis Bank",
                detail = "axis_display_name",
                scanAllSenders = false,
                customSendersCount = 2
            )
            extraction = ExtractionLog(
                resultType = "Transaction",
                parserId = "AxisBankEmailParser",
                amountPaise = 499485L,
                direction = "CREDIT",
                type = "INCOME",
                bankName = "Axis Bank",
                accountLast4 = "2003",
                instrumentType = "SAVINGS",
                merchantRaw = "Axis Bank Credit",
                reference = null,
                timestamp = 1766650000000L,
                confidence = 0.92f,
                ignoreOrUnparsedReason = null
            )
            resolution = ResolutionLog(
                accountId = 1L,
                accountDisplayName = "Axis Bank ••2003",
                accountBankKey = "axis",
                accountLast4 = "2003",
                accountWasCreated = false,
                isUnassignedFallback = false,
                vendorDisplayName = "Axis Bank Credit",
                categoryId = null,
                isBlocked = false,
                blockingRuleId = null
            )
            dedupBodyHash = "sha256_body_hash"
            dedupMatchedBy = "CROSS_UNASSIGNED_AMOUNT_TIME"
            dedupAction = "ENRICH_EXISTING"
            dedupCandidates.add(
                DedupCandidateLog(
                    txId = 42L,
                    accountId = 1L,
                    amountPaise = 499485L,
                    timestamp = 1766649820000L,
                    diffSeconds = 180L,
                    type = "INCOME",
                    merchant = "Pratosh R",
                    ref = "666113532290",
                    matchDecision = "MATCHED_CROSS_UNASSIGNED"
                )
            )
            transactionId = 42L
            result = "ENRICHED"
        }

        val entry = builder.build(stage = "ENRICHED", summary = "Matched existing #42")
        val jsonLine = entry.toJsonLine()
        assertTrue(!jsonLine.contains("\n"))

        val parsed = IngestionLogEntry.fromJsonLine(jsonLine)
        assertNotNull(parsed)
        parsed!!

        assertEquals(entry.id, parsed.id)
        assertEquals(DetailedIngestionLog.SOURCE_GMAIL_NOTIFICATION, parsed.source)
        assertEquals("ENRICHED", parsed.stage)
        assertEquals("Matched existing #42", parsed.summary)
        assertEquals(42L, parsed.transactionId)
        assertEquals("ENRICHED", parsed.result)
        assertNull(parsed.error)

        assertEquals("com.google.android.gm", parsed.notificationMeta?.packageName)
        assertEquals("alert_tag", parsed.notificationMeta?.tag)
        assertEquals(true, parsed.notificationMeta?.hasChildNotificationsInGroup)
        assertEquals("Burgundy Alerts - Axis Bank", parsed.rawExtras?.get("title"))
        assertEquals("Full body with newline\nand footer", parsed.rawMessage?.body)
        assertEquals("Axis Bank", parsed.classification?.detectedBank)
        assertEquals(2, parsed.classification?.customSendersCount)
        assertEquals(499485L, parsed.extraction?.amountPaise)
        assertNull(parsed.extraction?.reference)
        assertEquals(0.92f, parsed.extraction?.confidence ?: 0f, 0.0001f)
        assertEquals("Axis Bank ••2003", parsed.resolution?.accountDisplayName)
        assertEquals("CROSS_UNASSIGNED_AMOUNT_TIME", parsed.dedup?.matchedBy)
        assertEquals(1, parsed.dedup?.candidatesChecked?.size)
        assertEquals(42L, parsed.dedup?.candidatesChecked?.get(0)?.txId)
        assertEquals("666113532290", parsed.dedup?.candidatesChecked?.get(0)?.ref)
        assertEquals(180L, parsed.dedup?.candidatesChecked?.get(0)?.diffSeconds)
    }

    @Test
    fun fromJsonLineReturnsNullForHeaderBlankOrMalformedLines() {
        assertNull(IngestionLogEntry.fromJsonLine(""))
        assertNull(IngestionLogEntry.fromJsonLine("   "))
        assertNull(IngestionLogEntry.fromJsonLine("# HEADER {\"app\":\"CampusFold\"}"))
        assertNull(IngestionLogEntry.fromJsonLine("{not valid json"))
    }

    @Test
    fun trimLinesEnforcesMaxEntriesKeepingNewest() {
        val lines = (1..10).map { """{"id":"$it","msg":"entry-$it"}""" }
        val trimmed = DetailedIngestionLog.trimLines(lines, maxEntries = 4, maxBytes = 100_000L)
        assertEquals(4, trimmed.size)
        assertEquals(lines.takeLast(4), trimmed)
    }

    @Test
    fun trimLinesEnforcesMaxBytesCountingUtf8AndNewlines() {
        // Each line uses multibyte rupee symbols to ensure UTF-8 byte counting (not char length)
        val lineA = """{"msg":"₹₹₹₹₹-A"}"""
        val lineB = """{"msg":"₹₹₹₹₹-B"}"""
        val lineC = """{"msg":"₹₹₹₹₹-C"}"""
        val bytesPerLine = (lineA.toByteArray(StandardCharsets.UTF_8).size + 1).toLong()

        val trimmed = DetailedIngestionLog.trimLines(
            lines = listOf(lineA, lineB, lineC),
            maxEntries = 10,
            maxBytes = bytesPerLine * 2L
        )
        assertEquals(listOf(lineB, lineC), trimmed)
        val actualBytes = trimmed.sumOf { (it.toByteArray(StandardCharsets.UTF_8).size + 1).toLong() }
        assertTrue(actualBytes <= bytesPerLine * 2L)
    }

    @Test
    fun trimLinesReturnsEmptyWhenSingleLineExceedsMaxBytes() {
        val bigLine = """{"body":"${"x".repeat(200)}"}"""
        val trimmed = DetailedIngestionLog.trimLines(listOf(bigLine), maxEntries = 5, maxBytes = 50L)
        assertTrue(trimmed.isEmpty())
    }

    @Test
    fun formatExportHeaderProducesValidMetadataLine() {
        val header = DetailedIngestionLog.formatExportHeader(
            appVersion = "2.2.1",
            device = "Google Pixel 9",
            androidRelease = "15",
            sdkInt = 35,
            entryCount = 27,
            exportedAtIso = "2026-12-25T14:50:00+05:30"
        )
        assertTrue(header.startsWith("# HEADER "))
        val json = JSONObject(header.removePrefix("# HEADER ").trim())
        assertEquals("CampusFold", json.getString("app"))
        assertEquals("2.2.1", json.getString("appVersion"))
        assertEquals("Google Pixel 9", json.getString("device"))
        assertEquals("15", json.getString("androidRelease"))
        assertEquals(35, json.getInt("sdkInt"))
        assertEquals(27, json.getInt("entryCount"))
        assertEquals("2026-12-25T14:50:00+05:30", json.getString("exportedAt"))
        assertEquals("jsonl", json.getString("format"))
    }

    @Test
    fun roundTripsStackTraceAndMetadata() {
        val trace = "java.lang.IllegalStateException: Boom\n\tat com.campusfold.tracker.Test.run(Test.kt:12)"
        val entry = IngestionTraceBuilder(DetailedIngestionLog.SOURCE_WORKER).apply {
            error = "IllegalStateException: Boom"
            stackTrace = trace
            metadata["step"] = "SMS_QUERY"
            metadata["errorType"] = "IllegalStateException"
            metadata["cursorRowCount"] = "0"
            result = "ERROR"
        }.build(stage = "ERROR", summary = "[SMS_QUERY] IllegalStateException: Boom")

        val parsed = IngestionLogEntry.fromJsonLine(entry.toJsonLine())
        assertNotNull(parsed)
        parsed!!
        assertEquals(trace, parsed.stackTrace)
        assertEquals("SMS_QUERY", parsed.metadata?.get("step"))
        assertEquals("IllegalStateException", parsed.metadata?.get("errorType"))
        assertEquals("0", parsed.metadata?.get("cursorRowCount"))
    }

    @Test
    fun parsesLegacyJsonLineWithoutStackTraceOrMetadata() {
        val legacyLine = """{"id":"old-1","timestamp":1766650000000,"isoTime":"2026-12-25T14:50:00+05:30","source":"SMS_SCAN","stage":"IMPORTED","summary":"Old entry","transactionId":99,"result":"IMPORTED"}"""
        val parsed = IngestionLogEntry.fromJsonLine(legacyLine)
        assertNotNull(parsed)
        parsed!!
        assertEquals("old-1", parsed.id)
        assertEquals(99L, parsed.transactionId)
        assertNull(parsed.stackTrace)
        assertNull(parsed.metadata)
    }

    @Test
    fun truncateStackTraceCapsAtMaxCharsAndAppendsMarker() {
        val huge = "x".repeat(DetailedIngestionLog.MAX_STACK_TRACE_CHARS + 500)
        val truncated = DetailedIngestionLog.truncateStackTrace(huge)
        assertTrue(truncated.length <= DetailedIngestionLog.MAX_STACK_TRACE_CHARS)
        assertTrue(truncated.contains("truncated"))

        val short = "small trace"
        assertEquals(short, DetailedIngestionLog.truncateStackTrace(short))
    }

    @Test
    fun enrichedExportHeaderIncludesPermissionAndListenerSnapshot() {
        val header = DetailedIngestionLog.formatExportHeader(
            appVersion = "2.3.1",
            device = "Google Pixel 9",
            androidRelease = "15",
            sdkInt = 35,
            entryCount = 12,
            exportedAtIso = "2026-12-25T15:45:00+05:30",
            readSmsGranted = true,
            receiveSmsGranted = true,
            postNotificationsGranted = false,
            notifListenerEnabled = true,
            notifListenerConnected = false,
            detailedLoggingEnabled = true
        )
        val json = JSONObject(header.removePrefix("# HEADER ").trim())
        assertEquals("2.3.1", json.getString("appVersion"))
        assertEquals(true, json.getBoolean("readSmsGranted"))
        assertEquals(true, json.getBoolean("receiveSmsGranted"))
        assertEquals(false, json.getBoolean("postNotificationsGranted"))
        assertEquals(true, json.getBoolean("notifListenerEnabled"))
        assertEquals(false, json.getBoolean("notifListenerConnected"))
        assertEquals(true, json.getBoolean("detailedLoggingEnabled"))
    }

    private class FakeFilesContext(private val rootDir: File) : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = rootDir
    }

    @Test
    fun detailedDebugLoggingIsOffByDefaultAndDoesNotPersistWhenUnset(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("dil_default_off").toFile()
        try {
            val ctx = FakeFilesContext(tempDir)
            DetailedIngestionLog.clear(ctx)
            val prefs = AppPreferences(ctx)

            assertFalse(prefs.isDetailedDebugLoggingEnabledSync())
            assertFalse(prefs.detailedDebugLoggingEnabled.first())

            val entry = IngestionTraceBuilder(DetailedIngestionLog.SOURCE_SMS_REALTIME).apply {
                rawMessage = RawMessageLog(
                    sender = "AX-AXISBK",
                    body = "INR 500.00 debited from A/c XX2003",
                    timestamp = 1766650000000L
                )
            }.build(stage = "IMPORTED", summary = "Imported")

            DetailedIngestionLog.record(ctx, entry)

            val stats = DetailedIngestionLog.getLogStats(ctx)
            assertEquals(0, stats.entryCount)
            assertFalse(DetailedIngestionLog.logFile(ctx).exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun redactEntryHashesAndStripsRawPayloadsByDefault() {
        val entry = IngestionTraceBuilder(DetailedIngestionLog.SOURCE_STATEMENT_IMPORT).apply {
            rawExtras = linkedMapOf("bigText" to "INR 1,234.50 debited from XX2003 at Swiggy")
            rawMessage = RawMessageLog(
                sender = "Burgundy Alerts",
                subject = "Debit alert",
                body = "Sensitive raw SMS body with account XX2003 and ref 123456789012",
                timestamp = 1766650000000L
            )
            metadata["pdfTextSnippet"] = "Raw PDF snippet containing balance INR 50,000.00"
            metadata["step"] = "PDF_EXTRACT"
        }.build(stage = "IMPORTED", summary = "Statement imported")

        val redacted = DetailedIngestionLogCodec.redactEntry(entry, includeRawPayloads = false)
        assertTrue(redacted.rawMessage!!.body.startsWith("[sha256:"))
        assertFalse(redacted.rawMessage!!.body.contains("XX2003"))
        assertTrue(redacted.rawExtras!!["bigText"]!!.startsWith("[sha256:"))
        assertFalse(redacted.rawExtras!!["bigText"]!!.contains("1,234.50"))
        assertTrue(redacted.metadata!!["pdfTextSnippet"]!!.startsWith("[sha256:"))
        assertFalse(redacted.metadata!!["pdfTextSnippet"]!!.contains("50,000.00"))
        assertEquals("PDF_EXTRACT", redacted.metadata!!["step"])

        val unredacted = DetailedIngestionLogCodec.redactEntry(entry, includeRawPayloads = true)
        assertEquals(entry.rawMessage!!.body, unredacted.rawMessage!!.body)
        assertEquals(entry.rawExtras!!["bigText"], unredacted.rawExtras!!["bigText"])
        assertEquals(entry.metadata!!["pdfTextSnippet"], unredacted.metadata!!["pdfTextSnippet"])
    }

    @Test
    fun twentyFourHourExpiryDisablesLoggingAndClearsLogFile(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("dil_expiry").toFile()
        try {
            val ctx = FakeFilesContext(tempDir)
            DetailedIngestionLog.clear(ctx)
            val prefs = AppPreferences(ctx)

            prefs.setDetailedDebugLoggingEnabled(true)
            assertTrue(prefs.isDetailedDebugLoggingEnabledSync())
            val expiresAt = prefs.getDetailedDebugLoggingExpiresAtSync()
            assertTrue(expiresAt > System.currentTimeMillis())

            val entry = IngestionTraceBuilder(DetailedIngestionLog.SOURCE_SMS_SCAN).apply {
                rawMessage = RawMessageLog(sender = "HDFCBK", body = "Rs. 999 spent at Amazon")
            }.build(stage = "IMPORTED", summary = "Amazon spend")

            DetailedIngestionLog.record(ctx, entry)
            assertEquals(1, DetailedIngestionLog.getLogStats(ctx).entryCount)
            assertTrue(DetailedIngestionLog.logFile(ctx).exists())

            // Simulate 24h TTL expiration
            ctx.dataStore.edit { mutable ->
                mutable[longPreferencesKey("detailed_debug_logging_expires_at")] = System.currentTimeMillis() - 5_000L
            }

            assertFalse(prefs.isDetailedDebugLoggingEnabledSync())
            assertEquals(0L, prefs.getDetailedDebugLoggingExpiresAtSync())
            assertFalse(DetailedIngestionLog.logFile(ctx).exists())
            assertEquals(0, DetailedIngestionLog.getLogStats(ctx).entryCount)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun scrubPiiAndBuildShareableReportMaskLegacyUnredactedEntries(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("dil_legacy_scrub").toFile()
        try {
            val ctx = FakeFilesContext(tempDir)
            DetailedIngestionLog.clear(ctx)

            val scrubbed = DetailedIngestionLog.scrubPii(
                "Paid Rs. 1,499.50 from A/c no. XX2003 to alice@okaxis ref 987654321012; notify bob@gmail.com"
            )
            assertFalse(scrubbed.contains("1,499.50"))
            assertFalse(scrubbed.contains("XX2003"))
            assertFalse(scrubbed.contains("alice@okaxis"))
            assertFalse(scrubbed.contains("987654321012"))
            assertFalse(scrubbed.contains("bob@gmail.com"))
            assertTrue(scrubbed.contains("[REDACTED_AMOUNT]"))
            assertTrue(scrubbed.contains("[REDACTED_UPI]"))
            assertTrue(scrubbed.contains("[REDACTED_EMAIL]"))
            assertTrue(scrubbed.contains("[REDACTED_NUM]"))

            // Simulate legacy v2.4.0 unredacted log entry persisted directly on disk
            val legacyEntry = IngestionTraceBuilder(DetailedIngestionLog.SOURCE_GMAIL_NOTIFICATION).apply {
                rawExtras = linkedMapOf("bigText" to "Secret email body Rs. 4,500.00")
                rawMessage = RawMessageLog(
                    sender = "alerts@axisbank.com",
                    subject = "INR 4,500.00 debited from A/c XX2003",
                    body = "Full raw body Rs. 4,500.00 to charlie@okicici RRN 666113532290",
                    timestamp = 1766650000000L
                )
                extraction = ExtractionLog(
                    resultType = "Transaction",
                    amountPaise = 450000L,
                    accountLast4 = "2003",
                    merchantRaw = "charlie@okicici",
                    reference = "666113532290"
                )
                resolution = ResolutionLog(
                    accountId = 1L,
                    accountDisplayName = "Axis ••2003",
                    accountLast4 = "2003",
                    vendorDisplayName = "charlie@okicici"
                )
                dedupCandidates.add(
                    DedupCandidateLog(
                        txId = 7L,
                        amountPaise = 450000L,
                        merchant = "charlie@okicici",
                        ref = "666113532290",
                        matchDecision = "EXACT"
                    )
                )
                metadata["pdfTextSnippet"] = "Sensitive PDF dump 4,500.00"
            }.build(
                stage = "IMPORTED",
                summary = "Debited ₹4,500.00 from A/c XX2003 to charlie@okicici"
            )

            val file = DetailedIngestionLog.logFile(ctx)
            file.parentFile?.mkdirs()
            file.writeText(legacyEntry.toJsonLine() + "\n", StandardCharsets.UTF_8)

            val report = DetailedIngestionLog.buildShareableReport(ctx)
            assertFalse(report.contains("Full raw body"))
            assertFalse(report.contains("Secret email body"))
            assertFalse(report.contains("Sensitive PDF dump"))
            assertFalse(report.contains("alerts@axisbank.com"))
            assertFalse(report.contains("charlie@okicici"))
            assertFalse(report.contains("666113532290"))
            assertFalse(report.contains("2003"))
            assertFalse(report.contains("450000"))
            assertFalse(report.contains("4,500.00"))
            assertTrue(report.contains("[sha256:"))
            assertTrue(report.contains("[REDACTED_"))
            assertTrue(report.contains("XXXX"))
        } finally {
            DetailedIngestionLog.clear(FakeFilesContext(tempDir))
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun scrubPiiMasksCardEndingDigitsAndRefNumber() {
        val scrubbed = DetailedIngestionLogCodec.scrubPii(
            "INR 500.50 debited from card ending in 9876 ref no: ABC123456"
        )
        assertFalse("Card last 4 digits must be masked", scrubbed.contains("9876"))
        assertFalse("Amount must be masked", scrubbed.contains("500.50"))
        assertFalse("Reference number must be masked", scrubbed.contains("ABC123456"))
    }
}
