package com.campusfold.tracker

import android.content.Context
import android.content.ContextWrapper
import com.campusfold.tracker.data.TransactionRepository
import com.campusfold.tracker.data.entity.TransactionEntity
import com.campusfold.tracker.data.entity.TransactionType
import com.campusfold.tracker.data.pref.AppPreferences
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class IncomeExpenseMappingTest {

    private lateinit var tempDir: File
    private lateinit var fakeDb: TestFakeAppDatabase
    private lateinit var repo: TransactionRepository

    private class FakeFilesContext(private val rootDir: File) : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = rootDir
    }

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("income_expense_map_test").toFile()
        fakeDb = TestFakeAppDatabase()
        val ctx = FakeFilesContext(tempDir)
        repo = TransactionRepository(fakeDb, AppPreferences(ctx), ctx)
    }

    @Test
    fun testLinkAndUnlinkIncomeToExpensePreservesNormalIncomeType(): Unit = runBlocking {
        try {
            fakeDb.transactionDaoInstance.transactions[10L] = TransactionEntity(
                id = 10L,
                amountPaise = 1200_00L,
                myActualSharePaise = 1200_00L,
                type = TransactionType.EXPENSE,
                paymentMode = "Axis Bank XX2003",
                rawMerchant = "Bistro Dinner",
                friendlyVendorName = "Bistro Dinner",
                timestamp = 1_750_000_000_000L
            )
            fakeDb.transactionDaoInstance.transactions[11L] = TransactionEntity(
                id = 11L,
                amountPaise = 400_00L,
                myActualSharePaise = 400_00L,
                type = TransactionType.INCOME,
                paymentMode = "UPI",
                rawMerchant = "Pratosh via UPI",
                friendlyVendorName = "Pratosh via UPI",
                timestamp = 1_750_000_100_000L
            )

            repo.linkIncomeToExpensePaise(incomeTransactionId = 11L, expenseTransactionId = 10L)

            val linkedExpense = fakeDb.transactionDaoInstance.transactions[10L]!!
            val linkedIncome = fakeDb.transactionDaoInstance.transactions[11L]!!

            assertEquals(800_00L, linkedExpense.myActualSharePaise)
            assertEquals(11L, linkedExpense.linkedIncomeId)
            assertEquals(400_00L, linkedExpense.reimbursedOffsetPaise)
            assertEquals(1200_00L, linkedExpense.previousSharePaise)

            // v2.0.2+ preserves INCOME type and original vendor name
            assertEquals(TransactionType.INCOME, linkedIncome.type)
            assertEquals(10L, linkedIncome.linkedExpenseId)
            assertEquals("Pratosh via UPI", linkedIncome.friendlyVendorName)

            repo.unlinkTransaction(11L)

            val unlinkedExpense = fakeDb.transactionDaoInstance.transactions[10L]!!
            val unlinkedIncome = fakeDb.transactionDaoInstance.transactions[11L]!!
            assertEquals(1200_00L, unlinkedExpense.myActualSharePaise)
            assertNull(unlinkedExpense.linkedIncomeId)
            assertNull(unlinkedIncome.linkedExpenseId)
            assertEquals(TransactionType.INCOME, unlinkedIncome.type)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun testReimbursementExceedingShareClampsToZero(): Unit = runBlocking {
        try {
            fakeDb.transactionDaoInstance.transactions[20L] = TransactionEntity(
                id = 20L,
                amountPaise = 300_00L,
                myActualSharePaise = 200_00L,
                type = TransactionType.EXPENSE,
                paymentMode = "Axis Bank XX2003",
                rawMerchant = "Coffee",
                friendlyVendorName = "Coffee",
                timestamp = 1_750_000_000_000L
            )
            fakeDb.transactionDaoInstance.transactions[21L] = TransactionEntity(
                id = 21L,
                amountPaise = 500_00L,
                myActualSharePaise = 500_00L,
                type = TransactionType.INCOME,
                paymentMode = "UPI",
                rawMerchant = "Friend",
                friendlyVendorName = "Friend",
                timestamp = 1_750_000_100_000L
            )

            repo.linkIncomeToExpensePaise(incomeTransactionId = 21L, expenseTransactionId = 20L)

            val updatedExpense = fakeDb.transactionDaoInstance.transactions[20L]!!
            assertEquals(0L, updatedExpense.myActualSharePaise)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
