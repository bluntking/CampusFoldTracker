package com.campusfold.tracker.data.ingest

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteException
import android.provider.Telephony
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.campusfold.tracker.CampusFoldApplication
import com.campusfold.tracker.ai.AiFallbackService
import com.campusfold.tracker.data.AppDatabase
import com.campusfold.tracker.data.RoomTransactionRunner
import com.campusfold.tracker.data.TransactionRepository
import com.campusfold.tracker.data.entity.ScanHistoryEntity
import com.campusfold.tracker.data.pref.AppPreferences
import com.campusfold.tracker.data.resolver.DefaultEntityResolver
import com.campusfold.tracker.parser.model.MessageSource
import com.campusfold.tracker.parser.model.RawMessage
import com.campusfold.tracker.util.DetailedIngestionLog
import com.campusfold.tracker.util.IngestionLogEntry
import com.campusfold.tracker.worker.SmsScanWorker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

data class ScanResult(
    val totalRead: Int,
    val importedCount: Int,
    val skippedDuplicates: Int,
    val latestCreditLimit: Double?,
    val unparsedCount: Int = 0,
    val ignoredCount: Int = 0,
    val rowErrorCount: Int = 0,
    val status: String = "COMPLETED", // COMPLETED | PERMISSION_DENIED | CURSOR_NULL | CANCELLED | ERROR
    val errorStep: String? = null,
    val errorType: String? = null,
    val errorMessage: String? = null
)

object InboxSmsScanner {

    private const val TAG = "InboxSmsScanner"
    private const val MAX_NOISY_SCAN_LOGS = 50
    private const val MAX_ROW_ERROR_LOGS = 20
    private const val MAX_ERROR_MESSAGE_CHARS = 500

    private val SMS_PROJECTION = arrayOf(
        Telephony.Sms._ID,
        Telephony.Sms.ADDRESS,
        Telephony.Sms.DATE,
        Telephony.Sms.BODY,
        Telephony.Sms.TYPE
    )

    /**
     * Enqueues an asynchronous SMS scan via WorkManager.
     */
    fun enqueueSmsScanWorker(
        context: Context,
        startDateMillis: Long,
        endDateMillis: Long = System.currentTimeMillis(),
        forceRescan: Boolean = false,
        scope: CoroutineScope? = null
    ): UUID {
        val workRequest = OneTimeWorkRequestBuilder<SmsScanWorker>()
            .setInputData(
                workDataOf(
                    SmsScanWorker.KEY_START_DATE to startDateMillis,
                    SmsScanWorker.KEY_END_DATE to endDateMillis,
                    SmsScanWorker.KEY_FORCE_RESCAN to forceRescan
                )
            )
            .addTag(SmsScanWorker.TAG)
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            "sms_inbox_scan",
            ExistingWorkPolicy.REPLACE,
            workRequest
        )
        val appContext = context.applicationContext ?: context
        val workId = workRequest.id.toString()
        val targetScope = scope ?: (appContext as? CampusFoldApplication)?.applicationScope
        targetScope?.launch {
            runCatching {
                DetailedIngestionLog.recordLifecycle(
                    context = appContext,
                    source = DetailedIngestionLog.SOURCE_WORKER,
                    stage = "SMS_SCAN_ENQUEUED",
                    summary = "Enqueued SMS scan (forceRescan=$forceRescan)",
                    metadata = mapOf(
                        "workId" to workId,
                        "startDate" to startDateMillis.toString(),
                        "endDate" to endDateMillis.toString(),
                        "forceRescan" to forceRescan.toString()
                    )
                )
            }
        }
        return workRequest.id
    }

    /**
     * Enqueues a targeted background SMS scan for a real-time fallback without replacing
     * an active full inbox scan ("sms_inbox_scan").
     */
    fun enqueueRealtimeFallbackWorker(
        context: Context,
        startDateMillis: Long,
        endDateMillis: Long
    ): UUID {
        val workRequest = OneTimeWorkRequestBuilder<SmsScanWorker>()
            .setInputData(
                workDataOf(
                    SmsScanWorker.KEY_START_DATE to startDateMillis,
                    SmsScanWorker.KEY_END_DATE to endDateMillis
                )
            )
            .addTag(SmsScanWorker.TAG)
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            "sms_realtime_fallback",
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            workRequest
        )
        return workRequest.id
    }

    /**
     * Single hardened deep module for SMS inbox scanning — used both directly in-process
     * by [com.campusfold.tracker.ui.TransactionViewModel] and by [SmsScanWorker].
     */
    suspend fun scanInboxFromDate(
        context: Context,
        repository: TransactionRepository,
        startDateMillis: Long,
        endDateMillis: Long = System.currentTimeMillis(),
        maxMessages: Int = 10_000,
        pageSize: Int = 100,
        forceRescan: Boolean = false,
        traceSource: String = DetailedIngestionLog.SOURCE_SMS_SCAN,
        isStopped: () -> Boolean = { false },
        onProgress: (suspend (read: Int, added: Int, dupes: Int, unparsed: Int, ignored: Int) -> Unit)? = null
    ): ScanResult = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext ?: context
        val startedAtMs = System.currentTimeMillis()
        val effectivePageSize = pageSize.coerceAtLeast(1)
        var currentStep = "INIT"

        var totalRead = 0
        var importedCount = 0
        var skippedDuplicates = 0
        var unparsedCount = 0
        var ignoredCount = 0
        var rowErrors = 0
        var rowErrorLogsEmitted = 0
        var noisyLogsEmitted = 0
        val highestDetectedLimit: Double? = null

        var lastSmsId: Long? = null
        var lastSmsTimestamp: Long? = null
        var lastSender: String? = null

        var db: AppDatabase? = null
        var scanHistoryId: Long? = null

        try {
            currentStep = "PERMISSION_CHECK"
            val readSmsGranted = ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.READ_SMS
            ) == PackageManager.PERMISSION_GRANTED

            DetailedIngestionLog.recordLifecycle(
                context = appContext,
                source = traceSource,
                stage = "STARTED",
                summary = "SMS scan started (forceRescan=$forceRescan, pageSize=$effectivePageSize)",
                metadata = mapOf(
                    "startDate" to startDateMillis.toString(),
                    "endDate" to endDateMillis.toString(),
                    "forceRescan" to forceRescan.toString(),
                    "pageSize" to effectivePageSize.toString(),
                    "maxMessages" to maxMessages.toString(),
                    "readSmsGranted" to readSmsGranted.toString()
                )
            )

            if (!readSmsGranted) {
                Log.w(TAG, "READ_SMS permission not granted. Aborting scan.")
                DetailedIngestionLog.recordLifecycle(
                    context = appContext,
                    source = traceSource,
                    stage = "PERMISSION_DENIED",
                    summary = "READ_SMS permission not granted"
                )
                return@withContext ScanResult(
                    totalRead = 0,
                    importedCount = 0,
                    skippedDuplicates = 0,
                    latestCreditLimit = null,
                    status = "PERMISSION_DENIED"
                )
            }

            currentStep = "DB_INIT"
            val container = CampusFoldApplication.containerOrNull(appContext)
            val database = container?.database ?: AppDatabase.getDatabase(appContext)
            db = database
            val prefs = container?.preferences ?: AppPreferences(appContext)
            val ingestor = container?.messageIngestor ?: run {
                val aiService = runCatching {
                    AiFallbackService(database.aiCacheDao(), prefs)
                }.getOrNull()
                val resolver = DefaultEntityResolver(
                    accountDao = database.accountDao(),
                    accountAliasDao = database.accountAliasDao(),
                    vendorDao = database.vendorDao(),
                    categoryDao = database.categoryDao(),
                    ruleDao = database.ruleDao(),
                    reviewItemDao = database.reviewItemDao(),
                    fallbackAdvisor = aiService,
                    appPreferences = prefs
                )
                MessageIngestor(
                    db = database,
                    entityResolver = resolver,
                    repository = repository,
                    context = appContext,
                    appPreferences = prefs,
                    aiFallbackService = aiService,
                    transactionRunner = RoomTransactionRunner(database)
                )
            }

            currentStep = "SCAN_HISTORY_INSERT"
            scanHistoryId = runCatching {
                database.scanHistoryDao().insertScanHistory(
                    ScanHistoryEntity(
                        source = "SMS",
                        startedAt = startedAtMs
                    )
                )
            }.onFailure { err ->
                Log.w(TAG, "Non-fatal: failed to insert scan history row", err)
                DetailedIngestionLog.recordError(
                    context = appContext,
                    source = traceSource,
                    step = currentStep,
                    throwable = err,
                    summary = "Non-fatal scan history insert failure"
                )
            }.getOrNull()

            val scanTraceCallback: suspend (RawMessage, IngestionLogEntry) -> Unit = { _, entry ->
                val isImportant = entry.stage == "IMPORTED" ||
                    entry.stage == "ENRICHED" ||
                    entry.stage == "UNPARSED" ||
                    entry.stage == "ERROR"
                if (isImportant || noisyLogsEmitted < MAX_NOISY_SCAN_LOGS) {
                    if (!isImportant) noisyLogsEmitted++
                    DetailedIngestionLog.record(appContext, entry)
                }
            }

            val selection = "${Telephony.Sms.TYPE} = ? AND ${Telephony.Sms.DATE} >= ? AND ${Telephony.Sms.DATE} <= ?"
            val selectionArgs = arrayOf(
                Telephony.Sms.MESSAGE_TYPE_INBOX.toString(),
                startDateMillis.toString(),
                endDateMillis.toString()
            )
            val primarySortOrder = "${Telephony.Sms.DATE} ASC, ${Telephony.Sms._ID} ASC"
            val fallbackSortOrder = "${Telephony.Sms.DATE} ASC"
            var sortOrderUsed = "DATE_ID_ASC"

            currentStep = "SMS_QUERY"
            val cursor = try {
                appContext.contentResolver.query(
                    Telephony.Sms.CONTENT_URI,
                    SMS_PROJECTION,
                    selection,
                    selectionArgs,
                    primarySortOrder
                )
            } catch (e: Exception) {
                if (e is IllegalArgumentException || e is SQLiteException) {
                    Log.w(TAG, "Compound sortOrder unsupported; retrying with '$fallbackSortOrder'", e)
                    currentStep = "SMS_QUERY_FALLBACK"
                    sortOrderUsed = "DATE_ASC"
                    try {
                        appContext.contentResolver.query(
                            Telephony.Sms.CONTENT_URI,
                            SMS_PROJECTION,
                            selection,
                            selectionArgs,
                            fallbackSortOrder
                        )
                    } catch (e2: Exception) {
                        if (e2 is IllegalArgumentException || e2 is SQLiteException) {
                            Log.w(TAG, "Single sortOrder unsupported; retrying with sortOrder=null", e2)
                            currentStep = "SMS_QUERY_NO_SORT"
                            sortOrderUsed = "NONE"
                            appContext.contentResolver.query(
                                Telephony.Sms.CONTENT_URI,
                                SMS_PROJECTION,
                                selection,
                                selectionArgs,
                                null
                            )
                        } else {
                            throw e2
                        }
                    }
                } else {
                    throw e
                }
            }

            if (cursor == null) {
                Log.w(TAG, "ContentResolver returned null cursor for SMS inbox query.")
                DetailedIngestionLog.recordLifecycle(
                    context = appContext,
                    source = traceSource,
                    stage = "CURSOR_NULL",
                    summary = "ContentResolver returned null cursor",
                    metadata = mapOf(
                        "sortOrderUsed" to sortOrderUsed,
                        "startDate" to startDateMillis.toString(),
                        "endDate" to endDateMillis.toString()
                    )
                )
                updateScanHistorySafely(
                    appContext, database, scanHistoryId, traceSource,
                    totalRead, importedCount, skippedDuplicates, unparsedCount
                )
                return@withContext ScanResult(
                    totalRead = totalRead,
                    importedCount = importedCount,
                    skippedDuplicates = skippedDuplicates,
                    latestCreditLimit = highestDetectedLimit,
                    unparsedCount = unparsedCount,
                    ignoredCount = ignoredCount,
                    rowErrorCount = rowErrors,
                    status = "CURSOR_NULL"
                )
            }

            cursor.use { c ->
                val cursorCount = runCatching { c.count }.getOrDefault(-1)
                val columnNames = runCatching { c.columnNames?.joinToString(",").orEmpty() }.getOrDefault("")
                DetailedIngestionLog.recordLifecycle(
                    context = appContext,
                    source = traceSource,
                    stage = "QUERY_DONE",
                    summary = "SMS cursor opened ($cursorCount rows, sort=$sortOrderUsed)",
                    metadata = mapOf(
                        "sortOrderUsed" to sortOrderUsed,
                        "cursorRowCount" to cursorCount.toString(),
                        "columnNames" to columnNames
                    )
                )

                val idIdx = c.getColumnIndex(Telephony.Sms._ID)
                val addressIdx = c.getColumnIndex(Telephony.Sms.ADDRESS)
                val dateIdx = c.getColumnIndex(Telephony.Sms.DATE)
                val bodyIdx = c.getColumnIndex(Telephony.Sms.BODY)
                val rawBatch = mutableListOf<RawMessage>()

                suspend fun flushBatch() {
                    if (rawBatch.isEmpty()) return
                    currentStep = "INGEST_BATCH"
                    val batchResults = ingestor.ingestBatch(
                        rawBatch,
                        forceRescan = forceRescan,
                        onTrace = scanTraceCallback,
                        traceSource = traceSource
                    )
                    for (res in batchResults) {
                        when (res) {
                            is IngestResult.Imported -> importedCount++
                            is IngestResult.Enriched,
                            is IngestResult.SkippedAlreadyProcessed -> skippedDuplicates++
                            is IngestResult.Unparsed -> unparsedCount++
                            is IngestResult.Ignored -> ignoredCount++
                            is IngestResult.BalanceUpdated -> {}
                        }
                    }
                    rawBatch.clear()
                    if (onProgress != null) {
                        runCatching {
                            onProgress(totalRead, importedCount, skippedDuplicates, unparsedCount, ignoredCount)
                        }.onFailure { err ->
                            Log.w(TAG, "Non-fatal onProgress callback failure", err)
                        }
                    }
                }

                currentStep = "CURSOR_READ"
                while (c.moveToNext() && totalRead < maxMessages && !isStopped()) {
                    currentStep = "CURSOR_READ"
                    try {
                        val id = if (idIdx != -1) c.getLong(idIdx) else -1L
                        val address = if (addressIdx != -1) c.getString(addressIdx) ?: "" else ""
                        val date = if (dateIdx != -1) c.getLong(dateIdx) else System.currentTimeMillis()
                        val body = if (bodyIdx != -1) c.getString(bodyIdx) ?: "" else ""

                        lastSmsId = id
                        lastSmsTimestamp = date
                        lastSender = address

                        if (body.isNotBlank()) {
                            rawBatch.add(
                                RawMessage(
                                    source = MessageSource.SMS,
                                    sender = address,
                                    body = body,
                                    timestamp = date,
                                    sourceId = if (id >= 0L) id.toString() else null
                                )
                            )
                            totalRead++
                        }
                    } catch (rowEx: Exception) {
                        rowErrors++
                        Log.w(TAG, "Skipping malformed SMS cursor row (errors=$rowErrors)", rowEx)
                        if (rowErrorLogsEmitted < MAX_ROW_ERROR_LOGS) {
                            rowErrorLogsEmitted++
                            DetailedIngestionLog.recordError(
                                context = appContext,
                                source = traceSource,
                                step = "ROW_READ_ERROR",
                                throwable = rowEx,
                                summary = "Skipped malformed SMS cursor row #$rowErrors",
                                metadata = mapOf(
                                    "lastSmsId" to (lastSmsId?.toString() ?: ""),
                                    "lastSmsTimestamp" to (lastSmsTimestamp?.toString() ?: ""),
                                    "lastSender" to lastSender.orEmpty()
                                )
                            )
                        }
                        continue
                    }

                    if (rawBatch.size >= effectivePageSize) {
                        flushBatch()
                    }
                }

                if (rawBatch.isNotEmpty() && !isStopped()) {
                    flushBatch()
                }
            }

            currentStep = "SCAN_HISTORY_UPDATE"
            updateScanHistorySafely(
                appContext, database, scanHistoryId, traceSource,
                totalRead, importedCount, skippedDuplicates, unparsedCount
            )

            val durationMs = System.currentTimeMillis() - startedAtMs
            if (isStopped()) {
                DetailedIngestionLog.recordLifecycle(
                    context = appContext,
                    source = traceSource,
                    stage = "CANCELLED",
                    summary = "SMS scan stopped ($totalRead read, $importedCount added)",
                    metadata = mapOf(
                        "read" to totalRead.toString(),
                        "added" to importedCount.toString(),
                        "duplicates" to skippedDuplicates.toString(),
                        "unparsed" to unparsedCount.toString(),
                        "ignored" to ignoredCount.toString(),
                        "rowErrors" to rowErrors.toString(),
                        "durationMs" to durationMs.toString()
                    )
                )
                return@withContext ScanResult(
                    totalRead = totalRead,
                    importedCount = importedCount,
                    skippedDuplicates = skippedDuplicates,
                    latestCreditLimit = highestDetectedLimit,
                    unparsedCount = unparsedCount,
                    ignoredCount = ignoredCount,
                    rowErrorCount = rowErrors,
                    status = "CANCELLED"
                )
            }

            currentStep = "PREFS_UPDATE"
            runCatching { prefs.setLastSmsSyncTimestamp(endDateMillis) }
                .onFailure { err ->
                    Log.w(TAG, "Non-fatal: failed to update lastSmsSyncTimestamp", err)
                    DetailedIngestionLog.recordError(
                        context = appContext,
                        source = traceSource,
                        step = currentStep,
                        throwable = err,
                        summary = "Non-fatal prefs timestamp update failure"
                    )
                }

            currentStep = "AUTO_MERGE"
            runCatching { repository.runAutoMergePass() }
                .onFailure { err ->
                    Log.w(TAG, "Non-fatal: runAutoMergePass failed after SMS scan", err)
                    DetailedIngestionLog.recordError(
                        context = appContext,
                        source = traceSource,
                        step = currentStep,
                        throwable = err,
                        summary = "Non-fatal auto-merge pass failure"
                    )
                }

            DetailedIngestionLog.recordLifecycle(
                context = appContext,
                source = traceSource,
                stage = "COMPLETED",
                summary = "SMS scan complete: $totalRead read, $importedCount added, $skippedDuplicates dupes, $unparsedCount unparsed",
                metadata = mapOf(
                    "read" to totalRead.toString(),
                    "added" to importedCount.toString(),
                    "duplicates" to skippedDuplicates.toString(),
                    "unparsed" to unparsedCount.toString(),
                    "ignored" to ignoredCount.toString(),
                    "rowErrors" to rowErrors.toString(),
                    "durationMs" to durationMs.toString()
                )
            )

            ScanResult(
                totalRead = totalRead,
                importedCount = importedCount,
                skippedDuplicates = skippedDuplicates,
                latestCreditLimit = highestDetectedLimit,
                unparsedCount = unparsedCount,
                ignoredCount = ignoredCount,
                rowErrorCount = rowErrors,
                status = "COMPLETED"
            )
        } catch (ce: CancellationException) {
            DetailedIngestionLog.recordLifecycle(
                context = appContext,
                source = traceSource,
                stage = "CANCELLED",
                summary = "SMS scan cancelled at step $currentStep",
                metadata = mapOf(
                    "step" to currentStep,
                    "read" to totalRead.toString(),
                    "added" to importedCount.toString(),
                    "durationMs" to (System.currentTimeMillis() - startedAtMs).toString()
                )
            )
            throw ce
        } catch (t: Throwable) {
            val errorType = t.javaClass.simpleName.ifBlank { t.javaClass.name }
            val errorMsg = (t.localizedMessage ?: t.message ?: t.javaClass.name).take(MAX_ERROR_MESSAGE_CHARS)
            val durationMs = System.currentTimeMillis() - startedAtMs
            Log.e(TAG, "SMS Scan failed at step=$currentStep ($errorType): $errorMsg", t)

            DetailedIngestionLog.recordError(
                context = appContext,
                source = traceSource,
                step = currentStep,
                throwable = t,
                summary = "SMS scan failed [$currentStep]: $errorType — $errorMsg",
                metadata = mapOf(
                    "totalRead" to totalRead.toString(),
                    "totalAdded" to importedCount.toString(),
                    "totalDuplicates" to skippedDuplicates.toString(),
                    "totalUnparsed" to unparsedCount.toString(),
                    "rowErrors" to rowErrors.toString(),
                    "lastSmsId" to (lastSmsId?.toString() ?: ""),
                    "lastSmsTimestamp" to (lastSmsTimestamp?.toString() ?: ""),
                    "lastSender" to lastSender.orEmpty(),
                    "durationMs" to durationMs.toString()
                )
            )

            db?.let { database ->
                updateScanHistorySafely(
                    appContext, database, scanHistoryId, traceSource,
                    totalRead, importedCount, skippedDuplicates, unparsedCount
                )
            }

            ScanResult(
                totalRead = totalRead,
                importedCount = importedCount,
                skippedDuplicates = skippedDuplicates,
                latestCreditLimit = highestDetectedLimit,
                unparsedCount = unparsedCount,
                ignoredCount = ignoredCount,
                rowErrorCount = rowErrors,
                status = "ERROR",
                errorStep = currentStep,
                errorType = errorType,
                errorMessage = errorMsg
            )
        }
    }

    private suspend fun updateScanHistorySafely(
        appContext: Context,
        db: AppDatabase,
        scanHistoryId: Long?,
        traceSource: String,
        totalRead: Int,
        totalAdded: Int,
        totalDuplicates: Int,
        totalUnparsed: Int
    ) {
        val id = scanHistoryId ?: return
        runCatching {
            val scanRecord = db.scanHistoryDao().getScanHistoryById(id)
            if (scanRecord != null) {
                db.scanHistoryDao().updateScanHistory(
                    scanRecord.copy(
                        finishedAt = System.currentTimeMillis(),
                        read = totalRead,
                        added = totalAdded,
                        duplicatesSkipped = totalDuplicates,
                        sentToReview = totalUnparsed
                    )
                )
            }
        }.onFailure { err ->
            Log.w(TAG, "Non-fatal: failed to update scan history row #$id", err)
            DetailedIngestionLog.recordError(
                context = appContext,
                source = traceSource,
                step = "SCAN_HISTORY_UPDATE",
                throwable = err,
                summary = "Non-fatal scan history update failure"
            )
        }
    }
}
