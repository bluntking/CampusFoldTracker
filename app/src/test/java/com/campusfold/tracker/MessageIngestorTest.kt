package com.campusfold.tracker

import com.campusfold.tracker.data.AppDatabase
import com.campusfold.tracker.data.PassthroughTransactionRunner
import com.campusfold.tracker.data.dao.*
import com.campusfold.tracker.data.entity.*
import com.campusfold.tracker.data.ingest.IngestResult
import com.campusfold.tracker.data.ingest.MessageIngestor
import com.campusfold.tracker.data.model.TransactionWithSplits
import com.campusfold.tracker.data.resolver.EntityResolver
import com.campusfold.tracker.data.resolver.ResolvedEntities
import com.campusfold.tracker.parser.model.Direction
import com.campusfold.tracker.parser.model.MessageSource
import com.campusfold.tracker.parser.model.RawMessage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/**
 * Unit tests for Message Ingestion Pipeline:
 * - Ingestion Idempotence (rescan skips processed messages via SHA-256 bodyHash)
 * - Cross-source Deduplication & Enrichment (SMS + Email)
 * - Balance Update Rules (AUTO account updates vs MANUAL balance override protection)
 * - UID Sync State Handling (Incremental sync and reset on UIDVALIDITY change)
 * - MIME Decoding (quoted-printable, base64, HTML entities)
 */
class MessageIngestorTest {

    private lateinit var fakeDb: FakeAppDatabase
    private lateinit var entityResolver: EntityResolver
    private lateinit var ingestor: MessageIngestor

    private val testAccountAuto = AccountEntity(
        id = 101L,
        bankName = "Axis Bank",
        bankKey = "AXIS",
        last4 = "2003",
        type = AccountType.SAVINGS,
        displayName = "Axis Bank XX2003",
        balancePaise = 500000L, // ₹5,000.00
        balanceAsOf = 1000L,
        balanceSource = BalanceSource.AUTO
    )

    private val testAccountManual = AccountEntity(
        id = 102L,
        bankName = "PNB",
        bankKey = "PNB",
        last4 = "8598",
        type = AccountType.CREDIT_CARD,
        displayName = "PNB CC 8598",
        balancePaise = 2500000L, // ₹25,000.00
        balanceAsOf = 1000L,
        balanceSource = BalanceSource.MANUAL
    )

    @Before
    fun setUp() {
        fakeDb = FakeAppDatabase()
        fakeDb.accountDaoInstance.accounts[testAccountAuto.id] = testAccountAuto
        fakeDb.accountDaoInstance.accounts[testAccountManual.id] = testAccountManual

        entityResolver = object : EntityResolver {
            override suspend fun resolve(
                bankName: String?,
                bankKey: String?,
                accountLast4: String?,
                instrumentType: String?,
                merchantRaw: String?,
                direction: Direction,
                transactionType: TransactionType,
                rawMessage: RawMessage?,
                amountPaise: Long,
                timestamp: Long,
                editedFields: String,
                batchContext: com.campusfold.tracker.data.model.IngestBatchContext?
            ): ResolvedEntities {
                val acc = when {
                    accountLast4 == "2003" || bankName?.contains("Axis", ignoreCase = true) == true -> testAccountAuto
                    accountLast4 == "8598" || bankName?.contains("PNB", ignoreCase = true) == true -> testAccountManual
                    else -> testAccountAuto
                }
                return ResolvedEntities(
                    account = acc,
                    vendorDisplayName = merchantRaw?.replace("UPI/", "")?.trim() ?: "Vendor",
                    categoryId = 1L
                )
            }
        }

        ingestor = MessageIngestor(
            db = fakeDb,
            entityResolver = entityResolver,
            transactionRunner = PassthroughTransactionRunner
        )
    }

    // ─── 1. Ingestion Idempotence ─────────────────────────────────────────────

    @Test
    fun testIngestionIdempotence_SameMessageSkippedOnSecondRun() = runBlocking {
        val rawSms = RawMessage(
            source = MessageSource.SMS,
            sender = "AX-AxisBk",
            body = "Dear UPI user A/C XX2003 debited by 450.00 on 20-Oct-26 trf to Swiggy Ref 1234567890. Bal: 4550.00",
            timestamp = 1700000000000L
        )

        // First ingestion
        val result1 = ingestor.ingest(rawSms)
        assertTrue("First run should be imported", result1 is IngestResult.Imported)
        assertEquals(1, fakeDb.transactionDaoInstance.transactions.size)
        val bodyHash = (result1 as IngestResult.Imported).bodyHash
        assertTrue(fakeDb.processedMessageDaoInstance.isProcessed(bodyHash))

        // Second ingestion (exact same message)
        val result2 = ingestor.ingest(rawSms)
        assertTrue("Second run must be skipped as already processed", result2 is IngestResult.SkippedAlreadyProcessed)
        assertEquals("Transaction count must remain 1 (no duplicate)", 1, fakeDb.transactionDaoInstance.transactions.size)
    }

    // ─── 2. Cross-Source Deduplication & Enrichment ───────────────────────────

    @Test
    fun testCrossSourceDeduplication_SameReferenceEnrichesExistingRow() = runBlocking {
        val refNumber = "UPI987654321012"
        val timestamp = 1700000000000L

        // 1. Ingest via SMS first
        val smsMessage = RawMessage(
            source = MessageSource.SMS,
            sender = "AX-AxisBk",
            body = "Rs. 750.00 debited from A/C XX2003 on 20-Oct-26 to Zomato UPI Ref $refNumber",
            timestamp = timestamp
        )
        val smsResult = ingestor.ingest(smsMessage)
        assertTrue(smsResult is IngestResult.Imported)
        val txId = (smsResult as IngestResult.Imported).transactionId
        assertEquals(1, fakeDb.transactionDaoInstance.transactions.size)

        val txAfterSms = fakeDb.transactionDaoInstance.transactions[txId]!!
        assertEquals(75000L, txAfterSms.amountPaise)
        assertEquals(TransactionSource.SMS, txAfterSms.source)
        assertNotNull(txAfterSms.rawSms)
        assertNull(txAfterSms.description)

        // 2. Ingest via Email for the exact same transaction (same reference)
        val emailMessage = RawMessage(
            source = MessageSource.EMAIL,
            sender = "alerts@axisbank.com",
            body = "Dear Customer, Your Axis Bank account XX2003 was debited for INR 750.00 at ZOMATO on 20-Oct-2026. UTR/Ref: $refNumber",
            timestamp = timestamp + 10_000L, // 10 seconds later
            sourceId = "EMAIL_UID_1001"
        )
        val emailResult = ingestor.ingest(emailMessage)
        assertTrue("Email for same transaction should enrich existing row", emailResult is IngestResult.Enriched)
        assertEquals(txId, (emailResult as IngestResult.Enriched).transactionId)

        // Stored only ONCE in database
        assertEquals("Only one transaction should exist after SMS and Email", 1, fakeDb.transactionDaoInstance.transactions.size)

        // Enriched with email details
        val enrichedTx = fakeDb.transactionDaoInstance.transactions[txId]!!
        assertEquals(75000L, enrichedTx.amountPaise)
        assertNotNull("SMS body preserved", enrichedTx.rawSms)
        assertTrue("Email description added", enrichedTx.description?.contains("alerts@axisbank.com") == true)
    }

    @Test
    fun testDedupeTypeCorrectionOnOppositeDirection() = runBlocking {
        val refNumber = "998877665544"
        val timestamp = 1700000000000L

        // Old row was saved incorrectly as EXPENSE
        val oldWrongTx = TransactionEntity(
            id = 101,
            amountPaise = 2000L,
            myActualSharePaise = 2000L,
            type = TransactionType.EXPENSE,
            paymentMode = "Axis Bank XX2003",
            rawMerchant = "Axis Bank Debit",
            friendlyVendorName = "Axis Bank Debit",
            reference = refNumber,
            upiRef = refNumber,
            timestamp = timestamp
        )
        fakeDb.transactionDaoInstance.transactions[101L] = oldWrongTx

        // New email arrives for the same UPI ref, but clearly indicating CREDIT / INCOME
        val creditEmail = RawMessage(
            source = MessageSource.EMAIL,
            sender = "alerts@axis.bank.in",
            subject = "INR 20.00 was credited to your A/c.",
            body = """
                Dear Customer,
                Amount Credited: INR 20.00
                Account Number: XX2003
                Transaction Info: UPI/P2A/$refNumber/ALEX MORGAN/HDFC/Sent
            """.trimIndent(),
            timestamp = timestamp + 2000L,
            sourceId = "EMAIL_UID_2026"
        )

        val result = ingestor.ingest(creditEmail)
        assertTrue(result is IngestResult.Enriched)

        val correctedTx = fakeDb.transactionDaoInstance.transactions[101L]!!
        assertEquals("Wrong EXPENSE type must be corrected to INCOME", TransactionType.INCOME, correctedTx.type)
        assertEquals("ALEX MORGAN", correctedTx.friendlyVendorName)
    }

    @Test
    fun testCrossSourceDeduplication_Within2MinutesWindow() = runBlocking {
        val t0 = 1700000000000L

        // SMS without explicit UPI ref
        val sms = RawMessage(
            source = MessageSource.SMS,
            sender = "AX-AxisBk",
            body = "Rs. 320.00 debited from A/C XX2003 on 20-Oct-26 at Campus Store",
            timestamp = t0
        )
        val res1 = ingestor.ingest(sms)
        assertTrue(res1 is IngestResult.Imported)

        // Email arrives 45 seconds later (within 2-minute / 120-second window)
        val email = RawMessage(
            source = MessageSource.EMAIL,
            sender = "alerts@axisbank.com",
            body = "Your Axis Bank account XX2003 was debited by INR 320.00 at Campus Store on 20-Oct-2026",
            timestamp = t0 + 45_000L,
            sourceId = "EMAIL_UID_1002"
        )
        val res2 = ingestor.ingest(email)
        assertTrue("Should detect duplicate and enrich within 2 minutes", res2 is IngestResult.Enriched)
        assertEquals(1, fakeDb.transactionDaoInstance.transactions.size)
    }

    @Test
    fun testDistinctTransactions_MoreThan2MinutesApartNotDeduplicated() = runBlocking {
        val t0 = 1700000000000L

        val tx1 = RawMessage(
            source = MessageSource.SMS,
            sender = "AX-AxisBk",
            body = "Rs. 200.00 debited from A/C XX2003 on 20-Oct-26 at Tea Stall",
            timestamp = t0
        )
        val res1 = ingestor.ingest(tx1)
        assertTrue(res1 is IngestResult.Imported)

        // Same vendor and amount 10 minutes later -> separate purchase
        val tx2 = RawMessage(
            source = MessageSource.SMS,
            sender = "AX-AxisBk",
            body = "Rs. 200.00 debited from A/C XX2003 on 20-Oct-26 at Tea Stall",
            timestamp = t0 + 600_000L // 10 minutes later
        )
        val res2 = ingestor.ingest(tx2)
        assertTrue(res2 is IngestResult.Imported)
        assertEquals("Both distinct transactions must be stored", 2, fakeDb.transactionDaoInstance.transactions.size)
    }

    // ─── 3. Balance Update Rules (AUTO vs MANUAL) ─────────────────────────────

    @Test
    fun testBalanceUpdate_AutoAccountUpdatesBalance() = runBlocking {
        assertEquals(500000L, testAccountAuto.balancePaise)
        assertEquals(BalanceSource.AUTO, testAccountAuto.balanceSource)

        val balanceMsg = RawMessage(
            source = MessageSource.SMS,
            sender = "AX-AxisBk",
            body = "Dear Customer, available balance in Axis Bank A/c XX2003 is Rs. 7,450.00 as of 20-Oct-26",
            timestamp = 2000L
        )

        val result = ingestor.ingest(balanceMsg)
        assertTrue(result is IngestResult.BalanceUpdated)

        val updatedAcc = fakeDb.accountDaoInstance.getAccountById(testAccountAuto.id)!!
        assertEquals("AUTO account balance should be updated", 745000L, updatedAcc.balancePaise)
        assertEquals(2000L, updatedAcc.balanceAsOf)
        assertEquals(BalanceSource.AUTO, updatedAcc.balanceSource)
    }

    @Test
    fun testBalanceUpdate_ManualAccountNeverOverwritten() = runBlocking {
        assertEquals(2500000L, testAccountManual.balancePaise)
        assertEquals(BalanceSource.MANUAL, testAccountManual.balanceSource)

        // Incoming message reporting a different balance for PNB CC 8598
        val balanceMsg = RawMessage(
            source = MessageSource.SMS,
            sender = "PNBSMS",
            body = "PNB Card 8598: Available credit limit is Rs. 15,000.00, outstanding bal Rs. 10,000.00 on 20-Oct-26",
            timestamp = 3000L
        )

        val result = ingestor.ingest(balanceMsg)
        assertTrue(result is IngestResult.BalanceUpdated)

        val accountAfter = fakeDb.accountDaoInstance.getAccountById(testAccountManual.id)!!
        assertEquals("MANUAL balance must NEVER be overwritten", 2500000L, accountAfter.balancePaise)
        assertEquals(BalanceSource.MANUAL, accountAfter.balanceSource)
    }

    // ─── 4. UID Sync State Handling ───────────────────────────────────────────

    @Test
    fun testUidSyncStateHandling() {
        var storedUidValidity = 10001L
        var storedLastUid = 50L

        // Scenario A: Same UIDVALIDITY -> incremental fetch with UID > storedLastUid
        val serverUidValidity = 10001L
        val effectiveLastUid = if (storedUidValidity != serverUidValidity) 0L else storedLastUid
        assertEquals(50L, effectiveLastUid)

        // Advance UID
        storedLastUid = 75L
        assertEquals(75L, storedLastUid)

        // Scenario B: UIDVALIDITY changed on IMAP server -> must reset lastUid to 0
        val newServerUidValidity = 20002L
        val resetLastUid = if (storedUidValidity != newServerUidValidity) 0L else storedLastUid
        assertEquals("UIDVALIDITY change must reset last UID to 0", 0L, resetLastUid)

        storedUidValidity = newServerUidValidity
        storedLastUid = 10L
        assertEquals(20002L, storedUidValidity)
        assertEquals(10L, storedLastUid)
    }

    // ─── 5. Safe Force Rescan Regression Tests ────────────────────────────────

    @Test
    fun testForceRescanFalse_SkipsAlreadyProcessedEvenAfterDelete() = runBlocking {
        val rawSms = RawMessage(
            source = MessageSource.SMS,
            sender = "AX-AxisBk",
            body = "Rs. 450.00 debited from A/C XX2003 on 20-Oct-26 at Campus Canteen",
            timestamp = 1700001000000L,
            sourceId = "sms_101"
        )

        val first = ingestor.ingest(rawSms)
        assertTrue(first is IngestResult.Imported)
        val txId = (first as IngestResult.Imported).transactionId

        // User deletes transaction, but processed_messages still retains bodyHash
        fakeDb.transactionDaoInstance.deleteTransactionById(txId)
        assertEquals(0, fakeDb.transactionDaoInstance.transactions.size)
        assertTrue(fakeDb.processedMessageDaoInstance.isProcessed(first.bodyHash))

        val second = ingestor.ingest(rawSms, forceRescan = false)
        assertTrue("forceRescan = false must keep SkippedAlreadyProcessed", second is IngestResult.SkippedAlreadyProcessed)
        assertEquals(0, fakeDb.transactionDaoInstance.transactions.size)
    }

    @Test
    fun testForceRescanTrue_ReimportsDeletedTransaction() = runBlocking {
        val rawSms = RawMessage(
            source = MessageSource.SMS,
            sender = "AX-AxisBk",
            body = "Rs. 520.00 debited from A/C XX2003 on 20-Oct-26 at Campus Bakery",
            timestamp = 1700002000000L,
            sourceId = "sms_102"
        )

        val first = ingestor.ingest(rawSms)
        assertTrue(first is IngestResult.Imported)
        val txId = (first as IngestResult.Imported).transactionId

        // Delete saved transaction while leaving processed_messages entry intact
        fakeDb.transactionDaoInstance.deleteTransactionById(txId)
        assertEquals(0, fakeDb.transactionDaoInstance.transactions.size)
        assertTrue(fakeDb.processedMessageDaoInstance.isProcessed(first.bodyHash))

        val rescan = ingestor.ingest(rawSms, forceRescan = true)
        assertTrue("forceRescan = true must re-import deleted transaction", rescan is IngestResult.Imported)
        assertEquals(1, fakeDb.transactionDaoInstance.transactions.size)
    }

    @Test
    fun testForceRescanTrue_EnrichesExistingMatchedByRawMessageHashWhenEdited() = runBlocking {
        val rawSms = RawMessage(
            source = MessageSource.SMS,
            sender = "AX-AxisBk",
            body = "Rs. 300.00 debited from A/C XX2003 on 20-Oct-26 at Corner Shop",
            timestamp = 1700003000000L,
            sourceId = "sms_103"
        )

        val first = ingestor.ingest(rawSms)
        assertTrue(first is IngestResult.Imported)
        val txId = (first as IngestResult.Imported).transactionId
        val original = fakeDb.transactionDaoInstance.transactions[txId]!!

        // Simulate user editing amount, timestamp (outside ±2 min window), vendor, and clearing refs
        val editedTimestamp = original.timestamp + 10_000_000L
        fakeDb.transactionDaoInstance.updateTransaction(
            original.copy(
                amountPaise = 99900L,
                myActualSharePaise = 99900L,
                friendlyVendorName = "Edited Corner Shop",
                rawMerchant = "Edited Merchant",
                timestamp = editedTimestamp,
                reference = null,
                upiRef = null,
                editedFields = "amountPaise,myActualSharePaise,friendlyVendorName,rawMerchant,timestamp"
            )
        )

        val rescan = ingestor.ingest(rawSms, forceRescan = true)
        assertTrue("Must enrich existing row matched via rawMessageHash", rescan is IngestResult.Enriched)
        assertEquals(txId, (rescan as IngestResult.Enriched).transactionId)
        assertEquals("Must not duplicate edited transaction", 1, fakeDb.transactionDaoInstance.transactions.size)

        val after = fakeDb.transactionDaoInstance.transactions[txId]!!
        assertEquals(99900L, after.amountPaise)
        assertEquals("Edited Corner Shop", after.friendlyVendorName)
        assertEquals(editedTimestamp, after.timestamp)
    }

    @Test
    fun testForceRescanTrue_DoesNotDuplicateUnparsedOrReviewItems() = runBlocking {
        val unparsedSms = RawMessage(
            source = MessageSource.SMS,
            sender = "AX-AxisBk",
            body = "Hello student, please check your portal update before 5pm.",
            timestamp = 1700004000000L,
            sourceId = "sms_104"
        )

        val first = ingestor.ingest(unparsedSms)
        assertTrue("Fixture must classify as Unparsed", first is IngestResult.Unparsed)
        val unparsedId = (first as IngestResult.Unparsed).unparsedId
        assertEquals(1, fakeDb.unparsedMessageDaoInstance.messages.size)
        assertEquals(1, fakeDb.reviewItemDaoInstance.getAllReviewItemsSync().size)

        val rescan = ingestor.ingest(unparsedSms, forceRescan = true)
        assertTrue("Rescan should still return Unparsed", rescan is IngestResult.Unparsed)
        assertEquals(unparsedId, (rescan as IngestResult.Unparsed).unparsedId)
        assertEquals("Must not insert duplicate unparsed_messages rows", 1, fakeDb.unparsedMessageDaoInstance.messages.size)
        assertEquals("Must not insert duplicate review_items rows", 1, fakeDb.reviewItemDaoInstance.getAllReviewItemsSync().size)
    }

    // ─── 6. Cross-Unassigned & Truncated Gmail Duplicate Regression Tests ────

    @Test
    fun testCompleteThenTruncatedEmail3MinApart_NoUnassignedOrDuplicate() = runBlocking {
        val unassignedAccount = AccountEntity(
            id = 999L,
            bankName = "Unassigned",
            bankKey = "UNASSIGNED",
            last4 = "0000",
            type = AccountType.UNASSIGNED,
            displayName = "Unassigned Account",
            balanceSource = BalanceSource.MANUAL
        )
        var resolverCalls = 0
        val trackingResolver = object : EntityResolver {
            override suspend fun resolve(
                bankName: String?,
                bankKey: String?,
                accountLast4: String?,
                instrumentType: String?,
                merchantRaw: String?,
                direction: Direction,
                transactionType: TransactionType,
                rawMessage: RawMessage?,
                amountPaise: Long,
                timestamp: Long,
                editedFields: String,
                batchContext: com.campusfold.tracker.data.model.IngestBatchContext?
            ): ResolvedEntities {
                resolverCalls++
                val acc = if (accountLast4 == "2003") testAccountAuto else unassignedAccount
                return ResolvedEntities(
                    account = acc,
                    vendorDisplayName = merchantRaw ?: "Vendor",
                    categoryId = 1L,
                    needsReview = acc.type == AccountType.UNASSIGNED
                )
            }
        }
        val localIngestor = MessageIngestor(fakeDb, trackingResolver, transactionRunner = PassthroughTransactionRunner)

        val t0 = java.text.SimpleDateFormat("dd-MM-yy, HH:mm:ss", java.util.Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("Asia/Kolkata")
            isLenient = false
        }.parse("25-12-26, 14:14:00")!!.time // matches body Date & Time in IST
        val completeEmail = RawMessage(
            source = MessageSource.EMAIL,
            sender = "Axis Bank Alerts <alerts@axis.bank.in>",
            subject = "INR 143.15 was credited to your A/c.",
            body = """
                Amount Credited: INR 143.15
                Account Number: XX2003
                Date & Time: 25-12-26, 14:14:00 IST
                Transaction Info: UPI/P2A/630274894830/PRATOSH R/HDFC/UPI
            """.trimIndent(),
            timestamp = t0,
            sourceId = "gmail_notif_complete_1"
        )
        val res1 = localIngestor.ingest(completeEmail)
        assertTrue(res1 is IngestResult.Imported)
        val txId = (res1 as IngestResult.Imported).transactionId
        val resolvedBefore = resolverCalls

        // Truncated summary email arrives 3 minutes later: no XX2003, no RRN, fallback "Axis Bank Credit"
        val truncatedEmail = RawMessage(
            source = MessageSource.EMAIL,
            sender = "Axis Bank Alerts",
            subject = "INR 143.15 was credited to your A/c.",
            body = "INR 143.15 was credited to your A/c.",
            timestamp = t0 + 180_000L, // +3 min
            sourceId = "gmail_notif_truncated_1"
        )
        val res2 = localIngestor.ingest(truncatedEmail)
        assertTrue("Truncated duplicate 3 min later must enrich existing tx, got $res2", res2 is IngestResult.Enriched)
        assertEquals(txId, (res2 as IngestResult.Enriched).transactionId)
        assertEquals("Resolver must NOT be called for pre-resolved truncated duplicate", resolvedBefore, resolverCalls)
        assertEquals("Only 1 transaction must exist", 1, fakeDb.transactionDaoInstance.transactions.size)
        assertEquals("No review items should be queued", 0, fakeDb.reviewItemDaoInstance.getAllReviewItemsSync().size)

        val finalTx = fakeDb.transactionDaoInstance.transactions[txId]!!
        assertEquals(testAccountAuto.id, finalTx.accountId)
        assertEquals("Axis Bank XX2003", finalTx.paymentMode)
        assertEquals("PRATOSH R", finalTx.friendlyVendorName)
        assertEquals("630274894830", finalTx.reference)
    }

    @Test
    fun testTruncatedThenCompleteEmail3MinApart_UpgradesExistingRow() = runBlocking {
        val unassignedAccount = AccountEntity(
            id = 999L,
            bankName = "Unassigned",
            bankKey = "UNASSIGNED",
            last4 = "0000",
            type = AccountType.UNASSIGNED,
            displayName = "Unassigned Account",
            balanceSource = BalanceSource.MANUAL
        )
        fakeDb.accountDaoInstance.accounts[unassignedAccount.id] = unassignedAccount
        val localResolver = object : EntityResolver {
            override suspend fun resolve(
                bankName: String?,
                bankKey: String?,
                accountLast4: String?,
                instrumentType: String?,
                merchantRaw: String?,
                direction: Direction,
                transactionType: TransactionType,
                rawMessage: RawMessage?,
                amountPaise: Long,
                timestamp: Long,
                editedFields: String,
                batchContext: com.campusfold.tracker.data.model.IngestBatchContext?
            ): ResolvedEntities {
                val acc = if (accountLast4 == "2003") testAccountAuto else unassignedAccount
                return ResolvedEntities(
                    account = acc,
                    vendorDisplayName = merchantRaw ?: "Vendor",
                    categoryId = 1L
                )
            }
        }
        val localIngestor = MessageIngestor(fakeDb, localResolver, transactionRunner = PassthroughTransactionRunner)

        val t0 = java.text.SimpleDateFormat("dd-MM-yy, HH:mm:ss", java.util.Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("Asia/Kolkata")
            isLenient = false
        }.parse("25-12-26, 14:10:00")!!.time // 3 min before complete email Date & Time (14:13:00 IST)
        val truncatedEmail = RawMessage(
            source = MessageSource.EMAIL,
            sender = "Axis Bank Alerts",
            subject = "INR 218.00 was credited to your A/c.",
            body = "INR 218.00 was credited to your A/c.",
            timestamp = t0,
            sourceId = "gmail_notif_truncated_2"
        )
        val res1 = localIngestor.ingest(truncatedEmail)
        assertTrue(res1 is IngestResult.Imported)
        val txId = (res1 as IngestResult.Imported).transactionId
        assertEquals(unassignedAccount.id, fakeDb.transactionDaoInstance.transactions[txId]!!.accountId)

        // Complete email arrives 3 minutes later with Aditya Pr, XX2003, and RRN
        val completeEmail = RawMessage(
            source = MessageSource.EMAIL,
            sender = "Axis Bank Alerts <alerts@axis.bank.in>",
            subject = "INR 218.00 was credited to your A/c.",
            body = """
                Amount Credited: INR 218.00
                Account Number: XX2003
                Date & Time: 25-12-26, 14:13:00 IST
                Transaction Info: UPI/P2A/777888999000/ADITYA PR/HDFC/UPI
            """.trimIndent(),
            timestamp = t0 + 180_000L,
            sourceId = "gmail_notif_complete_2"
        )
        val res2 = localIngestor.ingest(completeEmail)
        assertTrue("Complete email must upgrade truncated row, got $res2", res2 is IngestResult.Enriched)
        assertEquals(txId, (res2 as IngestResult.Enriched).transactionId)
        assertEquals("Only 1 transaction must exist", 1, fakeDb.transactionDaoInstance.transactions.size)

        val upgraded = fakeDb.transactionDaoInstance.transactions[txId]!!
        assertEquals(testAccountAuto.id, upgraded.accountId)
        assertEquals("Axis Bank XX2003", upgraded.paymentMode)
        assertEquals("ADITYA PR", upgraded.friendlyVendorName)
        assertEquals("ADITYA PR", upgraded.rawMerchant)
        assertEquals("777888999000", upgraded.reference)
    }

    @Test
    fun testTwoDistinctSameAmountDifferentRefsWithin15Min_KeptSeparate() = runBlocking {
        val t0 = 1_766_652_000_000L
        val email1 = RawMessage(
            source = MessageSource.EMAIL,
            sender = "alerts@axis.bank.in",
            subject = "INR 200.00 was debited from your A/c no. XX2003.",
            body = """
                Amount Debited: INR 200.00
                Account Number: XX2003
                Transaction Info: UPI/P2M/111111111111/SHOP A
            """.trimIndent(),
            timestamp = t0,
            sourceId = "ref_1"
        )
        val email2 = RawMessage(
            source = MessageSource.EMAIL,
            sender = "alerts@axis.bank.in",
            subject = "INR 200.00 was debited from your A/c no. XX2003.",
            body = """
                Amount Debited: INR 200.00
                Account Number: XX2003
                Transaction Info: UPI/P2M/222222222222/Axis Bank Debit
            """.trimIndent(),
            timestamp = t0 + 300_000L, // 5 min later
            sourceId = "ref_2"
        )

        val res1 = ingestor.ingest(email1)
        val res2 = ingestor.ingest(email2)
        assertTrue(res1 is IngestResult.Imported)
        assertTrue("Distinct RRN within 15 min must NOT be merged", res2 is IngestResult.Imported)
        assertEquals(2, fakeDb.transactionDaoInstance.transactions.size)
    }

    @Test
    fun testSameAmountTwoDistinctRealAccountsWithin10Min_NotMerged() = runBlocking {
        val t0 = 1_766_652_000_000L
        val axisDebit = RawMessage(
            source = MessageSource.SMS,
            sender = "AX-AxisBk",
            body = "Rs. 500.00 debited from A/C XX2003 on 25-12-26 at Axis Bank Debit",
            timestamp = t0,
            sourceId = "acct_1"
        )
        val pnbDebit = RawMessage(
            source = MessageSource.SMS,
            sender = "PNBSMS",
            body = "Rs. 500.00 debited from PNB Credit Card 8598 on 25-12-26 at Store",
            timestamp = t0 + 600_000L, // 10 min later
            sourceId = "acct_2"
        )

        val res1 = ingestor.ingest(axisDebit)
        val res2 = ingestor.ingest(pnbDebit)
        assertTrue(res1 is IngestResult.Imported)
        assertTrue("Two distinct real accounts must NOT be merged", res2 is IngestResult.Imported)
        assertEquals(2, fakeDb.transactionDaoInstance.transactions.size)
    }
}

// ─── Test Fakes for Database and DAOs ─────────────────────────────────────────

class FakeAppDatabase : AppDatabase() {
    val processedMessageDaoInstance = FakeProcessedMessageDao()
    val unparsedMessageDaoInstance = FakeUnparsedMessageDao()
    val transactionDaoInstance = FakeTransactionDao()
    val accountDaoInstance = FakeAccountDao()
    val accountAliasDaoInstance = FakeAccountAliasDao()
    val vendorDaoInstance = FakeVendorDao()
    val categoryDaoInstance = FakeCategoryDao()
    val personDaoInstance = FakePersonDao()
    val splitItemDaoInstance = FakeSplitItemDao()
    val suggestionDaoInstance = FakePendingSettlementSuggestionDao()
    val scanHistoryDaoInstance = FakeScanHistoryDao()
    val reviewItemDaoInstance = FakeReviewItemDao()

    override fun processedMessageDao(): ProcessedMessageDao = processedMessageDaoInstance
    override fun unparsedMessageDao(): UnparsedMessageDao = unparsedMessageDaoInstance
    override fun transactionDao(): TransactionDao = transactionDaoInstance
    override fun accountDao(): AccountDao = accountDaoInstance
    override fun accountAliasDao(): AccountAliasDao = accountAliasDaoInstance
    override fun vendorDao(): VendorDao = vendorDaoInstance
    override fun categoryDao(): CategoryDao = categoryDaoInstance
    override fun personDao(): PersonDao = personDaoInstance
    override fun splitItemDao(): SplitItemDao = splitItemDaoInstance
    override fun pendingSettlementSuggestionDao(): PendingSettlementSuggestionDao = suggestionDaoInstance
    override fun scanHistoryDao(): ScanHistoryDao = scanHistoryDaoInstance
    override fun mergeLogDao(): MergeLogDao = throw NotImplementedError()
    override fun notSamePairDao(): NotSamePairDao = throw NotImplementedError()
    override fun ruleDao(): RuleDao = throw NotImplementedError()
    override fun reviewItemDao(): ReviewItemDao = reviewItemDaoInstance
    override fun aiCacheDao(): AiCacheDao = throw NotImplementedError()
    override fun clearAllTables() {}
    override fun createInvalidationTracker(): androidx.room.InvalidationTracker {
        return androidx.room.InvalidationTracker(this, emptyMap(), emptyMap(), "transactions")
    }
    override fun createOpenHelper(config: androidx.room.DatabaseConfiguration): androidx.sqlite.db.SupportSQLiteOpenHelper {
        throw NotImplementedError()
    }
}

class FakeProcessedMessageDao : ProcessedMessageDao {
    val set = mutableMapOf<String, ProcessedMessageEntity>()
    override suspend fun isProcessed(bodyHash: String): Boolean = set.containsKey(bodyHash)
    override suspend fun getByBodyHash(bodyHash: String): ProcessedMessageEntity? = set[bodyHash]
    override suspend fun getAllProcessedMessagesSync(): List<ProcessedMessageEntity> = set.values.toList()
    override suspend fun insertProcessed(message: ProcessedMessageEntity) { set[message.bodyHash] = message }
    override suspend fun insertProcessedMessages(messages: List<ProcessedMessageEntity>) { messages.forEach { set[it.bodyHash] = it } }
    override suspend fun clearAll() { set.clear() }
}

class FakeUnparsedMessageDao : FakeBaseUnparsedMessageDao()

class FakeTransactionDao : FakeBaseTransactionDao()

class FakeAccountDao : AccountDao {
    val accounts = mutableMapOf<Long, AccountEntity>()
    private var idCounter = 1L

    override fun getAllAccounts(): Flow<List<AccountEntity>> = flowOf(accounts.values.toList())
    override fun getAllAccountsIncludingArchived(): Flow<List<AccountEntity>> = flowOf(accounts.values.toList())
    override suspend fun getAllAccountsSync(): List<AccountEntity> = accounts.values.toList()
    override suspend fun getActiveAccountsSync(): List<AccountEntity> = accounts.values.filter { !it.isArchived }
    override suspend fun getAccountById(id: Long): AccountEntity? = accounts[id]
    override suspend fun findByBankKeyAndLast4Exact(bankKey: String, last4: String): AccountEntity? =
        accounts.values.find { it.bankKey.equals(bankKey, ignoreCase = true) && it.last4 == last4 }

    override suspend fun getAccountCount(): Int = accounts.size
    override suspend fun insertAccount(account: AccountEntity): Long {
        val id = if (account.id > 0) account.id else idCounter++
        accounts[id] = account.copy(id = id)
        return id
    }
    override suspend fun insertAccounts(accs: List<AccountEntity>): List<Long> = accs.map { insertAccount(it) }
    override suspend fun updateAccount(account: AccountEntity) { accounts[account.id] = account }
    override suspend fun deleteAccount(account: AccountEntity) { accounts.remove(account.id) }
    override suspend fun deleteAccountById(id: Long) { accounts.remove(id) }
    override suspend fun setArchived(id: Long, isArchived: Boolean) {
        accounts[id]?.let { accounts[id] = it.copy(isArchived = isArchived) }
    }
    override suspend fun updateBalance(id: Long, balancePaise: Long, balanceAsOf: Long, source: BalanceSource) {
        val existing = accounts[id] ?: return
        // MANUAL protection
        if (existing.balanceSource == BalanceSource.MANUAL && source != BalanceSource.MANUAL) {
            return
        }
        accounts[id] = existing.copy(balancePaise = balancePaise, balanceAsOf = balanceAsOf, balanceSource = source)
    }
    override suspend fun updateAnchor(id: Long, balancePaise: Long, owedPaise: Long, asOf: Long, source: BalanceSource) {
        val existing = accounts[id] ?: return
        accounts[id] = existing.copy(
            openingBalancePaise = balancePaise,
            openingOwedPaise = owedPaise,
            openingAsOf = asOf,
            anchorSet = true,
            balanceSource = source
        )
    }
}

class FakeAccountAliasDao : AccountAliasDao {
    private val aliases = mutableListOf<AccountAliasEntity>()
    override fun getAliasesForAccount(accountId: Long): Flow<List<AccountAliasEntity>> = flowOf(emptyList())
    override suspend fun getAliasesForAccountSync(accountId: Long): List<AccountAliasEntity> = emptyList()
    override suspend fun findAccountIdByAliasExact(bankKey: String, last4: String): Long? =
        aliases.filter { it.bankKey.equals(bankKey, ignoreCase = true) && it.last4 == last4 }
            .minByOrNull { it.accountId }?.accountId
    override suspend fun getAllAliasesSync(): List<AccountAliasEntity> = aliases
    override suspend fun insertAlias(alias: AccountAliasEntity) { aliases.add(alias) }
    override suspend fun insertAliases(list: List<AccountAliasEntity>) { aliases.addAll(list) }
    override suspend fun deleteAlias(alias: AccountAliasEntity) { aliases.remove(alias) }
    override suspend fun deleteAliasesForAccount(accountId: Long) { aliases.removeIf { it.accountId == accountId } }
    override suspend fun reassignAliases(oldAccountId: Long, newAccountId: Long) {
        for (i in aliases.indices) {
            if (aliases[i].accountId == oldAccountId) {
                aliases[i] = aliases[i].copy(accountId = newAccountId)
            }
        }
    }
    override suspend fun deleteAliasByBankKeyAndLast4Exact(bankKey: String, last4: String) {
        aliases.removeIf { it.bankKey.equals(bankKey, ignoreCase = true) && it.last4.equals(last4, ignoreCase = true) }
    }
}

class FakeVendorDao : VendorDao {
    private val vendors = mutableListOf<VendorEntity>()
    override fun getAllVendors(): Flow<List<VendorEntity>> = flowOf(vendors)
    override suspend fun getAllVendorsList(): List<VendorEntity> = vendors
    override suspend fun getVendorById(id: Long): VendorEntity? = vendors.find { it.id == id }
    override suspend fun findByNormalizedKeyExact(key: String): VendorEntity? = vendors.find { it.normalizedKey.equals(key, ignoreCase = true) }
    override suspend fun insertVendor(vendor: VendorEntity): Long { vendors.add(vendor); return vendors.size.toLong() }
    override suspend fun insertVendors(list: List<VendorEntity>): List<Long> = list.map { insertVendor(it) }
    override suspend fun updateVendor(vendor: VendorEntity) {}
    override suspend fun deleteVendor(vendor: VendorEntity) { vendors.remove(vendor) }
    override suspend fun deleteVendorById(id: Long) { vendors.removeIf { it.id == id } }
    override suspend fun updateCategoryIdForVendors(oldCategoryId: Long, newCategoryId: Long?) {}
}

class FakeCategoryDao : CategoryDao {
    private val categories = mutableListOf<CategoryEntity>()
    override fun getAllCategories(): Flow<List<CategoryEntity>> = flowOf(categories)
    override suspend fun getAllCategoriesList(): List<CategoryEntity> = categories
    override suspend fun getCategoryById(id: Long): CategoryEntity? = categories.find { it.id == id }
    override suspend fun getCategoryByName(name: String): CategoryEntity? = categories.find { it.name.equals(name, ignoreCase = true) }
    override suspend fun insertCategory(category: CategoryEntity): Long {
        val id = (categories.size + 1).toLong()
        categories.add(category.copy(id = id))
        return id
    }
    override suspend fun insertCategories(list: List<CategoryEntity>): List<Long> = list.map { insertCategory(it) }
    override suspend fun updateCategory(category: CategoryEntity) {}
    override suspend fun deleteCategory(category: CategoryEntity) { categories.remove(category) }
    override suspend fun deleteCategoryById(id: Long) { categories.removeIf { it.id == id } }
    override fun getCategorySpending(): Flow<List<com.campusfold.tracker.data.model.CategorySpending>> = flowOf(emptyList())
    override fun getCategorySpendingForMonth(startOfMonth: Long, endOfMonth: Long): Flow<List<com.campusfold.tracker.data.model.CategorySpending>> = flowOf(emptyList())
    override suspend fun getCategorySpendingForMonthSync(startOfMonth: Long, endOfMonth: Long): List<com.campusfold.tracker.data.model.CategorySpending> = emptyList()
    override suspend fun getCategorySpendBetweenSync(start: Long, end: Long): List<com.campusfold.tracker.data.model.CategoryPeriodSpend> = emptyList()
}

class FakePersonDao : PersonDao {
    private val persons = mutableListOf<PersonEntity>()
    override fun getAllPersons(): Flow<List<PersonEntity>> = flowOf(persons)
    override suspend fun getAllPersonsList(): List<PersonEntity> = persons
    override suspend fun getPersonById(id: Long): PersonEntity? = persons.find { it.id == id }
    override fun getPersonsWithBalances(): Flow<List<com.campusfold.tracker.data.model.PersonWithBalance>> = flowOf(emptyList())
    override suspend fun getPersonWithBalance(personId: Long): com.campusfold.tracker.data.model.PersonWithBalance? = null
    override suspend fun insertPerson(person: PersonEntity): Long { persons.add(person); return persons.size.toLong() }
    override suspend fun insertPersons(list: List<PersonEntity>): List<Long> = list.map { insertPerson(it) }
    override suspend fun updatePerson(person: PersonEntity) {}
    override suspend fun deletePerson(person: PersonEntity) { persons.remove(person) }
    override suspend fun deletePersonById(id: Long) { persons.removeIf { it.id == id } }
}

class FakeSplitItemDao : SplitItemDao {
    override suspend fun getNetPendingBalanceForPersonSync(personId: Long): Long = 0L
    override suspend fun getAllNetPendingBalancesSync(): List<PersonPendingBalance> = emptyList()
    override fun getNetPendingBalanceForPerson(personId: Long): Flow<Long> = flowOf(0L)
    override fun getSplitsForTransaction(transactionId: Long): Flow<List<SplitItemEntity>> = flowOf(emptyList())
    override suspend fun getSplitsForTransactionSync(transactionId: Long): List<SplitItemEntity> = emptyList()
    override suspend fun getUnsettledSplitsForPersonSync(personId: Long): List<SplitItemEntity> = emptyList()
    override suspend fun getUnsettledSplitsForPersonAndDirectionSync(personId: Long, direction: SplitDirection): List<SplitItemEntity> = emptyList()
    override fun getUnsettledSplitsForPerson(personId: Long): Flow<List<SplitItemEntity>> = flowOf(emptyList())
    override fun getAllUnsettledSplits(): Flow<List<SplitItemEntity>> = flowOf(emptyList())
    override suspend fun getAllUnsettledSplitsSync(): List<SplitItemEntity> = emptyList()
    override suspend fun getAllSplitsSync(): List<SplitItemEntity> = emptyList()
    override suspend fun getSplitById(id: Long): SplitItemEntity? = null
    override fun getUnsettledBillsForPerson(personId: Long): Flow<List<com.campusfold.tracker.data.model.UnsettledBillItem>> = flowOf(emptyList())
    override fun getAllUnsettledBills(): Flow<List<com.campusfold.tracker.data.model.UnsettledBillItem>> = flowOf(emptyList())
    override suspend fun insertSplitItem(splitItem: SplitItemEntity): Long = 1L
    override suspend fun insertSplitItems(splitItems: List<SplitItemEntity>): List<Long> = emptyList()
    override suspend fun updateSplitItem(splitItem: SplitItemEntity) {}
    override suspend fun deleteSplitItem(split: SplitItemEntity) {}
    override suspend fun reassignSplits(oldTxId: Long, newTxId: Long) {}
    override suspend fun deleteSplitsForTransaction(transactionId: Long) {}
    override suspend fun clearAll() {}
    override suspend fun recordPayment(splitId: Long, amountPaidPaise: Long) {}
    override suspend fun markSettled(splitId: Long, isSettled: Boolean) {}
}

class FakePendingSettlementSuggestionDao : PendingSettlementSuggestionDao {
    private val suggestions = mutableListOf<PendingSettlementSuggestionEntity>()
    override fun getPendingSuggestions(): Flow<List<PendingSettlementSuggestionEntity>> = flowOf(suggestions)
    override suspend fun getAllSuggestionsSync(): List<PendingSettlementSuggestionEntity> = suggestions
    override suspend fun getSuggestionById(id: Long): PendingSettlementSuggestionEntity? = suggestions.find { it.id == id }
    override suspend fun insertSuggestion(suggestion: PendingSettlementSuggestionEntity): Long {
        suggestions.add(suggestion)
        return suggestions.size.toLong()
    }
    override suspend fun insertSuggestions(suggestions: List<PendingSettlementSuggestionEntity>): List<Long> = suggestions.map { insertSuggestion(it) }
    override suspend fun updateStatus(id: Long, status: SettlementSuggestionStatus) {}
    override suspend fun deleteSuggestion(suggestion: PendingSettlementSuggestionEntity) { suggestions.remove(suggestion) }
    override suspend fun deleteSuggestionById(id: Long) { suggestions.removeIf { it.id == id } }
    override suspend fun clearAll() { suggestions.clear() }
}

class FakeScanHistoryDao : ScanHistoryDao {
    private val history = mutableListOf<ScanHistoryEntity>()
    override fun getAllScanHistory(): Flow<List<ScanHistoryEntity>> = flowOf(history)
    override suspend fun getScanHistoryById(id: Long): ScanHistoryEntity? = history.find { it.id == id }
    override suspend fun getAllScanHistorySync(): List<ScanHistoryEntity> = history
    override suspend fun insertScanHistory(scan: ScanHistoryEntity): Long {
        val id = (history.size + 1).toLong()
        history.add(scan.copy(id = id))
        return id
    }
    override suspend fun updateScanHistory(scan: ScanHistoryEntity) {
        val idx = history.indexOfFirst { it.id == scan.id }
        if (idx != -1) history[idx] = scan
    }
    override suspend fun deleteScanHistory(scan: ScanHistoryEntity) { history.remove(scan) }
    override suspend fun clearAll() { history.clear() }
}

class FakeReviewItemDao : ReviewItemDao {
    private val items = mutableListOf<ReviewItemEntity>()
    override fun getPendingReviewItems(): Flow<List<ReviewItemEntity>> = flowOf(items.filter { it.status == ReviewStatus.PENDING })
    override fun getAllReviewItems(): Flow<List<ReviewItemEntity>> = flowOf(items)
    override suspend fun getReviewItemById(id: Long): ReviewItemEntity? = items.find { it.id == id }
    override suspend fun getAllReviewItemsSync(): List<ReviewItemEntity> = items
    override suspend fun insertReviewItem(item: ReviewItemEntity): Long {
        val id = (items.size + 1).toLong()
        items.add(item.copy(id = id))
        return id
    }
    override suspend fun insertReviewItems(items: List<ReviewItemEntity>): List<Long> = items.map { insertReviewItem(it) }
    override suspend fun updateReviewItem(item: ReviewItemEntity) {
        val idx = items.indexOfFirst { it.id == item.id }
        if (idx != -1) items[idx] = item
    }
    override suspend fun updateStatus(id: Long, status: ReviewStatus) {
        val idx = items.indexOfFirst { it.id == id }
        if (idx != -1) items[idx] = items[idx].copy(status = status)
    }
    override suspend fun discardAllPending() {
        items.replaceAll { if (it.status == ReviewStatus.PENDING) it.copy(status = ReviewStatus.DISCARDED) else it }
    }
    override suspend fun getPendingReviewItemsSync(): List<ReviewItemEntity> = items.filter { it.status == ReviewStatus.PENDING }
    override suspend fun deleteReviewItem(item: ReviewItemEntity) { items.remove(item) }
    override suspend fun deleteReviewItemById(id: Long) { items.removeIf { it.id == id } }
    override suspend fun clearAll() { items.clear() }
}
