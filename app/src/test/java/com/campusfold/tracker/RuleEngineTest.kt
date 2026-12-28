package com.campusfold.tracker

import com.campusfold.tracker.data.entity.RuleEntity
import com.campusfold.tracker.data.entity.RuleSource
import com.campusfold.tracker.data.entity.TransactionEntity
import com.campusfold.tracker.data.entity.TransactionType
import com.campusfold.tracker.rules.ActionType
import com.campusfold.tracker.rules.ConditionOperator
import com.campusfold.tracker.rules.LogicalOperator
import com.campusfold.tracker.rules.RuleAction
import com.campusfold.tracker.rules.RuleCondition
import com.campusfold.tracker.rules.RuleEngine
import com.campusfold.tracker.rules.TransactionField
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleEngineTest {

    private fun baseTx(
        amountPaise: Long = 500_00L,
        merchant: String = "Swiggy",
        description: String? = "Original note",
        type: TransactionType = TransactionType.EXPENSE,
        paymentMode: String = "Axis ••2003",
        categoryId: Long? = 10L,
        editedFields: String = "[]"
    ) = TransactionEntity(
        id = 1L,
        amountPaise = amountPaise,
        myActualSharePaise = amountPaise,
        type = type,
        paymentMode = paymentMode,
        rawMerchant = merchant,
        friendlyVendorName = merchant,
        description = description,
        categoryId = categoryId,
        timestamp = 1_750_000_000_000L,
        editedFields = editedFields
    )

    @Test
    fun `AND binds tighter than OR in A OR B AND C evaluation`() {
        // A = amount > 1000, B = merchant == "Zomato", C = narration contains "Lunch"
        // For tx(amount=1500, merchant="Swiggy", narration="Dinner"):
        // A = true, B = false, C = false -> A || (B && C) == true, whereas (A || B) && C == false
        val conditionsLeadingOr = listOf(
            RuleCondition(TransactionField.AMOUNT, ConditionOperator.GREATER_THAN, "1000", LogicalOperator.OR),
            RuleCondition(TransactionField.MERCHANT, ConditionOperator.EQUALS, "Zomato", LogicalOperator.AND),
            RuleCondition(TransactionField.NARRATION, ConditionOperator.CONTAINS, "Lunch", LogicalOperator.AND)
        )
        val conditionsMidOr = listOf(
            RuleCondition(TransactionField.AMOUNT, ConditionOperator.GREATER_THAN, "1000", LogicalOperator.AND),
            RuleCondition(TransactionField.MERCHANT, ConditionOperator.EQUALS, "Zomato", LogicalOperator.OR),
            RuleCondition(TransactionField.NARRATION, ConditionOperator.CONTAINS, "Lunch", LogicalOperator.AND)
        )

        for ((idx, conds) in listOf(conditionsLeadingOr, conditionsMidOr).withIndex()) {
            val rule = RuleEntity(
                id = 1L + idx,
                conditionsJson = RuleEngine.serializeConditions(conds),
                actionsJson = RuleEngine.serializeActions(listOf(RuleAction(TransactionField.CATEGORY, ActionType.SET, "Food"))),
                enabled = true,
                source = RuleSource.USER
            )

            // A=true, B=false, C=false -> TRUE
            val txATrue = baseTx(amountPaise = 1500_00L, merchant = "Swiggy", description = "Dinner")
            assertTrue("A=true, B=false, C=false must evaluate true", RuleEngine.evaluateRules(txATrue, null, null, listOf(rule)).appliedRuleIds.contains(rule.id))

            // A=false, B=true, C=false -> FALSE (B && C fails)
            val txBOnly = baseTx(amountPaise = 200_00L, merchant = "Zomato", description = "Dinner")
            assertFalse("A=false, B=true, C=false must evaluate false", RuleEngine.evaluateRules(txBOnly, null, null, listOf(rule)).appliedRuleIds.contains(rule.id))

            // A=false, B=true, C=true -> TRUE
            val txBAndC = baseTx(amountPaise = 200_00L, merchant = "Zomato", description = "Office Lunch")
            assertTrue("A=false, B=true, C=true must evaluate true", RuleEngine.evaluateRules(txBAndC, null, null, listOf(rule)).appliedRuleIds.contains(rule.id))
        }
    }

    @Test
    fun `numeric operators compare numerically and reject non-numeric operands`() {
        // Numeric comparison: 100 is NOT less than 20 (lexicographic comparison would wrongly return true)
        val numericTx = baseTx(amountPaise = 100_00L, merchant = "100")
        assertFalse(
            RuleEngine.evaluateCondition(
                numericTx, null, null,
                RuleCondition(TransactionField.MERCHANT, ConditionOperator.LESS_THAN, "20")
            )
        )
        assertTrue(
            RuleEngine.evaluateCondition(
                numericTx, null, null,
                RuleCondition(TransactionField.MERCHANT, ConditionOperator.GREATER_THAN, "20")
            )
        )

        // Non-numeric operands must always return false
        val nonNumericTx = baseTx(amountPaise = 100_00L, merchant = "Swiggy")
        for (op in listOf(
            ConditionOperator.LESS_THAN,
            ConditionOperator.GREATER_THAN,
            ConditionOperator.LESS_THAN_OR_EQUAL,
            ConditionOperator.GREATER_THAN_OR_EQUAL
        )) {
            assertFalse(
                "Non-numeric field '$op' must return false",
                RuleEngine.evaluateCondition(nonNumericTx, null, null, RuleCondition(TransactionField.MERCHANT, op, "20"))
            )
            assertFalse(
                "Non-numeric target '$op' must return false",
                RuleEngine.evaluateCondition(nonNumericTx, null, null, RuleCondition(TransactionField.AMOUNT, op, "abc"))
            )
        }
        assertFalse(
            RuleEngine.evaluateCondition(
                nonNumericTx, null, null,
                RuleCondition(TransactionField.AMOUNT, ConditionOperator.EQUALS, "not-a-number")
            )
        )
        assertFalse(
            RuleEngine.evaluateCondition(
                nonNumericTx, null, null,
                RuleCondition(TransactionField.AMOUNT, ConditionOperator.NOT_EQUALS, "not-a-number")
            )
        )
    }

    @Test
    fun `editedFields preserves user-edited category, merchant, narration, type, and paymentMode`() {
        val protectedTx = baseTx(
            merchant = "User Cafe",
            description = "User note",
            type = TransactionType.EXPENSE,
            paymentMode = "User Bank",
            categoryId = 42L,
            editedFields = """["categoryId","friendlyVendorName","description","type","paymentMode"]"""
        )

        val rule = RuleEntity(
            id = 5L,
            conditionsJson = RuleEngine.serializeConditions(
                listOf(RuleCondition(TransactionField.AMOUNT, ConditionOperator.GREATER_THAN, "10"))
            ),
            actionsJson = RuleEngine.serializeActions(
                listOf(
                    RuleAction(TransactionField.CATEGORY, ActionType.SET, "Shopping"),
                    RuleAction(TransactionField.MERCHANT, ActionType.SET, "Overwritten Merchant"),
                    RuleAction(TransactionField.NARRATION, ActionType.SET, "Overwritten Note"),
                    RuleAction(TransactionField.TYPE, ActionType.SET, "INCOME"),
                    RuleAction(TransactionField.BANK_NAME, ActionType.SET, "Overwritten Bank")
                )
            ),
            enabled = true,
            source = RuleSource.USER
        )

        val res = RuleEngine.evaluateRules(protectedTx, null, null, listOf(rule))
        assertTrue(res.appliedRuleIds.contains(5L))
        assertNull(res.targetCategoryName)
        assertEquals("User Cafe", res.modifiedTransaction.friendlyVendorName)
        assertEquals("User note", res.modifiedTransaction.description)
        assertEquals(TransactionType.EXPENSE, res.modifiedTransaction.type)
        assertEquals("User Bank", res.modifiedTransaction.paymentMode)

        // Unprotected transaction receives all rule actions
        val unprotectedTx = protectedTx.copy(editedFields = "[]")
        val resOpen = RuleEngine.evaluateRules(unprotectedTx, null, null, listOf(rule))
        assertEquals("Shopping", resOpen.targetCategoryName)
        assertEquals("Overwritten Merchant", resOpen.modifiedTransaction.friendlyVendorName)
        assertEquals("Overwritten Note", resOpen.modifiedTransaction.description)
        assertEquals(TransactionType.INCOME, resOpen.modifiedTransaction.type)
        assertEquals("Overwritten Bank", resOpen.modifiedTransaction.paymentMode)
    }

    @Test
    fun `rejects nested quantifier regexes safely`() {
        val tx = baseTx(merchant = "aaaaaaaaaaaa!")
        val redosCond = RuleCondition(TransactionField.MERCHANT, ConditionOperator.REGEX_MATCHES, "(a+)+b")
        assertFalse(RuleEngine.evaluateCondition(tx, null, null, redosCond))
    }
}
