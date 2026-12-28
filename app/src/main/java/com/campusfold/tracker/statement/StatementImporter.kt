package com.campusfold.tracker.statement

import android.content.Context
import com.campusfold.tracker.data.AppDatabase
import com.campusfold.tracker.data.RoomTransactionRunner
import com.campusfold.tracker.data.TransactionRepository
import com.campusfold.tracker.data.TransactionRunner
import com.campusfold.tracker.data.entity.AccountEntity
import com.campusfold.tracker.data.entity.AccountType
import com.campusfold.tracker.data.entity.BalanceSource
import com.campusfold.tracker.data.entity.ProcessedMessageEntity
import com.campusfold.tracker.data.entity.TransactionEntity
import com.campusfold.tracker.data.entity.TransactionSource
import com.campusfold.tracker.data.model.IngestBatchContext
import com.campusfold.tracker.data.resolver.AccountNormalizer
import com.campusfold.tracker.data.resolver.DefaultEntityResolver
import com.campusfold.tracker.data.resolver.EntityResolver
import com.campusfold.tracker.parser.model.Direction
import com.campusfold.tracker.parser.model.MessageSource
import com.campusfold.tracker.parser.model.RawMessage
import com.campusfold.tracker.util.DetailedIngestionLog
import com.campusfold.tracker.util.ExtractionLog
import com.campusfold.tracker.util.IngestionLogEntry
import com.campusfold.tracker.util.IngestionTraceBuilder
import com.campusfold.tracker.util.RawMessageLog
import com.campusfold.tracker.util.ResolutionLog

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
    ),
    private val context: Context? = null,
    private val transactionRunner: TransactionRunner = RoomTransactionRunner(db)
) {

    private companion object {
        const val MAX_ROW_LOGS_PER_IMPORT = 100
    }

    suspend fun import(
        statement: ParsedStatement,
        selectedRows: List<StatementPreviewRow>,
        targetAccountId: Long?,
        createAccountHint: String? = null,
        updateClosingBalance: Boolean = false
    ): StatementImportSummary {
        val pendingLogs = mutableListOf<IngestionLogEntry>()
        val summary = try {
            runInTransaction {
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
            var loggedRows = 0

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
                    if (context != null && loggedRows < MAX_ROW_LOGS_PER_IMPORT) {
                        pendingLogs.add(
                            buildRowLog(
                                statement = statement,
                                row = row,
                                targetAccount = targetAccount,
                                vendor = existing.friendlyVendorName,
                                categoryId = existing.categoryId,
                                stage = "ENRICHED",
                                result = "DUPLICATE_ENRICHED",
                                matchedBy = previewRow.duplicateMatchReason ?: "STATEMENT_DUP",
                                dedupAction = "ENRICH_EXISTING",
                                txId = existing.id.takeIf { it > 0L }
                            )
                        )
                        loggedRows++
                    }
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
                    if (context != null && loggedRows < MAX_ROW_LOGS_PER_IMPORT) {
                        pendingLogs.add(
                            buildRowLog(
                                statement = statement,
                                row = row,
                                targetAccount = targetAccount ?: resolved.account,
                                vendor = resolved.vendorDisplayName,
                                categoryId = resolved.categoryId,
                                stage = "IGNORED",
                                result = "BLOCKED_BY_RULE",
                                matchedBy = "NONE",
                                dedupAction = "SKIP",
                                txId = null,
                                isBlocked = true,
                                blockingRuleId = resolved.blockingRuleId
                            )
                        )
                        loggedRows++
                    }
                    skippedCount++
                    continue
                }

                val normalizedRef = ParsedTransactionAdapter.normalizeReference(row.reference)
                val effectiveAccount = targetAccount ?: resolved.account
                val effectiveVendor = previewRow.resolvedVendor
                    .takeIf { it.isNotBlank() && it != row.merchantRaw }
                    ?: resolved.vendorDisplayName.ifBlank { row.merchantRaw }
                val effectiveCategoryId = previewRow.resolvedCategoryId ?: resolved.categoryId

                // If a different account owns the same ref with a different direction or amount
                // (e.g. leg 2 of a two-sided transfer), avoid unique-index suppression while keeping ref in description.
                val rowIsDebitLike = row.direction == Direction.DEBIT
                val refConflict = if (normalizedRef != null) {
                    db.transactionDao().findByReference(normalizedRef)
                        ?: db.transactionDao().findByUpiRef(normalizedRef)
                } else null
                val isCrossAccountTransferLeg = refConflict != null &&
                    refConflict.accountId != effectiveAccount.id &&
                    (StatementDuplicateMatcher.isTransactionDebitLike(refConflict) != rowIsDebitLike ||
                        refConflict.amountPaise != row.amountPaise)
                val persistedRef = if (isCrossAccountTransferLeg) null else normalizedRef
                val baseDescription = "Statement import: ${row.description}"
                val persistedDescription = if (isCrossAccountTransferLeg && normalizedRef != null) {
                    "$baseDescription [Ref $normalizedRef]"
                } else {
                    baseDescription
                }

                val newTx = TransactionEntity(
                    amountPaise = row.amountPaise,
                    myActualSharePaise = row.amountPaise,
                    type = row.suggestedType,
                    paymentMode = effectiveAccount.displayName,
                    rawMerchant = row.merchantRaw,
                    friendlyVendorName = effectiveVendor,
                    categoryId = effectiveCategoryId,
                    timestamp = row.dateMillis,
                    upiRef = persistedRef,
                    reference = persistedRef,
                    description = persistedDescription,
                    accountId = effectiveAccount.id,
                    source = TransactionSource.STATEMENT,
                    confidence = resolved.confidence,
                    rawMessageHash = row.rowFingerprint,
                    isIncoming = (row.direction == Direction.CREDIT)
                )

                val insertedId = db.transactionDao().insertTransaction(newTx)
                if (insertedId <= 0L) {
                    recordProcessed(row, outcome = "DUPLICATE_IGNORED")
                    if (context != null && loggedRows < MAX_ROW_LOGS_PER_IMPORT) {
                        pendingLogs.add(
                            buildRowLog(
                                statement = statement,
                                row = row,
                                targetAccount = effectiveAccount,
                                vendor = effectiveVendor,
                                categoryId = effectiveCategoryId,
                                stage = "DUPLICATE",
                                result = "DUPLICATE_IGNORED",
                                matchedBy = "UNIQUE_REF_INDEX",
                                dedupAction = "SKIP",
                                txId = null
                            )
                        )
                        loggedRows++
                    }
                    skippedCount++
                } else {
                    recordProcessed(row, outcome = "IMPORTED")
                    if (context != null && loggedRows < MAX_ROW_LOGS_PER_IMPORT) {
                        pendingLogs.add(
                            buildRowLog(
                                statement = statement,
                                row = row,
                                targetAccount = effectiveAccount,
                                vendor = effectiveVendor,
                                categoryId = effectiveCategoryId,
                                stage = "IMPORTED",
                                result = "IMPORTED",
                                matchedBy = "NONE",
                                dedupAction = "NEW",
                                txId = insertedId
                            )
                        )
                        loggedRows++
                    }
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

            val importSummary = StatementImportSummary(
                importedCount = importedCount,
                enrichedCount = enrichedCount,
                skippedCount = skippedCount,
                balanceUpdated = balanceUpdated
            )
            if (context != null) {
                pendingLogs.add(
                    IngestionTraceBuilder(DetailedIngestionLog.SOURCE_STATEMENT_IMPORT).apply {
                        result = "SUMMARY"
                        resolution = targetAccount?.let {
                            ResolutionLog(
                                accountId = it.id,
                                accountDisplayName = it.displayName,
                                accountBankKey = it.bankKey,
                                accountLast4 = it.last4
                            )
                        }
                    }.build(
                        stage = "IMPORTED",
                        summary = "${statement.bankName} ${statement.statementType.name}: " +
                            "imported=$importedCount enriched=$enrichedCount skipped=$skippedCount balanceUpdated=$balanceUpdated"
                    )
                )
            }
            importSummary
        }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (t: Throwable) {
            DetailedIngestionLog.recordError(
                context = context,
                source = DetailedIngestionLog.SOURCE_STATEMENT_IMPORT,
                step = "IMPORT",
                throwable = t,
                summary = "Statement import failed for ${statement.bankName} ${statement.statementType.name}",
                metadata = mapOf(
                    "bankName" to statement.bankName,
                    "statementType" to statement.statementType.name,
                    "selectedRowCount" to selectedRows.count { it.isSelected }.toString()
                )
            )
            throw t
        }

        // Flush debug logs outside the Room write transaction to avoid blocking DB locks.
        if (context != null && pendingLogs.isNotEmpty()) {
            for (entry in pendingLogs) {
                DetailedIngestionLog.record(context, entry)
            }
        }
        return summary
    }

    private fun buildRowLog(
        statement: ParsedStatement,
        row: ParsedStatementRow,
        targetAccount: AccountEntity?,
        vendor: String,
        categoryId: Long?,
        stage: String,
        result: String,
        matchedBy: String,
        dedupAction: String,
        txId: Long?,
        isBlocked: Boolean = false,
        blockingRuleId: Long? = null
    ): IngestionLogEntry {
        return IngestionTraceBuilder(DetailedIngestionLog.SOURCE_STATEMENT_IMPORT).apply {
            rawMessage = RawMessageLog(
                sender = statement.bankName,
                subject = "${statement.statementType.name} ••${statement.accountLast4 ?: "----"}",
                body = row.description,
                timestamp = row.dateMillis,
                sourceId = row.rowFingerprint
            )
            extraction = ExtractionLog(
                resultType = "Transaction",
                parserId = "${statement.bankName}_${statement.statementType.name}",
                amountPaise = row.amountPaise,
                direction = row.direction.name,
                type = row.suggestedType.name,
                bankName = statement.bankName,
                accountLast4 = targetAccount?.last4 ?: statement.accountLast4,
                instrumentType = statement.statementType.name,
                merchantRaw = row.merchantRaw,
                reference = row.reference,
                timestamp = row.dateMillis,
                confidence = 1.0f
            )
            resolution = ResolutionLog(
                accountId = targetAccount?.id,
                accountDisplayName = targetAccount?.displayName,
                accountBankKey = targetAccount?.bankKey,
                accountLast4 = targetAccount?.last4,
                isUnassignedFallback = targetAccount?.type == AccountType.UNASSIGNED,
                vendorDisplayName = vendor,
                categoryId = categoryId,
                isBlocked = isBlocked,
                blockingRuleId = blockingRuleId
            )
            dedupBodyHash = row.rowFingerprint
            dedupMatchedBy = matchedBy
            this.dedupAction = dedupAction
            transactionId = txId
            this.result = result
        }.build(
            stage = stage,
            summary = "${row.merchantRaw} (${row.amountPaise}p ${row.direction.name}) -> $result"
        )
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
        val normalizedRef = ParsedTransactionAdapter.normalizeReference(row.reference)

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

    private suspend fun <T> runInTransaction(block: suspend () -> T): T = transactionRunner.run(block)
}
