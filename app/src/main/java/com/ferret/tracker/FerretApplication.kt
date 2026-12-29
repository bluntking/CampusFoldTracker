package com.ferret.tracker

import android.app.Application
import android.content.Context
import com.ferret.tracker.ai.LocalAiManager
import com.ferret.tracker.data.pref.AppPreferences
import com.ferret.tracker.service.GmailNotificationListenerService
import com.ferret.tracker.util.DetailedIngestionLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class FerretApplication : Application() {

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
            return (context.applicationContext as? FerretApplication)?.container
        }
    }
}
