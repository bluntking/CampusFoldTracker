package com.campusfold.tracker.service

import android.Manifest
import android.app.Notification
import android.app.Person
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.campusfold.tracker.CampusFoldApplication
import com.campusfold.tracker.ai.AiFallbackService
import com.campusfold.tracker.data.AppDatabase
import com.campusfold.tracker.data.RoomTransactionRunner
import com.campusfold.tracker.data.TransactionRepository
import com.campusfold.tracker.data.ingest.IngestResult
import com.campusfold.tracker.data.ingest.MessageIngestor
import com.campusfold.tracker.data.model.GmailSyncStats
import com.campusfold.tracker.data.model.ListenerDiagnosticEvent
import com.campusfold.tracker.data.pref.AppPreferences
import com.campusfold.tracker.data.resolver.DefaultEntityResolver
import com.campusfold.tracker.parser.model.MessageSource
import com.campusfold.tracker.parser.model.RawMessage
import com.campusfold.tracker.util.ClassificationLog
import com.campusfold.tracker.util.DetailedIngestionLog
import com.campusfold.tracker.util.IngestionTraceBuilder
import com.campusfold.tracker.util.NotificationHelper
import com.campusfold.tracker.util.NotificationMetaLog
import com.campusfold.tracker.util.RawMessageLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.lang.ref.WeakReference

/**
 * Listens for incoming Gmail app notifications (`com.google.android.gm`) and
 * extracts bank transaction alerts locally without OAuth, IMAP, or App Passwords.
 */
class GmailNotificationListenerService : NotificationListenerService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val processingMutex = Mutex()
    @Volatile
    private var cachedDetailedLoggingEnabled: Boolean = false
    private val recentKeys = object : LinkedHashMap<String, Boolean>(MAX_RECENT_KEYS + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean {
            return size > MAX_RECENT_KEYS
        }
    }

    private fun refreshDetailedLoggingCache() {
        serviceScope.launch {
            cachedDetailedLoggingEnabled = runCatching {
                AppPreferences(applicationContext).isDetailedDebugLoggingEnabledSync()
            }.getOrDefault(false)
        }
    }

    override fun onCreate() {
        super.onCreate()
        activeInstance = WeakReference(this)
        AppPreferences.onDetailedDebugLoggingExpired = { DetailedIngestionLog.clear(it) }
        DetailedIngestionLog.listenerConnectedProvider = { isConnected.value }
        refreshDetailedLoggingCache()
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        activeInstance = WeakReference(this)
        _isConnected.value = true
        Log.i(TAG, "Gmail notification listener connected")
        refreshDetailedLoggingCache()
        scanActive(forceRescan = false)
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        _isConnected.value = false
        Log.w(TAG, "Gmail notification listener disconnected")
        runCatching { requestRebindIfEnabled(applicationContext) }
    }

    override fun onDestroy() {
        if (activeInstance?.get() === this) {
            activeInstance = null
        }
        _isConnected.value = false
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (sbn.packageName != GMAIL_PACKAGE) return
        processStatusBarNotification(sbn, forceRescan = false)
    }

    private fun scanActive(forceRescan: Boolean) {
        serviceScope.launch {
            val notifications = try {
                activeNotifications
            } catch (e: SecurityException) {
                Log.w(TAG, "Cannot read active notifications", e)
                recordDiagnosticSafely(
                    AppPreferences(applicationContext),
                    ListenerDiagnosticEvent(
                        timestamp = System.currentTimeMillis(),
                        outcome = OUTCOME_ERROR,
                        detail = "activeNotifications denied"
                    )
                )
                return@launch
            } catch (e: Exception) {
                Log.w(TAG, "Failed to query active notifications", e)
                return@launch
            } ?: return@launch

            for (sbn in notifications) {
                if (sbn?.packageName == GMAIL_PACKAGE) {
                    processStatusBarNotification(sbn, forceRescan = forceRescan)
                }
            }
        }
    }

    private fun processStatusBarNotification(sbn: StatusBarNotification, forceRescan: Boolean) {
        val notification = sbn.notification ?: return
        val postTime = if (sbn.postTime > 0L) sbn.postTime else System.currentTimeMillis()
        val isGroupSummary = (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0
        val rawExtras = extractRawExtrasMap(notification)

        val hasChildren = if (isGroupSummary) hasChildNotificationsInGroup(sbn) else false
        val notifMeta = NotificationMetaLog(
            packageName = sbn.packageName.orEmpty(),
            key = sbn.key.orEmpty(),
            id = sbn.id,
            tag = sbn.tag,
            groupKey = sbn.groupKey,
            flags = notification.flags,
            isGroupSummary = isGroupSummary,
            postTime = postTime,
            hasChildNotificationsInGroup = hasChildren
        )

        if (isGroupSummary && hasChildren) {
            if (cachedDetailedLoggingEnabled) {
                serviceScope.launch {
                    val trace = IngestionTraceBuilder(DetailedIngestionLog.SOURCE_GMAIL_NOTIFICATION).apply {
                        notificationMeta = notifMeta
                        this.rawExtras = rawExtras
                        result = "SKIPPED_GROUP_SUMMARY"
                    }
                    DetailedIngestionLog.record(
                        applicationContext,
                        trace.build(
                            stage = "SKIPPED_GROUP_SUMMARY",
                            summary = "Skipped summary notification; child notification(s) exist in group"
                        )
                    )
                }
            }
            return
        }

        val candidates = GmailNotificationExtractor.extractFromNotification(notification, postTime)
        if (candidates.isEmpty()) {
            if (cachedDetailedLoggingEnabled) {
                serviceScope.launch {
                    val trace = IngestionTraceBuilder(DetailedIngestionLog.SOURCE_GMAIL_NOTIFICATION).apply {
                        notificationMeta = notifMeta
                        this.rawExtras = rawExtras
                        result = "FILTERED"
                    }
                    DetailedIngestionLog.record(
                        applicationContext,
                        trace.build(
                            stage = "FILTERED",
                            summary = "No extractable candidates"
                        )
                    )
                }
            }
            return
        }

        serviceScope.launch {
            processingMutex.withLock {
                val appContext = applicationContext
                val prefs = AppPreferences(appContext)
                cachedDetailedLoggingEnabled = runCatching {
                    prefs.isDetailedDebugLoggingEnabledSync()
                }.getOrDefault(false)
                val customSenders = runCatching { prefs.getCustomBankSendersSync() }.getOrDefault(emptySet())
                val scanAllSenders = runCatching { prefs.isScanAllSendersSync() }.getOrDefault(false)

                for (candidate in candidates) {
                    if (!forceRescan) {
                        val alreadySeen = synchronized(recentKeys) {
                            if (recentKeys.containsKey(candidate.dedupKey)) {
                                true
                            } else {
                                recentKeys[candidate.dedupKey] = true
                                false
                            }
                        }
                        if (alreadySeen) {
                            val skipTrace = IngestionTraceBuilder(DetailedIngestionLog.SOURCE_GMAIL_NOTIFICATION).apply {
                                notificationMeta = notifMeta
                                this.rawExtras = rawExtras
                                rawMessage = RawMessageLog(
                                    sender = candidate.sender,
                                    subject = candidate.subject,
                                    body = candidate.body,
                                    timestamp = candidate.timestamp,
                                    sourceId = candidate.sourceId
                                )
                                dedupBodyHash = candidate.dedupKey
                                dedupMatchedBy = "MEMORY_RECENT_KEYS"
                                dedupAction = "SKIP"
                                result = "DUPLICATE"
                            }
                            DetailedIngestionLog.record(
                                appContext,
                                skipTrace.build(
                                    stage = "DUPLICATE",
                                    summary = "Skipped repeated notification update (recentKeys)"
                                )
                            )
                            continue
                        }
                    } else {
                        synchronized(recentKeys) { recentKeys[candidate.dedupKey] = true }
                    }

                    processCandidate(
                        appContext = appContext,
                        prefs = prefs,
                        candidate = candidate,
                        notifMeta = notifMeta,
                        rawExtras = rawExtras,
                        customSenders = customSenders,
                        scanAllSenders = scanAllSenders
                    )
                }
            }
        }
    }

    private fun hasChildNotificationsInGroup(summarySbn: StatusBarNotification): Boolean {
        val groupKey = summarySbn.groupKey
        if (groupKey.isNullOrBlank()) return false
        return try {
            val active = activeNotifications ?: return false
            active.any { other ->
                other != null &&
                    other.packageName == GMAIL_PACKAGE &&
                    other.key != summarySbn.key &&
                    other.groupKey == groupKey &&
                    ((other.notification?.flags ?: 0) and Notification.FLAG_GROUP_SUMMARY) == 0
            }
        } catch (_: Exception) {
            false
        }
    }

    @Suppress("DEPRECATION")
    private fun extractRawExtrasMap(notification: Notification): Map<String, String> {
        val extras = notification.extras ?: return emptyMap()
        val map = LinkedHashMap<String, String>()
        fun putIfPresent(key: String, value: CharSequence?) {
            if (value != null) map[key] = value.toString()
        }
        putIfPresent("title", extras.getCharSequence(Notification.EXTRA_TITLE))
        putIfPresent("titleBig", extras.getCharSequence(Notification.EXTRA_TITLE_BIG))
        putIfPresent("subText", extras.getCharSequence(Notification.EXTRA_SUB_TEXT))
        putIfPresent("text", extras.getCharSequence(Notification.EXTRA_TEXT))
        putIfPresent("bigText", extras.getCharSequence(Notification.EXTRA_BIG_TEXT))
        putIfPresent("summaryText", extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT))
        extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.let { lines ->
            map["textLines"] = lines.joinToString("\n") { it?.toString().orEmpty() }
        }
        runCatching {
            val parcelables = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
            if (parcelables != null && parcelables.isNotEmpty()) {
                val formatted = parcelables.mapNotNull { item ->
                    val b = item as? Bundle ?: return@mapNotNull null
                    val sender = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        b.getParcelable<Person>("sender_person")?.name?.toString()
                            ?: b.getCharSequence("sender")?.toString()
                    } else {
                        b.getCharSequence("sender")?.toString()
                    }.orEmpty()
                    val text = b.getCharSequence("text")?.toString().orEmpty()
                    val time = b.getLong("time", 0L)
                    "[$time] $sender: $text"
                }
                if (formatted.isNotEmpty()) {
                    map["messages"] = formatted.joinToString("\n")
                }
            }
        }
        return map
    }

    private suspend fun processCandidate(
        appContext: Context,
        prefs: AppPreferences,
        candidate: ExtractedNotificationCandidate,
        notifMeta: NotificationMetaLog,
        rawExtras: Map<String, String>,
        customSenders: Set<String>,
        scanAllSenders: Boolean
    ) {
        val now = System.currentTimeMillis()
        val trace = IngestionTraceBuilder(DetailedIngestionLog.SOURCE_GMAIL_NOTIFICATION).apply {
            notificationMeta = notifMeta
            this.rawExtras = rawExtras
            rawMessage = RawMessageLog(
                sender = candidate.sender,
                subject = candidate.subject,
                body = candidate.body,
                timestamp = candidate.timestamp,
                sourceId = candidate.sourceId
            )
        }
        try {
            val classification = GmailNotificationExtractor.classify(
                candidate = candidate,
                customSenders = customSenders,
                scanAllSenders = scanAllSenders
            )
            trace.classification = ClassificationLog(
                outcome = classification.outcome.name,
                detectedBank = classification.detectedBank,
                detail = classification.detail,
                scanAllSenders = scanAllSenders,
                customSendersCount = customSenders.size
            )

            when (classification.outcome) {
                CandidateFilterOutcome.REDACTED -> {
                    trace.result = OUTCOME_REDACTED
                    DetailedIngestionLog.record(
                        appContext,
                        trace.build(stage = "FILTERED", summary = classification.detail)
                    )
                    recordDiagnosticSafely(
                        prefs,
                        ListenerDiagnosticEvent(
                            timestamp = now,
                            outcome = OUTCOME_REDACTED,
                            detail = classification.detail
                        )
                    )
                    updateSyncStats(
                        prefs = prefs,
                        now = now,
                        filteredDelta = 1
                    )
                    return
                }

                CandidateFilterOutcome.FILTERED_SENDER -> {
                    trace.result = OUTCOME_FILTERED_SENDER
                    DetailedIngestionLog.record(
                        appContext,
                        trace.build(stage = "FILTERED", summary = classification.detail)
                    )
                    recordDiagnosticSafely(
                        prefs,
                        ListenerDiagnosticEvent(
                            timestamp = now,
                            outcome = OUTCOME_FILTERED_SENDER,
                            detail = classification.detail
                        )
                    )
                    updateSyncStats(
                        prefs = prefs,
                        now = now,
                        filteredDelta = 1
                    )
                    return
                }

                CandidateFilterOutcome.FILTERED_SUBJECT -> {
                    trace.result = OUTCOME_FILTERED_SUBJECT
                    DetailedIngestionLog.record(
                        appContext,
                        trace.build(stage = "FILTERED", summary = classification.detail)
                    )
                    recordDiagnosticSafely(
                        prefs,
                        ListenerDiagnosticEvent(
                            timestamp = now,
                            outcome = OUTCOME_FILTERED_SUBJECT,
                            detail = classification.detail
                        )
                    )
                    updateSyncStats(
                        prefs = prefs,
                        now = now,
                        filteredDelta = 1
                    )
                    return
                }

                CandidateFilterOutcome.ACCEPTED -> Unit
            }

            val container = CampusFoldApplication.containerOrNull(appContext)
            val db = container?.database ?: AppDatabase.getDatabase(appContext)
            val ingestor = container?.messageIngestor ?: run {
                val repo = container?.repository ?: TransactionRepository(db, prefs, appContext)
                val aiService = AiFallbackService(db.aiCacheDao(), prefs)
                    .takeIf { it.isAiAvailable() }
                val resolver = DefaultEntityResolver(
                    accountDao = db.accountDao(),
                    accountAliasDao = db.accountAliasDao(),
                    vendorDao = db.vendorDao(),
                    categoryDao = db.categoryDao(),
                    ruleDao = db.ruleDao(),
                    reviewItemDao = db.reviewItemDao(),
                    fallbackAdvisor = aiService,
                    appPreferences = prefs
                )
                MessageIngestor(
                    db = db,
                    entityResolver = resolver,
                    repository = repo,
                    context = appContext,
                    appPreferences = prefs,
                    aiFallbackService = aiService,
                    transactionRunner = container?.transactionRunner ?: RoomTransactionRunner(db)
                )
            }

            val rawMessage = RawMessage(
                source = MessageSource.EMAIL,
                sender = candidate.sender,
                body = candidate.body,
                timestamp = candidate.timestamp,
                sourceId = candidate.sourceId,
                subject = candidate.subject
            )

            val result = ingestor.ingest(rawMessage, trace = trace)
            val bankTag = classification.detectedBank ?: "Bank"

            when (result) {
                is IngestResult.Imported -> {
                    maybeShowTransactionNotification(appContext, db, result.transactionId)
                    DetailedIngestionLog.record(
                        appContext,
                        trace.build(stage = OUTCOME_IMPORTED, summary = "$bankTag imported tx #${result.transactionId}")
                    )
                    recordDiagnosticSafely(
                        prefs,
                        ListenerDiagnosticEvent(
                            timestamp = now,
                            outcome = OUTCOME_IMPORTED,
                            detail = "$bankTag (${candidate.styleTag})"
                        )
                    )
                    updateSyncStats(
                        prefs = prefs,
                        now = now,
                        parsedDelta = 1,
                        savedDelta = 1,
                        isSuccess = true
                    )
                }

                is IngestResult.Enriched -> {
                    DetailedIngestionLog.record(
                        appContext,
                        trace.build(stage = OUTCOME_ENRICHED, summary = "$bankTag enriched tx #${result.transactionId}")
                    )
                    recordDiagnosticSafely(
                        prefs,
                        ListenerDiagnosticEvent(
                            timestamp = now,
                            outcome = OUTCOME_ENRICHED,
                            detail = "$bankTag (${candidate.styleTag})"
                        )
                    )
                    updateSyncStats(
                        prefs = prefs,
                        now = now,
                        parsedDelta = 1,
                        isSuccess = true
                    )
                }

                is IngestResult.BalanceUpdated -> {
                    DetailedIngestionLog.record(
                        appContext,
                        trace.build(stage = "PARSED", summary = "$bankTag balance updated")
                    )
                    recordDiagnosticSafely(
                        prefs,
                        ListenerDiagnosticEvent(
                            timestamp = now,
                            outcome = OUTCOME_ENRICHED,
                            detail = "$bankTag: balance (${candidate.styleTag})"
                        )
                    )
                    updateSyncStats(
                        prefs = prefs,
                        now = now,
                        parsedDelta = 1,
                        isSuccess = true
                    )
                }

                is IngestResult.SkippedAlreadyProcessed -> {
                    DetailedIngestionLog.record(
                        appContext,
                        trace.build(stage = OUTCOME_DUPLICATE, summary = "$bankTag already processed")
                    )
                    recordDiagnosticSafely(
                        prefs,
                        ListenerDiagnosticEvent(
                            timestamp = now,
                            outcome = OUTCOME_DUPLICATE,
                            detail = "$bankTag (${candidate.styleTag})"
                        )
                    )
                    updateSyncStats(
                        prefs = prefs,
                        now = now,
                        duplicateDelta = 1,
                        isSuccess = true
                    )
                }

                is IngestResult.Ignored -> {
                    val isDup = result.reason.contains("Duplicate", ignoreCase = true)
                    DetailedIngestionLog.record(
                        appContext,
                        trace.build(
                            stage = if (isDup) OUTCOME_DUPLICATE else "IGNORED",
                            summary = "$bankTag: ${result.reason}"
                        )
                    )
                    recordDiagnosticSafely(
                        prefs,
                        ListenerDiagnosticEvent(
                            timestamp = now,
                            outcome = if (isDup) OUTCOME_DUPLICATE else OUTCOME_FILTERED_SUBJECT,
                            detail = if (isDup) "$bankTag: duplicate" else "$bankTag: ignored"
                        )
                    )
                    updateSyncStats(
                        prefs = prefs,
                        now = now,
                        filteredDelta = if (isDup) 0 else 1,
                        duplicateDelta = if (isDup) 1 else 0,
                        isSuccess = true
                    )
                }

                is IngestResult.Unparsed -> {
                    DetailedIngestionLog.record(
                        appContext,
                        trace.build(stage = OUTCOME_UNPARSED, summary = "$bankTag unparsed #${result.unparsedId}")
                    )
                    recordDiagnosticSafely(
                        prefs,
                        ListenerDiagnosticEvent(
                            timestamp = now,
                            outcome = OUTCOME_UNPARSED,
                            detail = "$bankTag (${candidate.styleTag})"
                        )
                    )
                    updateSyncStats(
                        prefs = prefs,
                        now = now,
                        reviewDelta = 1,
                        isSuccess = true
                    )
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error processing Gmail notification", e)
            val errorType = e.javaClass.simpleName.ifBlank { "Exception" }
            trace.error = "$errorType: ${e.message.orEmpty()}"
            trace.stackTrace = e.stackTraceToString().take(DetailedIngestionLog.MAX_STACK_TRACE_CHARS)
            trace.metadata["errorType"] = errorType
            trace.metadata["step"] = "GMAIL_NOTIFICATION_PROCESS"
            trace.result = OUTCOME_ERROR
            DetailedIngestionLog.record(
                appContext,
                trace.build(stage = OUTCOME_ERROR, summary = errorType)
            )
            DetailedIngestionLog.recordError(
                context = appContext,
                source = DetailedIngestionLog.SOURCE_GMAIL_NOTIFICATION,
                step = "GMAIL_NOTIFICATION_PROCESS",
                throwable = e,
                summary = "Gmail notification processing error: $errorType",
                metadata = mapOf("sender" to candidate.sender, "styleTag" to candidate.styleTag)
            )
            recordDiagnosticSafely(
                prefs,
                ListenerDiagnosticEvent(
                    timestamp = now,
                    outcome = OUTCOME_ERROR,
                    detail = errorType
                )
            )
            updateSyncStats(
                prefs = prefs,
                now = now,
                lastError = "Listener error: $errorType",
                isSuccess = false
            )
        }
    }

    private suspend fun maybeShowTransactionNotification(
        appContext: Context,
        db: AppDatabase,
        transactionId: Long
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        try {
            val tx = db.transactionDao().getTransactionByIdSync(transactionId) ?: return
            val categoryName = tx.categoryId?.let { catId ->
                runCatching { db.categoryDao().getCategoryById(catId)?.name }.getOrNull()
            } ?: "Uncategorized"
            NotificationHelper.showTransactionNotification(appContext, tx, categoryName)
        } catch (e: SecurityException) {
            Log.w(TAG, "POST_NOTIFICATIONS denied while posting confirmation", e)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to post Gmail transaction confirmation notification", e)
        }
    }

    private suspend fun recordDiagnosticSafely(
        prefs: AppPreferences,
        event: ListenerDiagnosticEvent
    ) {
        runCatching { prefs.appendListenerDiagnostic(event) }
            .onFailure { Log.w(TAG, "Failed to persist listener diagnostic", it) }
    }

    private suspend fun updateSyncStats(
        prefs: AppPreferences,
        now: Long,
        filteredDelta: Int = 0,
        parsedDelta: Int = 0,
        reviewDelta: Int = 0,
        savedDelta: Int = 0,
        duplicateDelta: Int = 0,
        lastError: String? = null,
        isSuccess: Boolean = lastError == null
    ) {
        runCatching {
            val prev = prefs.gmailSyncStats.firstOrNull()
            if (isSuccess) {
                prefs.setGmailLastSyncTimestamp(now)
            }
            prefs.setGmailSyncStats(
                GmailSyncStats(
                    timestamp = now,
                    emailsFetched = (prev?.emailsFetched ?: 0) + 1,
                    filteredOut = (prev?.filteredOut ?: 0) + filteredDelta,
                    parsed = (prev?.parsed ?: 0) + parsedDelta,
                    sentToReview = (prev?.sentToReview ?: 0) + reviewDelta,
                    saved = (prev?.saved ?: 0) + savedDelta,
                    lastError = lastError,
                    skippedDuplicates = (prev?.skippedDuplicates ?: 0) + duplicateDelta,
                    source = "NOTIFICATION",
                    lastAttemptResult = if (lastError == null) "COMPLETED" else "FAILED",
                    lastSuccessTimestamp = if (isSuccess) now else (prev?.lastSuccessTimestamp ?: 0L)
                )
            )
        }.onFailure {
            Log.w(TAG, "Failed to update gmailSyncStats", it)
        }
    }

    companion object {
        private const val TAG = "GmailNotifListener"
        private const val GMAIL_PACKAGE = "com.google.android.gm"
        private const val MAX_RECENT_KEYS = 200

        const val OUTCOME_IMPORTED = "IMPORTED"
        const val OUTCOME_ENRICHED = "ENRICHED"
        const val OUTCOME_DUPLICATE = "DUPLICATE"
        const val OUTCOME_FILTERED_SENDER = "FILTERED_SENDER"
        const val OUTCOME_FILTERED_SUBJECT = "FILTERED_SUBJECT"
        const val OUTCOME_REDACTED = "REDACTED"
        const val OUTCOME_UNPARSED = "UNPARSED"
        const val OUTCOME_ERROR = "ERROR"

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        @Volatile
        private var activeInstance: WeakReference<GmailNotificationListenerService>? = null

        fun isEnabled(context: Context): Boolean {
            return NotificationManagerCompat.getEnabledListenerPackages(context)
                .contains(context.packageName)
        }

        /**
         * Requests Android to rebind the listener service when access is granted
         * but the service is not currently connected (e.g. after app update or process kill).
         * Returns true if a rebind request was dispatched.
         */
        fun requestRebindIfEnabled(context: Context): Boolean {
            if (!isEnabled(context)) return false
            val appContext = context.applicationContext ?: context
            return try {
                requestRebind(ComponentName(appContext, GmailNotificationListenerService::class.java))
                true
            } catch (e: Exception) {
                Log.w(TAG, "requestRebind failed", e)
                false
            }
        }

        /**
         * Scans currently active Gmail notifications if the service is connected.
         * Returns true if the active scan was started, or false if the service is not connected
         * (in which case a rebind is requested when enabled).
         */
        fun scanActiveNotifications(context: Context): Boolean {
            val instance = activeInstance?.get()
            if (instance != null && _isConnected.value) {
                instance.scanActive(forceRescan = true)
                return true
            }
            requestRebindIfEnabled(context)
            return false
        }

        fun openSettings(context: Context) {
            val cn = ComponentName(context, GmailNotificationListenerService::class.java)
            val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).apply {
                    putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, cn.flattenToString())
                }
            } else {
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            }.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(intent)
            } catch (_: android.content.ActivityNotFoundException) {
                openFallbackListenerSettings(context)
            } catch (_: Exception) {
                openFallbackListenerSettings(context)
            }
        }

        private fun openFallbackListenerSettings(context: Context) {
            val fallback = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(fallback) }
                .onFailure { Log.w(TAG, "Unable to open notification listener settings", it) }
        }
    }
}
