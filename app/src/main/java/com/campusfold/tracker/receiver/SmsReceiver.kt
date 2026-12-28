package com.campusfold.tracker.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.PowerManager
import android.provider.Telephony
import android.util.Log
import com.campusfold.tracker.CampusFoldApplication
import com.campusfold.tracker.data.AppDatabase
import com.campusfold.tracker.data.RoomTransactionRunner
import com.campusfold.tracker.data.TransactionRepository
import com.campusfold.tracker.data.entity.TransactionType
import com.campusfold.tracker.data.ingest.InboxSmsScanner
import com.campusfold.tracker.data.ingest.IngestResult
import com.campusfold.tracker.data.ingest.MessageIngestor
import com.campusfold.tracker.data.pref.AppPreferences
import com.campusfold.tracker.data.resolver.DefaultEntityResolver
import com.campusfold.tracker.parser.model.MessageSource
import com.campusfold.tracker.parser.model.RawMessage
import com.campusfold.tracker.util.DetailedIngestionLog
import com.campusfold.tracker.util.IngestionTraceBuilder
import com.campusfold.tracker.util.NotificationHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

/**
 * High-priority SMS BroadcastReceiver for incoming transaction messages.
 * Routes directly through MessageIngestor pipeline.
 */
class SmsReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "SmsReceiver"
        private val ingestScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val ingestMutex = Mutex()
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) {
            return
        }

        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (messages.isNullOrEmpty()) {
            return
        }

        val sender = messages.firstOrNull()?.originatingAddress ?: ""
        val timestamp = messages.firstOrNull()?.timestampMillis ?: System.currentTimeMillis()
        val bodyBuilder = StringBuilder()

        for (msg in messages) {
            bodyBuilder.append(msg.messageBody ?: "")
        }

        val fullBody = bodyBuilder.toString()
        if (fullBody.isBlank()) return

        val isDebuggable = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (isDebuggable) {
            Log.d(TAG, "Incoming SMS received (length: ${fullBody.length})")
        }

        val pendingResult = goAsync()
        val appContext = context.applicationContext
        val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val wakeLock = powerManager?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CampusFold:SmsReceiverWakeLock")
        try {
            wakeLock?.acquire(10_000L)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to acquire WakeLock", e)
        }

        ingestScope.launch {
            var completed = false
            var pendingTraceEntry: com.campusfold.tracker.util.IngestionLogEntry? = null
            try {
                withTimeout(8_500L) {
                    ingestMutex.withLock {
                        val container = CampusFoldApplication.containerOrNull(appContext)
                        val db = container?.database ?: AppDatabase.getDatabase(appContext)
                        val prefs = container?.preferences ?: AppPreferences(appContext)
                        val repository = container?.repository ?: TransactionRepository(db, prefs, appContext)
                        val transactionRunner = container?.transactionRunner ?: RoomTransactionRunner(db)
                        // Fast deterministic ingest inside broadcast window; unparsed messages are deferred to SmsScanWorker
                        val resolver = DefaultEntityResolver(
                            accountDao = db.accountDao(),
                            accountAliasDao = db.accountAliasDao(),
                            vendorDao = db.vendorDao(),
                            categoryDao = db.categoryDao(),
                            ruleDao = db.ruleDao(),
                            reviewItemDao = db.reviewItemDao(),
                            fallbackAdvisor = null,
                            appPreferences = prefs
                        )
                        val ingestor = MessageIngestor(
                            db = db,
                            entityResolver = resolver,
                            repository = repository,
                            context = appContext,
                            appPreferences = prefs,
                            aiFallbackService = null,
                            transactionRunner = transactionRunner
                        )

                        val rawMessage = RawMessage(
                            source = MessageSource.SMS,
                            sender = sender,
                            body = fullBody,
                            timestamp = timestamp
                        )
                        val trace = IngestionTraceBuilder(DetailedIngestionLog.SOURCE_SMS_REALTIME)

                        val result = ingestor.ingest(rawMessage, trace = trace)
                        if (isDebuggable) {
                            Log.d(TAG, "SmsReceiver ingest result: ${result::class.simpleName}")
                        }
                        val traceStage = when (result) {
                            is IngestResult.Imported -> "IMPORTED"
                            is IngestResult.Enriched -> "ENRICHED"
                            is IngestResult.SkippedAlreadyProcessed -> "DUPLICATE"
                            is IngestResult.Ignored -> "IGNORED"
                            is IngestResult.Unparsed -> "UNPARSED"
                            is IngestResult.BalanceUpdated -> "PARSED"
                        }
                        pendingTraceEntry = trace.build(
                            stage = traceStage,
                            summary = "SMS $sender -> $traceStage"
                        )

                        when (result) {
                            is IngestResult.Imported, is IngestResult.Enriched -> {
                                val txId = if (result is IngestResult.Imported) result.transactionId else (result as IngestResult.Enriched).transactionId
                                val tx = db.transactionDao().getTransactionByIdSync(txId)
                                if (tx != null && tx.type != TransactionType.INCOME) {
                                    val categoryName = tx.categoryId?.let { catId ->
                                        try { db.categoryDao().getCategoryById(catId)?.name } catch (_: Exception) { null }
                                    } ?: "Uncategorized"
                                    NotificationHelper.showTransactionNotification(appContext, tx, categoryName)
                                }
                            }
                            is IngestResult.Unparsed -> {
                                // Hand off unparsed SMS to WorkManager for background/AI processing without hitting goAsync() timeout
                                InboxSmsScanner.enqueueRealtimeFallbackWorker(
                                    context = appContext,
                                    startDateMillis = (timestamp - 60_000L).coerceAtLeast(0L),
                                    endDateMillis = timestamp + 60_000L
                                )
                            }
                            else -> {}
                        }
                        completed = true
                    }
                    pendingTraceEntry?.let { entry ->
                        DetailedIngestionLog.record(appContext, entry)
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error handling incoming SMS", e)
                runCatching {
                    val errorType = e.javaClass.simpleName.ifBlank { "Exception" }
                    val errTrace = IngestionTraceBuilder(DetailedIngestionLog.SOURCE_SMS_REALTIME).apply {
                        rawMessage = com.campusfold.tracker.util.RawMessageLog(
                            sender = sender,
                            body = fullBody,
                            timestamp = timestamp
                        )
                        error = "$errorType: ${e.message.orEmpty()}"
                        stackTrace = e.stackTraceToString().take(DetailedIngestionLog.MAX_STACK_TRACE_CHARS)
                        metadata["errorType"] = errorType
                        metadata["step"] = "SMS_RECEIVER_INGEST"
                        result = "ERROR"
                    }
                    DetailedIngestionLog.record(
                        appContext,
                        errTrace.build(stage = "ERROR", summary = errorType)
                    )
                    DetailedIngestionLog.recordError(
                        context = appContext,
                        source = DetailedIngestionLog.SOURCE_SMS_REALTIME,
                        step = "SMS_RECEIVER_INGEST",
                        throwable = e,
                        summary = "Realtime SMS ingest error: $errorType",
                        metadata = mapOf("sender" to sender, "timestamp" to timestamp.toString())
                    )
                }
                if (!completed) {
                    runCatching {
                        InboxSmsScanner.enqueueRealtimeFallbackWorker(
                            context = appContext,
                            startDateMillis = (timestamp - 60_000L).coerceAtLeast(0L),
                            endDateMillis = timestamp + 60_000L
                        )
                    }
                }
            } finally {
                try {
                    if (wakeLock?.isHeld == true) {
                        wakeLock.release()
                    }
                } catch (_: Exception) {}
                pendingResult.finish()
            }
        }
    }
}
