package com.campusfold.tracker.data.backup

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.campusfold.tracker.core.money.CurrencyUtils
import com.campusfold.tracker.data.AppDatabase
import com.campusfold.tracker.data.entity.*
import com.campusfold.tracker.data.pref.AppPreferences
import com.campusfold.tracker.data.resolver.AccountNormalizer
import com.campusfold.tracker.rules.RuleEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStreamWriter
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class BackupPassphraseRequiredException(
    message: String = "Passphrase required to decrypt backup"
) : Exception(message)

class BackupInvalidPassphraseException(
    message: String = "Incorrect passphrase or corrupted encrypted backup"
) : Exception(message)

data class BackupStats(
    val accountCount: Int,
    val categoryCount: Int,
    val vendorCount: Int,
    val personCount: Int,
    val transactionCount: Int,
    val splitCount: Int,
    val suggestionCount: Int = 0,
    val ruleCount: Int = 0
)

object BackupManager {

    const val BACKUP_FORMAT_ENC_V1 = "campusfold-enc-v1"
    const val MAX_BACKUP_BYTES = 50L * 1024L * 1024L
    private const val KDF_ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val KDF_ITERATIONS = 210_000
    private const val KEY_LENGTH_BITS = 256
    private const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_LENGTH_BITS = 128
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12

    private val secureRandom = SecureRandom()

    internal fun encryptPayload(plainJson: String, passphrase: String): String {
        require(passphrase.isNotBlank()) { "Passphrase cannot be blank" }
        val salt = ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { secureRandom.nextBytes(it) }
        val keySpec = deriveAesKey(passphrase, salt, KDF_ITERATIONS)
        val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, keySpec, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
        val ciphertext = cipher.doFinal(plainJson.toByteArray(Charsets.UTF_8))

        val encoder = Base64.getEncoder()
        return JSONObject().apply {
            put("app", "CampusFoldTracker")
            put("backupFormat", BACKUP_FORMAT_ENC_V1)
            put("version", 4)
            put("kdf", KDF_ALGORITHM)
            put("iterations", KDF_ITERATIONS)
            put("cipher", CIPHER_TRANSFORMATION)
            put("saltBase64", encoder.encodeToString(salt))
            put("ivBase64", encoder.encodeToString(iv))
            put("ciphertextBase64", encoder.encodeToString(ciphertext))
        }.toString()
    }

    internal fun decryptPayload(envelopeJson: String, passphrase: String): String {
        if (passphrase.isBlank()) {
            throw BackupPassphraseRequiredException()
        }
        val env = try {
            JSONObject(envelopeJson)
        } catch (e: Exception) {
            throw BackupInvalidPassphraseException("Corrupted encrypted backup envelope")
        }
        if (env.optString("backupFormat") != BACKUP_FORMAT_ENC_V1) {
            throw BackupInvalidPassphraseException("Unsupported encrypted backup format")
        }
        val kdf = env.optString("kdf", KDF_ALGORITHM)
        val cipherName = env.optString("cipher", CIPHER_TRANSFORMATION)
        val iterations = env.optInt("iterations", KDF_ITERATIONS)
        if (kdf != KDF_ALGORITHM || cipherName != CIPHER_TRANSFORMATION || iterations !in 10_000..2_000_000) {
            throw BackupInvalidPassphraseException("Unsupported backup encryption parameters")
        }

        val decoder = Base64.getDecoder()
        val salt: ByteArray
        val iv: ByteArray
        val ciphertext: ByteArray
        try {
            salt = decoder.decode(env.getString("saltBase64"))
            iv = decoder.decode(env.getString("ivBase64"))
            ciphertext = decoder.decode(env.getString("ciphertextBase64"))
        } catch (e: Exception) {
            throw BackupInvalidPassphraseException("Corrupted encrypted backup payload")
        }
        if (salt.isEmpty() || iv.size != IV_BYTES || ciphertext.isEmpty()) {
            throw BackupInvalidPassphraseException("Corrupted encrypted backup payload")
        }

        val keySpec = deriveAesKey(passphrase, salt, iterations)
        return try {
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, keySpec, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
            val plainBytes = cipher.doFinal(ciphertext)
            String(plainBytes, Charsets.UTF_8)
        } catch (_: AEADBadTagException) {
            throw BackupInvalidPassphraseException()
        } catch (e: BackupPassphraseRequiredException) {
            throw e
        } catch (e: BackupInvalidPassphraseException) {
            throw e
        } catch (_: Exception) {
            throw BackupInvalidPassphraseException()
        }
    }

    private fun deriveAesKey(passphrase: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val chars = passphrase.toCharArray()
        val pbeSpec = PBEKeySpec(chars, salt, iterations, KEY_LENGTH_BITS)
        return try {
            val factory = SecretKeyFactory.getInstance(KDF_ALGORITHM)
            val keyBytes = factory.generateSecret(pbeSpec).encoded
            try {
                SecretKeySpec(keyBytes, "AES")
            } finally {
                keyBytes.fill(0)
            }
        } finally {
            pbeSpec.clearPassword()
            chars.fill('\u0000')
        }
    }

    private fun readStreamCapped(input: InputStream, maxBytes: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            total += n
            if (total > maxBytes) {
                throw IllegalArgumentException("Backup file exceeds the 50 MB size limit.")
            }
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    suspend fun isEncryptedBackup(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            val bytes = context.contentResolver.openInputStream(uri)?.use { inputStream ->
                readStreamCapped(inputStream, MAX_BACKUP_BYTES)
            } ?: return@withContext false
            val root = JSONObject(bytes.toString(Charsets.UTF_8))
            root.optString("backupFormat") == BACKUP_FORMAT_ENC_V1
        } catch (_: Exception) {
            false
        }
    }

    internal suspend fun exportBackupPayload(
        db: AppDatabase,
        prefs: AppPreferences,
        passphrase: String? = null,
        includeRawSms: Boolean = false
    ): Pair<String, BackupStats> {
        val accounts = db.accountDao().getAllAccountsSync()
        val aliases = db.accountAliasDao().getAllAliasesSync()
        val categories = db.categoryDao().getAllCategoriesList()
        val vendors = db.vendorDao().getAllVendorsList()
        val persons = db.personDao().getAllPersonsList()
        val transactions = db.transactionDao().getAllTransactionsSync()
        val splits = db.splitItemDao().getAllSplitsSync()
        val suggestions = db.pendingSettlementSuggestionDao().getAllSuggestionsSync()
        val rules = db.ruleDao().getAllRulesSync()
        val overallBudgetPaise = prefs.getOverallMonthlyBudgetPaiseSync()
        val overallBudget = CurrencyUtils.paiseToRupees(overallBudgetPaise)

        val rootJson = JSONObject().apply {
            put("app", "CampusFoldTracker")
            put("version", 4)
            put("exportTimestamp", System.currentTimeMillis())
            put("exportDate", SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ENGLISH).format(Date()))

            // Preferences
            put("preferences", JSONObject().apply {
                put("overallMonthlyBudget", overallBudget)
                put("overallMonthlyBudgetPaise", overallBudgetPaise)
            })

            // Accounts
            val accountsArray = JSONArray()
            accounts.forEach { acc ->
                accountsArray.put(JSONObject().apply {
                    put("id", acc.id)
                    put("bankName", acc.bankName)
                    put("bankKey", acc.bankKey)
                    put("last4", acc.last4)
                    put("type", acc.type.name)
                    put("displayName", acc.displayName)
                    put("color", acc.color)
                    put("balancePaise", acc.balancePaise)
                    put("balanceAsOf", acc.balanceAsOf)
                    put("balanceSource", acc.balanceSource.name)
                    put("creditLimitPaise", acc.creditLimitPaise)
                    put("isArchived", acc.isArchived)
                    put("editedFields", acc.editedFields)
                    put("openingBalancePaise", acc.openingBalancePaise)
                    put("openingOwedPaise", acc.openingOwedPaise)
                    put("openingAsOf", acc.openingAsOf)
                    put("anchorSet", acc.anchorSet)
                    // Backward-compatibility keys for older versions
                    put("name", acc.displayName)
                    put("accountType", acc.type.name)
                    put("creditLimitOrBalance", acc.creditLimitOrBalance)
                    put("colorHex", acc.color)
                })
            }
            put("accounts", accountsArray)

            // Account Aliases
            val aliasesArray = JSONArray()
            aliases.forEach { al ->
                aliasesArray.put(JSONObject().apply {
                    put("accountId", al.accountId)
                    put("bankKey", al.bankKey)
                    put("last4", al.last4)
                })
            }
            put("accountAliases", aliasesArray)

            // Categories
            val categoriesArray = JSONArray()
            categories.forEach { cat ->
                categoriesArray.put(JSONObject().apply {
                    put("id", cat.id)
                    put("name", cat.name)
                    put("color", cat.color)
                    put("budgetPaise", cat.budgetPaise ?: JSONObject.NULL)
                    put("editedFields", cat.editedFields)
                    // Backward-compatibility keys
                    put("colorHex", cat.color)
                    put("monthlyBudget", cat.monthlyBudget)
                })
            }
            put("categories", categoriesArray)

            // Vendors
            val vendorsArray = JSONArray()
            vendors.forEach { v ->
                vendorsArray.put(JSONObject().apply {
                    put("id", v.id)
                    put("displayName", v.displayName)
                    put("normalizedKey", v.normalizedKey)
                    put("categoryId", v.categoryId ?: JSONObject.NULL)
                    put("editedFields", v.editedFields)
                    // Backward-compatibility keys
                    put("friendlyName", v.displayName)
                    put("rawSmsKeyword", v.normalizedKey)
                })
            }
            put("vendors", vendorsArray)
            put("vendorMappings", vendorsArray) // Dual-key for backward compatibility

            // Persons
            val personsArray = JSONArray()
            persons.forEach { p ->
                personsArray.put(JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("exactSmsAliases", p.exactSmsAliases)
                })
            }
            put("persons", personsArray)

            // Transactions
            val txArray = JSONArray()
            transactions.forEach { tx ->
                txArray.put(JSONObject().apply {
                    put("id", tx.id)
                    put("amountPaise", tx.amountPaise)
                    put("myActualSharePaise", tx.myActualSharePaise)
                    put("type", tx.type.name)
                    put("paymentMode", tx.paymentMode)
                    put("rawMerchant", tx.rawMerchant)
                    put("friendlyVendorName", tx.friendlyVendorName)
                    put("categoryId", tx.categoryId ?: JSONObject.NULL)
                    put("timestamp", tx.timestamp)
                    put("upiRef", tx.upiRef ?: JSONObject.NULL)
                    put("rawSms", if (includeRawSms) (tx.rawSms ?: JSONObject.NULL) else JSONObject.NULL)
                    put("description", tx.description ?: JSONObject.NULL)
                    put("accountId", tx.accountId ?: JSONObject.NULL)
                    put("reference", tx.reference ?: JSONObject.NULL)
                    put("source", tx.source.name)
                    put("confidence", tx.confidence)
                    put("rawMessageHash", tx.rawMessageHash ?: JSONObject.NULL)
                    put("editedFields", tx.editedFields)
                    put("paidByPersonId", tx.paidByPersonId ?: JSONObject.NULL)
                    // Backward-compatibility keys
                    put("amount", tx.amount)
                    put("myActualShare", tx.myActualShare)
                })
            }
            put("transactions", txArray)

            // Splits
            val splitsArray = JSONArray()
            splits.forEach { s ->
                splitsArray.put(JSONObject().apply {
                    put("id", s.id)
                    put("transactionId", s.transactionId)
                    put("personId", s.personId)
                    put("amountOwedPaise", s.amountOwedPaise)
                    put("amountPaidSoFarPaise", s.amountPaidSoFarPaise)
                    put("isSettled", s.isSettled)
                    put("createdAt", s.createdAt)
                    put("direction", s.direction.name)
                    // Backward-compatibility keys
                    put("amountOwed", s.amountOwed)
                    put("amountPaidSoFar", s.amountPaidSoFar)
                })
            }
            put("splits", splitsArray)

            // Pending Settlement Suggestions
            val suggestionsArray = JSONArray()
            suggestions.forEach { s ->
                suggestionsArray.put(JSONObject().apply {
                    put("id", s.id)
                    put("transactionId", s.transactionId ?: JSONObject.NULL)
                    put("suggestedPersonId", s.suggestedPersonId)
                    put("detectedSenderName", s.detectedSenderName)
                    put("amountPaise", s.amountPaise)
                    put("status", s.status.name)
                    put("direction", s.direction.name)
                    // Backward-compatibility keys
                    put("amount", s.amount)
                })
            }
            put("pendingSettlementSuggestions", suggestionsArray)

            // Rules
            val rulesArray = JSONArray()
            rules.forEach { r ->
                rulesArray.put(JSONObject().apply {
                    put("id", r.id)
                    put("conditionsJson", r.conditionsJson)
                    put("actionsJson", r.actionsJson)
                    put("priority", r.priority)
                    put("enabled", r.enabled)
                    put("source", r.source.name)
                })
            }
            put("rules", rulesArray)
        }

        val outputPayload = if (!passphrase.isNullOrBlank()) {
            encryptPayload(rootJson.toString(), passphrase)
        } else {
            rootJson.toString(2)
        }

        val stats = BackupStats(
            accountCount = accounts.size,
            categoryCount = categories.size,
            vendorCount = vendors.size,
            personCount = persons.size,
            transactionCount = transactions.size,
            splitCount = splits.size,
            suggestionCount = suggestions.size,
            ruleCount = rules.size
        )
        return outputPayload to stats
    }

    suspend fun exportBackup(
        context: Context,
        uri: Uri,
        db: AppDatabase,
        prefs: AppPreferences,
        passphrase: String? = null,
        includeRawSms: Boolean = false
    ): Result<BackupStats> = withContext(Dispatchers.IO) {
        try {
            val (outputPayload, stats) = exportBackupPayload(
                db = db,
                prefs = prefs,
                passphrase = passphrase,
                includeRawSms = includeRawSms
            )

            context.contentResolver.openOutputStream(uri)?.use { outputStream ->
                java.io.BufferedWriter(OutputStreamWriter(outputStream, Charsets.UTF_8)).use { writer ->
                    writer.write(outputPayload)
                    writer.flush()
                }
            } ?: return@withContext Result.failure(Exception("Unable to open export output stream"))

            Result.success(stats)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    internal suspend fun importBackupPayload(
        rawContent: String,
        db: AppDatabase,
        prefs: AppPreferences,
        passphrase: String? = null
    ): BackupStats {
        val envelopeOrRoot = JSONObject(rawContent)
        val rootJson = if (envelopeOrRoot.optString("backupFormat") == BACKUP_FORMAT_ENC_V1) {
            if (passphrase.isNullOrBlank()) {
                throw BackupPassphraseRequiredException()
            }
            JSONObject(decryptPayload(rawContent, passphrase))
        } else {
            envelopeOrRoot
        }
        if (!rootJson.has("transactions") && !rootJson.has("categories")) {
            throw Exception("Invalid CampusFold backup file format.")
        }

        var restoredAccounts = 0
        var restoredCategories = 0
        var restoredVendors = 0
        var restoredPersons = 0
        var restoredTransactions = 0
        var restoredSplits = 0
        var restoredSuggestions = 0
        var restoredRules = 0

        var budgetPaiseToRestore: Long? = null
        var budgetToRestore: Double? = null
        if (rootJson.has("preferences")) {
            val prefObj = rootJson.getJSONObject("preferences")
            if (prefObj.has("overallMonthlyBudgetPaise") && !prefObj.isNull("overallMonthlyBudgetPaise")) {
                budgetPaiseToRestore = prefObj.getLong("overallMonthlyBudgetPaise")
            } else if (prefObj.has("overallMonthlyBudget") && !prefObj.isNull("overallMonthlyBudget")) {
                budgetToRestore = prefObj.getDouble("overallMonthlyBudget")
            }
        }

        db.withTransaction {
            // 1. Restore Categories
            if (rootJson.has("categories")) {
                val arr = rootJson.getJSONArray("categories")
                val list = mutableListOf<CategoryEntity>()
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val budgetPaise = if (obj.has("budgetPaise") && !obj.isNull("budgetPaise")) {
                        obj.getLong("budgetPaise")
                    } else if (obj.has("monthlyBudget")) {
                        val mb = obj.optDouble("monthlyBudget", 0.0)
                        if (mb > 0) CurrencyUtils.rupeesToPaise(mb) else null
                    } else null

                    list.add(
                        CategoryEntity(
                            id = obj.optLong("id", 0),
                            name = obj.getString("name"),
                            color = obj.optString("color", obj.optString("colorHex", "#10B981")),
                            budgetPaise = budgetPaise,
                            editedFields = obj.optString("editedFields", "[]")
                        )
                    )
                }
                if (list.isNotEmpty()) {
                    db.categoryDao().insertCategories(list)
                    restoredCategories = list.size
                }
            }

            // 2. Restore Accounts
            if (rootJson.has("accounts")) {
                val arr = rootJson.getJSONArray("accounts")
                val list = mutableListOf<AccountEntity>()
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val displayName = obj.optString("displayName", obj.optString("name", "Account"))
                    val bankName = obj.optString("bankName", "")
                    val rawBankKey = obj.optString("bankKey", "")
                    val bankKey = if (rawBankKey.equals("unassigned", ignoreCase = true)) {
                        "unassigned"
                    } else {
                        AccountNormalizer.normalizeBank(rawBankKey.ifBlank { bankName }).first
                    }
                    val last4 = obj.optString("last4", "")
                    val typeStr = obj.optString("type", obj.optString("accountType", "UNASSIGNED"))
                    val type = try {
                        AccountType.valueOf(typeStr)
                    } catch (_: Exception) {
                        AccountType.UNASSIGNED
                    }

                    val balancePaise = if (obj.has("balancePaise")) {
                        obj.getLong("balancePaise")
                    } else if (obj.has("creditLimitOrBalance") && type != AccountType.CREDIT_CARD) {
                        CurrencyUtils.rupeesToPaise(obj.optDouble("creditLimitOrBalance", 0.0))
                    } else 0L

                    val creditLimitPaise = if (obj.has("creditLimitPaise")) {
                        obj.getLong("creditLimitPaise")
                    } else if (obj.has("creditLimitOrBalance") && type == AccountType.CREDIT_CARD) {
                        CurrencyUtils.rupeesToPaise(obj.optDouble("creditLimitOrBalance", 0.0))
                    } else 0L

                    val balanceSourceStr = obj.optString("balanceSource", "MANUAL")
                    val balanceSource = try {
                        BalanceSource.valueOf(balanceSourceStr)
                    } catch (_: Exception) {
                        BalanceSource.MANUAL
                    }

                    val balanceAsOf = obj.optLong("balanceAsOf", System.currentTimeMillis())
                    val openingBalancePaise = if (obj.has("openingBalancePaise")) {
                        obj.getLong("openingBalancePaise")
                    } else if (balanceSource == BalanceSource.MANUAL && type != AccountType.CREDIT_CARD) {
                        balancePaise
                    } else 0L

                    val openingOwedPaise = if (obj.has("openingOwedPaise")) {
                        obj.getLong("openingOwedPaise")
                    } else if (balanceSource == BalanceSource.MANUAL && type == AccountType.CREDIT_CARD) {
                        balancePaise
                    } else 0L

                    val openingAsOf = obj.optLong("openingAsOf", if (balanceSource == BalanceSource.MANUAL) balanceAsOf else 0L)
                    val anchorSet = obj.optBoolean("anchorSet", balanceSource == BalanceSource.MANUAL && (openingBalancePaise > 0L || openingOwedPaise > 0L || obj.has("openingAsOf")))

                    list.add(
                        AccountEntity(
                            id = obj.optLong("id", 0),
                            bankName = bankName,
                            bankKey = bankKey,
                            last4 = last4,
                            type = type,
                            displayName = displayName,
                            color = obj.optString("color", obj.optString("colorHex", "#10B981")),
                            balancePaise = balancePaise,
                            balanceAsOf = balanceAsOf,
                            balanceSource = balanceSource,
                            creditLimitPaise = creditLimitPaise,
                            isArchived = obj.optBoolean("isArchived", false),
                            editedFields = obj.optString("editedFields", "[]"),
                            openingBalancePaise = openingBalancePaise,
                            openingOwedPaise = openingOwedPaise,
                            openingAsOf = openingAsOf,
                            anchorSet = anchorSet
                        )
                    )
                }
                if (list.isNotEmpty()) {
                    db.accountDao().insertAccounts(list)
                    restoredAccounts = list.size
                }
            }

            // 3. Restore Account Aliases
            if (rootJson.has("accountAliases")) {
                val arr = rootJson.getJSONArray("accountAliases")
                val list = mutableListOf<AccountAliasEntity>()
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val rawAliasBankKey = obj.optString("bankKey", "")
                    val normalizedAliasBankKey = if (rawAliasBankKey.equals("unassigned", ignoreCase = true)) {
                        "unassigned"
                    } else {
                        AccountNormalizer.normalizeBank(rawAliasBankKey).first
                    }
                    list.add(
                        AccountAliasEntity(
                            accountId = obj.getLong("accountId"),
                            bankKey = normalizedAliasBankKey,
                            last4 = obj.getString("last4")
                        )
                    )
                }
                if (list.isNotEmpty()) {
                    db.accountAliasDao().insertAliases(list)
                }
            }

            // 4. Restore Vendors
            val vendorsArray = when {
                rootJson.has("vendors") -> rootJson.getJSONArray("vendors")
                rootJson.has("vendorMappings") -> rootJson.getJSONArray("vendorMappings")
                else -> null
            }
            if (vendorsArray != null) {
                val list = mutableListOf<VendorEntity>()
                for (i in 0 until vendorsArray.length()) {
                    val obj = vendorsArray.getJSONObject(i)
                    val catId = if (obj.isNull("categoryId")) null else obj.optLong("categoryId")
                    val displayName = obj.optString("displayName", obj.optString("friendlyName", "Vendor"))
                    val normalizedKey = obj.optString("normalizedKey", obj.optString("rawSmsKeyword", displayName)).trim().lowercase()

                    list.add(
                        VendorEntity(
                            id = obj.optLong("id", 0),
                            displayName = displayName,
                            normalizedKey = normalizedKey,
                            categoryId = catId,
                            editedFields = obj.optString("editedFields", "[]")
                        )
                    )
                }
                if (list.isNotEmpty()) {
                    db.vendorDao().insertVendors(list)
                    restoredVendors = list.size
                }
            }

            // 5. Restore Persons
            if (rootJson.has("persons")) {
                val arr = rootJson.getJSONArray("persons")
                val list = mutableListOf<PersonEntity>()
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    list.add(
                        PersonEntity(
                            id = obj.optLong("id", 0),
                            name = obj.getString("name"),
                            exactSmsAliases = obj.optString("exactSmsAliases", "")
                        )
                    )
                }
                if (list.isNotEmpty()) {
                    db.personDao().insertPersons(list)
                    restoredPersons = list.size
                }
            }

            // 6. Restore Transactions
            if (rootJson.has("transactions")) {
                val arr = rootJson.getJSONArray("transactions")
                val list = mutableListOf<TransactionEntity>()
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val typeStr = obj.optString("type", "EXPENSE")
                    val txType = try {
                        TransactionType.valueOf(typeStr)
                    } catch (_: Exception) {
                        TransactionType.EXPENSE
                    }

                    val amountPaise = if (obj.has("amountPaise")) {
                        obj.getLong("amountPaise")
                    } else {
                        CurrencyUtils.rupeesToPaise(obj.getDouble("amount"))
                    }

                    val myActualSharePaise = if (obj.has("myActualSharePaise")) {
                        obj.getLong("myActualSharePaise")
                    } else if (obj.has("myActualShare")) {
                        CurrencyUtils.rupeesToPaise(obj.getDouble("myActualShare"))
                    } else {
                        amountPaise
                    }

                    val sourceStr = obj.optString("source", "MANUAL")
                    val source = try {
                        TransactionSource.valueOf(sourceStr)
                    } catch (_: Exception) {
                        TransactionSource.MANUAL
                    }

                    val catId = if (obj.isNull("categoryId")) null else obj.optLong("categoryId")
                    val upi = if (obj.isNull("upiRef")) null else obj.optString("upiRef")
                    val rawSms = if (obj.isNull("rawSms")) null else obj.optString("rawSms")
                    val description = if (obj.isNull("description")) null else obj.optString("description")
                    val accountId = if (obj.has("accountId") && !obj.isNull("accountId")) obj.optLong("accountId") else null
                    val reference = if (obj.has("reference") && !obj.isNull("reference")) obj.optString("reference") else null
                    val paidByPersonId = if (obj.has("paidByPersonId") && !obj.isNull("paidByPersonId")) obj.optLong("paidByPersonId") else null

                    list.add(
                        TransactionEntity(
                            id = obj.optLong("id", 0),
                            amountPaise = amountPaise,
                            myActualSharePaise = myActualSharePaise,
                            type = txType,
                            paymentMode = obj.optString("paymentMode", "Cash/Manual"),
                            rawMerchant = obj.optString("rawMerchant", "Store"),
                            friendlyVendorName = obj.optString("friendlyVendorName", "Store"),
                            categoryId = catId,
                            timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
                            upiRef = upi,
                            rawSms = rawSms,
                            description = description,
                            accountId = accountId,
                            reference = reference,
                            source = source,
                            confidence = obj.optDouble("confidence", 1.0).toFloat(),
                            rawMessageHash = if (obj.has("rawMessageHash") && !obj.isNull("rawMessageHash")) obj.optString("rawMessageHash") else null,
                            editedFields = obj.optString("editedFields", "[]"),
                            paidByPersonId = paidByPersonId
                        )
                    )
                }
                if (list.isNotEmpty()) {
                    db.transactionDao().restoreTransactions(list)
                    restoredTransactions = list.size
                }
            }

            // 7. Restore Splits
            if (rootJson.has("splits")) {
                val arr = rootJson.getJSONArray("splits")
                val list = mutableListOf<SplitItemEntity>()
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val owedPaise = if (obj.has("amountOwedPaise")) {
                        obj.getLong("amountOwedPaise")
                    } else {
                        CurrencyUtils.rupeesToPaise(obj.getDouble("amountOwed"))
                    }

                    val paidPaise = if (obj.has("amountPaidSoFarPaise")) {
                        obj.getLong("amountPaidSoFarPaise")
                    } else {
                        CurrencyUtils.rupeesToPaise(obj.optDouble("amountPaidSoFar", 0.0))
                    }

                    val directionStr = obj.optString("direction", "OWED_TO_ME")
                    val splitDirection = try {
                        SplitDirection.valueOf(directionStr)
                    } catch (_: Exception) {
                        SplitDirection.OWED_TO_ME
                    }

                    list.add(
                        SplitItemEntity(
                            id = obj.optLong("id", 0),
                            transactionId = obj.getLong("transactionId"),
                            personId = obj.getLong("personId"),
                            amountOwedPaise = owedPaise,
                            amountPaidSoFarPaise = paidPaise,
                            isSettled = obj.optBoolean("isSettled", false),
                            createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
                            direction = splitDirection
                        )
                    )
                }
                if (list.isNotEmpty()) {
                    db.splitItemDao().insertSplitItems(list)
                    restoredSplits = list.size
                }
            }

            // 8. Restore Pending Settlement Suggestions
            if (rootJson.has("pendingSettlementSuggestions")) {
                val arr = rootJson.getJSONArray("pendingSettlementSuggestions")
                val list = mutableListOf<PendingSettlementSuggestionEntity>()
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val txId = if (obj.isNull("transactionId")) null else obj.optLong("transactionId")
                    val statusStr = obj.optString("status", "PENDING")
                    val status = try {
                        SettlementSuggestionStatus.valueOf(statusStr)
                    } catch (_: Exception) {
                        SettlementSuggestionStatus.PENDING
                    }

                    val amtPaise = if (obj.has("amountPaise")) {
                        obj.getLong("amountPaise")
                    } else {
                        CurrencyUtils.rupeesToPaise(obj.getDouble("amount"))
                    }

                    val directionStr = obj.optString("direction", "OWED_TO_ME")
                    val suggestionDirection = try {
                        SplitDirection.valueOf(directionStr)
                    } catch (_: Exception) {
                        SplitDirection.OWED_TO_ME
                    }

                    list.add(
                        PendingSettlementSuggestionEntity(
                            id = obj.optLong("id", 0),
                            transactionId = txId,
                            suggestedPersonId = obj.getLong("suggestedPersonId"),
                            detectedSenderName = obj.optString("detectedSenderName", ""),
                            amountPaise = amtPaise,
                            status = status,
                            direction = suggestionDirection
                        )
                    )
                }
                if (list.isNotEmpty()) {
                    db.pendingSettlementSuggestionDao().insertSuggestions(list)
                    restoredSuggestions = list.size
                }
            }

            // 9. Restore Rules
            if (rootJson.has("rules")) {
                val arr = rootJson.getJSONArray("rules")
                val list = mutableListOf<RuleEntity>()
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val sourceStr = obj.optString("source", "USER")
                    val source = try {
                        RuleSource.valueOf(sourceStr)
                    } catch (_: Exception) {
                        RuleSource.USER
                    }
                    list.add(
                        RuleEntity(
                            id = obj.optLong("id", 0),
                            conditionsJson = obj.getString("conditionsJson"),
                            actionsJson = obj.getString("actionsJson"),
                            priority = obj.optInt("priority", 0),
                            enabled = obj.optBoolean("enabled", true),
                            source = source
                        )
                    )
                }
                if (list.isNotEmpty()) {
                    db.ruleDao().insertRules(list)
                    val duplicateRuleIds = RuleEngine.findDuplicateRuleIdsToDelete(
                        db.ruleDao().getAllRulesSync()
                    )
                    for (dupId in duplicateRuleIds) {
                        db.ruleDao().deleteRuleById(dupId)
                    }
                    restoredRules = list.size
                }
            }
        }

        // 10. Restore Preferences outside DB transaction
        if (budgetPaiseToRestore != null) {
            prefs.setOverallMonthlyBudgetPaise(budgetPaiseToRestore)
        } else if (budgetToRestore != null) {
            prefs.setOverallMonthlyBudget(budgetToRestore)
        }

        return BackupStats(
            accountCount = restoredAccounts,
            categoryCount = restoredCategories,
            vendorCount = restoredVendors,
            personCount = restoredPersons,
            transactionCount = restoredTransactions,
            splitCount = restoredSplits,
            suggestionCount = restoredSuggestions,
            ruleCount = restoredRules
        )
    }

    suspend fun importBackup(
        context: Context,
        uri: Uri,
        db: AppDatabase,
        prefs: AppPreferences,
        passphrase: String? = null
    ): Result<BackupStats> = withContext(Dispatchers.IO) {
        try {
            val contentBytes = context.contentResolver.openInputStream(uri)?.use { inputStream ->
                readStreamCapped(inputStream, MAX_BACKUP_BYTES)
            } ?: return@withContext Result.failure(Exception("Unable to open import input stream"))
            val content = contentBytes.toString(Charsets.UTF_8)
            Result.success(
                importBackupPayload(
                    rawContent = content,
                    db = db,
                    prefs = prefs,
                    passphrase = passphrase
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
