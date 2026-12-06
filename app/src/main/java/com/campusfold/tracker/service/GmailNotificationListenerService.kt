package com.campusfold.tracker.service

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import com.campusfold.tracker.data.AppDatabase
import com.campusfold.tracker.data.TransactionRepository
import com.campusfold.tracker.data.ingest.IngestResult
import com.campusfold.tracker.data.ingest.MessageIngestor
import com.campusfold.tracker.data.model.GmailSyncStats
import com.campusfold.tracker.data.pref.AppPreferences
import com.campusfold.tracker.data.resolver.DefaultEntityResolver
import com.campusfold.tracker.parser.model.MessageSource
import com.campusfold.tracker.parser.model.RawMessage
import com.campusfold.tracker.util.BankEmailSyncConfig
import com.campusfold.tracker.util.CampusSmsParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import java.util.Collections

/**
 * Listens for incoming Gmail app notifications (`com.google.android.gm`) and
 * extracts bank transaction alerts locally without OAuth, IMAP, or App Passwords.
 */
class GmailNotificationListenerService : NotificationListenerService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val recentKeys = object : LinkedHashMap<String, Boolean>(MAX_RECENT_KEYS + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean {
            return size > MAX_RECENT_KEYS
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (sbn.packageName != GMAIL_PACKAGE) return

        val notification = sbn.notification ?: return
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.mapNotNull { it?.toString()?.trim() }
            ?.filter { it.isNotEmpty() }
            ?.joinToString("\n")
            .orEmpty()

        val body = when {
            bigText.isNotBlank() -> bigText
            text.isNotBlank() && textLines.isNotBlank() -> "$text\n$textLines"
            text.isNotBlank() -> text
            else -> textLines
        }.trim()

        if (title.isBlank() && body.isBlank()) return

        val dedupKey = "${sbn.key}|${title.hashCode()}|${body.hashCode()}"
        synchronized(recentKeys) {
            if (recentKeys.containsKey(dedupKey)) return
            recentKeys[dedupKey] = true
        }

        val postTime = if (sbn.postTime > 0L) sbn.postTime else System.currentTimeMillis()
        val subjectLine = body.lineSequence().firstOrNull()?.takeIf { it.isNotBlank() } ?: title

        serviceScope.launch {
            try {
                val appContext = applicationContext
                val prefs = AppPreferences(appContext)
                val customSenders = prefs.getCustomBankSendersSync()
                val scanAllSenders = prefs.isScanAllSendersSync()

                val combined = "$title\n$body"
                val senderLooksLikeBank = BankEmailSyncConfig.isBankSender(title, customSenders) ||
                    CampusSmsParser.detectBankName(combined, title) != null
                val subjectLooksLikeBank = BankEmailSyncConfig.isBankSubject(combined)

                if (!scanAllSenders && !(senderLooksLikeBank && subjectLooksLikeBank)) {
                    return@launch
                }
                if (scanAllSenders && !senderLooksLikeBank && !subjectLooksLikeBank) {
                    return@launch
                }

                val db = AppDatabase.getDatabase(appContext)
                val repo = TransactionRepository(db, prefs, appContext)
                val aiService = com.campusfold.tracker.ai.AiFallbackService(db.aiCacheDao(), prefs)
                    .takeIf { it.isAiAvailable() }
                val resolver = DefaultEntityResolver(
                    accountDao = db.accountDao(),
                    accountAliasDao = db.accountAliasDao(),
                    vendorDao = db.vendorDao(),
                    categoryDao = db.categoryDao(),
                    ruleDao = db.ruleDao(),
                    reviewItemDao = db.reviewItemDao(),
                    aiFallbackService = aiService,
                    appPreferences = prefs
                )
                val ingestor = MessageIngestor(db, resolver, repo, appContext, prefs, aiService)

                val rawMessage = RawMessage(
                    source = MessageSource.EMAIL,
                    sender = title.ifBlank { "Gmail" },
                    body = body.ifBlank { title },
                    timestamp = postTime,
                    sourceId = "gmail_notif_${sbn.id}_$postTime",
                    subject = subjectLine
                )

                val result = ingestor.ingest(rawMessage)
                val now = System.currentTimeMillis()
                val savedCount = if (result is IngestResult.Imported) 1 else 0
                val parsedCount = if (result is IngestResult.Imported || result is IngestResult.Enriched || result is IngestResult.BalanceUpdated) 1 else 0
                val reviewCount = if (result is IngestResult.Unparsed) 1 else 0

                prefs.setGmailLastSyncTimestamp(now)
                val prev = prefs.gmailSyncStats.firstOrNull()
                prefs.setGmailSyncStats(
                    GmailSyncStats(
                        timestamp = now,
                        emailsFetched = (prev?.emailsFetched ?: 0) + 1,
                        filteredOut = prev?.filteredOut ?: 0,
                        parsed = (prev?.parsed ?: 0) + parsedCount,
                        sentToReview = (prev?.sentToReview ?: 0) + reviewCount,
                        saved = (prev?.saved ?: 0) + savedCount,
                        lastError = null,
                        source = "NOTIFICATION",
                        lastAttemptResult = "COMPLETED",
                        lastSuccessTimestamp = now
                    )
                )
            } catch (e: Exception) {
                Log.e(TAG, "Error processing Gmail notification", e)
            }
        }
    }

    companion object {
        private const val TAG = "GmailNotifListener"
        private const val GMAIL_PACKAGE = "com.google.android.gm"
        private const val MAX_RECENT_KEYS = 200

        fun isEnabled(context: Context): Boolean {
            return NotificationManagerCompat.getEnabledListenerPackages(context)
                .contains(context.packageName)
        }

        fun openSettings(context: Context) {
            val cn = ComponentName(context, GmailNotificationListenerService::class.java)
            val intent = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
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
            } catch (_: Exception) {
                val fallback = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching { context.startActivity(fallback) }
                    .onFailure { Log.w(TAG, "Unable to open notification listener settings", it) }
            }
        }
    }
}
