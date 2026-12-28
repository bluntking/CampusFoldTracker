package com.campusfold.tracker

import com.campusfold.tracker.data.entity.SplitDirection
import com.campusfold.tracker.data.entity.SplitItemEntity
import com.campusfold.tracker.data.entity.TransactionEntity
import com.campusfold.tracker.data.entity.TransactionSource
import com.campusfold.tracker.data.entity.TransactionType
import com.campusfold.tracker.parser.model.Direction
import com.campusfold.tracker.statement.ParsedStatement
import com.campusfold.tracker.statement.ParsedStatementRow
import com.campusfold.tracker.statement.StatementDuplicateMatcher
import com.campusfold.tracker.statement.StatementType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class StatementDuplicateMatcherTest {

    private val zone = ZoneId.of("Asia/Kolkata")

    private fun startOfDay(year: Int, month: Int, day: Int): Long =
        LocalDate.of(year, month, day).atStartOfDay(zone).toInstant().toEpochMilli()

    private fun atTime(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        LocalDate.of(year, month, day).atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    private fun stmtRow(
        dateMillis: Long,
        amountPaise: Long,
        direction: Direction = Direction.DEBIT,
        type: TransactionType = if (direction == Direction.DEBIT) TransactionType.EXPENSE else TransactionType.INCOME,
        merchant: String = "TEST MERCHANT",
        ref: String? = null,
        fingerprint: String = "fp_${dateMillis}_${amountPaise}_${direction.name}_${ref ?: ""}"
    ) = ParsedStatementRow(
        dateMillis = dateMillis,
        description = merchant,
        amountPaise = amountPaise,
        direction = direction,
        suggestedType = type,
        merchantRaw = merchant,
        reference = ref,
        runningBalancePaise = null,
        rowFingerprint = fingerprint
    )

    @Test
    fun matchesByRrnOrUpiRefRegardlessOfTimestampDifference() {
        val existing = TransactionEntity(
            id = 10L,
            amountPaise = 45000L,
            type = TransactionType.EXPENSE,
            accountId = 1L,
            timestamp = atTime(2026, 10, 10, 23, 55),
            upiRef = "666113532290",
            source = TransactionSource.SMS
        )
        // Statement settled on next day (11 Oct)
        val row = stmtRow(
            dateMillis = startOfDay(2026, 10, 11),
            amountPaise = 45000L,
            ref = " 666113532290 "
        )

        val preview = StatementDuplicateMatcher.matchRows(listOf(row), listOf(existing), targetAccountId = 1L, zoneId = zone)
        assertEquals(1, preview.size)
        assertNotNull(preview[0].duplicateOf)
        assertEquals(10L, preview[0].duplicateOf?.id)
        assertEquals("Same UPI/Ref", preview[0].duplicateMatchReason)
        assertFalse(preview[0].isSelected)
    }

    @Test
    fun matchesDateOnlyStatementRowAgainstSmsTransactionOnSameCalendarDay() {
        val existing = TransactionEntity(
            id = 20L,
            amountPaise = 1999L,
            type = TransactionType.EXPENSE,
            accountId = 2L,
            timestamp = atTime(2026, 10, 15, 19, 42),
            upiRef = null,
            reference = null,
            source = TransactionSource.SMS
        )
        val row = stmtRow(
            dateMillis = startOfDay(2026, 10, 15),
            amountPaise = 1999L,
            direction = Direction.DEBIT,
            ref = null
        )

        val preview = StatementDuplicateMatcher.matchRows(listOf(row), listOf(existing), targetAccountId = 2L, zoneId = zone)
        assertEquals(20L, preview[0].duplicateOf?.id)
        assertEquals("Same day, amount & account", preview[0].duplicateMatchReason)
        assertFalse(preview[0].isSelected)
    }

    @Test
    fun consumesMatchedIdsOneToOneForIdenticalSameDayRows() {
        val existing = TransactionEntity(
            id = 30L,
            amountPaise = 2000L,
            type = TransactionType.EXPENSE,
            accountId = 1L,
            timestamp = atTime(2026, 10, 16, 10, 15),
            source = TransactionSource.SMS
        )
        val row1 = stmtRow(startOfDay(2026, 10, 16), 2000L, merchant = "CHAI", fingerprint = "fp_1")
        val row2 = stmtRow(startOfDay(2026, 10, 16), 2000L, merchant = "CHAI", fingerprint = "fp_2")

        val preview = StatementDuplicateMatcher.matchRows(listOf(row1, row2), listOf(existing), targetAccountId = 1L, zoneId = zone)
        assertEquals(2, preview.size)
        // First row consumes existing tx; second row stays new & selected
        assertEquals(30L, preview[0].duplicateOf?.id)
        assertFalse(preview[0].isSelected)
        assertNull(preview[1].duplicateOf)
        assertTrue(preview[1].isSelected)
    }

    @Test
    fun ignoresOppositeDirectionSameAmountOnSameDay() {
        val existingCredit = TransactionEntity(
            id = 40L,
            amountPaise = 50000L,
            type = TransactionType.INCOME,
            accountId = 1L,
            timestamp = atTime(2026, 10, 18, 12, 0),
            source = TransactionSource.EMAIL,
            isIncoming = true
        )
        val debitRow = stmtRow(
            dateMillis = startOfDay(2026, 10, 18),
            amountPaise = 50000L,
            direction = Direction.DEBIT
        )

        val preview = StatementDuplicateMatcher.matchRows(listOf(debitRow), listOf(existingCredit), targetAccountId = 1L, zoneId = zone)
        assertNull(preview[0].duplicateOf)
        assertTrue(preview[0].isSelected)
    }

    @Test
    fun detectsReImportViaRowFingerprintWhenAccountDiffers() {
        val existing = TransactionEntity(
            id = 50L,
            amountPaise = 75000L,
            type = TransactionType.EXPENSE,
            accountId = 99L, // different account selected during re-import check
            timestamp = startOfDay(2026, 10, 20),
            source = TransactionSource.STATEMENT,
            rawMessageHash = "exact_sha256_fp"
        )
        val row = stmtRow(
            dateMillis = startOfDay(2026, 10, 20),
            amountPaise = 75000L,
            direction = Direction.DEBIT,
            fingerprint = "exact_sha256_fp"
        )

        val preview = StatementDuplicateMatcher.matchRows(listOf(row), listOf(existing), targetAccountId = 1L, zoneId = zone)
        assertEquals(50L, preview[0].duplicateOf?.id)
        assertEquals("Already imported", preview[0].duplicateMatchReason)
        assertFalse(preview[0].isSelected)
    }

    @Test
    fun ignoresDifferentAccountOnSameDayWithoutRefOrFingerprint() {
        val existingOtherAccount = TransactionEntity(
            id = 60L,
            amountPaise = 10000L,
            type = TransactionType.EXPENSE,
            accountId = 5L,
            timestamp = atTime(2026, 10, 21, 9, 0),
            source = TransactionSource.SMS
        )
        val row = stmtRow(
            dateMillis = startOfDay(2026, 10, 21),
            amountPaise = 10000L,
            direction = Direction.DEBIT,
            fingerprint = "unique_fp_60"
        )

        val preview = StatementDuplicateMatcher.matchRows(listOf(row), listOf(existingOtherAccount), targetAccountId = 1L, zoneId = zone)
        assertNull(preview[0].duplicateOf)
        assertTrue(preview[0].isSelected)
    }

    @Test
    fun crossAccountRefMismatchNotSuppressedWhenDirectionOrAmountDiffer() {
        val existingDebit = TransactionEntity(
            id = 70L,
            amountPaise = 500_00L,
            type = TransactionType.EXPENSE,
            accountId = 2L,
            timestamp = atTime(2026, 10, 22, 14, 0),
            reference = "UTR99887766",
            isIncoming = false
        )

        // Different account + opposite direction (credit leg) -> must NOT suppress
        val creditRowOtherAcc = stmtRow(
            dateMillis = startOfDay(2026, 10, 22),
            amountPaise = 500_00L,
            direction = Direction.CREDIT,
            ref = "UTR99887766"
        )
        // Different account + different amount -> must NOT suppress
        val diffAmountRowOtherAcc = stmtRow(
            dateMillis = startOfDay(2026, 10, 22),
            amountPaise = 250_00L,
            direction = Direction.DEBIT,
            ref = "UTR99887766"
        )

        val previewDiff = StatementDuplicateMatcher.matchRows(
            listOf(creditRowOtherAcc, diffAmountRowOtherAcc),
            listOf(existingDebit),
            targetAccountId = 1L,
            zoneId = zone
        )
        assertNull(previewDiff[0].duplicateOf)
        assertTrue(previewDiff[0].isSelected)
        assertNull(previewDiff[1].duplicateOf)
        assertTrue(previewDiff[1].isSelected)

        // Different account + SAME direction & SAME amount & SAME ref -> suppressed
        val matchingCrossAccount = stmtRow(
            dateMillis = startOfDay(2026, 10, 22),
            amountPaise = 500_00L,
            direction = Direction.DEBIT,
            ref = "UTR99887766"
        )
        val previewCrossMatch = StatementDuplicateMatcher.matchRows(
            listOf(matchingCrossAccount),
            listOf(existingDebit),
            targetAccountId = 1L,
            zoneId = zone
        )
        assertEquals(70L, previewCrossMatch[0].duplicateOf?.id)
        assertEquals("Same UPI/Ref", previewCrossMatch[0].duplicateMatchReason)
        assertFalse(previewCrossMatch[0].isSelected)

        // Same account + SAME ref -> suppressed even if amount/direction differ
        val previewSameAcc = StatementDuplicateMatcher.matchRows(
            listOf(creditRowOtherAcc),
            listOf(existingDebit),
            targetAccountId = 2L,
            zoneId = zone
        )
        assertEquals(70L, previewSameAcc[0].duplicateOf?.id)
        assertFalse(previewSameAcc[0].isSelected)
    }

    @Test
    fun emitsPlusMinusOneDayFuzzyWarningWhenNoExactMatchExists() {
        val existingYesterday = TransactionEntity(
            id = 80L,
            amountPaise = 350_00L,
            type = TransactionType.EXPENSE,
            accountId = 1L,
            timestamp = atTime(2026, 10, 14, 23, 45),
            isIncoming = false
        )
        val rowToday = stmtRow(
            dateMillis = startOfDay(2026, 10, 15),
            amountPaise = 350_00L,
            direction = Direction.DEBIT,
            fingerprint = "fp_fuzzy_80"
        )

        val previewPrevDay = StatementDuplicateMatcher.matchRows(
            listOf(rowToday),
            listOf(existingYesterday),
            targetAccountId = 1L,
            zoneId = zone
        )
        assertNull(previewPrevDay[0].duplicateOf)
        assertTrue(previewPrevDay[0].isSelected)
        assertEquals(80L, previewPrevDay[0].fuzzyDuplicateOf?.id)
        assertEquals("Possible ±1 day duplicate", previewPrevDay[0].fuzzyDuplicateWarning)

        // Exact-day match takes priority and clears fuzzy warning
        val existingExact = existingYesterday.copy(id = 81L, timestamp = atTime(2026, 10, 15, 10, 0))
        val previewExact = StatementDuplicateMatcher.matchRows(
            listOf(rowToday),
            listOf(existingYesterday, existingExact),
            targetAccountId = 1L,
            zoneId = zone
        )
        assertEquals(81L, previewExact[0].duplicateOf?.id)
        assertNull(previewExact[0].fuzzyDuplicateOf)
        assertNull(previewExact[0].fuzzyDuplicateWarning)
    }

    @Test
    fun matchForAccountUsesChunkedFakeDaoQueriesAndFakeSplitBalancesAreAccurate(): Unit = runBlocking {
        val fakeDb = TestFakeAppDatabase()
        val txDao = fakeDb.transactionDaoInstance

        // Seed 600+ transactions to verify >500 chunked findByReferences / findByUpiRefs / findByRawMessageHashes
        for (i in 1L..550L) {
            txDao.insertTransaction(
                TransactionEntity(
                    id = i,
                    amountPaise = 100_00L + i,
                    type = TransactionType.EXPENSE,
                    accountId = 1L,
                    timestamp = startOfDay(2026, 9, 1),
                    reference = "REF_$i",
                    upiRef = "UPI_$i",
                    rawMessageHash = "HASH_$i",
                    isIncoming = false
                )
            )
        }

        // Verify FakeBaseTransactionDao batch & updateTransactions methods directly
        val byRefs = txDao.findByReferences(listOf("REF_1", "REF_550", "MISSING"))
        assertEquals(2, byRefs.size)
        val byUpi = txDao.findByUpiRefs(listOf("UPI_250", "UPI_501"))
        assertEquals(2, byUpi.size)
        val byHash = txDao.findByRawMessageHashes(listOf("HASH_10", "HASH_550"))
        assertEquals(2, byHash.size)

        val updatedTx = txDao.getTransactionByIdSync(1L)!!.copy(friendlyVendorName = "Updated Vendor")
        val nonExistentTx = TransactionEntity(id = 99999L, amountPaise = 100L, type = TransactionType.EXPENSE)
        txDao.updateTransactions(listOf(updatedTx, nonExistentTx))
        assertEquals("Updated Vendor", txDao.getTransactionByIdSync(1L)!!.friendlyVendorName)
        assertNull(txDao.getTransactionByIdSync(99999L))

        val rows = (1..520).map { idx ->
            stmtRow(
                dateMillis = startOfDay(2026, 10, 25),
                amountPaise = 100_00L + idx,
                direction = Direction.DEBIT,
                ref = "REF_$idx",
                fingerprint = "NEW_HASH_$idx"
            )
        } + stmtRow(
            dateMillis = startOfDay(2026, 10, 25),
            amountPaise = 100_00L + 540,
            direction = Direction.DEBIT,
            ref = null,
            fingerprint = "HASH_540"
        ) + stmtRow(
            dateMillis = startOfDay(2026, 10, 25),
            amountPaise = 999_00L,
            direction = Direction.DEBIT,
            ref = "BRAND_NEW_REF",
            fingerprint = "BRAND_NEW_HASH"
        )

        val statement = ParsedStatement(
            bankName = "Axis Bank",
            statementType = StatementType.SAVINGS,
            rows = rows
        )
        val preview = StatementDuplicateMatcher.matchForAccount(txDao, statement, targetAccountId = 1L, zoneId = zone)
        assertEquals(522, preview.size)
        assertTrue(preview.take(520).all { it.duplicateOf != null && !it.isSelected })
        assertEquals(540L, preview[520].duplicateOf?.id)
        assertEquals("Already imported", preview[520].duplicateMatchReason)
        assertNull(preview[521].duplicateOf)
        assertTrue(preview[521].isSelected)

        // Verify TestFakeSplitItemDao.getAllNetPendingBalancesSync accuracy
        val splitDao = fakeDb.splitItemDaoInstance
        splitDao.insertSplitItems(
            listOf(
                SplitItemEntity(transactionId = 1L, personId = 10L, amountOwedPaise = 500_00L, amountPaidSoFarPaise = 100_00L, direction = SplitDirection.OWED_TO_ME),
                SplitItemEntity(transactionId = 2L, personId = 10L, amountOwedPaise = 150_00L, amountPaidSoFarPaise = 0L, direction = SplitDirection.OWED_BY_ME),
                SplitItemEntity(transactionId = 3L, personId = 10L, amountOwedPaise = 999_00L, amountPaidSoFarPaise = 999_00L, isSettled = true, direction = SplitDirection.OWED_TO_ME),
                SplitItemEntity(transactionId = 4L, personId = 20L, amountOwedPaise = 300_00L, amountPaidSoFarPaise = 0L, direction = SplitDirection.OWED_BY_ME)
            )
        )
        val balances = splitDao.getAllNetPendingBalancesSync().associateBy { it.personId }
        assertEquals(250_00L, balances[10L]?.netPendingPaise)
        assertEquals(-300_00L, balances[20L]?.netPendingPaise)
    }
}
