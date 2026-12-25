package com.campusfold.tracker.worker

import android.content.Context
import android.database.sqlite.SQLiteException
import android.provider.Telephony
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.campusfold.tracker.data.AppDatabase
import com.campusfold.tracker.data.TransactionRepository
import com.campusfold.tracker.data.entity.ScanHistoryEntity
import com.campusfold.tracker.data.ingest.IngestResult
import com.campusfold.tracker.data.ingest.MessageIngestor
import com.campusfold.tracker.data.pref.AppPreferences
import com.campusfold.tracker.data.resolver.DefaultEntityResolver
import com.campusfold.tracker.parser.model.MessageSource
import com.campusfold.tracker.parser.model.RawMessage
import com.campusfold.tracker.util.DetailedIngestionLog
import com.campusfold.tracker.util.IngestionLogEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class SmsScanWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    companion object {
        const val TAG = "SmsScanWorker"
        const val KEY_START_DATE = "start_date"
        const val KEY_END_DATE = "end_date"
        const val KEY_PAGE_SIZE = "page_size"
        const val KEY_FORCE_RESCAN = "force_rescan"

        const val KEY_ERROR_MESSAGE = "error"
        const val KEY_ERROR_TYPE = "error_type"
        const val KEY_ERROR_STEP = "error_step"

        const val PROGRESS_READ = "progress_read"
        const val PROGRESS_ADDED = "progress_added"
        const val PROGRESS_DUPLICATES = "progress_duplicates"
        const val PROGRESS_UNPARSED = "progress_unparsed"
        const val PROGRESS_IGNORED = "progress_ignored"
        const val PROGRESS_STATUS = "progress_status"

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
         * Pure JVM-testable formatter for SMS scan worker failure outputs.
         * Never masks `errorType`, `errorStep`, or `errorMessage` into "Unknown error".
         */
        fun formatScanFailureMessage(
            status: String?,
            errorType: String?,
            errorStep: String?,
            errorMessage: String?
        ): String {
            return when (status) {
                "PERMISSION_DENIED" -> "READ_SMS permission denied. Grant SMS access in App Settings."
                "CURSOR_NULL" -> "Unable to read SMS inbox on this device."
                else -> {
                    val detailParts = listOfNotNull(
                        errorType?.trim()?.takeIf { it.isNotEmpty() },
                        errorMessage?.trim()?.takeIf { it.isNotEmpty() }
                    )
                    val cleanStep = errorStep?.trim()?.takeIf { it.isNotEmpty() }
                    when {
                        detailParts.isNotEmpty() || cleanStep != null -> {
                            val stepLabel = cleanStep ?: "UNKNOWN"
                            val details = if (detailParts.isNotEmpty()) {
                                detailParts.joinToString(" — ")
                            } else {
                                "Unknown error"
                            }
                            "SMS scan failed [$stepLabel]: $details"
                        }
                        !status.isNullOrBlank() && status != "ERROR" -> "SMS scan failed: $status"
                        else -> "SMS scan failed: Unknown error"
                    }
                }
            }
        }
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val appContext = applicationContext
        val startedAtMs = System.currentTimeMillis()
        var currentStep = "INIT"

        var totalRead = 0
        var totalAdded = 0
        var totalDuplicates = 0
        var totalUnparsed = 0
        var totalIgnored = 0
        var rowErrors = 0
        var rowErrorLogsEmitted = 0
        var noisyLogsEmitted = 0

        var lastSmsId: Long? = null
        var lastSmsTimestamp: Long? = null
        var lastSender: String? = null

        var db: AppDatabase? = null
        var scanHistoryId: Long? = null

        try {
            currentStep = "PERMISSION_CHECK"
            val startDate = inputData.getLong(KEY_START_DATE, 0L)
            val endDate = inputData.getLong(KEY_END_DATE, System.currentTimeMillis())
            val pageSize = inputData.getInt(KEY_PAGE_SIZE, 100).coerceAtLeast(1)
            val forceRescan = inputData.getBoolean(KEY_FORCE_RESCAN, false)

            val readSmsGranted = ContextCompat.checkSelfPermission(
                appContext,
                android.Manifest.permission.READ_SMS
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED

            DetailedIngestionLog.recordLifecycle(
                context = appContext,
                source = DetailedIngestionLog.SOURCE_WORKER,
                stage = "STARTED",
                summary = "SmsScanWorker started (forceRescan=$forceRescan, pageSize=$pageSize)",
                metadata = mapOf(
                    "startDate" to startDate.toString(),
                    "endDate" to endDate.toString(),
                    "forceRescan" to forceRescan.toString(),
                    "pageSize" to pageSize.toString(),
                    "readSmsGranted" to readSmsGranted.toString(),
                    "runAttemptCount" to runAttemptCount.toString()
                )
            )

            if (!readSmsGranted) {
                Log.w(TAG, "READ_SMS permission not granted. Aborting scan.")
                DetailedIngestionLog.recordLifecycle(
                    context = appContext,
                    source = DetailedIngestionLog.SOURCE_WORKER,
                    stage = "PERMISSION_DENIED",
                    summary = "READ_SMS permission not granted"
                )
                return@withContext Result.failure(
                    workDataOf(PROGRESS_STATUS to "PERMISSION_DENIED")
                )
            }

            currentStep = "DB_INIT"
            val database = AppDatabase.getDatabase(appContext)
            db = database
            val prefs = AppPreferences(appContext)
            val repo = TransactionRepository(database, prefs, appContext)
            val aiService = runCatching {
                com.campusfold.tracker.ai.AiFallbackService(database.aiCacheDao(), prefs)
            }.getOrNull()
            val resolver = DefaultEntityResolver(
                accountDao = database.accountDao(),
                accountAliasDao = database.accountAliasDao(),
                vendorDao = database.vendorDao(),
                categoryDao = database.categoryDao(),
                ruleDao = database.ruleDao(),
                reviewItemDao = database.reviewItemDao(),
                aiFallbackService = aiService,
                appPreferences = prefs
            )
            val ingestor = MessageIngestor(database, resolver, repo, appContext, prefs, aiService)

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
                    source = DetailedIngestionLog.SOURCE_WORKER,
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
                startDate.toString(),
                endDate.toString()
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
                    source = DetailedIngestionLog.SOURCE_WORKER,
                    stage = "CURSOR_NULL",
                    summary = "ContentResolver returned null cursor",
                    metadata = mapOf(
                        "sortOrderUsed" to sortOrderUsed,
                        "startDate" to startDate.toString(),
                        "endDate" to endDate.toString()
                    )
                )
                updateScanHistorySafely(
                    appContext, database, scanHistoryId,
                    totalRead, totalAdded, totalDuplicates, totalUnparsed
                )
                return@withContext Result.failure(
                    workDataOf(PROGRESS_STATUS to "CURSOR_NULL")
                )
            }

            cursor.use { c ->
                val cursorCount = runCatching { c.count }.getOrDefault(-1)
                val columnNames = runCatching { c.columnNames?.joinToString(",").orEmpty() }.getOrDefault("")
                DetailedIngestionLog.recordLifecycle(
                    context = appContext,
                    source = DetailedIngestionLog.SOURCE_WORKER,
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
                val rawMessages = mutableListOf<RawMessage>()

                suspend fun flushBatch() {
                    if (rawMessages.isEmpty()) return
                    currentStep = "INGEST_BATCH"
                    totalRead += rawMessages.size
                    val ingestResults = ingestor.ingestBatch(
                        rawMessages,
                        forceRescan = forceRescan,
                        onTrace = scanTraceCallback,
                        traceSource = DetailedIngestionLog.SOURCE_SMS_SCAN
                    )
                    for (res in ingestResults) {
                        when (res) {
                            is IngestResult.Imported -> totalAdded++
                            is IngestResult.Enriched,
                            is IngestResult.SkippedAlreadyProcessed -> totalDuplicates++
                            is IngestResult.Unparsed -> totalUnparsed++
                            is IngestResult.Ignored -> totalIgnored++
                            is IngestResult.BalanceUpdated -> {}
                        }
                    }
                    rawMessages.clear()
                    currentStep = "SET_PROGRESS"
                    runCatching {
                        setProgress(
                            workDataOf(
                                PROGRESS_READ to totalRead,
                                PROGRESS_ADDED to totalAdded,
                                PROGRESS_DUPLICATES to totalDuplicates,
                                PROGRESS_UNPARSED to totalUnparsed,
                                PROGRESS_IGNORED to totalIgnored,
                                PROGRESS_STATUS to "SCANNING"
                            )
                        )
                    }.onFailure { err ->
                        Log.w(TAG, "Non-fatal setProgress failure", err)
                    }
                }

                currentStep = "CURSOR_READ"
                while (c.moveToNext() && !isStopped) {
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
                            rawMessages.add(
                                RawMessage(
                                    source = MessageSource.SMS,
                                    sender = address,
                                    body = body,
                                    timestamp = date,
                                    sourceId = id.toString()
                                )
                            )
                        }
                    } catch (rowEx: Exception) {
                        rowErrors++
                        Log.w(TAG, "Skipping malformed SMS cursor row (errors=$rowErrors)", rowEx)
                        if (rowErrorLogsEmitted < MAX_ROW_ERROR_LOGS) {
                            rowErrorLogsEmitted++
                            DetailedIngestionLog.recordError(
                                context = appContext,
                                source = DetailedIngestionLog.SOURCE_WORKER,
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

                    if (rawMessages.size >= pageSize) {
                        flushBatch()
                    }
                }

                if (rawMessages.isNotEmpty() && !isStopped) {
                    flushBatch()
                }
            }

            currentStep = "SCAN_HISTORY_UPDATE"
            updateScanHistorySafely(
                appContext, database, scanHistoryId,
                totalRead, totalAdded, totalDuplicates, totalUnparsed
            )

            val durationMs = System.currentTimeMillis() - startedAtMs
            if (isStopped) {
                DetailedIngestionLog.recordLifecycle(
                    context = appContext,
                    source = DetailedIngestionLog.SOURCE_WORKER,
                    stage = "CANCELLED",
                    summary = "SmsScanWorker stopped ($totalRead read, $totalAdded added)",
                    metadata = mapOf(
                        "read" to totalRead.toString(),
                        "added" to totalAdded.toString(),
                        "duplicates" to totalDuplicates.toString(),
                        "unparsed" to totalUnparsed.toString(),
                        "ignored" to totalIgnored.toString(),
                        "rowErrors" to rowErrors.toString(),
                        "durationMs" to durationMs.toString()
                    )
                )
                return@withContext Result.failure(
                    workDataOf(
                        PROGRESS_READ to totalRead,
                        PROGRESS_ADDED to totalAdded,
                        PROGRESS_DUPLICATES to totalDuplicates,
                        PROGRESS_UNPARSED to totalUnparsed,
                        PROGRESS_IGNORED to totalIgnored,
                        PROGRESS_STATUS to "CANCELLED"
                    )
                )
            }

            currentStep = "PREFS_UPDATE"
            runCatching { prefs.setLastSmsSyncTimestamp(endDate) }
                .onFailure { err ->
                    Log.w(TAG, "Non-fatal: failed to update lastSmsSyncTimestamp", err)
                    DetailedIngestionLog.recordError(
                        context = appContext,
                        source = DetailedIngestionLog.SOURCE_WORKER,
                        step = currentStep,
                        throwable = err,
                        summary = "Non-fatal prefs timestamp update failure"
                    )
                }

            currentStep = "AUTO_MERGE"
            runCatching { repo.runAutoMergePass() }
                .onFailure { err ->
                    Log.w(TAG, "Non-fatal: runAutoMergePass failed after SMS scan", err)
                    DetailedIngestionLog.recordError(
                        context = appContext,
                        source = DetailedIngestionLog.SOURCE_WORKER,
                        step = currentStep,
                        throwable = err,
                        summary = "Non-fatal auto-merge pass failure"
                    )
                }

            DetailedIngestionLog.recordLifecycle(
                context = appContext,
                source = DetailedIngestionLog.SOURCE_WORKER,
                stage = "COMPLETED",
                summary = "SMS scan complete: $totalRead read, $totalAdded added, $totalDuplicates dupes, $totalUnparsed unparsed",
                metadata = mapOf(
                    "read" to totalRead.toString(),
                    "added" to totalAdded.toString(),
                    "duplicates" to totalDuplicates.toString(),
                    "unparsed" to totalUnparsed.toString(),
                    "ignored" to totalIgnored.toString(),
                    "rowErrors" to rowErrors.toString(),
                    "durationMs" to durationMs.toString()
                )
            )

            Result.success(
                workDataOf(
                    PROGRESS_READ to totalRead,
                    PROGRESS_ADDED to totalAdded,
                    PROGRESS_DUPLICATES to totalDuplicates,
                    PROGRESS_UNPARSED to totalUnparsed,
                    PROGRESS_IGNORED to totalIgnored,
                    PROGRESS_STATUS to "COMPLETED"
                )
            )
        } catch (ce: CancellationException) {
            DetailedIngestionLog.recordLifecycle(
                context = appContext,
                source = DetailedIngestionLog.SOURCE_WORKER,
                stage = "CANCELLED",
                summary = "SmsScanWorker cancelled at step $currentStep",
                metadata = mapOf(
                    "step" to currentStep,
                    "read" to totalRead.toString(),
                    "added" to totalAdded.toString(),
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
                source = DetailedIngestionLog.SOURCE_WORKER,
                step = currentStep,
                throwable = t,
                summary = "SMS scan failed [$currentStep]: $errorType — $errorMsg",
                metadata = mapOf(
                    "totalRead" to totalRead.toString(),
                    "totalAdded" to totalAdded.toString(),
                    "totalDuplicates" to totalDuplicates.toString(),
                    "totalUnparsed" to totalUnparsed.toString(),
                    "rowErrors" to rowErrors.toString(),
                    "lastSmsId" to (lastSmsId?.toString() ?: ""),
                    "lastSmsTimestamp" to (lastSmsTimestamp?.toString() ?: ""),
                    "lastSender" to lastSender.orEmpty(),
                    "durationMs" to durationMs.toString(),
                    "runAttemptCount" to runAttemptCount.toString()
                )
            )

            db?.let { database ->
                updateScanHistorySafely(
                    appContext, database, scanHistoryId,
                    totalRead, totalAdded, totalDuplicates, totalUnparsed
                )
            }

            Result.failure(
                workDataOf(
                    PROGRESS_STATUS to "ERROR",
                    KEY_ERROR_TYPE to errorType,
                    KEY_ERROR_STEP to currentStep,
                    KEY_ERROR_MESSAGE to errorMsg,
                    PROGRESS_READ to totalRead,
                    PROGRESS_ADDED to totalAdded
                )
            )
        }
    }

    private suspend fun updateScanHistorySafely(
        appContext: Context,
        db: AppDatabase,
        scanHistoryId: Long?,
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
                source = DetailedIngestionLog.SOURCE_WORKER,
                step = "SCAN_HISTORY_UPDATE",
                throwable = err,
                summary = "Non-fatal scan history update failure"
            )
        }
    }
}
