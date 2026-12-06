package com.campusfold.tracker

import android.content.Context
import android.content.ContextWrapper
import com.campusfold.tracker.data.TransactionRepository
import com.campusfold.tracker.data.entity.AccountEntity
import com.campusfold.tracker.data.entity.AccountType
import com.campusfold.tracker.data.entity.CategoryEntity
import com.campusfold.tracker.data.entity.RuleEntity
import com.campusfold.tracker.data.entity.RuleSource
import com.campusfold.tracker.data.entity.SplitItemEntity
import com.campusfold.tracker.data.entity.TransactionEntity
import com.campusfold.tracker.data.entity.TransactionType
import com.campusfold.tracker.data.pref.AppPreferences
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ResetDataTest {

    private lateinit var tempDir: File
    private lateinit var fakeDb: TestFakeAppDatabase
    private lateinit var repo: TransactionRepository

    private class FakeFilesContext(private val rootDir: File) : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = rootDir
    }

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("reset_data_test").toFile()
        fakeDb = TestFakeAppDatabase()
        val ctx = FakeFilesContext(tempDir)
        repo = TransactionRepository(fakeDb, AppPreferences(ctx), ctx)
    }

    @Test
    fun testClearTransactionsOnlyClearsTransactionsAndPreservesMetadata(): Unit = runBlocking {
        try {
            fakeDb.accountDaoInstance.accounts[1L] = AccountEntity(
                id = 1L,
                bankName = "HDFC",
                bankKey = "hdfc",
                last4 = "4321",
                displayName = "HDFC Savings",
                type = AccountType.SAVINGS,
                openingBalancePaise = 25000_00L,
                balancePaise = 18000_00L
            )
            fakeDb.transactionDaoInstance.transactions[1L] = TransactionEntity(
                id = 1L,
                timestamp = 1_750_000_000_000L,
                amountPaise = 7000_00L,
                type = TransactionType.EXPENSE,
                friendlyVendorName = "Cafe"
            )
            fakeDb.splitItemDaoInstance.splits[1L] = SplitItemEntity(
                id = 1L,
                transactionId = 1L,
                personId = 2L,
                amountOwedPaise = 2000_00L
            )
            fakeDb.categoryDaoInstance.categories[1L] = CategoryEntity(id = 1L, name = "Food", color = "#10B981")
            fakeDb.ruleDaoInstance.rules[1L] = RuleEntity(
                id = 1L,
                conditionsJson = "[]",
                actionsJson = "[]",
                source = RuleSource.USER
            )

            repo.clearTransactionsOnly()

            assertTrue(fakeDb.transactionDaoInstance.transactions.isEmpty())
            assertTrue(fakeDb.splitItemDaoInstance.splits.isEmpty())
            assertEquals(1, fakeDb.accountDaoInstance.accounts.size)
            assertEquals(1, fakeDb.categoryDaoInstance.categories.size)
            assertEquals(1, fakeDb.ruleDaoInstance.rules.size)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun testResetEverythingWipesTransactionsAccountsAndCategories(): Unit = runBlocking {
        try {
            fakeDb.accountDaoInstance.accounts[1L] = AccountEntity(
                id = 1L,
                bankName = "HDFC",
                bankKey = "hdfc",
                last4 = "1234",
                displayName = "HDFC"
            )
            fakeDb.categoryDaoInstance.categories[1L] = CategoryEntity(id = 1L, name = "Custom", color = "#10B981")
            fakeDb.transactionDaoInstance.transactions[1L] = TransactionEntity(
                id = 1L,
                timestamp = 1_750_000_000_000L,
                amountPaise = 100L,
                type = TransactionType.EXPENSE
            )

            repo.resetEverything()

            assertTrue(fakeDb.transactionDaoInstance.transactions.isEmpty())
            assertTrue(fakeDb.accountDaoInstance.accounts.isEmpty())
            assertTrue(
                "Custom category should be wiped by resetEverything",
                fakeDb.categoryDaoInstance.categories.values.none { it.name == "Custom" }
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
