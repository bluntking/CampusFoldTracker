package com.campusfold.tracker.data.ingest

import android.content.Context
import com.campusfold.tracker.core.money.CurrencyUtils
import com.campusfold.tracker.data.AppDatabase
import com.campusfold.tracker.data.RoomTransactionRunner
import com.campusfold.tracker.data.TransactionRepository
import com.campusfold.tracker.data.TransactionRunner
import com.campusfold.tracker.data.entity.*
import com.campusfold.tracker.data.model.IngestBatchContext
import com.campusfold.tracker.data.pref.AppPreferences
import com.campusfold.tracker.data.resolver.EntityResolver
import com.campusfold.tracker.domain.budget.BudgetAlertEvaluator
import com.campusfold.tracker.parser.MessageExtractor
import com.campusfold.tracker.parser.model.*
import com.campusfold.tracker.util.DedupCandidateLog
import com.campusfold.tracker.util.DetailedIngestionLog
import com.campusfold.tracker.util.ExtractionLog
import com.campusfold.tracker.util.IngestionLogEntry
import com.campusfold.tracker.util.IngestionTraceBuilder
import com.campusfold.tracker.util.RawMessageLog
import com.campusfold.tracker.util.ResolutionLog
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.abs

sealed class IngestResult {
    data class SkippedAlreadyProcessed(val bodyHash: String) : IngestResult()
    data class Ignored(val reason: String, val bodyHash: String) : IngestResult()
    data class BalanceUpdated(val accountId: Long, val newBalancePaise: Long, val bodyHash: String) : IngestResult()
    data class Imported(val transactionId: Long, val bodyHash: String) : IngestResult()
    data class Enriched(val transactionId: Long, val bodyHash: String) : IngestResult()
    data class Unparsed(val unparsedId: Long, val bodyHash: String) : IngestResult()
}

class MessageIngestor(
    private val db: AppDatabase,
    private val entityResolver: EntityResolver,
    private val repository: TransactionRepository? = null,
    private val context: Context? = null,
    private val appPreferences: AppPreferences? = null,
    private val aiFallbackService: com.campusfold.tracker.ai.AiFallbackService? = null,
    private val transactionRunner: TransactionRunner = RoomTransactionRunner(db)
) {
    companion object {
        private const val CROSS_UNASSIGNED_WINDOW_MILLIS = 15L * 60L * 1000L // ±15 minutes

        private val FALLBACK_MERCHANT_EXACT = setOf(
            "axis bank credit",
            "axis bank debit",
            "credit / inflow",
            "debit / spend",
            "merchant",
            "merchant store",
            "deposit / refund",
            "bank credit",
            "bank debit",
            "unknown merchant",
            "unknown"
        )

        fun computeBodyHash(body: String, timestamp: Long = 0L, sourceId: String? = null): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val payload = if (timestamp != 0L || !sourceId.isNullOrBlank()) {
                "${body.trim()}|$timestamp|${sourceId ?: ""}"
            } else {
                body.trim()
            }
            val hashBytes = digest.digest(payload.toByteArray(StandardCharsets.UTF_8))
            return hashBytes.joinToString("") { "%02x".format(it) }
        }

        internal fun isRealAccount(account: AccountEntity?): Boolean {
            if (account == null) return false
            return account.type != AccountType.UNASSIGNED &&
                !account.bankKey.equals("UNASSIGNED", ignoreCase = true)
        }

        internal fun isFallbackMerchant(name: String?): Boolean {
            val clean = name?.trim()?.lowercase(Locale.ROOT).orEmpty()
            if (clean.isEmpty()) return true
            if (clean in FALLBACK_MERCHANT_EXACT) return true
            return clean.endsWith(" bank credit") || clean.endsWith(" bank debit")
        }

        internal fun directionOf(type: TransactionType): Direction? {
            return when (type) {
                TransactionType.INCOME,
                TransactionType.REFUND,
                TransactionType.SPLIT_SETTLEMENT -> Direction.CREDIT
                TransactionType.EXPENSE,
                TransactionType.ATM,
                TransactionType.EMI,
                TransactionType.CC_BILL_TRANSFER,
                TransactionType.INVESTMENT -> Direction.DEBIT
                TransactionType.OWN_TRANSFER -> null
            }
        }
    }

    private suspend fun <T> runInTransaction(block: suspend () -> T): T = transactionRunner.run(block)

    private fun IngestBatchContext.snapshot(): IngestBatchContext = copy(
        accounts = accounts.toMutableList(),
        vendors = vendors.toMutableList(),
        categories = categories.toMutableList(),
        netPendingBalancesByPerson = netPendingBalancesByPerson.toMap()
    )

    private fun IngestBatchContext.applyFrom(other: IngestBatchContext) {
        accounts.clear()
        accounts.addAll(other.accounts)
        recentTransactions = other.recentTransactions
        vendors.clear()
        vendors.addAll(other.vendors)
        categories.clear()
        categories.addAll(other.categories)
        netPendingBalancesByPerson = other.netPendingBalancesByPerson
    }

    suspend fun prepareBatchContext(
        activeRules: List<RuleEntity>? = null,
        autoAcceptAi: Boolean? = null
    ): IngestBatchContext {
        val persons = db.personDao().getAllPersonsList()
        val netPendingBalancesByPerson = db.splitItemDao().getAllNetPendingBalancesSync()
            .associate { it.personId to it.netPendingPaise }
        val unsettledOwedByMeSplitsByPerson = db.splitItemDao().getAllUnsettledSplitsSync()
            .filter { it.direction == SplitDirection.OWED_BY_ME }
            .groupBy { it.personId }
        return IngestBatchContext(
            accounts = db.accountDao().getAllAccountsSync().toMutableList(),
            recentTransactions = db.transactionDao().getRecentTransactionsSync(20),
            vendors = db.vendorDao().getAllVendorsList().toMutableList(),
            categories = db.categoryDao().getAllCategoriesList().toMutableList(),
            activeRules = activeRules ?: db.ruleDao().getActiveRulesSync(),
            autoAcceptAi = autoAcceptAi ?: (appPreferences?.isAutoAcceptAiResultsSync() ?: false),
            persons = persons,
            netPendingBalancesByPerson = netPendingBalancesByPerson,
            unsettledOwedByMeSplitsByPerson = unsettledOwedByMeSplitsByPerson
        )
    }

    suspend fun ingest(
        rawMessage: RawMessage,
        forceRescan: Boolean = false,
        trace: IngestionTraceBuilder? = null
    ): IngestResult {
        return runInTransaction {
            ingestInternal(rawMessage, forceRescan = forceRescan, trace = trace)
        }
    }

    suspend fun ingestBatch(
        messages: List<RawMessage>,
        onProgress: ((current: Int, total: Int) -> Unit)? = null,
        forceRescan: Boolean = false,
        onTrace: (suspend (RawMessage, IngestionLogEntry) -> Unit)? = null,
        traceSource: String = DetailedIngestionLog.SOURCE_SMS_SCAN
    ): List<IngestResult> {
        val results = mutableListOf<IngestResult>()
        val batchContext = prepareBatchContext()
        val chunkSize = 50
        messages.chunked(chunkSize).forEach { chunk ->
            val workingContext = batchContext.snapshot()
            val chunkTraces = mutableListOf<Pair<RawMessage, IngestionLogEntry>>()
            val chunkResults = try {
                val res = runInTransaction {
                    chunk.map { msg ->
                        val itemTrace = if (onTrace != null) IngestionTraceBuilder(traceSource) else null
                        val outcome = ingestInternal(msg, workingContext, forceRescan = forceRescan, trace = itemTrace)
                        if (itemTrace != null) {
                            chunkTraces.add(
                                msg to itemTrace.build(
                                    stage = traceStageFor(outcome),
                                    summary = traceSummaryFor(outcome)
                                )
                            )
                        }
                        outcome
                    }
                }
                batchContext.applyFrom(workingContext)
                res
            } catch (_: Exception) {
                chunkTraces.clear()
                // Chunk transaction rolled back; discard dirty workingContext and retry per-item in isolated transactions
                val isolated = chunk.map { msg ->
                    val itemTrace = if (onTrace != null) IngestionTraceBuilder(traceSource) else null
                    try {
                        val outcome = runInTransaction {
                            ingestInternal(msg, null, forceRescan = forceRescan, trace = itemTrace)
                        }
                        if (itemTrace != null) {
                            chunkTraces.add(
                                msg to itemTrace.build(
                                    stage = traceStageFor(outcome),
                                    summary = traceSummaryFor(outcome)
                                )
                            )
                        }
                        outcome
                    } catch (e: Exception) {
                        android.util.Log.e("MessageIngestor", "Failed to ingest message during batch retry", e)
                        val fallbackHash = computeBodyHash(msg.body, msg.timestamp, msg.sourceId)
                        if (itemTrace != null) {
                            itemTrace.dedupBodyHash = fallbackHash
                            itemTrace.error = "${e.javaClass.simpleName}: ${e.message.orEmpty()}"
                            itemTrace.result = "ERROR"
                            chunkTraces.add(
                                msg to itemTrace.build(
                                    stage = "ERROR",
                                    summary = e.javaClass.simpleName
                                )
                            )
                        }
                        IngestResult.Ignored("Ingest error", fallbackHash)
                    }
                }
                batchContext.applyFrom(
                    prepareBatchContext(
                        activeRules = batchContext.activeRules,
                        autoAcceptAi = batchContext.autoAcceptAi
                    )
                )
                isolated
            }
            if (onTrace != null) {
                for ((msg, entry) in chunkTraces) {
                    onTrace(msg, entry)
                }
            }
            results.addAll(chunkResults)
            onProgress?.invoke(results.size, messages.size)
        }
        return results
    }

    private fun traceStageFor(result: IngestResult): String = when (result) {
        is IngestResult.Imported -> "IMPORTED"
        is IngestResult.Enriched -> "ENRICHED"
        is IngestResult.SkippedAlreadyProcessed -> "DUPLICATE"
        is IngestResult.Ignored -> "IGNORED"
        is IngestResult.Unparsed -> "UNPARSED"
        is IngestResult.BalanceUpdated -> "PARSED"
    }

    private fun traceSummaryFor(result: IngestResult): String = when (result) {
        is IngestResult.Imported -> "Imported tx #${result.transactionId}"
        is IngestResult.Enriched -> "Enriched tx #${result.transactionId}"
        is IngestResult.SkippedAlreadyProcessed -> "Skipped already processed"
        is IngestResult.Ignored -> result.reason
        is IngestResult.Unparsed -> "Unparsed #${result.unparsedId}"
        is IngestResult.BalanceUpdated -> "Balance updated acct #${result.accountId}"
    }

    private suspend fun ingestInternal(
        rawMessage: RawMessage,
        batchContext: IngestBatchContext? = null,
        forceRescan: Boolean = false,
        trace: IngestionTraceBuilder? = null
    ): IngestResult {
        val bodyHash = computeBodyHash(rawMessage.body, rawMessage.timestamp, rawMessage.sourceId)
        trace?.rawMessage = RawMessageLog(
            sender = rawMessage.sender,
            subject = rawMessage.subject,
            body = rawMessage.body,
            timestamp = rawMessage.timestamp,
            sourceId = rawMessage.sourceId
        )
        trace?.dedupBodyHash = bodyHash

        // 1. Skip if bodyHash already in processed_messages (unless forceRescan is enabled)
        if (!forceRescan && db.processedMessageDao().isProcessed(bodyHash)) {
            trace?.dedupMatchedBy = "PROCESSED_CACHE"
            trace?.dedupAction = "SKIP"
            trace?.result = "DUPLICATE"
            return IngestResult.SkippedAlreadyProcessed(bodyHash)
        }

        // 2. MessageExtractor
        val accounts = batchContext?.accounts ?: db.accountDao().getAllAccountsSync()
        val recentTx = batchContext?.recentTransactions ?: db.transactionDao().getRecentTransactionsSync(20)
        val extractionResult = MessageExtractor.extract(rawMessage, accounts, recentTx)

        return when (extractionResult) {
            is ExtractionResult.Ignored -> {
                trace?.extraction = ExtractionLog(
                    resultType = "IGNORED",
                    ignoreOrUnparsedReason = extractionResult.reason
                )
                trace?.result = "IGNORED"
                db.processedMessageDao().insertProcessed(
                    ProcessedMessageEntity(
                        bodyHash = bodyHash,
                        source = rawMessage.source.name,
                        sourceId = rawMessage.sourceId,
                        outcome = "IGNORED",
                        processedAt = System.currentTimeMillis()
                    )
                )
                IngestResult.Ignored(extractionResult.reason, bodyHash)
            }

            is ExtractionResult.BalanceOnly -> {
                val update = extractionResult.balanceUpdate
                trace?.extraction = ExtractionLog(
                    resultType = "BALANCE_ONLY",
                    bankName = update.bankName,
                    accountLast4 = update.accountLast4,
                    timestamp = update.timestamp
                )
                val account = resolveAccountForBalance(update, accounts)
                if (account != null && account.balanceSource != BalanceSource.MANUAL) {
                    if (update.timestamp >= account.balanceAsOf) {
                        db.accountDao().updateBalance(account.id, update.balancePaise, update.timestamp, BalanceSource.AUTO)
                    }
                }
                trace?.resolution = account?.let {
                    ResolutionLog(
                        accountId = it.id,
                        accountDisplayName = it.displayName,
                        accountBankKey = it.bankKey,
                        accountLast4 = it.last4,
                        isUnassignedFallback = !isRealAccount(it)
                    )
                }
                trace?.result = "BALANCE_UPDATED"
                db.processedMessageDao().insertProcessed(
                    ProcessedMessageEntity(
                        bodyHash = bodyHash,
                        source = rawMessage.source.name,
                        sourceId = rawMessage.sourceId,
                        outcome = "BALANCE_UPDATED",
                        processedAt = System.currentTimeMillis()
                    )
                )
                IngestResult.BalanceUpdated(account?.id ?: 0L, update.balancePaise, bodyHash)
            }

            is ExtractionResult.Unparsed -> {
                trace?.extraction = ExtractionLog(
                    resultType = "UNPARSED",
                    ignoreOrUnparsedReason = extractionResult.reason
                )
                val existingUnparsed = db.unparsedMessageDao().getByBodyHash(bodyHash)
                if (existingUnparsed != null) {
                    trace?.dedupMatchedBy = "UNPARSED_CACHE"
                    trace?.dedupAction = "SKIP"
                    trace?.result = "UNPARSED"
                    return IngestResult.Unparsed(existingUnparsed.id, bodyHash)
                }

                val unparsedEntity = UnparsedMessageEntity(
                    source = rawMessage.source.name,
                    sender = rawMessage.sender,
                    receivedAt = rawMessage.timestamp,
                    body = rawMessage.body,
                    bodyHash = bodyHash
                )
                val unparsedId = db.unparsedMessageDao().insertMessage(unparsedEntity)

                var aiHandled = false
                if (aiFallbackService != null && aiFallbackService.isAiAvailable()) {
                    val aiTx = aiFallbackService.parseUnstructuredMessage(rawMessage.body)
                    if (aiTx != null) {
                        val autoAccept = batchContext?.autoAcceptAi ?: (appPreferences?.isAutoAcceptAiResultsSync() ?: false)
                        if (autoAccept) {
                            val amountPaise = CurrencyUtils.rupeesToPaise(aiTx.amount)
                            val resolved = entityResolver.resolve(
                                bankName = aiTx.bankName,
                                bankKey = null,
                                accountLast4 = aiTx.accountLast4,
                                instrumentType = null,
                                merchantRaw = aiTx.merchant,
                                direction = if (aiTx.type == TransactionType.INCOME || aiTx.type == TransactionType.REFUND || aiTx.type == TransactionType.SPLIT_SETTLEMENT) Direction.CREDIT else Direction.DEBIT,
                                transactionType = aiTx.type,
                                rawMessage = rawMessage,
                                amountPaise = amountPaise,
                                timestamp = rawMessage.timestamp,
                                batchContext = batchContext
                            )
                            if (!resolved.isBlocked) {
                                val tx = TransactionEntity(
                                    amountPaise = amountPaise,
                                    myActualSharePaise = amountPaise,
                                    type = aiTx.type,
                                    paymentMode = resolved.account.displayName,
                                    rawMerchant = aiTx.merchant,
                                    friendlyVendorName = resolved.vendorDisplayName,
                                    categoryId = resolved.categoryId,
                                    timestamp = rawMessage.timestamp,
                                    accountId = resolved.account.id,
                                    source = if (rawMessage.source == MessageSource.SMS) TransactionSource.SMS else TransactionSource.EMAIL,
                                    confidence = aiTx.confidence,
                                    rawMessageHash = bodyHash
                                )
                                val insertedId = db.transactionDao().insertTransaction(tx)
                                if (insertedId <= 0L) {
                                    db.processedMessageDao().insertProcessed(
                                        ProcessedMessageEntity(
                                            bodyHash = bodyHash,
                                            source = rawMessage.source.name,
                                            sourceId = rawMessage.sourceId,
                                            outcome = "DUPLICATE_IGNORED",
                                            processedAt = System.currentTimeMillis()
                                        )
                                    )
                                    return IngestResult.Ignored("Duplicate transaction ignored", bodyHash)
                                }
                                db.processedMessageDao().insertProcessed(
                                    ProcessedMessageEntity(
                                        bodyHash = bodyHash,
                                        source = rawMessage.source.name,
                                        sourceId = rawMessage.sourceId,
                                        outcome = "IMPORTED_VIA_AI",
                                        processedAt = System.currentTimeMillis()
                                    )
                                )
                                return IngestResult.Imported(insertedId, bodyHash)
                            }
                        } else {
                            val payload = org.json.JSONObject().apply {
                                put("amount", aiTx.amount)
                                put("type", aiTx.type.name)
                                put("merchant", aiTx.merchant)
                                put("bankName", aiTx.bankName ?: "")
                                put("accountLast4", aiTx.accountLast4 ?: "")
                                put("rawText", rawMessage.body)
                            }.toString()
                            db.reviewItemDao().insertReviewItem(
                                ReviewItemEntity(
                                    payloadJson = payload,
                                    reason = "AI parsed transaction from unstructured message",
                                    confidence = aiTx.confidence,
                                    origin = ReviewOrigin.AI,
                                    status = ReviewStatus.PENDING
                                )
                            )
                            aiHandled = true
                        }
                    }
                }

                if (!aiHandled) {
                    val payload = org.json.JSONObject().apply {
                        put("rawText", rawMessage.body)
                        put("sender", rawMessage.sender)
                        put("timestamp", rawMessage.timestamp)
                    }.toString()
                    db.reviewItemDao().insertReviewItem(
                        ReviewItemEntity(
                            payloadJson = payload,
                            reason = "Unparsed message requiring review",
                            confidence = 0.0f,
                            origin = ReviewOrigin.MANUAL,
                            status = ReviewStatus.PENDING
                        )
                    )
                }

                db.processedMessageDao().insertProcessed(
                    ProcessedMessageEntity(
                        bodyHash = bodyHash,
                        source = rawMessage.source.name,
                        sourceId = rawMessage.sourceId,
                        outcome = "UNPARSED",
                        processedAt = System.currentTimeMillis()
                    )
                )
                trace?.result = "UNPARSED"
                IngestResult.Unparsed(unparsedId, bodyHash)
            }

            is ExtractionResult.Transaction -> {
                val extracted = extractionResult.transaction
                trace?.extraction = ExtractionLog(
                    resultType = "TRANSACTION",
                    parserId = extracted.parserId,
                    amountPaise = extracted.amountPaise,
                    direction = extracted.direction.name,
                    type = extracted.type.name,
                    bankName = extracted.bankName,
                    accountLast4 = extracted.accountLast4,
                    instrumentType = extracted.instrumentType,
                    merchantRaw = extracted.merchantRaw,
                    reference = extracted.reference,
                    timestamp = extracted.timestamp,
                    confidence = extracted.confidence
                )

                val accountsById = accounts.associateBy { it.id }

                // Pre-resolve duplicate check for truncated messages lacking accountLast4 so we
                // never create a spurious "Unassigned Account" or queue a review item for a duplicate.
                if (extracted.accountLast4.isNullOrBlank()) {
                    val preMatch = findCrossUnassignedDuplicate(
                        extracted = extracted,
                        incomingAccount = null,
                        accountsById = accountsById,
                        trace = trace
                    )
                    if (preMatch != null) {
                        return enrichExistingTransaction(
                            existingTx = preMatch,
                            extracted = extracted,
                            rawMessage = rawMessage,
                            bodyHash = bodyHash,
                            resolvedAccount = null,
                            vendorName = null,
                            accountsById = accountsById,
                            matchedBy = "CROSS_UNASSIGNED_AMOUNT_TIME",
                            trace = trace,
                            batchContext = batchContext
                        )
                    }
                }

                val resolved = entityResolver.resolve(
                    bankName = extracted.bankName,
                    bankKey = null,
                    accountLast4 = extracted.accountLast4,
                    instrumentType = extracted.instrumentType,
                    merchantRaw = extracted.merchantRaw,
                    direction = extracted.direction,
                    transactionType = extracted.type,
                    rawMessage = rawMessage,
                    amountPaise = extracted.amountPaise,
                    timestamp = extracted.timestamp,
                    batchContext = batchContext
                )

                trace?.resolution = ResolutionLog(
                    accountId = resolved.account.id,
                    accountDisplayName = resolved.account.displayName,
                    accountBankKey = resolved.account.bankKey,
                    accountLast4 = resolved.account.last4,
                    accountWasCreated = accountsById[resolved.account.id] == null,
                    isUnassignedFallback = !isRealAccount(resolved.account),
                    vendorDisplayName = resolved.vendorDisplayName,
                    categoryId = resolved.categoryId,
                    isBlocked = resolved.isBlocked,
                    blockingRuleId = resolved.blockingRuleId
                )

                if (resolved.isBlocked) {
                    db.processedMessageDao().insertProcessed(
                        ProcessedMessageEntity(
                            bodyHash = bodyHash,
                            source = rawMessage.source.name,
                            sourceId = rawMessage.sourceId,
                            outcome = "BLOCKED_BY_RULE",
                            processedAt = System.currentTimeMillis()
                        )
                    )
                    trace?.result = "IGNORED"
                    return IngestResult.Ignored("Blocked by rule #${resolved.blockingRuleId}", bodyHash)
                }

                val account = resolved.account
                val vendorName = resolved.vendorDisplayName
                val categoryId = resolved.categoryId
                val updatedAccountsById = if (accountsById.containsKey(account.id)) {
                    accountsById
                } else {
                    accountsById + (account.id to account)
                }

                // 3. Deduplicate
                var existingTx: TransactionEntity? = null
                var matchedBy = "NONE"
                val extractedRef = extracted.reference
                if (!extractedRef.isNullOrBlank()) {
                    val byRef = db.transactionDao().findByReference(extractedRef)
                    if (byRef != null) {
                        existingTx = byRef
                        matchedBy = "REF"
                        trace?.dedupCandidates?.add(toCandidateLog(byRef, extracted.timestamp, "MATCH_REF"))
                    } else {
                        val byUpiRef = db.transactionDao().findByUpiRef(extractedRef)
                        if (byUpiRef != null) {
                            existingTx = byUpiRef
                            matchedBy = "UPI_REF"
                            trace?.dedupCandidates?.add(toCandidateLog(byUpiRef, extracted.timestamp, "MATCH_UPI_REF"))
                        }
                    }
                }
                if (existingTx == null) {
                    val byHash = db.transactionDao().findByRawMessageHash(bodyHash)
                    if (byHash != null) {
                        existingTx = byHash
                        matchedBy = "RAW_HASH"
                        trace?.dedupCandidates?.add(toCandidateLog(byHash, extracted.timestamp, "MATCH_RAW_HASH"))
                    }
                }
                if (existingTx == null) {
                    val twoMinutes = 120_000L
                    val minTime = extracted.timestamp - twoMinutes
                    val maxTime = extracted.timestamp + twoMinutes
                    val candidates = db.transactionDao().findDuplicatesByAccountAmountTime(
                        accountId = account.id,
                        paymentMode = account.displayName,
                        amountPaise = extracted.amountPaise,
                        minTime = minTime,
                        maxTime = maxTime
                    )
                    for (cand in candidates) {
                        val match = cand.type == extracted.type || cand.type.name == extracted.type.name
                        trace?.dedupCandidates?.add(
                            toCandidateLog(
                                cand,
                                extracted.timestamp,
                                if (match) "MATCH_ACCOUNT_AMOUNT_TIME" else "SKIP_TYPE_MISMATCH"
                            )
                        )
                        if (match && existingTx == null) {
                            existingTx = cand
                            matchedBy = "ACCOUNT_AMOUNT_TIME"
                        }
                    }
                }
                if (existingTx == null) {
                    val crossMatch = findCrossUnassignedDuplicate(
                        extracted = extracted,
                        incomingAccount = account,
                        accountsById = updatedAccountsById,
                        trace = trace
                    )
                    if (crossMatch != null) {
                        existingTx = crossMatch
                        matchedBy = "CROSS_UNASSIGNED_AMOUNT_TIME"
                    }
                }

                if (existingTx != null) {
                    enrichExistingTransaction(
                        existingTx = existingTx,
                        extracted = extracted,
                        rawMessage = rawMessage,
                        bodyHash = bodyHash,
                        resolvedAccount = account,
                        vendorName = vendorName,
                        accountsById = updatedAccountsById,
                        matchedBy = matchedBy,
                        trace = trace,
                        batchContext = batchContext
                    )
                } else {
                    // New transaction
                    trace?.dedupMatchedBy = "NONE"
                    trace?.dedupAction = "NEW"
                    val source = if (rawMessage.source == MessageSource.SMS) TransactionSource.SMS else TransactionSource.EMAIL
                    val desc = if (rawMessage.source == MessageSource.EMAIL) "Email alert: ${rawMessage.sender}" else null
                    val resolvedType = when {
                        extracted.direction == Direction.CREDIT && (extracted.type == TransactionType.EXPENSE || extracted.type == TransactionType.ATM || extracted.type == TransactionType.EMI) -> TransactionType.INCOME
                        extracted.direction == Direction.DEBIT && extracted.type == TransactionType.INCOME -> TransactionType.EXPENSE
                        else -> extracted.type
                    }
                    val normalizedRef = extracted.reference?.takeIf { it.isNotBlank() }
                    val newTx = TransactionEntity(
                        amountPaise = extracted.amountPaise,
                        myActualSharePaise = extracted.amountPaise,
                        type = resolvedType,
                        paymentMode = account.displayName,
                        rawMerchant = extracted.merchantRaw ?: extracted.bankName ?: "Merchant",
                        friendlyVendorName = vendorName,
                        categoryId = categoryId,
                        timestamp = extracted.timestamp,
                        upiRef = normalizedRef,
                        reference = normalizedRef,
                        rawSms = if (rawMessage.source == MessageSource.SMS) rawMessage.body else null,
                        description = desc,
                        accountId = account.id,
                        source = source,
                        confidence = extracted.confidence,
                        rawMessageHash = bodyHash
                    )
                    val insertedTxId = db.transactionDao().insertTransaction(newTx)
                    if (insertedTxId <= 0L) {
                        db.processedMessageDao().insertProcessed(
                            ProcessedMessageEntity(
                                bodyHash = bodyHash,
                                source = rawMessage.source.name,
                                sourceId = rawMessage.sourceId,
                                outcome = "DUPLICATE_IGNORED",
                                processedAt = System.currentTimeMillis()
                            )
                        )
                        trace?.dedupAction = "SKIP"
                        trace?.result = "DUPLICATE"
                        return IngestResult.Ignored("Duplicate reference/upiRef ignored", bodyHash)
                    }
                    if (batchContext != null) {
                        batchContext.recentTransactions = listOf(newTx.copy(id = insertedTxId)) + batchContext.recentTransactions.take(19)
                    }

                    // Income / Friend Split Settlement handling
                    if (resolvedType == TransactionType.INCOME) {
                        handleIncomeSettlement(insertedTxId, newTx, batchContext)
                    } else if (resolvedType == TransactionType.EXPENSE) {
                        handleOutgoingRepaymentSuggestion(insertedTxId, newTx, batchContext)
                    }

                    // Bank reported balance handling (Part 6)
                    if (extracted.balancePaise != null) {
                        val autoUse = appPreferences?.isAutoUseBankBalancesSync() ?: false
                        if (autoUse && extracted.timestamp >= account.balanceAsOf) {
                            db.accountDao().updateBalance(account.id, extracted.balancePaise, extracted.timestamp, BalanceSource.AUTO)
                        }
                    }

                    // Budget alert evaluation
                    if (extracted.type == TransactionType.EXPENSE && context != null && appPreferences != null) {
                        try {
                            BudgetAlertEvaluator.evaluateBudgetAlerts(context, db, appPreferences, categoryId)
                        } catch (e: Exception) {
                            android.util.Log.w("MessageIngestor", "Budget alert evaluation failed: ${e.message}", e)
                        }
                    }

                    db.processedMessageDao().insertProcessed(
                        ProcessedMessageEntity(
                            bodyHash = bodyHash,
                            source = rawMessage.source.name,
                            sourceId = rawMessage.sourceId,
                            outcome = "IMPORTED",
                            processedAt = System.currentTimeMillis()
                        )
                    )
                    trace?.transactionId = insertedTxId
                    trace?.result = "IMPORTED"
                    IngestResult.Imported(insertedTxId, bodyHash)
                }
            }
        }
    }

    private suspend fun findCrossUnassignedDuplicate(
        extracted: ExtractedTransaction,
        incomingAccount: AccountEntity?,
        accountsById: Map<Long, AccountEntity>,
        trace: IngestionTraceBuilder?
    ): TransactionEntity? {
        val minTime = extracted.timestamp - CROSS_UNASSIGNED_WINDOW_MILLIS
        val maxTime = extracted.timestamp + CROSS_UNASSIGNED_WINDOW_MILLIS
        val candidates = db.transactionDao().findTransactionsByAmountInRange(
            amountPaise = extracted.amountPaise,
            minTime = minTime,
            maxTime = maxTime
        )
        if (candidates.isEmpty()) return null

        val incomingIsReal = isRealAccount(incomingAccount)
        val incomingHasFallbackMerchant = isFallbackMerchant(extracted.merchantRaw)
        val incomingRef = extracted.reference?.takeIf { it.isNotBlank() }

        for (cand in candidates) {
            val candAccount = cand.accountId?.let { accountsById[it] }
            val candIsReal = isRealAccount(candAccount)
            val candHasFallbackMerchant = isFallbackMerchant(cand.rawMerchant) || isFallbackMerchant(cand.friendlyVendorName)
            val candRef = cand.reference?.takeIf { it.isNotBlank() } ?: cand.upiRef?.takeIf { it.isNotBlank() }

            // 1. Same direction (skip explicit debit vs credit mismatch)
            val candDir = directionOf(cand.type)
            if (candDir != null && candDir != extracted.direction) {
                trace?.dedupCandidates?.add(toCandidateLog(cand, extracted.timestamp, "SKIP_OPPOSITE_DIRECTION"))
                continue
            }

            // 2. Conflicting non-null references = genuinely distinct transactions
            if (candRef != null && incomingRef != null && !candRef.equals(incomingRef, ignoreCase = true)) {
                trace?.dedupCandidates?.add(toCandidateLog(cand, extracted.timestamp, "SKIP_CONFLICTING_REF"))
                continue
            }

            // 3. Two distinct known real accounts = own-transfer, never a duplicate
            if (candIsReal && incomingIsReal && candAccount!!.id != incomingAccount!!.id) {
                trace?.dedupCandidates?.add(toCandidateLog(cand, extracted.timestamp, "SKIP_DISTINCT_REAL_ACCOUNTS"))
                continue
            }

            // 4. At least one side must be truncated (missing real account or using fallback merchant)
            val candIsTruncated = !candIsReal || candHasFallbackMerchant
            val incomingIsTruncated = extracted.accountLast4.isNullOrBlank() ||
                (incomingAccount != null && !incomingIsReal) ||
                incomingHasFallbackMerchant
            if (!candIsTruncated && !incomingIsTruncated) {
                trace?.dedupCandidates?.add(toCandidateLog(cand, extracted.timestamp, "SKIP_BOTH_COMPLETE"))
                continue
            }

            trace?.dedupCandidates?.add(toCandidateLog(cand, extracted.timestamp, "MATCH_CROSS_UNASSIGNED"))
            return cand
        }
        return null
    }

    private suspend fun enrichExistingTransaction(
        existingTx: TransactionEntity,
        extracted: ExtractedTransaction,
        rawMessage: RawMessage,
        bodyHash: String,
        resolvedAccount: AccountEntity?,
        vendorName: String?,
        accountsById: Map<Long, AccountEntity>,
        matchedBy: String,
        trace: IngestionTraceBuilder?,
        batchContext: IngestBatchContext? = null
    ): IngestResult.Enriched {
        val editedSet = TransactionRepository.parseEditedFields(existingTx.editedFields)

        val existingIsDebit = existingTx.type == TransactionType.EXPENSE || existingTx.type == TransactionType.ATM || existingTx.type == TransactionType.EMI || existingTx.type == TransactionType.CC_BILL_TRANSFER
        val existingIsCredit = existingTx.type == TransactionType.INCOME || existingTx.type == TransactionType.REFUND || existingTx.type == TransactionType.SPLIT_SETTLEMENT
        val extractedIsCredit = extracted.direction == Direction.CREDIT || extracted.type == TransactionType.INCOME
        val extractedIsDebit = extracted.direction == Direction.DEBIT || extracted.type == TransactionType.EXPENSE
        val isOppositeDirection = (existingIsDebit && extractedIsCredit) || (existingIsCredit && extractedIsDebit)

        val existingAccount = existingTx.accountId?.let { accountsById[it] }
        val existingIsRealAccount = isRealAccount(existingAccount)
        val incomingIsRealAccount = isRealAccount(resolvedAccount)
        val existingHasFallbackMerchant = isFallbackMerchant(existingTx.rawMerchant) || isFallbackMerchant(existingTx.friendlyVendorName)
        val incomingHasRealMerchant = !extracted.merchantRaw.isNullOrBlank() && !isFallbackMerchant(extracted.merchantRaw)

        val newType = if (isOppositeDirection && "type" !in editedSet) {
            extracted.type
        } else {
            existingTx.type
        }

        val shouldUpgradeVendor = incomingHasRealMerchant && (
            existingHasFallbackMerchant ||
                (isOppositeDirection && (existingTx.friendlyVendorName.isBlank() || existingTx.friendlyVendorName.contains("Debit") || existingTx.friendlyVendorName.contains("Credit") || existingTx.friendlyVendorName == "Merchant"))
            )
        val newVendor = if ("friendlyVendorName" !in editedSet && shouldUpgradeVendor) {
            vendorName ?: extracted.merchantRaw ?: existingTx.friendlyVendorName
        } else existingTx.friendlyVendorName

        val shouldUpgradeRawMerchant = incomingHasRealMerchant && (
            existingHasFallbackMerchant ||
                (isOppositeDirection && (existingTx.rawMerchant.isBlank() || existingTx.rawMerchant.contains("Debit") || existingTx.rawMerchant.contains("Credit") || existingTx.rawMerchant == "Merchant"))
            )
        val newMerchant = if ("rawMerchant" !in editedSet && shouldUpgradeRawMerchant) {
            extracted.merchantRaw ?: extracted.bankName ?: existingTx.rawMerchant
        } else existingTx.rawMerchant

        val newSharePaise = if (isOppositeDirection && "myActualSharePaise" !in editedSet) {
            extracted.amountPaise
        } else existingTx.myActualSharePaise

        val newRef = if ("reference" !in editedSet && existingTx.reference.isNullOrBlank() && !extracted.reference.isNullOrBlank()) {
            extracted.reference
        } else existingTx.reference
        val newUpi = if ("upiRef" !in editedSet && existingTx.upiRef.isNullOrBlank() && !extracted.reference.isNullOrBlank()) {
            extracted.reference
        } else existingTx.upiRef
        val newSms = if ("rawSms" !in editedSet && existingTx.rawSms.isNullOrBlank() && rawMessage.source == MessageSource.SMS) {
            rawMessage.body
        } else existingTx.rawSms
        val newDesc = if ("description" !in editedSet && rawMessage.source == MessageSource.EMAIL) {
            if (existingTx.description.isNullOrBlank()) "Email alert: ${rawMessage.sender}" else "${existingTx.description} | Email: ${rawMessage.sender}"
        } else existingTx.description

        val shouldUpgradeAccount = !existingIsRealAccount && incomingIsRealAccount
        val newAccountId = if ("accountId" !in editedSet && shouldUpgradeAccount) {
            resolvedAccount!!.id
        } else existingTx.accountId

        val shouldUpgradePaymentMode = incomingIsRealAccount && (
            !existingIsRealAccount ||
                existingTx.paymentMode == "Cash/Manual" ||
                existingTx.paymentMode.isBlank() ||
                existingTx.paymentMode.equals("Unassigned Account", ignoreCase = true)
            )
        val newPaymentMode = if ("paymentMode" !in editedSet && shouldUpgradePaymentMode) {
            resolvedAccount!!.displayName
        } else existingTx.paymentMode

        val shouldUpgradeTimestamp = !existingIsRealAccount && incomingIsRealAccount && incomingHasRealMerchant
        val newTimestamp = if ("timestamp" !in editedSet && shouldUpgradeTimestamp) {
            extracted.timestamp
        } else existingTx.timestamp

        val newHash = existingTx.rawMessageHash ?: bodyHash

        val enriched = existingTx.copy(
            type = newType,
            friendlyVendorName = newVendor,
            rawMerchant = newMerchant,
            myActualSharePaise = newSharePaise,
            reference = newRef,
            upiRef = newUpi,
            rawSms = newSms,
            description = newDesc,
            accountId = newAccountId,
            paymentMode = newPaymentMode,
            timestamp = newTimestamp,
            rawMessageHash = newHash
        )
        db.transactionDao().updateTransaction(enriched)

        if (isOppositeDirection && newType == TransactionType.INCOME) {
            handleIncomeSettlement(existingTx.id, enriched, batchContext)
        }

        if (extracted.balancePaise != null && resolvedAccount != null) {
            val autoUse = appPreferences?.isAutoUseBankBalancesSync() ?: false
            if (autoUse && extracted.timestamp >= resolvedAccount.balanceAsOf) {
                db.accountDao().updateBalance(resolvedAccount.id, extracted.balancePaise, extracted.timestamp, BalanceSource.AUTO)
            }
        }

        db.processedMessageDao().insertProcessed(
            ProcessedMessageEntity(
                bodyHash = bodyHash,
                source = rawMessage.source.name,
                sourceId = rawMessage.sourceId,
                outcome = "DUPLICATE_ENRICHED",
                processedAt = System.currentTimeMillis()
            )
        )

        val didUpgrade = newAccountId != existingTx.accountId ||
            newPaymentMode != existingTx.paymentMode ||
            newMerchant != existingTx.rawMerchant ||
            newVendor != existingTx.friendlyVendorName
        trace?.dedupMatchedBy = matchedBy
        trace?.dedupAction = if (didUpgrade && matchedBy == "CROSS_UNASSIGNED_AMOUNT_TIME") "UPGRADE_TRUNCATED" else "ENRICH_EXISTING"
        trace?.transactionId = existingTx.id
        trace?.result = "ENRICHED"

        return IngestResult.Enriched(existingTx.id, bodyHash)
    }

    private fun toCandidateLog(
        cand: TransactionEntity,
        incomingTimestamp: Long,
        decision: String
    ): DedupCandidateLog = DedupCandidateLog(
        txId = cand.id,
        accountId = cand.accountId,
        amountPaise = cand.amountPaise,
        timestamp = cand.timestamp,
        diffSeconds = abs(incomingTimestamp - cand.timestamp) / 1000L,
        type = cand.type.name,
        merchant = cand.friendlyVendorName.ifBlank { cand.rawMerchant },
        ref = cand.reference ?: cand.upiRef,
        matchDecision = decision
    )

    private suspend fun resolveAccountForBalance(update: BalanceUpdate, accounts: List<AccountEntity>): AccountEntity? {
        val last4 = update.accountLast4?.trim()
        val bankName = update.bankName?.trim()

        if (!last4.isNullOrBlank()) {
            val matchedByLast4 = accounts.find { it.last4.endsWith(last4) }
            if (matchedByLast4 != null) return matchedByLast4
        }
        if (!bankName.isNullOrBlank()) {
            val matchedByName = accounts.find { it.bankName.equals(bankName, ignoreCase = true) || it.bankKey.equals(bankName, ignoreCase = true) }
            if (matchedByName != null) return matchedByName
        }
        return null
    }

    private suspend fun handleIncomeSettlement(
        txId: Long,
        tx: TransactionEntity,
        batchContext: IngestBatchContext? = null
    ) {
        val persons = batchContext?.persons ?: db.personDao().getAllPersonsList()
        if (persons.isEmpty()) return
        val balancesByPerson = batchContext?.netPendingBalancesByPerson
            ?: db.splitItemDao().getAllNetPendingBalancesSync().associate { it.personId to it.netPendingPaise }
        val senderClean = tx.rawMerchant.trim()
        var handledExact = false

        for (person in persons) {
            val pending = balancesByPerson[person.id] ?: 0L
            if (pending <= 0L) continue

            val aliases = person.exactSmsAliases.split(",")
                .map { it.trim().lowercase(Locale.US) }
                .filter { it.isNotEmpty() }

            if (aliases.any { it.equals(senderClean, ignoreCase = true) }) {
                if (repository != null) {
                    repository.settleAmountForPersonPaise(person.id, tx.amountPaise)
                } else {
                    settleSplitsFifoDirectly(person.id, tx.amountPaise)
                }
                db.transactionDao().updateTransaction(
                    tx.copy(
                        id = txId,
                        type = TransactionType.SPLIT_SETTLEMENT,
                        friendlyVendorName = "Settlement from ${person.name}",
                        isIncoming = true
                    )
                )
                if (batchContext != null) {
                    val owedByMe = batchContext.unsettledOwedByMeSplitsByPerson[person.id]
                        ?.sumOf { it.amountOwedPaise - it.amountPaidSoFarPaise }
                        ?: 0L
                    val owedToMe = (pending + owedByMe).coerceAtLeast(0L)
                    val settled = minOf(tx.amountPaise, owedToMe)
                    val updatedBalances = balancesByPerson.toMutableMap()
                    updatedBalances[person.id] = pending - settled
                    batchContext.netPendingBalancesByPerson = updatedBalances
                }
                handledExact = true
                break
            }
        }

        if (!handledExact) {
            for (person in persons) {
                val pending = balancesByPerson[person.id] ?: 0L
                if (pending <= 0L) continue

                val firstName = person.name.split(" ").firstOrNull()?.trim()?.lowercase(Locale.US) ?: ""
                val lowerSender = senderClean.lowercase(Locale.US)
                val aliases = person.exactSmsAliases.split(",")
                    .map { it.trim().lowercase(Locale.US) }
                    .filter { it.isNotEmpty() }

                val isFuzzy = (firstName.length >= 3 && lowerSender.contains(firstName)) ||
                        aliases.any { alias -> alias.length >= 3 && (lowerSender.contains(alias) || alias.contains(lowerSender)) }

                if (isFuzzy) {
                    db.pendingSettlementSuggestionDao().insertSuggestion(
                        PendingSettlementSuggestionEntity(
                            transactionId = txId,
                            suggestedPersonId = person.id,
                            detectedSenderName = senderClean,
                            amountPaise = tx.amountPaise,
                            status = SettlementSuggestionStatus.PENDING,
                            direction = SplitDirection.OWED_TO_ME
                        )
                    )
                    break
                }
            }
        }
    }

    private suspend fun settleSplitsFifoDirectly(personId: Long, amountToSettlePaise: Long) {
        val unsettledRows = db.splitItemDao().getUnsettledSplitsForPersonSync(personId)
        var remaining = amountToSettlePaise
        for (row in unsettledRows) {
            if (remaining <= 0L) break
            val rowRemaining = row.amountOwedPaise - row.amountPaidSoFarPaise
            if (remaining < rowRemaining) {
                db.splitItemDao().updateSplitItem(
                    row.copy(amountPaidSoFarPaise = row.amountPaidSoFarPaise + remaining, isSettled = false)
                )
                remaining = 0L
            } else {
                db.splitItemDao().updateSplitItem(
                    row.copy(amountPaidSoFarPaise = row.amountOwedPaise, isSettled = true)
                )
                remaining -= rowRemaining
            }
        }
    }

    private suspend fun handleOutgoingRepaymentSuggestion(
        txId: Long,
        tx: TransactionEntity,
        batchContext: IngestBatchContext? = null
    ) {
        val counterpartyClean = tx.rawMerchant.trim()
        val lowerCounterparty = counterpartyClean.lowercase(Locale.US)
        if (counterpartyClean.isEmpty()) return

        val persons = batchContext?.persons ?: db.personDao().getAllPersonsList()
        if (persons.isEmpty()) return

        val owedByMeSplitsByPerson = batchContext?.unsettledOwedByMeSplitsByPerson
            ?: db.splitItemDao().getAllUnsettledSplitsSync()
                .filter { it.direction == SplitDirection.OWED_BY_ME }
                .groupBy { it.personId }

        for (person in persons) {
            val unsettledSplits = owedByMeSplitsByPerson[person.id].orEmpty()
            val pendingOwedByMe = unsettledSplits.sumOf { it.amountOwedPaise - it.amountPaidSoFarPaise }
            if (pendingOwedByMe <= 0L) continue

            val aliases = person.exactSmsAliases.split(",")
                .map { it.trim().lowercase(Locale.US) }
                .filter { it.isNotEmpty() }
            val name = person.name.trim().lowercase(Locale.US)
            val firstName = person.name.split(" ").firstOrNull()?.trim()?.lowercase(Locale.US) ?: ""

            val matches = aliases.any { alias -> alias.length >= 3 && (lowerCounterparty.contains(alias) || alias.contains(lowerCounterparty)) } ||
                    (name.length >= 3 && (lowerCounterparty.contains(name) || name.contains(lowerCounterparty))) ||
                    (firstName.length >= 3 && lowerCounterparty.contains(firstName))

            if (matches) {
                db.pendingSettlementSuggestionDao().insertSuggestion(
                    PendingSettlementSuggestionEntity(
                        transactionId = txId,
                        suggestedPersonId = person.id,
                        detectedSenderName = counterpartyClean,
                        amountPaise = tx.amountPaise,
                        status = SettlementSuggestionStatus.PENDING,
                        direction = SplitDirection.OWED_BY_ME
                    )
                )
                break
            }
        }
    }
}
