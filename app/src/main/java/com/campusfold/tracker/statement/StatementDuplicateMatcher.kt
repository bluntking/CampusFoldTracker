package com.campusfold.tracker.statement

import com.campusfold.tracker.data.dao.TransactionDao
import com.campusfold.tracker.data.entity.TransactionEntity
import com.campusfold.tracker.data.entity.TransactionType
import com.campusfold.tracker.parser.model.Direction
import java.time.ZoneId

/**
 * Matches parsed statement rows against existing Room transactions 1-to-1 so a single
 * existing SMS/email/manual transaction only flags one statement row as a duplicate.
 *
 * Matching priority:
 * 1. Exact normalized RRN / UPI reference (`reference` or `upiRef`)
 * 2. Same local calendar day (`yyyy-MM-dd`) + `accountId` + `amountPaise` + direction (debit-like vs credit-like)
 * 3. Exact `rawMessageHash == rowFingerprint` (re-import idempotency)
 */
object StatementDuplicateMatcher {

    private const val ONE_DAY_MILLIS = 86_400_000L

    fun matchRows(
        rows: List<ParsedStatementRow>,
        existingTransactions: List<TransactionEntity>,
        targetAccountId: Long?,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<StatementPreviewRow> {
        val consumedIndices = mutableSetOf<Int>()

        // Precompute normalized lookup keys for existing transactions
        val existingWithMeta = existingTransactions.mapIndexed { idx, tx ->
            IndexedTx(
                index = idx,
                tx = tx,
                dateKey = StatementNarrationHelper.formatLocalDateKey(tx.timestamp, zoneId),
                normRef = StatementNarrationHelper.normalizeReference(tx.reference),
                normUpi = StatementNarrationHelper.normalizeReference(tx.upiRef),
                isDebitLike = isTransactionDebitLike(tx)
            )
        }

        return rows.map { row ->
            val rowRef = StatementNarrationHelper.normalizeReference(row.reference)
            val rowDateKey = StatementNarrationHelper.formatLocalDateKey(row.dateMillis, zoneId)
            val rowIsDebitLike = row.direction == Direction.DEBIT

            // 1. Exact RRN / UPI Ref match
            var matched: IndexedTx? = null
            var matchReason: String? = null

            if (rowRef != null) {
                matched = existingWithMeta.firstOrNull { cand ->
                    cand.index !in consumedIndices && (cand.normRef == rowRef || cand.normUpi == rowRef)
                }
                if (matched != null) {
                    matchReason = "Same UPI/Ref"
                }
            }

            // 2. Same local calendar day + accountId + amountPaise + direction
            if (matched == null) {
                matched = existingWithMeta.firstOrNull { cand ->
                    cand.index !in consumedIndices &&
                        cand.dateKey == rowDateKey &&
                        cand.tx.accountId == targetAccountId &&
                        cand.tx.amountPaise == row.amountPaise &&
                        cand.isDebitLike == rowIsDebitLike
                }
                if (matched != null) {
                    matchReason = "Same day, amount & account"
                }
            }

            // 3. Exact rowFingerprint == rawMessageHash (re-import detection)
            if (matched == null && row.rowFingerprint.isNotBlank()) {
                matched = existingWithMeta.firstOrNull { cand ->
                    cand.index !in consumedIndices &&
                        cand.tx.rawMessageHash != null &&
                        cand.tx.rawMessageHash == row.rowFingerprint
                }
                if (matched != null) {
                    matchReason = "Already imported"
                }
            }

            if (matched != null) {
                consumedIndices.add(matched.index)
            }

            StatementPreviewRow(
                row = row,
                duplicateOf = matched?.tx,
                duplicateMatchReason = matchReason,
                isSelected = matched == null,
                resolvedVendor = row.merchantRaw,
                resolvedCategoryId = null
            )
        }
    }

    /**
     * Convenience wrapper that queries [transactionDao] for the statement's date range
     * (±1 day margin for timezone boundaries), plus exact ref/fingerprint hits across
     * all accounts to avoid unique-index collisions during import.
     */
    suspend fun matchForAccount(
        transactionDao: TransactionDao,
        statement: ParsedStatement,
        targetAccountId: Long?,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<StatementPreviewRow> {
        if (statement.rows.isEmpty()) return emptyList()

        val minTime = statement.rows.minOf { it.dateMillis } - ONE_DAY_MILLIS
        val maxTime = statement.rows.maxOf { it.dateMillis } + ONE_DAY_MILLIS

        val candidateMap = LinkedHashMap<Long, TransactionEntity>()

        if (targetAccountId != null) {
            transactionDao.getTransactionsForAccountInRangeSync(targetAccountId, minTime, maxTime)
                .forEach { candidateMap[it.id] = it }
        }

        // Also check exact reference / upiRef / rawMessageHash collisions across the DB
        for (row in statement.rows) {
            val ref = StatementNarrationHelper.normalizeReference(row.reference)
            if (ref != null) {
                transactionDao.findByReference(ref)?.let { candidateMap.putIfAbsent(it.id, it) }
                transactionDao.findByUpiRef(ref)?.let { candidateMap.putIfAbsent(it.id, it) }
            }
            if (row.rowFingerprint.isNotBlank()) {
                transactionDao.findByRawMessageHash(row.rowFingerprint)?.let { candidateMap.putIfAbsent(it.id, it) }
            }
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

    private data class IndexedTx(
        val index: Int,
        val tx: TransactionEntity,
        val dateKey: String,
        val normRef: String?,
        val normUpi: String?,
        val isDebitLike: Boolean
    )
}
