package com.ferret.tracker

import android.content.ContentResolver
import android.content.Context
import android.content.ContextWrapper
import android.net.FakeTestUri
import com.ferret.tracker.data.backup.BackupInvalidPassphraseException
import com.ferret.tracker.data.backup.BackupManager
import com.ferret.tracker.data.backup.BackupPassphraseRequiredException
import com.ferret.tracker.data.entity.AccountEntity
import com.ferret.tracker.data.entity.AccountType
import com.ferret.tracker.data.entity.CategoryEntity
import com.ferret.tracker.data.entity.PersonEntity
import com.ferret.tracker.data.entity.RuleEntity
import com.ferret.tracker.data.entity.RuleSource
import com.ferret.tracker.data.entity.SplitDirection
import com.ferret.tracker.data.entity.SplitItemEntity
import com.ferret.tracker.data.entity.TransactionEntity
import com.ferret.tracker.data.entity.TransactionSource
import com.ferret.tracker.data.entity.TransactionType
import com.ferret.tracker.data.pref.AppPreferences
import com.ferret.tracker.rules.ActionType
import com.ferret.tracker.rules.ConditionOperator
import com.ferret.tracker.rules.LogicalOperator
import com.ferret.tracker.rules.RuleAction
import com.ferret.tracker.rules.RuleCondition
import com.ferret.tracker.rules.RuleEngine
import com.ferret.tracker.rules.TransactionField
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class BackupManagerTest {

    private class FakeFilesContext(private val rootDir: File) : ContextWrapper(null) {
        private val stubResolver = object : ContentResolver(null) {}

        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = rootDir
        override fun getContentResolver(): ContentResolver = stubResolver
    }

    @Test
    fun `encryptPayload and decryptPayload round-trip with AES-256-GCM and PBKDF2`() {
        val plainJson = """{"app":"Ferret","amount":"₹1,250.50","transactions":[]}"""
        val passphrase = "Ferret#StrongPass!2026"

        val envelopeJson = BackupManager.encryptPayload(plainJson, passphrase)
        val secondEnvelopeJson = BackupManager.encryptPayload(plainJson, passphrase)
        assertFalse(envelopeJson.contains("1,250.50"))

        val env = JSONObject(envelopeJson)
        val env2 = JSONObject(secondEnvelopeJson)
        assertEquals(BackupManager.BACKUP_APP_ID, env.getString("app"))
        assertEquals(BackupManager.BACKUP_FORMAT_ENC_V1, env.getString("backupFormat"))
        assertEquals(BackupManager.BACKUP_VERSION, env.getInt("version"))
        assertEquals("PBKDF2WithHmacSHA256", env.getString("kdf"))
        assertEquals(210_000, env.getInt("iterations"))
        assertEquals("AES/GCM/NoPadding", env.getString("cipher"))
        assertTrue(env.getString("saltBase64").isNotBlank())
        assertTrue(env.getString("ivBase64").isNotBlank())
        assertTrue(env.getString("ciphertextBase64").isNotBlank())
        assertNotEquals(env.getString("saltBase64"), env2.getString("saltBase64"))
        assertNotEquals(env.getString("ivBase64"), env2.getString("ivBase64"))

        val decrypted = BackupManager.decryptPayload(envelopeJson, passphrase)
        assertEquals(plainJson, decrypted)
    }

    @Test
    fun `encryptPayload rejects blank passphrase`() {
        var threw = false
        try {
            BackupManager.encryptPayload("""{"transactions":[]}""", "   ")
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue("Expected IllegalArgumentException on blank passphrase", threw)
    }

    @Test
    fun `decryptPayload rejects wrong passphrase, blank passphrase, and invalid or tampered envelopes`() {
        val envelopeJson = BackupManager.encryptPayload("""{"transactions":[]}""", "correct-pass")

        var threwRequired = false
        try {
            BackupManager.decryptPayload(envelopeJson, "")
        } catch (_: BackupPassphraseRequiredException) {
            threwRequired = true
        }
        assertTrue("Expected BackupPassphraseRequiredException on blank passphrase", threwRequired)

        var threwInvalid = false
        try {
            BackupManager.decryptPayload(envelopeJson, "wrong-pass")
        } catch (_: BackupInvalidPassphraseException) {
            threwInvalid = true
        }
        assertTrue("Expected BackupInvalidPassphraseException on wrong passphrase", threwInvalid)

        // Tamper ciphertext
        val tampered = JSONObject(envelopeJson).apply {
            val orig = getString("ciphertextBase64")
            val flippedChar = if (orig.first() == 'A') 'B' else 'A'
            put("ciphertextBase64", flippedChar + orig.substring(1))
        }.toString()
        var threwTampered = false
        try {
            BackupManager.decryptPayload(tampered, "correct-pass")
        } catch (_: BackupInvalidPassphraseException) {
            threwTampered = true
        }
        assertTrue("Expected BackupInvalidPassphraseException on tampered ciphertext", threwTampered)

        // Plaintext / unsupported envelope format / non-Ferret app / bad KDF params / malformed JSON
        val badEnvelopes = listOf(
            "{not-valid-json",
            """{"app":"Ferret","version":4,"transactions":[]}""",
            JSONObject(envelopeJson).apply { put("backupFormat", "legacy-enc-v1") }.toString(),
            JSONObject(envelopeJson).apply { put("backupFormat", "other-enc-v1") }.toString(),
            JSONObject(envelopeJson).apply { put("app", "LegacyTracker") }.toString(),
            JSONObject(envelopeJson).apply { put("kdf", "PBKDF2WithHmacSHA1") }.toString(),
            JSONObject(envelopeJson).apply { put("cipher", "AES/CBC/PKCS5Padding") }.toString(),
            JSONObject(envelopeJson).apply { put("iterations", 500) }.toString(),
            JSONObject(envelopeJson).apply { put("ivBase64", "AAAA") }.toString()
        )
        for (bad in badEnvelopes) {
            var threwBad = false
            try {
                BackupManager.decryptPayload(bad, "correct-pass")
            } catch (_: BackupInvalidPassphraseException) {
                threwBad = true
            }
            assertTrue("Expected BackupInvalidPassphraseException for envelope: $bad", threwBad)
        }
    }

    @Test
    fun `exportBackupPayload and importBackupPayload round-trip encrypted backup with includeRawSms false`(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("backup_payload_enc_test").toFile()
        try {
            val sourcePrefs = AppPreferences(FakeFilesContext(File(tempDir, "source").apply { mkdirs() }))
            val targetPrefs = AppPreferences(FakeFilesContext(File(tempDir, "target").apply { mkdirs() }))
            sourcePrefs.setOverallMonthlyBudgetPaise(15_000_00L)

            val sourceDb = TestFakeAppDatabase()
            sourceDb.accountDaoInstance.accounts[1L] = AccountEntity(
                id = 1L,
                bankName = "Axis Bank",
                bankKey = "axis",
                last4 = "2003",
                type = AccountType.SAVINGS,
                displayName = "Axis ••2003"
            )
            sourceDb.categoryDaoInstance.categories[1L] = CategoryEntity(id = 1L, name = "Food", color = "#10B981")
            sourceDb.personDaoInstance.persons[1L] = PersonEntity(id = 1L, name = "Aarav")
            sourceDb.transactionDaoInstance.transactions[1L] = TransactionEntity(
                id = 1L,
                amountPaise = 499_00L,
                myActualSharePaise = 250_00L,
                type = TransactionType.EXPENSE,
                paymentMode = "Axis ••2003",
                rawMerchant = "Swiggy",
                friendlyVendorName = "Swiggy",
                categoryId = 1L,
                accountId = 1L,
                rawSms = "INR 499.00 debited from A/c XX2003 at Swiggy",
                source = TransactionSource.SMS,
                timestamp = 1_750_000_000_000L
            )
            sourceDb.splitItemDaoInstance.splits[1L] = SplitItemEntity(
                id = 1L,
                transactionId = 1L,
                personId = 1L,
                amountOwedPaise = 249_00L,
                amountPaidSoFarPaise = 0L,
                direction = SplitDirection.OWED_TO_ME
            )
            sourceDb.ruleDaoInstance.rules[1L] = RuleEntity(
                id = 1L,
                conditionsJson = RuleEngine.serializeConditions(
                    listOf(RuleCondition(TransactionField.MERCHANT, ConditionOperator.CONTAINS, "Swiggy", LogicalOperator.AND))
                ),
                actionsJson = RuleEngine.serializeActions(
                    listOf(RuleAction(TransactionField.CATEGORY, ActionType.SET, "Food"))
                ),
                priority = 10,
                enabled = true,
                source = RuleSource.USER
            )

            val (encryptedPayload, exportStats) = BackupManager.exportBackupPayload(
                db = sourceDb,
                prefs = sourcePrefs,
                passphrase = "my-secret-passphrase",
                includeRawSms = false
            )
            assertEquals(1, exportStats.accountCount)
            assertEquals(1, exportStats.categoryCount)
            assertEquals(1, exportStats.personCount)
            assertEquals(1, exportStats.transactionCount)
            assertEquals(1, exportStats.splitCount)
            assertEquals(1, exportStats.ruleCount)

            val envelope = JSONObject(encryptedPayload)
            assertEquals(BackupManager.BACKUP_FORMAT_ENC_V1, envelope.getString("backupFormat"))
            assertFalse(encryptedPayload.contains("Swiggy"))
            assertFalse(encryptedPayload.contains("INR 499.00 debited"))

            // Verify rawSms is omitted (JSONObject.NULL) inside the encrypted JSON payload
            val decryptedRoot = JSONObject(BackupManager.decryptPayload(encryptedPayload, "my-secret-passphrase"))
            val exportedTx = decryptedRoot.getJSONArray("transactions").getJSONObject(0)
            assertTrue("rawSms must be omitted (JSONObject.NULL) when includeRawSms=false", exportedTx.isNull("rawSms"))

            val targetDb = TestFakeAppDatabase()
            val importStats = BackupManager.importBackupPayload(
                rawContent = encryptedPayload,
                db = targetDb,
                prefs = targetPrefs,
                passphrase = "my-secret-passphrase"
            )
            assertEquals(1, importStats.accountCount)
            assertEquals(1, importStats.categoryCount)
            assertEquals(1, importStats.personCount)
            assertEquals(1, importStats.transactionCount)
            assertEquals(1, importStats.splitCount)
            assertEquals(1, importStats.ruleCount)

            val restoredTx = targetDb.transactionDaoInstance.transactions[1L]
            assertNotNull(restoredTx)
            assertNull("Restored rawSms must be null when includeRawSms=false", restoredTx!!.rawSms)
            assertEquals(499_00L, restoredTx.amountPaise)
            assertEquals(250_00L, restoredTx.myActualSharePaise)
            assertEquals("Swiggy", restoredTx.friendlyVendorName)
            assertEquals(15_000_00L, targetPrefs.getOverallMonthlyBudgetPaiseSync())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `importBackupPayload restores canonical Ferret plaintext JSON and normalizes uppercase bankKey`(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("backup_payload_ferret_test").toFile()
        try {
            val prefs = AppPreferences(FakeFilesContext(tempDir))
            val condsJson = RuleEngine.serializeConditions(
                listOf(RuleCondition(TransactionField.MERCHANT, ConditionOperator.CONTAINS, "UBER", LogicalOperator.AND))
            )
            val actionsJson = RuleEngine.serializeActions(
                listOf(RuleAction(TransactionField.CATEGORY, ActionType.SET, "Travel"))
            )

            val canonicalJson = JSONObject().apply {
                put("app", BackupManager.BACKUP_APP_ID)
                put("version", BackupManager.BACKUP_VERSION)
                put("preferences", JSONObject().apply {
                    put("overallMonthlyBudgetPaise", 20_000_00L)
                })
                put("accounts", org.json.JSONArray().apply {
                    put(JSONObject().apply {
                        put("id", 2L)
                        put("bankName", "Axis Bank")
                        put("bankKey", "AXIS")
                        put("last4", "2003")
                        put("type", "SAVINGS")
                        put("displayName", "Axis Savings")
                        put("color", "#10B981")
                        put("balancePaise", 12_500_00L)
                        put("balanceSource", "AUTO")
                    })
                    put(JSONObject().apply {
                        put("id", 3L)
                        put("bankName", "")
                        put("bankKey", "UNASSIGNED")
                        put("last4", "")
                        put("type", "UNASSIGNED")
                        put("displayName", "Unassigned")
                    })
                })
                put("accountAliases", org.json.JSONArray().apply {
                    put(JSONObject().apply {
                        put("accountId", 2L)
                        put("bankKey", "HDFC")
                        put("last4", "9988")
                    })
                })
                put("categories", org.json.JSONArray().apply {
                    put(JSONObject().apply {
                        put("id", 5L)
                        put("name", "Travel")
                        put("color", "#06B6D4")
                        put("budgetPaise", 5_000_00L)
                    })
                })
                put("vendors", org.json.JSONArray().apply {
                    put(JSONObject().apply {
                        put("id", 6L)
                        put("displayName", "Uber")
                        put("normalizedKey", "uber")
                        put("categoryId", 5L)
                    })
                })
                put("persons", org.json.JSONArray().apply {
                    put(JSONObject().apply {
                        put("id", 8L)
                        put("name", "Riya")
                    })
                })
                put("transactions", org.json.JSONArray().apply {
                    put(JSONObject().apply {
                        put("id", 10L)
                        put("amountPaise", 325_50L)
                        put("myActualSharePaise", 162_75L)
                        put("type", "EXPENSE")
                        put("paymentMode", "Axis Bank XX2003")
                        put("rawMerchant", "UBER")
                        put("friendlyVendorName", "Uber")
                        put("categoryId", 5L)
                        put("accountId", 2L)
                        put("timestamp", 1_750_000_000_000L)
                        put("rawSms", "Paid Rs 325.50 to Uber")
                        put("source", "SMS")
                    })
                })
                put("splits", org.json.JSONArray().apply {
                    put(JSONObject().apply {
                        put("id", 12L)
                        put("transactionId", 10L)
                        put("personId", 8L)
                        put("amountOwedPaise", 162_75L)
                        put("amountPaidSoFarPaise", 50_00L)
                        put("direction", "OWED_TO_ME")
                    })
                })
                put("pendingSettlementSuggestions", org.json.JSONArray().apply {
                    put(JSONObject().apply {
                        put("id", 14L)
                        put("transactionId", 10L)
                        put("suggestedPersonId", 8L)
                        put("detectedSenderName", "Riya")
                        put("amountPaise", 112_75L)
                        put("status", "PENDING")
                        put("direction", "OWED_TO_ME")
                    })
                })
                put("rules", org.json.JSONArray().apply {
                    put(JSONObject().apply {
                        put("id", 20L)
                        put("conditionsJson", condsJson)
                        put("actionsJson", actionsJson)
                        put("priority", 5)
                        put("enabled", true)
                        put("source", "USER")
                    })
                })
            }.toString()

            val targetDb = TestFakeAppDatabase()
            val stats = BackupManager.importBackupPayload(
                rawContent = canonicalJson,
                db = targetDb,
                prefs = prefs,
                passphrase = null
            )

            assertEquals(2, stats.accountCount)
            assertEquals(1, stats.categoryCount)
            assertEquals(1, stats.vendorCount)
            assertEquals(1, stats.personCount)
            assertEquals(1, stats.transactionCount)
            assertEquals(1, stats.splitCount)
            assertEquals(1, stats.suggestionCount)
            assertEquals(1, stats.ruleCount)

            assertEquals(20_000_00L, prefs.getOverallMonthlyBudgetPaiseSync())

            val restoredAxis = targetDb.accountDaoInstance.accounts[2L]
            assertNotNull(restoredAxis)
            assertEquals("axis", restoredAxis!!.bankKey)
            assertEquals(12_500_00L, restoredAxis.balancePaise)
            assertEquals("unassigned", targetDb.accountDaoInstance.accounts[3L]!!.bankKey)
            val restoredAliases = targetDb.accountAliasDaoInstance.getAllAliasesSync()
            assertEquals(1, restoredAliases.size)
            assertEquals("hdfc", restoredAliases[0].bankKey)

            val restoredCategory = targetDb.categoryDaoInstance.categories[5L]
            assertNotNull(restoredCategory)
            assertEquals(5_000_00L, restoredCategory!!.budgetPaise)

            val restoredVendor = targetDb.vendorDaoInstance.getAllVendorsList().firstOrNull { it.id == 6L }
            assertNotNull(restoredVendor)
            assertEquals("Uber", restoredVendor!!.displayName)
            assertEquals("uber", restoredVendor.normalizedKey)

            val restoredTx = targetDb.transactionDaoInstance.transactions[10L]
            assertNotNull(restoredTx)
            assertEquals(325_50L, restoredTx!!.amountPaise)
            assertEquals(162_75L, restoredTx.myActualSharePaise)
            assertEquals("Paid Rs 325.50 to Uber", restoredTx.rawSms)

            val restoredSplit = targetDb.splitItemDaoInstance.splits[12L]
            assertNotNull(restoredSplit)
            assertEquals(162_75L, restoredSplit!!.amountOwedPaise)
            assertEquals(50_00L, restoredSplit.amountPaidSoFarPaise)

            val restoredSuggestion = targetDb.suggestionDaoInstance.getAllSuggestionsSync().firstOrNull { it.id == 14L }
            assertNotNull(restoredSuggestion)
            assertEquals(112_75L, restoredSuggestion!!.amountPaise)

            val restoredRule = targetDb.ruleDaoInstance.rules[20L]
            assertNotNull(restoredRule)
            assertEquals(condsJson, restoredRule!!.conditionsJson)
            assertEquals(actionsJson, restoredRule.actionsJson)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `importBackupPayload rejects non-Ferret encrypted formats and non-Ferret plaintext app ids`(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("backup_payload_reject_non_ferret").toFile()
        try {
            val prefs = AppPreferences(FakeFilesContext(tempDir))
            val targetDb = TestFakeAppDatabase()
            val validEnvelope = JSONObject(BackupManager.encryptPayload("""{"app":"Ferret","transactions":[]}""", "pass-123"))

            val unsupportedEncryptedPayloads = listOf(
                JSONObject(validEnvelope.toString()).apply { put("backupFormat", "legacy-enc-v1") }.toString(),
                JSONObject(validEnvelope.toString()).apply { put("backupFormat", "other-enc-v1") }.toString(),
                """{"backupFormat":"legacy-enc-v1","app":"LegacyTracker","ciphertextBase64":"AAAA"}"""
            )
            for (payload in unsupportedEncryptedPayloads) {
                var threwIae = false
                try {
                    BackupManager.importBackupPayload(payload, targetDb, prefs, passphrase = "pass-123")
                } catch (_: IllegalArgumentException) {
                    threwIae = true
                }
                assertTrue("Expected IllegalArgumentException for non-Ferret encrypted payload: $payload", threwIae)
            }

            val unsupportedPlaintextPayloads = listOf(
                """{"app":"LegacyTracker","version":4,"transactions":[]}""",
                """{"app":"OtherExpenseApp","version":4,"categories":[]}""",
                """{"version":4,"transactions":[]}"""
            )
            for (payload in unsupportedPlaintextPayloads) {
                var threwIae = false
                try {
                    BackupManager.importBackupPayload(payload, targetDb, prefs, passphrase = null)
                } catch (_: IllegalArgumentException) {
                    threwIae = true
                }
                assertTrue("Expected IllegalArgumentException for non-Ferret plaintext payload: $payload", threwIae)
            }
            assertTrue("Target DB must remain empty after rejected imports", targetDb.transactionDaoInstance.transactions.isEmpty())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `importBackupPayload throws on missing or wrong passphrase for encrypted backup`(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("backup_payload_auth_test").toFile()
        try {
            val prefs = AppPreferences(FakeFilesContext(tempDir))
            val sourceDb = TestFakeAppDatabase()
            sourceDb.transactionDaoInstance.transactions[1L] = TransactionEntity(
                id = 1L,
                amountPaise = 100_00L,
                type = TransactionType.EXPENSE,
                rawMerchant = "Cafe",
                friendlyVendorName = "Cafe"
            )
            val (encryptedPayload, _) = BackupManager.exportBackupPayload(
                db = sourceDb,
                prefs = prefs,
                passphrase = "correct-passphrase"
            )

            val targetDb = TestFakeAppDatabase()
            for (missing in listOf(null, "", "   ")) {
                var threwRequired = false
                try {
                    BackupManager.importBackupPayload(encryptedPayload, targetDb, prefs, passphrase = missing)
                } catch (_: BackupPassphraseRequiredException) {
                    threwRequired = true
                }
                assertTrue("Expected BackupPassphraseRequiredException for passphrase='$missing'", threwRequired)
            }

            var threwInvalid = false
            try {
                BackupManager.importBackupPayload(encryptedPayload, targetDb, prefs, passphrase = "wrong-passphrase")
            } catch (_: BackupInvalidPassphraseException) {
                threwInvalid = true
            }
            assertTrue("Expected BackupInvalidPassphraseException on wrong passphrase", threwInvalid)
            assertTrue("Target DB must remain empty after failed import", targetDb.transactionDaoInstance.transactions.isEmpty())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `exportBackup, importBackup, and isEncryptedBackup handle unavailable JVM ContentResolver streams safely`(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("backup_stub_resolver_test").toFile()
        try {
            val ctx = FakeFilesContext(tempDir)
            val prefs = AppPreferences(ctx)
            val uri = FakeTestUri(File(tempDir, "backup.json").absolutePath)
            val db = TestFakeAppDatabase()
            db.categoryDaoInstance.categories[1L] = CategoryEntity(id = 1L, name = "Food", color = "#10B981")
            db.transactionDaoInstance.transactions[1L] = TransactionEntity(
                id = 1L,
                amountPaise = 499_00L,
                myActualSharePaise = 499_00L,
                type = TransactionType.EXPENSE,
                rawMerchant = "Swiggy",
                friendlyVendorName = "Swiggy",
                categoryId = 1L,
                rawSms = "INR 499.00 debited from A/c XX2003 at Swiggy",
                source = TransactionSource.SMS,
                timestamp = 1_750_000_000_000L
            )

            assertFalse(BackupManager.isEncryptedBackup(ctx, uri))

            val exportRes = BackupManager.exportBackup(
                context = ctx,
                uri = uri,
                db = db,
                prefs = prefs,
                passphrase = "my-secret-passphrase",
                includeRawSms = false
            )
            assertTrue(exportRes.isFailure)

            val importRes = BackupManager.importBackup(ctx, uri, TestFakeAppDatabase(), prefs, passphrase = "my-secret-passphrase")
            assertTrue(importRes.isFailure)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
