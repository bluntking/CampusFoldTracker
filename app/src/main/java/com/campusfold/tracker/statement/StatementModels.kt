package com.campusfold.tracker.statement

import com.campusfold.tracker.data.entity.TransactionEntity
import com.campusfold.tracker.data.entity.TransactionType
import com.campusfold.tracker.parser.model.Direction

enum class StatementType {
    SAVINGS,
    CURRENT,
    CREDIT_CARD
}

data class ParsedStatementRow(
    val dateMillis: Long,
    val description: String,
    val amountPaise: Long,
    val direction: Direction,
    val suggestedType: TransactionType,
    val merchantRaw: String,
    val reference: String? = null,
    val runningBalancePaise: Long? = null,
    val rowFingerprint: String
)

data class ParsedStatement(
    val bankName: String,
    val statementType: StatementType,
    val accountLast4: String? = null,
    val periodStartMillis: Long? = null,
    val periodEndMillis: Long? = null,
    val closingBalancePaise: Long? = null,
    val closingBalanceAsOfMillis: Long? = null,
    val rows: List<ParsedStatementRow>,
    val warnings: List<String> = emptyList()
)

sealed class StatementParseResult {
    data class Success(val statement: ParsedStatement) : StatementParseResult()
    data class TableNeedsMapping(
        val fileName: String,
        val rows: List<List<String>>,
        val suggestedMapping: StatementColumnMapping,
        val preamble: String,
        val headerSignature: String,
        val matchedSavedMapping: Boolean,
        val accountLast4Hint: String? = null,
        val bankNameHint: String? = null
    ) : StatementParseResult()
    data class PasswordRequired(val wrongPassword: Boolean = false) : StatementParseResult()
    data class UnsupportedFormat(val message: String) : StatementParseResult()
    data class Error(val message: String) : StatementParseResult()
}

data class StatementPreviewRow(
    val row: ParsedStatementRow,
    val duplicateOf: TransactionEntity? = null,
    val duplicateMatchReason: String? = null,
    val isSelected: Boolean = duplicateOf == null,
    val resolvedVendor: String = row.merchantRaw,
    val resolvedCategoryId: Long? = null,
    val fuzzyDuplicateOf: TransactionEntity? = null,
    val fuzzyDuplicateWarning: String? = null
)

data class StatementImportSummary(
    val importedCount: Int,
    val enrichedCount: Int,
    val skippedCount: Int,
    val balanceUpdated: Boolean
)
