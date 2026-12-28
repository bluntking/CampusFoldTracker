package com.campusfold.tracker.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.campusfold.tracker.CampusFoldApplication
import com.campusfold.tracker.core.money.CurrencyUtils
import com.campusfold.tracker.data.AppDatabase
import com.campusfold.tracker.data.TransactionRepository
import com.campusfold.tracker.data.backup.BackupInvalidPassphraseException
import com.campusfold.tracker.data.backup.BackupPassphraseRequiredException
import com.campusfold.tracker.data.entity.*
import com.campusfold.tracker.data.ingest.InboxSmsScanner
import com.campusfold.tracker.data.model.*
import com.campusfold.tracker.data.pref.AppPreferences
import com.campusfold.tracker.data.resolver.AccountNormalizer
import com.campusfold.tracker.service.GmailNotificationListenerService
import com.campusfold.tracker.statement.ParsedStatement
import com.campusfold.tracker.statement.StatementColumnMapping
import com.campusfold.tracker.statement.StatementDuplicateMatcher
import com.campusfold.tracker.statement.StatementFileReader
import com.campusfold.tracker.statement.StatementImportSummary
import com.campusfold.tracker.statement.StatementImporter
import com.campusfold.tracker.statement.StatementParseResult
import com.campusfold.tracker.statement.StatementPreviewRow
import com.campusfold.tracker.statement.StatementTableParser
import com.campusfold.tracker.statement.StatementType
import com.campusfold.tracker.util.DetailedIngestionLog
import com.campusfold.tracker.util.IngestionLogEntry
import com.campusfold.tracker.util.LogFileStats
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed class StatementImportUiState {
    object Idle : StatementImportUiState()
    data class Parsing(val fileName: String) : StatementImportUiState()
    data class PasswordRequired(val fileName: String, val wrongPassword: Boolean = false) : StatementImportUiState()
    data class ColumnMapping(
        val fileName: String,
        val rows: List<List<String>>,
        val suggestedMapping: StatementColumnMapping,
        val preamble: String,
        val headerSignature: String,
        val matchedSavedMapping: Boolean,
        val accountLast4Hint: String? = null,
        val bankNameHint: String? = null
    ) : StatementImportUiState()
    data class Ready(
        val fileName: String,
        val statement: ParsedStatement,
        val previewRows: List<StatementPreviewRow>,
        val detectedAccountId: Long?,
        val selectedAccountId: Long?
    ) : StatementImportUiState()
    data class Importing(val fileName: String, val count: Int) : StatementImportUiState()
    data class Completed(val summary: StatementImportSummary) : StatementImportUiState()
    data class Error(val message: String) : StatementImportUiState()
}

sealed class BackupRestorePromptState {
    object Hidden : BackupRestorePromptState()
    data class ConfirmPlaintext(val uri: Uri) : BackupRestorePromptState()
    data class NeedsPassphrase(val uri: Uri, val errorMessage: String? = null) : BackupRestorePromptState()
    data class Importing(val uri: Uri) : BackupRestorePromptState()
}

class TransactionViewModel(application: Application) : AndroidViewModel(application) {

    private val db: AppDatabase
    private val repository: TransactionRepository
    private val prefs: AppPreferences

    // Transactions
    val allTransactions: StateFlow<List<TransactionEntity>>
    val allTransactionsWithSplits: StateFlow<List<TransactionWithSplits>>
    val totalMyExpense: StateFlow<Double>
    val totalGrossExpense: StateFlow<Double>
    val totalIncome: StateFlow<Double>

    // Categories & Budgets
    val categories: StateFlow<List<CategoryEntity>>
    val categorySpending: StateFlow<List<CategorySpending>>
    val monthCategorySpending: StateFlow<List<CategorySpending>>
    val monthVendorSpending: StateFlow<List<VendorSpendingItem>>
    val currentMonthTotalTrueSpend: StateFlow<Double>
    val overallMonthlyBudget: StateFlow<Double>

    // 'Where to Control' Actionable Insights
    val burnRateWarnings: StateFlow<List<BurnRateInsight>>
    val highFrequencyLeaks: StateFlow<List<HighFrequencyLeak>>

    private val _weekOverWeekSpike = MutableStateFlow<WeekOverWeekSpike?>(null)
    val weekOverWeekSpike = _weekOverWeekSpike.asStateFlow()

    // Vendor Mappings
    val vendorMappings: StateFlow<List<VendorMappingEntity>>

    // Persons (strictly normalized dynamic balances)
    val personsWithBalances: StateFlow<List<PersonWithBalance>>
    val allPersons: StateFlow<List<PersonEntity>>

    // Pending 1-tap settlement suggestions
    val pendingSuggestions: StateFlow<List<PendingSettlementSuggestionEntity>>

    // Unsettled split bills
    val allUnsettledBills: StateFlow<List<com.campusfold.tracker.data.model.UnsettledBillItem>>

    // Preferences
    val lastSmsSyncTimestamp: StateFlow<Long>
    val gmailSyncEmail: StateFlow<String?>
    val gmailSyncAppPassword: StateFlow<String?>
    val gmailLastSyncTimestamp: StateFlow<Long>
    val gmailSyncStats: StateFlow<com.campusfold.tracker.data.model.GmailSyncStats?>
    val keystoreDecryptionFailed: StateFlow<Boolean>

    // Gmail Notification Listener State
    private val _isGmailNotificationEnabled = MutableStateFlow(
        GmailNotificationListenerService.isEnabled(application)
    )
    val isGmailNotificationEnabled = _isGmailNotificationEnabled.asStateFlow()
    val isGmailListenerConnected: StateFlow<Boolean> = GmailNotificationListenerService.isConnected
    val listenerDiagnostics: StateFlow<List<ListenerDiagnosticEvent>>

    // Detailed Ingestion Debug Log
    val detailedDebugLoggingEnabled: StateFlow<Boolean>
    val detailedLogEntries: StateFlow<List<IngestionLogEntry>> = DetailedIngestionLog.recentEntriesFlow
    val detailedLogStats: StateFlow<LogFileStats> = DetailedIngestionLog.statsFlow

    // Bank Statement Importer State (URI kept strictly in memory; password never stored here)
    private var pendingStatementUri: Uri? = null
    private val _statementImportState = MutableStateFlow<StatementImportUiState>(StatementImportUiState.Idle)
    val statementImportState = _statementImportState.asStateFlow()

    private val _backupRestorePrompt = MutableStateFlow<BackupRestorePromptState>(BackupRestorePromptState.Hidden)
    val backupRestorePrompt = _backupRestorePrompt.asStateFlow()

    private val _isGmailSyncing = MutableStateFlow(false)
    val isGmailSyncing = _isGmailSyncing.asStateFlow()

    private val _gmailSyncProgress = MutableStateFlow<String?>(null)
    val gmailSyncProgress = _gmailSyncProgress.asStateFlow()

    // Accounts & Derived Balances (Part 6)
    val accounts: StateFlow<List<com.campusfold.tracker.data.entity.AccountEntity>>
    val derivedAccountBalances: StateFlow<List<DerivedAccountBalance>>
    val netBalanceOverview: StateFlow<NetBalanceOverview>

    // Sync state
    val smsWorkFlow: Flow<List<androidx.work.WorkInfo>>
    val isSyncing: StateFlow<Boolean>
    val syncGmailOnOpen: StateFlow<Boolean>
    val autoUseBankBalances: StateFlow<Boolean>
    val scanAllSenders: StateFlow<Boolean>
    val customBankSenders: StateFlow<Set<String>>

    // Duplicate Accounts & Merge Management
    val latestAutoMergeLog: StateFlow<MergeLogEntity?>
    val allActiveMergeLogs: StateFlow<List<MergeLogEntity>>
    private val _suggestedDuplicates = MutableStateFlow<List<com.campusfold.tracker.data.merge.DuplicatePair>>(emptyList())
    val suggestedDuplicates = _suggestedDuplicates.asStateFlow()

    // Onboarding & Theme Preferences
    val hasCompletedOnboarding: StateFlow<Boolean>
    val userName: StateFlow<String>
    val hideBalances: StateFlow<Boolean>
    val themeMode: StateFlow<String>
    val dynamicColor: StateFlow<Boolean>
    val seedColorHex: StateFlow<String>
    val amoledMode: StateFlow<Boolean>

    private val _dismissedAutoMergeLogId = MutableStateFlow<Long?>(null)
    val dismissedAutoMergeLogId = _dismissedAutoMergeLogId.asStateFlow()

    // Rules & AI Review Queue
    val allRules: StateFlow<List<RuleEntity>>
    val pendingReviewItems: StateFlow<List<ReviewItemEntity>>
    val autoAcceptAiResults: StateFlow<Boolean>
    val unparsedMessages: StateFlow<List<UnparsedMessageEntity>>
    val scanHistory: StateFlow<List<ScanHistoryEntity>>
    val aiFallbackParsingEnabled: StateFlow<Boolean>
    val aiFallbackAccountsEnabled: StateFlow<Boolean>
    val aiFallbackVendorsEnabled: StateFlow<Boolean>
    val aiFallbackCategoriesEnabled: StateFlow<Boolean>

    // Multi-Select State
    private val _isSelectionMode = MutableStateFlow(false)
    val isSelectionMode = _isSelectionMode.asStateFlow()

    private val _selectedTransactionIds = MutableStateFlow<Set<Long>>(emptySet())
    val selectedTransactionIds = _selectedTransactionIds.asStateFlow()

    private val _showArchivedAccounts = MutableStateFlow(false)
    val showArchivedAccounts = _showArchivedAccounts.asStateFlow()

    private var deletedTransactionsStash: List<TransactionEntity> = emptyList()

    // UI state
    private val _selectedFilter = MutableStateFlow("ALL")
    val selectedFilter = _selectedFilter.asStateFlow()

    val isScanning: StateFlow<Boolean>

    private val _smsScanStatus = MutableStateFlow<String?>(null)
    val smsScanStatus = _smsScanStatus.asStateFlow()
    private val _isScanningDirect = MutableStateFlow(false)
    private var smsScanJob: Job? = null
    private var lastReportedSmsWorkId: java.util.UUID? = null
    private var smsObserverInitialized = false
    private var lastSmsScanStartDateMillis: Long? = null

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage = _statusMessage.asStateFlow()

    val filteredTransactions: StateFlow<List<TransactionEntity>>
    val unallocatedHiddenSenderCredits: StateFlow<List<TransactionEntity>>

    init {
        val container = CampusFoldApplication.containerOrNull(application)
        db = container?.database ?: AppDatabase.getDatabase(application)
        prefs = container?.preferences ?: AppPreferences(application)
        repository = container?.repository ?: TransactionRepository(db, prefs, application)

        listenerDiagnostics = prefs.gmailListenerDiagnostics.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            emptyList()
        )

        detailedDebugLoggingEnabled = prefs.detailedDebugLoggingEnabled.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            false
        )

        // Ensure default pre-seeded categories & mappings exist and deduplicate rules
        viewModelScope.launch {
            repository.ensurePreseededData()
            repository.deduplicateExistingRules()
        }

        allTransactions = repository.allTransactions.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            emptyList()
        )

        allTransactionsWithSplits = repository.allTransactionsWithSplits.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            emptyList()
        )

        totalMyExpense = repository.totalMyExpense.map { it ?: 0.0 }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            0.0
        )

        totalGrossExpense = repository.totalGrossExpense.map { it ?: 0.0 }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            0.0
        )

        totalIncome = repository.totalIncome.map { it ?: 0.0 }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            0.0
        )

        categories = repository.allCategories.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            emptyList()
        )

        categorySpending = repository.categorySpending.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            emptyList()
        )

        monthCategorySpending = repository.getCurrentMonthCategorySpending().stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            emptyList()
        )

        monthVendorSpending = repository.getCurrentMonthVendorSpending().stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            emptyList()
        )

        currentMonthTotalTrueSpend = repository.getCurrentMonthTotalTrueSpend().stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            0.0
        )

        overallMonthlyBudget = repository.overallMonthlyBudget.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            20000.0
        )

        burnRateWarnings = repository.getBurnRateWarnings().stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            emptyList()
        )

        highFrequencyLeaks = repository.highFrequencyLeaks.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            emptyList()
        )

        viewModelScope.launch(Dispatchers.Default) {
            @OptIn(kotlinx.coroutines.FlowPreview::class)
            allTransactions.debounce(300L).collect {
                _weekOverWeekSpike.value = repository.calculateWeekOverWeekSpike()
            }
        }

        vendorMappings = repository.allVendorMappings.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            emptyList()
        )

        personsWithBalances = repository.personsWithBalances.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            emptyList()
        )

        allPersons = repository.allPersons.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            emptyList()
        )

        pendingSuggestions = repository.pendingSuggestions.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            emptyList()
        )

        allUnsettledBills = repository.allUnsettledBills.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            emptyList()
        )

        lastSmsSyncTimestamp = repository.lastSmsSyncTimestamp.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            0L
        )

        gmailSyncEmail = prefs.gmailSyncEmail.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            null
        )

        gmailSyncAppPassword = prefs.gmailSyncAppPassword.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            null
        )

        gmailLastSyncTimestamp = prefs.gmailLastSyncTimestamp.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            0L
        )

        gmailSyncStats = prefs.gmailSyncStats.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            null
        )

        keystoreDecryptionFailed = prefs.isKeystoreDecryptionFailed.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            false
        )

        accounts = repository.allAccounts.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            emptyList()
        )

        derivedAccountBalances = repository.derivedAccountBalances.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            emptyList()
        )

        netBalanceOverview = repository.netBalanceOverview.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            NetBalanceOverview()
        )

        syncGmailOnOpen = prefs.syncGmailOnOpen.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            true
        )

        autoUseBankBalances = prefs.autoUseBankBalances.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            false
        )

        scanAllSenders = prefs.scanAllSenders.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            false
        )

        customBankSenders = prefs.customBankSenders.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            emptySet()
        )

        val workManager = androidx.work.WorkManager.getInstance(application)
        smsWorkFlow = workManager.getWorkInfosForUniqueWorkFlow("sms_inbox_scan")

        isScanning = combine(
            _isScanningDirect,
            smsWorkFlow
        ) { directScanning, smsInfos ->
            val workerActive = smsInfos.any {
                it.state == androidx.work.WorkInfo.State.RUNNING ||
                    it.state == androidx.work.WorkInfo.State.ENQUEUED
            }
            directScanning || workerActive
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            false
        )

        isSyncing = isScanning

        viewModelScope.launch {
            smsWorkFlow.collect { infos ->
                val info = infos.firstOrNull {
                    it.state == androidx.work.WorkInfo.State.RUNNING ||
                        it.state == androidx.work.WorkInfo.State.ENQUEUED
                } ?: infos.firstOrNull()

                if (info == null) {
                    smsObserverInitialized = true
                    return@collect
                }

                val isFirstEmission = !smsObserverInitialized
                smsObserverInitialized = true

                val data = if (info.state == androidx.work.WorkInfo.State.RUNNING) info.progress else info.outputData
                val read = data.getInt(com.campusfold.tracker.worker.SmsScanWorker.PROGRESS_READ, 0)
                val added = data.getInt(com.campusfold.tracker.worker.SmsScanWorker.PROGRESS_ADDED, 0)
                val dupes = data.getInt(com.campusfold.tracker.worker.SmsScanWorker.PROGRESS_DUPLICATES, 0)
                val unparsed = data.getInt(com.campusfold.tracker.worker.SmsScanWorker.PROGRESS_UNPARSED, 0)
                val status = data.getString(com.campusfold.tracker.worker.SmsScanWorker.PROGRESS_STATUS)
                val errorType = data.getString(com.campusfold.tracker.worker.SmsScanWorker.KEY_ERROR_TYPE)
                val errorStep = data.getString(com.campusfold.tracker.worker.SmsScanWorker.KEY_ERROR_STEP)
                val errorMsg = data.getString(com.campusfold.tracker.worker.SmsScanWorker.KEY_ERROR_MESSAGE)

                when (info.state) {
                    androidx.work.WorkInfo.State.ENQUEUED -> {
                        _smsScanStatus.value = "SMS scan queued..."
                    }
                    androidx.work.WorkInfo.State.RUNNING -> {
                        _smsScanStatus.value = "Scanning SMS... $read read, $added imported"
                    }
                    androidx.work.WorkInfo.State.SUCCEEDED -> {
                        if (isFirstEmission) {
                            lastReportedSmsWorkId = info.id
                        } else {
                            val summary = buildString {
                                append("SMS scan done: $read read · $added imported · $dupes dupes · $unparsed unparsed")
                                if (read == 0) {
                                    val startMs = lastSmsScanStartDateMillis
                                    if (startMs != null) {
                                        val dateFmt = java.text.SimpleDateFormat("dd MMM yyyy", java.util.Locale.getDefault())
                                        append(". No SMS found after ${dateFmt.format(java.util.Date(startMs))}.")
                                    } else {
                                        append(". No SMS found after selected date.")
                                    }
                                }
                            }
                            _smsScanStatus.value = summary
                            if (lastReportedSmsWorkId != info.id) {
                                lastReportedSmsWorkId = info.id
                                _statusMessage.value = summary
                            }
                        }
                    }
                    androidx.work.WorkInfo.State.FAILED -> {
                        val msg = com.campusfold.tracker.worker.SmsScanWorker.formatScanFailureMessage(
                            status = status,
                            errorType = errorType,
                            errorStep = errorStep,
                            errorMessage = errorMsg
                        )
                        if (isFirstEmission) {
                            lastReportedSmsWorkId = info.id
                        } else {
                            _smsScanStatus.value = msg
                            if (lastReportedSmsWorkId != info.id) {
                                lastReportedSmsWorkId = info.id
                                _statusMessage.value = msg
                                if (status == null && errorMsg == null && errorType == null) {
                                    viewModelScope.launch(Dispatchers.IO) {
                                        DetailedIngestionLog.recordLifecycle(
                                            context = getApplication(),
                                            source = DetailedIngestionLog.SOURCE_WORKER,
                                            stage = "WORK_MANAGER_FAILED",
                                            summary = "WorkManager reported FAILED without outputData",
                                            metadata = mapOf(
                                                "workId" to info.id.toString(),
                                                "runAttemptCount" to info.runAttemptCount.toString(),
                                                "tags" to info.tags.joinToString(",")
                                            ),
                                            error = msg
                                        )
                                    }
                                }
                            }
                        }
                    }
                    androidx.work.WorkInfo.State.CANCELLED -> {
                        if (isFirstEmission) {
                            lastReportedSmsWorkId = info.id
                        } else {
                            val msg = "SMS scan cancelled."
                            _smsScanStatus.value = msg
                            if (lastReportedSmsWorkId != info.id) {
                                lastReportedSmsWorkId = info.id
                                _statusMessage.value = msg
                            }
                        }
                    }
                    else -> Unit
                }
            }
        }

        latestAutoMergeLog = repository.latestAutoMergeLog.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            null
        )

        allActiveMergeLogs = repository.allActiveMergeLogs.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            emptyList()
        )

        viewModelScope.launch(Dispatchers.Default) {
            @OptIn(kotlinx.coroutines.FlowPreview::class)
            accounts.debounce(300L).collect {
                refreshDuplicateAccounts()
            }
        }

        allRules = repository.allRules.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            emptyList()
        )

        pendingReviewItems = repository.pendingReviewItems.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            emptyList()
        )

        autoAcceptAiResults = prefs.autoAcceptAiResults.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            false
        )

        unparsedMessages = repository.allUnparsedMessages.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            emptyList()
        )

        scanHistory = repository.allScanHistory.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            emptyList()
        )

        aiFallbackParsingEnabled = prefs.aiFallbackParsingEnabled.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            true
        )

        aiFallbackAccountsEnabled = prefs.aiFallbackAccountsEnabled.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            true
        )

        aiFallbackVendorsEnabled = prefs.aiFallbackVendorsEnabled.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            true
        )

        aiFallbackCategoriesEnabled = prefs.aiFallbackCategoriesEnabled.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            true
        )

        hasCompletedOnboarding = repository.hasCompletedOnboarding.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            false
        )

        userName = repository.userName.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            ""
        )

        hideBalances = repository.hideBalances.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            false
        )

        themeMode = repository.themeMode.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            "SYSTEM"
        )

        dynamicColor = repository.dynamicColor.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            true
        )

        seedColorHex = repository.seedColorHex.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            com.campusfold.tracker.ui.theme.DEFAULT_SEED_COLOR_HEX
        )

        amoledMode = repository.amoledMode.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            false
        )

        filteredTransactions = combine(allTransactions, _selectedFilter) { list, filter ->
            when {
                filter == "EXPENSE" -> list.filter { it.type == TransactionType.EXPENSE }
                filter == "INCOME" -> list.filter { it.type == TransactionType.INCOME }
                filter == "INVESTMENT" -> list.filter { it.type == TransactionType.INVESTMENT }
                filter == "CC_BILL" -> list.filter { it.type == TransactionType.CC_BILL_TRANSFER }
                filter.startsWith("CATEGORY:") -> {
                    val rawCat = filter.removePrefix("CATEGORY:").substringBefore(":")
                    if (rawCat.equals("uncategorized", ignoreCase = true)) {
                        list.filter { it.categoryId == null }
                    } else {
                        val catId = rawCat.toLongOrNull()
                        if (catId != null) list.filter { it.categoryId == catId } else list
                    }
                }
                filter.startsWith("VENDOR:") -> {
                    val vendorName = filter.removePrefix("VENDOR:").trim()
                    list.filter {
                        it.friendlyVendorName.equals(vendorName, ignoreCase = true) ||
                        it.rawMerchant.contains(vendorName, ignoreCase = true)
                    }
                }
                else -> list
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

        unallocatedHiddenSenderCredits = allTransactions.map { list ->
            list.filter { it.type == TransactionType.INCOME && (it.friendlyVendorName.contains("Sender hidden") || it.rawMerchant == "Axis Gmail Credit") }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

        // Refresh Gmail Notification Listener permission status on startup
        refreshGmailNotificationStatus()
    }

    fun setFilter(filter: String) {
        _selectedFilter.value = filter
    }

    fun filterByCategory(categoryId: Long?, categoryName: String) {
        if (categoryId == null || categoryName.equals("Uncategorized", ignoreCase = true)) {
            _selectedFilter.value = "CATEGORY:uncategorized:Uncategorized"
        } else {
            _selectedFilter.value = "CATEGORY:${categoryId}:${categoryName}"
        }
    }

    fun filterByVendor(vendorName: String) {
        _selectedFilter.value = "VENDOR:${vendorName}"
    }

    val totalCreditCardAvailable: Double
        get() = derivedAccountBalances.value
            .filter { it.account.type == com.campusfold.tracker.data.entity.AccountType.CREDIT_CARD }
            .sumOf { it.availableCredit }

    // ─── Accounts CRUD ────────────────────────────────────────────────────────

    fun addAccount(
        name: String,
        bankName: String,
        accountType: String,
        last4: String,
        creditLimitOrBalance: Double,
        colorHex: String
    ) {
        viewModelScope.launch {
            val account = com.campusfold.tracker.data.entity.AccountEntity(
                name = name,
                bankName = bankName,
                accountType = accountType,
                last4 = last4,
                creditLimitOrBalance = creditLimitOrBalance,
                colorHex = colorHex
            )
            repository.addAccount(account)
            _statusMessage.value = "Account '$name' added."
        }
    }

    fun addAccount(
        name: String,
        bankName: String,
        type: com.campusfold.tracker.data.entity.AccountType,
        last4: String,
        creditLimitOrBalance: Double,
        colorHex: String
    ) = addAccount(name, bankName, type.name, last4, creditLimitOrBalance, colorHex)

    fun editAccount(
        id: Long,
        name: String,
        bankName: String,
        accountType: String,
        last4: String,
        creditLimitOrBalance: Double,
        colorHex: String
    ) {
        viewModelScope.launch {
            val account = com.campusfold.tracker.data.entity.AccountEntity(
                id = id,
                name = name,
                bankName = bankName,
                accountType = accountType,
                last4 = last4,
                creditLimitOrBalance = creditLimitOrBalance,
                colorHex = colorHex
            )
            repository.updateAccount(account)
            _statusMessage.value = "Account '$name' updated."
        }
    }

    fun editAccount(
        id: Long,
        name: String,
        bankName: String,
        type: com.campusfold.tracker.data.entity.AccountType,
        last4: String,
        creditLimitOrBalance: Double,
        colorHex: String
    ) = editAccount(id, name, bankName, type.name, last4, creditLimitOrBalance, colorHex)

    fun deleteAccount(account: com.campusfold.tracker.data.entity.AccountEntity) {
        viewModelScope.launch {
            repository.deleteAccount(account)
            _statusMessage.value = "Account '${account.name}' removed."
        }
    }

    // ─── Start Afresh: Reset All Transactions ─────────────────────────────────

    fun clearAllTransactionsAndReset() {
        viewModelScope.launch {
            repository.clearAllTransactionsAndReset()
            _statusMessage.value = "All transactions cleared. Fresh start active."
        }
    }

    // ─── Backup & Restore (Encrypted or Plaintext JSON) ──────────────────────

    fun exportBackup(
        context: android.content.Context,
        uri: android.net.Uri,
        passphrase: String? = null,
        includeRawSms: Boolean = false
    ) {
        viewModelScope.launch {
            val isEncrypted = !passphrase.isNullOrBlank()
            _statusMessage.value = if (isEncrypted) "Encrypting and exporting backup..." else "Exporting plaintext JSON backup..."
            val result = repository.exportBackup(
                context = context,
                uri = uri,
                passphrase = passphrase,
                includeRawSms = includeRawSms
            )
            result.onSuccess { stats ->
                val label = if (isEncrypted) "Encrypted backup saved!" else "Backup saved!"
                _statusMessage.value = "$label (${stats.transactionCount} txns, ${stats.splitCount} splits, ${stats.accountCount} accounts)"
            }.onFailure { e ->
                viewModelScope.launch(Dispatchers.IO) {
                    DetailedIngestionLog.recordError(
                        context = getApplication(),
                        source = DetailedIngestionLog.SOURCE_APP_ERROR,
                        step = "EXPORT_BACKUP",
                        throwable = e,
                        summary = "Backup export failed"
                    )
                }
                reportError("Export failed. Please try again.", e)
            }
        }
    }

    fun prepareImportBackup(context: android.content.Context, uri: android.net.Uri) {
        viewModelScope.launch {
            val isEncrypted = try {
                repository.isEncryptedBackup(context, uri)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            _backupRestorePrompt.value = if (isEncrypted) {
                BackupRestorePromptState.NeedsPassphrase(uri)
            } else {
                BackupRestorePromptState.ConfirmPlaintext(uri)
            }
        }
    }

    fun dismissBackupRestorePrompt() {
        _backupRestorePrompt.value = BackupRestorePromptState.Hidden
    }

    fun importBackup(
        context: android.content.Context,
        uri: android.net.Uri,
        passphrase: String? = null
    ) {
        viewModelScope.launch {
            _backupRestorePrompt.value = BackupRestorePromptState.Importing(uri)
            _statusMessage.value = "Restoring backup..."
            val result = repository.importBackup(context, uri, passphrase = passphrase)
            result.onSuccess { stats ->
                _backupRestorePrompt.value = BackupRestorePromptState.Hidden
                _statusMessage.value = "Backup restored! (${stats.transactionCount} txns, ${stats.splitCount} splits, ${stats.accountCount} accounts)"
            }.onFailure { e ->
                when (e) {
                    is BackupPassphraseRequiredException -> {
                        _backupRestorePrompt.value = BackupRestorePromptState.NeedsPassphrase(
                            uri = uri,
                            errorMessage = "Passphrase required to decrypt this backup."
                        )
                    }
                    is BackupInvalidPassphraseException -> {
                        _backupRestorePrompt.value = BackupRestorePromptState.NeedsPassphrase(
                            uri = uri,
                            errorMessage = "Incorrect passphrase or corrupted encrypted backup."
                        )
                    }
                    else -> {
                        _backupRestorePrompt.value = BackupRestorePromptState.Hidden
                        viewModelScope.launch(Dispatchers.IO) {
                            DetailedIngestionLog.recordError(
                                context = getApplication(),
                                source = DetailedIngestionLog.SOURCE_APP_ERROR,
                                step = "IMPORT_BACKUP",
                                throwable = e,
                                summary = "Backup restore failed"
                            )
                        }
                        reportError("Import failed. Please check the backup file.", e)
                    }
                }
            }
        }
    }

    // ─── Transaction CRUD & Split Recalculation ──────────────────────────────

    fun addManualTransaction(
        amount: Double,
        vendorName: String,
        categoryId: Long?,
        type: TransactionType = TransactionType.EXPENSE,
        paymentMode: String = "Cash/Manual",
        splits: List<SplitItemEntity> = emptyList(),
        description: String? = null
    ) {
        viewModelScope.launch {
            val tx = TransactionEntity(
                amount = amount,
                myActualShare = amount,
                type = type,
                paymentMode = paymentMode,
                rawMerchant = vendorName,
                friendlyVendorName = vendorName,
                categoryId = categoryId,
                timestamp = System.currentTimeMillis(),
                description = description
            )
            repository.addTransaction(tx, splits)
            _statusMessage.value = "Transaction added successfully."
        }
    }

    fun editTransaction(
        id: Long,
        amount: Double,
        vendorName: String,
        categoryId: Long?,
        type: TransactionType,
        paymentMode: String,
        splits: List<SplitItemEntity> = emptyList()
    ) {
        viewModelScope.launch {
            val existing = allTransactions.value.find { it.id == id }
                ?: repository.getTransactionWithSplits(id).firstOrNull()?.transaction
            if (existing == null) {
                _statusMessage.value = "Transaction not found."
                return@launch
            }
            val amountPaiseVal = CurrencyUtils.rupeesToPaise(amount)
            val updated = existing.copy(
                amountPaise = amountPaiseVal,
                friendlyVendorName = vendorName,
                categoryId = categoryId,
                type = type,
                paymentMode = paymentMode
            )

            // Recalculates splits and myActualShare cleanly
            repository.editTransactionWithSplits(updated, splits)
            _statusMessage.value = "Transaction updated and splits recalculated."
        }
    }

    fun deleteTransaction(transaction: TransactionEntity) {
        viewModelScope.launch {
            repository.deleteTransaction(transaction)
            _statusMessage.value = "Transaction deleted (associated splits removed automatically)."
        }
    }

    fun deleteTransaction(id: Long) = deleteTransactionById(id)

    fun addTransaction(tx: TransactionEntity) {
        viewModelScope.launch {
            repository.addTransaction(tx, emptyList())
            _statusMessage.value = "Transaction added successfully."
        }
    }

    fun deleteTransactionById(id: Long) {
        viewModelScope.launch {
            repository.deleteTransactionById(id)
            _statusMessage.value = "Transaction removed."
        }
    }

    fun toggleCcBillTransfer(transactionId: Long) {
        viewModelScope.launch {
            repository.toggleCcBillTransfer(transactionId)
            _statusMessage.value = "Toggled CC Bill Transfer status."
        }
    }

    fun getTransactionWithSplits(id: Long): Flow<TransactionWithSplits?> =
        repository.getTransactionWithSplits(id)

    fun getSplitsForTransaction(transactionId: Long): Flow<List<SplitItemEntity>> =
        repository.getSplitsForTransaction(transactionId)

    fun saveVendorMapping(rawSmsKeyword: String, friendlyName: String, categoryId: Long?) {
        saveVendorMappingForFuture(rawSmsKeyword, friendlyName, categoryId)
    }

    fun saveVendorMappingForFuture(rawKeyword: String, friendlyName: String, categoryId: Long?) {
        viewModelScope.launch {
            repository.addVendorMapping(
                VendorMappingEntity(
                    rawSmsKeyword = rawKeyword.trim(),
                    friendlyName = friendlyName.trim(),
                    categoryId = categoryId
                )
            )
            _statusMessage.value = "Saved mapping: '$rawKeyword' → '$friendlyName' for future SMS"
        }
    }

    fun updateTransactionWithSplits(
        transaction: TransactionEntity,
        splits: List<SplitItemEntity>
    ) {
        viewModelScope.launch {
            repository.editTransactionWithSplits(transaction, splits)
            _statusMessage.value = "Transaction and splits updated cleanly."
        }
    }

    fun editTransactionWithSplits(
        transaction: TransactionEntity,
        splits: List<SplitItemEntity>
    ) = updateTransactionWithSplits(transaction, splits)

    // ─── Category CRUD ────────────────────────────────────────────────────────

    fun addCategory(name: String, colorHex: String, monthlyBudget: Double) {
        viewModelScope.launch {
            repository.addCategory(CategoryEntity(name = name, colorHex = colorHex, monthlyBudget = monthlyBudget))
            _statusMessage.value = "Category '$name' created."
        }
    }

    fun editCategory(id: Long, name: String, colorHex: String, monthlyBudget: Double) {
        viewModelScope.launch {
            repository.updateCategory(CategoryEntity(id = id, name = name, colorHex = colorHex, monthlyBudget = monthlyBudget))
            _statusMessage.value = "Category '$name' updated."
        }
    }

    fun deleteCategory(category: CategoryEntity) {
        viewModelScope.launch {
            repository.deleteCategory(category)
            _statusMessage.value = "Category '${category.name}' deleted."
        }
    }

    // ─── Vendor Mapping CRUD ──────────────────────────────────────────────────

    fun addVendorMapping(rawSmsKeyword: String, friendlyName: String, categoryId: Long?) {
        viewModelScope.launch {
            repository.addVendorMapping(
                VendorMappingEntity(rawSmsKeyword = rawSmsKeyword, friendlyName = friendlyName, categoryId = categoryId)
            )
            _statusMessage.value = "Mapped '$rawSmsKeyword' to '$friendlyName'."
        }
    }

    fun editVendorMapping(id: Long, rawSmsKeyword: String, friendlyName: String, categoryId: Long?) {
        viewModelScope.launch {
            repository.updateVendorMapping(
                VendorMappingEntity(id = id, rawSmsKeyword = rawSmsKeyword, friendlyName = friendlyName, categoryId = categoryId)
            )
            _statusMessage.value = "Vendor mapping updated."
        }
    }

    fun deleteVendorMapping(mapping: VendorMappingEntity) {
        viewModelScope.launch {
            repository.deleteVendorMapping(mapping)
            _statusMessage.value = "Vendor mapping removed."
        }
    }

    // ─── Person CRUD ──────────────────────────────────────────────────────────

    fun addPerson(name: String, exactSmsAliases: String) {
        viewModelScope.launch {
            repository.addPerson(PersonEntity(name = name, exactSmsAliases = exactSmsAliases))
            _statusMessage.value = "Friend '$name' added."
        }
    }

    suspend fun createPersonSync(name: String, exactSmsAliases: String = ""): Long {
        return repository.addPerson(PersonEntity(name = name, exactSmsAliases = exactSmsAliases))
    }

    fun editPerson(id: Long, name: String, exactSmsAliases: String) {
        viewModelScope.launch {
            repository.updatePerson(PersonEntity(id = id, name = name, exactSmsAliases = exactSmsAliases))
            _statusMessage.value = "Friend profile updated."
        }
    }

    fun createPerson(name: String, exactSmsAliases: String = "") {
        addPerson(name, exactSmsAliases)
    }

    fun updatePerson(person: PersonEntity) {
        editPerson(person.id, person.name, person.exactSmsAliases)
    }

    fun deletePerson(person: PersonEntity) {
        viewModelScope.launch {
            repository.deletePerson(person)
            _statusMessage.value = "Friend removed (and associated splits removed)."
        }
    }

    // ─── Split Settlements ────────────────────────────────────────────────────

    fun recordSplitPayment(splitId: Long, paymentAmount: Double) {
        viewModelScope.launch {
            repository.recordSplitPayment(splitId, paymentAmount)
            _statusMessage.value = "Recorded payment of ₹$paymentAmount."
        }
    }

    fun markSplitSettled(splitId: Long, isSettled: Boolean) {
        viewModelScope.launch {
            repository.markSplitSettled(splitId, isSettled)
            _statusMessage.value = if (isSettled) "Marked as fully settled." else "Marked unsettled."
        }
    }

    // ─── FIFO Settlement Engine ──────────────────────────────────────────────

    fun settleAmountForPerson(
        personId: Long,
        amount: Double,
        onExcess: ((excess: Double, friendName: String) -> Unit)? = null
    ) {
        viewModelScope.launch {
            val result = repository.settleAmountForPerson(personId, amount)
            if (result.excessAmount > 0.0) {
                _statusMessage.value = "Settled ₹${result.settledAmount.toInt()} from ${result.friendName}. Overpayment of ₹${result.excessAmount.toInt()}!"
                onExcess?.invoke(result.excessAmount, result.friendName)
            } else {
                _statusMessage.value = "Settled ₹${result.settledAmount.toInt()} from ${result.friendName}. Remaining owed: ₹${result.remainingOwed.toInt()}"
            }
        }
    }

    fun logOverpaymentAsIncome(excessAmount: Double, friendName: String) {
        viewModelScope.launch {
            repository.logOverpaymentAsIncome(excessAmount, friendName)
            _statusMessage.value = "Logged excess ₹${excessAmount.toInt()} as general income / advance."
        }
    }

    // ─── 1-Tap 'Confirm & Save Alias' Suggestions ─────────────────────────────

    fun confirmAndSaveAlias(suggestionId: Long) {
        viewModelScope.launch {
            val result = repository.confirmAndSaveAlias(suggestionId)
            if (result != null) {
                _statusMessage.value = "Settled ₹${result.settledAmount.toInt()} from ${result.friendName} & saved alias for future SMS!"
            } else {
                _statusMessage.value = "Settlement applied."
            }
        }
    }

    fun confirmSettlementSuggestion(suggestionId: Long) {
        confirmAndSaveAlias(suggestionId)
    }

    fun dismissSettlementSuggestion(suggestionId: Long) {
        viewModelScope.launch {
            repository.dismissSettlementSuggestion(suggestionId)
            _statusMessage.value = "Settlement suggestion dismissed."
        }
    }

    fun applyHiddenCreditToFriend(transaction: TransactionEntity, personId: Long, friendName: String) {
        viewModelScope.launch {
            repository.settleAmountForPerson(personId, transaction.amount)
            repository.updateTransaction(
                transaction.copy(
                    type = TransactionType.SPLIT_SETTLEMENT,
                    friendlyVendorName = "Settlement from $friendName (Axis Gmail)"
                )
            )
            _statusMessage.value = "Applied ₹${transaction.amount.toInt()} credit towards $friendName's balance!"
        }
    }

    // ─── Split an Expense with Friends ────────────────────────────────────────

    fun splitExpense(transactionId: Long, splits: List<SplitItemEntity>) {
        viewModelScope.launch {
            val existing = allTransactions.value.find { it.id == transactionId } ?: return@launch
            repository.editTransactionWithSplits(existing, splits)
            _statusMessage.value = "Bill split updated! My share: ₹${(existing.amount - splits.sumOf { it.amountOwed }).toInt()}"
        }
    }

    // ─── Preferences & Budgets ───────────────────────────────────────────────

    fun setOverallMonthlyBudget(budget: Double) {
        viewModelScope.launch {
            repository.setOverallMonthlyBudget(budget)
            _statusMessage.value = "Overall monthly budget updated to ₹${budget.toInt()}."
        }
    }

    fun updateCategoryBudget(categoryId: Long, budget: Double) {
        viewModelScope.launch {
            repository.updateCategoryBudget(categoryId, budget)
            _statusMessage.value = "Category budget updated to ₹${budget.toInt()}."
        }
    }

    fun setCompletedOnboarding(completed: Boolean) {
        viewModelScope.launch {
            repository.setCompletedOnboarding(completed)
        }
    }

    fun setUserName(name: String) {
        viewModelScope.launch {
            repository.setUserName(name)
        }
    }

    fun setHideBalances(hide: Boolean) {
        viewModelScope.launch {
            repository.setHideBalances(hide)
        }
    }

    fun toggleHideBalances() {
        viewModelScope.launch {
            val current = hideBalances.value
            repository.setHideBalances(!current)
        }
    }

    fun setThemeMode(mode: String) {
        val normalized = when (mode.trim().uppercase(java.util.Locale.ROOT)) {
            "DARK" -> "DARK"
            "LIGHT" -> "LIGHT"
            else -> "SYSTEM"
        }
        viewModelScope.launch {
            repository.setThemeMode(normalized)
        }
    }

    fun setDynamicColor(enabled: Boolean) {
        viewModelScope.launch {
            repository.setDynamicColor(enabled)
        }
    }

    fun setSeedColorHex(hex: String) {
        viewModelScope.launch {
            repository.setSeedColorHex(hex)
        }
    }

    fun setAmoledMode(enabled: Boolean) {
        viewModelScope.launch {
            repository.setAmoledMode(enabled)
        }
    }

    fun refreshInsights() {
        viewModelScope.launch {
            _weekOverWeekSpike.value = repository.calculateWeekOverWeekSpike()
        }
    }

    // ─── Inbox Scanning ───────────────────────────────────────────────────────

    fun scanInboxFromDate(
        startDateMillis: Long,
        endDateMillis: Long = System.currentTimeMillis(),
        forceRescan: Boolean = false
    ) {
        lastSmsScanStartDateMillis = startDateMillis
        val dateFmt = java.text.SimpleDateFormat("dd MMM yyyy", java.util.Locale.getDefault())
        val dateStr = dateFmt.format(java.util.Date(startDateMillis))

        smsScanJob?.cancel()
        smsScanJob = viewModelScope.launch(Dispatchers.IO) {
            _isScanningDirect.value = true
            _smsScanStatus.value = "Scanning SMS from $dateStr..."
            _statusMessage.value = "Started SMS scan from $dateStr..."
            try {
                val res = InboxSmsScanner.scanInboxFromDate(
                    context = getApplication(),
                    repository = repository,
                    startDateMillis = startDateMillis,
                    endDateMillis = endDateMillis,
                    forceRescan = forceRescan,
                    traceSource = DetailedIngestionLog.SOURCE_SMS_SCAN,
                    isStopped = { !isActive },
                    onProgress = { read, added, _, _, _ ->
                        _smsScanStatus.value = "Scanning SMS... $read read, $added imported"
                    }
                )
                val finalMsg = when (res.status) {
                    "COMPLETED" -> buildString {
                        append("SMS scan done: ${res.totalRead} read · ${res.importedCount} imported · ${res.skippedDuplicates} dupes · ${res.unparsedCount} unparsed")
                        if (res.totalRead == 0) {
                            append(". No SMS found after $dateStr.")
                        }
                    }
                    "CANCELLED" -> "SMS scan cancelled."
                    else -> com.campusfold.tracker.worker.SmsScanWorker.formatScanFailureMessage(
                        status = res.status,
                        errorType = res.errorType,
                        errorStep = res.errorStep,
                        errorMessage = res.errorMessage
                    )
                }
                _smsScanStatus.value = finalMsg
                _statusMessage.value = finalMsg
            } catch (ce: CancellationException) {
                _smsScanStatus.value = "SMS scan cancelled."
                throw ce
            } catch (t: Throwable) {
                DetailedIngestionLog.recordError(
                    context = getApplication(),
                    source = DetailedIngestionLog.SOURCE_SMS_SCAN,
                    step = "VIEWMODEL_DIRECT_SCAN",
                    throwable = t,
                    summary = "In-process SMS scan threw unexpected error"
                )
                val errMsg = com.campusfold.tracker.worker.SmsScanWorker.formatScanFailureMessage(
                    status = "ERROR",
                    errorType = t.javaClass.simpleName,
                    errorStep = "DIRECT_SCAN",
                    errorMessage = t.localizedMessage ?: t.message ?: t.javaClass.name
                )
                _smsScanStatus.value = errMsg
                _statusMessage.value = errMsg
            } finally {
                _isScanningDirect.value = false
            }
        }
    }

    fun scanInbox(daysBack: Int = 90) {
        val startTime = System.currentTimeMillis() - (daysBack.toLong() * 24L * 60L * 60L * 1000L)
        scanInboxFromDate(startTime)
    }

    fun scanSmsFromDate(startDateMillis: Long, forceRescan: Boolean = true) {
        scanInboxFromDate(startDateMillis, forceRescan = forceRescan)
    }

    fun scanSmsMessages(monthsBack: Int) {
        scanInbox(monthsBack * 30)
    }

    fun rescanSms() {
        scanInbox(90)
    }

    fun reportStatusMessage(message: String) {
        _statusMessage.value = message
    }

    // ─── Gmail Notification Listener ──────────────────────────────────────────

    fun refreshGmailNotificationStatus() {
        val ctx = getApplication<Application>()
        val enabled = GmailNotificationListenerService.isEnabled(ctx)
        _isGmailNotificationEnabled.value = enabled
        if (enabled && !GmailNotificationListenerService.isConnected.value) {
            GmailNotificationListenerService.requestRebindIfEnabled(ctx)
        }
    }

    fun scanActiveGmailNotifications() {
        val ctx = getApplication<Application>()
        val enabled = GmailNotificationListenerService.isEnabled(ctx)
        _isGmailNotificationEnabled.value = enabled
        if (!enabled) {
            _statusMessage.value = "Notification Access is disabled. Tap Grant Access to enable Gmail tracking."
            return
        }
        val started = GmailNotificationListenerService.scanActiveNotifications(ctx)
        if (started) {
            _statusMessage.value = "Scanning active Gmail notifications..."
        } else {
            GmailNotificationListenerService.requestRebindIfEnabled(ctx)
            _statusMessage.value = "Listener is reconnecting. Please wait a moment and try again."
        }
    }

    fun clearListenerDiagnostics() {
        viewModelScope.launch {
            prefs.clearListenerDiagnostics()
            _statusMessage.value = "Listener activity log cleared."
        }
    }

    // ─── Detailed Ingestion Debug Log ─────────────────────────────────────────

    fun ensureDetailedLogsLoaded() {
        viewModelScope.launch(Dispatchers.IO) {
            DetailedIngestionLog.ensureLoaded(getApplication())
        }
    }

    fun setDetailedDebugLoggingEnabled(enabled: Boolean) {
        viewModelScope.launch {
            prefs.setDetailedDebugLoggingEnabled(enabled)
            _statusMessage.value = if (enabled) {
                "Detailed debug logging enabled for 24 hours."
            } else {
                "Detailed debug logging turned off."
            }
        }
    }

    fun exportDetailedLogs(uri: Uri) {
        viewModelScope.launch {
            try {
                val count = withContext(Dispatchers.IO) {
                    DetailedIngestionLog.exportToUri(getApplication(), uri)
                }
                _statusMessage.value = "Exported $count ingestion log entr${if (count == 1) "y" else "ies"}."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                viewModelScope.launch(Dispatchers.IO) {
                    DetailedIngestionLog.recordError(
                        context = getApplication(),
                        source = DetailedIngestionLog.SOURCE_APP_ERROR,
                        step = "EXPORT_DETAILED_LOG",
                        throwable = e,
                        summary = "Failed to export detailed ingestion log"
                    )
                }
                reportError("Failed to export ingestion log.", e)
            }
        }
    }

    fun shareDetailedLogs(context: android.content.Context) {
        viewModelScope.launch {
            try {
                val report = withContext(Dispatchers.IO) {
                    DetailedIngestionLog.buildShareableReport(context)
                }
                val sendIntent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(android.content.Intent.EXTRA_SUBJECT, "CampusFold Ingestion Debug Log")
                    putExtra(android.content.Intent.EXTRA_TEXT, report)
                }
                val chooser = android.content.Intent.createChooser(sendIntent, "Share Ingestion Log")
                if (context !is android.app.Activity) {
                    chooser.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(chooser)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                reportError("Unable to share ingestion log.", e)
            }
        }
    }

    fun clearDetailedLogs() {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    DetailedIngestionLog.clear(getApplication())
                }
                _statusMessage.value = "Detailed ingestion log cleared."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                reportError("Failed to clear ingestion log.", e)
            }
        }
    }

    fun openGmailNotificationSettings(context: android.content.Context) {
        GmailNotificationListenerService.openSettings(context)
    }

    // ─── Bank Statement Importer ──────────────────────────────────────────────

    fun loadBankStatement(uri: Uri, password: String? = null) {
        pendingStatementUri = uri
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            try {
                val fileName = withContext(Dispatchers.IO) {
                    StatementFileReader.resolveDisplayName(ctx, uri)
                }
                if (pendingStatementUri != uri) return@launch
                _statementImportState.value = StatementImportUiState.Parsing(fileName)

                val result = withContext(Dispatchers.IO) {
                    val savedMappings = StatementTableParser.decodeMappings(
                        prefs.getStatementColumnMappingsJsonSync()
                    )
                    StatementFileReader.parse(ctx, uri, password, savedMappings)
                }
                if (pendingStatementUri != uri) return@launch

                when (result) {
                    is StatementParseResult.Success -> {
                        val statement = result.statement
                        val (detectedAccountId, previewRows) = withContext(Dispatchers.IO) {
                            val allAccounts = db.accountDao().getAllAccountsSync()
                            val matchedId = findMatchingAccountId(statement, allAccounts)
                            val rows = StatementDuplicateMatcher.matchForAccount(
                                transactionDao = db.transactionDao(),
                                statement = statement,
                                targetAccountId = matchedId
                            )
                            matchedId to rows
                        }
                        if (pendingStatementUri != uri) return@launch
                        _statementImportState.value = StatementImportUiState.Ready(
                            fileName = fileName,
                            statement = statement,
                            previewRows = previewRows,
                            detectedAccountId = detectedAccountId,
                            selectedAccountId = detectedAccountId
                        )
                    }
                    is StatementParseResult.TableNeedsMapping -> {
                        _statementImportState.value = StatementImportUiState.ColumnMapping(
                            fileName = result.fileName,
                            rows = result.rows,
                            suggestedMapping = result.suggestedMapping,
                            preamble = result.preamble,
                            headerSignature = result.headerSignature,
                            matchedSavedMapping = result.matchedSavedMapping,
                            accountLast4Hint = result.accountLast4Hint,
                            bankNameHint = result.bankNameHint
                        )
                    }
                    is StatementParseResult.PasswordRequired -> {
                        _statementImportState.value = StatementImportUiState.PasswordRequired(
                            fileName = fileName,
                            wrongPassword = result.wrongPassword
                        )
                    }
                    is StatementParseResult.UnsupportedFormat -> {
                        _statementImportState.value = StatementImportUiState.Error(result.message)
                    }
                    is StatementParseResult.Error -> {
                        _statementImportState.value = StatementImportUiState.Error(result.message)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                withContext(Dispatchers.IO) {
                    DetailedIngestionLog.recordError(
                        context = ctx,
                        source = DetailedIngestionLog.SOURCE_STATEMENT_IMPORT,
                        step = "LOAD_STATEMENT",
                        throwable = e,
                        summary = "Failed to read bank statement"
                    )
                }
                if (pendingStatementUri == uri) {
                    _statementImportState.value = StatementImportUiState.Error(
                        e.message ?: "Failed to read bank statement."
                    )
                }
            }
        }
    }

    fun submitStatementPassword(password: String) {
        val uri = pendingStatementUri ?: return
        loadBankStatement(uri, password)
    }

    fun confirmStatementColumnMapping(
        mapping: StatementColumnMapping,
        rememberMapping: Boolean
    ) {
        val current = _statementImportState.value as? StatementImportUiState.ColumnMapping ?: return
        val ctx = getApplication<Application>()
        _statementImportState.value = StatementImportUiState.Parsing(current.fileName)

        viewModelScope.launch {
            try {
                if (rememberMapping && mapping.headerRow in current.rows.indices) {
                    withContext(Dispatchers.IO) {
                        val sig = StatementTableParser.signature(current.rows[mapping.headerRow])
                        if (sig.isNotBlank()) {
                            val existing = StatementTableParser.decodeMappings(
                                prefs.getStatementColumnMappingsJsonSync()
                            ).toMutableMap()
                            existing[sig] = mapping
                            prefs.setStatementColumnMappingsJson(StatementTableParser.encodeMappings(existing))
                        }
                    }
                }

                val result = withContext(Dispatchers.IO) {
                    StatementFileReader.parseTableWithMapping(
                        rows = current.rows,
                        mapping = mapping,
                        preamble = current.preamble,
                        fileName = current.fileName
                    )
                }

                when (result) {
                    is StatementParseResult.Success -> {
                        val statement = result.statement
                        val (detectedAccountId, previewRows) = withContext(Dispatchers.IO) {
                            val allAccounts = db.accountDao().getAllAccountsSync()
                            val matchedId = findMatchingAccountId(
                                statement = statement,
                                allAccounts = allAccounts,
                                fallbackLast4 = current.accountLast4Hint,
                                fallbackBankName = current.bankNameHint
                            )
                            val rows = StatementDuplicateMatcher.matchForAccount(
                                transactionDao = db.transactionDao(),
                                statement = statement,
                                targetAccountId = matchedId
                            )
                            matchedId to rows
                        }
                        _statementImportState.value = StatementImportUiState.Ready(
                            fileName = current.fileName,
                            statement = statement,
                            previewRows = previewRows,
                            detectedAccountId = detectedAccountId,
                            selectedAccountId = detectedAccountId
                        )
                    }
                    is StatementParseResult.UnsupportedFormat -> {
                        _statementImportState.value = StatementImportUiState.Error(result.message)
                    }
                    is StatementParseResult.Error -> {
                        _statementImportState.value = StatementImportUiState.Error(result.message)
                    }
                    is StatementParseResult.PasswordRequired -> {
                        _statementImportState.value = StatementImportUiState.PasswordRequired(current.fileName, result.wrongPassword)
                    }
                    is StatementParseResult.TableNeedsMapping -> {
                        _statementImportState.value = StatementImportUiState.ColumnMapping(
                            fileName = result.fileName,
                            rows = result.rows,
                            suggestedMapping = result.suggestedMapping,
                            preamble = result.preamble,
                            headerSignature = result.headerSignature,
                            matchedSavedMapping = result.matchedSavedMapping,
                            accountLast4Hint = result.accountLast4Hint,
                            bankNameHint = result.bankNameHint
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                withContext(Dispatchers.IO) {
                    DetailedIngestionLog.recordError(
                        context = ctx,
                        source = DetailedIngestionLog.SOURCE_STATEMENT_IMPORT,
                        step = "APPLY_COLUMN_MAPPING",
                        throwable = e,
                        summary = "Failed to parse table statement with selected column mapping"
                    )
                }
                _statementImportState.value = StatementImportUiState.Error(
                    e.message ?: "Failed to parse statement with selected columns."
                )
            }
        }
    }

    fun recomputeStatementDuplicates(accountId: Long?) {
        val current = _statementImportState.value as? StatementImportUiState.Ready ?: return
        viewModelScope.launch {
            try {
                val updatedRows = withContext(Dispatchers.IO) {
                    StatementDuplicateMatcher.matchForAccount(
                        transactionDao = db.transactionDao(),
                        statement = current.statement,
                        targetAccountId = accountId
                    )
                }
                val latest = _statementImportState.value
                if (latest is StatementImportUiState.Ready && latest.statement === current.statement) {
                    _statementImportState.value = latest.copy(
                        selectedAccountId = accountId,
                        previewRows = updatedRows
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                reportError("Failed to refresh duplicate matches.", e)
            }
        }
    }

    fun importStatementRows(
        selectedRows: List<StatementPreviewRow>,
        targetAccountId: Long?,
        createAccountHint: String?,
        updateClosingBalance: Boolean
    ) {
        val current = _statementImportState.value as? StatementImportUiState.Ready ?: return
        val count = selectedRows.count { it.isSelected }
        _statementImportState.value = StatementImportUiState.Importing(current.fileName, count)

        viewModelScope.launch {
            try {
                val summary = withContext(Dispatchers.IO) {
                    val importer = CampusFoldApplication.containerOrNull(getApplication())?.createStatementImporter()
                        ?: StatementImporter(db, context = getApplication())
                    importer.import(
                        statement = current.statement,
                        selectedRows = selectedRows,
                        targetAccountId = targetAccountId,
                        createAccountHint = createAccountHint,
                        updateClosingBalance = updateClosingBalance
                    )
                }
                pendingStatementUri = null
                _statementImportState.value = StatementImportUiState.Completed(summary)
                _statusMessage.value = buildString {
                    append("Imported ${summary.importedCount} transaction(s)")
                    if (summary.enrichedCount > 0) append(", enriched ${summary.enrichedCount}")
                    if (summary.balanceUpdated) append(", balance updated")
                    append(".")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                withContext(Dispatchers.IO) {
                    DetailedIngestionLog.recordError(
                        context = getApplication(),
                        source = DetailedIngestionLog.SOURCE_STATEMENT_IMPORT,
                        step = "IMPORT_STATEMENT_ROWS",
                        throwable = e,
                        summary = "Failed to import statement transactions"
                    )
                }
                _statementImportState.value = StatementImportUiState.Error(
                    e.message ?: "Failed to import statement transactions."
                )
            }
        }
    }

    fun dismissStatementImport() {
        pendingStatementUri = null
        _statementImportState.value = StatementImportUiState.Idle
    }

    private fun findMatchingAccountId(
        statement: ParsedStatement,
        allAccounts: List<AccountEntity>,
        fallbackLast4: String? = null,
        fallbackBankName: String? = null
    ): Long? {
        val last4 = (statement.accountLast4?.takeIf { it.isNotBlank() } ?: fallbackLast4)
            ?.filter { it.isDigit() }
            ?.takeLast(4)
        if (last4.isNullOrBlank()) return null
        val effectiveBankName = statement.bankName.ifBlank { fallbackBankName.orEmpty() }
        val bankKey = AccountNormalizer.normalizeBank(effectiveBankName).first
        val active = allAccounts.filter { !it.isArchived }
        val candidates = active.ifEmpty { allAccounts }

        val exactMatches = candidates.filter { acc ->
            acc.last4.filter { it.isDigit() }.takeLast(4) == last4 &&
                (bankKey.isBlank() ||
                    acc.bankKey == bankKey ||
                    AccountNormalizer.normalizeBank(acc.bankName).first == bankKey)
        }
        if (exactMatches.isEmpty()) return null
        if (exactMatches.size == 1) return exactMatches.first().id

        val preferCreditCard = statement.statementType == StatementType.CREDIT_CARD
        return exactMatches.firstOrNull {
            if (preferCreditCard) it.type == AccountType.CREDIT_CARD else it.type != AccountType.CREDIT_CARD
        }?.id ?: exactMatches.first().id
    }

    /**
     * Maps an incoming transfer (Income) directly to an Expense as a reimbursement.
     * Decreases the user's out-of-pocket share (myActualShare) on the expense and updates split balances.
     */
    fun linkIncomeToExpense(
        incomeTransactionId: Long,
        expenseTransactionId: Long,
        offsetAmount: Double? = null,
        onComplete: (() -> Unit)? = null
    ) {
        viewModelScope.launch {
            try {
                repository.linkIncomeToExpense(incomeTransactionId, expenseTransactionId, offsetAmount)
                _statusMessage.value = "✓ Successfully mapped income to expense reimbursement!"
                onComplete?.invoke()
            } catch (e: Exception) {
                _statusMessage.value = "Error mapping income to expense: ${e.message}"
            }
        }
    }

    fun unlinkTransaction(transactionId: Long, onComplete: (() -> Unit)? = null) {
        viewModelScope.launch {
            try {
                repository.unlinkTransaction(transactionId)
                _statusMessage.value = "✓ Successfully unlinked reimbursement!"
                onComplete?.invoke()
            } catch (e: Exception) {
                _statusMessage.value = "Error unlinking transaction: ${e.message}"
            }
        }
    }

    // ─── Rules Management ─────────────────────────────────────────────────────

    fun addRule(rule: RuleEntity, onComplete: ((Long) -> Unit)? = null) {
        viewModelScope.launch {
            try {
                val id = repository.addRule(rule)
                _statusMessage.value = "Rule saved"
                onComplete?.invoke(id)
            } catch (e: Exception) {
                _statusMessage.value = "Error creating rule: ${e.message}"
            }
        }
    }

    fun updateRule(rule: RuleEntity, onComplete: (() -> Unit)? = null) {
        viewModelScope.launch {
            try {
                repository.updateRule(rule)
                _statusMessage.value = "Rule updated"
                onComplete?.invoke()
            } catch (e: Exception) {
                _statusMessage.value = "Error updating rule: ${e.message}"
            }
        }
    }

    fun deleteRule(rule: RuleEntity, onComplete: (() -> Unit)? = null) {
        viewModelScope.launch {
            try {
                repository.deleteRule(rule)
                _statusMessage.value = "Rule deleted"
                onComplete?.invoke()
            } catch (e: Exception) {
                _statusMessage.value = "Error deleting rule: ${e.message}"
            }
        }
    }

    fun deleteRuleById(ruleId: Long, onComplete: (() -> Unit)? = null) {
        viewModelScope.launch {
            try {
                repository.deleteRuleById(ruleId)
                _statusMessage.value = "Rule deleted"
                onComplete?.invoke()
            } catch (e: Exception) {
                _statusMessage.value = "Error deleting rule: ${e.message}"
            }
        }
    }

    fun toggleRuleEnabled(ruleId: Long, enabled: Boolean, onComplete: (() -> Unit)? = null) {
        viewModelScope.launch {
            try {
                repository.toggleRuleEnabled(ruleId, enabled)
                _statusMessage.value = if (enabled) "Rule enabled" else "Rule disabled"
                onComplete?.invoke()
            } catch (e: Exception) {
                _statusMessage.value = "Error toggling rule: ${e.message}"
            }
        }
    }

    fun applyRuleToPastTransactions(ruleId: Long, onComplete: ((Int) -> Unit)? = null) {
        viewModelScope.launch {
            try {
                val count = repository.applyRuleToPastTransactions(ruleId)
                _statusMessage.value = "Rule applied to $count past transaction(s)"
                onComplete?.invoke(count)
            } catch (e: Exception) {
                _statusMessage.value = "Error applying rule: ${e.message}"
            }
        }
    }

    // ─── Review Items Management ───────────────────────────────────────────────

    fun acceptReviewItem(reviewItemId: Long, editedPayloadJson: String? = null, onComplete: (() -> Unit)? = null) {
        viewModelScope.launch {
            try {
                repository.acceptReviewItem(reviewItemId, editedPayloadJson)
                _statusMessage.value = "Item approved"
                onComplete?.invoke()
            } catch (e: Exception) {
                _statusMessage.value = "Error approving item: ${e.message}"
            }
        }
    }

    fun editReviewItem(reviewItemId: Long, newPayloadJson: String, onComplete: (() -> Unit)? = null) {
        viewModelScope.launch {
            try {
                repository.editReviewItem(reviewItemId, newPayloadJson)
                _statusMessage.value = "Item updated"
                onComplete?.invoke()
            } catch (e: Exception) {
                _statusMessage.value = "Error editing item: ${e.message}"
            }
        }
    }

    fun discardReviewItem(reviewItemId: Long, onComplete: (() -> Unit)? = null) {
        viewModelScope.launch {
            try {
                repository.discardReviewItem(reviewItemId)
                _statusMessage.value = "Item discarded"
                onComplete?.invoke()
            } catch (e: Exception) {
                _statusMessage.value = "Error discarding item: ${e.message}"
            }
        }
    }

    fun setAutoAcceptAiResults(enabled: Boolean) {
        viewModelScope.launch {
            try {
                prefs.setAutoAcceptAiResults(enabled)
                _statusMessage.value = if (enabled) "Auto-accept AI predictions enabled" else "Auto-accept AI predictions disabled"
            } catch (e: Exception) {
                reportError("Error updating AI setting.", e)
            }
        }
    }

    // ─── Duplicate Accounts & Merge Management ───────────────────────────────

    fun refreshDuplicateAccounts() {
        viewModelScope.launch {
            try {
                val (_, suggested) = repository.detectDuplicateAccounts()
                _suggestedDuplicates.value = suggested
            } catch (e: Exception) {
                android.util.Log.w("TransactionViewModel", "Error detecting duplicate accounts: ${e.message}")
            }
        }
    }

    fun dismissAutoMergeNotification(logId: Long) {
        _dismissedAutoMergeLogId.value = logId
    }

    fun undoMerge(mergeLogId: Long, onComplete: ((Boolean) -> Unit)? = null) {
        viewModelScope.launch {
            try {
                val success = repository.undoMerge(mergeLogId)
                if (success) {
                    _statusMessage.value = "✓ Merge undone. Restored original account and transactions."
                    refreshDuplicateAccounts()
                } else {
                    _statusMessage.value = "Unable to undo merge."
                }
                onComplete?.invoke(success)
            } catch (e: Exception) {
                _statusMessage.value = "Error undoing merge: ${e.message}"
            }
        }
    }

    fun mergeAccounts(
        survivingAccountId: Long,
        mergedAccountId: Long,
        overrideDisplayName: String? = null,
        overrideType: AccountType? = null,
        overrideLast4: String? = null,
        onComplete: (() -> Unit)? = null
    ) {
        viewModelScope.launch {
            try {
                repository.mergeAccounts(
                    survivingAccountId = survivingAccountId,
                    mergedAccountId = mergedAccountId,
                    mode = MergeMode.MANUAL,
                    overrideDisplayName = overrideDisplayName,
                    overrideType = overrideType,
                    overrideLast4 = overrideLast4
                )
                _statusMessage.value = "✓ Accounts merged successfully."
                refreshDuplicateAccounts()
                onComplete?.invoke()
            } catch (e: Exception) {
                _statusMessage.value = "Error merging accounts: ${e.message}"
            }
        }
    }

    fun markPairNotSame(accountIdA: Long, accountIdB: Long, onComplete: (() -> Unit)? = null) {
        viewModelScope.launch {
            try {
                repository.markPairNotSame(accountIdA, accountIdB)
                _suggestedDuplicates.value = _suggestedDuplicates.value.filterNot {
                    (it.accountA.id == accountIdA && it.accountB.id == accountIdB) ||
                    (it.accountA.id == accountIdB && it.accountB.id == accountIdA)
                }
                _statusMessage.value = "Marked as different accounts."
                onComplete?.invoke()
            } catch (e: Exception) {
                _statusMessage.value = "Error: ${e.message}"
            }
        }
    }

    fun dismissSuggestedDuplicate(pair: com.campusfold.tracker.data.merge.DuplicatePair) {
        _suggestedDuplicates.value = _suggestedDuplicates.value.filterNot {
            it.accountA.id == pair.accountA.id && it.accountB.id == pair.accountB.id
        }
    }

    fun getActiveMergeLogsForAccount(accountId: Long, onResult: (List<MergeLogEntity>) -> Unit) {
        viewModelScope.launch {
            try {
                val logs = repository.getActiveMergeLogsForAccount(accountId)
                onResult(logs)
            } catch (_: Exception) {
                onResult(emptyList())
            }
        }
    }

    fun countTransactionsForAccount(accountId: Long, onResult: (Int) -> Unit) {
        viewModelScope.launch {
            try {
                val count = repository.countTransactionsForAccount(accountId)
                onResult(count)
            } catch (_: Exception) {
                onResult(0)
            }
        }
    }

    // ─── Selection Mode & Bulk Actions ────────────────────────────────────────
    fun toggleSelectionMode() {
        _isSelectionMode.value = !_isSelectionMode.value
        if (!_isSelectionMode.value) {
            _selectedTransactionIds.value = emptySet()
        }
    }

    fun startSelectionWith(transactionId: Long) {
        _isSelectionMode.value = true
        _selectedTransactionIds.value = setOf(transactionId)
    }

    fun toggleTransactionSelected(transactionId: Long) {
        val current = _selectedTransactionIds.value.toMutableSet()
        if (current.contains(transactionId)) {
            current.remove(transactionId)
            if (current.isEmpty()) {
                _isSelectionMode.value = false
            }
        } else {
            current.add(transactionId)
        }
        _selectedTransactionIds.value = current
    }

    fun selectAllTransactions() {
        val allIds = filteredTransactions.value.map { it.id }.toSet()
        _selectedTransactionIds.value = allIds
    }

    fun clearTransactionSelection() {
        _selectedTransactionIds.value = emptySet()
        _isSelectionMode.value = false
    }

    fun bulkDeleteSelectedTransactions(onComplete: (() -> Unit)? = null) {
        val ids = _selectedTransactionIds.value.toList()
        if (ids.isEmpty()) return
        viewModelScope.launch {
            try {
                val deleted = repository.bulkDeleteTransactions(ids)
                deletedTransactionsStash = deleted
                _statusMessage.value = "Deleted ${deleted.size} transaction(s)."
                clearTransactionSelection()
                onComplete?.invoke()
            } catch (e: Exception) {
                _statusMessage.value = "Error deleting transactions: ${e.message}"
            }
        }
    }

    fun bulkRecategorizeSelectedTransactions(categoryId: Long?, onComplete: (() -> Unit)? = null) {
        val ids = _selectedTransactionIds.value.toList()
        if (ids.isEmpty()) return
        viewModelScope.launch {
            try {
                repository.bulkRecategorizeTransactions(ids, categoryId)
                _statusMessage.value = "Recategorized ${ids.size} transaction(s)."
                clearTransactionSelection()
                onComplete?.invoke()
            } catch (e: Exception) {
                _statusMessage.value = "Error recategorizing: ${e.message}"
            }
        }
    }

    fun bulkMoveSelectedTransactionsToAccount(accountId: Long, onComplete: (() -> Unit)? = null) {
        val ids = _selectedTransactionIds.value.toList()
        if (ids.isEmpty()) return
        viewModelScope.launch {
            try {
                repository.bulkMoveTransactionsToAccount(ids, accountId)
                _statusMessage.value = "Moved ${ids.size} transaction(s) to account."
                clearTransactionSelection()
                onComplete?.invoke()
            } catch (e: Exception) {
                _statusMessage.value = "Error moving transactions: ${e.message}"
            }
        }
    }

    fun bulkDeleteTransactions(ids: List<Long>, onComplete: (() -> Unit)? = null) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            try {
                val deleted = repository.bulkDeleteTransactions(ids)
                deletedTransactionsStash = deleted
                _statusMessage.value = "Deleted ${deleted.size} transaction(s)."
                onComplete?.invoke()
            } catch (e: Exception) {
                _statusMessage.value = "Error deleting transactions: ${e.message}"
            }
        }
    }

    fun bulkRecategorizeTransactions(ids: List<Long>, categoryId: Long?, onComplete: (() -> Unit)? = null) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            try {
                repository.bulkRecategorizeTransactions(ids, categoryId)
                _statusMessage.value = "Recategorized ${ids.size} transaction(s)."
                onComplete?.invoke()
            } catch (e: Exception) {
                _statusMessage.value = "Error recategorizing: ${e.message}"
            }
        }
    }

    fun bulkMoveTransactionsToAccount(ids: List<Long>, accountId: Long, onComplete: (() -> Unit)? = null) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            try {
                repository.bulkMoveTransactionsToAccount(ids, accountId)
                _statusMessage.value = "Moved ${ids.size} transaction(s) to account."
                onComplete?.invoke()
            } catch (e: Exception) {
                _statusMessage.value = "Error moving transactions: ${e.message}"
            }
        }
    }

    // ─── Single Transaction Manual Actions & Undo ─────────────────────────────
    fun deleteTransactionWithUndo(tx: TransactionEntity, onComplete: (() -> Unit)? = null) {
        viewModelScope.launch {
            try {
                repository.deleteTransaction(tx)
                deletedTransactionsStash = listOf(tx)
                _statusMessage.value = "Deleted transaction of ₹${tx.amount.toInt()}."
                onComplete?.invoke()
            } catch (e: Exception) {
                _statusMessage.value = "Error deleting transaction: ${e.message}"
            }
        }
    }

    fun undoLastDelete() {
        val stash = deletedTransactionsStash
        if (stash.isEmpty()) return
        viewModelScope.launch {
            try {
                repository.restoreTransactions(stash)
                deletedTransactionsStash = emptyList()
                _statusMessage.value = "✓ Restored ${stash.size} deleted item(s)."
            } catch (e: Exception) {
                _statusMessage.value = "Error restoring: ${e.message}"
            }
        }
    }

    fun mergeTransactions(survivingTxId: Long, duplicateTxId: Long, onComplete: (() -> Unit)? = null) {
        viewModelScope.launch {
            try {
                repository.mergeDuplicateTransactions(survivingTxId, duplicateTxId)
                _statusMessage.value = "✓ Transactions merged successfully."
                onComplete?.invoke()
            } catch (e: Exception) {
                _statusMessage.value = "Error merging transactions: ${e.message}"
            }
        }
    }

    // ─── Manual Account Actions ───────────────────────────────────────────────
    fun deleteAccountWithReassign(accountId: Long, targetAccountId: Long?, onComplete: (() -> Unit)? = null) {
        viewModelScope.launch {
            try {
                repository.deleteAccountWithReassign(accountId, targetAccountId)
                _statusMessage.value = "Account deleted and transactions reassigned."
                onComplete?.invoke()
            } catch (e: Exception) {
                _statusMessage.value = "Error removing account: ${e.message}"
            }
        }
    }

    fun toggleShowArchivedAccounts() {
        _showArchivedAccounts.value = !_showArchivedAccounts.value
    }

    fun setAccountArchived(accountId: Long, isArchived: Boolean) {
        viewModelScope.launch {
            try {
                repository.setAccountArchived(accountId, isArchived)
                _statusMessage.value = if (isArchived) "Account archived." else "Account unarchived."
            } catch (e: Exception) {
                _statusMessage.value = "Error: ${e.message}"
            }
        }
    }

    fun setAccountBalanceManually(accountId: Long, balancePaise: Long) {
        viewModelScope.launch {
            try {
                repository.setAccountBalanceManually(accountId, balancePaise)
                _statusMessage.value = "Manual balance updated."
            } catch (e: Exception) {
                _statusMessage.value = "Error: ${e.message}"
            }
        }
    }

    fun setAccountBalanceManually(accountId: Long, balanceRupees: Double) {
        setAccountBalanceManually(accountId, CurrencyUtils.rupeesToPaise(balanceRupees))
    }

    fun clearManualBalanceOverride(accountId: Long) {
        viewModelScope.launch {
            try {
                repository.clearManualBalanceOverride(accountId)
                _statusMessage.value = "Reverted to auto balance updates."
            } catch (e: Exception) {
                _statusMessage.value = "Error: ${e.message}"
            }
        }
    }

    // ─── Manual Vendor Actions ────────────────────────────────────────────────
    fun renameVendor(vendorId: Long, newName: String, onComplete: (() -> Unit)? = null) {
        viewModelScope.launch {
            try {
                repository.renameVendor(vendorId, newName)
                _statusMessage.value = "Vendor renamed."
                onComplete?.invoke()
            } catch (e: Exception) {
                _statusMessage.value = "Error: ${e.message}"
            }
        }
    }

    fun reassignVendorCategory(vendorId: Long, newCategoryId: Long?, onComplete: (() -> Unit)? = null) {
        viewModelScope.launch {
            try {
                repository.reassignVendorCategory(vendorId, newCategoryId)
                _statusMessage.value = "Vendor category reassigned."
                onComplete?.invoke()
            } catch (e: Exception) {
                _statusMessage.value = "Error: ${e.message}"
            }
        }
    }

    fun mergeVendors(survivingVendorId: Long, mergedVendorId: Long, survivingName: String, categoryId: Long?, onComplete: (() -> Unit)? = null) {
        viewModelScope.launch {
            try {
                repository.mergeVendors(survivingVendorId, mergedVendorId, survivingName, categoryId)
                _statusMessage.value = "Vendors merged successfully."
                onComplete?.invoke()
            } catch (e: Exception) {
                _statusMessage.value = "Error merging vendors: ${e.message}"
            }
        }
    }

    fun mergeVendors(survivingVendorId: Long, mergedVendorId: Long, onComplete: (() -> Unit)? = null) {
        val surviving = vendorMappings.value.find { it.id == survivingVendorId }
        val survivingName = surviving?.displayName ?: ""
        val categoryId = surviving?.categoryId
        mergeVendors(survivingVendorId, mergedVendorId, survivingName, categoryId, onComplete)
    }

    // ─── Manual Category Actions ──────────────────────────────────────────────
    fun deleteCategoryWithReassign(categoryId: Long, targetCategoryId: Long?, onComplete: (() -> Unit)? = null) {
        viewModelScope.launch {
            try {
                repository.deleteCategoryWithReassign(categoryId, targetCategoryId)
                _statusMessage.value = "Category deleted and transactions reassigned."
                onComplete?.invoke()
            } catch (e: Exception) {
                _statusMessage.value = "Error deleting category: ${e.message}"
            }
        }
    }

    fun mergeCategories(survivingCategoryId: Long, mergedCategoryId: Long, onComplete: (() -> Unit)? = null) {
        viewModelScope.launch {
            try {
                repository.mergeCategories(survivingCategoryId, mergedCategoryId)
                _statusMessage.value = "Categories merged successfully."
                onComplete?.invoke()
            } catch (e: Exception) {
                _statusMessage.value = "Error merging categories: ${e.message}"
            }
        }
    }

    fun setCategoryBudgetPaise(categoryId: Long, budgetPaise: Long) {
        viewModelScope.launch {
            try {
                repository.setCategoryBudget(categoryId, budgetPaise)
                _statusMessage.value = "Budget updated."
            } catch (e: Exception) {
                _statusMessage.value = "Error: ${e.message}"
            }
        }
    }

    // ─── Review Queue Batch Actions ───────────────────────────────────────────
    fun acceptAllHighConfidenceReviewItems(onComplete: ((Int) -> Unit)? = null) {
        viewModelScope.launch {
            try {
                val count = repository.acceptAllHighConfidenceReviewItems()
                _statusMessage.value = "Accepted $count high-confidence items."
                onComplete?.invoke(count)
            } catch (e: Exception) {
                _statusMessage.value = "Error: ${e.message}"
            }
        }
    }

    fun discardAllPendingReviewItems(onComplete: (() -> Unit)? = null) {
        viewModelScope.launch {
            try {
                repository.discardAllPendingReviewItems()
                _statusMessage.value = "Discarded all pending items."
                onComplete?.invoke()
            } catch (e: Exception) {
                _statusMessage.value = "Error: ${e.message}"
            }
        }
    }

    // ─── Unparsed Messages & Scan History & Rebuild ───────────────────────────
    fun deleteUnparsedMessage(id: Long) {
        viewModelScope.launch {
            try {
                repository.deleteUnparsedMessage(id)
                _statusMessage.value = "Unparsed message dismissed."
            } catch (e: Exception) {
                _statusMessage.value = "Error: ${e.message}"
            }
        }
    }

    fun rebuildFromScratch(onComplete: (() -> Unit)? = null) {
        viewModelScope.launch {
            try {
                repository.rebuildFromScratch()
                _statusMessage.value = "All transaction & scan data reset for rebuild."
                onComplete?.invoke()
            } catch (e: Exception) {
                _statusMessage.value = "Error rebuilding: ${e.message}"
            }
        }
    }

    // ─── AI Task Settings ─────────────────────────────────────────────────────
    fun setAiTaskEnabled(task: String, enabled: Boolean) {
        viewModelScope.launch {
            try {
                prefs.setAiTaskEnabled(task, enabled)
                _statusMessage.value = "AI setting updated for $task."
            } catch (e: Exception) {
                reportError("Error updating AI task setting.", e)
            }
        }
    }

    private fun reportError(userMessage: String, e: Throwable) {
        android.util.Log.w("TransactionViewModel", userMessage, e)
        _statusMessage.value = userMessage
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    // ─── Sync & Preference Toggles (Part 7 & 8) ────────────────────────────────
    fun setSyncGmailOnOpen(enabled: Boolean) {
        viewModelScope.launch {
            prefs.setSyncGmailOnOpen(enabled)
        }
    }

    fun setAutoUseBankBalances(enabled: Boolean) {
        viewModelScope.launch {
            prefs.setAutoUseBankBalances(enabled)
        }
    }

    fun setScanAllSenders(enabled: Boolean) {
        viewModelScope.launch {
            prefs.setScanAllSenders(enabled)
        }
    }

    fun addCustomBankSender(sender: String) {
        viewModelScope.launch {
            if (sender.isNotBlank()) {
                prefs.addCustomBankSender(sender)
            }
        }
    }

    fun removeCustomBankSender(sender: String) {
        viewModelScope.launch {
            prefs.removeCustomBankSender(sender)
        }
    }

    // ─── Anchors & Derived Balances (Part 6) ──────────────────────────────────
    fun updateAccountAnchor(
        accountId: Long,
        balancePaise: Long,
        owedPaise: Long,
        asOf: Long = System.currentTimeMillis(),
        source: BalanceSource = BalanceSource.MANUAL
    ) {
        viewModelScope.launch {
            repository.updateAccountAnchor(accountId, balancePaise, owedPaise, asOf, source)
        }
    }

    // ─── Friend-Paid & Repayment (Part 5) ──────────────────────────────────────
    fun addFriendPaidExpense(
        personId: Long,
        mySharePaise: Long,
        totalBillPaise: Long? = null,
        vendor: String,
        categoryId: Long? = null,
        timestamp: Long = System.currentTimeMillis(),
        note: String = ""
    ) {
        viewModelScope.launch {
            repository.addFriendPaidExpense(
                personId = personId,
                mySharePaise = mySharePaise,
                totalBillPaise = totalBillPaise,
                vendor = vendor,
                categoryId = categoryId,
                timestamp = timestamp,
                note = note
            )
        }
    }

    fun repayFriendDebt(
        personId: Long,
        accountId: Long,
        amountToPayPaise: Long,
        timestamp: Long = System.currentTimeMillis(),
        onComplete: ((RepaymentResult) -> Unit)? = null
    ) {
        viewModelScope.launch {
            val res = repository.repayFriendDebtPaise(personId, accountId, amountToPayPaise, timestamp)
            onComplete?.invoke(res)
        }
    }

    fun addManualTransaction(
        amountPaise: Long,
        type: TransactionType,
        accountId: Long?,
        toAccountId: Long? = null,
        vendor: String,
        categoryId: Long? = null,
        timestamp: Long = System.currentTimeMillis(),
        note: String = ""
    ) {
        viewModelScope.launch {
            repository.addManualTransaction(
                amountPaise = amountPaise,
                type = type,
                accountId = accountId,
                toAccountId = toAccountId,
                vendor = vendor,
                categoryId = categoryId,
                timestamp = timestamp,
                note = note
            )
        }
    }

    fun clearTransactionsOnly() {
        viewModelScope.launch {
            repository.clearTransactionsOnly()
            _statusMessage.value = "All transactions and related items cleared."
        }
    }

    fun resetEverything() {
        viewModelScope.launch {
            repository.resetEverything()
            _statusMessage.value = "App completely reset to factory defaults."
        }
    }
}
