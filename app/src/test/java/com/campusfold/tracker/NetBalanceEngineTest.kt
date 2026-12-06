package com.campusfold.tracker

import android.content.Context
import android.content.ContextWrapper
import com.campusfold.tracker.data.TransactionRepository
import com.campusfold.tracker.data.entity.AccountEntity
import com.campusfold.tracker.data.entity.AccountType
import com.campusfold.tracker.data.entity.BalanceSource
import com.campusfold.tracker.data.entity.TransactionEntity
import com.campusfold.tracker.data.entity.TransactionType
import com.campusfold.tracker.data.pref.AppPreferences
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class NetBalanceEngineTest {

    private lateinit var tempDir: File
    private lateinit var fakeDb: TestFakeAppDatabase
    private lateinit var repo: TransactionRepository

    private class FakeFilesContext(private val rootDir: File) : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = rootDir
    }

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("net_balance_test").toFile()
        fakeDb = TestFakeAppDatabase()
        val ctx = FakeFilesContext(tempDir)
        repo = TransactionRepository(fakeDb, AppPreferences(ctx), ctx)
    }

    @Test
    fun testDerivedBalancesAndNetOverviewUseRealRepository(): Unit = runBlocking {
        val savings = AccountEntity(
            id = 1L,
            bankName = "Axis Bank",
            bankKey = "axis",
            last4 = "2003",
            displayName = "Axis Savings",
            type = AccountType.SAVINGS,
            openingBalancePaise = 50000_00L,
            openingAsOf = 1000L,
            anchorSet = true,
            balancePaise = 50000_00L,
            balanceSource = BalanceSource.AUTO
        )
        val creditCard = AccountEntity(
            id = 2L,
            bankName = "PNB Card",
            bankKey = "pnb",
            last4 = "8598",
            displayName = "PNB Card",
            type = AccountType.CREDIT_CARD,
            openingOwedPaise = 10000_00L,
            openingAsOf = 1000L,
            anchorSet = true,
            creditLimitPaise = 100000_00L,
            balanceSource = BalanceSource.AUTO
        )
        fakeDb.accountDaoInstance.accounts[1L] = savings
        fakeDb.accountDaoInstance.accounts[2L] = creditCard

        val txs = listOf(
            // Savings expense: -2000
            TransactionEntity(
                id = 1L,
                accountId = 1L,
                amountPaise = 2000_00L,
                myActualSharePaise = 2000_00L,
                type = TransactionType.EXPENSE,
                timestamp = 2000L,
                isIncoming = false
            ),
            // CC expense: +3000 owed
            TransactionEntity(
                id = 2L,
                accountId = 2L,
                amountPaise = 3000_00L,
                myActualSharePaise = 3000_00L,
                type = TransactionType.EXPENSE,
                timestamp = 2000L,
                isIncoming = false
            ),
            // CC bill transfer: -5000 from savings, -5000 from CC owed -> net unchanged
            TransactionEntity(
                id = 3L,
                accountId = 1L,
                amountPaise = 5000_00L,
                myActualSharePaise = 0L,
                type = TransactionType.CC_BILL_TRANSFER,
                timestamp = 3000L,
                isIncoming = false
            ),
            TransactionEntity(
                id = 4L,
                accountId = 2L,
                amountPaise = 5000_00L,
                myActualSharePaise = 0L,
                type = TransactionType.CC_BILL_TRANSFER,
                timestamp = 3000L,
                isIncoming = true
            ),
            // Pre-anchor transaction must be ignored
            TransactionEntity(
                id = 5L,
                accountId = 1L,
                amountPaise = 99999_00L,
                myActualSharePaise = 99999_00L,
                type = TransactionType.EXPENSE,
                timestamp = 500L,
                isIncoming = false
            )
        )
        txs.forEach { fakeDb.transactionDaoInstance.transactions[it.id] = it }
        // Recreate repo after seeding fake DAOs whose getAll* flows snapshot at construction time
        val ctx = FakeFilesContext(tempDir)
        repo = TransactionRepository(fakeDb, AppPreferences(ctx), ctx)

        val derivedSavings = repo.computeDerivedAccountBalance(savings, txs)
        val derivedCard = repo.computeDerivedAccountBalance(creditCard, txs)

        assertEquals(43000_00L, derivedSavings.derivedBalancePaise)
        assertEquals(8000_00L, derivedCard.derivedOwedPaise)
        assertEquals(92000_00L, derivedCard.availableCreditPaise)

        val overview = repo.netBalanceOverview.first()
        assertEquals(43000_00L, overview.totalSavingsBalancePaise)
        assertEquals(8000_00L, overview.totalCardOwedPaise)
        assertEquals(35000_00L, overview.netAvailableBalancePaise)
        assertEquals(0, overview.unanchoredAccountsCount)

        tempDir.deleteRecursively()
    }

    @Test
    fun testComputeDerivedAccountBalanceHonorsExplicitIsIncomingOverVendorSubstring() {
        val savings = AccountEntity(
            id = 10L,
            bankName = "HDFC",
            bankKey = "hdfc",
            last4 = "1234",
            displayName = "HDFC",
            type = AccountType.SAVINGS,
            openingBalancePaise = 10000_00L,
            openingAsOf = 1000L,
            anchorSet = true
        )
        // Vendor name contains "from" (DATA-13 regression), but isIncoming = false
        val debitWithFrom = TransactionEntity(
            id = 11L,
            accountId = 10L,
            amountPaise = 1500_00L,
            myActualSharePaise = 1500_00L,
            type = TransactionType.OWN_TRANSFER,
            friendlyVendorName = "Transfer from Cafe",
            timestamp = 2000L,
            isIncoming = false
        )

        val derived = repo.computeDerivedAccountBalance(savings, listOf(debitWithFrom))
        assertEquals(8500_00L, derived.derivedBalancePaise)
        assertFalse(derived.hasDiscrepancy)
        tempDir.deleteRecursively()
    }
}
