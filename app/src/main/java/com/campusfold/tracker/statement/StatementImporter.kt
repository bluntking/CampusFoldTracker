package com.campusfold.tracker.statement

import androidx.room.withTransaction
import com.campusfold.tracker.data.AppDatabase
import com.campusfold.tracker.data.TransactionRepository
import com.campusfold.tracker.data.entity.AccountEntity
import com.campusfold.tracker.data.entity.AccountType
import com.campusfold.tracker.data.entity.BalanceSource
import com.campusfold.tracker.data.entity.ProcessedMessageEntity
import com.campusfold.tracker.data.entity.TransactionEntity
import com.campusfold.tracker.data.entity.TransactionSource
import com.campusfold.tracker.data.ingest.IngestBatchContext
import com.campusfold.tracker.data.resolver.AccountNormalizer
import com.campusfold.tracker.data.resolver.DefaultEntityResolver
import com.campusfold.tracker.data.resolver.EntityResolver
import com.campusfold.tracker.parser.model.Direction
import com.campusfold.tracker.parser.model.MessageSource
import com.campusfold.tracker.parser.model.RawMessage

/**
 * Persists selected [StatementPreviewRow] items inside a single Room database transaction.
 *
 * - Reuses [DefaultEntityResolver] with [IngestBatchContext] for vendor cleanup, rule evaluation,
 *   and category assignment without N+1 queries.
 * - Inserts new rows with [TransactionSource.STATEMENT].
 * - Enriches duplicate rows explicitly kept checked (respecting `editedFields` and unique ref indices).
 * - Optionally updates the target account's balance anchor ONLY when [updateClosingBalance] is true
 *   and [ParsedStatement.closingBalancePaise] is non-null.
 */
class StatementImporter(
    private val db: AppDatabase,
    private val entityResolver: EntityResolver = DefaultEntityResolver(
        accountDao = db.accountDao(),
        accountAliasDao = db.accountAliasDao(),
        vendorDao = db.vendorDao(),
        categoryDao = db.categoryDao(),
        ruleDao = db.ruleDao(),
        reviewItemDao = db.reviewItemDao()
    )
) {

    suspend fun import(
        statement: ParsedStatement,
        selectedRows: List<StatementPreviewRow>,
        targetAccountId: Long?,
        createAccountHint: String? = null,
        updateClosingBalance: Boolean = false
    ): StatementImportSummary {
        return runInTransaction {
            val targetAccount = resolveOrCreateTargetAccount(statement, targetAccountId, createAccountHint)

            val batchContext = IngestBatchContext(
                accounts = db.accountDao().getAllAccountsSync().toMutableList(),
                recentTransactions = db.transactionDao().getRecentTransactionsSync(20),
                vendors = db.vendorDao().getAllVendorsList().toMutableList(),
                categories = db.categoryDao().getAllCategoriesList().toMutableList(),
                activeRules = db.ruleDao().getActiveRulesSync(),
                autoAcceptAi = false
            )

            var importedCount = 0
            var enrichedCount = 0
            var skippedCount = 0

            for (previewRow in selectedRows) {
                if (!previewRow.isSelected) {
                    skippedCount++
                    continue
                }

                val row = previewRow.row
                val duplicate = previewRow.duplicateOf

                if (duplicate != null) {
                    val existing = if (duplicate.id > 0L) {
                        db.transactionDao().getTransactionByIdSync(duplicate.id) ?: duplicate
                    } else {
                        duplicate
                    }

                    val enriched = enrichExistingTransaction(existing, row, targetAccount)
                    if (enriched != existing) {
                        db.transactionDao().updateTransaction(enriched)
                    }
                    recordProcessed(row, outcome = "DUPLICATE_ENRICHED")
                    enrichedCount++
                    continue
                }

                // Resolve vendor & category using shared resolver + batch context
                val syntheticMessage = RawMessage(
                    source = MessageSource.EMAIL,
                    sender = statement.bankName,
                    body = row.description,
                    timestamp = row.dateMillis,
                    sourceId = row.rowFingerprint
                )
                val resolved = entityResolver.resolve(
                    bankName = statement.bankName,
                    bankKey = targetAccount?.bankKey,
                    accountLast4 = targetAccount?.last4 ?: statement.accountLast4,
                    instrumentType = if (statement.statementType == StatementType.CREDIT_CARD) "credit card" else statement.statementType.name,
                    merchantRaw = row.merchantRaw,
                    direction = row.direction,
                    transactionType = row.suggestedType,
                    rawMessage = syntheticMessage,
                    amountPaise = row.amountPaise,
                    timestamp = row.dateMillis,
                    batchContext = batchContext
                )

                if (resolved.isBlocked) {
                    recordProcessed(row, outcome = "BLOCKED_BY_RULE")
                    skippedCount++
                    continue
                }

                val normalizedRef = StatementNarrationHelper.normalizeReference(row.reference)
                val effectiveAccount = targetAccount ?: resolved.account
                val effectiveVendor = previewRow.resolvedVendor
                    .takeIf { it.isNotBlank() && it != row.merchantRaw }
                    ?: resolved.vendorDisplayName.ifBlank { row.merchantRaw }
                val effectiveCategoryId = previewRow.resolvedCategoryId ?: resolved.categoryId

                val newTx = TransactionEntity(
                    amountPaise = row.amountPaise,
                    myActualSharePaise = row.amountPaise,
                    type = row.suggestedType,
                    paymentMode = effectiveAccount.displayName,
                    rawMerchant = row.merchantRaw,
                    friendlyVendorName = effectiveVendor,
                    categoryId = effectiveCategoryId,
                    timestamp = row.dateMillis,
                    upiRef = normalizedRef,
                    reference = normalizedRef,
                    description = "Statement import: ${row.description}",
                    accountId = effectiveAccount.id,
                    source = TransactionSource.STATEMENT,
                    confidence = resolved.confidence,
                    rawMessageHash = row.rowFingerprint,
                    isIncoming = (row.direction == Direction.CREDIT)
                )

                val insertedId = db.transactionDao().insertTransaction(newTx)
                if (insertedId <= 0L) {
                    recordProcessed(row, outcome = "DUPLICATE_IGNORED")
                    skippedCount++
                } else {
                    recordProcessed(row, outcome = "IMPORTED")
                    batchContext.recentTransactions = listOf(newTx.copy(id = insertedId)) + batchContext.recentTransactions.take(19)
                    importedCount++
                }
            }

            var balanceUpdated = false
            val closingPaise = statement.closingBalancePaise
            if (updateClosingBalance && closingPaise != null && targetAccount != null) {
                val asOf = statement.closingBalanceAsOfMillis
                    ?: statement.periodEndMillis
                    ?: selectedRows.maxOfOrNull { it.row.dateMillis }
                    ?: System.currentTimeMillis()

                if (statement.statementType == StatementType.CREDIT_CARD || targetAccount.type == AccountType.CREDIT_CARD) {
                    db.accountDao().updateAnchor(
                        id = targetAccount.id,
                        balancePaise = targetAccount.openingBalancePaise,
                        owedPaise = closingPaise,
                        asOf = asOf,
                        source = BalanceSource.MANUAL
                    )
                    db.accountDao().updateBalance(
                        id = targetAccount.id,
                        balancePaise = closingPaise,
                        balanceAsOf = asOf,
                        source = BalanceSource.MANUAL
                    )
                } else {
                    db.accountDao().updateAnchor(
                        id = targetAccount.id,
                        balancePaise = closingPaise,
                        owedPaise = targetAccount.openingOwedPaise,
                        asOf = asOf,
                        source = BalanceSource.MANUAL
                    )
                    db.accountDao().updateBalance(
                        id = targetAccount.id,
                        balancePaise = closingPaise,
                        balanceAsOf = asOf,
                        source = BalanceSource.MANUAL
                    )
                }
                balanceUpdated = true
            }

            StatementImportSummary(
                importedCount = importedCount,
                enrichedCount = enrichedCount,
                skippedCount = skippedCount,
                balanceUpdated = balanceUpdated
            )
        }
    }

    private suspend fun resolveOrCreateTargetAccount(
        statement: ParsedStatement,
        targetAccountId: Long?,
        createAccountHint: String?
    ): AccountEntity? {
        if (targetAccountId != null) {
            return db.accountDao().getAccountById(targetAccountId)
        }

        val (normKey, normName) = AccountNormalizer.normalizeBank(statement.bankName)
        val normLast4 = AccountNormalizer.normalizeLast4(statement.accountLast4) ?: "0000"
        val effectiveKey = normKey.ifBlank { "bank" }
        val effectiveBankName = normName.ifBlank { statement.bankName.ifBlank { "Bank" } }

        db.accountDao().findByBankKeyAndLast4(effectiveKey, normLast4)?.let { return it }

        val type = when (statement.statementType) {
            StatementType.CREDIT_CARD -> AccountType.CREDIT_CARD
            StatementType.CURRENT -> AccountType.CURRENT
            StatementType.SAVINGS -> AccountType.SAVINGS
        }
        val displayName = createAccountHint?.trim()?.takeIf { it.isNotEmpty() }
            ?: AccountNormalizer.formatDisplayName(effectiveBankName, normLast4.takeIf { it != "0000" })

        val newAccount = AccountEntity(
            bankName = effectiveBankName,
            bankKey = effectiveKey,
            last4 = normLast4,
            type = type,
            displayName = displayName,
            balanceSource = BalanceSource.MANUAL
        )
        val insertedId = db.accountDao().insertAccount(newAccount)
        return newAccount.copy(id = insertedId)
    }

    private suspend fun enrichExistingTransaction(
        existing: TransactionEntity,
        row: ParsedStatementRow,
        targetAccount: AccountEntity?
    ): TransactionEntity {
        val edited = TransactionRepository.parseEditedFields(existing.editedFields)
        val normalizedRef = StatementNarrationHelper.normalizeReference(row.reference)

        var newRef = existing.reference
        if ("reference" !in edited && newRef.isNullOrBlank() && normalizedRef != null) {
            val conflict = db.transactionDao().findByReference(normalizedRef)
            if (conflict == null || conflict.id == existing.id) {
                newRef = normalizedRef
            }
        }

        var newUpi = existing.upiRef
        if ("upiRef" !in edited && newUpi.isNullOrBlank() && normalizedRef != null) {
            val conflict = db.transactionDao().findByUpiRef(normalizedRef)
            if (conflict == null || conflict.id == existing.id) {
                newUpi = normalizedRef
            }
        }

        val stmtDescSnippet = "Statement: ${row.description}"
        val newDesc = if ("description" !in edited) {
            when {
                existing.description.isNullOrBlank() -> "Statement import: ${row.description}"
                existing.description.contains(row.description, ignoreCase = true) -> existing.description
                else -> "${existing.description} | $stmtDescSnippet"
            }
        } else {
            existing.description
        }

        val newAccountId = if ("accountId" !in edited && existing.accountId == null && targetAccount != null) {
            targetAccount.id
        } else {
            existing.accountId
        }
        val newPaymentMode = if ("paymentMode" !in edited && (existing.paymentMode == "Cash/Manual" || existing.paymentMode.isBlank()) && targetAccount != null) {
            targetAccount.displayName
        } else {
            existing.paymentMode
        }
        val newHash = existing.rawMessageHash ?: row.rowFingerprint
        val newIsIncoming = existing.isIncoming ?: (row.direction == Direction.CREDIT)

        return existing.copy(
            reference = newRef,
            upiRef = newUpi,
            description = newDesc,
            accountId = newAccountId,
            paymentMode = newPaymentMode,
            rawMessageHash = newHash,
            isIncoming = newIsIncoming
        )
    }

    private suspend fun recordProcessed(row: ParsedStatementRow, outcome: String) {
        if (row.rowFingerprint.isBlank()) return
        db.processedMessageDao().insertProcessed(
            ProcessedMessageEntity(
                bodyHash = row.rowFingerprint,
                source = TransactionSource.STATEMENT.name,
                sourceId = row.reference ?: row.rowFingerprint.take(16),
                outcome = outcome,
                processedAt = System.currentTimeMillis()
            )
        )
    }

    private suspend fun <T> runInTransaction(block: suspend () -> T): T {
        val hasOpenHelper = try {
            db.openHelper
            true
        } catch (_: Throwable) {
            false
        }
        return if (hasOpenHelper) {
            db.withTransaction { block() }
        } else {
            block()
        }
    }
}
