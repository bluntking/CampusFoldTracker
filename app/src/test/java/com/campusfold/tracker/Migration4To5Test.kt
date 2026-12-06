package com.campusfold.tracker

import com.campusfold.tracker.data.AppDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Migration4To5Test {

    @Test
    fun testMigration4To5ExecutesRealAlterTableStatements() {
        val executedSql = mutableListOf<String>()
        val db = Migration3To4Test.createRecordingDb(executedSql)

        val migration = AppDatabase.MIGRATION_4_5
        assertEquals(4, migration.startVersion)
        assertEquals(5, migration.endVersion)

        migration.migrate(db)

        assertTrue(
            "Expected openingBalancePaise column added to accounts",
            executedSql.any { it.contains("ALTER TABLE `accounts` ADD COLUMN `openingBalancePaise`") }
        )
        assertTrue(
            "Expected openingOwedPaise column added to accounts",
            executedSql.any { it.contains("ALTER TABLE `accounts` ADD COLUMN `openingOwedPaise`") }
        )
        assertTrue(
            "Expected anchorSet column added to accounts",
            executedSql.any { it.contains("ALTER TABLE `accounts` ADD COLUMN `anchorSet`") }
        )
        assertTrue(
            "Expected direction column added to split_items",
            executedSql.any { it.contains("ALTER TABLE `split_items` ADD COLUMN `direction`") }
        )
        assertTrue(
            "Expected paidByPersonId column added to transactions",
            executedSql.any { it.contains("ALTER TABLE `transactions` ADD COLUMN `paidByPersonId`") }
        )
    }

    @Test
    fun testMigration5To6ClosesCursorAndRestoresReimbursementRows() {
        val executedSql = mutableListOf<String>()
        val executedArgs = mutableListOf<Pair<String, List<Any?>>>()
        var cursorClosed = false

        val db = Migration3To4Test.createRecordingDb(
            executedSql = executedSql,
            executedArgs = executedArgs,
            queryHandler = {
                Migration3To4Test.rowCursor(
                    rows = listOf(
                        listOf(
                            42L,
                            "[LINKED_TO_EXPENSE:10|OFFSET:40000|PREV_SHARE:120000] Dinner split",
                            "Pratosh UPI",
                            "Reimbursement for Bistro",
                            "SPLIT_SETTLEMENT"
                        )
                    ),
                    onClose = { cursorClosed = true }
                )
            }
        )

        val migration = AppDatabase.MIGRATION_5_6
        assertEquals(5, migration.startVersion)
        assertEquals(6, migration.endVersion)

        migration.migrate(db)

        assertTrue("Expected MIGRATION_5_6 cursor to be closed via .use {}", cursorClosed)
        assertTrue(
            "Expected 4 linking columns added to transactions",
            executedSql.any { it.contains("ADD COLUMN `linkedExpenseId`") } &&
                executedSql.any { it.contains("ADD COLUMN `linkedIncomeId`") } &&
                executedSql.any { it.contains("ADD COLUMN `reimbursedOffsetPaise`") } &&
                executedSql.any { it.contains("ADD COLUMN `previousSharePaise`") }
        )
        val updateCall = executedArgs.firstOrNull { it.first.contains("UPDATE transactions") }
        assertTrue("Expected UPDATE transactions call for linked row", updateCall != null)
        assertEquals(10L, updateCall!!.second[0]) // linkedExpenseId
        assertEquals(40000L, updateCall.second[2]) // reimbursedOffsetPaise
        assertEquals(120000L, updateCall.second[3]) // previousSharePaise
        assertEquals("Dinner split", updateCall.second[4]) // cleaned description
        assertEquals("Pratosh UPI", updateCall.second[5]) // restored rawMerchant
        assertEquals("INCOME", updateCall.second[6]) // restored INCOME type
        assertEquals(42L, updateCall.second[7]) // id
    }

    @Test
    fun testMigration6To7DeduplicatesCategoriesAddsUniqueIndexAndIsIncoming() {
        val executedSql = mutableListOf<String>()
        val db = Migration3To4Test.createRecordingDb(executedSql)

        val migration = AppDatabase.MIGRATION_6_7
        assertEquals(6, migration.startVersion)
        assertEquals(7, migration.endVersion)

        migration.migrate(db)

        assertTrue(
            "Expected category deduplication + UNIQUE index",
            executedSql.any { it.contains("DELETE FROM `categories`") } &&
                executedSql.any { it.contains("CREATE UNIQUE INDEX IF NOT EXISTS `index_categories_name` ON `categories` (`name`)") }
        )
        assertTrue(
            "Expected merge_log snapshot columns",
            executedSql.any { it.contains("ALTER TABLE `merge_log` ADD COLUMN `survivingAccountSnapshot`") } &&
                executedSql.any { it.contains("ALTER TABLE `merge_log` ADD COLUMN `mergedAliasesJson`") }
        )
        assertTrue(
            "Expected transactions.isIncoming column",
            executedSql.any { it.contains("ALTER TABLE `transactions` ADD COLUMN `isIncoming`") }
        )
    }

    @Test
    fun testExportedRoomSchemasExistForVersions4Through7() {
        val schemaDir = File("schemas/com.campusfold.tracker.data.AppDatabase").takeIf { it.exists() }
            ?: File("app/schemas/com.campusfold.tracker.data.AppDatabase")
        assertTrue("Schema directory should exist: ${schemaDir.absolutePath}", schemaDir.exists())
        for (version in 4..7) {
            assertTrue("Expected $version.json schema file", File(schemaDir, "$version.json").exists())
        }
    }
}
