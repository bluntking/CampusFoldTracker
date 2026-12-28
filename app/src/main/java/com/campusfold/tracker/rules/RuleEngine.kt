/*
 * Adapted from PennyWise AI (https://github.com/sarim2000/pennywiseai-tracker)
 * Copyright (C) 2024-2026 Sarim Khan and Contributors
 * Licensed under the GNU Affero General Public License v3.0 (AGPL-3.0)
 *
 * This file is part of CampusFoldTracker.
 */

package com.campusfold.tracker.rules

import com.campusfold.tracker.data.entity.AccountEntity
import com.campusfold.tracker.data.entity.RuleEntity
import com.campusfold.tracker.data.entity.TransactionEntity
import com.campusfold.tracker.data.entity.TransactionType
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.text.SimpleDateFormat
import java.util.*

object RuleEngine {

    private const val MAX_REGEX_LENGTH = 256
    private const val MAX_REGEX_CACHE_SIZE = 64
    private val NESTED_QUANTIFIER_REGEX = Regex("""\([^)]*[+*][^)]*\)[+*{]""")
    private val regexCache = object : LinkedHashMap<String, Regex>(MAX_REGEX_CACHE_SIZE + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Regex>?): Boolean {
            return size > MAX_REGEX_CACHE_SIZE
        }
    }

    private fun getCachedRegex(pattern: String): Regex? {
        if (pattern.length > MAX_REGEX_LENGTH) return null
        // Reject obvious nested quantifiers such as (.+)+, (.*)*, (a+)+
        if (NESTED_QUANTIFIER_REGEX.containsMatchIn(pattern)) return null
        synchronized(regexCache) {
            regexCache[pattern]?.let { return it }
            val compiled = runCatching { Regex(pattern, RegexOption.IGNORE_CASE) }.getOrNull() ?: return null
            regexCache[pattern] = compiled
            return compiled
        }
    }

    fun parseConditions(jsonStr: String): List<RuleCondition> {
        if (jsonStr.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(jsonStr)
            val list = mutableListOf<RuleCondition>()
            for (i in 0 until arr.length()) {
                list.add(RuleCondition.fromJson(arr.getJSONObject(i)))
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun serializeConditions(conditions: List<RuleCondition>): String {
        val arr = JSONArray()
        for (c in conditions) {
            arr.put(c.toJson())
        }
        return arr.toString()
    }

    fun parseActions(jsonStr: String): List<RuleAction> {
        if (jsonStr.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(jsonStr)
            val list = mutableListOf<RuleAction>()
            for (i in 0 until arr.length()) {
                list.add(RuleAction.fromJson(arr.getJSONObject(i)))
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun serializeActions(actions: List<RuleAction>): String {
        val arr = JSONArray()
        for (a in actions) {
            arr.put(a.toJson())
        }
        return arr.toString()
    }

    /**
     * Builds a canonical deduplication key for a rule based on its normalized
     * conditions and target action fields (action values are ignored so a newer
     * rule for the same condition+action field replaces the older one).
     * Returns "" for blank, malformed, or empty rules so they are never falsely merged.
     */
    fun buildDedupKey(rule: RuleEntity): String {
        if (rule.conditionsJson.isBlank() || rule.actionsJson.isBlank()) return ""
        val conditions = parseConditions(rule.conditionsJson)
        val actions = parseActions(rule.actionsJson)
        return buildDedupKey(conditions, actions)
    }

    fun buildDedupKey(conditions: List<RuleCondition>, actions: List<RuleAction>): String {
        if (conditions.isEmpty() || actions.isEmpty()) return ""
        val normalizedConditions = conditions
            .map { cond ->
                "${cond.field.name}|${cond.operator.name}|${cond.value.trim().lowercase(Locale.US)}|${cond.logicalOperator.name}"
            }
            .sorted()
        val normalizedActions = actions
            .map { action ->
                if (action.actionType == ActionType.BLOCK) "BLOCK" else action.field.name
            }
            .distinct()
            .sorted()
        return "${normalizedConditions.joinToString("\u001f")}\u001e${normalizedActions.joinToString("\u001f")}"
    }

    /**
     * Groups rules by non-empty [buildDedupKey] and returns the IDs of older duplicates
     * to delete while retaining the highest-ID (latest) entry in each duplicate group.
     */
    fun findDuplicateRuleIdsToDelete(rules: List<RuleEntity>): List<Long> {
        val idsToDelete = mutableListOf<Long>()
        val grouped = rules
            .mapNotNull { rule ->
                val key = buildDedupKey(rule)
                if (key.isEmpty()) null else key to rule
            }
            .groupBy(keySelector = { it.first }, valueTransform = { it.second })

        for ((_, group) in grouped) {
            if (group.size <= 1) continue
            val keep = group.maxByOrNull { it.id } ?: continue
            for (rule in group) {
                if (rule.id != keep.id) {
                    idsToDelete.add(rule.id)
                }
            }
        }
        return idsToDelete
    }

    /**
     * Evaluates active rules against the given transaction, raw SMS, and account.
     * Rules run in descending order of priority.
     * Any field listed in transaction.editedFields is strictly preserved and not modified by actions.
     */
    fun evaluateRules(
        transaction: TransactionEntity,
        rawSms: String?,
        account: AccountEntity?,
        rules: List<RuleEntity>,
        categoryNameLookup: ((Long) -> String?)? = null
    ): RuleEvaluationResult {
        val sortedRules = rules.filter { it.enabled }.sortedByDescending { it.priority }

        var currentTx = transaction
        var isBlocked = false
        var blockingRuleId: Long? = null
        val appliedRules = mutableListOf<Long>()
        var targetCatName: String? = null

        val editedFieldsList = parseEditedFields(transaction.editedFields)

        for (rule in sortedRules) {
            val conditions = parseConditions(rule.conditionsJson)
            val actions = parseActions(rule.actionsJson)

            if (evaluateConditions(currentTx, rawSms, account, conditions, categoryNameLookup)) {
                appliedRules.add(rule.id)

                // Check for BLOCK action
                if (actions.any { it.actionType == ActionType.BLOCK }) {
                    isBlocked = true
                    blockingRuleId = rule.id
                    break
                }

                // Apply actions (respecting editedFields)
                for (action in actions) {
                    when (action.field) {
                        TransactionField.CATEGORY -> {
                            if (!editedFieldsList.contains("categoryId")) {
                                targetCatName = action.value.trim()
                            }
                        }

                        TransactionField.MERCHANT -> {
                            if (!editedFieldsList.contains("friendlyVendorName")) {
                                val currentMerchant = currentTx.friendlyVendorName
                                val newMerchant = when (action.actionType) {
                                    ActionType.SET -> action.value.trim()
                                    ActionType.APPEND -> "$currentMerchant ${action.value.trim()}".trim()
                                    ActionType.CLEAR -> ""
                                    else -> currentMerchant
                                }
                                currentTx = currentTx.copy(friendlyVendorName = newMerchant)
                            }
                        }

                        TransactionField.NARRATION -> {
                            if (!editedFieldsList.contains("description")) {
                                val currentDesc = currentTx.description ?: ""
                                val newDesc = when (action.actionType) {
                                    ActionType.SET -> action.value.trim()
                                    ActionType.APPEND -> "$currentDesc ${action.value.trim()}".trim()
                                    ActionType.CLEAR -> null
                                    else -> currentDesc
                                }
                                currentTx = currentTx.copy(description = newDesc)
                            }
                        }

                        TransactionField.TYPE -> {
                            if (!editedFieldsList.contains("type")) {
                                val mappedType = runCatching { TransactionType.valueOf(action.value.trim().uppercase(Locale.US)) }.getOrNull()
                                if (mappedType != null) {
                                    currentTx = currentTx.copy(type = mappedType)
                                }
                            }
                        }

                        TransactionField.BANK_NAME -> {
                            if (!editedFieldsList.contains("paymentMode")) {
                                currentTx = currentTx.copy(paymentMode = action.value.trim())
                            }
                        }

                        else -> {}
                    }
                }
            }
        }

        return RuleEvaluationResult(
            modifiedTransaction = currentTx,
            isBlocked = isBlocked,
            blockingRuleId = blockingRuleId,
            appliedRuleIds = appliedRules,
            targetCategoryName = targetCatName
        )
    }

    private fun evaluateConditions(
        transaction: TransactionEntity,
        rawSms: String?,
        account: AccountEntity?,
        conditions: List<RuleCondition>,
        categoryNameLookup: ((Long) -> String?)?
    ): Boolean {
        if (conditions.isEmpty()) return true

        // Standard boolean precedence: AND binds tighter than OR.
        // Split into OR-separated groups of AND terms.
        val orGroups = mutableListOf<MutableList<RuleCondition>>()
        var currentGroup = mutableListOf(conditions[0])
        orGroups.add(currentGroup)

        for (i in 1 until conditions.size) {
            val cond = conditions[i]
            val startsNewOrGroup = cond.logicalOperator == LogicalOperator.OR ||
                (i == 1 && conditions[0].logicalOperator == LogicalOperator.OR)
            if (startsNewOrGroup) {
                currentGroup = mutableListOf(cond)
                orGroups.add(currentGroup)
            } else {
                currentGroup.add(cond)
            }
        }

        return orGroups.any { andGroup ->
            andGroup.all { cond ->
                evaluateCondition(transaction, rawSms, account, cond, categoryNameLookup)
            }
        }
    }

    fun evaluateCondition(
        transaction: TransactionEntity,
        rawSms: String?,
        account: AccountEntity?,
        condition: RuleCondition,
        categoryNameLookup: ((Long) -> String?)? = null
    ): Boolean {
        val fieldValue = getFieldValue(transaction, rawSms, account, condition.field, categoryNameLookup)
        val targetValue = condition.value.trim()

        val isAmount = condition.field == TransactionField.AMOUNT

        return when (condition.operator) {
            ConditionOperator.EQUALS -> {
                if (isAmount) compareNumeric(fieldValue, targetValue)?.let { it == 0 } ?: false
                else fieldValue.equals(targetValue, ignoreCase = true)
            }
            ConditionOperator.NOT_EQUALS -> {
                if (isAmount) compareNumeric(fieldValue, targetValue)?.let { it != 0 } ?: false
                else !fieldValue.equals(targetValue, ignoreCase = true)
            }
            ConditionOperator.CONTAINS -> fieldValue.contains(targetValue, ignoreCase = true)
            ConditionOperator.NOT_CONTAINS -> !fieldValue.contains(targetValue, ignoreCase = true)
            ConditionOperator.STARTS_WITH -> fieldValue.startsWith(targetValue, ignoreCase = true)
            ConditionOperator.ENDS_WITH -> fieldValue.endsWith(targetValue, ignoreCase = true)
            ConditionOperator.LESS_THAN -> compareNumeric(fieldValue, targetValue)?.let { it < 0 } ?: false
            ConditionOperator.GREATER_THAN -> compareNumeric(fieldValue, targetValue)?.let { it > 0 } ?: false
            ConditionOperator.LESS_THAN_OR_EQUAL -> compareNumeric(fieldValue, targetValue)?.let { it <= 0 } ?: false
            ConditionOperator.GREATER_THAN_OR_EQUAL -> compareNumeric(fieldValue, targetValue)?.let { it >= 0 } ?: false
            ConditionOperator.IN -> targetValue.split(",").map { it.trim() }.any { fieldValue.equals(it, ignoreCase = true) }
            ConditionOperator.NOT_IN -> !targetValue.split(",").map { it.trim() }.any { fieldValue.equals(it, ignoreCase = true) }
            ConditionOperator.REGEX_MATCHES -> {
                val regex = getCachedRegex(targetValue) ?: return false
                runCatching { fieldValue.matches(regex) }.getOrDefault(false)
            }
            ConditionOperator.IS_EMPTY -> fieldValue.isBlank()
            ConditionOperator.IS_NOT_EMPTY -> fieldValue.isNotBlank()
        }
    }

    private fun getFieldValue(
        transaction: TransactionEntity,
        rawSms: String?,
        account: AccountEntity?,
        field: TransactionField,
        categoryNameLookup: ((Long) -> String?)?
    ): String {
        fun calendar(): Calendar = Calendar.getInstance().apply { timeInMillis = transaction.timestamp }

        return when (field) {
            TransactionField.AMOUNT -> BigDecimal.valueOf(transaction.amountPaise, 2).toPlainString()
            TransactionField.TYPE -> transaction.type.name
            TransactionField.CATEGORY -> {
                transaction.categoryId?.let { categoryNameLookup?.invoke(it) } ?: ""
            }
            TransactionField.MERCHANT -> {
                transaction.friendlyVendorName.ifBlank { transaction.rawMerchant }
            }
            TransactionField.NARRATION -> transaction.description ?: ""
            TransactionField.SMS_TEXT -> rawSms ?: transaction.rawSms ?: ""
            TransactionField.BANK_NAME -> account?.bankName ?: transaction.paymentMode
            TransactionField.TRANSACTION_HOUR -> String.format(Locale.US, "%02d", calendar().get(Calendar.HOUR_OF_DAY))
            TransactionField.TRANSACTION_TIME -> {
                val cal = calendar()
                String.format(Locale.US, "%02d:%02d", cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE))
            }
            TransactionField.TRANSACTION_DAY_OF_WEEK -> {
                // Map Sunday=1 .. Saturday=7 to ISO Monday=1 .. Sunday=7
                val day = calendar().get(Calendar.DAY_OF_WEEK)
                val isoDay = if (day == Calendar.SUNDAY) 7 else day - 1
                isoDay.toString()
            }
            TransactionField.TRANSACTION_DAY_OF_MONTH -> String.format(Locale.US, "%02d", calendar().get(Calendar.DAY_OF_MONTH))
            TransactionField.TRANSACTION_DATE -> SimpleDateFormat("yyyy-MM-dd", Locale.US).format(calendar().time)
            TransactionField.ACCOUNT -> {
                // Keyed "BankName||Last4"
                val bank = account?.bankName ?: transaction.paymentMode
                val last4 = account?.last4 ?: ""
                if (bank.isNotBlank() && last4.isNotBlank()) "$bank||$last4" else ""
            }
        }
    }

    private fun compareNumeric(val1: String, val2: String): Int? {
        val b1 = val1.trim().toBigDecimalOrNull() ?: return null
        val b2 = val2.trim().toBigDecimalOrNull() ?: return null
        return b1.compareTo(b2)
    }

    private fun parseEditedFields(editedFieldsJson: String): Set<String> {
        if (editedFieldsJson.isBlank() || editedFieldsJson == "[]") return emptySet()
        return try {
            val arr = JSONArray(editedFieldsJson)
            val set = mutableSetOf<String>()
            for (i in 0 until arr.length()) {
                set.add(arr.getString(i))
            }
            set
        } catch (_: Exception) {
            emptySet()
        }
    }
}
