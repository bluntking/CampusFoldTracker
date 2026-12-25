package com.campusfold.tracker.ui.sheets

import android.app.DatePickerDialog
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.campusfold.tracker.data.entity.AccountEntity
import com.campusfold.tracker.data.entity.TransactionType
import com.campusfold.tracker.data.resolver.AccountNormalizer
import com.campusfold.tracker.parser.model.Direction
import com.campusfold.tracker.statement.StatementPreviewRow
import com.campusfold.tracker.statement.StatementType
import com.campusfold.tracker.ui.StatementImportUiState
import com.campusfold.tracker.ui.components.StatusPill
import com.campusfold.tracker.ui.theme.*
import com.campusfold.tracker.util.CurrencyUtils
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Composable
fun StatementImportDialog(
    state: StatementImportUiState,
    accounts: List<AccountEntity>,
    onSubmitPassword: (String) -> Unit,
    onAccountSelected: (Long?) -> Unit,
    onConfirmImport: (
        selectedRows: List<StatementPreviewRow>,
        targetAccountId: Long?,
        createAccountHint: String?,
        updateClosingBalance: Boolean
    ) -> Unit,
    onDismiss: () -> Unit
) {
    if (state is StatementImportUiState.Idle) return

    val isReady = state is StatementImportUiState.Ready
    val isBusy = state is StatementImportUiState.Parsing || state is StatementImportUiState.Importing

    Dialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = !isReady)
    ) {
        Card(
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
            modifier = if (isReady) {
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 20.dp)
            } else {
                Modifier.fillMaxWidth()
            }
        ) {
            when (state) {
                is StatementImportUiState.Idle -> Unit
                is StatementImportUiState.Parsing -> ParsingContent(fileName = state.fileName)
                is StatementImportUiState.PasswordRequired -> PasswordContent(
                    fileName = state.fileName,
                    wrongPassword = state.wrongPassword,
                    onSubmitPassword = onSubmitPassword,
                    onDismiss = onDismiss
                )
                is StatementImportUiState.Ready -> ReadyPreviewContent(
                    state = state,
                    accounts = accounts,
                    onAccountSelected = onAccountSelected,
                    onConfirmImport = onConfirmImport,
                    onDismiss = onDismiss
                )
                is StatementImportUiState.Importing -> ImportingContent(
                    fileName = state.fileName,
                    count = state.count
                )
                is StatementImportUiState.Completed -> CompletedContent(
                    importedCount = state.summary.importedCount,
                    enrichedCount = state.summary.enrichedCount,
                    skippedCount = state.summary.skippedCount,
                    balanceUpdated = state.summary.balanceUpdated,
                    onDismiss = onDismiss
                )
                is StatementImportUiState.Error -> ErrorContent(
                    message = state.message,
                    onDismiss = onDismiss
                )
            }
        }
    }
}

@Composable
private fun ParsingContent(fileName: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        CircularProgressIndicator(
            color = MaterialTheme.colorScheme.primary,
            strokeWidth = 3.dp,
            modifier = Modifier.size(36.dp)
        )
        Text(
            text = "Reading statement on-device...",
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = fileName,
            fontSize = 12.sp,
            color = CampusFoldColors.textMuted,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun PasswordContent(
    fileName: String,
    wrongPassword: Boolean,
    onSubmitPassword: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose { password = "" }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(CampusFoldColors.warnContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Default.Lock,
                    contentDescription = null,
                    tint = CampusFoldColors.onWarnContainer,
                    modifier = Modifier.size(18.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Password required",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = CampusFoldColors.warn
                )
                Text(
                    text = "Unlock bank statement PDF",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }

        Text(
            text = fileName,
            fontSize = 11.sp,
            color = CampusFoldColors.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        Text(
            text = "Axis Bank PDFs usually use the first 4 letters of your name (uppercase) plus DDMM of birth, or your Customer ID. The password is never saved.",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            lineHeight = 17.sp
        )

        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("PDF password", fontSize = 12.sp) },
            singleLine = true,
            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            trailingIcon = {
                IconButton(onClick = { showPassword = !showPassword }) {
                    Icon(
                        if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                        contentDescription = if (showPassword) "Hide password" else "Show password",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            isError = wrongPassword,
            shape = RoundedCornerShape(12.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                focusedBorderColor = MaterialTheme.colorScheme.primary,
                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                errorBorderColor = MaterialTheme.colorScheme.error,
                focusedTextColor = MaterialTheme.colorScheme.onSurface,
                unfocusedTextColor = MaterialTheme.colorScheme.onSurface
            ),
            modifier = Modifier.fillMaxWidth()
        )

        if (wrongPassword) {
            Text(
                text = "Incorrect password. Check the format and try again.",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.error,
                fontWeight = FontWeight.Medium
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = {
                    password = ""
                    onDismiss()
                },
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
            ) {
                Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Button(
                onClick = {
                    val submitted = password
                    password = ""
                    showPassword = false
                    onSubmitPassword(submitted)
                },
                enabled = password.isNotEmpty(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    disabledContentColor = CampusFoldColors.textMuted
                ),
                modifier = Modifier
                    .weight(1.2f)
                    .height(48.dp)
            ) {
                Text("Unlock", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReadyPreviewContent(
    state: StatementImportUiState.Ready,
    accounts: List<AccountEntity>,
    onAccountSelected: (Long?) -> Unit,
    onConfirmImport: (
        selectedRows: List<StatementPreviewRow>,
        targetAccountId: Long?,
        createAccountHint: String?,
        updateClosingBalance: Boolean
    ) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val statement = state.statement
    val typeLabel = when (statement.statementType) {
        StatementType.SAVINGS -> "Savings"
        StatementType.CURRENT -> "Current"
        StatementType.CREDIT_CARD -> "Credit card"
    }
    val dateFmt = remember { SimpleDateFormat("dd MMM yyyy", Locale.getDefault()) }
    val rowDateFmt = remember { SimpleDateFormat("dd MMM", Locale.getDefault()) }

    val earliestDateMillis = remember(state.statement) {
        statement.rows.minOfOrNull { it.dateMillis } ?: System.currentTimeMillis()
    }
    var startDateMillis by remember(state.fileName, state.statement) { mutableStateOf<Long?>(null) }
    var selectedPreset by remember(state.fileName, state.statement) { mutableStateOf("ALL") }
    var updateClosingBalance by remember(state.fileName, state.statement) { mutableStateOf(false) }
    var accountMenuExpanded by remember { mutableStateOf(false) }

    // Selection map keyed by index in state.previewRows; resets when duplicate matching refreshes.
    var rowSelections by remember(state.previewRows) {
        mutableStateOf(state.previewRows.mapIndexed { idx, row -> idx to row.isSelected }.toMap())
    }

    val visibleEntries = remember(state.previewRows, startDateMillis) {
        val minMillis = startDateMillis
        state.previewRows.mapIndexedNotNull { idx, row ->
            if (minMillis == null || row.row.dateMillis >= minMillis) idx to row else null
        }
    }

    val dupVisibleCount = visibleEntries.count { it.second.duplicateOf != null }
    val newVisibleCount = visibleEntries.size - dupVisibleCount
    val selectedVisibleCount = visibleEntries.count { rowSelections[it.first] == true }

    val activeAccounts = remember(accounts, state.selectedAccountId) {
        accounts.filter { !it.isArchived || it.id == state.selectedAccountId }
    }
    val autoCreateHint = remember(statement.bankName, statement.accountLast4, statement.statementType) {
        val base = AccountNormalizer.formatDisplayName(statement.bankName, statement.accountLast4)
        if (statement.statementType == StatementType.CREDIT_CARD && !base.contains("Card", ignoreCase = true)) {
            "$base Card"
        } else {
            base
        }
    }
    val selectedAccount = activeAccounts.find { it.id == state.selectedAccountId }

    fun openStartDatePicker() {
        val cal = Calendar.getInstance().apply {
            timeInMillis = startDateMillis ?: earliestDateMillis
        }
        DatePickerDialog(
            context,
            { _, y, m, d ->
                val picked = Calendar.getInstance().apply {
                    set(y, m, d, 0, 0, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                startDateMillis = picked.timeInMillis
                selectedPreset = "CUSTOM"
            },
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH)
        ).show()
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.secondaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Default.Description,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(18.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${statement.bankName} · $typeLabel",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.secondary
                )
                Text(
                    text = state.fileName,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = "Close",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        // Warnings banner
        if (statement.warnings.isNotEmpty()) {
            Surface(
                color = CampusFoldColors.warnContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        Icons.Default.Warning,
                        contentDescription = null,
                        tint = CampusFoldColors.onWarnContainer,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = statement.warnings.joinToString(" • "),
                        fontSize = 11.sp,
                        color = CampusFoldColors.onWarnContainer,
                        lineHeight = 15.sp
                    )
                }
            }
        }

        // Account selector dropdown
        Box(modifier = Modifier.fillMaxWidth()) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { accountMenuExpanded = true }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Target account",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            color = CampusFoldColors.textMuted
                        )
                        Text(
                            text = selectedAccount?.displayName ?: "Auto-create: $autoCreateHint",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (selectedAccount != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.secondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        Icons.Default.ArrowDropDown,
                        contentDescription = "Select account",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            DropdownMenu(
                expanded = accountMenuExpanded,
                onDismissRequest = { accountMenuExpanded = false },
                modifier = Modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest)
            ) {
                DropdownMenuItem(
                    text = {
                        Text(
                            "Auto-create: $autoCreateHint",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.secondary,
                            fontWeight = FontWeight.SemiBold
                        )
                    },
                    onClick = {
                        accountMenuExpanded = false
                        onAccountSelected(null)
                    }
                )
                activeAccounts.forEach { acc ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = acc.displayName + if (acc.id == state.detectedAccountId) " (matched)" else "",
                                fontSize = 12.sp,
                                color = if (acc.id == state.selectedAccountId) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                            )
                        },
                        onClick = {
                            accountMenuExpanded = false
                            onAccountSelected(acc.id)
                        }
                    )
                }
            }
        }

        // Start Date Filter box + quick chips matching SyncFromDateDialog
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.primaryContainer)
                .clickable { openStartDatePicker() }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Start date filter",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                )
                Text(
                    text = startDateMillis?.let { "From ${dateFmt.format(Date(it))}" } ?: "All dates (${dateFmt.format(Date(earliestDateMillis))})",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
            Text(
                "Change",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                fontWeight = FontWeight.SemiBold
            )
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            DatePresetChip("All dates", selected = selectedPreset == "ALL") {
                startDateMillis = null
                selectedPreset = "ALL"
            }
            DatePresetChip("1st of month", selected = selectedPreset == "MONTH") {
                startDateMillis = Calendar.getInstance().apply {
                    set(Calendar.DAY_OF_MONTH, 1)
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }.timeInMillis
                selectedPreset = "MONTH"
            }
            DatePresetChip("Last 30 days", selected = selectedPreset == "30D") {
                startDateMillis = Calendar.getInstance().apply {
                    add(Calendar.DAY_OF_MONTH, -30)
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }.timeInMillis
                selectedPreset = "30D"
            }
            DatePresetChip("Last 90 days", selected = selectedPreset == "90D") {
                startDateMillis = Calendar.getInstance().apply {
                    add(Calendar.DAY_OF_MONTH, -90)
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }.timeInMillis
                selectedPreset = "90D"
            }
        }

        // Bulk controls & counts
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "$newVisibleCount new · $dupVisibleCount duplicate${if (dupVisibleCount == 1) "" else "s"}",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Select all new",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.clickable {
                        val updated = rowSelections.toMutableMap()
                        visibleEntries.forEach { (idx, preview) ->
                            updated[idx] = preview.duplicateOf == null
                        }
                        rowSelections = updated
                    }
                )
                Text("·", fontSize = 11.sp, color = CampusFoldColors.textMuted)
                Text(
                    text = "Clear all",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.clickable {
                        val updated = rowSelections.toMutableMap()
                        visibleEntries.forEach { (idx, _) ->
                            updated[idx] = false
                        }
                        rowSelections = updated
                    }
                )
            }
        }

        // Scrollable preview rows
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 140.dp, max = 320.dp)
        ) {
            if (visibleEntries.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No transactions on or after the selected start date.",
                        fontSize = 12.sp,
                        color = CampusFoldColors.textMuted
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(vertical = 4.dp)
                ) {
                    itemsIndexed(visibleEntries, key = { _, entry -> "${entry.first}_${entry.second.row.rowFingerprint}" }) { listIdx, (origIdx, preview) ->
                        val isChecked = rowSelections[origIdx] == true
                        PreviewTransactionRow(
                            preview = preview,
                            checked = isChecked,
                            dateFormatter = rowDateFmt,
                            onToggle = { checked ->
                                rowSelections = rowSelections.toMutableMap().apply { put(origIdx, checked) }
                            }
                        )
                        if (listIdx < visibleEntries.lastIndex) {
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                thickness = 0.5.dp
                            )
                        }
                    }
                }
            }
        }

        // Opt-in closing balance checkbox (unchecked by default)
        if (statement.closingBalancePaise != null) {
            val formattedBalance = CurrencyUtils.formatInr(statement.closingBalancePaise, includeSymbol = true)
            val asOfMillis = statement.closingBalanceAsOfMillis ?: statement.periodEndMillis ?: earliestDateMillis
            val asOfText = dateFmt.format(Date(asOfMillis))
            val balanceLabel = if (statement.statementType == StatementType.CREDIT_CARD) {
                "Update owed balance to $formattedBalance as of $asOfText"
            } else {
                "Update account balance to $formattedBalance as of $asOfText"
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .clickable { updateClosingBalance = !updateClosingBalance }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(
                    checked = updateClosingBalance,
                    onCheckedChange = { updateClosingBalance = it },
                    colors = CheckboxDefaults.colors(
                        checkedColor = MaterialTheme.colorScheme.primary,
                        checkmarkColor = MaterialTheme.colorScheme.onPrimary,
                        uncheckedColor = MaterialTheme.colorScheme.outline
                    ),
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = balanceLabel,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                    lineHeight = 15.sp
                )
            }
        }

        // Footer buttons
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onDismiss,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .weight(0.9f)
                    .height(48.dp)
            ) {
                Text("Cancel", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Button(
                onClick = {
                    val rowsToPass = visibleEntries.map { (idx, preview) ->
                        preview.copy(isSelected = rowSelections[idx] == true)
                    }
                    onConfirmImport(
                        rowsToPass,
                        state.selectedAccountId,
                        if (state.selectedAccountId == null) autoCreateHint else null,
                        updateClosingBalance
                    )
                },
                enabled = selectedVisibleCount > 0,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    disabledContentColor = CampusFoldColors.textMuted
                ),
                modifier = Modifier
                    .weight(1.5f)
                    .height(48.dp)
            ) {
                Text(
                    text = if (selectedVisibleCount == 1) "Import 1 transaction" else "Import $selectedVisibleCount transactions",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun DatePresetChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
        )
    }
}

@Composable
private fun PreviewTransactionRow(
    preview: StatementPreviewRow,
    checked: Boolean,
    dateFormatter: SimpleDateFormat,
    onToggle: (Boolean) -> Unit
) {
    val row = preview.row
    val isCredit = row.direction == Direction.CREDIT
    val amountText = (if (isCredit) "+" else "-") + CurrencyUtils.formatInr(row.amountPaise, includeSymbol = true)
    val amountColor = if (isCredit) CampusFoldColors.income else CampusFoldColors.expense
    val merchant = preview.resolvedVendor.ifBlank { row.merchantRaw.ifBlank { row.description } }

    val (pillBg, pillText, pillLabel) = when (row.suggestedType) {
        TransactionType.EXPENSE -> Triple(CampusFoldColors.expenseContainer, CampusFoldColors.onExpenseContainer, "Expense")
        TransactionType.INCOME -> Triple(CampusFoldColors.incomeContainer, CampusFoldColors.onIncomeContainer, "Income")
        TransactionType.CC_BILL_TRANSFER -> Triple(CampusFoldColors.ccBillContainer, CampusFoldColors.onCcBillContainer, "CC bill")
        TransactionType.OWN_TRANSFER -> Triple(CampusFoldColors.transferContainer, CampusFoldColors.onTransferContainer, "Transfer")
        TransactionType.REFUND -> Triple(CampusFoldColors.incomeContainer, CampusFoldColors.onIncomeContainer, "Refund")
        TransactionType.ATM -> Triple(CampusFoldColors.warnContainer, CampusFoldColors.onWarnContainer, "ATM")
        TransactionType.EMI -> Triple(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer, "EMI")
        TransactionType.INVESTMENT -> Triple(CampusFoldColors.transferContainer, CampusFoldColors.onTransferContainer, "Invest")
        TransactionType.SPLIT_SETTLEMENT -> Triple(CampusFoldColors.transferContainer, CampusFoldColors.onTransferContainer, "Settle")
    }

    val dupLabel = preview.duplicateOf?.let {
        val reason = preview.duplicateMatchReason ?: ""
        if (reason.contains("Ref", ignoreCase = true) ||
            reason.contains("UPI", ignoreCase = true) ||
            reason.contains("Already", ignoreCase = true)
        ) {
            "Duplicate (ref)"
        } else {
            "Possible duplicate"
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onToggle(!checked) }
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = onToggle,
            colors = CheckboxDefaults.colors(
                checkedColor = MaterialTheme.colorScheme.primary,
                checkmarkColor = MaterialTheme.colorScheme.onPrimary,
                uncheckedColor = MaterialTheme.colorScheme.outline
            ),
            modifier = Modifier
                .size(22.dp)
                .padding(top = 2.dp)
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = merchant,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = amountText,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = amountColor,
                    style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                )
            }

            if (row.description.isNotBlank() && !row.description.equals(merchant, ignoreCase = true)) {
                Text(
                    text = row.description,
                    fontSize = 10.sp,
                    color = CampusFoldColors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = dateFormatter.format(Date(row.dateMillis)),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                StatusPill(
                    text = pillLabel,
                    bgColor = pillBg,
                    textColor = pillText,
                    fontSize = 8.sp
                )
                if (!row.reference.isNullOrBlank()) {
                    Text(
                        text = "Ref ${row.reference.takeLast(8)}",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 9.sp,
                        color = CampusFoldColors.textMuted,
                        maxLines = 1
                    )
                }
            }

            if (dupLabel != null) {
                StatusPill(
                    text = dupLabel,
                    bgColor = CampusFoldColors.warnContainer,
                    textColor = CampusFoldColors.onWarnContainer,
                    icon = Icons.Default.Warning,
                    fontSize = 8.sp
                )
            }
        }
    }
}

@Composable
private fun ImportingContent(fileName: String, count: Int) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        CircularProgressIndicator(
            color = MaterialTheme.colorScheme.primary,
            strokeWidth = 3.dp,
            modifier = Modifier.size(36.dp)
        )
        Text(
            text = if (count == 1) "Importing 1 transaction..." else "Importing $count transactions...",
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = fileName,
            fontSize = 12.sp,
            color = CampusFoldColors.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun CompletedContent(
    importedCount: Int,
    enrichedCount: Int,
    skippedCount: Int,
    balanceUpdated: Boolean,
    onDismiss: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                Icons.Default.CheckCircle,
                contentDescription = null,
                tint = CampusFoldColors.income,
                modifier = Modifier.size(28.dp)
            )
            Column {
                Text(
                    text = "Import complete",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = CampusFoldColors.income
                )
                Text(
                    text = "Statement imported",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }

        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SummaryStatRow("Imported", importedCount.toString(), CampusFoldColors.income)
                SummaryStatRow("Enriched duplicates", enrichedCount.toString(), MaterialTheme.colorScheme.secondary)
                SummaryStatRow("Skipped", skippedCount.toString(), MaterialTheme.colorScheme.onSurfaceVariant)
                SummaryStatRow("Balance updated", if (balanceUpdated) "Yes" else "No", if (balanceUpdated) CampusFoldColors.income else CampusFoldColors.textMuted)
            }
        }

        Button(
            onClick = onDismiss,
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
        ) {
            Text("Done", fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun SummaryStatRow(label: String, value: String, valueColor: Color) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = valueColor,
            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
        )
    }
}

@Composable
private fun ErrorContent(message: String, onDismiss: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                Icons.Default.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(26.dp)
            )
            Text(
                text = "Import failed",
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
        Text(
            text = message,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            lineHeight = 17.sp
        )
        Button(
            onClick = onDismiss,
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = MaterialTheme.colorScheme.onSurface
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
        ) {
            Text("Dismiss", fontWeight = FontWeight.SemiBold)
        }
    }
}
