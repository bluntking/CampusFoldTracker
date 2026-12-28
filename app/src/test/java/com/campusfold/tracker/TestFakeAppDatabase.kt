package com.campusfold.tracker

import androidx.room.DatabaseConfiguration
import androidx.room.InvalidationTracker
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import com.campusfold.tracker.data.AppDatabase
import com.campusfold.tracker.data.dao.*
import com.campusfold.tracker.data.entity.AiCacheEntity
import com.campusfold.tracker.data.entity.CategoryEntity
import com.campusfold.tracker.data.entity.PersonEntity
import com.campusfold.tracker.data.entity.RuleEntity
import com.campusfold.tracker.data.entity.SplitDirection
import com.campusfold.tracker.data.entity.SplitItemEntity
import com.campusfold.tracker.data.model.CategoryPeriodSpend
import com.campusfold.tracker.data.model.CategorySpending
import com.campusfold.tracker.data.model.PersonWithBalance
import com.campusfold.tracker.data.model.UnsettledBillItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import java.lang.reflect.Proxy
import java.util.concurrent.Executor

class TestFakeRuleDao : RuleDao {
    val rules = mutableMapOf<Long, RuleEntity>()
    private var idCounter = 1L

    override fun getAllRules(): Flow<List<RuleEntity>> = flowOf(rules.values.toList())
    override suspend fun getActiveRulesSync(): List<RuleEntity> = rules.values.filter { it.enabled }
    override suspend fun getRuleById(id: Long): RuleEntity? = rules[id]
    override suspend fun getAllRulesSync(): List<RuleEntity> = rules.values.toList()
    override suspend fun insertRule(rule: RuleEntity): Long {
        val id = if (rule.id > 0) rule.id else idCounter++
        rules[id] = rule.copy(id = id)
        return id
    }
    override suspend fun insertRules(rules: List<RuleEntity>): List<Long> = rules.map { insertRule(it) }
    override suspend fun updateRule(rule: RuleEntity) { rules[rule.id] = rule }
    override suspend fun deleteRule(rule: RuleEntity) { rules.remove(rule.id) }
    override suspend fun deleteRuleById(id: Long) { rules.remove(id) }
}

class TestFakeAiCacheDao : AiCacheDao {
    private val cache = mutableMapOf<String, AiCacheEntity>()
    override suspend fun getByInputHash(inputHash: String): AiCacheEntity? = cache[inputHash]
    override suspend fun getByInputHashAndTask(inputHash: String, task: String): AiCacheEntity? =
        cache[inputHash]?.takeIf { it.task == task }
    override suspend fun insertCache(cache: AiCacheEntity) { this.cache[cache.inputHash] = cache }
    override suspend fun clearAll() { cache.clear() }
}

class TestFakeCategoryDao : CategoryDao {
    val categories = mutableMapOf<Long, CategoryEntity>()
    private var idCounter = 1L

    override fun getAllCategories(): Flow<List<CategoryEntity>> = flowOf(categories.values.toList())
    override suspend fun getAllCategoriesList(): List<CategoryEntity> = categories.values.toList()
    override suspend fun getCategoryById(id: Long): CategoryEntity? = categories[id]
    override suspend fun getCategoryByName(name: String): CategoryEntity? =
        categories.values.find { it.name.equals(name, ignoreCase = true) }
    override suspend fun insertCategory(category: CategoryEntity): Long {
        val id = if (category.id > 0) category.id else idCounter++
        categories[id] = category.copy(id = id)
        return id
    }
    override suspend fun insertCategories(categories: List<CategoryEntity>): List<Long> =
        categories.map { insertCategory(it) }
    override suspend fun updateCategory(category: CategoryEntity) { categories[category.id] = category }
    override suspend fun deleteCategory(category: CategoryEntity) { categories.remove(category.id) }
    override suspend fun deleteCategoryById(id: Long) { categories.remove(id) }
    override fun getCategorySpending(): Flow<List<CategorySpending>> = flowOf(emptyList())
    override fun getCategorySpendingForMonth(startOfMonth: Long, endOfMonth: Long): Flow<List<CategorySpending>> = flowOf(emptyList())
    override suspend fun getCategorySpendingForMonthSync(startOfMonth: Long, endOfMonth: Long): List<CategorySpending> = emptyList()
    override suspend fun getCategorySpendBetweenSync(start: Long, end: Long): List<CategoryPeriodSpend> = emptyList()
}

class TestFakePersonDao : PersonDao {
    val persons = mutableMapOf<Long, PersonEntity>()
    private var idCounter = 1L

    override fun getAllPersons(): Flow<List<PersonEntity>> = flowOf(persons.values.toList())
    override suspend fun getAllPersonsList(): List<PersonEntity> = persons.values.toList()
    override suspend fun getPersonById(id: Long): PersonEntity? = persons[id]
    override fun getPersonsWithBalances(): Flow<List<PersonWithBalance>> = flowOf(emptyList())
    override suspend fun getPersonWithBalance(personId: Long): PersonWithBalance? = null
    override suspend fun insertPerson(person: PersonEntity): Long {
        val id = if (person.id > 0) person.id else idCounter++
        persons[id] = person.copy(id = id)
        return id
    }
    override suspend fun insertPersons(persons: List<PersonEntity>): List<Long> = persons.map { insertPerson(it) }
    override suspend fun updatePerson(person: PersonEntity) { persons[person.id] = person }
    override suspend fun deletePerson(person: PersonEntity) { persons.remove(person.id) }
    override suspend fun deletePersonById(id: Long) { persons.remove(id) }
}

class TestFakeSplitItemDao : SplitItemDao {
    val splits = mutableMapOf<Long, SplitItemEntity>()
    private var idCounter = 1L

    override suspend fun getNetPendingBalanceForPersonSync(personId: Long): Long =
        splits.values.filter { it.personId == personId && !it.isSettled }.sumOf {
            val rem = it.amountOwedPaise - it.amountPaidSoFarPaise
            if (it.direction == SplitDirection.OWED_TO_ME) rem else -rem
        }
    override suspend fun getAllNetPendingBalancesSync(): List<PersonPendingBalance> =
        splits.values.filter { !it.isSettled }
            .groupBy { it.personId }
            .map { (personId, rows) ->
                val net = rows.sumOf {
                    val rem = it.amountOwedPaise - it.amountPaidSoFarPaise
                    if (it.direction == SplitDirection.OWED_TO_ME) rem else -rem
                }
                PersonPendingBalance(personId, net)
            }
    override fun getNetPendingBalanceForPerson(personId: Long): Flow<Long> = flowOf(0L)
    override fun getSplitsForTransaction(transactionId: Long): Flow<List<SplitItemEntity>> =
        flowOf(splits.values.filter { it.transactionId == transactionId })
    override suspend fun getSplitsForTransactionSync(transactionId: Long): List<SplitItemEntity> =
        splits.values.filter { it.transactionId == transactionId }
    override suspend fun getUnsettledSplitsForPersonSync(personId: Long): List<SplitItemEntity> =
        splits.values.filter { it.personId == personId && !it.isSettled && it.direction == SplitDirection.OWED_TO_ME }
            .sortedBy { it.createdAt }
    override suspend fun getUnsettledSplitsForPersonAndDirectionSync(personId: Long, direction: SplitDirection): List<SplitItemEntity> =
        splits.values.filter { it.personId == personId && !it.isSettled && it.direction == direction }
            .sortedBy { it.createdAt }
    override fun getUnsettledSplitsForPerson(personId: Long): Flow<List<SplitItemEntity>> =
        flowOf(splits.values.filter { it.personId == personId && !it.isSettled })
    override fun getAllUnsettledSplits(): Flow<List<SplitItemEntity>> =
        flowOf(splits.values.filter { !it.isSettled })
    override suspend fun getAllUnsettledSplitsSync(): List<SplitItemEntity> =
        splits.values.filter { !it.isSettled }.sortedBy { it.createdAt }
    override suspend fun getAllSplitsSync(): List<SplitItemEntity> = splits.values.toList()
    override suspend fun getSplitById(id: Long): SplitItemEntity? = splits[id]
    override fun getUnsettledBillsForPerson(personId: Long): Flow<List<UnsettledBillItem>> = flowOf(emptyList())
    override fun getAllUnsettledBills(): Flow<List<UnsettledBillItem>> = flowOf(emptyList())
    override suspend fun insertSplitItem(split: SplitItemEntity): Long {
        val id = if (split.id > 0) split.id else idCounter++
        splits[id] = split.copy(id = id)
        return id
    }
    override suspend fun insertSplitItems(splits: List<SplitItemEntity>): List<Long> =
        splits.map { insertSplitItem(it) }
    override suspend fun updateSplitItem(split: SplitItemEntity) { splits[split.id] = split }
    override suspend fun deleteSplitItem(split: SplitItemEntity) { splits.remove(split.id) }
    override suspend fun reassignSplits(oldTxId: Long, newTxId: Long) {
        splits.entries.filter { it.value.transactionId == oldTxId }.forEach { (id, s) ->
            splits[id] = s.copy(transactionId = newTxId)
        }
    }
    override suspend fun deleteSplitsForTransaction(transactionId: Long) {
        val keys = splits.values.filter { it.transactionId == transactionId }.map { it.id }
        keys.forEach { splits.remove(it) }
    }
    override suspend fun clearAll() { splits.clear() }
    override suspend fun recordPayment(splitId: Long, paymentAmountPaise: Long) {
        splits[splitId]?.let {
            val safePay = paymentAmountPaise.coerceAtLeast(0L)
            val newPaid = minOf(it.amountOwedPaise, it.amountPaidSoFarPaise + safePay)
            splits[splitId] = it.copy(amountPaidSoFarPaise = newPaid, isSettled = newPaid >= it.amountOwedPaise)
        }
    }
    override suspend fun markSettled(id: Long, isSettled: Boolean) {
        splits[id]?.let { splits[id] = it.copy(isSettled = isSettled) }
    }
}

open class TestFakeAppDatabase : AppDatabase() {
    val processedMessageDaoInstance = FakeProcessedMessageDao()
    val unparsedMessageDaoInstance = FakeUnparsedMessageDao()
    val transactionDaoInstance = FakeTransactionDao()
    val accountDaoInstance = FakeAccountDao()
    val accountAliasDaoInstance = FakeAccountAliasDao()
    val vendorDaoInstance = FakeVendorDao()
    val categoryDaoInstance = TestFakeCategoryDao()
    val personDaoInstance = TestFakePersonDao()
    val splitItemDaoInstance = TestFakeSplitItemDao()
    val suggestionDaoInstance = FakePendingSettlementSuggestionDao()
    val scanHistoryDaoInstance = FakeScanHistoryDao()
    val reviewItemDaoInstance = FakeReviewItemDao()
    val mergeLogDaoInstance = FakeMergeMergeLogDao()
    val notSamePairDaoInstance = FakeMergeNotSamePairDao()
    val ruleDaoInstance = TestFakeRuleDao()
    val aiCacheDaoInstance = TestFakeAiCacheDao()

    private val recordingDb: SupportSQLiteDatabase = Migration3To4Test.createRecordingDb(mutableListOf())
    private val fakeHelper: SupportSQLiteOpenHelper = Proxy.newProxyInstance(
        SupportSQLiteOpenHelper::class.java.classLoader,
        arrayOf(SupportSQLiteOpenHelper::class.java)
    ) { _, method, _ ->
        when (method.name) {
            "getWritableDatabase", "getReadableDatabase" -> recordingDb
            "getDatabaseName" -> "test_fake.db"
            else -> null
        }
    } as SupportSQLiteOpenHelper

    init {
        val directExecutor = Executor { it.run() }
        try {
            val queryField = RoomDatabase::class.java.getDeclaredField("internalQueryExecutor")
            queryField.isAccessible = true
            queryField.set(this, directExecutor)
            val txField = RoomDatabase::class.java.getDeclaredField("internalTransactionExecutor")
            txField.isAccessible = true
            txField.set(this, directExecutor)
            val helperField = RoomDatabase::class.java.getDeclaredField("internalOpenHelper")
            helperField.isAccessible = true
            helperField.set(this, fakeHelper)
            val mainThreadField = RoomDatabase::class.java.getDeclaredField("allowMainThreadQueries")
            mainThreadField.isAccessible = true
            mainThreadField.setBoolean(this, true)
        } catch (_: Exception) {
            // Fallback if Room internals differ
        }
    }

    override fun processedMessageDao(): ProcessedMessageDao = processedMessageDaoInstance
    override fun unparsedMessageDao(): UnparsedMessageDao = unparsedMessageDaoInstance
    open override fun transactionDao(): TransactionDao = transactionDaoInstance
    override fun accountDao(): AccountDao = accountDaoInstance
    override fun accountAliasDao(): AccountAliasDao = accountAliasDaoInstance
    override fun vendorDao(): VendorDao = vendorDaoInstance
    override fun categoryDao(): CategoryDao = categoryDaoInstance
    override fun personDao(): PersonDao = personDaoInstance
    override fun splitItemDao(): SplitItemDao = splitItemDaoInstance
    override fun pendingSettlementSuggestionDao(): PendingSettlementSuggestionDao = suggestionDaoInstance
    override fun scanHistoryDao(): ScanHistoryDao = scanHistoryDaoInstance
    override fun reviewItemDao(): ReviewItemDao = reviewItemDaoInstance
    override fun mergeLogDao(): MergeLogDao = mergeLogDaoInstance
    override fun notSamePairDao(): NotSamePairDao = notSamePairDaoInstance
    override fun ruleDao(): RuleDao = ruleDaoInstance
    override fun aiCacheDao(): AiCacheDao = aiCacheDaoInstance

    override fun clearAllTables() {
        transactionDaoInstance.transactions.clear()
        accountDaoInstance.accounts.clear()
        categoryDaoInstance.categories.clear()
        personDaoInstance.persons.clear()
        splitItemDaoInstance.splits.clear()
        ruleDaoInstance.rules.clear()
        mergeLogDaoInstance.logs.clear()
        unparsedMessageDaoInstance.messages.clear()
    }

    @Deprecated("Deprecated in Java")
    override fun beginTransaction() {}

    @Deprecated("Deprecated in Java")
    override fun setTransactionSuccessful() {}

    @Deprecated("Deprecated in Java")
    override fun endTransaction() {}

    override fun inTransaction(): Boolean = false

    override fun createInvalidationTracker(): InvalidationTracker {
        return InvalidationTracker(this, emptyMap(), emptyMap(), "transactions")
    }

    override fun createOpenHelper(config: DatabaseConfiguration): SupportSQLiteOpenHelper = fakeHelper
}
