package com.ferret.tracker.data.model

import com.ferret.tracker.data.entity.AccountEntity
import com.ferret.tracker.data.entity.CategoryEntity
import com.ferret.tracker.data.entity.PersonEntity
import com.ferret.tracker.data.entity.RuleEntity
import com.ferret.tracker.data.entity.SplitItemEntity
import com.ferret.tracker.data.entity.TransactionEntity
import com.ferret.tracker.data.entity.VendorEntity

/**
 * In-memory cache context passed through batch message ingestion passes.
 * Eliminates redundant N+1 queries by caching accounts, vendors, categories,
 * active rules, recent transactions, and person/split settlement state across chunk iterations.
 */
data class IngestBatchContext(
    val accounts: MutableList<AccountEntity>,
    var recentTransactions: List<TransactionEntity>,
    val vendors: MutableList<VendorEntity>,
    val categories: MutableList<CategoryEntity>,
    val activeRules: List<RuleEntity>,
    val autoAcceptAi: Boolean,
    val persons: List<PersonEntity> = emptyList(),
    var netPendingBalancesByPerson: Map<Long, Long> = emptyMap(),
    val unsettledOwedByMeSplitsByPerson: Map<Long, List<SplitItemEntity>> = emptyMap()
)
