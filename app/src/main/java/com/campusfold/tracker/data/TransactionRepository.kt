package com.campusfold.tracker.data

import android.content.Context
import androidx.room.withTransaction
import com.campusfold.tracker.core.money.CurrencyUtils
import com.campusfold.tracker.data.backup.BackupManager
import com.campusfold.tracker.data.backup.BackupStats
import com.campusfold.tracker.data.dao.*
import com.campusfold.tracker.data.entity.*
import com.campusfold.tracker.data.merge.MergeAdvisor
import com.campusfold.tracker.data.model.*
import com.campusfold.tracker.data.pref.AppPreferences
import com.campusfold.tracker.domain.budget.BudgetAlertEvaluator
import com.campusfold.tracker.parser.AxisBankEmailParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.util.Calendar

class DuplicateTransactionException(message: String) : IllegalStateException(message)

class TransactionRepository(
    private val db: AppDatabase,
    private val appPreferences: AppPreferences,
    private val context: Context? = null,
    private val transactionRunner: TransactionRunner = RoomTransactionRunner(db),
    private val mergeAdvisor: MergeAdvisor? = null
) {

    private val transactionDao: TransactionDao = db.transactionDao()
    private val categoryDao: CategoryDao = db.categoryDao()
    private val vendorDao: VendorDao = db.vendorDao()
    private val personDao: PersonDao = db.personDao()
    private val splitDao: SplitItemDao = db.splitItemDao()
    private val suggestionDao: PendingSettlementSuggestionDao = db.pendingSettlementSuggestionDao()
    private val accountDao: AccountDao = db.accountDao()
    private val accountAliasDao: AccountAliasDao = db.accountAliasDao()
    private val mergeLogDao: MergeLogDao = db.mergeLogDao()
    private val notSamePairDao: NotSamePairDao = db.notSamePairDao()
    private val ruleDao: RuleDao = db.ruleDao()
    private val reviewItemDao: ReviewItemDao = db.reviewItemDao()
    private val unparsedMessageDao: UnparsedMessageDao = db.unparsedMessageDao()
    private val processedMessageDao: ProcessedMessageDao = db.processedMessageDao()
    private val aiCacheDao: AiCacheDao = db.aiCacheDao()
    private val scanHistoryDao: ScanHistoryDao = db.scanHistoryDao()

    val accountMergeManager = com.campusfold.tracker.data.merge.AccountMergeManager(
        db = db,
        accountDao = accountDao,
        accountAliasDao = accountAliasDao,
        mergeLogDao = mergeLogDao,
        notSamePairDao = notSamePairDao,
        transactionDao = transactionDao,
        mergeAdvisor = mergeAdvisor ?: com.campusfold.tracker.ai.AiFallbackService(aiCacheDao, appPreferences),
        transactionRunner = transactionRunner
    )

    // ─── Accounts & Merge Management ──────────────────────────────────────────
    val allAccounts: Flow<List<AccountEntity>> = accountDao.getAllAccounts()
    val latestAutoMergeLog: Flow<MergeLogEntity?> = mergeLogDao.getLatestActiveAutoMergeLogFlow()
    val allActiveMergeLogs: Flow<List<MergeLogEntity>> = mergeLogDao.getAllActiveMergeLogs()

    suspend fun getAllAccountsList(): List<AccountEntity> = withContext(Dispatchers.IO) {
        accountDao.getAllAccountsSync()
    }

    suspend fun getActiveMergeLogsForAccount(accountId: Long): List<MergeLogEntity> = withContext(Dispatchers.IO) {
        mergeLogDao.getActiveMergeLogsForAccountSync(accountId)
    }

    suspend fun runAutoMergePass(): List<MergeLogEntity> = withContext(Dispatchers.IO) {
        accountMergeManager.runAutoMergePass()
    }

    suspend fun detectDuplicateAccounts(): Pair<List<com.campusfold.tracker.data.merge.DuplicatePair>, List<com.campusfold.tracker.data.merge.DuplicatePair>> = withContext(Dispatchers.IO) {
        accountMergeManager.detectDuplicates()
    }

    suspend fun mergeAccounts(
        survivingAccountId: Long,
        mergedAccountId: Long,
        mode: MergeMode = MergeMode.MANUAL,
        overrideDisplayName: String? = null,
        overrideType: AccountType? = null,
        overrideLast4: String? = null
    ): Long = withContext(Dispatchers.IO) {
        accountMergeManager.mergeAccounts(
            survivingAccountId = survivingAccountId,
            mergedAccountId = mergedAccountId,
            mode = mode,
            overrideDisplayName = overrideDisplayName,
            overrideType = overrideType,
            overrideLast4 = overrideLast4
        )
    }

    suspend fun undoMerge(mergeLogId: Long): Boolean = withContext(Dispatchers.IO) {
        accountMergeManager.undoMerge(mergeLogId)
    }

    suspend fun markPairNotSame(accountIdA: Long, accountIdB: Long) = withContext(Dispatchers.IO) {
        accountMergeManager.markNotSame(accountIdA, accountIdB)
    }

    suspend fun countTransactionsForAccount(accountId: Long): Int = withContext(Dispatchers.IO) {
        transactionDao.countTransactionsByAccountId(accountId)
    }

    suspend fun getRecentTransactionsList(limit: Int = 20): List<TransactionEntity> = withContext(Dispatchers.IO) {
        transactionDao.getRecentTransactionsSync(limit)
    }

    suspend fun updateAccountBalance(accountId: Long, balancePaise: Long, timestamp: Long, source: com.campusfold.tracker.data.entity.BalanceSource = com.campusfold.tracker.data.entity.BalanceSource.AUTO) = withContext(Dispatchers.IO) {
        accountDao.updateBalance(accountId, balancePaise, timestamp, source)
    }

    suspend fun addAccount(account: AccountEntity): Long = withContext(Dispatchers.IO) {
        val id = accountDao.insertAccount(account)
        try {
            accountMergeManager.runAutoMergePass()
        } catch (e: Exception) {
            android.util.Log.w("TransactionRepository", "Auto-merge duplicate check failed after addAccount: ${e.message}")
        }
        id
    }

    suspend fun updateAccount(account: AccountEntity) = withContext(Dispatchers.IO) {
        accountDao.updateAccount(account)
    }

    suspend fun deleteAccount(account: AccountEntity) = withContext(Dispatchers.IO) {
        accountDao.deleteAccount(account)
    }

    suspend fun deleteAccountWithReassign(accountId: Long, targetAccountId: Long?) = withContext(Dispatchers.IO) {
        db.withTransaction {
            val count = transactionDao.countTransactionsByAccountId(accountId)
            if (count > 0) {
                if (targetAccountId != null) {
                    transactionDao.updateAccountIdForTransactions(accountId, targetAccountId)
                } else {
                    transactionDao.unassignAccountForTransactions(accountId)
                }
            }
            if (targetAccountId != null) {
                val aliases = accountAliasDao.getAliasesForAccountSync(accountId)
                if (aliases.isNotEmpty()) {
                    accountAliasDao.insertAliases(aliases.map { it.copy(accountId = targetAccountId) })
                }
            }
            accountAliasDao.deleteAliasesForAccount(accountId)
            accountDao.deleteAccountById(accountId)
        }
    }

    suspend fun setAccountArchived(accountId: Long, isArchived: Boolean) = withContext(Dispatchers.IO) {
        accountDao.setArchived(accountId, isArchived)
    }

    suspend fun setAccountBalanceManually(accountId: Long, balancePaise: Long) = withContext(Dispatchers.IO) {
        accountDao.updateBalance(accountId, balancePaise, System.currentTimeMillis(), BalanceSource.MANUAL)
    }

    suspend fun clearManualBalanceOverride(accountId: Long) = withContext(Dispatchers.IO) {
        val acc = accountDao.getAccountById(accountId) ?: return@withContext
        accountDao.updateAccount(acc.copy(balanceSource = BalanceSource.AUTO))
    }

    suspend fun updateAccountAnchor(
        accountId: Long,
        balancePaise: Long,
        owedPaise: Long,
        asOf: Long,
        source: BalanceSource = BalanceSource.MANUAL
    ) = withContext(Dispatchers.IO) {
        accountDao.updateAnchor(accountId, balancePaise, owedPaise, asOf, source)
    }

    // ─── Manual Transaction Control ───────────────────────────────────────────
    suspend fun bulkDeleteTransactions(ids: List<Long>): List<TransactionEntity> = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext emptyList()
        val deletedIdSet = ids.toHashSet()
        db.withTransaction {
            val existing = mutableListOf<TransactionEntity>()
            ids.chunked(500).forEach { chunk ->
                existing.addAll(transactionDao.getTransactionsByIdsSync(chunk))
            }
            for (tx in existing) {
                unlinkSurvivingPartnerBeforeDelete(tx, deletedIdSet)
            }
            ids.chunked(500).forEach { chunk ->
                transactionDao.deleteTransactionsByIds(chunk)
            }
            existing
        }
    }

    private suspend fun unlinkSurvivingPartnerBeforeDelete(
        tx: TransactionEntity,
        deletedIdSet: Set<Long> = emptySet()
    ) {
        val linkedExpenseId = tx.linkedExpenseId
        if (linkedExpenseId != null && linkedExpenseId !in deletedIdSet) {
            val survivingExpense = transactionDao.getTransactionByIdSync(linkedExpenseId)
            if (survivingExpense != null && survivingExpense.linkedIncomeId != null) {
                transactionDao.updateTransaction(survivingExpense.copy(linkedIncomeId = null))
            }
        }
        val linkedIncomeId = tx.linkedIncomeId
        if (linkedIncomeId != null && linkedIncomeId !in deletedIdSet) {
            val survivingIncome = transactionDao.getTransactionByIdSync(linkedIncomeId)
            if (survivingIncome != null && survivingIncome.linkedExpenseId != null) {
                transactionDao.updateTransaction(survivingIncome.copy(linkedExpenseId = null))
            }
        }
    }

    suspend fun restoreTransactions(transactions: List<TransactionEntity>) = withContext(Dispatchers.IO) {
        transactionDao.restoreTransactions(transactions)
    }

    suspend fun bulkRecategorizeTransactions(ids: List<Long>, categoryId: Long?) = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext
        db.withTransaction {
            ids.chunked(500).forEach { chunk ->
                val txs = transactionDao.getTransactionsByIdsSync(chunk)
                if (txs.isNotEmpty()) {
                    val updated = txs.map { tx ->
                        val editedSet = parseEditedFields(tx.editedFields).toMutableSet()
                        editedSet.add("categoryId")
                        tx.copy(
                            categoryId = categoryId,
                            editedFields = JSONArray(editedSet.toList()).toString()
                        )
                    }
                    transactionDao.updateTransactions(updated)
                }
            }
        }
    }

    suspend fun bulkMoveTransactionsToAccount(ids: List<Long>, targetAccountId: Long) = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext
        db.withTransaction {
            val targetAcc = accountDao.getAccountById(targetAccountId) ?: return@withTransaction
            ids.chunked(500).forEach { chunk ->
                val txs = transactionDao.getTransactionsByIdsSync(chunk)
                if (txs.isNotEmpty()) {
                    val updated = txs.map { tx ->
                        val editedSet = parseEditedFields(tx.editedFields).toMutableSet()
                        editedSet.add("accountId")
                        editedSet.add("paymentMode")
                        tx.copy(
                            accountId = targetAccountId,
                            paymentMode = targetAcc.displayName,
                            editedFields = JSONArray(editedSet.toList()).toString()
                        )
                    }
                    transactionDao.updateTransactions(updated)
                }
            }
        }
    }

    suspend fun mergeDuplicateTransactions(survivingTxId: Long, duplicateTxId: Long): TransactionEntity = withContext(Dispatchers.IO) {
        db.withTransaction {
            val survivor = transactionDao.getTransactionByIdSync(survivingTxId)
                ?: throw IllegalArgumentException("Survivor transaction not found: $survivingTxId")
            val duplicate = transactionDao.getTransactionByIdSync(duplicateTxId)
                ?: throw IllegalArgumentException("Duplicate transaction not found: $duplicateTxId")

            // Reassign any splits from duplicate to survivor
            splitDao.reassignSplits(duplicateTxId, survivingTxId)

            // Combine descriptions
            val combinedDesc = when {
                survivor.description.isNullOrBlank() -> duplicate.description
                duplicate.description.isNullOrBlank() -> survivor.description
                survivor.description == duplicate.description -> survivor.description
                else -> "${survivor.description} | ${duplicate.description}"
            }

            // Combine references
            val finalRef = if (!survivor.reference.isNullOrBlank()) survivor.reference else duplicate.reference
            val finalUpi = if (!survivor.upiRef.isNullOrBlank()) survivor.upiRef else duplicate.upiRef

            // Combine sticky edits
            val survivorEdited = parseEditedFields(survivor.editedFields).toMutableSet()
            survivorEdited.addAll(parseEditedFields(duplicate.editedFields))

            val updated = survivor.copy(
                description = combinedDesc,
                reference = finalRef,
                upiRef = finalUpi,
                editedFields = JSONArray(survivorEdited.toList()).toString()
            )
            transactionDao.updateTransaction(updated)
            transactionDao.deleteTransaction(duplicate)
            updated
        }
    }

    // ─── Manual Vendor Control ────────────────────────────────────────────────
    suspend fun renameVendor(vendorId: Long, newName: String) = withContext(Dispatchers.IO) {
        db.withTransaction {
            val vendor = vendorDao.getVendorById(vendorId) ?: return@withTransaction
            val oldName = vendor.displayName
            val oldKey = vendor.normalizedKey
            val edited = parseEditedFields(vendor.editedFields).toMutableSet().apply { add("displayName") }
            val updated = vendor.copy(
                displayName = newName.trim(),
                normalizedKey = newName.trim().lowercase(java.util.Locale.US),
                editedFields = JSONArray(edited.toList()).toString()
            )
            vendorDao.updateVendor(updated)
            backfillTransactionsForVendor(oldKey, oldName, updated)
        }
    }

    suspend fun reassignVendorCategory(vendorId: Long, newCategoryId: Long?) = withContext(Dispatchers.IO) {
        db.withTransaction {
            val vendor = vendorDao.getVendorById(vendorId) ?: return@withTransaction
            val edited = parseEditedFields(vendor.editedFields).toMutableSet().apply { add("categoryId") }
            val updated = vendor.copy(
                categoryId = newCategoryId,
                editedFields = JSONArray(edited.toList()).toString()
            )
            vendorDao.updateVendor(updated)
            backfillTransactionsForVendor(vendor.normalizedKey, vendor.displayName, updated)
        }
    }

    suspend fun mergeVendors(survivingVendorId: Long, mergedVendorId: Long, survivingName: String, categoryId: Long?) = withContext(Dispatchers.IO) {
        db.withTransaction {
            val surviving = vendorDao.getVendorById(survivingVendorId) ?: return@withTransaction
            val merged = vendorDao.getVendorById(mergedVendorId) ?: return@withTransaction

            // Repoint transactions
            transactionDao.updateVendorNameAndCategoryForTransactions(merged.displayName, survivingName, categoryId)
            transactionDao.updateVendorNameAndCategoryForTransactions(surviving.displayName, survivingName, categoryId)

            val edited = parseEditedFields(surviving.editedFields).toMutableSet().apply {
                add("displayName")
                if (categoryId != null) add("categoryId")
            }

            vendorDao.updateVendor(
                surviving.copy(
                    displayName = survivingName.trim(),
                    normalizedKey = survivingName.trim().lowercase(java.util.Locale.US),
                    categoryId = categoryId ?: surviving.categoryId,
                    editedFields = JSONArray(edited.toList()).toString()
                )
            )
            vendorDao.deleteVendor(merged)
        }
    }

    // ─── Manual Category Control ──────────────────────────────────────────────
    suspend fun deleteCategoryWithReassign(categoryId: Long, targetCategoryId: Long?) = withContext(Dispatchers.IO) {
        db.withTransaction {
            transactionDao.updateCategoryIdForTransactions(categoryId, targetCategoryId)
            vendorDao.updateCategoryIdForVendors(categoryId, targetCategoryId)
            categoryDao.deleteCategoryById(categoryId)
        }
    }

    suspend fun mergeCategories(survivingCategoryId: Long, mergedCategoryId: Long) = withContext(Dispatchers.IO) {
        db.withTransaction {
            transactionDao.updateCategoryIdForTransactions(mergedCategoryId, survivingCategoryId)
            vendorDao.updateCategoryIdForVendors(mergedCategoryId, survivingCategoryId)
            categoryDao.deleteCategoryById(mergedCategoryId)
        }
    }

    suspend fun setCategoryBudget(categoryId: Long, budgetPaise: Long) = withContext(Dispatchers.IO) {
        val cat = categoryDao.getCategoryById(categoryId) ?: return@withContext
        val edited = parseEditedFields(cat.editedFields).toMutableSet().apply { add("budgetPaise") }
        categoryDao.updateCategory(
            cat.copy(
                budgetPaise = if (budgetPaise > 0L) budgetPaise else null,
                editedFields = JSONArray(edited.toList()).toString()
            )
        )
        context?.let { ctx ->
            BudgetAlertEvaluator.evaluateBudgetAlerts(ctx, db, appPreferences, categoryId)
        }
    }

    // ─── Review Queue Batch Operations ────────────────────────────────────────
    suspend fun acceptAllHighConfidenceReviewItems(threshold: Float = 0.85f): Int = withContext(Dispatchers.IO) {
        val pending = reviewItemDao.getPendingReviewItemsSync()
        var count = 0
        for (item in pending) {
            val conf = item.confidence
            if (conf >= threshold || item.origin != ReviewOrigin.AI) {
                try {
                    acceptReviewItem(item.id)
                    count++
                } catch (e: Exception) {
                    android.util.Log.w("TransactionRepository", "Failed to accept review item #${item.id}: ${e.message}", e)
                }
            }
        }
        count
    }

    suspend fun discardAllPendingReviewItems() = withContext(Dispatchers.IO) {
        reviewItemDao.discardAllPending()
    }

    // ─── Unparsed Messages & Scan History & Rebuild ───────────────────────────
    val allUnparsedMessages: Flow<List<UnparsedMessageEntity>> = unparsedMessageDao.getAllUnparsedMessages()
    val allScanHistory: Flow<List<ScanHistoryEntity>> = scanHistoryDao.getAllScanHistory()

    suspend fun deleteUnparsedMessage(id: Long) = withContext(Dispatchers.IO) {
        unparsedMessageDao.deleteById(id)
    }

    suspend fun rebuildFromScratch() = withContext(Dispatchers.IO) {
        db.withTransaction {
            transactionDao.clearAll()
            splitDao.clearAll()
            suggestionDao.clearAll()
            processedMessageDao.clearAll()
            unparsedMessageDao.clearAll()
            scanHistoryDao.clearAll()
        }
        appPreferences.setLastSmsSyncTimestamp(0L)
        appPreferences.setGmailLastSyncTimestamp(0L)
        appPreferences.resetGmailUidSyncState()
    }

    suspend fun clearAllTransactionsAndReset() = withContext(Dispatchers.IO) {
        db.withTransaction {
            transactionDao.clearAll()
            splitDao.clearAll()
            suggestionDao.clearAll()
        }
    }

    suspend fun clearTransactionsOnly() = withContext(Dispatchers.IO) {
        db.withTransaction {
            transactionDao.clearAll()
            splitDao.clearAll()
            suggestionDao.clearAll()
            reviewItemDao.clearAll()
            unparsedMessageDao.clearAll()
            processedMessageDao.clearAll()
            scanHistoryDao.clearAll()
        }
        appPreferences.setLastSmsSyncTimestamp(0L)
        appPreferences.setGmailLastSyncTimestamp(0L)
        appPreferences.resetGmailUidSyncState()
    }

    suspend fun resetEverything() = withContext(Dispatchers.IO) {
        db.withTransaction {
            db.clearAllTables()
        }
        appPreferences.clearAllPreferences()
        ensurePreseededData()
    }

    // ─── JSON Backup & Restore ────────────────────────────────────────────────

    suspend fun exportBackup(
        context: android.content.Context,
        uri: android.net.Uri,
        passphrase: String? = null,
        includeRawSms: Boolean = false
    ): Result<BackupStats> {
        return BackupManager.exportBackup(context, uri, db, appPreferences, passphrase, includeRawSms)
    }

    suspend fun importBackup(
        context: android.content.Context,
        uri: android.net.Uri,
        passphrase: String? = null
    ): Result<BackupStats> {
        return BackupManager.importBackup(context, uri, db, appPreferences, passphrase)
    }

    suspend fun isEncryptedBackup(context: android.content.Context, uri: android.net.Uri): Boolean {
        return BackupManager.isEncryptedBackup(context, uri)
    }

    // ─── Transactions Flow & Queries ──────────────────────────────────────────
    val allTransactions: Flow<List<TransactionEntity>> = transactionDao.getAllTransactions()
    val allTransactionsWithSplits: Flow<List<TransactionWithSplits>> = transactionDao.getAllTransactionsWithSplits()
    val totalMyExpense: Flow<Double?> = transactionDao.getTotalMyExpense()
    val totalGrossExpense: Flow<Double?> = transactionDao.getTotalGrossExpense()
    val totalIncome: Flow<Double?> = transactionDao.getTotalIncome()

    val totalMyExpensePaise: Flow<Long?> = transactionDao.getTotalMyExpensePaise()
    val totalGrossExpensePaise: Flow<Long?> = transactionDao.getTotalGrossExpensePaise()
    val totalIncomePaise: Flow<Long?> = transactionDao.getTotalIncomePaise()

    // ─── Derived Account Balances & Net Available Balance (Part 6) ─────────────

    fun computeDerivedAccountBalance(
        account: AccountEntity,
        transactions: List<TransactionEntity>
    ): DerivedAccountBalance {
        val txsSinceAnchor = transactions.filter { it.accountId == account.id && it.timestamp >= account.openingAsOf }

        if (account.type == AccountType.CREDIT_CARD) {
            val increases = txsSinceAnchor.filter {
                it.type == TransactionType.EXPENSE ||
                it.type == TransactionType.EMI ||
                it.type == TransactionType.INVESTMENT
            }.sumOf { it.amountPaise }
            val decreases = txsSinceAnchor.filter {
                it.type == TransactionType.CC_BILL_TRANSFER ||
                it.type == TransactionType.REFUND ||
                it.type == TransactionType.INCOME
            }.sumOf { it.amountPaise }

            val derivedOwed = maxOf(0L, account.openingOwedPaise + increases - decreases)
            val availableCredit = if (account.creditLimitPaise > 0L) maxOf(0L, account.creditLimitPaise - derivedOwed) else 0L

            val hasDiscrepancy = account.anchorSet && account.balanceSource == BalanceSource.AUTO &&
                    account.balancePaise >= 0L && account.balanceAsOf > 0L && account.balancePaise != derivedOwed
            val discrepancyBankBalance = if (hasDiscrepancy) account.balancePaise else null

            return DerivedAccountBalance(
                account = account,
                derivedBalancePaise = 0L,
                derivedOwedPaise = derivedOwed,
                availableCreditPaise = availableCredit,
                hasDiscrepancy = hasDiscrepancy,
                discrepancyBankBalancePaise = discrepancyBankBalance
            )
        } else {
            val credits = txsSinceAnchor.filter {
                it.isIncoming == true || (it.isIncoming == null && (
                    it.type == TransactionType.INCOME ||
                    it.type == TransactionType.REFUND ||
                    it.linkedExpenseId != null ||
                    (it.type == TransactionType.SPLIT_SETTLEMENT && (it.friendlyVendorName.contains("Settlement from", ignoreCase = true) || it.friendlyVendorName.contains("Reimbursement", ignoreCase = true) || it.rawMerchant.contains("Credit", ignoreCase = true) || it.description?.contains("LINKED_TO_EXPENSE") == true)) ||
                    (it.type == TransactionType.OWN_TRANSFER && (it.friendlyVendorName.contains("from", ignoreCase = true) || it.rawMerchant.contains("Inflow", ignoreCase = true) || it.description?.contains("INCOMING", ignoreCase = true) == true))
                ))
            }.sumOf { it.amountPaise }

            val debits = txsSinceAnchor.filter {
                it.isIncoming == false || (it.isIncoming == null && (
                    it.type == TransactionType.EXPENSE ||
                    it.type == TransactionType.ATM ||
                    it.type == TransactionType.EMI ||
                    it.type == TransactionType.CC_BILL_TRANSFER ||
                    it.type == TransactionType.INVESTMENT ||
                    (it.type == TransactionType.SPLIT_SETTLEMENT && !it.friendlyVendorName.contains("Settlement from", ignoreCase = true) && !it.friendlyVendorName.contains("Reimbursement", ignoreCase = true) && it.linkedExpenseId == null && it.description?.contains("LINKED_TO_EXPENSE") != true) ||
                    (it.type == TransactionType.OWN_TRANSFER && !it.friendlyVendorName.contains("from", ignoreCase = true) && !it.rawMerchant.contains("Inflow", ignoreCase = true) && it.description?.contains("INCOMING", ignoreCase = true) != true)
                ))
            }.sumOf { it.amountPaise }

            val derivedBalance = account.openingBalancePaise + credits - debits

            val hasDiscrepancy = account.anchorSet && account.balanceSource == BalanceSource.AUTO &&
                    account.balancePaise >= 0L && account.balanceAsOf > 0L && account.balancePaise != derivedBalance
            val discrepancyBankBalance = if (hasDiscrepancy) account.balancePaise else null

            return DerivedAccountBalance(
                account = account,
                derivedBalancePaise = derivedBalance,
                derivedOwedPaise = 0L,
                availableCreditPaise = 0L,
                hasDiscrepancy = hasDiscrepancy,
                discrepancyBankBalancePaise = discrepancyBankBalance
            )
        }
    }

    val derivedAccountBalances: Flow<List<DerivedAccountBalance>> = combine(
        allAccounts,
        allTransactions
    ) { accounts, txs ->
        accounts.map { computeDerivedAccountBalance(it, txs) }
    }

    val netBalanceOverview: Flow<NetBalanceOverview> = combine(
        derivedAccountBalances,
        transactionDao.getEarliestTransactionTimestamp(),
        splitDao.getAllUnsettledSplits()
    ) { derivedAll, earliestTx, unsettledSplits ->
        val derivedList = derivedAll.filter { !it.account.isArchived }

        val totalSavings = derivedList.filter { it.account.type != AccountType.CREDIT_CARD }.sumOf { it.derivedBalancePaise }
        val totalCardOwed = derivedList.filter { it.account.type == AccountType.CREDIT_CARD }.sumOf { it.derivedOwedPaise }
        val netAvailable = totalSavings - totalCardOwed

        val owedToFriends = unsettledSplits.filter { it.direction == SplitDirection.OWED_BY_ME }.sumOf { it.amountOwedPaise - it.amountPaidSoFarPaise }
        val friendsOweMe = unsettledSplits.filter { it.direction == SplitDirection.OWED_TO_ME }.sumOf { it.amountOwedPaise - it.amountPaidSoFarPaise }

        val unanchored = derivedList.count { !it.account.anchorSet }

        val anchoredDates = derivedList.filter { it.account.anchorSet && it.account.openingAsOf > 0L }.map { it.account.openingAsOf }
        val candidates = anchoredDates + listOfNotNull(earliestTx)
        val earliestTimestamp = candidates.minOrNull() ?: System.currentTimeMillis()

        NetBalanceOverview(
            netAvailableBalancePaise = netAvailable,
            totalSavingsBalancePaise = totalSavings,
            totalCardOwedPaise = totalCardOwed,
            totalOwedToFriendsPaise = owedToFriends,
            totalFriendsOweMePaise = friendsOweMe,
            unanchoredAccountsCount = unanchored,
            earliestTrackedTimestamp = earliestTimestamp
        )
    }

    /**
     * One-time backfill helper for legacy rows where `isIncoming` is null.
     */
    suspend fun backfillMissingIsIncoming(): Int = withContext(Dispatchers.IO) {
        val allTxs = transactionDao.getAllTransactionsSync()
        val toUpdate = mutableListOf<TransactionEntity>()
        for (tx in allTxs) {
            if (tx.isIncoming != null) continue
            val inferred = inferIsIncoming(tx)
            toUpdate.add(tx.copy(isIncoming = inferred))
        }
        if (toUpdate.isNotEmpty()) {
            db.withTransaction {
                toUpdate.chunked(500).forEach { chunk ->
                    transactionDao.updateTransactions(chunk)
                }
            }
        }
        toUpdate.size
    }

    private fun inferIsIncoming(tx: TransactionEntity): Boolean {
        return when (tx.type) {
            TransactionType.INCOME, TransactionType.REFUND -> true
            TransactionType.EXPENSE,
            TransactionType.ATM,
            TransactionType.EMI,
            TransactionType.CC_BILL_TRANSFER,
            TransactionType.INVESTMENT -> false
            TransactionType.SPLIT_SETTLEMENT -> {
                tx.linkedExpenseId != null ||
                    tx.friendlyVendorName.contains("Settlement from", ignoreCase = true) ||
                    tx.friendlyVendorName.contains("Reimbursement", ignoreCase = true) ||
                    tx.rawMerchant.contains("Credit", ignoreCase = true) ||
                    tx.description?.contains("LINKED_TO_EXPENSE") == true
            }
            TransactionType.OWN_TRANSFER -> {
                tx.friendlyVendorName.contains("from", ignoreCase = true) ||
                    tx.rawMerchant.contains("Inflow", ignoreCase = true) ||
                    tx.description?.contains("INCOMING", ignoreCase = true) == true
            }
        }
    }

    fun getTransactionWithSplits(id: Long): Flow<TransactionWithSplits?> =
        transactionDao.getTransactionWithSplits(id)

    // ─── Categories ───────────────────────────────────────────────────────────
    val allCategories: Flow<List<CategoryEntity>> = categoryDao.getAllCategories()
    val categorySpending: Flow<List<CategorySpending>> = categoryDao.getCategorySpending()

    suspend fun addCategory(category: CategoryEntity): Long = withContext(Dispatchers.IO) {
        categoryDao.insertCategory(category)
    }

    suspend fun updateCategory(category: CategoryEntity) = withContext(Dispatchers.IO) {
        categoryDao.updateCategory(category)
    }

    suspend fun deleteCategory(category: CategoryEntity) = withContext(Dispatchers.IO) {
        categoryDao.deleteCategory(category)
    }

    // ─── Vendors ──────────────────────────────────────────────────────────────
    val allVendors: Flow<List<VendorEntity>> = vendorDao.getAllVendors()
    val allVendorMappings: Flow<List<VendorEntity>> = vendorDao.getAllVendors()

    suspend fun addVendor(vendor: VendorEntity): Long = withContext(Dispatchers.IO) {
        vendorDao.insertVendor(vendor)
    }

    private suspend fun backfillTransactionsForVendor(
        oldNormalizedKey: String?,
        oldDisplayName: String?,
        updatedVendor: VendorEntity
    ) {
        val allTxs = transactionDao.getAllTransactionsSync()
        val vendorList = listOf(updatedVendor)
        val toUpdate = mutableListOf<TransactionEntity>()

        for (tx in allTxs) {
            val edited = parseEditedFields(tx.editedFields)

            val cleanedRaw = com.campusfold.tracker.data.resolver.VendorResolver.cleanMerchantString(tx.rawMerchant)
            val matchesNewKeyword =
                ((cleanedRaw.isNotBlank() || tx.rawMerchant.isNotBlank()) &&
                    com.campusfold.tracker.data.resolver.VendorResolver.findMatchingVendor(cleanedRaw, tx.rawMerchant, vendorList) != null) ||
                tx.friendlyVendorName.equals(updatedVendor.displayName, ignoreCase = true) ||
                tx.friendlyVendorName.equals(updatedVendor.normalizedKey, ignoreCase = true)

            val matchesOldVendor =
                (oldDisplayName != null && tx.friendlyVendorName.equals(oldDisplayName, ignoreCase = true)) ||
                (oldNormalizedKey != null && (
                    tx.friendlyVendorName.equals(oldNormalizedKey, ignoreCase = true) ||
                    cleanedRaw.equals(oldNormalizedKey, ignoreCase = true)
                ))

            if (!matchesNewKeyword && !matchesOldVendor) continue

            val newFriendlyName = if ("friendlyVendorName" !in edited) {
                updatedVendor.displayName
            } else {
                tx.friendlyVendorName
            }

            val newCategoryId = if ("categoryId" !in edited && updatedVendor.categoryId != null) {
                updatedVendor.categoryId
            } else {
                tx.categoryId
            }

            if (newFriendlyName != tx.friendlyVendorName || newCategoryId != tx.categoryId) {
                toUpdate.add(
                    tx.copy(
                        friendlyVendorName = newFriendlyName,
                        categoryId = newCategoryId
                    )
                )
            }
        }

        if (toUpdate.isNotEmpty()) {
            toUpdate.chunked(500).forEach { chunk ->
                transactionDao.updateTransactions(chunk)
            }
        }
    }

    suspend fun addVendorMapping(mapping: VendorEntity): Long = withContext(Dispatchers.IO) {
        db.withTransaction {
            val id = vendorDao.insertVendor(mapping)
            backfillTransactionsForVendor(null, null, mapping.copy(id = id))
            id
        }
    }

    suspend fun updateVendor(vendor: VendorEntity) = withContext(Dispatchers.IO) {
        db.withTransaction {
            val old = vendorDao.getVendorById(vendor.id)
            vendorDao.updateVendor(vendor)
            backfillTransactionsForVendor(old?.normalizedKey, old?.displayName, vendor)
        }
    }

    suspend fun updateVendorMapping(mapping: VendorEntity) = withContext(Dispatchers.IO) {
        db.withTransaction {
            val old = vendorDao.getVendorById(mapping.id)
            vendorDao.updateVendor(mapping)
            backfillTransactionsForVendor(old?.normalizedKey, old?.displayName, mapping)
        }
    }

    suspend fun deleteVendor(vendor: VendorEntity) = withContext(Dispatchers.IO) {
        vendorDao.deleteVendor(vendor)
    }

    suspend fun deleteVendorMapping(mapping: VendorEntity) = withContext(Dispatchers.IO) {
        vendorDao.deleteVendor(mapping)
    }

    /**
     * Resolves friendly vendor name and category from raw merchant text.
     */
    suspend fun resolveVendor(rawMerchant: String): Pair<String, Long?> = withContext(Dispatchers.IO) {
        val mappings = vendorDao.getAllVendorsList()
        val rawLower = rawMerchant.lowercase()
        for (m in mappings) {
            if (rawLower.contains(m.normalizedKey.lowercase())) {
                return@withContext Pair(m.displayName, m.categoryId)
            }
        }
        Pair(rawMerchant, null)
    }

    /**
     * Uses On-Device Local AI & smart heuristics to automatically categorize transactions.
     */
    suspend fun autoCategorizeOrResolve(rawMerchant: String): Pair<String, Long?> = withContext(Dispatchers.IO) {
        if (rawMerchant.isBlank()) return@withContext Pair(rawMerchant, null)

        // 1. Check existing vendor mappings first
        val (mappedName, existingCatId) = resolveVendor(rawMerchant)
        if (existingCatId != null) {
            return@withContext Pair(mappedName, existingCatId)
        }

        // 2. Query Local AI / smart heuristics for predicted category
        val allCats = categoryDao.getAllCategoriesList()
        val catNames = allCats.map { it.name }
        val predictedCategoryName = com.campusfold.tracker.ai.LocalAiManager.predictCategoryForMerchant(rawMerchant, catNames)

        if (predictedCategoryName.equals("Other", ignoreCase = true) || predictedCategoryName.isBlank()) {
            return@withContext Pair(mappedName, null)
        }

        // 3. Check if predicted category already exists (case-insensitive)
        val matchedCategory = categoryDao.getCategoryByName(predictedCategoryName)
            ?: allCats.find { it.name.equals(predictedCategoryName, ignoreCase = true) }

        val finalCategoryId = if (matchedCategory != null) {
            matchedCategory.id
        } else {
            val categoryColor = when (predictedCategoryName.lowercase()) {
                "travel" -> "#06B6D4" // Cyan
                "food & dining", "food" -> "#10B981" // Emerald
                "groceries" -> "#F59E0B" // Amber
                "entertainment" -> "#8B5CF6" // Purple
                "clothing" -> "#EC4899" // Pink
                "healthcare" -> "#EF4444" // Red
                "education" -> "#3B82F6" // Blue
                "utilities" -> "#6366F1" // Indigo
                else -> "#14B8A6" // Teal
            }
            findOrCreateCategoryId(
                name = predictedCategoryName,
                color = categoryColor,
                budgetPaise = CurrencyUtils.rupeesToPaise(5000.0)
            )
        }

        // 4. Save vendor mapping so future transactions from this vendor are immediately mapped
        try {
            vendorDao.insertVendor(
                VendorEntity(
                    displayName = mappedName,
                    normalizedKey = rawMerchant.trim().lowercase(),
                    categoryId = finalCategoryId
                )
            )
        } catch (e: Exception) {
            android.util.Log.w("TransactionRepository", "Failed to save auto-categorized vendor '$mappedName': ${e.message}", e)
        }

        Pair(mappedName, finalCategoryId)
    }

    private suspend fun findOrCreateCategoryId(
        name: String,
        color: String,
        budgetPaise: Long
    ): Long {
        val trimmedName = name.trim()
        categoryDao.getCategoryByName(trimmedName)?.let { return it.id }

        val newCategory = CategoryEntity(
            name = trimmedName,
            color = color,
            budgetPaise = budgetPaise.takeIf { it > 0L }
        )
        val insertedId = try {
            categoryDao.insertCategory(newCategory)
        } catch (e: Exception) {
            android.util.Log.w("TransactionRepository", "Category insert conflicted for '$trimmedName': ${e.message}", e)
            -1L
        }
        if (insertedId > 0L) {
            return insertedId
        }
        return categoryDao.getCategoryByName(trimmedName)?.id
            ?: throw IllegalStateException("Failed to insert or resolve category '$trimmedName'")
    }

    // ─── Persons & Strict Dynamic Balances ────────────────────────────────────
    val personsWithBalances: Flow<List<PersonWithBalance>> = personDao.getPersonsWithBalances()
    val allPersons: Flow<List<PersonEntity>> = personDao.getAllPersons()

    suspend fun addPerson(person: PersonEntity): Long = withContext(Dispatchers.IO) {
        personDao.insertPerson(person)
    }

    suspend fun updatePerson(person: PersonEntity) = withContext(Dispatchers.IO) {
        personDao.updatePerson(person)
    }

    suspend fun deletePerson(person: PersonEntity) = withContext(Dispatchers.IO) {
        personDao.deletePerson(person)
    }

    suspend fun getAllPersonsList(): List<PersonEntity> = withContext(Dispatchers.IO) {
        personDao.getAllPersonsList()
    }

    suspend fun isTransactionDuplicate(upiRef: String): Boolean = withContext(Dispatchers.IO) {
        transactionDao.findByUpiRef(upiRef) != null
    }

    suspend fun toggleCcBillTransfer(transactionId: Long) = withContext(Dispatchers.IO) {
        val existing = transactionDao.getTransactionByIdSync(transactionId) ?: return@withContext
        val newType = if (existing.type == TransactionType.CC_BILL_TRANSFER) {
            TransactionType.EXPENSE
        } else {
            TransactionType.CC_BILL_TRANSFER
        }
        transactionDao.updateTransaction(existing.copy(type = newType))
    }

    // ─── Transaction CRUD & Clean Split Recalculation ─────────────────────────

    /**
     * Inserts a transaction and optionally any split items, automatically calculating myActualShare.
     * Wrapped in a Room transaction for atomic consistency.
     */
    suspend fun addTransaction(
        transaction: TransactionEntity,
        splits: List<SplitItemEntity> = emptyList()
    ): Long = withContext(Dispatchers.IO) {
        var finalizedTx: TransactionEntity? = null
        val txId = db.withTransaction {
            require(splits.all { it.amountOwedPaise >= 0L }) { "Split amounts must be non-negative" }
            val totalSplitOwedPaise = splits.sumOf { it.amountOwedPaise }
            require(totalSplitOwedPaise <= transaction.amountPaise) {
                "Total split amount ($totalSplitOwedPaise) cannot exceed transaction amount (${transaction.amountPaise})"
            }
            val adjustedSharePaise = if (transaction.type == TransactionType.EXPENSE) {
                maxOf(0L, transaction.amountPaise - totalSplitOwedPaise)
            } else {
                transaction.amountPaise
            }

            var txWithCategory = transaction
            if (txWithCategory.categoryId == null && txWithCategory.type == TransactionType.EXPENSE && txWithCategory.rawMerchant.isNotBlank()) {
                val (mappedVendor, autoCatId) = autoCategorizeOrResolve(txWithCategory.rawMerchant)
                if (autoCatId != null) {
                    txWithCategory = txWithCategory.copy(
                        categoryId = autoCatId,
                        friendlyVendorName = if (txWithCategory.friendlyVendorName == txWithCategory.rawMerchant) mappedVendor else txWithCategory.friendlyVendorName
                    )
                }
            }

            val readyTx = txWithCategory.copy(myActualSharePaise = adjustedSharePaise)
            finalizedTx = readyTx
            val insertedId = transactionDao.insertTransaction(readyTx)
            if (insertedId <= 0L) {
                throw DuplicateTransactionException(
                    "Transaction could not be inserted (duplicate constraint on upiRef/reference/rawMessageHash)"
                )
            }

            if (splits.isNotEmpty()) {
                val splitsWithTxId = splits.map { it.copy(transactionId = insertedId) }
                splitDao.insertSplitItems(splitsWithTxId)
            }

            insertedId
        }

        // Evaluate Budget Thresholds (50, 70, 90, 100) if expense outside transaction block
        finalizedTx?.let { ft ->
            if (ft.type == TransactionType.EXPENSE && context != null) {
                BudgetAlertEvaluator.evaluateBudgetAlerts(context, db, appPreferences, ft.categoryId)
            }
        }

        txId
    }

    suspend fun updateTransaction(transaction: TransactionEntity) = withContext(Dispatchers.IO) {
        transactionDao.updateTransaction(transaction)
    }

    /**
     * Updates transaction details and recalculates splits cleanly.
     * Wrapped in db.withTransaction.
     */
    suspend fun editTransactionWithSplits(
        updatedTx: TransactionEntity,
        newSplits: List<SplitItemEntity>
    ) = withContext(Dispatchers.IO) {
        var finalizedTx: TransactionEntity? = null
        db.withTransaction {
            require(newSplits.all { it.amountOwedPaise >= 0L }) { "Split amounts must be non-negative" }
            val totalSplitOwedPaise = newSplits.sumOf { it.amountOwedPaise }
            require(totalSplitOwedPaise <= updatedTx.amountPaise) {
                "Total split amount ($totalSplitOwedPaise) cannot exceed transaction amount (${updatedTx.amountPaise})"
            }
            val adjustedSharePaise = if (updatedTx.type == TransactionType.EXPENSE) {
                maxOf(0L, updatedTx.amountPaise - totalSplitOwedPaise)
            } else {
                updatedTx.amountPaise
            }

            val readyTx = updatedTx.copy(myActualSharePaise = adjustedSharePaise)
            finalizedTx = readyTx

            val oldTx = transactionDao.getTransactionByIdSync(updatedTx.id)
            if (oldTx != null) {
                createLearnedRuleForEdit(oldTx, readyTx)
            }

            transactionDao.updateTransaction(readyTx)

            // Replace splits for this transaction while preserving settlement state for existing (personId, direction)
            val existingSplits = splitDao.getSplitsForTransactionSync(updatedTx.id)
            val existingStateMap = existingSplits.associateBy { Pair(it.personId, it.direction) }

            splitDao.deleteSplitsForTransaction(updatedTx.id)
            if (newSplits.isNotEmpty()) {
                val splitsWithId = newSplits.map { split ->
                    val prior = existingStateMap[Pair(split.personId, split.direction)]
                    if (prior != null) {
                        split.copy(
                            transactionId = updatedTx.id,
                            amountPaidSoFarPaise = minOf(prior.amountPaidSoFarPaise, split.amountOwedPaise),
                            isSettled = prior.isSettled && (prior.amountPaidSoFarPaise >= split.amountOwedPaise)
                        )
                    } else {
                        split.copy(transactionId = updatedTx.id)
                    }
                }
                splitDao.insertSplitItems(splitsWithId)
            }
        }

        // Re-evaluate Budget Thresholds on split adjustment
        finalizedTx?.let { ft ->
            if (ft.type == TransactionType.EXPENSE && context != null) {
                BudgetAlertEvaluator.evaluateBudgetAlerts(context, db, appPreferences, ft.categoryId)
            }
        }
    }

    suspend fun deleteTransaction(transaction: TransactionEntity) = withContext(Dispatchers.IO) {
        db.withTransaction {
            val existing = transactionDao.getTransactionByIdSync(transaction.id) ?: transaction
            unlinkSurvivingPartnerBeforeDelete(existing)
            transactionDao.deleteTransaction(transaction)
        }
    }

    suspend fun deleteTransactionById(id: Long) = withContext(Dispatchers.IO) {
        db.withTransaction {
            val existing = transactionDao.getTransactionByIdSync(id)
            if (existing != null) {
                unlinkSurvivingPartnerBeforeDelete(existing)
            }
            transactionDao.deleteTransactionById(id)
        }
    }

    // ─── Splits & FIFO Settlement ─────────────────────────────────────────────

    fun getSplitsForTransaction(transactionId: Long): Flow<List<SplitItemEntity>> =
        splitDao.getSplitsForTransaction(transactionId)

    suspend fun getSplitsForTransactionSync(transactionId: Long): List<SplitItemEntity> = withContext(Dispatchers.IO) {
        splitDao.getSplitsForTransactionSync(transactionId)
    }

    fun getUnsettledBillsForPerson(personId: Long): Flow<List<UnsettledBillItem>> =
        splitDao.getUnsettledBillsForPerson(personId)

    val allUnsettledBills: Flow<List<UnsettledBillItem>> =
        splitDao.getAllUnsettledBills()

    @JvmName("queryAllUnsettledBills")
    fun getAllUnsettledBills(): Flow<List<UnsettledBillItem>> = allUnsettledBills

    /**
     * Settles amount X for a friend using strict FIFO (oldest split items first).
     * Exact integer comparisons on paise: handles partial payments, full settlement, and excess overpayment.
     * Wrapped in db.withTransaction.
     */
    suspend fun settleAmountForPerson(personId: Long, amountToSettle: Double): SettlementResult {
        return settleAmountForPersonPaise(personId, CurrencyUtils.rupeesToPaise(amountToSettle))
    }

    suspend fun settleAmountForPersonPaise(personId: Long, amountToSettlePaise: Long): SettlementResult = withContext(Dispatchers.IO) {
        require(amountToSettlePaise > 0L) { "Settlement amount must be greater than zero" }
        db.withTransaction {
            val person = personDao.getPersonById(personId)
            val friendName = person?.name ?: "Friend"

            // Fetch unsettled rows ordered by createdAt ASC (FIFO)
            val unsettledRows = splitDao.getUnsettledSplitsForPersonSync(personId)
            val totalOwedBeforePaise = unsettledRows.sumOf { it.amountOwedPaise - it.amountPaidSoFarPaise }

            var remainingXPaise = amountToSettlePaise
            var updatedCount = 0

            for (row in unsettledRows) {
                if (remainingXPaise <= 0L) break
                val rowRemainingPaise = row.amountOwedPaise - row.amountPaidSoFarPaise

                if (remainingXPaise < rowRemainingPaise) {
                    // Partial settlement
                    val newPaid = row.amountPaidSoFarPaise + remainingXPaise
                    splitDao.updateSplitItem(row.copy(amountPaidSoFarPaise = newPaid, isSettled = false))
                    remainingXPaise = 0L
                    updatedCount++
                } else {
                    // Full settlement of this row, carry remainder to next
                    splitDao.updateSplitItem(row.copy(amountPaidSoFarPaise = row.amountOwedPaise, isSettled = true))
                    remainingXPaise -= rowRemainingPaise
                    updatedCount++
                }
            }

            val excessPaise = maxOf(0L, remainingXPaise)
            val newRemainingOwedPaise = maxOf(0L, totalOwedBeforePaise - amountToSettlePaise)
            val actuallySettledPaise = minOf(amountToSettlePaise, totalOwedBeforePaise)

            SettlementResult(
                friendName = friendName,
                settledAmountPaise = actuallySettledPaise,
                remainingOwedPaise = newRemainingOwedPaise,
                excessAmountPaise = excessPaise,
                updatedSplitCount = updatedCount
            )
        }
    }

    suspend fun repayFriendDebtPaise(
        personId: Long,
        accountId: Long,
        amountToPayPaise: Long,
        timestamp: Long = System.currentTimeMillis()
    ): RepaymentResult = withContext(Dispatchers.IO) {
        require(amountToPayPaise > 0L) { "Repayment amount must be greater than zero" }
        db.withTransaction {
            val person = personDao.getPersonById(personId)
            val friendName = person?.name ?: "Friend"
            val account = accountDao.getAccountById(accountId)
            val accountName = account?.displayName ?: "Account"

            val unsettledRows = splitDao.getUnsettledSplitsForPersonAndDirectionSync(personId, SplitDirection.OWED_BY_ME)
            val totalOwedBeforePaise = unsettledRows.sumOf { it.amountOwedPaise - it.amountPaidSoFarPaise }

            val debtToSettlePaise = minOf(amountToPayPaise, totalOwedBeforePaise)
            val excessPaise = maxOf(0L, amountToPayPaise - totalOwedBeforePaise)

            var remainingToAllocate = debtToSettlePaise
            var updatedCount = 0
            for (row in unsettledRows) {
                if (remainingToAllocate <= 0L) break
                val rowRemaining = row.amountOwedPaise - row.amountPaidSoFarPaise
                if (remainingToAllocate < rowRemaining) {
                    val newPaid = row.amountPaidSoFarPaise + remainingToAllocate
                    splitDao.updateSplitItem(row.copy(amountPaidSoFarPaise = newPaid, isSettled = false))
                    remainingToAllocate = 0L
                    updatedCount++
                } else {
                    splitDao.updateSplitItem(row.copy(amountPaidSoFarPaise = row.amountOwedPaise, isSettled = true))
                    remainingToAllocate -= rowRemaining
                    updatedCount++
                }
            }

            var settlementTxId = 0L
            if (debtToSettlePaise > 0L) {
                val settlementTx = TransactionEntity(
                    amountPaise = debtToSettlePaise,
                    myActualSharePaise = 0L,
                    type = TransactionType.SPLIT_SETTLEMENT,
                    paymentMode = accountName,
                    rawMerchant = "Repayment to $friendName",
                    friendlyVendorName = "Repayment to $friendName",
                    accountId = accountId.takeIf { it > 0L },
                    timestamp = timestamp,
                    source = TransactionSource.MANUAL,
                    description = "Repayment of debt to $friendName",
                    isIncoming = false
                )
                settlementTxId = transactionDao.insertTransaction(settlementTx)
            }

            if (excessPaise > 0L) {
                val excessTx = TransactionEntity(
                    amountPaise = excessPaise,
                    myActualSharePaise = excessPaise,
                    type = TransactionType.EXPENSE,
                    paymentMode = accountName,
                    rawMerchant = friendName,
                    friendlyVendorName = "Payment to $friendName",
                    accountId = accountId.takeIf { it > 0L },
                    timestamp = timestamp,
                    source = TransactionSource.MANUAL,
                    description = "Excess repayment to $friendName recorded as expense"
                )
                transactionDao.insertTransaction(excessTx)
            }

            val remainingDebtPaise = maxOf(0L, totalOwedBeforePaise - debtToSettlePaise)

            RepaymentResult(
                friendName = friendName,
                debtSettledPaise = debtToSettlePaise,
                remainingDebtPaise = remainingDebtPaise,
                excessAsExpensePaise = excessPaise,
                updatedSplitCount = updatedCount,
                transactionId = settlementTxId
            )
        }
    }

    suspend fun addFriendPaidExpense(
        personId: Long,
        mySharePaise: Long,
        totalBillPaise: Long? = null,
        vendor: String,
        categoryId: Long? = null,
        timestamp: Long = System.currentTimeMillis(),
        note: String = ""
    ): Long = withContext(Dispatchers.IO) {
        db.withTransaction {
            val person = personDao.getPersonById(personId)
            val friendName = person?.name ?: "Friend"

            val desc = buildString {
                if (totalBillPaise != null && totalBillPaise > mySharePaise) {
                    append("Total bill: ${CurrencyUtils.formatInr(totalBillPaise, includeSymbol = true)}. ")
                }
                if (note.isNotBlank()) {
                    append(note)
                }
            }.trim().ifBlank { null }

            val tx = TransactionEntity(
                amountPaise = mySharePaise,
                myActualSharePaise = mySharePaise,
                type = TransactionType.EXPENSE,
                paymentMode = "Paid by $friendName",
                rawMerchant = vendor.ifBlank { "Expense paid by $friendName" },
                friendlyVendorName = vendor.ifBlank { "Expense paid by $friendName" },
                categoryId = categoryId,
                timestamp = timestamp,
                description = desc,
                accountId = null,
                source = TransactionSource.MANUAL,
                confidence = 1.0f,
                paidByPersonId = personId
            )
            val txId = transactionDao.insertTransaction(tx)
            if (txId <= 0L) {
                throw DuplicateTransactionException("Friend-paid expense could not be inserted")
            }

            val splitItem = SplitItemEntity(
                transactionId = txId,
                personId = personId,
                amountOwedPaise = mySharePaise,
                amountPaidSoFarPaise = 0L,
                isSettled = false,
                createdAt = timestamp,
                direction = SplitDirection.OWED_BY_ME
            )
            splitDao.insertSplitItem(splitItem)

            txId
        }
    }

    suspend fun addManualTransaction(
        amountPaise: Long,
        type: TransactionType,
        accountId: Long?,
        toAccountId: Long? = null,
        vendor: String,
        categoryId: Long? = null,
        timestamp: Long = System.currentTimeMillis(),
        note: String = ""
    ): Long = withContext(Dispatchers.IO) {
        db.withTransaction {
            val account = accountId?.let { accountDao.getAccountById(it) }
            val toAccount = toAccountId?.let { accountDao.getAccountById(it) }

            when (type) {
                TransactionType.CC_BILL_TRANSFER -> {
                    val leg1 = TransactionEntity(
                        amountPaise = amountPaise,
                        myActualSharePaise = 0L,
                        type = TransactionType.CC_BILL_TRANSFER,
                        paymentMode = account?.displayName ?: "Savings",
                        rawMerchant = toAccount?.displayName ?: "Credit Card",
                        friendlyVendorName = "Payment to ${toAccount?.displayName ?: "Credit Card"}",
                        accountId = accountId,
                        timestamp = timestamp,
                        description = note.ifBlank { null },
                        isIncoming = false
                    )
                    val leg1Id = transactionDao.insertTransaction(leg1)

                    if (toAccountId != null) {
                        val leg2 = TransactionEntity(
                            amountPaise = amountPaise,
                            myActualSharePaise = 0L,
                            type = TransactionType.CC_BILL_TRANSFER,
                            paymentMode = toAccount?.displayName ?: "Credit Card",
                            rawMerchant = account?.displayName ?: "Savings",
                            friendlyVendorName = "Payment from ${account?.displayName ?: "Savings"}",
                            accountId = toAccountId,
                            timestamp = timestamp,
                            description = note.ifBlank { null },
                            isIncoming = true
                        )
                        transactionDao.insertTransaction(leg2)
                    }
                    leg1Id
                }
                TransactionType.OWN_TRANSFER -> {
                    val leg1 = TransactionEntity(
                        amountPaise = amountPaise,
                        myActualSharePaise = 0L,
                        type = TransactionType.OWN_TRANSFER,
                        paymentMode = account?.displayName ?: "Account",
                        rawMerchant = "Transfer to ${toAccount?.displayName ?: "Account"}",
                        friendlyVendorName = "Transfer to ${toAccount?.displayName ?: "Account"}",
                        accountId = accountId,
                        timestamp = timestamp,
                        description = ("Transfer to ${toAccount?.displayName ?: "Account"} | $note").trim().removeSuffix("|").trim(),
                        isIncoming = false
                    )
                    val leg1Id = transactionDao.insertTransaction(leg1)

                    if (toAccountId != null) {
                        val leg2 = TransactionEntity(
                            amountPaise = amountPaise,
                            myActualSharePaise = 0L,
                            type = TransactionType.OWN_TRANSFER,
                            paymentMode = toAccount?.displayName ?: "Account",
                            rawMerchant = "Transfer from ${account?.displayName ?: "Account"}",
                            friendlyVendorName = "Transfer from ${account?.displayName ?: "Account"}",
                            accountId = toAccountId,
                            timestamp = timestamp,
                            description = ("Transfer from ${account?.displayName ?: "Account"} | $note").trim().removeSuffix("|").trim(),
                            isIncoming = true
                        )
                        transactionDao.insertTransaction(leg2)
                    }
                    leg1Id
                }
                else -> {
                    val tx = TransactionEntity(
                        amountPaise = amountPaise,
                        myActualSharePaise = amountPaise,
                        type = type,
                        paymentMode = account?.displayName ?: "Cash / Manual",
                        rawMerchant = vendor.ifBlank { "Manual ${type.name.lowercase().replaceFirstChar { it.uppercase() }}" },
                        friendlyVendorName = vendor.ifBlank { "Manual ${type.name.lowercase().replaceFirstChar { it.uppercase() }}" },
                        categoryId = categoryId,
                        timestamp = timestamp,
                        accountId = accountId,
                        description = note.ifBlank { null }
                    )
                    transactionDao.insertTransaction(tx)
                }
            }
        }
    }

    suspend fun recordSplitPayment(splitId: Long, paymentAmountPaise: Long) = withContext(Dispatchers.IO) {
        splitDao.recordPayment(splitId, paymentAmountPaise)
    }

    suspend fun recordSplitPayment(splitId: Long, paymentAmount: Double) = withContext(Dispatchers.IO) {
        recordSplitPayment(splitId, CurrencyUtils.rupeesToPaise(paymentAmount))
    }

    suspend fun markSplitSettled(splitId: Long, isSettled: Boolean) = withContext(Dispatchers.IO) {
        splitDao.markSettled(splitId, isSettled)
    }

    suspend fun logOverpaymentAsAdvanceIncome(friendName: String, excessAmountPaise: Long) = withContext(Dispatchers.IO) {
        if (excessAmountPaise <= 0L) return@withContext
        val tx = TransactionEntity(
            amountPaise = excessAmountPaise,
            type = TransactionType.INCOME,
            paymentMode = "Cash/Manual",
            rawMerchant = "Advance from $friendName",
            friendlyVendorName = "Advance from $friendName",
            categoryId = null,
            timestamp = System.currentTimeMillis()
        )
        transactionDao.insertTransaction(tx)
    }

    suspend fun logOverpaymentAsIncome(excessAmount: Double, friendName: String) =
        logOverpaymentAsAdvanceIncome(friendName, CurrencyUtils.rupeesToPaise(excessAmount))

    // ─── Pending Settlement Suggestions & 1-Tap Alias Saving ──────────────────
    val pendingSuggestions: Flow<List<PendingSettlementSuggestionEntity>> = suggestionDao.getPendingSuggestions()

    suspend fun createSettlementSuggestion(suggestion: PendingSettlementSuggestionEntity): Long = withContext(Dispatchers.IO) {
        suggestionDao.insertSuggestion(suggestion)
    }

    /**
     * 1-Tap 'Confirm & Save Alias' button logic:
     * Settles the balance via FIFO, saves the detected SMS name to exactSmsAliases for future auto-settlement,
     * marks suggestion CONFIRMED, and updates transaction to SPLIT_SETTLEMENT.
     * Wrapped in db.withTransaction.
     */
    suspend fun confirmAndSaveAlias(suggestionId: Long): SettlementResult? = withContext(Dispatchers.IO) {
        db.withTransaction {
            val suggestion = suggestionDao.getSuggestionById(suggestionId) ?: return@withTransaction null
            val person = personDao.getPersonById(suggestion.suggestedPersonId) ?: return@withTransaction null

            // 1. Run FIFO settlement based on direction
            val result = if (suggestion.direction == SplitDirection.OWED_BY_ME) {
                // Outgoing repayment
                val unsettledRows = splitDao.getUnsettledSplitsForPersonAndDirectionSync(person.id, SplitDirection.OWED_BY_ME)
                val totalOwedBeforePaise = unsettledRows.sumOf { it.amountOwedPaise - it.amountPaidSoFarPaise }
                val debtToSettle = minOf(suggestion.amountPaise, totalOwedBeforePaise)
                val excess = maxOf(0L, suggestion.amountPaise - totalOwedBeforePaise)

                var remaining = debtToSettle
                var count = 0
                for (row in unsettledRows) {
                    if (remaining <= 0L) break
                    val rowRemaining = row.amountOwedPaise - row.amountPaidSoFarPaise
                    if (remaining < rowRemaining) {
                        splitDao.updateSplitItem(row.copy(amountPaidSoFarPaise = row.amountPaidSoFarPaise + remaining, isSettled = false))
                        remaining = 0L
                        count++
                    } else {
                        splitDao.updateSplitItem(row.copy(amountPaidSoFarPaise = row.amountOwedPaise, isSettled = true))
                        remaining -= rowRemaining
                        count++
                    }
                }

                // If transaction exists, update it to SPLIT_SETTLEMENT
                suggestion.transactionId?.let { txId ->
                    val tx = transactionDao.getTransactionByIdSync(txId)
                    if (tx != null) {
                        if (excess > 0L) {
                            transactionDao.updateTransaction(
                                tx.copy(
                                    amountPaise = debtToSettle,
                                    myActualSharePaise = 0L,
                                    type = TransactionType.SPLIT_SETTLEMENT,
                                    friendlyVendorName = "Repayment to ${person.name}"
                                )
                            )
                            val excessTx = tx.copy(
                                id = 0,
                                amountPaise = excess,
                                myActualSharePaise = excess,
                                type = TransactionType.EXPENSE,
                                friendlyVendorName = "Payment to ${person.name}",
                                description = "Excess repayment to ${person.name}",
                                upiRef = null,
                                reference = null
                            )
                            transactionDao.insertTransaction(excessTx)
                        } else {
                            transactionDao.updateTransaction(
                                tx.copy(
                                    type = TransactionType.SPLIT_SETTLEMENT,
                                    myActualSharePaise = 0L,
                                    friendlyVendorName = "Repayment to ${person.name}"
                                )
                            )
                        }
                    }
                }

                SettlementResult(
                    friendName = person.name,
                    settledAmountPaise = debtToSettle,
                    remainingOwedPaise = maxOf(0L, totalOwedBeforePaise - debtToSettle),
                    excessAmountPaise = excess,
                    updatedSplitCount = count
                )
            } else {
                // Incoming settlement
                val res = settleAmountForPersonPaise(person.id, suggestion.amountPaise)
                suggestion.transactionId?.let { txId ->
                    val tx = transactionDao.getTransactionByIdSync(txId)
                    if (tx != null) {
                        transactionDao.updateTransaction(
                            tx.copy(
                                type = TransactionType.SPLIT_SETTLEMENT,
                                friendlyVendorName = "Settlement from ${person.name}",
                                isIncoming = true
                            )
                        )
                    }
                }
                res
            }

            // 2. Add detectedSenderName to exactSmsAliases for future auto-settlement
            val existingAliases = person.exactSmsAliases.split(",")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toMutableList()

            if (!existingAliases.any { it.equals(suggestion.detectedSenderName.trim(), ignoreCase = true) }) {
                existingAliases.add(suggestion.detectedSenderName.trim())
                val updatedString = existingAliases.joinToString(", ")
                personDao.updatePerson(person.copy(exactSmsAliases = updatedString))
            }

            // 3. Mark suggestion CONFIRMED
            suggestionDao.updateStatus(suggestionId, SettlementSuggestionStatus.CONFIRMED)

            result
        }
    }

    suspend fun dismissSettlementSuggestion(suggestionId: Long) = withContext(Dispatchers.IO) {
        suggestionDao.updateStatus(suggestionId, SettlementSuggestionStatus.DISMISSED)
    }

    // ─── Review Queue API ─────────────────────────────────────────────────────
    val pendingReviewItems: Flow<List<ReviewItemEntity>> = reviewItemDao.getPendingReviewItems()
    val allReviewItems: Flow<List<ReviewItemEntity>> = reviewItemDao.getAllReviewItems()

    suspend fun getPendingReviewItemsList(): List<ReviewItemEntity> = withContext(Dispatchers.IO) {
        reviewItemDao.getPendingReviewItemsSync()
    }

    suspend fun acceptReviewItem(reviewItemId: Long, editedPayloadJson: String? = null) = withContext(Dispatchers.IO) {
        db.withTransaction {
            val item = reviewItemDao.getReviewItemById(reviewItemId) ?: return@withTransaction
            val payloadStr = editedPayloadJson ?: item.payloadJson
            val json = try { org.json.JSONObject(payloadStr) } catch (_: Exception) { null }

            if (json != null) {
                val type = json.optString("type", "")
                if (type == "CATEGORY_PREDICTION") {
                    val vendorName = json.optString("vendor", "")
                    val catName = json.optString("predictedCategory", "")
                    if (vendorName.isNotBlank() && catName.isNotBlank()) {
                        val catId = findOrCreateCategoryId(
                            name = catName,
                            color = "#10B981",
                            budgetPaise = 0L
                        )
                        vendorDao.insertVendor(
                            VendorEntity(
                                displayName = vendorName,
                                normalizedKey = vendorName.trim().lowercase(java.util.Locale.US),
                                categoryId = catId
                            )
                        )
                    }
                } else if (type == "ACCOUNT_ASSIGNMENT" || (json.has("assignedAccountId") && json.has("transactionId"))) {
                    val txId = json.optLong("transactionId", 0L)
                    val accId = json.optLong("assignedAccountId", 0L)
                    if (txId > 0L && accId > 0L) {
                        val tx = transactionDao.getTransactionByIdSync(txId)
                        val acc = accountDao.getAccountById(accId)
                        if (tx != null && acc != null) {
                            transactionDao.updateTransaction(
                                tx.copy(
                                    accountId = acc.id,
                                    paymentMode = acc.displayName
                                )
                            )
                        }
                    }
                } else if (item.origin == ReviewOrigin.AI || json.has("amountPaise") || json.has("amount")) {
                    val amountPaise = if (json.has("amountPaise")) {
                        json.optLong("amountPaise", 0L)
                    } else {
                        CurrencyUtils.rupeesToPaise(json.optDouble("amount", 0.0))
                    }
                    if (amountPaise > 0L) {
                        val typeStr = json.optString("type", "EXPENSE")
                        val txType = try { TransactionType.valueOf(typeStr) } catch (_: Exception) { TransactionType.EXPENSE }
                        val merchant = json.optString("merchant", "Unknown Merchant")
                        val rawText = json.optString("rawText", "")
                        val bankName = json.optString("bankName", "")
                        val last4 = json.optString("accountLast4", "")

                        val account = if (last4.isNotBlank()) {
                            accountDao.getAllAccountsSync().find { it.last4 == last4 }
                        } else null

                        val tx = TransactionEntity(
                            amountPaise = amountPaise,
                            myActualSharePaise = amountPaise,
                            type = txType,
                            paymentMode = account?.displayName ?: if (bankName.isNotBlank()) "$bankName ••$last4" else "Cash/Manual",
                            rawMerchant = merchant,
                            friendlyVendorName = merchant,
                            accountId = account?.id,
                            rawSms = rawText.takeIf { it.isNotBlank() },
                            source = TransactionSource.SMS,
                            confidence = item.confidence
                        )
                        val insertedTxId = transactionDao.insertTransaction(tx)
                        if (insertedTxId <= 0L) {
                            throw DuplicateTransactionException(
                                "Review transaction could not be inserted (duplicate)"
                            )
                        }
                    }
                }
            }

            reviewItemDao.updateStatus(reviewItemId, ReviewStatus.ACCEPTED)
        }
    }

    suspend fun editReviewItem(reviewItemId: Long, newPayloadJson: String) = withContext(Dispatchers.IO) {
        val item = reviewItemDao.getReviewItemById(reviewItemId) ?: return@withContext
        reviewItemDao.updateReviewItem(item.copy(payloadJson = newPayloadJson))
    }

    suspend fun discardReviewItem(reviewItemId: Long) = withContext(Dispatchers.IO) {
        reviewItemDao.updateStatus(reviewItemId, ReviewStatus.DISCARDED)
    }

    // ─── Rules Management & Learned Rules ─────────────────────────────────────
    val allRules: Flow<List<RuleEntity>> = ruleDao.getAllRules()

    suspend fun getAllRulesList(): List<RuleEntity> = withContext(Dispatchers.IO) {
        ruleDao.getAllRulesSync()
    }

    private suspend fun upsertRuleInternal(rule: RuleEntity): Long {
        val key = com.campusfold.tracker.rules.RuleEngine.buildDedupKey(rule)
        if (key.isEmpty()) return ruleDao.insertRule(rule)

        val existingMatches = ruleDao.getAllRulesSync().filter {
            com.campusfold.tracker.rules.RuleEngine.buildDedupKey(it) == key
        }
        if (existingMatches.isEmpty()) return ruleDao.insertRule(rule)

        val latest = existingMatches.maxBy { it.id }
        ruleDao.updateRule(rule.copy(id = latest.id))
        for (other in existingMatches) {
            if (other.id != latest.id) {
                ruleDao.deleteRuleById(other.id)
            }
        }
        return latest.id
    }

    suspend fun addRule(rule: RuleEntity): Long = withContext(Dispatchers.IO) {
        db.withTransaction {
            upsertRuleInternal(rule)
        }
    }

    suspend fun deduplicateExistingRules(): Int = withContext(Dispatchers.IO) {
        db.withTransaction {
            val duplicateIds = com.campusfold.tracker.rules.RuleEngine.findDuplicateRuleIdsToDelete(
                ruleDao.getAllRulesSync()
            )
            for (id in duplicateIds) {
                ruleDao.deleteRuleById(id)
            }
            duplicateIds.size
        }
    }

    suspend fun updateRule(rule: RuleEntity) = withContext(Dispatchers.IO) {
        ruleDao.updateRule(rule)
    }

    suspend fun deleteRule(rule: RuleEntity) = withContext(Dispatchers.IO) {
        ruleDao.deleteRule(rule)
    }

    suspend fun deleteRuleById(id: Long) = withContext(Dispatchers.IO) {
        ruleDao.deleteRuleById(id)
    }

    suspend fun toggleRuleEnabled(ruleId: Long, enabled: Boolean) = withContext(Dispatchers.IO) {
        val rule = ruleDao.getRuleById(ruleId) ?: return@withContext
        ruleDao.updateRule(rule.copy(enabled = enabled))
    }

    /**
     * Checks if a transaction edit (category change, vendor rename, or account fix)
     * warrants creating a LEARNED rule, and inserts it.
     */
    suspend fun createLearnedRuleForEdit(oldTx: TransactionEntity, newTx: TransactionEntity): Long? = withContext(Dispatchers.IO) {
        var createdRuleId: Long? = null

        // Case 1: Category Changed
        if (oldTx.categoryId != newTx.categoryId && newTx.categoryId != null) {
            val cat = categoryDao.getCategoryById(newTx.categoryId)
            val merchant = newTx.friendlyVendorName.ifBlank { newTx.rawMerchant }
            if (cat != null && merchant.isNotBlank()) {
                val conditions = listOf(
                    com.campusfold.tracker.rules.RuleCondition(
                        field = com.campusfold.tracker.rules.TransactionField.MERCHANT,
                        operator = com.campusfold.tracker.rules.ConditionOperator.EQUALS,
                        value = merchant
                    )
                )
                val actions = listOf(
                    com.campusfold.tracker.rules.RuleAction(
                        field = com.campusfold.tracker.rules.TransactionField.CATEGORY,
                        actionType = com.campusfold.tracker.rules.ActionType.SET,
                        value = cat.name
                    )
                )
                val rule = RuleEntity(
                    conditionsJson = com.campusfold.tracker.rules.RuleEngine.serializeConditions(conditions),
                    actionsJson = com.campusfold.tracker.rules.RuleEngine.serializeActions(actions),
                    priority = 10,
                    enabled = true,
                    source = RuleSource.LEARNED
                )
                createdRuleId = db.withTransaction { upsertRuleInternal(rule) }
            }
        }
        // Case 2: Vendor Renamed
        else if (oldTx.friendlyVendorName != newTx.friendlyVendorName && newTx.friendlyVendorName.isNotBlank()) {
            val raw = newTx.rawMerchant.ifBlank { oldTx.friendlyVendorName }
            val conditions = listOf(
                com.campusfold.tracker.rules.RuleCondition(
                    field = com.campusfold.tracker.rules.TransactionField.MERCHANT,
                    operator = com.campusfold.tracker.rules.ConditionOperator.EQUALS,
                    value = raw
                )
            )
            val actions = listOf(
                com.campusfold.tracker.rules.RuleAction(
                    field = com.campusfold.tracker.rules.TransactionField.MERCHANT,
                    actionType = com.campusfold.tracker.rules.ActionType.SET,
                    value = newTx.friendlyVendorName
                )
            )
            val rule = RuleEntity(
                conditionsJson = com.campusfold.tracker.rules.RuleEngine.serializeConditions(conditions),
                actionsJson = com.campusfold.tracker.rules.RuleEngine.serializeActions(actions),
                priority = 10,
                enabled = true,
                source = RuleSource.LEARNED
            )
            createdRuleId = db.withTransaction { upsertRuleInternal(rule) }
        }
        // Case 3: Account Fixed
        else if (oldTx.accountId != newTx.accountId && newTx.accountId != null) {
            val newAcc = accountDao.getAccountById(newTx.accountId)
            if (newAcc != null && !oldTx.rawSms.isNullOrBlank()) {
                val conditions = listOf(
                    com.campusfold.tracker.rules.RuleCondition(
                        field = com.campusfold.tracker.rules.TransactionField.SMS_TEXT,
                        operator = com.campusfold.tracker.rules.ConditionOperator.CONTAINS,
                        value = newAcc.last4
                    )
                )
                val actions = listOf(
                    com.campusfold.tracker.rules.RuleAction(
                        field = com.campusfold.tracker.rules.TransactionField.BANK_NAME,
                        actionType = com.campusfold.tracker.rules.ActionType.SET,
                        value = newAcc.displayName
                    )
                )
                val rule = RuleEntity(
                    conditionsJson = com.campusfold.tracker.rules.RuleEngine.serializeConditions(conditions),
                    actionsJson = com.campusfold.tracker.rules.RuleEngine.serializeActions(actions),
                    priority = 10,
                    enabled = true,
                    source = RuleSource.LEARNED
                )
                createdRuleId = db.withTransaction { upsertRuleInternal(rule) }
            }
        }

        createdRuleId
    }

    /**
     * Applies a rule to past matching transactions, respecting user-edited fields.
     */
    suspend fun applyRuleToPastTransactions(ruleId: Long): Int = withContext(Dispatchers.IO) {
        val rule = ruleDao.getRuleById(ruleId) ?: return@withContext 0
        val allTx = transactionDao.getAllTransactionsSync()
        val allCats = categoryDao.getAllCategoriesList().associate { it.name.lowercase(java.util.Locale.US) to it.id }
        var updatedCount = 0

        db.withTransaction {
            val toUpdate = mutableListOf<TransactionEntity>()
            for (tx in allTx) {
                val res = com.campusfold.tracker.rules.RuleEngine.evaluateRules(
                    transaction = tx,
                    rawSms = tx.rawSms,
                    account = null,
                    rules = listOf(rule)
                )
                if (res.appliedRuleIds.contains(ruleId)) {
                    var modified = res.modifiedTransaction
                    if (res.targetCategoryName != null) {
                        val catId = allCats[res.targetCategoryName.lowercase(java.util.Locale.US)]
                        if (catId != null) {
                            modified = modified.copy(categoryId = catId)
                        }
                    }
                    if (modified != tx) {
                        toUpdate.add(modified)
                        updatedCount++
                    }
                }
            }
            if (toUpdate.isNotEmpty()) {
                toUpdate.chunked(500).forEach { chunk ->
                    transactionDao.updateTransactions(chunk)
                }
            }
        }
        updatedCount
    }

    // ─── Preferences & Budgets ───────────────────────────────────────────────
    val lastSmsSyncTimestamp: Flow<Long> = appPreferences.lastSmsSyncTimestamp
    val overallMonthlyBudget: Flow<Double> = appPreferences.overallMonthlyBudget
    val hasCompletedOnboarding: Flow<Boolean> = appPreferences.hasCompletedOnboarding
    val userName: Flow<String> = appPreferences.userName
    val hideBalances: Flow<Boolean> = appPreferences.hideBalances
    val themeMode: Flow<String> = appPreferences.themeMode
    val dynamicColor: Flow<Boolean> = appPreferences.dynamicColor
    val seedColorHex: Flow<String> = appPreferences.seedColorHex
    val amoledMode: Flow<Boolean> = appPreferences.amoledMode

    suspend fun setLastSmsSyncTimestamp(timestamp: Long) = appPreferences.setLastSmsSyncTimestamp(timestamp)
    suspend fun setOverallMonthlyBudget(budget: Double) = appPreferences.setOverallMonthlyBudget(budget)
    suspend fun setCompletedOnboarding(completed: Boolean) = appPreferences.setCompletedOnboarding(completed)
    suspend fun setUserName(name: String) = appPreferences.setUserName(name)
    suspend fun setHideBalances(hide: Boolean) = appPreferences.setHideBalances(hide)
    suspend fun setThemeMode(mode: String) = appPreferences.setThemeMode(mode)
    suspend fun setDynamicColor(enabled: Boolean) = appPreferences.setDynamicColor(enabled)
    suspend fun setSeedColorHex(hex: String) = appPreferences.setSeedColorHex(hex)
    suspend fun setAmoledMode(enabled: Boolean) = appPreferences.setAmoledMode(enabled)

    suspend fun updateCategoryBudget(categoryId: Long, budget: Double) {
        setCategoryBudget(categoryId, CurrencyUtils.rupeesToPaise(budget))
    }

    // ─── True Personal Spend Analytics (type = 'EXPENSE' only) ────────────────

    fun getCurrentMonthCategorySpending(): Flow<List<CategorySpending>> = flow {
        val (start, end) = BudgetAlertEvaluator.getMonthTimeBounds()
        emitAll(categoryDao.getCategorySpendingForMonth(start, end))
    }

    fun getCurrentMonthVendorSpending(): Flow<List<VendorSpendingItem>> = flow {
        val (start, end) = BudgetAlertEvaluator.getMonthTimeBounds()
        emitAll(transactionDao.getVendorSpendingBetween(start, end))
    }

    fun getCurrentMonthTotalTrueSpend(): Flow<Double> = flow {
        val (start, end) = BudgetAlertEvaluator.getMonthTimeBounds()
        emitAll(transactionDao.getMonthTotalMyExpenseFlow(start, end).map { it ?: 0.0 })
    }

    fun getCurrentMonthTotalTrueSpendPaise(): Flow<Long> = flow {
        val (start, end) = BudgetAlertEvaluator.getMonthTimeBounds()
        emitAll(transactionDao.getMonthTotalMyExpenseFlowPaise(start, end).map { it ?: 0L })
    }

    // ─── 'Where to Control' Actionable Insights ──────────────────────────────

    /**
     * a) Burn Rate Warning: Any category where % of budget spent is significantly ahead of % of days elapsed.
     */
    fun getBurnRateWarnings(): Flow<List<BurnRateInsight>> = flow {
        val (start, end) = BudgetAlertEvaluator.getMonthTimeBounds()
        emitAll(
            categoryDao.getCategorySpendingForMonth(start, end).map { list ->
                val calendar = Calendar.getInstance()
                val dayOfMonth = calendar.get(Calendar.DAY_OF_MONTH)
                val totalDays = calendar.getActualMaximum(Calendar.DAY_OF_MONTH)
                val daysElapsedPercent = (dayOfMonth.toDouble() / totalDays.toDouble()) * 100.0

                list.mapNotNull { cat ->
                    val budgetPaise = cat.budgetPaise ?: return@mapNotNull null
                    if (budgetPaise <= 0L) return@mapNotNull null
                    val spentPercent = (cat.totalSpentPaise.toDouble() / budgetPaise.toDouble()) * 100.0
                    val pacingAhead = spentPercent - daysElapsedPercent
                    if (pacingAhead > 5.0) {
                        BurnRateInsight(
                            categoryName = cat.categoryName,
                            colorHex = cat.colorHex,
                            spentPaise = cat.totalSpentPaise,
                            budgetPaise = budgetPaise,
                            spentPercent = spentPercent,
                            daysElapsedPercent = daysElapsedPercent,
                            pacingAheadPercent = pacingAhead
                        )
                    } else null
                }.sortedByDescending { it.pacingAheadPercent }
            }
        )
    }

    /**
     * b) High-Frequency Leaks: Vendors with >5 transactions in the current week.
     */
    val highFrequencyLeaks: Flow<List<HighFrequencyLeak>>
        get() = flow {
            val sevenDaysAgo = System.currentTimeMillis() - 7 * 24 * 60 * 60 * 1000L
            emitAll(
                transactionDao.getHighFrequencyLeaksFlow(sevenDaysAgo).map { list ->
                    list.map {
                        HighFrequencyLeak(
                            vendorName = it.vendorName,
                            transactionCount = it.transactionCount,
                            totalSpentPaise = it.totalSpentPaise
                        )
                    }
                }
            )
        }

    /**
     * c) Week-over-Week Spike: Category with the highest ₹ increase compared to the previous 7 days.
     */
    suspend fun calculateWeekOverWeekSpike(): WeekOverWeekSpike? = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val weekMs = 7 * 24 * 60 * 60 * 1000L
        val currentWeekStart = now - weekMs
        val previousWeekStart = now - 2 * weekMs

        val currentWeekSpending = categoryDao.getCategorySpendBetweenSync(currentWeekStart, now)
        val previousWeekSpending = categoryDao.getCategorySpendBetweenSync(previousWeekStart, currentWeekStart)

        val previousMap = previousWeekSpending.associateBy { it.categoryId }

        val spikes = currentWeekSpending.map { curr ->
            val prevPaise = previousMap[curr.categoryId]?.totalSpentPaise ?: 0L
            val diffPaise = curr.totalSpentPaise - prevPaise
            val pct = if (prevPaise > 0L) (diffPaise.toDouble() / prevPaise.toDouble()) * 100.0 else if (curr.totalSpentPaise > 0L) 100.0 else 0.0
            WeekOverWeekSpike(
                categoryName = curr.categoryName,
                colorHex = curr.colorHex,
                currentWeekSpendPaise = curr.totalSpentPaise,
                previousWeekSpendPaise = prevPaise,
                increaseAmountPaise = diffPaise,
                percentIncrease = pct
            )
        }.filter { it.increaseAmountPaise > 0L }

        spikes.maxByOrNull { it.increaseAmountPaise }
    }

    /**
     * Manually map/link an incoming money transfer (Income) to an existing Expense.
     * Reduces the user's out-of-pocket share (myActualShare) on the expense,
     * marks the income as a SPLIT_SETTLEMENT so it doesn't inflate gross personal income,
     * and updates any corresponding split records on the expense.
     * Uses exact integer arithmetic on paise. Wrapped in db.withTransaction.
     */
    suspend fun linkIncomeToExpense(
        incomeTransactionId: Long,
        expenseTransactionId: Long,
        customOffsetAmount: Double? = null
    ) = withContext(Dispatchers.IO) {
        val offsetPaise = customOffsetAmount?.let { CurrencyUtils.rupeesToPaise(it) }
        linkIncomeToExpensePaise(incomeTransactionId, expenseTransactionId, offsetPaise)
    }

    suspend fun linkIncomeToExpensePaise(
        incomeTransactionId: Long,
        expenseTransactionId: Long,
        customOffsetAmountPaise: Long? = null
    ) = withContext(Dispatchers.IO) {
        if (customOffsetAmountPaise != null) {
            require(customOffsetAmountPaise > 0L) { "Offset amount must be greater than zero" }
        }
        require(incomeTransactionId != expenseTransactionId) { "Cannot link a transaction to itself" }
        db.withTransaction {
            val incomeTx = transactionDao.getTransactionByIdSync(incomeTransactionId) ?: return@withTransaction
            val expenseTx = transactionDao.getTransactionByIdSync(expenseTransactionId) ?: return@withTransaction

            require(incomeTx.linkedExpenseId == null) {
                "Income transaction #$incomeTransactionId is already linked to expense #${incomeTx.linkedExpenseId}"
            }
            require(expenseTx.linkedIncomeId == null) {
                "Expense transaction #$expenseTransactionId is already linked to income #${expenseTx.linkedIncomeId}"
            }

            val offsetPaise = customOffsetAmountPaise ?: incomeTx.amountPaise
            require(offsetPaise > 0L) { "Offset amount must be greater than zero" }

            // 1. Settle any OWED_TO_ME split items attached to this expense
            val splits = splitDao.getSplitsForTransactionSync(expenseTransactionId)
                .filter { it.direction == SplitDirection.OWED_TO_ME }
            var remainingPaise = offsetPaise
            var absorbedBySplitsPaise = 0L

            if (splits.isNotEmpty()) {
                for (split in splits) {
                    if (remainingPaise <= 0L) break
                    val unpaidPaise = maxOf(0L, split.amountOwedPaise - split.amountPaidSoFarPaise)
                    if (unpaidPaise > 0L) {
                        val paying = minOf(remainingPaise, unpaidPaise)
                        val newPaid = split.amountPaidSoFarPaise + paying
                        val isSettled = newPaid >= split.amountOwedPaise
                        splitDao.updateSplitItem(
                            split.copy(
                                amountPaidSoFarPaise = newPaid,
                                isSettled = isSettled
                            )
                        )
                        remainingPaise -= paying
                        absorbedBySplitsPaise += paying
                    }
                }
            }

            // 2. Reduce personal share on expense by unabsorbed portion (or full offset if no splits exist)
            val unabsorbedOffset = if (splits.isNotEmpty()) {
                maxOf(0L, offsetPaise - absorbedBySplitsPaise)
            } else {
                offsetPaise
            }
            val newMySharePaise = maxOf(0L, expenseTx.myActualSharePaise - unabsorbedOffset)

            // Update expense row with link column metadata and adjusted personal share
            transactionDao.updateTransaction(
                expenseTx.copy(
                    myActualSharePaise = newMySharePaise,
                    linkedIncomeId = incomeTx.id,
                    reimbursedOffsetPaise = offsetPaise,
                    previousSharePaise = expenseTx.myActualSharePaise
                )
            )

            // 3. Keep income row as INCOME with original friendlyVendorName! Populate link columns
            transactionDao.updateTransaction(
                incomeTx.copy(
                    linkedExpenseId = expenseTx.id,
                    reimbursedOffsetPaise = offsetPaise
                )
            )
        }
    }

    suspend fun unlinkTransaction(transactionId: Long): Unit = withContext(Dispatchers.IO) {
        db.withTransaction {
            val tx = transactionDao.getTransactionByIdSync(transactionId) ?: return@withTransaction

            val isIncomeLeg = tx.linkedExpenseId != null || tx.type == TransactionType.INCOME ||
                    (tx.type == TransactionType.SPLIT_SETTLEMENT && tx.friendlyVendorName.startsWith("Reimbursement for", ignoreCase = true)) ||
                    tx.description?.contains("[LINKED_TO_EXPENSE:") == true

            val (incomeTx, expenseTx) = if (isIncomeLeg) {
                val expenseId = tx.linkedExpenseId ?: run {
                    val descMatch = LINKED_TO_EXPENSE_ID_REGEX.find(tx.description ?: "")
                    descMatch?.groupValues?.get(1)?.toLongOrNull()
                } ?: run {
                    val label = tx.friendlyVendorName.removePrefix("Reimbursement for ").trim()
                    transactionDao.getAllTransactionsSync().firstOrNull {
                        it.type == TransactionType.EXPENSE && (it.friendlyVendorName == label || it.rawMerchant == label)
                    }?.id
                }
                val exp = expenseId?.let { transactionDao.getTransactionByIdSync(it) }
                Pair(tx, exp)
            } else {
                val incomeId = tx.linkedIncomeId ?: run {
                    val descMatch = LINKED_INCOME_ID_REGEX.find(tx.description ?: "")
                    descMatch?.groupValues?.get(1)?.toLongOrNull()
                }
                val inc = incomeId?.let { transactionDao.getTransactionByIdSync(it) }
                Pair(inc, tx)
            }

            if (expenseTx != null && incomeTx != null) {
                val offsetPaise = incomeTx.reimbursedOffsetPaise
                    ?: expenseTx.reimbursedOffsetPaise
                    ?: incomeTx.amountPaise

                val restoredShare = expenseTx.previousSharePaise
                    ?: minOf(expenseTx.amountPaise, expenseTx.myActualSharePaise + offsetPaise)

                val cleanedExpenseDesc = (expenseTx.description ?: "")
                    .replace(LINKED_INCOME_TAG_REGEX, "").trim().ifBlank { null }

                transactionDao.updateTransaction(
                    expenseTx.copy(
                        myActualSharePaise = restoredShare,
                        linkedIncomeId = null,
                        reimbursedOffsetPaise = null,
                        previousSharePaise = null,
                        description = cleanedExpenseDesc
                    )
                )

                // Revert split payments using running remainder across OWED_TO_ME splits
                val splits = splitDao.getSplitsForTransactionSync(expenseTx.id)
                    .filter { it.direction == SplitDirection.OWED_TO_ME }
                    .sortedByDescending { it.id }
                var remainingToReverse = offsetPaise
                for (split in splits) {
                    if (remainingToReverse <= 0L) break
                    if (split.amountPaidSoFarPaise > 0L) {
                        val reversing = minOf(remainingToReverse, split.amountPaidSoFarPaise)
                        val newPaid = maxOf(0L, split.amountPaidSoFarPaise - reversing)
                        splitDao.updateSplitItem(
                            split.copy(
                                amountPaidSoFarPaise = newPaid,
                                isSettled = newPaid >= split.amountOwedPaise
                            )
                        )
                        remainingToReverse -= reversing
                    }
                }

                // Restore income row
                val cleanedIncomeDesc = (incomeTx.description ?: "")
                    .replace(LINKED_EXPENSE_TAG_REGEX, "").trim().ifBlank { null }
                val restoredVendor = if (incomeTx.friendlyVendorName.startsWith("Reimbursement for", ignoreCase = true)) {
                    incomeTx.rawMerchant.ifBlank { "Income" }
                } else incomeTx.friendlyVendorName

                transactionDao.updateTransaction(
                    incomeTx.copy(
                        type = TransactionType.INCOME,
                        friendlyVendorName = restoredVendor,
                        linkedExpenseId = null,
                        reimbursedOffsetPaise = null,
                        description = cleanedIncomeDesc
                    )
                )
            }
        }
    }

    /**
     * Batch inserts a list of transactions wrapped in db.withTransaction.
     */
    suspend fun batchInsertTransactions(transactions: List<TransactionEntity>): List<Long> = withContext(Dispatchers.IO) {
        db.withTransaction {
            transactionDao.insertTransactions(transactions)
        }
    }

    /**
     * Fresh install starts completely empty.
     */
    suspend fun ensurePreseededData() = withContext(Dispatchers.IO) {
        if (categoryDao.getAllCategoriesList().isEmpty()) {
            val defaultCategories = listOf(
                CategoryEntity(name = "Food & Dining", color = "#10B981", budgetPaise = null),
                CategoryEntity(name = "Groceries", color = "#22C55E", budgetPaise = null),
                CategoryEntity(name = "Travel", color = "#06B6D4", budgetPaise = null),
                CategoryEntity(name = "Shopping", color = "#F59E0B", budgetPaise = null),
                CategoryEntity(name = "Entertainment", color = "#EC4899", budgetPaise = null),
                CategoryEntity(name = "Utilities", color = "#38BDF8", budgetPaise = null),
                CategoryEntity(name = "Healthcare", color = "#EF4444", budgetPaise = null),
                CategoryEntity(name = "Education", color = "#8B5CF6", budgetPaise = null),
                CategoryEntity(name = "Other", color = "#8B8F9C", budgetPaise = null)
            )
            categoryDao.insertCategories(defaultCategories)
        }
    }

    companion object {
        private val LINKED_TO_EXPENSE_ID_REGEX = Regex("""\[LINKED_TO_EXPENSE:(\d+)""")
        private val LINKED_INCOME_ID_REGEX = Regex("""\[LINKED_INCOME:(\d+)""")
        private val LINKED_INCOME_TAG_REGEX = Regex("""\[LINKED_INCOME:\d+\|OFFSET:\d+\]""")
        private val LINKED_EXPENSE_TAG_REGEX = Regex("""\[LINKED_TO_EXPENSE:\d+\|OFFSET:\d+(?:\|PREV_SHARE:\d+)?\]""")

        fun parseEditedFields(jsonStr: String): Set<String> {
            if (jsonStr.isBlank() || jsonStr == "[]") return emptySet()
            return try {
                val arr = JSONArray(jsonStr)
                val set = mutableSetOf<String>()
                for (i in 0 until arr.length()) set.add(arr.getString(i))
                set
            } catch (_: Exception) {
                emptySet()
            }
        }
    }
}
