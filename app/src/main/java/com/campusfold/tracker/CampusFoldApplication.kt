package com.campusfold.tracker

import android.app.Application
import android.content.Context
import com.campusfold.tracker.ai.LocalAiManager
import com.campusfold.tracker.data.pref.AppPreferences
import com.campusfold.tracker.service.GmailNotificationListenerService
import com.campusfold.tracker.util.DetailedIngestionLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class CampusFoldApplication : Application() {

    val container: AppContainer by lazy { AppContainer(this) }
    val applicationScope: CoroutineScope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.IO) }

    override fun onCreate() {
        super.onCreate()
        LocalAiManager.init(this)
        AppPreferences.onDetailedDebugLoggingExpired = { DetailedIngestionLog.clear(it) }
        DetailedIngestionLog.listenerConnectedProvider = { GmailNotificationListenerService.isConnected.value }
    }

    companion object {
        fun containerOrNull(context: Context): AppContainer? {
            return (context.applicationContext as? CampusFoldApplication)?.container
        }
    }
}
