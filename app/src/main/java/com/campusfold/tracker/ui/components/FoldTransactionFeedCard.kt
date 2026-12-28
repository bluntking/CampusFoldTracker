package com.campusfold.tracker.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.campusfold.tracker.data.entity.TransactionEntity
import com.campusfold.tracker.data.entity.TransactionType
import com.campusfold.tracker.ui.theme.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val feedDateFormatter = DateTimeFormatter.ofPattern("dd MMM, hh:mm a", Locale.getDefault())

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FoldTransactionFeedCard(
    transaction: TransactionEntity,
    categoryName: String,
    isUnmapped: Boolean,
    isSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    onToggleSelect: () -> Unit = {},
    onLongClick: () -> Unit = {},
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val formattedDate = remember(transaction.timestamp) {
        val instant = Instant.ofEpochMilli(transaction.timestamp)
        val zonedDateTime = instant.atZone(ZoneId.systemDefault())
        feedDateFormatter.format(zonedDateTime)
    }
    val isCredit = transaction.type == TransactionType.INCOME
    val isCcBill = transaction.type == TransactionType.CC_BILL_TRANSFER
    val isInvestment = transaction.type == TransactionType.INVESTMENT

    val interactionSource = remember { MutableInteractionSource() }
    val borderCol by animateColorAsState(
        targetValue = if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent,
        label = "txBorder"
    )
    val containerCol by animateColorAsState(
        targetValue = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f) else MaterialTheme.colorScheme.surfaceContainerLow,
        label = "txContainer"
    )

    Card(
        modifier = modifier
            .fillMaxWidth()
            .springPress(interactionSource, pressedScale = 0.98f)
            .clip(RoundedCornerShape(20.dp))
            .then(
                if (isSelected) Modifier.border(1.5.dp, borderCol, RoundedCornerShape(20.dp))
                else Modifier
            )
            .combinedClickable(
                interactionSource = interactionSource,
                indication = androidx.compose.foundation.LocalIndication.current,
                onClick = onClick,
                onLongClick = onLongClick
            ),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = containerCol)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Checkbox for Selection Mode
            AnimatedVisibility(visible = isSelectionMode) {
                Checkbox(
                    checked = isSelected,
                    onCheckedChange = { onToggleSelect() },
                    modifier = Modifier.padding(end = 8.dp)
                )
            }

            // Direction icon rounded square (14dp nested radius inside 20dp row)
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        when {
                            isInvestment -> MaterialTheme.colorScheme.tertiaryContainer
                            isCcBill -> CampusFoldColors.transferContainer
                            isCredit -> MaterialTheme.colorScheme.primaryContainer
                            else -> CampusFoldColors.expenseContainer
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = when {
                        isInvestment -> Icons.Default.TrendingUp
                        isCcBill -> Icons.Default.CreditScore
                        isCredit -> Icons.Default.ArrowDownward
                        else -> Icons.Default.ArrowUpward
                    },
                    contentDescription = null,
                    tint = when {
                        isInvestment -> MaterialTheme.colorScheme.onTertiaryContainer
                        isCcBill -> CampusFoldColors.onTransferContainer
                        isCredit -> MaterialTheme.colorScheme.onPrimaryContainer
                        else -> CampusFoldColors.onExpenseContainer
                    },
                    modifier = Modifier.size(18.dp)
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            // Merchant / Details Column
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = transaction.friendlyVendorName.ifBlank { transaction.rawMerchant }.ifBlank { "Unknown Merchant" },
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )

                    if (isUnmapped) {
                        Surface(
                            color = CampusFoldColors.warnContainer,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = "Unmapped",
                                color = CampusFoldColors.onWarnContainer,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(3.dp))

                // Category pill & Payment badge
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = categoryName,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }

                    val badgeText = transaction.paymentMode.ifBlank { "Cash/Manual" }
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = badgeText,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = formattedDate,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                    color = CampusFoldColors.textMuted
                )
            }

            // Currency Amount Display
            Column(horizontalAlignment = Alignment.End) {
                val sign = when {
                    isInvestment -> "▲ "
                    isCcBill -> "⇌ "
                    isCredit -> "+"
                    else -> "-"
                }
                MonospaceCurrencyText(
                    amount = transaction.amount,
                    prefix = sign + "₹",
                    fontSize = 15.sp,
                    color = when {
                        isInvestment -> MaterialTheme.colorScheme.tertiary
                        isCcBill -> CampusFoldColors.transfer
                        isCredit -> CampusFoldColors.income
                        else -> MaterialTheme.colorScheme.onSurface
                    }
                )
            }
        }
    }
}
