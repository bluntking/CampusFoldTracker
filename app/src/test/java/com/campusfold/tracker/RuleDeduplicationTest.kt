package com.campusfold.tracker

import com.campusfold.tracker.data.entity.RuleEntity
import com.campusfold.tracker.data.entity.RuleSource
import com.campusfold.tracker.rules.ActionType
import com.campusfold.tracker.rules.ConditionOperator
import com.campusfold.tracker.rules.LogicalOperator
import com.campusfold.tracker.rules.RuleAction
import com.campusfold.tracker.rules.RuleCondition
import com.campusfold.tracker.rules.RuleEngine
import com.campusfold.tracker.rules.TransactionField
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleDeduplicationTest {

    private fun rule(
        id: Long,
        conditions: List<RuleCondition>,
        actions: List<RuleAction>,
        source: RuleSource = RuleSource.LEARNED
    ): RuleEntity = RuleEntity(
        id = id,
        conditionsJson = RuleEngine.serializeConditions(conditions),
        actionsJson = RuleEngine.serializeActions(actions),
        priority = 10,
        enabled = true,
        source = source
    )

    @Test
    fun sameVendorAndCategoryAction_ignoresCaseWhitespaceAndTargetValue() {
        val older = rule(
            id = 1L,
            conditions = listOf(RuleCondition(TransactionField.MERCHANT, ConditionOperator.EQUALS, "Sekar Store")),
            actions = listOf(RuleAction(TransactionField.CATEGORY, ActionType.SET, "Other"))
        )
        val newer = rule(
            id = 2L,
            conditions = listOf(RuleCondition(TransactionField.MERCHANT, ConditionOperator.EQUALS, "  sekar store  ")),
            actions = listOf(RuleAction(TransactionField.CATEGORY, ActionType.SET, "Cigg"))
        )

        val keyOlder = RuleEngine.buildDedupKey(older)
        val keyNewer = RuleEngine.buildDedupKey(newer)

        assertTrue("Dedup key should be non-empty", keyOlder.isNotEmpty())
        assertEquals(keyOlder, keyNewer)
    }

    @Test
    fun sameVendorWithDifferentActionFields_producesDistinctKeys() {
        val merchantCond = listOf(RuleCondition(TransactionField.MERCHANT, ConditionOperator.EQUALS, "Sekar Store"))

        val setCategory = rule(
            id = 1L,
            conditions = merchantCond,
            actions = listOf(RuleAction(TransactionField.CATEGORY, ActionType.SET, "Food & Dining"))
        )
        val setMerchant = rule(
            id = 2L,
            conditions = merchantCond,
            actions = listOf(RuleAction(TransactionField.MERCHANT, ActionType.SET, "Sekar General"))
        )
        val blockRule = rule(
            id = 3L,
            conditions = merchantCond,
            actions = listOf(RuleAction(TransactionField.CATEGORY, ActionType.BLOCK, ""))
        )

        val categoryKey = RuleEngine.buildDedupKey(setCategory)
        val merchantKey = RuleEngine.buildDedupKey(setMerchant)
        val blockKey = RuleEngine.buildDedupKey(blockRule)

        assertNotEquals(categoryKey, merchantKey)
        assertNotEquals(categoryKey, blockKey)
        assertNotEquals(merchantKey, blockKey)
    }

    @Test
    fun differentVendors_produceDistinctKeys() {
        val ruleA = rule(
            id = 1L,
            conditions = listOf(RuleCondition(TransactionField.MERCHANT, ConditionOperator.EQUALS, "Sekar Store")),
            actions = listOf(RuleAction(TransactionField.CATEGORY, ActionType.SET, "Groceries"))
        )
        val ruleB = rule(
            id = 2L,
            conditions = listOf(RuleCondition(TransactionField.MERCHANT, ConditionOperator.EQUALS, "Anand Bakery")),
            actions = listOf(RuleAction(TransactionField.CATEGORY, ActionType.SET, "Groceries"))
        )

        assertNotEquals(RuleEngine.buildDedupKey(ruleA), RuleEngine.buildDedupKey(ruleB))
    }

    @Test
    fun findDuplicateRuleIdsToDelete_keepsHighestIdAndLeavesNonDuplicates() {
        val sekarOldest = rule(
            id = 1L,
            conditions = listOf(RuleCondition(TransactionField.MERCHANT, ConditionOperator.EQUALS, "Sekar Store")),
            actions = listOf(RuleAction(TransactionField.CATEGORY, ActionType.SET, "Other"))
        )
        val sekarMiddle = rule(
            id = 4L,
            conditions = listOf(RuleCondition(TransactionField.MERCHANT, ConditionOperator.EQUALS, " sekar store ")),
            actions = listOf(RuleAction(TransactionField.CATEGORY, ActionType.SET, "Groceries"))
        )
        val sekarLatest = rule(
            id = 9L,
            conditions = listOf(RuleCondition(TransactionField.MERCHANT, ConditionOperator.EQUALS, "SEKAR STORE")),
            actions = listOf(RuleAction(TransactionField.CATEGORY, ActionType.SET, "Cigg"))
        )
        val sekarMerchantRename = rule(
            id = 2L,
            conditions = listOf(RuleCondition(TransactionField.MERCHANT, ConditionOperator.EQUALS, "Sekar Store")),
            actions = listOf(RuleAction(TransactionField.MERCHANT, ActionType.SET, "Sekar"))
        )
        val otherVendor = rule(
            id = 3L,
            conditions = listOf(RuleCondition(TransactionField.MERCHANT, ConditionOperator.EQUALS, "Campus Cafe")),
            actions = listOf(RuleAction(TransactionField.CATEGORY, ActionType.SET, "Food & Dining"))
        )

        val toDelete = RuleEngine.findDuplicateRuleIdsToDelete(
            listOf(sekarOldest, sekarMerchantRename, otherVendor, sekarMiddle, sekarLatest)
        ).toSet()

        assertEquals(setOf(1L, 4L), toDelete)
    }

    @Test
    fun emptyAndMalformedRules_returnEmptyKeyAndAreNeverDeduplicated() {
        val blankConditions = RuleEntity(id = 1L, conditionsJson = "", actionsJson = "[]")
        val emptyArrays = RuleEntity(id = 2L, conditionsJson = "[]", actionsJson = "[]")
        val malformedConditions = RuleEntity(
            id = 3L,
            conditionsJson = "{not-valid-json",
            actionsJson = RuleEngine.serializeActions(
                listOf(RuleAction(TransactionField.CATEGORY, ActionType.SET, "Other"))
            )
        )
        val malformedActions = RuleEntity(
            id = 4L,
            conditionsJson = RuleEngine.serializeConditions(
                listOf(RuleCondition(TransactionField.MERCHANT, ConditionOperator.EQUALS, "Sekar Store"))
            ),
            actionsJson = "[{\"field\":\"UNKNOWN_FIELD\",\"actionType\":\"SET\"}]"
        )

        assertEquals("", RuleEngine.buildDedupKey(blankConditions))
        assertEquals("", RuleEngine.buildDedupKey(emptyArrays))
        assertEquals("", RuleEngine.buildDedupKey(malformedConditions))
        assertEquals("", RuleEngine.buildDedupKey(malformedActions))

        val toDelete = RuleEngine.findDuplicateRuleIdsToDelete(
            listOf(blankConditions, emptyArrays, malformedConditions, malformedActions)
        )
        assertTrue("Malformed/empty rules must never be flagged as duplicates", toDelete.isEmpty())
    }

    @Test
    fun conditionOrderAndDuplicateActionFields_areNormalized() {
        val c1 = RuleCondition(TransactionField.MERCHANT, ConditionOperator.EQUALS, "Swiggy", LogicalOperator.AND)
        val c2 = RuleCondition(TransactionField.AMOUNT, ConditionOperator.GREATER_THAN, "100", LogicalOperator.AND)

        val r1 = rule(
            id = 1L,
            conditions = listOf(c1, c2),
            actions = listOf(
                RuleAction(TransactionField.CATEGORY, ActionType.SET, "Food"),
                RuleAction(TransactionField.CATEGORY, ActionType.SET, "Dining")
            )
        )
        val r2 = rule(
            id = 2L,
            conditions = listOf(c2, c1),
            actions = listOf(RuleAction(TransactionField.CATEGORY, ActionType.SET, "Food & Dining"))
        )

        assertEquals(RuleEngine.buildDedupKey(r1), RuleEngine.buildDedupKey(r2))
    }
}
