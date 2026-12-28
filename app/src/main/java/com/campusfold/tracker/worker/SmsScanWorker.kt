package com.campusfold.tracker.worker

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.campusfold.tracker.CampusFoldApplication
import com.campusfold.tracker.data.AppDatabase
import com.campusfold.tracker.data.TransactionRepository
import com.campusfold.tracker.data.ingest.InboxSmsScanner
import com.campusfold.tracker.data.pref.AppPreferences
import com.campusfold.tracker.util.DetailedIngestionLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

class SmsScanWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    private suspend fun logWorkerStopped(reason: String) {
        val ctx = applicationContext
        val workId = id.toString()
        val attempt = runAttemptCount
        val tagsJoined = tags.joinToString(",")
        runCatching {
            DetailedIngestionLog.recordLifecycle(
                context = ctx,
                source = DetailedIngestionLog.SOURCE_WORKER,
                stage = "WORKER_STOPPED",
                summary = "SmsScanWorker stopped ($reason, attempt=$attempt)",
                metadata = mapOf(
                    "id" to workId,
                    "runAttemptCount" to attempt.toString(),
                    "tags" to tagsJoined,
                    "reason" to reason
                )
            )
        }
    }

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
        val startDate = inputData.getLong(KEY_START_DATE, 0L)
        val endDate = inputData.getLong(KEY_END_DATE, System.currentTimeMillis())
        val pageSize = inputData.getInt(KEY_PAGE_SIZE, 100).coerceAtLeast(1)
        val forceRescan = inputData.getBoolean(KEY_FORCE_RESCAN, false)
        var stopReason = "isStopped"

        try {
            runCatching {
                DetailedIngestionLog.recordLifecycle(
                    context = appContext,
                    source = DetailedIngestionLog.SOURCE_WORKER,
                    stage = "WORKER_INIT",
                    summary = "SmsScanWorker started (attempt=$runAttemptCount)",
                    metadata = mapOf(
                        "id" to id.toString(),
                        "runAttemptCount" to runAttemptCount.toString(),
                        "tags" to tags.joinToString(",")
                    )
                )
            }

            val scanResult = try {
                val container = CampusFoldApplication.containerOrNull(appContext)
                val db = container?.database ?: AppDatabase.getDatabase(appContext)
                val prefs = container?.preferences ?: AppPreferences(appContext)
                val repo = container?.repository ?: TransactionRepository(db, prefs, appContext)
                InboxSmsScanner.scanInboxFromDate(
                    context = appContext,
                    repository = repo,
                    startDateMillis = startDate,
                    endDateMillis = endDate,
                    pageSize = pageSize,
                    forceRescan = forceRescan,
                    traceSource = DetailedIngestionLog.SOURCE_WORKER,
                    isStopped = { isStopped },
                    onProgress = { read, added, dupes, unparsed, ignored ->
                        runCatching {
                            setProgress(
                                workDataOf(
                                    PROGRESS_READ to read,
                                    PROGRESS_ADDED to added,
                                    PROGRESS_DUPLICATES to dupes,
                                    PROGRESS_UNPARSED to unparsed,
                                    PROGRESS_IGNORED to ignored,
                                    PROGRESS_STATUS to "SCANNING"
                                )
                            )
                        }.onFailure { err ->
                            Log.w(TAG, "Non-fatal setProgress failure", err)
                        }
                    }
                )
            } catch (ce: CancellationException) {
                stopReason = "cancelled"
                throw ce
            } catch (t: Throwable) {
                val errorType = t.javaClass.simpleName.ifBlank { t.javaClass.name }
                val errorMsg = (t.localizedMessage ?: t.message ?: t.javaClass.name).take(500)
                Log.e(TAG, "SmsScanWorker setup failed ($errorType): $errorMsg", t)
                DetailedIngestionLog.recordError(
                    context = appContext,
                    source = DetailedIngestionLog.SOURCE_WORKER,
                    step = "WORKER_DB_INIT",
                    throwable = t,
                    summary = "SmsScanWorker setup failed: $errorType — $errorMsg"
                )
                return@withContext Result.failure(
                    workDataOf(
                        PROGRESS_STATUS to "ERROR",
                        KEY_ERROR_TYPE to errorType,
                        KEY_ERROR_STEP to "WORKER_DB_INIT",
                        KEY_ERROR_MESSAGE to errorMsg
                    )
                )
            }

            when (scanResult.status) {
                "COMPLETED" -> Result.success(
                    workDataOf(
                        PROGRESS_READ to scanResult.totalRead,
                        PROGRESS_ADDED to scanResult.importedCount,
                        PROGRESS_DUPLICATES to scanResult.skippedDuplicates,
                        PROGRESS_UNPARSED to scanResult.unparsedCount,
                        PROGRESS_IGNORED to scanResult.ignoredCount,
                        PROGRESS_STATUS to "COMPLETED"
                    )
                )
                "PERMISSION_DENIED" -> Result.failure(
                    workDataOf(PROGRESS_STATUS to "PERMISSION_DENIED")
                )
                "CURSOR_NULL" -> Result.failure(
                    workDataOf(PROGRESS_STATUS to "CURSOR_NULL")
                )
                "CANCELLED" -> Result.failure(
                    workDataOf(
                        PROGRESS_READ to scanResult.totalRead,
                        PROGRESS_ADDED to scanResult.importedCount,
                        PROGRESS_DUPLICATES to scanResult.skippedDuplicates,
                        PROGRESS_UNPARSED to scanResult.unparsedCount,
                        PROGRESS_IGNORED to scanResult.ignoredCount,
                        PROGRESS_STATUS to "CANCELLED"
                    )
                )
                else -> Result.failure(
                    workDataOf(
                        PROGRESS_STATUS to "ERROR",
                        KEY_ERROR_TYPE to (scanResult.errorType ?: "Exception"),
                        KEY_ERROR_STEP to (scanResult.errorStep ?: "UNKNOWN"),
                        KEY_ERROR_MESSAGE to (scanResult.errorMessage ?: "Unknown error"),
                        PROGRESS_READ to scanResult.totalRead,
                        PROGRESS_ADDED to scanResult.importedCount
                    )
                )
            }
        } finally {
            if (isStopped) {
                withContext(NonCancellable) {
                    logWorkerStopped(stopReason)
                }
            }
        }
    }
}
