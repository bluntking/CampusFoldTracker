package com.campusfold.tracker.ui.sheets

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.campusfold.tracker.data.entity.PersonEntity
import com.campusfold.tracker.data.entity.SplitItemEntity
import com.campusfold.tracker.data.entity.TransactionEntity
import com.campusfold.tracker.ui.components.FoldCard
import com.campusfold.tracker.ui.components.MonospaceCurrencyText
import com.campusfold.tracker.ui.theme.*
import com.campusfold.tracker.core.money.CurrencyUtils
import kotlin.math.round

enum class SplitMode {
    EQUAL,
    CUSTOM
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SplitExpenseSheet(
    transaction: TransactionEntity,
    allPersons: List<PersonEntity>,
    onDismiss: () -> Unit,
    onSaveSplits: (splits: List<SplitItemEntity>) -> Unit,
    onAddPersonInline: (name: String, aliases: String) -> Unit,
    onDeletePersonInline: (PersonEntity) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var splitMode by remember { mutableStateOf(SplitMode.EQUAL) }
    var includeMyself by remember { mutableStateOf(true) }

    // Map of selected person IDs to their custom amount owed
    val selectedPersonIds = remember { mutableStateListOf<Long>() }
    val customAmounts = remember { mutableStateMapOf<Long, String>() }

    // Inline friend creation dialog state
    var showAddFriendDialog by remember { mutableStateOf(false) }

    val totalAmount = transaction.amount

    // Calculate splits
    val calculatedSplits: List<SplitItemEntity> = remember(
        splitMode,
        includeMyself,
        selectedPersonIds.toList(),
        customAmounts.toMap(),
        totalAmount
    ) {
        if (selectedPersonIds.isEmpty()) {
            emptyList()
        } else {
            when (splitMode) {
                SplitMode.EQUAL -> {
                    val count = selectedPersonIds.size + (if (includeMyself) 1 else 0)
                    val sharePerPerson = if (count > 0) round((totalAmount / count) * 100.0) / 100.0 else 0.0
                    selectedPersonIds.map { pId ->
                        SplitItemEntity(
                            transactionId = transaction.id,
                            personId = pId,
                            amountOwed = sharePerPerson,
                            amountPaidSoFar = 0.0,
                            isSettled = false,
                            createdAt = System.currentTimeMillis()
                        )
                    }
                }
                SplitMode.CUSTOM -> {
                    selectedPersonIds.map { pId ->
                        val owed = customAmounts[pId]?.toDoubleOrNull() ?: 0.0
                        SplitItemEntity(
                            transactionId = transaction.id,
                            personId = pId,
                            amountOwed = owed,
                            amountPaidSoFar = 0.0,
                            isSettled = false,
                            createdAt = System.currentTimeMillis()
                        )
                    }
                }
            }
        }
    }

    val friendsTotalOwed = calculatedSplits.sumOf { it.amountOwed }
    val myActualShare = (totalAmount - friendsTotalOwed).coerceAtLeast(0.0)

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
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Split bill with friends",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = CampusFoldColors.textMuted
                    )
                    Text(
                        text = transaction.friendlyVendorName,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 19.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                MonospaceCurrencyText(
                    amount = totalAmount,
                    fontSize = 20.sp,
                    color = CampusFoldColors.expense
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Split Mode Switcher (Equal vs Custom)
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
                            if (splitMode == SplitMode.EQUAL) MaterialTheme.colorScheme.secondaryContainer
                            else Color.Transparent
                        )
                        .clickable { splitMode = SplitMode.EQUAL }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Split equally",
                        fontSize = 12.sp,
                        fontWeight = if (splitMode == SplitMode.EQUAL) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (splitMode == SplitMode.EQUAL) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (splitMode == SplitMode.CUSTOM) CampusFoldColors.warnContainer
                            else Color.Transparent
                        )
                        .clickable { splitMode = SplitMode.CUSTOM }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Custom amounts",
                        fontSize = 12.sp,
                        fontWeight = if (splitMode == SplitMode.CUSTOM) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (splitMode == SplitMode.CUSTOM) CampusFoldColors.onWarnContainer else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (splitMode == SplitMode.EQUAL) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { includeMyself = !includeMyself }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = includeMyself,
                        onCheckedChange = { includeMyself = it },
                        colors = CheckboxDefaults.colors(
                            checkedColor = MaterialTheme.colorScheme.primary,
                            checkmarkColor = MaterialTheme.colorScheme.onPrimary,
                            uncheckedColor = MaterialTheme.colorScheme.outline
                        )
                    )
                    Text(
                        text = "Include myself in equal split",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Select Friends Header + Add Friend Inline
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Select friends",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = CampusFoldColors.textMuted
                )

                TextButton(
                    onClick = { showAddFriendDialog = true },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Icon(
                        Icons.Default.PersonAdd,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                        tint = MaterialTheme.colorScheme.secondary
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        "Add friend",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.secondary,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Friends Selection List
            if (allPersons.isEmpty()) {
                FoldCard(
                    cornerRadius = 18.dp,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    borderColor = Color.Transparent
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            "No friends added yet.",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Button(
                            onClick = { showAddFriendDialog = true },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                            ),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Add first friend", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    allPersons.forEach { person ->
                        val isSelected = selectedPersonIds.contains(person.id)
                        FoldCard(
                            cornerRadius = 18.dp,
                            containerColor = if (isSelected) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerLow,
                            borderColor = if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f) else Color.Transparent,
                            onClick = {
                                if (isSelected) {
                                    selectedPersonIds.remove(person.id)
                                    customAmounts.remove(person.id)
                                } else {
                                    selectedPersonIds.add(person.id)
                                    if (customAmounts[person.id].isNullOrBlank()) {
                                        customAmounts[person.id] = (totalAmount / 2).toString()
                                    }
                                }
                            }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = isSelected,
                                    onCheckedChange = { checked ->
                                        if (checked) {
                                            selectedPersonIds.add(person.id)
                                            if (customAmounts[person.id].isNullOrBlank()) {
                                                customAmounts[person.id] = (totalAmount / 2).toString()
                                            }
                                        } else {
                                            selectedPersonIds.remove(person.id)
                                            customAmounts.remove(person.id)
                                        }
                                    },
                                    colors = CheckboxDefaults.colors(
                                        checkedColor = MaterialTheme.colorScheme.primary,
                                        checkmarkColor = MaterialTheme.colorScheme.onPrimary,
                                        uncheckedColor = MaterialTheme.colorScheme.outline
                                    )
                                )

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = person.name,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.sp,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    if (person.exactSmsAliases.isNotBlank()) {
                                        Text(
                                            text = "Aliases: ${person.exactSmsAliases}",
                                            fontSize = 11.sp,
                                            color = CampusFoldColors.textMuted,
                                            maxLines = 1
                                        )
                                    }
                                }

                                if (isSelected && splitMode == SplitMode.CUSTOM) {
                                    Row(
                                        modifier = Modifier
                                            .width(108.dp)
                                            .height(38.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                            .border(1.dp, CampusFoldColors.warn, RoundedCornerShape(10.dp))
                                            .padding(horizontal = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "₹",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = CampusFoldColors.warn
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        BasicTextField(
                                            value = customAmounts[person.id] ?: "",
                                            onValueChange = { customAmounts[person.id] = it },
                                            singleLine = true,
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                            textStyle = TextStyle(
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = 13.sp,
                                                fontFeatureSettings = "tnum",
                                                color = MaterialTheme.colorScheme.onSurface
                                            ),
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                } else if (isSelected && splitMode == SplitMode.EQUAL) {
                                    val owedForThisPerson = calculatedSplits.find { it.personId == person.id }?.amountOwed ?: 0.0
                                    Box(
                                        modifier = Modifier
                                            .height(36.dp)
                                            .padding(horizontal = 6.dp),
                                        contentAlignment = Alignment.CenterEnd
                                    ) {
                                        MonospaceCurrencyText(
                                            amount = owedForThisPerson,
                                            fontSize = 13.sp,
                                            color = CampusFoldColors.warn
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Split Breakdown Summary Card
            FoldCard(
                cornerRadius = 18.dp,
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                borderColor = Color.Transparent
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Friends' total owed",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        MonospaceCurrencyText(
                            amount = friendsTotalOwed,
                            fontSize = 14.sp,
                            color = CampusFoldColors.warn
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "My true share",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        MonospaceCurrencyText(
                            amount = myActualShare,
                            fontSize = 16.sp,
                            color = CampusFoldColors.income
                        )
                    }

                    if (friendsTotalOwed > totalAmount) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Split total exceeds bill amount by ₹${(friendsTotalOwed - totalAmount).toInt()}",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Save Split Action
            Button(
                onClick = {
                    onSaveSplits(calculatedSplits)
                    onDismiss()
                },
                enabled = selectedPersonIds.isNotEmpty() &&
                    CurrencyUtils.rupeesToPaise(friendsTotalOwed) <= transaction.amountPaise,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    disabledContentColor = CampusFoldColors.textMuted
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
            ) {
                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (calculatedSplits.size == 1) "Apply split (1 friend)" else "Apply split (${calculatedSplits.size} friends)",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp
                )
            }
        }
    }

    // Inline Add Friend Dialog
    if (showAddFriendDialog) {
        var friendName by remember { mutableStateOf("") }
        var friendAliases by remember { mutableStateOf("") }

        AlertDialog(
            onDismissRequest = { showAddFriendDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(24.dp),
            title = {
                Text(
                    text = "Add friend for splitting",
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = friendName,
                        onValueChange = { friendName = it },
                        label = { Text("Friend's name (e.g. Rahul)") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                            focusedTextColor = MaterialTheme.colorScheme.onSurface,
                            unfocusedTextColor = MaterialTheme.colorScheme.onSurface
                        )
                    )

                    OutlinedTextField(
                        value = friendAliases,
                        onValueChange = { friendAliases = it },
                        label = { Text("SMS aliases (comma-separated)") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                            focusedTextColor = MaterialTheme.colorScheme.onSurface,
                            unfocusedTextColor = MaterialTheme.colorScheme.onSurface
                        )
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (friendName.isNotBlank()) {
                            onAddPersonInline(friendName.trim(), friendAliases.trim())
                            showAddFriendDialog = false
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Add friend", fontWeight = FontWeight.SemiBold)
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
