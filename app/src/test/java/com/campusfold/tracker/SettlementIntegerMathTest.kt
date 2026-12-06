package com.campusfold.tracker

import android.content.Context
import android.content.ContextWrapper
import com.campusfold.tracker.data.TransactionRepository
import com.campusfold.tracker.data.entity.PersonEntity
import com.campusfold.tracker.data.entity.SplitDirection
import com.campusfold.tracker.data.entity.SplitItemEntity
import com.campusfold.tracker.data.pref.AppPreferences
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SettlementIntegerMathTest {

    private lateinit var tempDir: File
    private lateinit var fakeDb: TestFakeAppDatabase
    private lateinit var repo: TransactionRepository

    private class FakeFilesContext(private val rootDir: File) : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = rootDir
    }

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("settlement_math_test").toFile()
        fakeDb = TestFakeAppDatabase()
        val ctx = FakeFilesContext(tempDir)
        repo = TransactionRepository(fakeDb, AppPreferences(ctx), ctx)
        fakeDb.personDaoInstance.persons[1L] = PersonEntity(id = 1L, name = "Friend")
    }

    @Test
    fun testPartialSettlementExactIntegerMath(): Unit = runBlocking {
        try {
            fakeDb.splitItemDaoInstance.splits[1L] = SplitItemEntity(
                id = 1L,
                transactionId = 101L,
                personId = 1L,
                amountOwedPaise = 500_00L,
                amountPaidSoFarPaise = 0L,
                isSettled = false,
                direction = SplitDirection.OWED_TO_ME
            )

            val result = repo.settleAmountForPersonPaise(personId = 1L, amountToSettlePaise = 200_00L)

            assertEquals(200_00L, result.settledAmountPaise)
            assertEquals(300_00L, result.remainingOwedPaise)
            assertEquals(0L, result.excessAmountPaise)
            assertEquals(1, result.updatedSplitCount)
            assertEquals(200_00L, fakeDb.splitItemDaoInstance.splits[1L]!!.amountPaidSoFarPaise)
            assertFalse(fakeDb.splitItemDaoInstance.splits[1L]!!.isSettled)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun testMultiRowFifoSettlementWithExcess(): Unit = runBlocking {
        try {
            fakeDb.splitItemDaoInstance.splits[1L] = SplitItemEntity(
                id = 1L,
                transactionId = 101L,
                personId = 1L,
                amountOwedPaise = 333_33L,
                amountPaidSoFarPaise = 0L,
                isSettled = false,
                createdAt = 1000L,
                direction = SplitDirection.OWED_TO_ME
            )
            fakeDb.splitItemDaoInstance.splits[2L] = SplitItemEntity(
                id = 2L,
                transactionId = 102L,
                personId = 1L,
                amountOwedPaise = 166_67L,
                amountPaidSoFarPaise = 0L,
                isSettled = false,
                createdAt = 2000L,
                direction = SplitDirection.OWED_TO_ME
            )

            val result = repo.settleAmountForPersonPaise(personId = 1L, amountToSettlePaise = 600_00L)

            assertEquals(500_00L, result.settledAmountPaise)
            assertEquals(0L, result.remainingOwedPaise)
            assertEquals(100_00L, result.excessAmountPaise)
            assertEquals(2, result.updatedSplitCount)
            assertTrue(fakeDb.splitItemDaoInstance.splits[1L]!!.isSettled)
            assertTrue(fakeDb.splitItemDaoInstance.splits[2L]!!.isSettled)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
