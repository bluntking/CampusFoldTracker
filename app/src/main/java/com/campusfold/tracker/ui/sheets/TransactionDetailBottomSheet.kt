package com.campusfold.tracker.ui.sheets

import android.util.Log
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.campusfold.tracker.data.entity.*
import com.campusfold.tracker.ui.components.FoldCard
import com.campusfold.tracker.ui.components.MonospaceCurrencyText
import com.campusfold.tracker.ui.components.StatusPill
import com.campusfold.tracker.ui.theme.*
import com.campusfold.tracker.core.money.CurrencyUtils
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransactionDetailBottomSheet(
    transaction: TransactionEntity,
    viewModel: com.campusfold.tracker.ui.TransactionViewModel,
    onDismiss: () -> Unit
) {
    val categories by viewModel.categories.collectAsStateWithLifecycle()
    val accounts by viewModel.accounts.collectAsStateWithLifecycle()
    val vendorMappings by viewModel.vendorMappings.collectAsStateWithLifecycle()
    val allPersons by viewModel.allPersons.collectAsStateWithLifecycle()
    val allTransactions by viewModel.allTransactions.collectAsStateWithLifecycle()
    val splits by viewModel.getSplitsForTransaction(transaction.id).collectAsStateWithLifecycle(initialValue = emptyList())

    TransactionDetailBottomSheet(
        transaction = transaction,
        categories = categories,
        accounts = accounts,
        vendorMappings = vendorMappings,
        allPersons = allPersons,
        allTransactions = allTransactions,
        initialSplits = splits,
        onDismiss = onDismiss,
        onSaveTransaction = { updatedTx, updatedSplits ->
            viewModel.updateTransactionWithSplits(updatedTx, updatedSplits)
            onDismiss()
        },
        onToggleCcBill = {
            viewModel.toggleCcBillTransfer(transaction.id)
            onDismiss()
        },
        onLinkIncomeToExpense = { incomeId, expenseId, offsetAmount ->
            viewModel.linkIncomeToExpense(incomeId, expenseId, offsetAmount)
        },
        onUnlinkTransaction = {
            viewModel.unlinkTransaction(transaction.id)
            onDismiss()
        },
        onMergeWithDuplicate = { survivingId, duplicateId ->
            viewModel.mergeTransactions(survivingId, duplicateId)
        },
        onSaveVendorMapping = { rawVendor, cleanVendor, categoryId ->
            viewModel.saveVendorMapping(rawVendor, cleanVendor, categoryId)
        },
        onDelete = {
            viewModel.deleteTransaction(transaction)
            onDismiss()
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransactionDetailBottomSheet(
    transaction: TransactionEntity,
    categories: List<CategoryEntity>,
    accounts: List<AccountEntity> = emptyList(),
    vendorMappings: List<VendorMappingEntity>,
    allPersons: List<PersonEntity>,
    allTransactions: List<TransactionEntity> = emptyList(),
    initialSplits: List<SplitItemEntity> = emptyList(),
    onDismiss: () -> Unit,
    onSaveTransaction: (updatedTx: TransactionEntity, splits: List<SplitItemEntity>) -> Unit,
    onToggleCcBill: () -> Unit,
    onLinkIncomeToExpense: (incomeId: Long, expenseId: Long, offsetAmount: Double) -> Unit,
    onMergeWithDuplicate: (targetId: Long, duplicateId: Long) -> Unit,
    onUnlinkTransaction: () -> Unit = {},
    onSaveVendorMapping: (rawKeyword: String, friendlyName: String, categoryId: Long?) -> Unit,
    onAddPersonInline: (name: String, aliases: String) -> Unit = { _, _ -> },
    onDeletePersonInline: (PersonEntity) -> Unit = {},
    onDelete: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    // Link Income <-> Expense state
    var showLinkIncomeExpenseDialog by remember(transaction.id) { mutableStateOf(false) }
    var showMergeDuplicateDialog by remember(transaction.id) { mutableStateOf(false) }
    var showDeleteConfirmDialog by remember(transaction.id) { mutableStateOf(false) }

    // Edited fields tracking
    val editedFieldsSet = remember(transaction.editedFields) {
        val set = mutableSetOf<String>()
        try {
            val arr = JSONArray(transaction.editedFields)
            for (i in 0 until arr.length()) set.add(arr.getString(i))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("TransactionDetailSheet", "Failed to parse editedFields JSON", e)
        }
        set
    }

    // Form states
    var amountText by remember(transaction.id) { mutableStateOf(transaction.amount.toString()) }
    var friendlyVendor by remember(transaction.id) { mutableStateOf(transaction.friendlyVendorName) }
    var descriptionText by remember(transaction.id) { mutableStateOf(transaction.description ?: "") }
    var selectedCategoryId by remember(transaction.id) { mutableStateOf(transaction.categoryId) }
    var selectedAccountId by remember(transaction.id) { mutableStateOf(transaction.accountId) }
    var selectedType by remember(transaction.id) { mutableStateOf(transaction.type) }
    var paymentMode by remember(transaction.id) { mutableStateOf(transaction.paymentMode) }
    var showPaidFriendSection by remember(transaction.id) { mutableStateOf(false) }
    var showAccountDropdown by remember(transaction.id) { mutableStateOf(false) }

    // Split state
    var showSplitSection by remember(transaction.id) { mutableStateOf(false) }
    var showFullSplitSheet by remember(transaction.id) { mutableStateOf(false) }
    val splitList = remember(transaction.id) { mutableStateListOf<SplitItemEntity>() }
    var newSplitPersonId by remember(transaction.id) { mutableStateOf(allPersons.firstOrNull()?.id ?: 0L) }
    var newSplitAmountText by remember(transaction.id) { mutableStateOf("") }

    LaunchedEffect(transaction.id, initialSplits) {
        if (initialSplits.isNotEmpty() && splitList.isEmpty()) {
            splitList.addAll(initialSplits)
            showSplitSection = true
        }
    }

    val currentAmount = amountText.toDoubleOrNull() ?: transaction.amount
    val totalSplitOwed = splitList.sumOf { it.amountOwed }
    val mySharePreview = if (selectedType == TransactionType.EXPENSE) {
        (currentAmount - totalSplitOwed).coerceAtLeast(0.0)
    } else {
        currentAmount
    }

    val dateFormat = remember { SimpleDateFormat("dd MMMM yyyy, hh:mm a", Locale.getDefault()) }
    val formattedDate = remember(transaction.timestamp) { dateFormat.format(Date(transaction.timestamp)) }

    // Check if rawMerchant is already in vendor mappings
    val isAlreadyMapped = vendorMappings.any {
        it.rawSmsKeyword.equals(transaction.rawMerchant, ignoreCase = true)
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = MaterialTheme.colorScheme.primary,
        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        focusedTextColor = MaterialTheme.colorScheme.onSurface,
        unfocusedTextColor = MaterialTheme.colorScheme.onSurface
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        dragHandle = {
            BottomSheetDefaults.DragHandle(color = MaterialTheme.colorScheme.outlineVariant)
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp)
                .verticalScroll(rememberScrollState())
        ) {
            // Header: Amount & Status Pills
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Transaction details",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = CampusFoldColors.textMuted
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    MonospaceCurrencyText(
                        amount = currentAmount,
                        fontSize = 28.sp,
                        color = when (selectedType) {
                            TransactionType.INVESTMENT -> MaterialTheme.colorScheme.tertiary
                            TransactionType.CC_BILL_TRANSFER -> CampusFoldColors.ccBill
                            TransactionType.INCOME -> CampusFoldColors.income
                            else -> CampusFoldColors.expense
                        }
                    )
                    Text(
                        text = formattedDate,
                        fontSize = 11.sp,
                        color = CampusFoldColors.textMuted
                    )
                }

                // Type status pill
                StatusPill(
                    text = when (selectedType) {
                        TransactionType.INVESTMENT -> "Investment"
                        TransactionType.CC_BILL_TRANSFER -> "CC bill"
                        TransactionType.INCOME -> "Income"
                        TransactionType.SPLIT_SETTLEMENT -> "Settlement"
                        TransactionType.OWN_TRANSFER -> "Self transfer"
                        TransactionType.REFUND -> "Refund"
                        TransactionType.ATM -> "ATM"
                        TransactionType.EMI -> "EMI"
                        TransactionType.EXPENSE -> "Expense"
                    },
                    bgColor = when (selectedType) {
                        TransactionType.INVESTMENT -> MaterialTheme.colorScheme.tertiaryContainer
                        TransactionType.CC_BILL_TRANSFER -> CampusFoldColors.ccBillContainer
                        TransactionType.INCOME -> CampusFoldColors.incomeContainer
                        else -> CampusFoldColors.expenseContainer
                    },
                    textColor = when (selectedType) {
                        TransactionType.INVESTMENT -> MaterialTheme.colorScheme.onTertiaryContainer
                        TransactionType.CC_BILL_TRANSFER -> CampusFoldColors.onCcBillContainer
                        TransactionType.INCOME -> CampusFoldColors.onIncomeContainer
                        else -> CampusFoldColors.onExpenseContainer
                    }
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            // 1-Tap Toggle CC_BILL_TRANSFER Card
            FoldCard(
                cornerRadius = 18.dp,
                containerColor = if (selectedType == TransactionType.CC_BILL_TRANSFER) {
                    CampusFoldColors.ccBillContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLow
                },
                borderColor = Color.Transparent,
                onClick = {
                    selectedType = if (selectedType == TransactionType.CC_BILL_TRANSFER) {
                        TransactionType.EXPENSE
                    } else {
                        TransactionType.CC_BILL_TRANSFER
                    }
                    onToggleCcBill()
                }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.SwapHoriz,
                        contentDescription = null,
                        tint = if (selectedType == TransactionType.CC_BILL_TRANSFER) {
                            CampusFoldColors.onCcBillContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (selectedType == TransactionType.CC_BILL_TRANSFER) {
                                "Credit card bill transfer (active)"
                            } else {
                                "Mark as credit card bill payment"
                            },
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            color = if (selectedType == TransactionType.CC_BILL_TRANSFER) {
                                CampusFoldColors.onCcBillContainer
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            }
                        )
                        Text(
                            text = "Excludes row from monthly spend, charts, and budget limits",
                            fontSize = 11.sp,
                            color = if (selectedType == TransactionType.CC_BILL_TRANSFER) {
                                CampusFoldColors.onCcBillContainer.copy(alpha = 0.85f)
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
            }

            // Unlink or Map Reimbursement Card
            val isLinkedIncome = transaction.linkedExpenseId != null ||
                transaction.description?.contains("LINKED_TO_EXPENSE") == true ||
                transaction.friendlyVendorName.startsWith("Reimbursement for", ignoreCase = true)
            val isLinkedExpense = transaction.linkedIncomeId != null ||
                transaction.description?.contains("LINKED_INCOME") == true

            // Map Income to Expense / Offset with Income Card (when not yet linked)
            if (allTransactions.isNotEmpty() && !isLinkedIncome && !isLinkedExpense) {
                Spacer(modifier = Modifier.height(10.dp))
                if (selectedType == TransactionType.INCOME) {
                    FoldCard(
                        cornerRadius = 18.dp,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
                        onClick = { showLinkIncomeExpenseDialog = true }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Link,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Link to an expense (reimbursement)",
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Friend paid back? Link to the expense you covered to reduce your share.",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(
                                imageVector = Icons.Default.ChevronRight,
                                contentDescription = null,
                                tint = CampusFoldColors.textMuted,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                } else if (selectedType == TransactionType.EXPENSE) {
                    FoldCard(
                        cornerRadius = 18.dp,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        borderColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.35f),
                        onClick = { showLinkIncomeExpenseDialog = true }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.AttachMoney,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Offset with income or friend payment",
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Link an incoming transfer directly to reduce your true share of this bill.",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(
                                imageVector = Icons.Default.ChevronRight,
                                contentDescription = null,
                                tint = CampusFoldColors.textMuted,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            // Unlink Reimbursement Card (when already linked)
            if (isLinkedIncome || isLinkedExpense) {
                Spacer(modifier = Modifier.height(10.dp))
                FoldCard(
                    cornerRadius = 18.dp,
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    borderColor = Color.Transparent,
                    onClick = {
                        onUnlinkTransaction()
                    }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.LinkOff,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Unlink reimbursement",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Text(
                                text = if (isLinkedIncome) {
                                    "Restore this row to normal income and reinstate original expense share."
                                } else {
                                    "Remove income offset and restore full share on this expense."
                                },
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f)
                            )
                        }
                    }
                }
            }

            // Mark as Duplicate & Merge Card
            if (allTransactions.size > 1) {
                Spacer(modifier = Modifier.height(10.dp))
                FoldCard(
                    cornerRadius = 18.dp,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    borderColor = Color.Transparent,
                    onClick = { showMergeDuplicateDialog = true }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.CallMerge,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Mark as duplicate and merge",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Merge this into another transaction. Notes, links, and splits combine.",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Icon(
                            imageVector = Icons.Default.ChevronRight,
                            contentDescription = null,
                            tint = CampusFoldColors.textMuted,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            // Paid Friend for My Share Card
            if (selectedType == TransactionType.EXPENSE) {
                Spacer(modifier = Modifier.height(10.dp))
                FoldCard(
                    cornerRadius = 18.dp,
                    containerColor = if (showPaidFriendSection) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    },
                    borderColor = Color.Transparent,
                    onClick = { showPaidFriendSection = !showPaidFriendSection }
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        val headerTextColor = if (showPaidFriendSection) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        }
                        val subTextColor = if (showPaidFriendSection) {
                            MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Handshake,
                                contentDescription = null,
                                tint = if (showPaidFriendSection) MaterialTheme.colorScheme.onPrimaryContainer else CampusFoldColors.warn
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Paid friend for my share",
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp,
                                    color = headerTextColor
                                )
                                Text(
                                    text = "Assign to a friend and pick the true expense category.",
                                    fontSize = 11.sp,
                                    color = subTextColor
                                )
                            }
                            Icon(
                                imageVector = if (showPaidFriendSection) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = null,
                                tint = subTextColor,
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        if (showPaidFriendSection) {
                            Spacer(modifier = Modifier.height(12.dp))
                            HorizontalDivider(color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.16f))
                            Spacer(modifier = Modifier.height(10.dp))

                            Text(
                                "Which friend did you pay?",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = subTextColor
                            )
                            Spacer(modifier = Modifier.height(6.dp))

                            if (allPersons.isEmpty()) {
                                Text(
                                    text = "No friends added yet. Add friends in the Splits tab to pick them.",
                                    fontSize = 11.sp,
                                    color = subTextColor
                                )
                            } else {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    items(allPersons, key = { it.id }) { friend ->
                                        val isCurrentFriend = friendlyVendor.contains(friend.name, ignoreCase = true)
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(
                                                    if (isCurrentFriend) CampusFoldColors.warnContainer
                                                    else MaterialTheme.colorScheme.surfaceContainerLow
                                                )
                                                .clickable {
                                                    friendlyVendor = "Paid to ${friend.name} (My Share)"
                                                    if (descriptionText.isBlank()) {
                                                        descriptionText = "My share paid to ${friend.name}"
                                                    }
                                                }
                                                .padding(horizontal = 10.dp, vertical = 7.dp)
                                        ) {
                                            Text(
                                                text = friend.name,
                                                fontSize = 11.sp,
                                                fontWeight = if (isCurrentFriend) FontWeight.SemiBold else FontWeight.Medium,
                                                color = if (isCurrentFriend) CampusFoldColors.onWarnContainer else MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                "What was your share for?",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = subTextColor
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(categories, key = { it.id }) { cat ->
                                    val isSelected = selectedCategoryId == cat.id
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(
                                                if (isSelected) MaterialTheme.colorScheme.primary
                                                else MaterialTheme.colorScheme.surfaceContainerLow
                                            )
                                            .clickable {
                                                selectedCategoryId = cat.id
                                                if (descriptionText.isBlank() || descriptionText.startsWith("My share")) {
                                                    val friendPart = friendlyVendor.removePrefix("Paid to ").removeSuffix(" (My Share)")
                                                    descriptionText = if (friendPart.isNotBlank() && friendPart != friendlyVendor) {
                                                        "My share to $friendPart for ${cat.name}"
                                                    } else {
                                                        "My share for ${cat.name}"
                                                    }
                                                }
                                            }
                                            .padding(horizontal = 10.dp, vertical = 7.dp)
                                    ) {
                                        Text(
                                            text = cat.name,
                                            fontSize = 11.sp,
                                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                            color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Edit Fields Section
            Text(
                text = "Details",
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = CampusFoldColors.textMuted
            )
            Spacer(modifier = Modifier.height(8.dp))

            // Amount field
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Amount (₹)", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                    EditedBadge("amount", editedFieldsSet)
                }
                Spacer(modifier = Modifier.height(4.dp))
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    textStyle = TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 16.sp,
                        fontFeatureSettings = "tnum",
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Vendor Name field
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Friendly vendor name", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                    EditedBadge("friendlyVendorName", editedFieldsSet)
                }
                Spacer(modifier = Modifier.height(4.dp))
                OutlinedTextField(
                    value = friendlyVendor,
                    onValueChange = { friendlyVendor = it },
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Note / Description field
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Note (optional)", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                    EditedBadge("description", editedFieldsSet)
                }
                Spacer(modifier = Modifier.height(4.dp))
                OutlinedTextField(
                    value = descriptionText,
                    onValueChange = { descriptionText = it },
                    placeholder = {
                        Text(
                            "e.g. Dinner with Rahul at BBQ Nation, hostel groceries",
                            color = CampusFoldColors.textMuted,
                            fontSize = 12.sp
                        )
                    },
                    colors = fieldColors,
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                )
            }

            // Save as Vendor Mapping for future SMS
            if (!isAlreadyMapped && transaction.rawMerchant.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                FoldCard(
                    cornerRadius = 14.dp,
                    containerColor = CampusFoldColors.warnContainer,
                    borderColor = Color.Transparent,
                    onClick = {
                        onSaveVendorMapping(transaction.rawMerchant, friendlyVendor, selectedCategoryId)
                    }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Save,
                            contentDescription = null,
                            tint = CampusFoldColors.onWarnContainer,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Always map '${transaction.rawMerchant}' → '$friendlyVendor' for future SMS",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = CampusFoldColors.onWarnContainer
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Account Picker
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Account",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = CampusFoldColors.textMuted
                )
                EditedBadge("accountId", editedFieldsSet)
            }
            Spacer(modifier = Modifier.height(6.dp))

            val currentAccount = accounts.find { it.id == selectedAccountId }
            val accountLabel = currentAccount?.let { "${it.name} (${it.bankName})" }
                ?: if (paymentMode.isNotBlank()) paymentMode else "Unassigned / Cash"

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .clickable { showAccountDropdown = true }
                    .padding(horizontal = 14.dp, vertical = 14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.AccountBalance,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = accountLabel,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Icon(
                        imageVector = Icons.Default.ArrowDropDown,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                DropdownMenu(
                    expanded = showAccountDropdown,
                    onDismissRequest = { showAccountDropdown = false },
                    modifier = Modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest)
                ) {
                    DropdownMenuItem(
                        text = { Text("Unassigned / Cash", color = MaterialTheme.colorScheme.onSurfaceVariant) },
                        onClick = {
                            selectedAccountId = null
                            paymentMode = "Cash/Manual"
                            showAccountDropdown = false
                        }
                    )
                    accounts.forEach { acc ->
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(acc.name, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                                    Text("${acc.bankName} • ${acc.accountType}", fontSize = 10.sp, color = CampusFoldColors.textMuted)
                                }
                            },
                            onClick = {
                                selectedAccountId = acc.id
                                paymentMode = acc.name
                                showAccountDropdown = false
                            }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Transaction Type Picker
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Transaction type",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = CampusFoldColors.textMuted
                )
                EditedBadge("type", editedFieldsSet)
            }
            Spacer(modifier = Modifier.height(6.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val types = listOf(
                    TransactionType.EXPENSE to "Expense",
                    TransactionType.INCOME to "Income",
                    TransactionType.INVESTMENT to "Investment",
                    TransactionType.OWN_TRANSFER to "Own transfer",
                    TransactionType.CC_BILL_TRANSFER to "CC bill",
                    TransactionType.SPLIT_SETTLEMENT to "Settlement"
                )
                items(types, key = { it.first.name }) { (type, label) ->
                    val isSelected = selectedType == type
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (isSelected) MaterialTheme.colorScheme.secondaryContainer
                                else MaterialTheme.colorScheme.surfaceContainerLow
                            )
                            .clickable { selectedType = type }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = label,
                            fontSize = 12.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Category Picker
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Category",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = CampusFoldColors.textMuted
                )
                EditedBadge("categoryId", editedFieldsSet)
            }
            Spacer(modifier = Modifier.height(6.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(categories, key = { it.id }) { cat ->
                    val isSelected = selectedCategoryId == cat.id
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (isSelected) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceContainerLow
                            )
                            .clickable { selectedCategoryId = cat.id }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = cat.name,
                            fontSize = 12.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Split Expense Section
            FoldCard(
                cornerRadius = 18.dp,
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                borderColor = Color.Transparent
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showSplitSection = !showSplitSection },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Default.Group,
                                contentDescription = null,
                                tint = CampusFoldColors.warn,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Split expense with friends",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Icon(
                            imageVector = if (showSplitSection) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (showSplitSection) {
                        Spacer(modifier = Modifier.height(12.dp))

                        // Quick action to launch Full Equal / Custom Split Tool
                        Button(
                            onClick = { showFullSplitSheet = true },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CampusFoldColors.warnContainer,
                                contentColor = CampusFoldColors.onWarnContainer
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(40.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.CallSplit,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Equal and custom split calculator",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        // Current split list
                        if (splitList.isNotEmpty()) {
                            splitList.forEachIndexed { index, split ->
                                val personName = allPersons.find { it.id == split.personId }?.name ?: "Friend"
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = personName,
                                        fontSize = 13.sp,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        MonospaceCurrencyText(
                                            amount = split.amountOwed,
                                            fontSize = 13.sp,
                                            color = CampusFoldColors.warn
                                        )
                                        IconButton(
                                            onClick = { splitList.removeAt(index) }
                                        ) {
                                            Icon(
                                                Icons.Default.Close,
                                                contentDescription = "Remove",
                                                tint = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant,
                                modifier = Modifier.padding(vertical = 8.dp)
                            )
                        }

                        // Add new split
                        if (allPersons.isNotEmpty()) {
                            var showPersonDropdown by remember { mutableStateOf(false) }
                            val currentPerson = allPersons.find { it.id == newSplitPersonId } ?: allPersons.first()

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                // Friend selector dropdown (48.dp height)
                                Box(
                                    modifier = Modifier
                                        .weight(1.2f)
                                        .height(48.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(MaterialTheme.colorScheme.surfaceContainer)
                                        .clickable { showPersonDropdown = true }
                                        .padding(horizontal = 10.dp),
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = currentPerson.name,
                                            fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Icon(
                                            Icons.Default.ArrowDropDown,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }

                                    DropdownMenu(
                                        expanded = showPersonDropdown,
                                        onDismissRequest = { showPersonDropdown = false },
                                        modifier = Modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest)
                                    ) {
                                        allPersons.forEach { person ->
                                            DropdownMenuItem(
                                                text = {
                                                    Text(
                                                        text = person.name,
                                                        fontSize = 12.sp,
                                                        color = if (person.id == currentPerson.id) CampusFoldColors.warn else MaterialTheme.colorScheme.onSurface
                                                    )
                                                },
                                                onClick = {
                                                    newSplitPersonId = person.id
                                                    showPersonDropdown = false
                                                }
                                            )
                                        }
                                    }
                                }

                                // Owed Amount Input (48.dp height)
                                OutlinedTextField(
                                    value = newSplitAmountText,
                                    onValueChange = { newSplitAmountText = it },
                                    placeholder = { Text("Owed ₹", fontSize = 11.sp, color = CampusFoldColors.textMuted) },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp),
                                    shape = RoundedCornerShape(10.dp),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                                        focusedBorderColor = CampusFoldColors.warn,
                                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                                        focusedTextColor = MaterialTheme.colorScheme.onSurface,
                                        unfocusedTextColor = MaterialTheme.colorScheme.onSurface
                                    ),
                                    textStyle = TextStyle(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        fontFeatureSettings = "tnum",
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                )

                                // Add Button (48.dp square)
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(CampusFoldColors.warnContainer)
                                        .clickable {
                                            val owed = newSplitAmountText.toDoubleOrNull() ?: 0.0
                                            if (owed > 0) {
                                                splitList.add(
                                                    SplitItemEntity(
                                                        transactionId = transaction.id,
                                                        personId = currentPerson.id,
                                                        amountOwed = owed
                                                    )
                                                )
                                                newSplitAmountText = ""
                                            }
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        Icons.Default.Add,
                                        contentDescription = "Add split",
                                        tint = CampusFoldColors.onWarnContainer,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        } else {
                            Text(
                                text = "Add friends in the Splits tab to split expenses.",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "My true share",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            MonospaceCurrencyText(
                                amount = mySharePreview,
                                fontSize = 14.sp,
                                color = CampusFoldColors.income
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Raw SMS preview info
            if (!transaction.rawSms.isNullOrBlank()) {
                Text(
                    text = "Original bank SMS",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = CampusFoldColors.textMuted
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = transaction.rawSms,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 16.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .padding(10.dp)
                )
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Save & Delete Action Buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Delete
                OutlinedButton(
                    onClick = { showDeleteConfirmDialog = true },
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                ) {
                    Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Delete", fontWeight = FontWeight.SemiBold)
                }

                // Save
                Button(
                    onClick = {
                        val finalAmount = amountText.toDoubleOrNull() ?: transaction.amount
                        val finalAmountPaise = CurrencyUtils.rupeesToPaise(finalAmount)
                        val editedSet = mutableSetOf<String>()
                        try {
                            val arr = JSONArray(transaction.editedFields)
                            for (i in 0 until arr.length()) editedSet.add(arr.getString(i))
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.w("TransactionDetailSheet", "Failed to parse editedFields JSON", e)
                        }

                        if (finalAmountPaise != transaction.amountPaise) editedSet.add("amount")
                        if (friendlyVendor.trim() != transaction.friendlyVendorName) editedSet.add("friendlyVendorName")
                        if (selectedCategoryId != transaction.categoryId) editedSet.add("categoryId")
                        if (selectedAccountId != transaction.accountId) {
                            editedSet.add("accountId")
                            editedSet.add("paymentMode")
                        }
                        if (selectedType != transaction.type) editedSet.add("type")
                        if (paymentMode != transaction.paymentMode) editedSet.add("paymentMode")
                        if (descriptionText.trim().ifBlank { null } != transaction.description) editedSet.add("description")

                        val updated = transaction.copy(
                            amountPaise = finalAmountPaise,
                            friendlyVendorName = friendlyVendor.trim(),
                            categoryId = selectedCategoryId,
                            accountId = selectedAccountId,
                            type = selectedType,
                            paymentMode = paymentMode,
                            description = descriptionText.trim().ifBlank { null },
                            editedFields = JSONArray(editedSet.toList()).toString()
                        )
                        onSaveTransaction(updated, splitList.toList())
                        onDismiss()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1.5f)
                        .height(50.dp)
                ) {
                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Save changes", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }

    // Delete Confirmation Dialog
    if (showDeleteConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirmDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(24.dp),
            title = {
                Text(
                    text = "Delete transaction?",
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.error
                )
            },
            text = {
                Text(
                    text = "Delete this transaction of ₹$currentAmount? You can undo right after.",
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirmDialog = false
                        onDelete()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Delete", fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirmDialog = false }) {
                    Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        )
    }

    // Merge Duplicate Transaction Dialog
    if (showMergeDuplicateDialog) {
        MergeDuplicateTransactionDialog(
            currentTransaction = transaction,
            allTransactions = allTransactions,
            onDismiss = { showMergeDuplicateDialog = false },
            onConfirmMerge = { targetId ->
                onMergeWithDuplicate(targetId, transaction.id)
                showMergeDuplicateDialog = false
                onDismiss()
            }
        )
    }

    if (showFullSplitSheet) {
        SplitExpenseSheet(
            transaction = transaction.copy(amountPaise = CurrencyUtils.rupeesToPaise(currentAmount)),
            allPersons = allPersons,
            onDismiss = { showFullSplitSheet = false },
            onSaveSplits = { newSplits ->
                splitList.clear()
                splitList.addAll(newSplits)
                showFullSplitSheet = false
            },
            onAddPersonInline = onAddPersonInline,
            onDeletePersonInline = onDeletePersonInline
        )
    }

    if (showLinkIncomeExpenseDialog) {
        LinkIncomeExpenseDialog(
            currentTransaction = transaction,
            allTransactions = allTransactions,
            onDismiss = { showLinkIncomeExpenseDialog = false },
            onConfirmLink = { incomeId, expenseId, offsetAmount ->
                onLinkIncomeToExpense(incomeId, expenseId, offsetAmount)
                showLinkIncomeExpenseDialog = false
                onDismiss()
            }
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Map Income <-> Expense Manual Linking Dialog
// ─────────────────────────────────────────────────────────────────────────────

@Composable
fun LinkIncomeExpenseDialog(
    currentTransaction: TransactionEntity,
    allTransactions: List<TransactionEntity>,
    onDismiss: () -> Unit,
    onConfirmLink: (incomeId: Long, expenseId: Long, offsetAmount: Double) -> Unit
) {
    val isCurrentIncome = currentTransaction.type == TransactionType.INCOME
    val candidateType = if (isCurrentIncome) TransactionType.EXPENSE else TransactionType.INCOME

    var searchQuery by remember { mutableStateOf("") }
    val candidates = remember(allTransactions, candidateType, searchQuery) {
        allTransactions.filter { tx ->
            tx.id != currentTransaction.id &&
                tx.type == candidateType &&
                (if (isCurrentIncome) tx.myActualShare > 0.01 else true) &&
                (searchQuery.isBlank() ||
                    tx.friendlyVendorName.contains(searchQuery, ignoreCase = true) ||
                    tx.rawMerchant.contains(searchQuery, ignoreCase = true) ||
                    tx.amount.toString().contains(searchQuery))
        }.sortedByDescending { it.timestamp }
    }

    var selectedCandidate by remember { mutableStateOf<TransactionEntity?>(candidates.firstOrNull()) }
    var offsetAmountText by remember(selectedCandidate) {
        val initialOffset = if (selectedCandidate != null) {
            if (isCurrentIncome) {
                minOf(currentTransaction.amount, selectedCandidate!!.myActualShare)
            } else {
                minOf(selectedCandidate!!.amount, currentTransaction.myActualShare)
            }
        } else currentTransaction.amount
        mutableStateOf(String.format(Locale.US, "%.2f", initialOffset))
    }

    val dateFormat = remember { SimpleDateFormat("dd MMM yyyy", Locale.getDefault()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(24.dp),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Link,
                    contentDescription = null,
                    tint = if (isCurrentIncome) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (isCurrentIncome) "Link to an expense" else "Offset with income",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = if (isCurrentIncome) {
                        "Select the expense that this incoming payment (₹${currentTransaction.amount.toInt()}) reimburses. Your share of the expense will be reduced."
                    } else {
                        "Select the incoming payment that reimburses this expense (share: ₹${currentTransaction.myActualShare.toInt()})."
                    },
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // Search field
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search payee, vendor, or amount...", fontSize = 11.sp, color = CampusFoldColors.textMuted) },
                    singleLine = true,
                    leadingIcon = {
                        Icon(Icons.Default.Search, contentDescription = null, tint = CampusFoldColors.textMuted, modifier = Modifier.size(16.dp))
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        focusedBorderColor = MaterialTheme.colorScheme.secondary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                        focusedTextColor = MaterialTheme.colorScheme.onSurface,
                        unfocusedTextColor = MaterialTheme.colorScheme.onSurface
                    )
                )

                Text(
                    text = if (isCurrentIncome) "Recent expenses (${candidates.size})" else "Recent incomes (${candidates.size})",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = CampusFoldColors.textMuted
                )

                if (candidates.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (isCurrentIncome) "No eligible expenses found." else "No eligible incoming payments found.",
                            fontSize = 12.sp,
                            color = CampusFoldColors.textMuted
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 180.dp, max = 340.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        candidates.take(25).forEach { candidate ->
                            val isSelected = selectedCandidate?.id == candidate.id
                            val highlightColor = if (isCurrentIncome) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(
                                        if (isSelected) MaterialTheme.colorScheme.surfaceContainerLow
                                        else MaterialTheme.colorScheme.surfaceContainer
                                    )
                                    .border(
                                        1.dp,
                                        if (isSelected) highlightColor else Color.Transparent,
                                        RoundedCornerShape(12.dp)
                                    )
                                    .clickable { selectedCandidate = candidate }
                                    .padding(horizontal = 10.dp, vertical = 8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = candidate.friendlyVendorName.ifBlank { candidate.rawMerchant },
                                            fontSize = 12.sp,
                                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${dateFormat.format(Date(candidate.timestamp))} • ${candidate.paymentMode}",
                                            fontSize = 10.sp,
                                            color = CampusFoldColors.textMuted
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Column(horizontalAlignment = Alignment.End) {
                                        MonospaceCurrencyText(
                                            amount = candidate.amount,
                                            fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        if (candidate.type == TransactionType.EXPENSE) {
                                            Text(
                                                text = "Share: ₹${candidate.myActualShare.toInt()}",
                                                fontSize = 10.sp,
                                                fontFamily = FontFamily.Monospace,
                                                color = CampusFoldColors.warn,
                                                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // If candidate is selected: Calculation Preview
                if (selectedCandidate != null) {
                    val candidate = selectedCandidate!!
                    val expenseTx = if (isCurrentIncome) candidate else currentTransaction
                    val parsedOffset = offsetAmountText.toDoubleOrNull() ?: 0.0
                    val newShare = (expenseTx.myActualShare - parsedOffset).coerceAtLeast(0.0)

                    FoldCard(
                        cornerRadius = 14.dp,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        borderColor = Color.Transparent
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Offset amount (₹)", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                OutlinedTextField(
                                    value = offsetAmountText,
                                    onValueChange = { offsetAmountText = it },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    modifier = Modifier
                                        .width(120.dp)
                                        .heightIn(min = 48.dp),
                                    shape = RoundedCornerShape(10.dp),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                                        focusedBorderColor = MaterialTheme.colorScheme.secondary,
                                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                                        focusedTextColor = MaterialTheme.colorScheme.onSurface,
                                        unfocusedTextColor = MaterialTheme.colorScheme.onSurface
                                    ),
                                    textStyle = TextStyle(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        fontFeatureSettings = "tnum",
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                )
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Original share", fontSize = 11.sp, color = CampusFoldColors.textMuted)
                                Text(
                                    "₹${expenseTx.myActualShare.toInt()}",
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("New share after offset", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = CampusFoldColors.income)
                                Text(
                                    "₹${newShare.toInt()}",
                                    fontSize = 13.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.SemiBold,
                                    color = CampusFoldColors.income,
                                    style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (selectedCandidate != null) {
                        val offset = offsetAmountText.toDoubleOrNull() ?: 0.0
                        if (offset > 0.0) {
                            val incomeId = if (isCurrentIncome) currentTransaction.id else selectedCandidate!!.id
                            val expenseId = if (isCurrentIncome) selectedCandidate!!.id else currentTransaction.id
                            onConfirmLink(incomeId, expenseId, offset)
                        }
                    }
                },
                enabled = selectedCandidate != null && (offsetAmountText.toDoubleOrNull() ?: 0.0) > 0.0,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isCurrentIncome) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                    contentColor = if (isCurrentIncome) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondary
                ),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Confirm link", fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    )
}

@Composable
private fun EditedBadge(field: String, editedSet: Set<String>) {
    if (editedSet.contains(field)) {
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = "Edited",
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = CampusFoldColors.warn
        )
    }
}

@Composable
fun MergeDuplicateTransactionDialog(
    currentTransaction: TransactionEntity,
    allTransactions: List<TransactionEntity>,
    onDismiss: () -> Unit,
    onConfirmMerge: (targetId: Long) -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    val candidates = remember(allTransactions, searchQuery) {
        allTransactions.filter { tx ->
            tx.id != currentTransaction.id &&
                (searchQuery.isBlank() ||
                    tx.friendlyVendorName.contains(searchQuery, ignoreCase = true) ||
                    tx.rawMerchant.contains(searchQuery, ignoreCase = true) ||
                    tx.amount.toString().contains(searchQuery) ||
                    (tx.description ?: "").contains(searchQuery, ignoreCase = true))
        }.sortedByDescending { it.timestamp }
    }

    var selectedCandidate by remember { mutableStateOf<TransactionEntity?>(candidates.firstOrNull()) }
    var showConfirmMergeDialog by remember { mutableStateOf(false) }
    val dateFormat = remember { SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(24.dp),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.CallMerge,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Merge with duplicate",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Select the surviving transaction. This transaction (₹${currentTransaction.amount.toInt()} · ${currentTransaction.friendlyVendorName}) will be merged into it, combining notes and splits.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // Search field
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search by vendor, note, or amount...", fontSize = 11.sp, color = CampusFoldColors.textMuted) },
                    singleLine = true,
                    leadingIcon = {
                        Icon(Icons.Default.Search, contentDescription = null, tint = CampusFoldColors.textMuted, modifier = Modifier.size(16.dp))
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        focusedBorderColor = MaterialTheme.colorScheme.secondary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                        focusedTextColor = MaterialTheme.colorScheme.onSurface,
                        unfocusedTextColor = MaterialTheme.colorScheme.onSurface
                    )
                )

                Text(
                    text = "Candidate transactions (${candidates.size})",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = CampusFoldColors.textMuted
                )

                if (candidates.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "No matching transactions found.",
                            fontSize = 12.sp,
                            color = CampusFoldColors.textMuted
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 240.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        candidates.take(30).forEach { candidate ->
                            val isSelected = selectedCandidate?.id == candidate.id
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(
                                        if (isSelected) MaterialTheme.colorScheme.surfaceContainerLow
                                        else MaterialTheme.colorScheme.surfaceContainer
                                    )
                                    .border(
                                        1.dp,
                                        if (isSelected) MaterialTheme.colorScheme.secondary else Color.Transparent,
                                        RoundedCornerShape(12.dp)
                                    )
                                    .clickable { selectedCandidate = candidate }
                                    .padding(horizontal = 10.dp, vertical = 8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = candidate.friendlyVendorName.ifBlank { candidate.rawMerchant },
                                            fontSize = 12.sp,
                                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${dateFormat.format(Date(candidate.timestamp))} • ${candidate.paymentMode}",
                                            fontSize = 10.sp,
                                            color = CampusFoldColors.textMuted
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    MonospaceCurrencyText(
                                        amount = candidate.amount,
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.secondary
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (selectedCandidate != null) {
                        showConfirmMergeDialog = true
                    }
                },
                enabled = selectedCandidate != null,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.secondary,
                    contentColor = MaterialTheme.colorScheme.onSecondary
                ),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Select and merge", fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    )

    if (showConfirmMergeDialog && selectedCandidate != null) {
        val target = selectedCandidate!!
        AlertDialog(
            onDismissRequest = { showConfirmMergeDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(24.dp),
            title = {
                Text("Confirm duplicate merge", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.secondary)
            },
            text = {
                Text(
                    "Merge this transaction into '${target.friendlyVendorName}' (₹${target.amount})?\n\nNotes and split bills will move to the surviving transaction, and the duplicate will be deleted.",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showConfirmMergeDialog = false
                        onConfirmMerge(target.id)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.secondary,
                        contentColor = MaterialTheme.colorScheme.onSecondary
                    ),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Confirm merge", fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmMergeDialog = false }) {
                    Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        )
    }
}
