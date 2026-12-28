package com.campusfold.tracker.data.pref

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import com.campusfold.tracker.core.money.CurrencyUtils
import com.campusfold.tracker.data.model.GmailSyncStats
import com.campusfold.tracker.data.model.ListenerDiagnosticEvent
import com.campusfold.tracker.data.security.KeystoreHelper
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart

val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "campus_fold_prefs")

class AppPreferences(private val context: Context) {

    companion object {
        private val LAST_SMS_SYNC = longPreferencesKey("last_sms_sync_timestamp")
        private val OVERALL_MONTHLY_BUDGET = doublePreferencesKey("overall_monthly_budget")
        private val OVERALL_MONTHLY_BUDGET_PAISE = longPreferencesKey("overall_monthly_budget_paise")
        private val SAVED_AI_MODEL_PATH = stringPreferencesKey("saved_ai_model_path")
        private val GMAIL_SYNC_EMAIL = stringPreferencesKey("gmail_sync_email")
        private val GMAIL_SYNC_APP_PASSWORD = stringPreferencesKey("gmail_sync_app_password")
        private val GMAIL_LAST_SYNC_TIMESTAMP = longPreferencesKey("gmail_last_sync_timestamp")
        private val GMAIL_UID_VALIDITY = longPreferencesKey("gmail_uid_validity")
        private val GMAIL_LAST_UID = longPreferencesKey("gmail_last_uid")
        private val AUTO_ACCEPT_AI_RESULTS = booleanPreferencesKey("auto_accept_ai_results")
        private val AI_FALLBACK_PARSING = booleanPreferencesKey("ai_fallback_parsing_enabled")
        private val AI_FALLBACK_ACCOUNTS = booleanPreferencesKey("ai_fallback_accounts_enabled")
        private val AI_FALLBACK_VENDORS = booleanPreferencesKey("ai_fallback_vendors_enabled")
        private val AI_FALLBACK_CATEGORIES = booleanPreferencesKey("ai_fallback_categories_enabled")
        private val HAS_COMPLETED_ONBOARDING = booleanPreferencesKey("has_completed_onboarding")
        private val USER_NAME = stringPreferencesKey("user_name")
        private val HIDE_BALANCES = booleanPreferencesKey("hide_balances")
        private val THEME_MODE = stringPreferencesKey("theme_mode") // "SYSTEM", "LIGHT", "DARK"
        private val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        private val SEED_COLOR_HEX = stringPreferencesKey("seed_color_hex")
        private val AMOLED_MODE = booleanPreferencesKey("amoled_mode")
        private val SYNC_GMAIL_ON_OPEN = booleanPreferencesKey("sync_gmail_on_open")
        private val AUTO_USE_BANK_BALANCES = booleanPreferencesKey("auto_use_bank_balances")
        private val CUSTOM_BANK_SENDERS = stringSetPreferencesKey("custom_bank_senders")
        private val SCAN_ALL_SENDERS = booleanPreferencesKey("scan_all_senders")
        private val DETAILED_DEBUG_LOGGING_ENABLED = booleanPreferencesKey("detailed_debug_logging_enabled")
        private val DETAILED_DEBUG_LOGGING_EXPIRES_AT = longPreferencesKey("detailed_debug_logging_expires_at")
        const val DETAILED_DEBUG_LOG_TTL_MS = 24L * 60L * 60L * 1000L
        private val NEWLINE_REGEX = Regex("[\\r\\n]+")
        private val STATEMENT_COLUMN_MAPPINGS_JSON = stringPreferencesKey("statement_column_mappings_json")
        private val GMAIL_LAST_SYNC_STATS_JSON = stringPreferencesKey("gmail_last_sync_stats_json")
        private val GMAIL_LISTENER_DIAGNOSTICS_JSON = stringPreferencesKey("gmail_listener_diagnostics_json")
        private const val MAX_LISTENER_DIAGNOSTICS = 15
        private val GMAIL_OAUTH_ACCESS_TOKEN = stringPreferencesKey("gmail_oauth_access_token")
        private val GMAIL_OAUTH_REFRESH_TOKEN = stringPreferencesKey("gmail_oauth_refresh_token")
        private val GMAIL_OAUTH_TOKEN_EXPIRY = longPreferencesKey("gmail_oauth_token_expiry")
        private val GMAIL_OAUTH_CLIENT_ID = stringPreferencesKey("gmail_oauth_client_id")
        private val GMAIL_HISTORY_ID = stringPreferencesKey("gmail_history_id")
        private val GMAIL_PKCE_VERIFIER = stringPreferencesKey("gmail_pkce_verifier")
        private val GMAIL_PKCE_STATE = stringPreferencesKey("gmail_pkce_state")

        @Volatile
        var onDetailedDebugLoggingExpired: (suspend (Context) -> Unit)? = null
    }

    // ─── Onboarding & Appearance Preferences ──────────────────────────────────

    val hasCompletedOnboarding: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[HAS_COMPLETED_ONBOARDING] ?: false
    }

    suspend fun isCompletedOnboardingSync(): Boolean {
        val prefs = context.dataStore.data.first()
        return prefs[HAS_COMPLETED_ONBOARDING] ?: false
    }

    suspend fun setCompletedOnboarding(completed: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[HAS_COMPLETED_ONBOARDING] = completed
        }
    }

    private fun encryptPrefValue(plain: String): String {
        if (plain.isEmpty()) return ""
        val enc = KeystoreHelper.encrypt(plain)
        check(!enc.startsWith("PLAIN:")) { "Android Keystore encryption unavailable; refusing to store plaintext secret" }
        return "ENC:$enc"
    }

    private fun decryptPrefValue(stored: String?): String? {
        if (stored.isNullOrBlank()) return null
        return when {
            stored.startsWith("ENC:") -> KeystoreHelper.decrypt(stored.removePrefix("ENC:"))
            stored.startsWith("PLAIN:") -> null
            else -> stored
        }
    }

    private suspend fun decryptAndMigratePrefValue(
        key: Preferences.Key<String>,
        stored: String?
    ): String? {
        if (stored.isNullOrBlank()) return null
        return when {
            stored.startsWith("ENC:") -> KeystoreHelper.decrypt(stored.removePrefix("ENC:"))
            stored.startsWith("PLAIN:") -> null
            else -> {
                // Migrate legacy unprefixed plaintext into ENC: format once on read.
                runCatching {
                    val encrypted = encryptPrefValue(stored)
                    context.dataStore.edit { preferences ->
                        if (preferences[key] == stored) {
                            preferences[key] = encrypted
                        }
                    }
                }
                stored
            }
        }
    }

    suspend fun migrateLegacyPlaintextPrefs() {
        val legacyKeys = listOf(USER_NAME, GMAIL_SYNC_EMAIL, GMAIL_OAUTH_CLIENT_ID)
        val prefs = context.dataStore.data.first()
        val toMigrate = LinkedHashMap<Preferences.Key<String>, Pair<String, String>>()
        for (key in legacyKeys) {
            val raw = prefs[key]
            if (!raw.isNullOrBlank() && !raw.startsWith("ENC:") && !raw.startsWith("PLAIN:")) {
                val encrypted = runCatching { encryptPrefValue(raw) }.getOrNull() ?: continue
                toMigrate[key] = raw to encrypted
            }
        }
        if (toMigrate.isEmpty()) return
        context.dataStore.edit { mutablePrefs ->
            for ((key, pair) in toMigrate) {
                val (expectedRaw, encrypted) = pair
                if (mutablePrefs[key] == expectedRaw) {
                    mutablePrefs[key] = encrypted
                }
            }
        }
    }

    val userName: Flow<String> = context.dataStore.data
        .onStart { runCatching { migrateLegacyPlaintextPrefs() } }
        .map { preferences ->
            decryptPrefValue(preferences[USER_NAME]) ?: ""
        }

    suspend fun getUserNameSync(): String {
        val prefs = context.dataStore.data.first()
        return decryptAndMigratePrefValue(USER_NAME, prefs[USER_NAME]) ?: ""
    }

    suspend fun setUserName(name: String) {
        val trimmed = name.trim()
        val encrypted = if (trimmed.isEmpty()) "" else encryptPrefValue(trimmed)
        context.dataStore.edit { preferences ->
            preferences[USER_NAME] = encrypted
        }
    }

    val hideBalances: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[HIDE_BALANCES] ?: false
    }

    suspend fun setHideBalances(hide: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[HIDE_BALANCES] = hide
        }
    }

    val themeMode: Flow<String> = context.dataStore.data.map { preferences ->
        val raw = preferences[THEME_MODE]?.trim()?.uppercase(java.util.Locale.ROOT)
        if (raw in setOf("SYSTEM", "DARK", "LIGHT")) raw!! else "SYSTEM"
    }

    suspend fun setThemeMode(mode: String) {
        val normalized = mode.trim().uppercase(java.util.Locale.ROOT).let {
            if (it in setOf("SYSTEM", "DARK", "LIGHT")) it else "SYSTEM"
        }
        context.dataStore.edit { preferences ->
            preferences[THEME_MODE] = normalized
        }
    }

    val dynamicColor: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[DYNAMIC_COLOR] ?: true
    }

    suspend fun setDynamicColor(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[DYNAMIC_COLOR] = enabled
        }
    }

    val seedColorHex: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[SEED_COLOR_HEX]?.takeIf { it.isNotBlank() }
            ?: com.campusfold.tracker.ui.theme.DEFAULT_SEED_COLOR_HEX
    }

    suspend fun setSeedColorHex(hex: String) {
        val normalized = hex.trim().uppercase(java.util.Locale.ROOT)
            .takeIf { it.isNotBlank() }
            ?: com.campusfold.tracker.ui.theme.DEFAULT_SEED_COLOR_HEX
        context.dataStore.edit { preferences ->
            preferences[SEED_COLOR_HEX] = normalized
        }
    }

    val amoledMode: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[AMOLED_MODE] ?: false
    }

    suspend fun setAmoledMode(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[AMOLED_MODE] = enabled
        }
    }

    val autoAcceptAiResults: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[AUTO_ACCEPT_AI_RESULTS] ?: false
    }

    suspend fun isAutoAcceptAiResultsSync(): Boolean {
        val prefs = context.dataStore.data.first()
        return prefs[AUTO_ACCEPT_AI_RESULTS] ?: false
    }

    suspend fun setAutoAcceptAiResults(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[AUTO_ACCEPT_AI_RESULTS] = enabled
        }
    }

    val aiFallbackParsingEnabled: Flow<Boolean> = context.dataStore.data.map { it[AI_FALLBACK_PARSING] ?: true }
    val aiFallbackAccountsEnabled: Flow<Boolean> = context.dataStore.data.map { it[AI_FALLBACK_ACCOUNTS] ?: true }
    val aiFallbackVendorsEnabled: Flow<Boolean> = context.dataStore.data.map { it[AI_FALLBACK_VENDORS] ?: true }
    val aiFallbackCategoriesEnabled: Flow<Boolean> = context.dataStore.data.map { it[AI_FALLBACK_CATEGORIES] ?: true }

    suspend fun isAiTaskEnabledSync(task: String): Boolean {
        val prefs = context.dataStore.data.first()
        return when (task) {
            "PARSE_UNSTRUCTURED" -> prefs[AI_FALLBACK_PARSING] ?: true
            "ACCOUNT_IDENTIFICATION", "ACCOUNT_IS_SAME" -> prefs[AI_FALLBACK_ACCOUNTS] ?: true
            "VENDOR_IS_SAME" -> prefs[AI_FALLBACK_VENDORS] ?: true
            "CATEGORIZE_VENDOR" -> prefs[AI_FALLBACK_CATEGORIES] ?: true
            else -> true
        }
    }

    suspend fun setAiTaskEnabled(task: String, enabled: Boolean) {
        context.dataStore.edit { prefs ->
            when (task) {
                "PARSE_UNSTRUCTURED" -> prefs[AI_FALLBACK_PARSING] = enabled
                "ACCOUNT_IDENTIFICATION", "ACCOUNT_IS_SAME" -> prefs[AI_FALLBACK_ACCOUNTS] = enabled
                "VENDOR_IS_SAME" -> prefs[AI_FALLBACK_VENDORS] = enabled
                "CATEGORIZE_VENDOR" -> prefs[AI_FALLBACK_CATEGORIES] = enabled
            }
        }
    }

    val gmailSyncEmail: Flow<String?> = context.dataStore.data
        .onStart { runCatching { migrateLegacyPlaintextPrefs() } }
        .map { preferences ->
            decryptPrefValue(preferences[GMAIL_SYNC_EMAIL])
        }

    /**
     * Decrypts the Gmail app password with Android Keystore on flow emissions.
     * Returns null if decryption fails (never returns raw ciphertext or PLAIN: fallback).
     */
    val gmailSyncAppPassword: Flow<String?> = context.dataStore.data.map { preferences ->
        val raw = preferences[GMAIL_SYNC_APP_PASSWORD]
        if (raw.isNullOrBlank() || raw.startsWith("PLAIN:")) null
        else KeystoreHelper.decrypt(raw)
    }.flowOn(Dispatchers.IO)

    val isKeystoreDecryptionFailed: Flow<Boolean> = context.dataStore.data.map { preferences ->
        val raw = preferences[GMAIL_SYNC_APP_PASSWORD]
        if (!raw.isNullOrBlank()) {
            raw.startsWith("PLAIN:") || KeystoreHelper.decrypt(raw) == null
        } else {
            false
        }
    }.flowOn(Dispatchers.IO)

    val gmailLastSyncTimestamp: Flow<Long> = context.dataStore.data.map { preferences ->
        preferences[GMAIL_LAST_SYNC_TIMESTAMP] ?: 0L
    }

    val gmailSyncStats: Flow<GmailSyncStats?> = context.dataStore.data.map { preferences ->
        val jsonStr = preferences[GMAIL_LAST_SYNC_STATS_JSON]
        if (!jsonStr.isNullOrBlank()) {
            try {
                val obj = org.json.JSONObject(jsonStr)
                val err = obj.optString("lastError", "").takeIf { it.isNotBlank() }
                GmailSyncStats(
                    timestamp = obj.optLong("timestamp", 0L),
                    emailsFetched = obj.optInt("fetched", 0),
                    filteredOut = obj.optInt("filteredOut", 0),
                    parsed = obj.optInt("parsed", 0),
                    sentToReview = obj.optInt("sentToReview", 0),
                    saved = obj.optInt("saved", 0),
                    lastError = err,
                    source = obj.optString("source", "BACKGROUND"),
                    lastAttemptResult = obj.optString("lastAttemptResult", if (err == null) "COMPLETED" else "FAILED"),
                    lastSuccessTimestamp = obj.optLong("lastSuccessTimestamp", if (err == null) obj.optLong("timestamp", 0L) else 0L)
                )
            } catch (_: Exception) {
                null
            }
        } else null
    }

    suspend fun setGmailSyncStats(stats: GmailSyncStats) {
        val json = org.json.JSONObject().apply {
            put("timestamp", stats.timestamp)
            put("fetched", stats.emailsFetched)
            put("filteredOut", stats.filteredOut)
            put("parsed", stats.parsed)
            put("sentToReview", stats.sentToReview)
            put("saved", stats.saved)
            put("lastError", stats.lastError ?: "")
            put("source", stats.source)
            put("lastAttemptResult", stats.lastAttemptResult)
            put("lastSuccessTimestamp", stats.lastSuccessTimestamp)
        }.toString()
        context.dataStore.edit { preferences ->
            preferences[GMAIL_LAST_SYNC_STATS_JSON] = json
        }
    }

    // ─── Gmail Notification Listener Diagnostics (Redacted, max 15) ──────────

    val gmailListenerDiagnostics: Flow<List<ListenerDiagnosticEvent>> = context.dataStore.data.map { preferences ->
        parseListenerDiagnostics(preferences[GMAIL_LISTENER_DIAGNOSTICS_JSON])
    }

    suspend fun appendListenerDiagnostic(event: ListenerDiagnosticEvent) {
        val sanitized = ListenerDiagnosticEvent(
            timestamp = event.timestamp,
            outcome = event.outcome.trim().take(32),
            detail = event.detail.replace(NEWLINE_REGEX, " ").trim().take(80)
        )
        context.dataStore.edit { preferences ->
            val current = parseListenerDiagnostics(preferences[GMAIL_LISTENER_DIAGNOSTICS_JSON]).toMutableList()
            current.add(0, sanitized)
            val trimmed = current.take(MAX_LISTENER_DIAGNOSTICS)
            val array = org.json.JSONArray()
            for (item in trimmed) {
                array.put(
                    org.json.JSONObject().apply {
                        put("timestamp", item.timestamp)
                        put("outcome", item.outcome)
                        put("detail", item.detail)
                    }
                )
            }
            preferences[GMAIL_LISTENER_DIAGNOSTICS_JSON] = array.toString()
        }
    }

    suspend fun clearListenerDiagnostics() {
        context.dataStore.edit { preferences ->
            preferences.remove(GMAIL_LISTENER_DIAGNOSTICS_JSON)
        }
    }

    private fun parseListenerDiagnostics(jsonStr: String?): List<ListenerDiagnosticEvent> {
        if (jsonStr.isNullOrBlank()) return emptyList()
        return try {
            val array = org.json.JSONArray(jsonStr)
            val result = ArrayList<ListenerDiagnosticEvent>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                result.add(
                    ListenerDiagnosticEvent(
                        timestamp = obj.optLong("timestamp", 0L),
                        outcome = obj.optString("outcome", "UNKNOWN"),
                        detail = obj.optString("detail", "")
                    )
                )
            }
            result
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun getGmailCredentialsSync(): Pair<String?, String?> {
        val prefs = context.dataStore.data.first()
        val rawPassword = prefs[GMAIL_SYNC_APP_PASSWORD]
        val decryptedPassword = if (rawPassword.isNullOrBlank() || rawPassword.startsWith("PLAIN:")) null
        else KeystoreHelper.decrypt(rawPassword)
        return Pair(decryptAndMigratePrefValue(GMAIL_SYNC_EMAIL, prefs[GMAIL_SYNC_EMAIL]), decryptedPassword)
    }

    suspend fun saveGmailCredentials(email: String, appPassword: String) {
        val sanitizedPassword = appPassword.replace(" ", "").trim()
        val encryptedPassword = KeystoreHelper.encrypt(sanitizedPassword)
        check(!encryptedPassword.startsWith("PLAIN:")) { "Android Keystore encryption unavailable; refusing to store plaintext password" }
        val encryptedEmail = encryptPrefValue(email.trim())
        context.dataStore.edit { preferences ->
            preferences[GMAIL_SYNC_EMAIL] = encryptedEmail
            preferences[GMAIL_SYNC_APP_PASSWORD] = encryptedPassword
        }
    }

    suspend fun clearGmailCredentials() {
        context.dataStore.edit { preferences ->
            preferences.remove(GMAIL_SYNC_EMAIL)
            preferences.remove(GMAIL_SYNC_APP_PASSWORD)
        }
    }

    suspend fun setGmailLastSyncTimestamp(timestamp: Long) {
        context.dataStore.edit { preferences ->
            preferences[GMAIL_LAST_SYNC_TIMESTAMP] = timestamp
        }
    }

    val savedAiModelPath: Flow<String?> = context.dataStore.data.map { preferences ->
        preferences[SAVED_AI_MODEL_PATH]
    }

    suspend fun setSavedAiModelPath(path: String?) {
        context.dataStore.edit { preferences ->
            if (path != null) {
                preferences[SAVED_AI_MODEL_PATH] = path
            } else {
                preferences.remove(SAVED_AI_MODEL_PATH)
            }
        }
    }

    suspend fun getSavedAiModelPathSync(): String? {
        val prefs = context.dataStore.data.first()
        return prefs[SAVED_AI_MODEL_PATH]
    }

    suspend fun getGmailUidSyncState(): Pair<Long, Long> {
        val prefs = context.dataStore.data.first()
        val uidValidity = prefs[GMAIL_UID_VALIDITY] ?: 0L
        val lastUid = prefs[GMAIL_LAST_UID] ?: 0L
        return Pair(uidValidity, lastUid)
    }

    suspend fun setGmailUidSyncState(uidValidity: Long, lastUid: Long) {
        context.dataStore.edit { preferences ->
            preferences[GMAIL_UID_VALIDITY] = uidValidity
            preferences[GMAIL_LAST_UID] = lastUid
        }
    }

    suspend fun resetGmailUidSyncState() {
        context.dataStore.edit { preferences ->
            preferences[GMAIL_LAST_UID] = 0L
        }
    }

    // ─── Gmail REST API + OAuth 2.0 PKCE Storage ─────────────────────────────

    val gmailOAuthConnected: Flow<Boolean> = context.dataStore.data.map { preferences ->
        !preferences[GMAIL_OAUTH_REFRESH_TOKEN].isNullOrBlank()
    }

    val gmailOAuthClientId: Flow<String?> = context.dataStore.data
        .onStart { runCatching { migrateLegacyPlaintextPrefs() } }
        .map { preferences ->
            decryptPrefValue(preferences[GMAIL_OAUTH_CLIENT_ID])
        }

    suspend fun getGmailOAuthClientIdSync(): String? {
        val raw = context.dataStore.data.first()[GMAIL_OAUTH_CLIENT_ID]
        return decryptAndMigratePrefValue(GMAIL_OAUTH_CLIENT_ID, raw)?.trim()?.takeIf { it.isNotBlank() }
    }

    suspend fun setGmailOAuthClientId(clientId: String) {
        val trimmed = clientId.trim()
        val encrypted = if (trimmed.isBlank()) null else encryptPrefValue(trimmed)
        context.dataStore.edit { preferences ->
            if (encrypted == null) preferences.remove(GMAIL_OAUTH_CLIENT_ID)
            else preferences[GMAIL_OAUTH_CLIENT_ID] = encrypted
        }
    }

    suspend fun saveGmailPkceSession(verifier: String, state: String) {
        val encVerifier = encryptPrefValue(verifier)
        val encState = encryptPrefValue(state)
        context.dataStore.edit { preferences ->
            preferences[GMAIL_PKCE_VERIFIER] = encVerifier
            preferences[GMAIL_PKCE_STATE] = encState
        }
    }

    suspend fun getAndClearGmailPkceSession(): Pair<String?, String?> {
        val prefs = context.dataStore.data.first()
        val verifier = decryptPrefValue(prefs[GMAIL_PKCE_VERIFIER])
        val state = decryptPrefValue(prefs[GMAIL_PKCE_STATE])
        context.dataStore.edit { preferences ->
            preferences.remove(GMAIL_PKCE_VERIFIER)
            preferences.remove(GMAIL_PKCE_STATE)
        }
        return verifier to state
    }

    suspend fun saveGmailOAuthTokens(
        email: String?,
        accessToken: String,
        refreshToken: String?,
        expiresInSeconds: Long
    ) {
        val encAccess = KeystoreHelper.encrypt(accessToken)
        check(!encAccess.startsWith("PLAIN:")) { "Android Keystore encryption unavailable; refusing to store plaintext OAuth access token" }
        val encRefresh = refreshToken?.takeIf { it.isNotBlank() }?.let {
            val enc = KeystoreHelper.encrypt(it)
            check(!enc.startsWith("PLAIN:")) { "Android Keystore encryption unavailable; refusing to store plaintext OAuth refresh token" }
            enc
        }
        val encEmail = email?.takeIf { it.isNotBlank() }?.let { encryptPrefValue(it.trim()) }
        val expiryMillis = System.currentTimeMillis() + (expiresInSeconds * 1000L)
        context.dataStore.edit { preferences ->
            if (encEmail != null) {
                preferences[GMAIL_SYNC_EMAIL] = encEmail
            }
            preferences[GMAIL_OAUTH_ACCESS_TOKEN] = encAccess
            if (encRefresh != null) {
                preferences[GMAIL_OAUTH_REFRESH_TOKEN] = encRefresh
            }
            preferences[GMAIL_OAUTH_TOKEN_EXPIRY] = expiryMillis
        }
    }

    suspend fun getGmailOAuthTokensSync(): Triple<String?, String?, Long> {
        val prefs = context.dataStore.data.first()
        val rawAccess = prefs[GMAIL_OAUTH_ACCESS_TOKEN]
        val rawRefresh = prefs[GMAIL_OAUTH_REFRESH_TOKEN]
        val access = rawAccess?.takeIf { it.isNotBlank() && !it.startsWith("PLAIN:") }?.let {
            KeystoreHelper.decrypt(it)
        }
        val refresh = rawRefresh?.takeIf { it.isNotBlank() && !it.startsWith("PLAIN:") }?.let {
            KeystoreHelper.decrypt(it)
        }
        val expiry = prefs[GMAIL_OAUTH_TOKEN_EXPIRY] ?: 0L
        return Triple(access, refresh, expiry)
    }

    suspend fun clearGmailOAuthSession() {
        context.dataStore.edit { preferences ->
            preferences.remove(GMAIL_OAUTH_ACCESS_TOKEN)
            preferences.remove(GMAIL_OAUTH_REFRESH_TOKEN)
            preferences.remove(GMAIL_OAUTH_TOKEN_EXPIRY)
            preferences.remove(GMAIL_HISTORY_ID)
            preferences.remove(GMAIL_SYNC_EMAIL)
        }
    }

    suspend fun getGmailHistoryIdSync(): String? {
        return context.dataStore.data.first()[GMAIL_HISTORY_ID]?.takeIf { it.isNotBlank() }
    }

    suspend fun setGmailHistoryId(historyId: String?) {
        context.dataStore.edit { preferences ->
            if (historyId.isNullOrBlank()) preferences.remove(GMAIL_HISTORY_ID)
            else preferences[GMAIL_HISTORY_ID] = historyId
        }
    }

    val lastSmsSyncTimestamp: Flow<Long> = context.dataStore.data.map { preferences ->
        preferences[LAST_SMS_SYNC] ?: 0L
    }

    val overallMonthlyBudgetPaise: Flow<Long> = context.dataStore.data.map { preferences ->
        preferences[OVERALL_MONTHLY_BUDGET_PAISE]
            ?: preferences[OVERALL_MONTHLY_BUDGET]?.let { com.campusfold.tracker.core.money.CurrencyUtils.rupeesToPaise(it) }
            ?: 2_000_000L
    }

    val overallMonthlyBudget: Flow<Double> = overallMonthlyBudgetPaise.map { paise ->
        com.campusfold.tracker.core.money.CurrencyUtils.paiseToRupees(paise)
    }

    suspend fun setLastSmsSyncTimestamp(timestamp: Long) {
        context.dataStore.edit { preferences ->
            preferences[LAST_SMS_SYNC] = timestamp
        }
    }

    suspend fun setOverallMonthlyBudgetPaise(budgetPaise: Long) {
        context.dataStore.edit { preferences ->
            preferences[OVERALL_MONTHLY_BUDGET_PAISE] = budgetPaise
            preferences[OVERALL_MONTHLY_BUDGET] = com.campusfold.tracker.core.money.CurrencyUtils.paiseToRupees(budgetPaise)
        }
    }

    suspend fun setOverallMonthlyBudget(budget: Double) {
        setOverallMonthlyBudgetPaise(com.campusfold.tracker.core.money.CurrencyUtils.rupeesToPaise(budget))
    }

    suspend fun getOverallMonthlyBudgetPaiseSync(): Long {
        val prefs = context.dataStore.data.first()
        return prefs[OVERALL_MONTHLY_BUDGET_PAISE]
            ?: prefs[OVERALL_MONTHLY_BUDGET]?.let { com.campusfold.tracker.core.money.CurrencyUtils.rupeesToPaise(it) }
            ?: 2_000_000L
    }

    suspend fun getOverallMonthlyBudgetSync(): Double {
        return com.campusfold.tracker.core.money.CurrencyUtils.paiseToRupees(getOverallMonthlyBudgetPaiseSync())
    }

    // ─── Budget Alert Threshold Tracking (50, 70, 90, 100) ───────────────────

    suspend fun getCategoryAlertThresholdSync(yearMonth: String, categoryId: Long): Int {
        val key = intPreferencesKey("alert_${yearMonth}_cat_${categoryId}")
        val prefs = context.dataStore.data.first()
        return prefs[key] ?: 0
    }

    suspend fun setCategoryAlertThreshold(yearMonth: String, categoryId: Long, threshold: Int) {
        val key = intPreferencesKey("alert_${yearMonth}_cat_${categoryId}")
        context.dataStore.edit { preferences ->
            preferences[key] = threshold
        }
    }

    suspend fun getOverallAlertThresholdSync(yearMonth: String): Int {
        val key = intPreferencesKey("alert_${yearMonth}_overall")
        val prefs = context.dataStore.data.first()
        return prefs[key] ?: 0
    }

    suspend fun setOverallAlertThreshold(yearMonth: String, threshold: Int) {
        val key = intPreferencesKey("alert_${yearMonth}_overall")
        context.dataStore.edit { preferences ->
            preferences[key] = threshold
        }
    }

    // ─── Sync & Balance Engine Settings (Parts 6 & 7) ─────────────────────────

    val syncGmailOnOpen: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[SYNC_GMAIL_ON_OPEN] ?: true
    }

    suspend fun isSyncGmailOnOpenSync(): Boolean {
        val prefs = context.dataStore.data.first()
        return prefs[SYNC_GMAIL_ON_OPEN] ?: true
    }

    suspend fun setSyncGmailOnOpen(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[SYNC_GMAIL_ON_OPEN] = enabled
        }
    }

    val autoUseBankBalances: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[AUTO_USE_BANK_BALANCES] ?: false
    }

    suspend fun isAutoUseBankBalancesSync(): Boolean {
        val prefs = context.dataStore.data.first()
        return prefs[AUTO_USE_BANK_BALANCES] ?: false
    }

    suspend fun setAutoUseBankBalances(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[AUTO_USE_BANK_BALANCES] = enabled
        }
    }

    val customBankSenders: Flow<Set<String>> = context.dataStore.data.map { preferences ->
        preferences[CUSTOM_BANK_SENDERS] ?: emptySet()
    }

    suspend fun getCustomBankSendersSync(): Set<String> {
        val prefs = context.dataStore.data.first()
        return prefs[CUSTOM_BANK_SENDERS] ?: emptySet()
    }

    suspend fun addCustomBankSender(senderOrDomain: String) {
        context.dataStore.edit { preferences ->
            val current = preferences[CUSTOM_BANK_SENDERS]?.toMutableSet() ?: mutableSetOf()
            current.add(senderOrDomain.trim().lowercase())
            preferences[CUSTOM_BANK_SENDERS] = current
        }
    }

    suspend fun removeCustomBankSender(senderOrDomain: String) {
        context.dataStore.edit { preferences ->
            val current = preferences[CUSTOM_BANK_SENDERS]?.toMutableSet() ?: mutableSetOf()
            current.remove(senderOrDomain.trim().lowercase())
            preferences[CUSTOM_BANK_SENDERS] = current
        }
    }

    val scanAllSenders: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[SCAN_ALL_SENDERS] ?: false
    }

    suspend fun isScanAllSendersSync(): Boolean {
        val prefs = context.dataStore.data.first()
        return prefs[SCAN_ALL_SENDERS] ?: false
    }

    suspend fun setScanAllSenders(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[SCAN_ALL_SENDERS] = enabled
        }
    }

    val detailedDebugLoggingEnabled: Flow<Boolean> = context.dataStore.data.map { preferences ->
        val enabled = preferences[DETAILED_DEBUG_LOGGING_ENABLED] ?: false
        val expiresAt = preferences[DETAILED_DEBUG_LOGGING_EXPIRES_AT] ?: 0L
        enabled && (expiresAt == 0L || System.currentTimeMillis() < expiresAt)
    }

    val detailedDebugLoggingExpiresAt: Flow<Long> = context.dataStore.data.map { preferences ->
        preferences[DETAILED_DEBUG_LOGGING_EXPIRES_AT] ?: 0L
    }

    suspend fun getDetailedDebugLoggingExpiresAtSync(): Long {
        val prefs = context.dataStore.data.first()
        return prefs[DETAILED_DEBUG_LOGGING_EXPIRES_AT] ?: 0L
    }

    suspend fun isDetailedDebugLoggingEnabledSync(): Boolean {
        val prefs = context.dataStore.data.first()
        val enabled = prefs[DETAILED_DEBUG_LOGGING_ENABLED] ?: false
        if (!enabled) return false
        val expiresAt = prefs[DETAILED_DEBUG_LOGGING_EXPIRES_AT] ?: 0L
        if (expiresAt > 0L && System.currentTimeMillis() >= expiresAt) {
            context.dataStore.edit { mutablePrefs ->
                mutablePrefs[DETAILED_DEBUG_LOGGING_ENABLED] = false
                mutablePrefs[DETAILED_DEBUG_LOGGING_EXPIRES_AT] = 0L
            }
            val expiredCallback = onDetailedDebugLoggingExpired
            if (expiredCallback != null) {
                expiredCallback.invoke(context)
            } else {
                runCatching {
                    val logFile = File(context.filesDir, "debug_logs/ingestion_log.jsonl")
                    if (logFile.exists()) {
                        logFile.delete()
                    }
                }
            }
            return false
        }
        return true
    }

    suspend fun setDetailedDebugLoggingEnabled(enabled: Boolean) {
        val now = System.currentTimeMillis()
        context.dataStore.edit { preferences ->
            preferences[DETAILED_DEBUG_LOGGING_ENABLED] = enabled
            preferences[DETAILED_DEBUG_LOGGING_EXPIRES_AT] = if (enabled) {
                now + DETAILED_DEBUG_LOG_TTL_MS
            } else {
                0L
            }
        }
    }

    val statementColumnMappingsJson: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[STATEMENT_COLUMN_MAPPINGS_JSON] ?: ""
    }

    suspend fun getStatementColumnMappingsJsonSync(): String {
        val prefs = context.dataStore.data.first()
        return prefs[STATEMENT_COLUMN_MAPPINGS_JSON] ?: ""
    }

    suspend fun setStatementColumnMappingsJson(json: String) {
        context.dataStore.edit { preferences ->
            preferences[STATEMENT_COLUMN_MAPPINGS_JSON] = json
        }
    }

    suspend fun clearAllPreferences() {
        context.dataStore.edit { preferences ->
            preferences.clear()
        }
    }
}
