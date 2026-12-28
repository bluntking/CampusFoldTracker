package com.campusfold.tracker

import android.content.Context
import android.content.ContextWrapper
import com.campusfold.tracker.data.PassthroughTransactionRunner
import com.campusfold.tracker.data.TransactionRepository
import com.campusfold.tracker.data.entity.AccountEntity
import com.campusfold.tracker.data.entity.AccountType
import com.campusfold.tracker.data.entity.BalanceSource
import com.campusfold.tracker.data.entity.TransactionEntity
import com.campusfold.tracker.data.entity.TransactionType
import com.campusfold.tracker.data.pref.AppPreferences
import com.campusfold.tracker.ui.components.isAccountBalanceKnown
import com.campusfold.tracker.ui.screens.onboarding.OnboardingStateMachine
import com.campusfold.tracker.ui.screens.onboarding.OnboardingStep
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class BalanceRulesAndOnboardingTest {

    private class FakeFilesContext(private val rootDir: File) : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = rootDir
    }

    private fun createRepo(fakeDb: TestFakeAppDatabase, tempDir: File): TransactionRepository {
        val ctx = FakeFilesContext(tempDir)
        return TransactionRepository(
            db = fakeDb,
            appPreferences = AppPreferences(ctx),
            context = ctx,
            transactionRunner = PassthroughTransactionRunner
        )
    }

    // ─────────────────────────────────────────────────────────────────────────
    // 1. REAL REPOSITORY DERIVED BALANCE & ANCHOR RULES TESTS
    // ─────────────────────────────────────────────────────────────────────────

    @Test
    fun `total savings balance from TransactionRepository excludes credit card available credit`(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("balance_rules_cc").toFile()
        try {
            val fakeDb = TestFakeAppDatabase()
            val hdfcSavings = AccountEntity(
                id = 1L,
                bankName = "HDFC Bank",
                bankKey = "hdfc",
                last4 = "1234",
                type = AccountType.SAVINGS,
                displayName = "HDFC Savings",
                openingBalancePaise = 25000_00L,
                openingAsOf = 1_700_000_000_000L,
                anchorSet = true,
                balancePaise = 25000_00L,
                balanceAsOf = 1_700_000_000_000L,
                balanceSource = BalanceSource.AUTO
            )
            val sbiSavings = AccountEntity(
                id = 2L,
                bankName = "SBI",
                bankKey = "sbi",
                last4 = "5678",
                type = AccountType.SAVINGS,
                displayName = "SBI Regular",
                openingBalancePaise = 15000_00L,
                openingAsOf = 1_700_000_000_000L,
                anchorSet = true,
                balancePaise = 15000_00L,
                balanceAsOf = 1_700_000_000_000L,
                balanceSource = BalanceSource.AUTO
            )
            val iciciCreditCard = AccountEntity(
                id = 3L,
                bankName = "ICICI",
                bankKey = "icici",
                last4 = "9999",
                type = AccountType.CREDIT_CARD,
                displayName = "ICICI Amazon Pay CC",
                openingOwedPaise = 2000_00L,
                openingAsOf = 1_700_000_000_000L,
                anchorSet = true,
                balancePaise = 2000_00L,
                creditLimitPaise = 100000_00L, // ₹1,00,000 limit
                balanceAsOf = 1_700_000_000_000L,
                balanceSource = BalanceSource.AUTO
            )
            fakeDb.accountDaoInstance.accounts[1L] = hdfcSavings
            fakeDb.accountDaoInstance.accounts[2L] = sbiSavings
            fakeDb.accountDaoInstance.accounts[3L] = iciciCreditCard

            val repo = createRepo(fakeDb, tempDir)
            val derivedCard = repo.computeDerivedAccountBalance(iciciCreditCard, emptyList())
            assertEquals(2000_00L, derivedCard.derivedOwedPaise)
            assertEquals(98000_00L, derivedCard.availableCreditPaise)

            val overview = repo.netBalanceOverview.first()
            assertEquals(40000_00L, overview.totalSavingsBalancePaise)
            assertEquals(2000_00L, overview.totalCardOwedPaise)
            assertEquals(38000_00L, overview.netAvailableBalancePaise)
            assertNotEquals(140000_00L, overview.totalSavingsBalancePaise)
            assertEquals(0, overview.unanchoredAccountsCount)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `manual balance override sets MANUAL source and makes account balance known`(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("balance_rules_manual").toFile()
        try {
            val fakeDb = TestFakeAppDatabase()
            val wallet = AccountEntity(
                id = 10L,
                bankName = "Campus Wallet",
                bankKey = "campus_wallet",
                last4 = "0001",
                type = AccountType.WALLET,
                displayName = "Hostel Cash",
                balancePaise = 0L,
                balanceAsOf = 0L,
                balanceSource = BalanceSource.AUTO,
                anchorSet = false
            )
            fakeDb.accountDaoInstance.accounts[10L] = wallet
            assertFalse(isAccountBalanceKnown(wallet))

            val repo = createRepo(fakeDb, tempDir)
            repo.setAccountBalanceManually(10L, 3500_00L)

            val updated = fakeDb.accountDaoInstance.accounts[10L]!!
            assertTrue(isAccountBalanceKnown(updated))
            assertEquals(BalanceSource.MANUAL, updated.balanceSource)
            assertEquals(3500_00L, updated.balancePaise)
            assertTrue(updated.balanceAsOf > 0L)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `isAccountBalanceKnown reflects auto timestamp and anchor state accurately`() {
        val knownAuto = AccountEntity(
            id = 20L,
            bankName = "Axis Bank",
            bankKey = "axis",
            last4 = "2003",
            type = AccountType.SAVINGS,
            displayName = "Axis Salary",
            balancePaise = 52400_00L,
            balanceAsOf = 1_710_000_000_000L,
            balanceSource = BalanceSource.AUTO
        )
        assertTrue(isAccountBalanceKnown(knownAuto))

        val knownAnchoredZeroBalance = AccountEntity(
            id = 21L,
            bankName = "SBI",
            bankKey = "sbi",
            last4 = "1111",
            type = AccountType.SAVINGS,
            displayName = "SBI Zero",
            balancePaise = 0L,
            balanceAsOf = 0L,
            openingBalancePaise = 0L,
            openingAsOf = 1_710_000_000_000L,
            anchorSet = true,
            balanceSource = BalanceSource.AUTO
        )
        assertTrue(isAccountBalanceKnown(knownAnchoredZeroBalance))

        val unknownDiscovered = AccountEntity(
            id = 30L,
            bankName = "Unknown Bank",
            bankKey = "unknown",
            last4 = "4321",
            type = AccountType.SAVINGS,
            displayName = "Unknown Bank ••4321",
            balancePaise = 0L,
            balanceAsOf = 0L,
            balanceSource = BalanceSource.AUTO,
            anchorSet = false
        )
        assertFalse(isAccountBalanceKnown(unknownDiscovered))
    }

    @Test
    fun `unanchored accounts report unanchored count and anchor excludes pre-anchor transactions`(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("balance_rules_anchor").toFile()
        try {
            val fakeDb = TestFakeAppDatabase()
            val unanchored = AccountEntity(
                id = 40L,
                bankName = "PNB",
                bankKey = "pnb",
                last4 = "8888",
                type = AccountType.SAVINGS,
                displayName = "PNB Savings",
                balancePaise = 0L,
                balanceAsOf = 0L,
                openingBalancePaise = 0L,
                openingAsOf = 0L,
                anchorSet = false,
                balanceSource = BalanceSource.AUTO
            )
            val preAnchorTx = TransactionEntity(
                id = 1L,
                accountId = 40L,
                amountPaise = 500_00L,
                myActualSharePaise = 500_00L,
                type = TransactionType.EXPENSE,
                timestamp = 1_700_000_000_000L,
                isIncoming = false
            )
            val postAnchorTx = TransactionEntity(
                id = 2L,
                accountId = 40L,
                amountPaise = 250_00L,
                myActualSharePaise = 250_00L,
                type = TransactionType.EXPENSE,
                timestamp = 1_700_010_000_000L,
                isIncoming = false
            )
            fakeDb.accountDaoInstance.accounts[40L] = unanchored
            fakeDb.transactionDaoInstance.transactions[1L] = preAnchorTx
            fakeDb.transactionDaoInstance.transactions[2L] = postAnchorTx

            val repoBeforeAnchor = createRepo(fakeDb, tempDir)
            assertFalse(isAccountBalanceKnown(unanchored))
            val overviewBefore = repoBeforeAnchor.netBalanceOverview.first()
            assertEquals(1, overviewBefore.unanchoredAccountsCount)

            // Anchor at ₹1,000 after tx 1 but before tx 2
            repoBeforeAnchor.updateAccountAnchor(
                accountId = 40L,
                balancePaise = 1000_00L,
                owedPaise = 0L,
                asOf = 1_700_005_000_000L,
                source = BalanceSource.MANUAL
            )

            val anchored = fakeDb.accountDaoInstance.accounts[40L]!!
            assertTrue(isAccountBalanceKnown(anchored))
            val repoAfterAnchor = createRepo(fakeDb, tempDir)
            val derived = repoAfterAnchor.computeDerivedAccountBalance(anchored, listOf(preAnchorTx, postAnchorTx))
            // Pre-anchor ₹500 expense ignored; post-anchor ₹250 expense subtracted from ₹1,000 opening balance
            assertEquals(750_00L, derived.derivedBalancePaise)
            val overviewAfter = repoAfterAnchor.netBalanceOverview.first()
            assertEquals(0, overviewAfter.unanchoredAccountsCount)
            assertEquals(750_00L, overviewAfter.totalSavingsBalancePaise)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // 2. ONBOARDING STATE MACHINE TESTS
    // ─────────────────────────────────────────────────────────────────────────

    @Test
    fun `onboarding happy path transitions smoothly to completed`() {
        val machine = OnboardingStateMachine()

        assertEquals(OnboardingStep.WELCOME, machine.getState().currentStep)

        val step1 = machine.proceedFromWelcome("Sahil")
        assertEquals(OnboardingStep.PERMISSIONS, step1)
        assertEquals("Sahil", machine.getState().userName)

        val step2 = machine.proceedFromPermissions(smsGranted = true, notifGranted = true)
        assertEquals(OnboardingStep.AI_OFFER, step2)
        assertTrue(machine.getState().smsPermissionGranted)
        assertTrue(machine.getState().notificationPermissionGranted)

        val step3 = machine.completeAiDownload()
        assertEquals(OnboardingStep.AI_TEST, step3)
        assertTrue(machine.getState().isAiDownloaded)

        val step4 = machine.completeAiTest(success = true, message = "Inference verified")
        assertEquals(OnboardingStep.GMAIL_SETUP, step4)
        assertEquals(true, machine.getState().aiTestSuccess)

        machine.selectScanMonths(6)
        val step5 = machine.proceedFromGmail(connected = true, email = "test@gmail.com", pass = "abcd efgh ijkl mnop")
        assertEquals(OnboardingStep.SCAN_MESSAGES, step5)
        assertTrue(machine.getState().isGmailConnected)
        assertEquals(6, machine.getState().scanMonths)

        val step6 = machine.completeScan(accounts = 2, transactions = 45, vendors = 12)
        assertEquals(OnboardingStep.DISCOVERY_REVIEW, step6)
        assertEquals(2, machine.getState().discoveredAccountsCount)
        assertEquals(45, machine.getState().discoveredTransactionsCount)
        assertEquals(12, machine.getState().discoveredVendorsCount)

        val finalStep = machine.finishOnboarding()
        assertEquals(OnboardingStep.COMPLETED, finalStep)
    }

    @Test
    fun `skipping AI offer routes directly to Gmail setup`() {
        val machine = OnboardingStateMachine()
        machine.proceedFromWelcome("Alex")
        machine.proceedFromPermissions(smsGranted = true, notifGranted = false)

        val nextStep = machine.skipAiOffer()
        assertEquals(OnboardingStep.GMAIL_SETUP, nextStep)
        assertFalse(machine.getState().isAiDownloaded)
    }

    @Test
    fun `AI failure gracefully falls back without blocking onboarding`() {
        val machine = OnboardingStateMachine()
        machine.proceedFromWelcome("")
        machine.proceedFromPermissions(smsGranted = false, notifGranted = false)
        machine.completeAiDownload()

        val nextStep = machine.completeAiTest(success = false, message = "Device low memory state - OOM guard")
        assertEquals(OnboardingStep.GMAIL_SETUP, nextStep)
        assertEquals(false, machine.getState().aiTestSuccess)
        assertEquals("Device low memory state - OOM guard", machine.getState().aiTestMessage)
    }

    @Test
    fun `skipping Gmail routes to scan selection`() {
        val machine = OnboardingStateMachine()
        machine.proceedFromWelcome("User")
        machine.proceedFromPermissions(true, true)
        machine.skipAiOffer()

        val nextStep = machine.proceedFromGmail(connected = false)
        assertEquals(OnboardingStep.SCAN_MESSAGES, nextStep)
        assertFalse(machine.getState().isGmailConnected)
    }
}
