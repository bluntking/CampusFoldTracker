package com.campusfold.tracker.util

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.campusfold.tracker.R
import com.campusfold.tracker.data.entity.TransactionEntity
import com.campusfold.tracker.data.entity.TransactionType
import java.text.NumberFormat
import java.util.Locale

object NotificationHelper {

    const val CHANNEL_ID = "campus_fold_transactions"

    fun createNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val name = context.getString(R.string.channel_name)
            val descriptionText = context.getString(R.string.channel_description)
            val importance = NotificationManager.IMPORTANCE_HIGH
            val channel = NotificationChannel(CHANNEL_ID, name, importance).apply {
                description = descriptionText
                enableVibration(true)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            }
            val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun createLaunchPendingIntent(
        context: Context,
        requestCode: Int,
        activityClass: Class<*>? = null
    ): PendingIntent? {
        val intent = if (activityClass != null) {
            Intent(context, activityClass)
        } else {
            context.packageManager.getLaunchIntentForPackage(context.packageName)
        } ?: return null
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildRedactedPublicNotification(
        context: Context,
        channelId: String,
        title: String,
        content: String,
        pendingIntent: PendingIntent?
    ): Notification {
        return NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(content)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()
    }

    fun showTransactionNotification(
        context: Context,
        transaction: TransactionEntity,
        categoryName: String = "Uncategorized",
        activityClass: Class<*>? = null
    ) {
        createNotificationChannel(context)

        val notificationId = if (transaction.id != 0L) transaction.id.toInt() else transaction.timestamp.toInt()
        val pendingIntent = createLaunchPendingIntent(context, notificationId, activityClass)

        val formatter = NumberFormat.getCurrencyInstance(Locale("en", "IN"))
        val formattedAmount = formatter.format(transaction.amount)
        val title = when (transaction.type) {
            TransactionType.INVESTMENT -> "Investment Tracked: $formattedAmount"
            TransactionType.INCOME -> "Money Received: $formattedAmount"
            TransactionType.CC_BILL_TRANSFER -> "CC Bill Payment: $formattedAmount"
            TransactionType.SPLIT_SETTLEMENT -> "Split Settlement: $formattedAmount"
            TransactionType.OWN_TRANSFER -> "Self Transfer: $formattedAmount"
            TransactionType.REFUND -> "Refund Received: $formattedAmount"
            TransactionType.ATM -> "ATM Withdrawal: $formattedAmount"
            TransactionType.EMI -> "EMI Payment: $formattedAmount"
            TransactionType.EXPENSE -> "Expense Tracked: $formattedAmount"
        }
        val publicTitle = when (transaction.type) {
            TransactionType.INVESTMENT -> "New investment recorded"
            TransactionType.INCOME -> "New income recorded"
            TransactionType.CC_BILL_TRANSFER -> "Credit card payment recorded"
            TransactionType.SPLIT_SETTLEMENT -> "Split settlement recorded"
            TransactionType.OWN_TRANSFER -> "Self transfer recorded"
            TransactionType.REFUND -> "Refund recorded"
            TransactionType.ATM -> "ATM withdrawal recorded"
            TransactionType.EMI -> "EMI payment recorded"
            TransactionType.EXPENSE -> "New transaction recorded"
        }
        val vendor = transaction.friendlyVendorName.ifBlank { transaction.rawMerchant }.ifBlank { "Unknown Merchant" }
        val cleanCategory = categoryName.ifBlank { "Uncategorized" }
        val content = "$vendor · $cleanCategory"

        val publicVersion = buildRedactedPublicNotification(
            context = context,
            channelId = CHANNEL_ID,
            title = publicTitle,
            content = "Open CampusFold to view details",
            pendingIntent = pendingIntent
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(content)
            .setStyle(NotificationCompat.BigTextStyle().bigText(content))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.notify(notificationId, notification)
    }

    fun showCustomNotification(
        context: Context,
        title: String,
        content: String,
        activityClass: Class<*>? = null
    ) {
        createNotificationChannel(context)

        val notificationId = System.currentTimeMillis().toInt()
        val pendingIntent = createLaunchPendingIntent(context, notificationId, activityClass)

        val publicVersion = buildRedactedPublicNotification(
            context = context,
            channelId = CHANNEL_ID,
            title = "CampusFold Activity",
            content = "Open CampusFold to view details",
            pendingIntent = pendingIntent
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(content)
            .setStyle(NotificationCompat.BigTextStyle().bigText(content))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.notify(notificationId, notification)
    }

    const val BUDGET_CHANNEL_ID = "campus_fold_budget_alerts"

    fun createBudgetNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val name = "CampusFold Budget Alerts"
            val descriptionText = "High-priority alerts when spending crosses 50%, 70%, 90%, or 100% of category or monthly budgets"
            val importance = NotificationManager.IMPORTANCE_HIGH
            val channel = NotificationChannel(BUDGET_CHANNEL_ID, name, importance).apply {
                description = descriptionText
                enableVibration(true)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            }
            val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)
        }
    }

    fun showBudgetAlertNotification(
        context: Context,
        title: String,
        content: String,
        notificationId: Int,
        activityClass: Class<*>? = null
    ) {
        createBudgetNotificationChannel(context)

        val pendingIntent = createLaunchPendingIntent(context, notificationId, activityClass)

        val publicVersion = buildRedactedPublicNotification(
            context = context,
            channelId = BUDGET_CHANNEL_ID,
            title = "CampusFold Budget Alert",
            content = "Open CampusFold to review your budget status",
            pendingIntent = pendingIntent
        )

        val notification = NotificationCompat.Builder(context, BUDGET_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(content)
            .setStyle(NotificationCompat.BigTextStyle().bigText(content))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.notify(notificationId, notification)
    }
}
