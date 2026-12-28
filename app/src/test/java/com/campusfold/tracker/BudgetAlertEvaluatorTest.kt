package com.campusfold.tracker

import android.content.Context
import android.content.ContextWrapper
import com.campusfold.tracker.data.entity.CategoryEntity
import com.campusfold.tracker.data.entity.TransactionEntity
import com.campusfold.tracker.data.entity.TransactionType
import com.campusfold.tracker.data.pref.AppPreferences
import com.campusfold.tracker.domain.budget.BudgetAlertEvaluator
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Calendar

class BudgetAlertEvaluatorTest {

    private class FakeFilesContext(private val rootDir: File) : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = rootDir
    }

    private fun currentYearMonthKey(): String {
        val cal = Calendar.getInstance()
        return String.format("%04d-%02d", cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1)
    }

    @Test
    fun testThresholdCalculation() {
        val budget = 2000.0

        assertEquals(0, BudgetAlertEvaluator.calculateThreshold(0.0, budget))
        assertEquals(0, BudgetAlertEvaluator.calculateThreshold(500.0, budget))
        assertEquals(0, BudgetAlertEvaluator.calculateThreshold(999.0, budget))

        assertEquals(50, BudgetAlertEvaluator.calculateThreshold(1000.0, budget))
        assertEquals(50, BudgetAlertEvaluator.calculateThreshold(1399.0, budget))

        assertEquals(70, BudgetAlertEvaluator.calculateThreshold(1400.0, budget))
        assertEquals(70, BudgetAlertEvaluator.calculateThreshold(1799.0, budget))

        assertEquals(90, BudgetAlertEvaluator.calculateThreshold(1800.0, budget))
        assertEquals(90, BudgetAlertEvaluator.calculateThreshold(1999.0, budget))

        assertEquals(100, BudgetAlertEvaluator.calculateThreshold(2000.0, budget))
        assertEquals(100, BudgetAlertEvaluator.calculateThreshold(2500.0, budget))
    }

    @Test
    fun testThresholdZeroAndNegativeGuards() {
        assertEquals(0, BudgetAlertEvaluator.calculateThreshold(500.0, 0.0))
        assertEquals(0, BudgetAlertEvaluator.calculateThreshold(500.0, -100.0))
        assertEquals(0, BudgetAlertEvaluator.calculateThreshold(0.0, 1000.0))
        assertEquals(0, BudgetAlertEvaluator.calculateThreshold(-50.0, 1000.0))
        assertEquals(100, BudgetAlertEvaluator.calculateThreshold(1000.0, 1000.0))
    }

    @Test
    fun testMonthTimeBoundsCalculation() {
        val octCal = Calendar.getInstance().apply {
            set(Calendar.YEAR, 2026)
            set(Calendar.MONTH, Calendar.OCTOBER)
            set(Calendar.DAY_OF_MONTH, 22)
            set(Calendar.HOUR_OF_DAY, 14)
            set(Calendar.MINUTE, 30)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        val (octStart, octEnd) = BudgetAlertEvaluator.getMonthTimeBounds(octCal)
        assertTrue("Start timestamp must be before end timestamp", octStart < octEnd)
        val startCal = Calendar.getInstance().apply { timeInMillis = octStart }
        val endCal = Calendar.getInstance().apply { timeInMillis = octEnd }
        assertEquals(1, startCal.get(Calendar.DAY_OF_MONTH))
        assertEquals(0, startCal.get(Calendar.HOUR_OF_DAY))
        assertEquals(0, startCal.get(Calendar.MINUTE))
        assertEquals(0, startCal.get(Calendar.SECOND))
        assertEquals(0, startCal.get(Calendar.MILLISECOND))
        assertEquals(31, endCal.get(Calendar.DAY_OF_MONTH))
        assertEquals(23, endCal.get(Calendar.HOUR_OF_DAY))
        assertEquals(59, endCal.get(Calendar.MINUTE))
        assertEquals(59, endCal.get(Calendar.SECOND))
        assertEquals(999, endCal.get(Calendar.MILLISECOND))

        // Leap year February 2024
        val febCal = Calendar.getInstance().apply {
            set(Calendar.YEAR, 2024)
            set(Calendar.MONTH, Calendar.FEBRUARY)
            set(Calendar.DAY_OF_MONTH, 15)
        }
        val (_, febEnd) = BudgetAlertEvaluator.getMonthTimeBounds(febCal)
        val febEndCal = Calendar.getInstance().apply { timeInMillis = febEnd }
        assertEquals(29, febEndCal.get(Calendar.DAY_OF_MONTH))
    }

    @Test
    fun testEvaluateBudgetAlerts_belowThresholdDoesNotAlert(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("budget_below_50").toFile()
        try {
            val ctx = FakeFilesContext(tempDir)
            val prefs = AppPreferences(ctx)
            val ym = currentYearMonthKey()
            prefs.setCategoryAlertThreshold(ym, 1L, 0)
            prefs.setOverallAlertThreshold(ym, 0)
            prefs.setOverallMonthlyBudgetPaise(10_000_00L) // ₹10,000
            val fakeDb = TestFakeAppDatabase()
            fakeDb.categoryDaoInstance.categories[1L] = CategoryEntity(
                id = 1L,
                name = "Food",
                color = "#10B981",
                budgetPaise = 2_000_00L
            )
            fakeDb.transactionDaoInstance.transactions[1L] = TransactionEntity(
                id = 1L,
                amountPaise = 800_00L, // 40% of ₹2,000
                myActualSharePaise = 800_00L,
                type = TransactionType.EXPENSE,
                categoryId = 1L,
                timestamp = System.currentTimeMillis()
            )

            BudgetAlertEvaluator.evaluateBudgetAlerts(ctx, fakeDb, prefs, targetCategoryId = 1L)

            assertEquals(0, prefs.getCategoryAlertThresholdSync(ym, 1L))
            assertEquals(0, prefs.getOverallAlertThresholdSync(ym))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun testEvaluateBudgetAlerts_doesNotSpamSameThreshold(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("budget_no_spam").toFile()
        try {
            val ctx = FakeFilesContext(tempDir)
            val prefs = AppPreferences(ctx)
            val ym = currentYearMonthKey()
            prefs.setCategoryAlertThreshold(ym, 1L, 50)
            prefs.setOverallAlertThreshold(ym, 50)
            prefs.setOverallMonthlyBudgetPaise(3_000_00L)

            val fakeDb = TestFakeAppDatabase()
            fakeDb.categoryDaoInstance.categories[1L] = CategoryEntity(
                id = 1L,
                name = "Food",
                color = "#10B981",
                budgetPaise = 3_000_00L
            )
            // ₹1,700 is 56.6% -> stays in the 50% band, so NotificationHelper must NOT be triggered
            fakeDb.transactionDaoInstance.transactions[1L] = TransactionEntity(
                id = 1L,
                amountPaise = 1_700_00L,
                myActualSharePaise = 1_700_00L,
                type = TransactionType.EXPENSE,
                categoryId = 1L,
                timestamp = System.currentTimeMillis()
            )

            BudgetAlertEvaluator.evaluateBudgetAlerts(ctx, fakeDb, prefs, targetCategoryId = 1L)

            assertEquals(50, prefs.getCategoryAlertThresholdSync(ym, 1L))
            assertEquals(50, prefs.getOverallAlertThresholdSync(ym))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun testEvaluateBudgetAlerts_escalatesCategoryAndOverallThresholdsInPreferences(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("budget_escalate").toFile()
        try {
            val ctx = FakeFilesContext(tempDir)
            val prefs = AppPreferences(ctx)
            val ym = currentYearMonthKey()
            prefs.setCategoryAlertThreshold(ym, 1L, 50)
            prefs.setOverallAlertThreshold(ym, 0)
            prefs.setOverallMonthlyBudgetPaise(10_000_00L)

            val fakeDb = TestFakeAppDatabase()
            fakeDb.categoryDaoInstance.categories[1L] = CategoryEntity(
                id = 1L,
                name = "Food",
                color = "#10B981",
                budgetPaise = 3_000_00L
            )
            // ₹2,200 is 73.3% of category budget (escalates 50 -> 70) and 22% of overall budget (stays 0)
            fakeDb.transactionDaoInstance.transactions[1L] = TransactionEntity(
                id = 1L,
                amountPaise = 2_200_00L,
                myActualSharePaise = 2_200_00L,
                type = TransactionType.EXPENSE,
                categoryId = 1L,
                timestamp = System.currentTimeMillis()
            )

            // NotificationHelper will touch Android NotificationManager on unmocked ContextWrapper(null)
            // after persisting the updated threshold in DataStore; ignore that framework call if thrown.
            try {
                BudgetAlertEvaluator.evaluateBudgetAlerts(ctx, fakeDb, prefs, targetCategoryId = 1L)
            } catch (_: NullPointerException) {
                // Expected in pure JVM test when NotificationHelper accesses Context.getSystemService
            }

            assertEquals(70, prefs.getCategoryAlertThresholdSync(ym, 1L))
            assertEquals(0, prefs.getOverallAlertThresholdSync(ym))

            // Verify overall budget escalation (50 -> 90) when category already at 100
            prefs.setCategoryAlertThreshold(ym, 1L, 100)
            prefs.setOverallAlertThreshold(ym, 50)
            fakeDb.transactionDaoInstance.transactions[2L] = TransactionEntity(
                id = 2L,
                amountPaise = 7_000_00L, // Total spend = ₹9,200 (92% of ₹10,000)
                myActualSharePaise = 7_000_00L,
                type = TransactionType.EXPENSE,
                categoryId = null,
                timestamp = System.currentTimeMillis()
            )

            try {
                BudgetAlertEvaluator.evaluateBudgetAlerts(ctx, fakeDb, prefs, targetCategoryId = 1L)
            } catch (_: NullPointerException) {
                // Expected in pure JVM test when NotificationHelper accesses Context.getSystemService
            }

            assertEquals(90, prefs.getOverallAlertThresholdSync(ym))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun testEvaluateBudgetAlerts_ignoresTransactionsOutsideCurrentMonth(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("budget_outside_month").toFile()
        try {
            val ctx = FakeFilesContext(tempDir)
            val prefs = AppPreferences(ctx)
            val ym = currentYearMonthKey()
            prefs.setCategoryAlertThreshold(ym, 1L, 0)
            prefs.setOverallAlertThreshold(ym, 0)
            prefs.setOverallMonthlyBudgetPaise(1_000_00L)

            val fakeDb = TestFakeAppDatabase()
            fakeDb.categoryDaoInstance.categories[1L] = CategoryEntity(
                id = 1L,
                name = "Food",
                color = "#10B981",
                budgetPaise = 1_000_00L
            )
            val (monthStart, _) = BudgetAlertEvaluator.getMonthTimeBounds()
            fakeDb.transactionDaoInstance.transactions[1L] = TransactionEntity(
                id = 1L,
                amountPaise = 5_000_00L,
                myActualSharePaise = 5_000_00L,
                type = TransactionType.EXPENSE,
                categoryId = 1L,
                timestamp = monthStart - 10_000L
            )

            BudgetAlertEvaluator.evaluateBudgetAlerts(ctx, fakeDb, prefs, targetCategoryId = 1L)

            assertEquals(0, prefs.getCategoryAlertThresholdSync(ym, 1L))
            assertEquals(0, prefs.getOverallAlertThresholdSync(ym))
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
