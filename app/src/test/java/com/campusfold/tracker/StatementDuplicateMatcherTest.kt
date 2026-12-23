package com.campusfold.tracker

import com.campusfold.tracker.data.entity.TransactionEntity
import com.campusfold.tracker.data.entity.TransactionSource
import com.campusfold.tracker.data.entity.TransactionType
import com.campusfold.tracker.parser.model.Direction
import com.campusfold.tracker.statement.ParsedStatementRow
import com.campusfold.tracker.statement.StatementDuplicateMatcher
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
}
