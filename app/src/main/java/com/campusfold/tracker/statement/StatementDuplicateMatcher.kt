package com.campusfold.tracker.statement

import com.campusfold.tracker.data.dao.TransactionDao
import com.campusfold.tracker.data.entity.TransactionEntity
import com.campusfold.tracker.data.entity.TransactionType
import com.campusfold.tracker.parser.model.Direction
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Matches parsed statement rows against existing Room transactions 1-to-1 so a single
 * existing SMS/email/manual transaction only flags one statement row as a duplicate.
 *
 * Matching priority:
 * 1. Exact normalized RRN / UPI reference (`reference` or `upiRef`) — cross-account matches
 *    require matching direction and amount so two-sided transfers or partial refunds aren't suppressed.
 * 2. Same local calendar day (`yyyy-MM-dd`) + `accountId` + `amountPaise` + direction (debit-like vs credit-like)
 * 3. Exact `rawMessageHash == rowFingerprint` (re-import idempotency)
 * 4. Optional ±1 day fuzzy duplicate warning when no exact match exists
 */
object StatementDuplicateMatcher {

    private const val ONE_DAY_MILLIS = 86_400_000L
    private const val SQL_IN_CHUNK_SIZE = 500

    fun matchRows(
        rows: List<ParsedStatementRow>,
        existingTransactions: List<TransactionEntity>,
        targetAccountId: Long?,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<StatementPreviewRow> {
        val consumedIndices = mutableSetOf<Int>()

        val byRef = HashMap<String, MutableList<IndexedTx>>()
        val byDayAccountAmountDir = HashMap<DayAccountAmountDirKey, MutableList<IndexedTx>>()
        val byHash = HashMap<String, MutableList<IndexedTx>>()

        existingTransactions.forEachIndexed { idx, tx ->
            val dateKey = ParsedTransactionAdapter.formatLocalDateKey(tx.timestamp, zoneId)
            val normRef = ParsedTransactionAdapter.normalizeReference(tx.reference)
            val normUpi = ParsedTransactionAdapter.normalizeReference(tx.upiRef)
            val isDebitLike = isTransactionDebitLike(tx)
            val indexed = IndexedTx(
                index = idx,
                tx = tx,
                dateKey = dateKey,
                normRef = normRef,
                normUpi = normUpi,
                isDebitLike = isDebitLike
            )

            normRef?.let { byRef.getOrPut(it) { mutableListOf() }.add(indexed) }
            if (normUpi != null && normUpi != normRef) {
                byRef.getOrPut(normUpi) { mutableListOf() }.add(indexed)
            }

            val dayKey = DayAccountAmountDirKey(dateKey, tx.accountId, tx.amountPaise, isDebitLike)
            byDayAccountAmountDir.getOrPut(dayKey) { mutableListOf() }.add(indexed)

            tx.rawMessageHash?.takeIf { it.isNotBlank() }?.let { hash ->
                byHash.getOrPut(hash) { mutableListOf() }.add(indexed)
            }
        }

        return rows.map { row ->
            val rowRef = ParsedTransactionAdapter.normalizeReference(row.reference)
            val rowLocalDate = Instant.ofEpochMilli(row.dateMillis).atZone(zoneId).toLocalDate()
            val rowDateKey = rowLocalDate.format(DateTimeFormatter.ISO_LOCAL_DATE)
            val rowIsDebitLike = row.direction == Direction.DEBIT

            // 1. Exact RRN / UPI Ref match (cross-account requires matching direction & amount)
            var matched: IndexedTx? = null
            var matchReason: String? = null

            if (rowRef != null) {
                matched = byRef[rowRef]?.firstOrNull { cand ->
                    cand.index !in consumedIndices && (
                        cand.tx.accountId == targetAccountId ||
                            (cand.isDebitLike == rowIsDebitLike && cand.tx.amountPaise == row.amountPaise)
                    )
                }
                if (matched != null) {
                    matchReason = "Same UPI/Ref"
                }
            }

            // 2. Same local calendar day + accountId + amountPaise + direction
            if (matched == null) {
                val exactDayKey = DayAccountAmountDirKey(rowDateKey, targetAccountId, row.amountPaise, rowIsDebitLike)
                matched = byDayAccountAmountDir[exactDayKey]?.firstOrNull { cand ->
                    cand.index !in consumedIndices
                }
                if (matched != null) {
                    matchReason = "Same day, amount & account"
                }
            }

            // 3. Exact rowFingerprint == rawMessageHash (re-import detection)
            if (matched == null && row.rowFingerprint.isNotBlank()) {
                matched = byHash[row.rowFingerprint]?.firstOrNull { cand ->
                    cand.index !in consumedIndices
                }
                if (matched != null) {
                    matchReason = "Already imported"
                }
            }

            var fuzzyCandidate: IndexedTx? = null
            var fuzzyWarning: String? = null

            if (matched != null) {
                consumedIndices.add(matched.index)
            } else if (targetAccountId != null) {
                // 4. Optional ±1 day fuzzy duplicate warning when no exact match exists (PARSE-16)
                val prevDayKey = rowLocalDate.minusDays(1).format(DateTimeFormatter.ISO_LOCAL_DATE)
                val nextDayKey = rowLocalDate.plusDays(1).format(DateTimeFormatter.ISO_LOCAL_DATE)
                fuzzyCandidate =
                    byDayAccountAmountDir[DayAccountAmountDirKey(prevDayKey, targetAccountId, row.amountPaise, rowIsDebitLike)]
                        ?.firstOrNull { it.index !in consumedIndices }
                        ?: byDayAccountAmountDir[DayAccountAmountDirKey(nextDayKey, targetAccountId, row.amountPaise, rowIsDebitLike)]
                            ?.firstOrNull { it.index !in consumedIndices }
                if (fuzzyCandidate != null) {
                    fuzzyWarning = "Possible ±1 day duplicate"
                }
            }

            StatementPreviewRow(
                row = row,
                duplicateOf = matched?.tx,
                duplicateMatchReason = matchReason,
                isSelected = matched == null,
                resolvedVendor = row.merchantRaw,
                resolvedCategoryId = null,
                fuzzyDuplicateOf = fuzzyCandidate?.tx,
                fuzzyDuplicateWarning = fuzzyWarning
            )
        }
    }

    /**
     * Preloads candidate transactions in batched queries (±2 day range for timezone & ±1 day fuzzy
     * matching, plus 500-item chunked IN lookups for refs and fingerprints) before invoking [matchRows].
     */
    suspend fun matchForAccount(
        transactionDao: TransactionDao,
        statement: ParsedStatement,
        targetAccountId: Long?,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<StatementPreviewRow> {
        if (statement.rows.isEmpty()) return emptyList()

        val minTime = statement.rows.minOf { it.dateMillis } - (2 * ONE_DAY_MILLIS)
        val maxTime = statement.rows.maxOf { it.dateMillis } + (2 * ONE_DAY_MILLIS)

        val candidateMap = LinkedHashMap<Long, TransactionEntity>()

        if (targetAccountId != null) {
            transactionDao.getTransactionsForAccountInRangeSync(targetAccountId, minTime, maxTime)
                .forEach { candidateMap[it.id] = it }
        }

        val distinctRefs = statement.rows
            .mapNotNull { ParsedTransactionAdapter.normalizeReference(it.reference) }
            .distinct()
        for (chunk in distinctRefs.chunked(SQL_IN_CHUNK_SIZE)) {
            transactionDao.findByReferences(chunk).forEach { candidateMap.putIfAbsent(it.id, it) }
            transactionDao.findByUpiRefs(chunk).forEach { candidateMap.putIfAbsent(it.id, it) }
        }

        val distinctHashes = statement.rows
            .map { it.rowFingerprint }
            .filter { it.isNotBlank() }
            .distinct()
        for (chunk in distinctHashes.chunked(SQL_IN_CHUNK_SIZE)) {
            transactionDao.findByRawMessageHashes(chunk).forEach { candidateMap.putIfAbsent(it.id, it) }
        }

        return matchRows(
            rows = statement.rows,
            existingTransactions = candidateMap.values.toList(),
            targetAccountId = targetAccountId,
            zoneId = zoneId
        )
    }

    fun isTransactionDebitLike(tx: TransactionEntity): Boolean {
        tx.isIncoming?.let { incoming -> return !incoming }
        return when (tx.type) {
            TransactionType.INCOME,
            TransactionType.REFUND,
            TransactionType.SPLIT_SETTLEMENT -> false
            TransactionType.EXPENSE,
            TransactionType.ATM,
            TransactionType.EMI,
            TransactionType.CC_BILL_TRANSFER,
            TransactionType.INVESTMENT,
            TransactionType.OWN_TRANSFER -> true
        }
    }

    private data class DayAccountAmountDirKey(
        val dateKey: String,
        val accountId: Long?,
        val amountPaise: Long,
        val isDebitLike: Boolean
    )

    private data class IndexedTx(
        val index: Int,
        val tx: TransactionEntity,
        val dateKey: String,
        val normRef: String?,
        val normUpi: String?,
        val isDebitLike: Boolean
    )
}
