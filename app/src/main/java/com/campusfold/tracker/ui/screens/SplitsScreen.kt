package com.campusfold.tracker.ui.screens

import android.app.DatePickerDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.campusfold.tracker.R
import com.campusfold.tracker.data.entity.AccountEntity
import com.campusfold.tracker.data.entity.PersonEntity
import com.campusfold.tracker.data.entity.SplitDirection
import com.campusfold.tracker.data.model.PersonWithBalance
import com.campusfold.tracker.data.model.RepaymentResult
import com.campusfold.tracker.data.model.UnsettledBillItem
import com.campusfold.tracker.ui.TransactionViewModel
import com.campusfold.tracker.ui.components.FoldCard
import com.campusfold.tracker.ui.components.MonospaceCurrencyText
import com.campusfold.tracker.ui.components.StatusPill
import com.campusfold.tracker.ui.theme.*
import com.campusfold.tracker.core.money.CurrencyUtils
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Composable
fun SplitsScreen(
    viewModel: TransactionViewModel,
    onAddFriendPaidExpense: () -> Unit = {}
) {
    val personsWithBalances by viewModel.personsWithBalances.collectAsStateWithLifecycle()
    val allUnsettledBills by viewModel.allUnsettledBills.collectAsStateWithLifecycle()
    val pendingSuggestions by viewModel.pendingSuggestions.collectAsStateWithLifecycle()
    val unallocatedCredits by viewModel.unallocatedHiddenSenderCredits.collectAsStateWithLifecycle()
    val accounts by viewModel.accounts.collectAsStateWithLifecycle()

    val totalOwedToMe = personsWithBalances.sumOf { it.totalOwedToMePaise } / 100.0
    val totalOwedByMe = personsWithBalances.sumOf { it.totalOwedByMePaise } / 100.0

    // Dialog states
    var showAddFriendDialog by remember { mutableStateOf(false) }
    var friendToEdit by remember { mutableStateOf<PersonEntity?>(null) }
    var friendToReceiveFrom by remember { mutableStateOf<PersonWithBalance?>(null) }
    var friendToRepay by remember { mutableStateOf<PersonWithBalance?>(null) }
    var overpaymentPrompt by remember { mutableStateOf<Pair<Double, String>?>(null) }
    var repaymentFeedbackMessage by remember { mutableStateOf<String?>(null) }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(repaymentFeedbackMessage) {
        repaymentFeedbackMessage?.let {
            snackbarHostState.showSnackbar(it)
            repaymentFeedbackMessage = null
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
        ) {
            Spacer(modifier = Modifier.height(16.dp))

            // Top Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "CAMPUS SPLITS",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Friend Balances & Debts",
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() }
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedButton(
                        onClick = onAddFriendPaidExpense,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.heightIn(min = 40.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.primary
                        ),
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f))
                    ) {
                        Icon(
                            Icons.Default.ReceiptLong,
                            contentDescription = "Friend Paid",
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            "+ Friend Paid",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    FilledIconButton(
                        onClick = { showAddFriendDialog = true },
                        modifier = Modifier.size(48.dp),
                        shape = RoundedCornerShape(10.dp),
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.secondary,
                            contentColor = MaterialTheme.colorScheme.background
                        )
                    ) {
                        Icon(
                            Icons.Default.PersonAdd,
                            contentDescription = "Add Friend",
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // 1-Tap Pending Settlement Confirmation Banners (both OWED_TO_ME and OWED_BY_ME)
            if (pendingSuggestions.isNotEmpty()) {
                pendingSuggestions.forEach { suggestion ->
                    val friend = personsWithBalances.find { it.id == suggestion.suggestedPersonId }
                    val friendName = friend?.name ?: "Friend"
                    val isRepayment = suggestion.direction == SplitDirection.OWED_BY_ME

                    FoldCard(
                        containerColor = if (isRepayment) CampusFoldColors.warnContainer else CampusFoldColors.incomeContainer,
                        borderColor = (if (isRepayment) CampusFoldColors.warn else MaterialTheme.colorScheme.primary).copy(alpha = 0.6f)
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Default.Verified,
                                    contentDescription = null,
                                    tint = if (isRepayment) CampusFoldColors.warn else MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (isRepayment) "OUTGOING REPAYMENT SUGGESTION" else "SMART CREDIT SETTLEMENT MATCH",
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp,
                                    color = if (isRepayment) CampusFoldColors.warn else MaterialTheme.colorScheme.primary
                                )
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            val messageText = if (isRepayment) {
                                "Paid ₹${suggestion.amount} to '${suggestion.detectedSenderName}'. Mark debt to $friendName as repaid?"
                            } else {
                                val pendingBalance = friend?.totalOwedToMe ?: 0.0
                                "Received ₹${suggestion.amount} from '${suggestion.detectedSenderName}'. Apply to $friendName's ₹${pendingBalance.toInt()} balance?"
                            }
                            Text(
                                text = messageText,
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        viewModel.confirmAndSaveAlias(suggestion.id)
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (isRepayment) CampusFoldColors.warn else MaterialTheme.colorScheme.primary,
                                        contentColor = if (isRepayment) (if (CampusFoldColors.isDark) Color(0xFF1A1200) else Color.White) else MaterialTheme.colorScheme.onPrimary
                                    ),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.heightIn(min = 36.dp)
                                ) {
                                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Accept", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                                OutlinedButton(
                                    onClick = { viewModel.dismissSettlementSuggestion(suggestion.id) },
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.heightIn(min = 36.dp),
                                    border = ButtonDefaults.outlinedButtonBorder.copy(
                                        brush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.outlineVariant)
                                    )
                                ) {
                                    Text("Decline", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }

            // Unallocated Hidden Sender Gmail Credits Banner
            if (unallocatedCredits.isNotEmpty()) {
                unallocatedCredits.forEach { credit ->
                    val unsettledFriends = personsWithBalances.filter { it.totalOwedToMe > 0 }
                    FoldCard(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        borderColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.6f)
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Default.MailOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "BANK GMAIL CREDIT (SENDER HIDDEN)",
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "₹${credit.amount.toInt()} credited via Bank Gmail. Apply to a friend?",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (unsettledFriends.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Text("Select friend who owes you:", fontSize = 11.sp, color = CampusFoldColors.textMuted)
                                Spacer(modifier = Modifier.height(4.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    unsettledFriends.forEach { f ->
                                        AssistChip(
                                            onClick = {
                                                viewModel.applyHiddenCreditToFriend(credit, f.id, f.name)
                                            },
                                            label = { Text("${f.name} (₹${f.totalOwedToMe.toInt()})", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary) },
                                            colors = AssistChipDefaults.assistChipColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                                            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }

            // Summary Card (Bidirectional Debt Summary)
            FoldCard {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "DEBT & BALANCE SUMMARY",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = CampusFoldColors.textMuted,
                        modifier = Modifier.semantics { heading() }
                    )
                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Owed to you",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            MonospaceCurrencyText(
                                amount = totalOwedToMe,
                                fontSize = 20.sp,
                                color = if (totalOwedToMe > 0) CampusFoldColors.warn else MaterialTheme.colorScheme.onSurface
                            )
                        }

                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(36.dp)
                                .background(MaterialTheme.colorScheme.outlineVariant)
                        )

                        Column(
                            modifier = Modifier.weight(1f),
                            horizontalAlignment = Alignment.End
                        ) {
                            Text(
                                text = "You owe",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            MonospaceCurrencyText(
                                amount = totalOwedByMe,
                                fontSize = 20.sp,
                                color = if (totalOwedByMe > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Divider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp)
                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Strict FIFO settlement active",
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = CampusFoldColors.textMuted
                        )
                        Text(
                            text = "${allUnsettledBills.size} open split items",
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Friends List with Item-by-item unsettled bills
            if (personsWithBalances.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("No friends registered yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(modifier = Modifier.height(6.dp))
                        Button(
                            onClick = { showAddFriendDialog = true },
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary, contentColor = MaterialTheme.colorScheme.onSecondary)
                        ) {
                            Text("+ Add First Friend")
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 90.dp)
                ) {
                    items(personsWithBalances, key = { it.id }) { personWithBal ->
                        val friendBills = allUnsettledBills.filter { it.personId == personWithBal.id }
                        FriendBalanceCard(
                            personWithBalance = personWithBal,
                            unsettledBills = friendBills,
                            onTheyPaidMe = { friendToReceiveFrom = personWithBal },
                            onIPaidThem = { friendToRepay = personWithBal },
                            onEdit = {
                                friendToEdit = PersonEntity(
                                    id = personWithBal.id,
                                    name = personWithBal.name,
                                    exactSmsAliases = personWithBal.exactSmsAliases
                                )
                                showAddFriendDialog = true
                            },
                            onDelete = {
                                viewModel.deletePerson(
                                    PersonEntity(
                                        id = personWithBal.id,
                                        name = personWithBal.name,
                                        exactSmsAliases = personWithBal.exactSmsAliases
                                    )
                                )
                            }
                        )
                    }
                }
            }
        }
    }

    // "They Paid Me" Settlement Dialog
    friendToReceiveFrom?.let { friend ->
        TheyPaidMeDialog(
            friend = friend,
            onDismiss = { friendToReceiveFrom = null },
            onConfirmSettle = { amount ->
                viewModel.settleAmountForPerson(
                    personId = friend.id,
                    amount = amount,
                    onExcess = { excess, friendName ->
                        overpaymentPrompt = Pair(excess, friendName)
                    }
                )
                friendToReceiveFrom = null
            }
        )
    }

    // "I Paid Them" Repayment Dialog
    friendToRepay?.let { friend ->
        RepayFriendDebtDialog(
            friend = friend,
            accounts = accounts,
            onDismiss = { friendToRepay = null },
            onConfirmRepay = { accountId, amount, date ->
                viewModel.repayFriendDebt(
                    personId = friend.id,
                    accountId = accountId,
                    amountToPayPaise = CurrencyUtils.rupeesToPaise(amount),
                    timestamp = date
                ) { result ->
                    repaymentFeedbackMessage = result.message
                }
                friendToRepay = null
            }
        )
    }

    // Overpayment Handling Prompt (Log excess as income)
    overpaymentPrompt?.let { (excessAmount, friendName) ->
        AlertDialog(
            onDismissRequest = { overpaymentPrompt = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = {
                Text(
                    text = "Excess Overpayment Detected",
                    fontWeight = FontWeight.Bold,
                    color = CampusFoldColors.warn
                )
            },
            text = {
                Text(
                    text = "$friendName overpaid by ₹${excessAmount.toInt()} beyond their total unsettled balance. Would you like to log this excess as general income / advance credit?",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.logOverpaymentAsIncome(excessAmount, friendName)
                        overpaymentPrompt = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)
                ) {
                    Text("Log as Income")
                }
            },
            dismissButton = {
                TextButton(onClick = { overpaymentPrompt = null }) {
                    Text("Ignore", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        )
    }

    // Add / Edit Friend Dialog
    if (showAddFriendDialog) {
        AddEditPersonDialog(
            initialPerson = friendToEdit,
            onDismiss = {
                showAddFriendDialog = false
                friendToEdit = null
            },
            onSave = { name, aliases ->
                if (friendToEdit != null) {
                    viewModel.updatePerson(
                        PersonEntity(
                            id = friendToEdit!!.id,
                            name = name,
                            exactSmsAliases = aliases
                        )
                    )
                } else {
                    viewModel.createPerson(name, aliases)
                }
                showAddFriendDialog = false
                friendToEdit = null
            }
        )
    }
}

/**
 * Friend Card with Net Balance & Expandable Bills in both directions
 */
@Composable
fun FriendBalanceCard(
    personWithBalance: PersonWithBalance,
    unsettledBills: List<UnsettledBillItem>,
    onTheyPaidMe: () -> Unit,
    onIPaidThem: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val netPaise = personWithBalance.netBalancePaise
    val theyOweMe = personWithBalance.totalOwedToMePaise > 0L
    val iOweThem = personWithBalance.totalOwedByMePaise > 0L

    FoldCard {
        Column(modifier = Modifier.padding(14.dp)) {
            // Header Row: Avatar, Name, Aliases and Net Balance
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.outlineVariant),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = personWithBalance.name.take(1).uppercase(),
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = personWithBalance.name,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        val subtitle = if (theyOweMe && iOweThem) {
                            "They owe ₹${(personWithBalance.totalOwedToMePaise / 100.0).toInt()} • You owe ₹${(personWithBalance.totalOwedByMePaise / 100.0).toInt()}"
                        } else if (personWithBalance.exactSmsAliases.isNotBlank()) {
                            "Alias: ${personWithBalance.exactSmsAliases}"
                        } else {
                            "No SMS alias configured"
                        }
                        Text(
                            text = subtitle,
                            fontSize = 11.sp,
                            color = CampusFoldColors.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // Net Balance Display
                Column(horizontalAlignment = Alignment.End) {
                    val (netText, netColor) = when {
                        netPaise > 0L -> Pair("They owe you", MaterialTheme.colorScheme.primary)
                        netPaise < 0L -> Pair("You owe them", MaterialTheme.colorScheme.error)
                        else -> Pair("Settled", MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    MonospaceCurrencyText(
                        amount = Math.abs(netPaise) / 100.0,
                        fontSize = 16.sp,
                        color = netColor
                    )
                    Text(
                        text = netText,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = netColor
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Divider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp)
            Spacer(modifier = Modifier.height(8.dp))

            // Action row & expander
            val expandStateDesc = stringResource(
                if (expanded) R.string.state_expanded else R.string.state_collapsed
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .semantics { stateDescription = expandStateDesc }
                        .clickable { expanded = !expanded }
                        .padding(end = 8.dp)
                ) {
                    Text(
                        text = "${unsettledBills.size} Bills",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(
                        imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }

                // Actions: They Paid Me / I Paid Them / Edit / Delete
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (theyOweMe) {
                        Button(
                            onClick = onTheyPaidMe,
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.heightIn(min = 36.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text("They paid me", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                    }

                    if (iOweThem) {
                        Button(
                            onClick = onIPaidThem,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error.copy(alpha = 0.2f),
                                contentColor = MaterialTheme.colorScheme.error
                            ),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.heightIn(min = 36.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f))
                        ) {
                            Text("I paid them", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                    }

                    IconButton(onClick = onEdit) {
                        Icon(Icons.Default.Edit, contentDescription = "Edit ${personWithBalance.name}", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete ${personWithBalance.name}", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                    }
                }
            }

            // Expanded Item-by-item unsettled bills
            if (expanded && unsettledBills.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val dateFormat = remember { SimpleDateFormat("dd MMM", Locale.getDefault()) }
                    unsettledBills.forEach { bill ->
                        val dateFormatted = dateFormat.format(Date(bill.createdAt))
                        val isPartial = bill.amountPaidSoFar > 0.0
                        val remaining = bill.amountOwed - bill.amountPaidSoFar
                        val isOwedByMe = bill.direction == SplitDirection.OWED_BY_ME

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                .padding(8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (isOwedByMe) "${bill.vendorName} (Friend paid)" else bill.vendorName,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "$dateFormatted • Total: ₹${bill.transactionTotal.toInt()}",
                                    fontSize = 11.sp,
                                    color = CampusFoldColors.textMuted
                                )
                            }

                            Column(horizontalAlignment = Alignment.End) {
                                MonospaceCurrencyText(
                                    amount = remaining,
                                    fontSize = 12.sp,
                                    color = if (isOwedByMe) MaterialTheme.colorScheme.error else CampusFoldColors.warn
                                )
                                if (isPartial) {
                                    StatusPill(
                                        text = "Paid ₹${bill.amountPaidSoFar.toInt()} of ₹${bill.amountOwed.toInt()}",
                                        bgColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        textColor = MaterialTheme.colorScheme.secondary,
                                        fontSize = 11.sp
                                    )
                                } else {
                                    StatusPill(
                                        text = if (isOwedByMe) "You owe" else "Owed to you",
                                        bgColor = if (isOwedByMe) CampusFoldColors.expenseContainer else CampusFoldColors.transferContainer,
                                        textColor = if (isOwedByMe) CampusFoldColors.onExpenseContainer else CampusFoldColors.onTransferContainer,
                                        fontSize = 11.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * "They Paid Me" dialog (incoming settlement from friend)
 */
@Composable
fun TheyPaidMeDialog(
    friend: PersonWithBalance,
    onDismiss: () -> Unit,
    onConfirmSettle: (amount: Double) -> Unit
) {
    var amountText by remember { mutableStateOf(friend.totalOwedToMe.toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = {
            Text(
                text = "THEY PAID ME: ${friend.name.uppercase()}",
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurface
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "${friend.name} owes you ₹${friend.totalOwedToMe}. Enter amount received; it will be applied FIFO to the oldest debts.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(4.dp))
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("Amount Received (₹)", color = MaterialTheme.colorScheme.onSurfaceVariant) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    textStyle = androidx.compose.ui.text.TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                    )
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val amount = amountText.toDoubleOrNull() ?: 0.0
                    if (amount > 0) {
                        onConfirmSettle(amount)
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)
            ) {
                Text("Confirm Received", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    )
}

/**
 * "I Paid Them" Repayment Dialog (repaying debt to friend from an account)
 */
@Composable
fun RepayFriendDebtDialog(
    friend: PersonWithBalance,
    accounts: List<AccountEntity>,
    onDismiss: () -> Unit,
    onConfirmRepay: (accountId: Long, amount: Double, date: Long) -> Unit
) {
    var amountText by remember { mutableStateOf((friend.totalOwedByMePaise / 100.0).toString()) }
    var selectedAccountId by remember { mutableStateOf(accounts.firstOrNull()?.id ?: 0L) }
    var selectedDate by remember { mutableStateOf(System.currentTimeMillis()) }

    val context = LocalContext.current
    val dateFormatter = remember { SimpleDateFormat("dd MMM yyyy", Locale.getDefault()) }
    val calendar = remember(selectedDate) {
        Calendar.getInstance().apply { timeInMillis = selectedDate }
    }
    val datePickerDialog = remember {
        DatePickerDialog(
            context,
            { _, year, month, dayOfMonth ->
                val newCal = Calendar.getInstance().apply {
                    set(Calendar.YEAR, year)
                    set(Calendar.MONTH, month)
                    set(Calendar.DAY_OF_MONTH, dayOfMonth)
                }
                selectedDate = newCal.timeInMillis
            },
            calendar.get(Calendar.YEAR),
            calendar.get(Calendar.MONTH),
            calendar.get(Calendar.DAY_OF_MONTH)
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = {
            Text(
                text = "REPAY FRIEND: ${friend.name.uppercase()}",
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurface
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "You owe ${friend.name} ₹${(friend.totalOwedByMePaise / 100.0)}. Select the account paid from to record the payment and settle debts FIFO.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("Amount Repaid (₹)", color = MaterialTheme.colorScheme.onSurfaceVariant) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    textStyle = androidx.compose.ui.text.TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        focusedBorderColor = MaterialTheme.colorScheme.error,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                    )
                )

                // Paid From Account Chips
                Text("Paid From Account:", fontSize = 11.sp, color = CampusFoldColors.textMuted)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = selectedAccountId == 0L,
                        onClick = { selectedAccountId = 0L },
                        label = { Text("Cash / External", fontSize = 11.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f),
                            selectedLabelColor = MaterialTheme.colorScheme.secondary
                        )
                    )
                    accounts.take(3).forEach { acc ->
                        FilterChip(
                            selected = selectedAccountId == acc.id,
                            onClick = { selectedAccountId = acc.id },
                            label = { Text("${acc.bankName} ••${acc.last4}", fontSize = 11.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f),
                                selectedLabelColor = MaterialTheme.colorScheme.secondary
                            )
                        )
                    }
                }

                // Date Picker
                OutlinedCard(
                    onClick = { datePickerDialog.show() },
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("Payment Date", fontSize = 11.sp, color = CampusFoldColors.textMuted)
                            Text(dateFormatter.format(Date(selectedDate)), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface)
                        }
                        Icon(Icons.Default.CalendarToday, contentDescription = null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(16.dp))
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val amount = amountText.toDoubleOrNull() ?: 0.0
                    if (amount > 0) {
                        onConfirmRepay(selectedAccountId, amount, selectedDate)
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError)
            ) {
                Text("Confirm Repayment", fontWeight = FontWeight.Bold)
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
fun AddEditPersonDialog(
    initialPerson: PersonEntity?,
    onDismiss: () -> Unit,
    onSave: (name: String, aliases: String) -> Unit
) {
    var name by remember { mutableStateOf(initialPerson?.name ?: "") }
    var aliases by remember { mutableStateOf(initialPerson?.exactSmsAliases ?: "") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = {
            Text(
                text = if (initialPerson == null) "Add Friend for Bill Splits" else "Edit Friend Profile",
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Friend's Full Name (e.g. 'Rahul Sharma')", color = MaterialTheme.colorScheme.onSurfaceVariant) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        focusedBorderColor = MaterialTheme.colorScheme.secondary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                    )
                )

                OutlinedTextField(
                    value = aliases,
                    onValueChange = { aliases = it },
                    label = { Text("Exact SMS / UPI Aliases (comma-separated)", color = MaterialTheme.colorScheme.onSurfaceVariant) },
                    placeholder = { Text("e.g. 'rahul@oksbi, Rahul Sharma, RAHUL'") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        focusedBorderColor = MaterialTheme.colorScheme.secondary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                    )
                )
                Text(
                    text = "Incoming SMS or Outgoing payments matching these aliases will auto-suggest settlements.",
                    fontSize = 11.sp,
                    color = CampusFoldColors.textMuted
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (name.isNotBlank()) {
                        onSave(name.trim(), aliases.trim())
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary, contentColor = MaterialTheme.colorScheme.onSecondary)
            ) {
                Text("Save Friend", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    )
}
