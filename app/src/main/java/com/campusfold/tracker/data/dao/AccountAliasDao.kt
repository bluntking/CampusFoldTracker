package com.campusfold.tracker.data.dao

import androidx.room.*
import com.campusfold.tracker.data.entity.AccountAliasEntity
import kotlinx.coroutines.flow.Flow
import java.util.Locale

@Dao
interface AccountAliasDao {

    @Query("SELECT * FROM account_aliases WHERE accountId = :accountId")
    fun getAliasesForAccount(accountId: Long): Flow<List<AccountAliasEntity>>

    @Query("SELECT * FROM account_aliases WHERE accountId = :accountId")
    suspend fun getAliasesForAccountSync(accountId: Long): List<AccountAliasEntity>

    @Query("SELECT accountId FROM account_aliases WHERE bankKey = :bankKey AND last4 = :last4 ORDER BY accountId ASC LIMIT 1")
    suspend fun findAccountIdByAliasExact(bankKey: String, last4: String): Long?

    suspend fun findAccountIdByAlias(bankKey: String, last4: String): Long? =
        findAccountIdByAliasExact(bankKey.trim().lowercase(Locale.US), last4.trim())

    @Query("SELECT * FROM account_aliases")
    suspend fun getAllAliasesSync(): List<AccountAliasEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAlias(alias: AccountAliasEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAliases(aliases: List<AccountAliasEntity>)

    @Delete
    suspend fun deleteAlias(alias: AccountAliasEntity)

    @Query("DELETE FROM account_aliases WHERE accountId = :accountId")
    suspend fun deleteAliasesForAccount(accountId: Long)

    @Query("UPDATE account_aliases SET accountId = :newAccountId WHERE accountId = :oldAccountId")
    suspend fun reassignAliases(oldAccountId: Long, newAccountId: Long)

    @Query("DELETE FROM account_aliases WHERE bankKey = :bankKey AND last4 = :last4")
    suspend fun deleteAliasByBankKeyAndLast4Exact(bankKey: String, last4: String)

    suspend fun deleteAliasByBankKeyAndLast4(bankKey: String, last4: String) =
        deleteAliasByBankKeyAndLast4Exact(bankKey.trim().lowercase(Locale.US), last4.trim())
}
