package com.campusfold.tracker

import android.content.Context
import android.content.ContextWrapper
import com.campusfold.tracker.data.DuplicateTransactionException
import com.campusfold.tracker.data.PassthroughTransactionRunner
import com.campusfold.tracker.data.TransactionRepository
import com.campusfold.tracker.data.dao.TransactionDao
import com.campusfold.tracker.data.entity.AccountEntity
import com.campusfold.tracker.data.entity.AccountType
import com.campusfold.tracker.data.entity.BalanceSource
import com.campusfold.tracker.data.entity.PersonEntity
import com.campusfold.tracker.data.entity.ReviewItemEntity
import com.campusfold.tracker.data.entity.ReviewOrigin
import com.campusfold.tracker.data.entity.ReviewStatus
import com.campusfold.tracker.data.entity.SplitDirection
import com.campusfold.tracker.data.entity.SplitItemEntity
import com.campusfold.tracker.data.entity.TransactionEntity
import com.campusfold.tracker.data.entity.TransactionType
import com.campusfold.tracker.data.pref.AppPreferences
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class TransactionRepositoryIntegrityTest {

    private class FakeFilesContext(private val rootDir: File) : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = rootDir
    }

    /**
     * Simulates SQLite unique index ON CONFLICT IGNORE returning -1L when upiRef, reference,
     * or rawMessageHash collides (or when forced).
     */
    private class DuplicateConflictFakeDb(private val forceInsertReturnZeroOrNeg: Long? = null) : TestFakeAppDatabase() {
        private val conflictTxDao = object : FakeBaseTransactionDao() {
            override suspend fun insertTransaction(transaction: TransactionEntity): Long {
                forceInsertReturnZeroOrNeg?.let { return it }
                val hasUpiConflict = !transaction.upiRef.isNullOrBlank() &&
                    transactions.values.any { it.upiRef == transaction.upiRef }
                val hasRefConflict = !transaction.reference.isNullOrBlank() &&
                    transactions.values.any { it.reference == transaction.reference }
                val hasHashConflict = !transaction.rawMessageHash.isNullOrBlank() &&
                    transactions.values.any { it.rawMessageHash == transaction.rawMessageHash }
                if (hasUpiConflict || hasRefConflict || hasHashConflict) {
                    return -1L
                }
                return super.insertTransaction(transaction)
            }
        }

        override fun transactionDao(): TransactionDao = conflictTxDao
    }

    private fun createRepo(db: TestFakeAppDatabase, tempDir: File): TransactionRepository {
        val ctx = FakeFilesContext(tempDir)
        return TransactionRepository(
            db = db,
            appPreferences = AppPreferences(ctx),
            context = ctx,
            transactionRunner = PassthroughTransactionRunner
        )
    }

    // ─── DATA-3: DuplicateTransactionException & no orphan split_items ───────

    @Test
    fun `DATA-3 addTransaction throws DuplicateTransactionException without leaving orphan splits`(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("repo_data3_tx").toFile()
        try {
            val db = DuplicateConflictFakeDb()
            val repo = createRepo(db, tempDir)
            db.personDaoInstance.persons[1L] = PersonEntity(id = 1L, name = "Aarav")

            val first = TransactionEntity(
                amountPaise = 400_00L,
                myActualSharePaise = 400_00L,
                type = TransactionType.EXPENSE,
                rawMerchant = "Cafe",
                friendlyVendorName = "Cafe",
                upiRef = "UPI1234567890",
                timestamp = 1_750_000_000_000L
            )
            repo.addTransaction(first)

            var threw = false
            try {
                repo.addTransaction(
                    first.copy(id = 0L),
                    listOf(SplitItemEntity(transactionId = 0L, personId = 1L, amountOwedPaise = 200_00L))
                )
            } catch (_: DuplicateTransactionException) {
                threw = true
            }

            assertTrue("Expected DuplicateTransactionException on <= 0L insert", threw)
            assertTrue("Orphan split_items must not be inserted", db.splitItemDaoInstance.splits.isEmpty())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `DATA-3 addFriendPaidExpense throws DuplicateTransactionException without orphan splits`(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("repo_data3_friend").toFile()
        try {
            val db = DuplicateConflictFakeDb(forceInsertReturnZeroOrNeg = 0L)
            val repo = createRepo(db, tempDir)
            db.personDaoInstance.persons[2L] = PersonEntity(id = 2L, name = "Rohan")

            var threw = false
            try {
                repo.addFriendPaidExpense(
                    personId = 2L,
                    mySharePaise = 300_00L,
                    totalBillPaise = 600_00L,
                    vendor = "Dominos"
                )
            } catch (_: DuplicateTransactionException) {
                threw = true
            }

            assertTrue("Expected DuplicateTransactionException when insert returns <= 0L", threw)
            assertTrue("Orphan split_items must not be created", db.splitItemDaoInstance.splits.isEmpty())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `DATA-3 acceptReviewItem throws DuplicateTransactionException on duplicate insert`(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("repo_data3_review").toFile()
        try {
            val db = DuplicateConflictFakeDb(forceInsertReturnZeroOrNeg = -1L)
            val repo = createRepo(db, tempDir)
            val itemId = db.reviewItemDaoInstance.insertReviewItem(
                ReviewItemEntity(
                    origin = ReviewOrigin.AI,
                    payloadJson = """{"amount": 250.0, "type": "EXPENSE", "merchant": "Bistro"}""",
                    reason = "Low confidence AI parse",
                    confidence = 0.70f,
                    status = ReviewStatus.PENDING
                )
            )

            var threw = false
            try {
                repo.acceptReviewItem(itemId)
            } catch (_: DuplicateTransactionException) {
                threw = true
            }
            assertTrue("Expected DuplicateTransactionException from acceptReviewItem", threw)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    // ─── DATA-7: Settlement/Repayment/Link preconditions & no ₹0 row ──────────

    @Test
    fun `DATA-7 settleAmountForPersonPaise and repayFriendDebtPaise enforce positive amounts and skip zero settlement row`(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("repo_data7_splits").toFile()
        try {
            val db = TestFakeAppDatabase()
            val repo = createRepo(db, tempDir)
            db.personDaoInstance.persons[1L] = PersonEntity(id = 1L, name = "Neha")
            db.accountDaoInstance.accounts[1L] = AccountEntity(
                id = 1L,
                bankName = "Axis",
                bankKey = "axis",
                last4 = "2003",
                displayName = "Axis Savings",
                type = AccountType.SAVINGS
            )

            for (badAmount in listOf(0L, -100L)) {
                var settleThrew = false
                try {
                    repo.settleAmountForPersonPaise(1L, badAmount)
                } catch (_: IllegalArgumentException) {
                    settleThrew = true
                }
                assertTrue("settleAmountForPersonPaise must reject $badAmount", settleThrew)

                var repayThrew = false
                try {
                    repo.repayFriendDebtPaise(1L, 1L, badAmount)
                } catch (_: IllegalArgumentException) {
                    repayThrew = true
                }
                assertTrue("repayFriendDebtPaise must reject $badAmount", repayThrew)
            }

            // When no OWED_BY_ME debt exists, repayFriendDebtPaise must skip creating a ₹0 SPLIT_SETTLEMENT row
            val res = repo.repayFriendDebtPaise(personId = 1L, accountId = 1L, amountToPayPaise = 500_00L)
            assertEquals(0L, res.debtSettledPaise)
            assertEquals(0L, res.transactionId)
            assertEquals(500_00L, res.excessAsExpensePaise)
            assertTrue(
                "Must not insert a ₹0 SPLIT_SETTLEMENT row",
                db.transactionDaoInstance.transactions.values.none { it.type == TransactionType.SPLIT_SETTLEMENT }
            )
            assertEquals(1, db.transactionDaoInstance.transactions.size)
            assertEquals(TransactionType.EXPENSE, db.transactionDaoInstance.transactions.values.single().type)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `DATA-7 linkIncomeToExpensePaise rejects self-link, non-positive offset, and already-linked rows`(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("repo_data7_link").toFile()
        try {
            val db = TestFakeAppDatabase()
            val repo = createRepo(db, tempDir)
            db.transactionDaoInstance.transactions[10L] = TransactionEntity(
                id = 10L, amountPaise = 500_00L, myActualSharePaise = 500_00L,
                type = TransactionType.EXPENSE, timestamp = 1_750_000_000_000L
            )
            db.transactionDaoInstance.transactions[11L] = TransactionEntity(
                id = 11L, amountPaise = 200_00L, myActualSharePaise = 200_00L,
                type = TransactionType.INCOME, timestamp = 1_750_000_100_000L
            )
            db.transactionDaoInstance.transactions[12L] = TransactionEntity(
                id = 12L, amountPaise = 200_00L, myActualSharePaise = 200_00L,
                type = TransactionType.INCOME, timestamp = 1_750_000_200_000L
            )
            db.transactionDaoInstance.transactions[13L] = TransactionEntity(
                id = 13L, amountPaise = 300_00L, myActualSharePaise = 300_00L,
                type = TransactionType.EXPENSE, timestamp = 1_750_000_300_000L
            )

            // Self-link rejected
            var selfLinkThrew = false
            try {
                repo.linkIncomeToExpensePaise(10L, 10L)
            } catch (_: IllegalArgumentException) {
                selfLinkThrew = true
            }
            assertTrue(selfLinkThrew)

            // Non-positive custom offset rejected
            for (badOffset in listOf(0L, -50L)) {
                var offsetThrew = false
                try {
                    repo.linkIncomeToExpensePaise(11L, 10L, badOffset)
                } catch (_: IllegalArgumentException) {
                    offsetThrew = true
                }
                assertTrue("Offset $badOffset must be rejected", offsetThrew)
            }

            // Valid link succeeds
            repo.linkIncomeToExpensePaise(11L, 10L)

            // Re-linking already-linked income rejected
            var alreadyLinkedIncomeThrew = false
            try {
                repo.linkIncomeToExpensePaise(11L, 13L)
            } catch (_: IllegalArgumentException) {
                alreadyLinkedIncomeThrew = true
            }
            assertTrue(alreadyLinkedIncomeThrew)

            // Re-linking already-linked expense rejected
            var alreadyLinkedExpenseThrew = false
            try {
                repo.linkIncomeToExpensePaise(12L, 10L)
            } catch (_: IllegalArgumentException) {
                alreadyLinkedExpenseThrew = true
            }
            assertTrue(alreadyLinkedExpenseThrew)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    // ─── DATA-12: Unlinking surviving partner row on delete/bulkDelete ───────

    @Test
    fun `DATA-12 deleteTransaction, deleteTransactionById, and bulkDeleteTransactions unlink surviving partner`(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("repo_data12_unlink").toFile()
        try {
            val db = TestFakeAppDatabase()
            val repo = createRepo(db, tempDir)

            // Pair 1: deleteTransaction(income) -> surviving expense.linkedIncomeId cleared
            db.transactionDaoInstance.transactions[1L] = TransactionEntity(
                id = 1L, amountPaise = 1000_00L, myActualSharePaise = 1000_00L,
                type = TransactionType.EXPENSE, timestamp = 1_750_000_000_000L
            )
            db.transactionDaoInstance.transactions[2L] = TransactionEntity(
                id = 2L, amountPaise = 500_00L, myActualSharePaise = 500_00L,
                type = TransactionType.INCOME, timestamp = 1_750_000_001_000L
            )
            repo.linkIncomeToExpensePaise(2L, 1L)
            repo.deleteTransaction(db.transactionDaoInstance.transactions[2L]!!)
            assertNull(db.transactionDaoInstance.transactions[1L]!!.linkedIncomeId)

            // Pair 2: deleteTransactionById(expense) -> surviving income.linkedExpenseId cleared
            db.transactionDaoInstance.transactions[3L] = TransactionEntity(
                id = 3L, amountPaise = 800_00L, myActualSharePaise = 800_00L,
                type = TransactionType.EXPENSE, timestamp = 1_750_000_002_000L
            )
            db.transactionDaoInstance.transactions[4L] = TransactionEntity(
                id = 4L, amountPaise = 300_00L, myActualSharePaise = 300_00L,
                type = TransactionType.INCOME, timestamp = 1_750_000_003_000L
            )
            repo.linkIncomeToExpensePaise(4L, 3L)
            repo.deleteTransactionById(3L)
            assertNull(db.transactionDaoInstance.transactions[4L]!!.linkedExpenseId)

            // Pair 3: bulkDeleteTransactions(listOf(income)) -> surviving expense.linkedIncomeId cleared
            db.transactionDaoInstance.transactions[5L] = TransactionEntity(
                id = 5L, amountPaise = 600_00L, myActualSharePaise = 600_00L,
                type = TransactionType.EXPENSE, timestamp = 1_750_000_004_000L
            )
            db.transactionDaoInstance.transactions[6L] = TransactionEntity(
                id = 6L, amountPaise = 200_00L, myActualSharePaise = 200_00L,
                type = TransactionType.INCOME, timestamp = 1_750_000_005_000L
            )
            repo.linkIncomeToExpensePaise(6L, 5L)
            repo.bulkDeleteTransactions(listOf(6L))
            assertNull(db.transactionDaoInstance.transactions[5L]!!.linkedIncomeId)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    // ─── DATA-16: backfillMissingIsIncoming & hasDiscrepancy ─────────────────

    @Test
    fun `DATA-16 backfillMissingIsIncoming populates legacy null rows and preserves explicit rows`(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("repo_data16_backfill").toFile()
        try {
            val db = TestFakeAppDatabase()
            val repo = createRepo(db, tempDir)

            db.transactionDaoInstance.transactions[1L] = TransactionEntity(
                id = 1L, amountPaise = 100_00L, type = TransactionType.INCOME, isIncoming = null
            )
            db.transactionDaoInstance.transactions[2L] = TransactionEntity(
                id = 2L, amountPaise = 100_00L, type = TransactionType.EXPENSE, isIncoming = null
            )
            db.transactionDaoInstance.transactions[3L] = TransactionEntity(
                id = 3L, amountPaise = 100_00L, type = TransactionType.REFUND, isIncoming = null
            )
            db.transactionDaoInstance.transactions[4L] = TransactionEntity(
                id = 4L, amountPaise = 100_00L, type = TransactionType.SPLIT_SETTLEMENT,
                friendlyVendorName = "Settlement from Riya", isIncoming = null
            )
            db.transactionDaoInstance.transactions[5L] = TransactionEntity(
                id = 5L, amountPaise = 100_00L, type = TransactionType.OWN_TRANSFER,
                friendlyVendorName = "Transfer from Cafe", isIncoming = false // explicit, must NOT be flipped
            )

            val updatedCount = repo.backfillMissingIsIncoming()
            assertEquals(4, updatedCount)
            assertEquals(true, db.transactionDaoInstance.transactions[1L]!!.isIncoming)
            assertEquals(false, db.transactionDaoInstance.transactions[2L]!!.isIncoming)
            assertEquals(true, db.transactionDaoInstance.transactions[3L]!!.isIncoming)
            assertEquals(true, db.transactionDaoInstance.transactions[4L]!!.isIncoming)
            assertEquals(false, db.transactionDaoInstance.transactions[5L]!!.isIncoming)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `DATA-16 hasDiscrepancy requires valid bank balance and timestamp`(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("repo_data16_discrepancy").toFile()
        try {
            val db = TestFakeAppDatabase()
            val repo = createRepo(db, tempDir)

            val noBankTimestamp = AccountEntity(
                id = 1L,
                bankName = "HDFC",
                bankKey = "hdfc",
                last4 = "1111",
                displayName = "HDFC",
                type = AccountType.SAVINGS,
                openingBalancePaise = 5000_00L,
                openingAsOf = 1000L,
                anchorSet = true,
                balancePaise = 0L,
                balanceAsOf = 0L,
                balanceSource = BalanceSource.AUTO
            )
            assertFalse(repo.computeDerivedAccountBalance(noBankTimestamp, emptyList()).hasDiscrepancy)

            val negativeBankBalance = noBankTimestamp.copy(balancePaise = -100L, balanceAsOf = 2000L)
            assertFalse(repo.computeDerivedAccountBalance(negativeBankBalance, emptyList()).hasDiscrepancy)

            val realDiscrepancy = noBankTimestamp.copy(balancePaise = 4200_00L, balanceAsOf = 2000L)
            val derived = repo.computeDerivedAccountBalance(realDiscrepancy, emptyList())
            assertTrue(derived.hasDiscrepancy)
            assertEquals(4200_00L, derived.discrepancyBankBalancePaise)

            val matchingBank = noBankTimestamp.copy(balancePaise = 5000_00L, balanceAsOf = 2000L)
            assertFalse(repo.computeDerivedAccountBalance(matchingBank, emptyList()).hasDiscrepancy)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
