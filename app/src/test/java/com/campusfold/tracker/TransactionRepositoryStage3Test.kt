package com.campusfold.tracker

import android.content.Context
import android.content.ContextWrapper
import com.campusfold.tracker.data.TransactionRepository
import com.campusfold.tracker.data.entity.CategoryEntity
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

class TransactionRepositoryStage3Test {

    private lateinit var tempDir: File
    private lateinit var fakeDb: TestFakeAppDatabase
    private lateinit var repo: TransactionRepository

    private class FakeFilesContext(private val rootDir: File) : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = rootDir
    }

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("repo_stage3_test").toFile()
        fakeDb = TestFakeAppDatabase()
        val ctx = FakeFilesContext(tempDir)
        repo = TransactionRepository(fakeDb, AppPreferences(ctx), ctx)
    }

    @Test
    fun `DATA-8 bulkDeleteTransactions and bulkRecategorizeTransactions handle over 1000 IDs`(): Unit = runBlocking {
        try {
            val ids = (1L..1200L).toList()
            for (id in ids) {
                fakeDb.transactionDaoInstance.transactions[id] = TransactionEntity(
                    id = id,
                    amountPaise = 100_00L,
                    myActualSharePaise = 100_00L,
                    type = TransactionType.EXPENSE,
                    timestamp = 1_750_000_000_000L + id
                )
            }

            repo.bulkRecategorizeTransactions(ids, categoryId = 7L)
            assertTrue(fakeDb.transactionDaoInstance.transactions.values.all { it.categoryId == 7L })

            val deleted = repo.bulkDeleteTransactions(ids)
            assertEquals(1200, deleted.size)
            assertTrue(fakeDb.transactionDaoInstance.transactions.isEmpty())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `DATA-11 updateCategoryBudget delegates to setCategoryBudget and marks editedFields`(): Unit = runBlocking {
        try {
            fakeDb.categoryDaoInstance.categories[1L] = CategoryEntity(
                id = 1L,
                name = "Food",
                color = "#10B981",
                budgetPaise = null,
                editedFields = "[]"
            )

            repo.updateCategoryBudget(categoryId = 1L, budget = 2500.0)

            val updated = fakeDb.categoryDaoInstance.categories[1L]!!
            assertEquals(2500_00L, updated.budgetPaise)
            assertTrue(updated.editedFields.contains("budgetPaise"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `DATA-13 addTransaction rejects negative or excessive split amounts`(): Unit = runBlocking {
        try {
            val tx = TransactionEntity(
                amountPaise = 500_00L,
                myActualSharePaise = 500_00L,
                type = TransactionType.EXPENSE,
                timestamp = 1_750_000_000_000L
            )
            var threwForNegative = false
            try {
                repo.addTransaction(
                    tx,
                    listOf(SplitItemEntity(transactionId = 0L, personId = 1L, amountOwedPaise = -100L))
                )
            } catch (_: IllegalArgumentException) {
                threwForNegative = true
            }
            assertTrue("Expected IllegalArgumentException for negative split", threwForNegative)

            var threwForExcess = false
            try {
                repo.addTransaction(
                    tx,
                    listOf(SplitItemEntity(transactionId = 0L, personId = 1L, amountOwedPaise = 600_00L))
                )
            } catch (_: IllegalArgumentException) {
                threwForExcess = true
            }
            assertTrue("Expected IllegalArgumentException for split > transaction amount", threwForExcess)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
