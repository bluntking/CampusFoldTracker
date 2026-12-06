package com.campusfold.tracker

import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteQuery
import com.campusfold.tracker.data.AppDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

class Migration3To4Test {

    @Test
    fun testMigration3To4ExecutesRealSqlWithInsertOrIgnore() {
        val executedSql = mutableListOf<String>()
        val db = createRecordingDb(executedSql)

        val migration = AppDatabase.MIGRATION_3_4
        assertEquals(3, migration.startVersion)
        assertEquals(4, migration.endVersion)

        migration.migrate(db)

        assertTrue(
            "Expected categories_new table creation and rename",
            executedSql.any { it.contains("CREATE TABLE IF NOT EXISTS `categories_new`") } &&
                executedSql.any { it.contains("ALTER TABLE `categories_new` RENAME TO `categories`") }
        )
        assertTrue(
            "Expected accounts_new table creation with anchor/balance columns",
            executedSql.any { it.contains("CREATE TABLE IF NOT EXISTS `accounts_new`") && it.contains("`balancePaise`") }
        )
        assertTrue(
            "Expected INSERT OR IGNORE INTO `vendors` to deduplicate legacy keywords",
            executedSql.any { it.contains("INSERT OR IGNORE INTO `vendors`", ignoreCase = true) }
        )
        assertTrue(
            "Expected transactions_new table with amountPaise integer conversion",
            executedSql.any { it.contains("CREATE TABLE IF NOT EXISTS `transactions_new`") && it.contains("`amountPaise`") }
        )
    }

    companion object {
        fun createRecordingDb(
            executedSql: MutableList<String>,
            executedArgs: MutableList<Pair<String, List<Any?>>> = mutableListOf(),
            queryHandler: (String) -> Cursor = { emptyCursor() }
        ): SupportSQLiteDatabase {
            return Proxy.newProxyInstance(
                SupportSQLiteDatabase::class.java.classLoader,
                arrayOf(SupportSQLiteDatabase::class.java)
            ) { _, method, args ->
                when (method.name) {
                    "execSQL" -> {
                        val sql = args[0] as String
                        executedSql.add(sql)
                        if (args.size > 1 && args[1] is Array<*>) {
                            @Suppress("UNCHECKED_CAST")
                            executedArgs.add(sql to (args[1] as Array<Any?>).toList())
                        }
                        null
                    }
                    "query" -> {
                        val sql = when (val first = args[0]) {
                            is String -> first
                            is SupportSQLiteQuery -> first.sql
                            else -> ""
                        }
                        queryHandler(sql)
                    }
                    "isOpen" -> true
                    "inTransaction" -> false
                    else -> defaultReturnValue(method.returnType)
                }
            } as SupportSQLiteDatabase
        }

        fun emptyCursor(onClose: () -> Unit = {}): Cursor {
            return rowCursor(emptyList(), onClose)
        }

        fun rowCursor(rows: List<List<Any?>>, onClose: () -> Unit = {}): Cursor {
            var index = -1
            var closed = false
            return Proxy.newProxyInstance(
                Cursor::class.java.classLoader,
                arrayOf(Cursor::class.java)
            ) { _, method, args ->
                when (method.name) {
                    "moveToNext" -> {
                        index++
                        index < rows.size
                    }
                    "moveToFirst" -> {
                        index = 0
                        rows.isNotEmpty()
                    }
                    "getCount" -> rows.size
                    "getLong" -> (rows[index][args[0] as Int] as Number).toLong()
                    "getInt" -> (rows[index][args[0] as Int] as Number).toInt()
                    "getString" -> rows[index][args[0] as Int] as? String
                    "isNull" -> rows[index][args[0] as Int] == null
                    "close" -> {
                        closed = true
                        onClose()
                        null
                    }
                    "isClosed" -> closed
                    else -> defaultReturnValue(method.returnType)
                }
            } as Cursor
        }

        private fun defaultReturnValue(returnType: Class<*>): Any? = when (returnType) {
            Boolean::class.javaPrimitiveType -> false
            Int::class.javaPrimitiveType -> 0
            Long::class.javaPrimitiveType -> 0L
            Double::class.javaPrimitiveType -> 0.0
            Float::class.javaPrimitiveType -> 0f
            else -> null
        }
    }
}
