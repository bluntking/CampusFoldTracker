package com.ferret.tracker

import android.content.Context
import com.ferret.tracker.ai.AiFallbackService
import com.ferret.tracker.data.AppDatabase
import com.ferret.tracker.data.RoomTransactionRunner
import com.ferret.tracker.data.TransactionRepository
import com.ferret.tracker.data.TransactionRunner
import com.ferret.tracker.data.ingest.MessageIngestor
import com.ferret.tracker.data.pref.AppPreferences
import com.ferret.tracker.data.resolver.DefaultEntityResolver
import com.ferret.tracker.data.resolver.EntityResolver
import com.ferret.tracker.statement.StatementImporter

/**
 * Lightweight manual dependency container owned by [FerretApplication].
 * Centralizes shared database, preferences, repository, resolver, and ingestor singletons.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val database: AppDatabase by lazy { AppDatabase.getDatabase(appContext) }
    val preferences: AppPreferences by lazy { AppPreferences(appContext) }
    val transactionRunner: TransactionRunner by lazy { RoomTransactionRunner(database) }
    val aiFallbackService: AiFallbackService by lazy { AiFallbackService(database.aiCacheDao(), preferences) }

    val repository: TransactionRepository by lazy {
        TransactionRepository(
            db = database,
            appPreferences = preferences,
            context = appContext,
            transactionRunner = transactionRunner,
            mergeAdvisor = aiFallbackService
        )
    }

    val entityResolver: EntityResolver by lazy {
        DefaultEntityResolver(
            accountDao = database.accountDao(),
            accountAliasDao = database.accountAliasDao(),
            vendorDao = database.vendorDao(),
            categoryDao = database.categoryDao(),
            ruleDao = database.ruleDao(),
            reviewItemDao = database.reviewItemDao(),
            fallbackAdvisor = aiFallbackService,
            appPreferences = preferences
        )
    }

    val messageIngestor: MessageIngestor by lazy {
        MessageIngestor(
            db = database,
            entityResolver = entityResolver,
            repository = repository,
            context = appContext,
            appPreferences = preferences,
            aiFallbackService = aiFallbackService,
            transactionRunner = transactionRunner
        )
    }

    fun createStatementImporter(): StatementImporter {
        return StatementImporter(
            db = database,
            entityResolver = entityResolver,
            context = appContext,
            transactionRunner = transactionRunner
        )
    }
}
