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
        targetValue = if (isSelected) NeonEmerald else BorderCharcoal,
        label = "txBorder"
    )
    val containerCol by animateColorAsState(
        targetValue = if (isSelected) NeonEmerald.copy(alpha = 0.14f) else MatteCharcoal,
        label = "txContainer"
    )

    Card(
        modifier = modifier
            .fillMaxWidth()
            .springPress(interactionSource, pressedScale = 0.98f)
            .clip(RoundedCornerShape(18.dp))
            .border(1.dp, borderCol, RoundedCornerShape(18.dp))
            .combinedClickable(
                interactionSource = interactionSource,
                indication = androidx.compose.foundation.LocalIndication.current,
                onClick = onClick,
                onLongClick = onLongClick
            ),
        shape = RoundedCornerShape(18.dp),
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

            // Status icon circle
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            isInvestment -> NeonPurple.copy(alpha = 0.15f)
                            isCcBill -> NeonCyan.copy(alpha = 0.15f)
                            isCredit -> NeonEmerald.copy(alpha = 0.15f)
                            else -> MaterialTheme.colorScheme.surfaceVariant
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
                        isInvestment -> NeonPurple
                        isCcBill -> NeonCyan
                        isCredit -> NeonEmerald
                        else -> MaterialTheme.colorScheme.error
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
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )

                    if (isUnmapped) {
                        Surface(
                            color = NeonAmber.copy(alpha = 0.15f),
                            shape = RoundedCornerShape(4.dp)
                        ) {
                            Text(
                                text = "Unmapped",
                                color = NeonAmber,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(2.dp))

                // Category pill & Payment badge
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        color = CardElevated,
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = categoryName,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            color = TextSecondary,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }

                    val badgeText = transaction.paymentMode.ifBlank { "Cash/Manual" }
                    Surface(
                        color = CardElevated,
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = badgeText,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            color = TextSecondary,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = formattedDate,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                    color = TextMuted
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
                        isInvestment -> NeonPurple
                        isCcBill -> NeonCyan
                        isCredit -> NeonEmerald
                        else -> TextPrimary
                    }
                )
            }
        }
    }
}
