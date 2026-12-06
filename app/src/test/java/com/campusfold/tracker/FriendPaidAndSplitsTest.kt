package com.campusfold.tracker

import android.content.Context
import android.content.ContextWrapper
import com.campusfold.tracker.data.TransactionRepository
import com.campusfold.tracker.data.entity.AccountEntity
import com.campusfold.tracker.data.entity.AccountType
import com.campusfold.tracker.data.entity.PersonEntity
import com.campusfold.tracker.data.entity.SplitDirection
import com.campusfold.tracker.data.entity.SplitItemEntity
import com.campusfold.tracker.data.entity.TransactionType
import com.campusfold.tracker.data.pref.AppPreferences
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class FriendPaidAndSplitsTest {

    private lateinit var tempDir: File
    private lateinit var fakeDb: TestFakeAppDatabase
    private lateinit var repo: TransactionRepository

    private class FakeFilesContext(private val rootDir: File) : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = rootDir
    }

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("friend_paid_test").toFile()
        fakeDb = TestFakeAppDatabase()
        val ctx = FakeFilesContext(tempDir)
        repo = TransactionRepository(fakeDb, AppPreferences(ctx), ctx)
    }

    @Test
    fun testAddFriendPaidExpenseCreatesOwedByMeSplitWithoutAccountDebit(): Unit = runBlocking {
        try {
            fakeDb.personDaoInstance.persons[10L] = PersonEntity(id = 10L, name = "Aman")

            val txId = repo.addFriendPaidExpense(
                personId = 10L,
                mySharePaise = 450_00L,
                totalBillPaise = 900_00L,
                vendor = "Zomato",
                timestamp = 1_750_000_000_000L
            )

            val savedTx = fakeDb.transactionDaoInstance.transactions[txId]!!
            assertNull(savedTx.accountId)
            assertEquals(10L, savedTx.paidByPersonId)
            assertEquals(450_00L, savedTx.amountPaise)
            assertEquals(450_00L, savedTx.myActualSharePaise)
            assertEquals(TransactionType.EXPENSE, savedTx.type)

            val splits = fakeDb.splitItemDaoInstance.splits.values.filter { it.transactionId == txId }
            assertEquals(1, splits.size)
            assertEquals(SplitDirection.OWED_BY_ME, splits[0].direction)
            assertEquals(450_00L, splits[0].amountOwedPaise)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun testRepayFriendDebtPaiseSettlesFifoAndRecordsExcessAsExpense(): Unit = runBlocking {
        try {
            fakeDb.personDaoInstance.persons[10L] = PersonEntity(id = 10L, name = "Rahul")
            fakeDb.accountDaoInstance.accounts[1L] = AccountEntity(
                id = 1L,
                bankName = "Axis",
                bankKey = "axis",
                last4 = "2003",
                displayName = "Axis Savings",
                type = AccountType.SAVINGS,
                balancePaise = 5000_00L
            )
            fakeDb.splitItemDaoInstance.splits[1L] = SplitItemEntity(
                id = 1L,
                transactionId = 100L,
                personId = 10L,
                amountOwedPaise = 300_00L,
                amountPaidSoFarPaise = 0L,
                isSettled = false,
                createdAt = 1000L,
                direction = SplitDirection.OWED_BY_ME
            )
            fakeDb.splitItemDaoInstance.splits[2L] = SplitItemEntity(
                id = 2L,
                transactionId = 101L,
                personId = 10L,
                amountOwedPaise = 200_00L,
                amountPaidSoFarPaise = 0L,
                isSettled = false,
                createdAt = 2000L,
                direction = SplitDirection.OWED_BY_ME
            )

            val result = repo.repayFriendDebtPaise(
                personId = 10L,
                accountId = 1L,
                amountToPayPaise = 650_00L,
                timestamp = 3000L
            )

            assertEquals(500_00L, result.debtSettledPaise)
            assertEquals(0L, result.remainingDebtPaise)
            assertEquals(150_00L, result.excessAsExpensePaise)
            assertEquals(2, result.updatedSplitCount)
            assertTrue(fakeDb.splitItemDaoInstance.splits[1L]!!.isSettled)
            assertTrue(fakeDb.splitItemDaoInstance.splits[2L]!!.isSettled)

            val txs = fakeDb.transactionDaoInstance.transactions.values.toList()
            assertEquals(2, txs.size)
            assertTrue(txs.any { it.type == TransactionType.SPLIT_SETTLEMENT && it.amountPaise == 500_00L && it.isIncoming == false })
            assertTrue(txs.any { it.type == TransactionType.EXPENSE && it.amountPaise == 150_00L })
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
