package com.campusfold.tracker.ui.sheets

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.campusfold.tracker.data.entity.AccountType
import com.campusfold.tracker.data.entity.TransactionType
import com.campusfold.tracker.ui.TransactionViewModel
import com.campusfold.tracker.ui.theme.*
import com.campusfold.tracker.core.money.CurrencyUtils
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

enum class ManualTxType {
    EXPENSE,
    INCOME,
    INVESTMENT,
    CC_BILL,
    TRANSFER
}

enum class ExpensePayer {
    I_PAID,
    FRIEND_PAID
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddTransactionSheet(
    viewModel: TransactionViewModel,
    preselectFriendPaid: Boolean = false,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val accounts by viewModel.accounts.collectAsStateWithLifecycle()
    val categories by viewModel.categories.collectAsStateWithLifecycle()
    val persons by viewModel.allPersons.collectAsStateWithLifecycle()

    var selectedType by remember { mutableStateOf(ManualTxType.EXPENSE) }
    var expensePayer by remember { mutableStateOf(if (preselectFriendPaid) ExpensePayer.FRIEND_PAID else ExpensePayer.I_PAID) }

    // Form fields
    var amountText by remember { mutableStateOf("") }
    var totalBillText by remember { mutableStateOf("") }
    var vendorText by remember { mutableStateOf("") }
    var noteText by remember { mutableStateOf("") }
    var selectedCategoryId by remember { mutableStateOf<Long?>(null) }
    var selectedAccountId by remember { mutableStateOf<Long?>(null) }
    var selectedToAccountId by remember { mutableStateOf<Long?>(null) }
    var selectedPersonId by remember { mutableStateOf<Long?>(null) }

    val calendar = remember { Calendar.getInstance() }
    var selectedDateMillis by remember { mutableStateOf(calendar.timeInMillis) }

    val dateTimeFormatter = remember {
        SimpleDateFormat("d MMM yyyy, hh:mm a", Locale.getDefault())
    }

    // Inline Add Friend Dialog state
    var showAddFriendDialog by remember { mutableStateOf(false) }
    var newFriendName by remember { mutableStateOf("") }
    var newFriendAliases by remember { mutableStateOf("") }

    // Active bank accounts & credit cards
    val activeAccounts = remember(accounts) { accounts.filter { !it.isArchived } }
    val bankAccounts = remember(activeAccounts) { activeAccounts.filter { it.type != AccountType.CREDIT_CARD } }
    val creditCards = remember(activeAccounts) { activeAccounts.filter { it.type == AccountType.CREDIT_CARD } }

    fun openDateTimePicker() {
        val cal = Calendar.getInstance().apply { timeInMillis = selectedDateMillis }
        val yr = cal.get(Calendar.YEAR)
        val mo = cal.get(Calendar.MONTH)
        val dy = cal.get(Calendar.DAY_OF_MONTH)

        DatePickerDialog(context, { _, y, m, d ->
            val hr = cal.get(Calendar.HOUR_OF_DAY)
            val mi = cal.get(Calendar.MINUTE)
            TimePickerDialog(context, { _, h, min ->
                val newCal = Calendar.getInstance().apply {
                    set(y, m, d, h, min, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                selectedDateMillis = newCal.timeInMillis
            }, hr, mi, false).show()
        }, yr, mo, dy).show()
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        focusedBorderColor = MaterialTheme.colorScheme.primary,
        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
        focusedTextColor = MaterialTheme.colorScheme.onSurface,
        unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
        focusedLabelColor = MaterialTheme.colorScheme.primary,
        unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant
    )

    val primaryChipColors = FilterChipDefaults.filterChipColors(
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
    )

    val secondaryChipColors = FilterChipDefaults.filterChipColors(
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
        selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
        selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        dragHandle = { BottomSheetDefaults.DragHandle(color = MaterialTheme.colorScheme.outlineVariant) }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .verticalScroll(rememberScrollState())
                .imePadding()
                .navigationBarsPadding()
        ) {
            // Sheet Title
            Text(
                text = "Add transaction",
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Spacer(modifier = Modifier.height(14.dp))

            // Transaction Type Selector
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    ManualTxType.EXPENSE to "Expense",
                    ManualTxType.INCOME to "Income",
                    ManualTxType.INVESTMENT to "Investment",
                    ManualTxType.CC_BILL to "Card bill",
                    ManualTxType.TRANSFER to "Transfer"
                ).forEach { (type, label) ->
                    val isSelected = selectedType == type
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (isSelected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.surfaceContainerHigh
                            )
                            .clickable {
                                selectedType = type
                                if (type == ManualTxType.CC_BILL) {
                                    if (selectedAccountId == null) selectedAccountId = bankAccounts.firstOrNull()?.id
                                    if (selectedToAccountId == null) selectedToAccountId = creditCards.firstOrNull()?.id
                                } else if (type == ManualTxType.TRANSFER) {
                                    if (selectedAccountId == null) selectedAccountId = activeAccounts.firstOrNull()?.id
                                    if (selectedToAccountId == null) selectedToAccountId = activeAccounts.getOrNull(1)?.id
                                }
                            }
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            fontSize = 12.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Who Paid Segmented Control (Expense Only)
            if (selectedType == ManualTxType.EXPENSE) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (expensePayer == ExpensePayer.I_PAID) MaterialTheme.colorScheme.secondaryContainer
                                else Color.Transparent
                            )
                            .clickable { expensePayer = ExpensePayer.I_PAID }
                            .padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "I paid",
                            fontSize = 13.sp,
                            fontWeight = if (expensePayer == ExpensePayer.I_PAID) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (expensePayer == ExpensePayer.I_PAID) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (expensePayer == ExpensePayer.FRIEND_PAID) MaterialTheme.colorScheme.secondaryContainer
                                else Color.Transparent
                            )
                            .clickable { expensePayer = ExpensePayer.FRIEND_PAID }
                            .padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "A friend paid",
                            fontSize = 13.sp,
                            fontWeight = if (expensePayer == ExpensePayer.FRIEND_PAID) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (expensePayer == ExpensePayer.FRIEND_PAID) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
            }

            // Friend Selector if "A friend paid"
            if (selectedType == ManualTxType.EXPENSE && expensePayer == ExpensePayer.FRIEND_PAID) {
                Text(
                    text = "Who paid",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = CampusFoldColors.textMuted
                )
                Spacer(modifier = Modifier.height(6.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    persons.forEach { person ->
                        val isSelected = selectedPersonId == person.id
                        FilterChip(
                            selected = isSelected,
                            onClick = { selectedPersonId = person.id },
                            label = { Text(person.name, fontSize = 12.sp) },
                            colors = primaryChipColors,
                            border = null,
                            shape = RoundedCornerShape(10.dp)
                        )
                    }

                    AssistChip(
                        onClick = { showAddFriendDialog = true },
                        label = { Text("+ Add friend", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary) },
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                        shape = RoundedCornerShape(10.dp)
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))
            }

            // Amount Input Field
            val amountLabel = when {
                selectedType == ManualTxType.EXPENSE && expensePayer == ExpensePayer.FRIEND_PAID -> "My share (₹)"
                selectedType == ManualTxType.INCOME -> "Amount received (₹)"
                selectedType == ManualTxType.CC_BILL -> "Bill amount (₹)"
                selectedType == ManualTxType.TRANSFER -> "Transfer amount (₹)"
                else -> "Amount (₹)"
            }

            OutlinedTextField(
                value = amountText,
                onValueChange = { input ->
                    val filtered = input.filter { ch -> ch.isDigit() || ch == '.' }
                    val dotIndex = filtered.indexOf('.')
                    amountText = if (dotIndex >= 0) {
                        filtered.substring(0, dotIndex + 1) + filtered.substring(dotIndex + 1).replace(".", "")
                    } else {
                        filtered
                    }
                },
                label = { Text(amountLabel) },
                singleLine = true,
                textStyle = LocalTextStyle.current.copy(fontFeatureSettings = "tnum", fontWeight = FontWeight.SemiBold),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                colors = fieldColors,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )

            // Optional Total Bill (Friend paid only)
            if (selectedType == ManualTxType.EXPENSE && expensePayer == ExpensePayer.FRIEND_PAID) {
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = totalBillText,
                    onValueChange = { input ->
                        val filtered = input.filter { ch -> ch.isDigit() || ch == '.' }
                        val dotIndex = filtered.indexOf('.')
                        totalBillText = if (dotIndex >= 0) {
                            filtered.substring(0, dotIndex + 1) + filtered.substring(dotIndex + 1).replace(".", "")
                        } else {
                            filtered
                        }
                    },
                    label = { Text("Total bill (₹, optional)") },
                    singleLine = true,
                    textStyle = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    colors = fieldColors,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Vendor / Merchant Field (Expense or Income)
            if (selectedType == ManualTxType.EXPENSE || selectedType == ManualTxType.INCOME) {
                OutlinedTextField(
                    value = vendorText,
                    onValueChange = { vendorText = it },
                    label = { Text(if (selectedType == ManualTxType.INCOME) "Received from or source" else "Vendor or merchant") },
                    singleLine = true,
                    colors = fieldColors,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(12.dp))
            }

            // Category Selector (Expense or Income)
            if (selectedType == ManualTxType.EXPENSE || selectedType == ManualTxType.INCOME) {
                Text(
                    text = "Category",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = CampusFoldColors.textMuted
                )
                Spacer(modifier = Modifier.height(6.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    categories.forEach { cat ->
                        val isSelected = selectedCategoryId == cat.id
                        FilterChip(
                            selected = isSelected,
                            onClick = { selectedCategoryId = if (isSelected) null else cat.id },
                            label = { Text(cat.name, fontSize = 12.sp) },
                            colors = primaryChipColors,
                            border = null,
                            shape = RoundedCornerShape(10.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
            }

            // Account Selection based on Type
            when (selectedType) {
                ManualTxType.EXPENSE, ManualTxType.INVESTMENT -> {
                    if (expensePayer == ExpensePayer.I_PAID) {
                        Text(
                            text = "Paid from account",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = CampusFoldColors.textMuted
                        )
                        Spacer(modifier = Modifier.height(6.dp))

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = selectedAccountId == null,
                                onClick = { selectedAccountId = null },
                                label = { Text("Cash / no account", fontSize = 12.sp) },
                                colors = primaryChipColors,
                                border = null,
                                shape = RoundedCornerShape(10.dp)
                            )

                            activeAccounts.forEach { acc ->
                                val isSelected = selectedAccountId == acc.id
                                FilterChip(
                                    selected = isSelected,
                                    onClick = { selectedAccountId = acc.id },
                                    label = { Text("${acc.displayName} (••${acc.last4})", fontSize = 12.sp) },
                                    colors = primaryChipColors,
                                    border = null,
                                    shape = RoundedCornerShape(10.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(CampusFoldColors.warnContainer)
                                .padding(12.dp)
                        ) {
                            Text(
                                text = "Nothing will be debited from your accounts. This records your share as spend and adds what you owe to Splits.",
                                fontSize = 12.sp,
                                color = CampusFoldColors.onWarnContainer,
                                lineHeight = 17.sp
                            )
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                    }
                }
                ManualTxType.INCOME -> {
                    Text(
                        text = "Received in account",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = CampusFoldColors.textMuted
                    )
                    Spacer(modifier = Modifier.height(6.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = selectedAccountId == null,
                            onClick = { selectedAccountId = null },
                            label = { Text("Cash / manual", fontSize = 12.sp) },
                            colors = primaryChipColors,
                            border = null,
                            shape = RoundedCornerShape(10.dp)
                        )

                        bankAccounts.forEach { acc ->
                            val isSelected = selectedAccountId == acc.id
                            FilterChip(
                                selected = isSelected,
                                onClick = { selectedAccountId = acc.id },
                                label = { Text("${acc.displayName} (••${acc.last4})", fontSize = 12.sp) },
                                colors = primaryChipColors,
                                border = null,
                                shape = RoundedCornerShape(10.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                }
                ManualTxType.CC_BILL -> {
                    Text(
                        text = "Paid from (savings)",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = CampusFoldColors.textMuted
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        bankAccounts.forEach { acc ->
                            val isSelected = selectedAccountId == acc.id
                            FilterChip(
                                selected = isSelected,
                                onClick = { selectedAccountId = acc.id },
                                label = { Text(acc.displayName, fontSize = 12.sp) },
                                colors = primaryChipColors,
                                border = null,
                                shape = RoundedCornerShape(10.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))

                    Text(
                        text = "Card paid (credit card)",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = CampusFoldColors.textMuted
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        creditCards.forEach { card ->
                            val isSelected = selectedToAccountId == card.id
                            FilterChip(
                                selected = isSelected,
                                onClick = { selectedToAccountId = card.id },
                                label = { Text(card.displayName, fontSize = 12.sp) },
                                colors = secondaryChipColors,
                                border = null,
                                shape = RoundedCornerShape(10.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                }
                ManualTxType.TRANSFER -> {
                    Text(
                        text = "From account",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = CampusFoldColors.textMuted
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        activeAccounts.forEach { acc ->
                            val isSelected = selectedAccountId == acc.id
                            FilterChip(
                                selected = isSelected,
                                onClick = { selectedAccountId = acc.id },
                                label = { Text(acc.displayName, fontSize = 12.sp) },
                                colors = primaryChipColors,
                                border = null,
                                shape = RoundedCornerShape(10.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))

                    Text(
                        text = "To account",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = CampusFoldColors.textMuted
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        activeAccounts.filter { it.id != selectedAccountId }.forEach { acc ->
                            val isSelected = selectedToAccountId == acc.id
                            FilterChip(
                                selected = isSelected,
                                onClick = { selectedToAccountId = acc.id },
                                label = { Text(acc.displayName, fontSize = 12.sp) },
                                colors = secondaryChipColors,
                                border = null,
                                shape = RoundedCornerShape(10.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                }
            }

            // Date & Time Picker Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .clickable { openDateTimePicker() }
                    .padding(horizontal = 14.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(
                        Icons.Default.DateRange,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = dateTimeFormatter.format(Date(selectedDateMillis)),
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Text("Change", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Note Field
            OutlinedTextField(
                value = noteText,
                onValueChange = { noteText = it },
                label = { Text("Note (optional)") },
                colors = fieldColors,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(20.dp))

            // Save Button
            var isSubmitting by remember { mutableStateOf(false) }
            val parsedAmountPaise = CurrencyUtils.rupeesToPaise(amountText.toDoubleOrNull() ?: 0.0)
            val hasValidPayer = selectedType != ManualTxType.EXPENSE ||
                expensePayer != ExpensePayer.FRIEND_PAID ||
                selectedPersonId != null ||
                persons.isNotEmpty()
            val hasValidAccounts = when (selectedType) {
                ManualTxType.CC_BILL, ManualTxType.TRANSFER ->
                    selectedAccountId != null && selectedToAccountId != null && selectedAccountId != selectedToAccountId
                else -> true
            }

            Button(
                onClick = {
                    if (isSubmitting) return@Button
                    val amountDouble = amountText.toDoubleOrNull() ?: 0.0
                    val amountPaise = CurrencyUtils.rupeesToPaise(amountDouble)
                    if (amountPaise <= 0L) return@Button
                    if (!hasValidAccounts) return@Button

                    if (selectedType == ManualTxType.EXPENSE && expensePayer == ExpensePayer.FRIEND_PAID) {
                        val personId = selectedPersonId ?: persons.firstOrNull()?.id ?: return@Button
                        val totalBillPaise = totalBillText.toDoubleOrNull()?.let { CurrencyUtils.rupeesToPaise(it) }
                        isSubmitting = true
                        viewModel.addFriendPaidExpense(
                            personId = personId,
                            mySharePaise = amountPaise,
                            totalBillPaise = totalBillPaise,
                            vendor = vendorText.trim(),
                            categoryId = selectedCategoryId,
                            timestamp = selectedDateMillis,
                            note = noteText.trim()
                        )
                    } else {
                        val txType = when (selectedType) {
                            ManualTxType.EXPENSE -> TransactionType.EXPENSE
                            ManualTxType.INCOME -> TransactionType.INCOME
                            ManualTxType.INVESTMENT -> TransactionType.INVESTMENT
                            ManualTxType.CC_BILL -> TransactionType.CC_BILL_TRANSFER
                            ManualTxType.TRANSFER -> TransactionType.OWN_TRANSFER
                        }
                        isSubmitting = true
                        viewModel.addManualTransaction(
                            amountPaise = amountPaise,
                            type = txType,
                            accountId = selectedAccountId,
                            toAccountId = selectedToAccountId,
                            vendor = vendorText.trim(),
                            categoryId = selectedCategoryId,
                            timestamp = selectedDateMillis,
                            note = noteText.trim()
                        )
                    }
                    onDismiss()
                },
                enabled = !isSubmitting && parsedAmountPaise > 0L && hasValidPayer && hasValidAccounts,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    disabledContentColor = CampusFoldColors.textMuted
                ),
                shape = RoundedCornerShape(16.dp)
            ) {
                Text("Save transaction", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }

            Spacer(modifier = Modifier.height(20.dp))
        }
    }

    // Inline Add Friend Dialog
    if (showAddFriendDialog) {
        AlertDialog(
            onDismissRequest = { showAddFriendDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(24.dp),
            title = {
                Text(
                    "Add friend",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = newFriendName,
                        onValueChange = { newFriendName = it },
                        label = { Text("Friend's name") },
                        singleLine = true,
                        colors = fieldColors,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = newFriendAliases,
                        onValueChange = { newFriendAliases = it },
                        label = { Text("SMS/UPI aliases (comma-separated)") },
                        colors = fieldColors,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val name = newFriendName.trim()
                        if (name.isNotBlank()) {
                            scope.launch {
                                val newId = viewModel.createPersonSync(name, newFriendAliases.trim())
                                selectedPersonId = newId
                                showAddFriendDialog = false
                                newFriendName = ""
                                newFriendAliases = ""
                            }
                        }
                    },
                    enabled = newFriendName.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Add", fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddFriendDialog = false }) {
                    Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        )
    }
}
