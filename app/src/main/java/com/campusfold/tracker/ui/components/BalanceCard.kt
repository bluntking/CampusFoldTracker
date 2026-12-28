package com.campusfold.tracker.ui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.campusfold.tracker.data.entity.AccountEntity
import com.campusfold.tracker.data.entity.BalanceSource
import com.campusfold.tracker.data.model.NetBalanceOverview
import com.campusfold.tracker.ui.theme.*
import com.campusfold.tracker.core.money.CurrencyUtils
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun isAccountBalanceKnown(account: AccountEntity): Boolean {
    return account.balanceSource == BalanceSource.MANUAL || account.anchorSet || account.balanceAsOf > 0L
}

/**
 * Net Balance Card adhering strictly to Part 3 & Part 6:
 * - Headline: "Net available balance" = savings balances - credit card owed.
 * - Eye icon to hide/reveal amounts (persisted).
 * - Breakdown: "Savings" and "Credit card owed".
 * - Separate small line: "Owed to friends" (shown only when > 0, NOT subtracted from the net).
 * - "Tracked since <date>" note at bottom.
 * - "Set opening balances" button when any account has no opening balance set.
 * - Never shows available credit as the headline.
 */
@Composable
fun BalanceCard(
    netOverview: NetBalanceOverview,
    isBalanceHidden: Boolean,
    onToggleBalanceVisibility: () -> Unit,
    onManageAccounts: () -> Unit,
    onSetOpeningBalances: () -> Unit,
    modifier: Modifier = Modifier
) {
    val currencyFormatter = remember {
        NumberFormat.getCurrencyInstance(Locale("en", "IN")).apply {
            maximumFractionDigits = 0
        }
    }

    val trackedSinceFormatter = remember {
        SimpleDateFormat("d MMM yyyy", Locale.getDefault())
    }

    Card(
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        modifier = modifier.fillMaxWidth()
    ) {
        val onHero = MaterialTheme.colorScheme.onPrimaryContainer
        val onHeroSubtle = onHero.copy(alpha = 0.72f)
        val badgeBg = onHero.copy(alpha = 0.12f)
        val hairline = onHero.copy(alpha = 0.14f)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize()
                .padding(20.dp)
        ) {
            // Header Row: Label & Eye Toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(badgeBg),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.AccountBalance,
                            contentDescription = null,
                            tint = onHero,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Text(
                        text = "NET AVAILABLE BALANCE",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        color = onHeroSubtle,
                        letterSpacing = 0.8.sp
                    )
                }

                IconButton(
                    onClick = onToggleBalanceVisibility,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = if (isBalanceHidden) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                        contentDescription = if (isBalanceHidden) "Show balances" else "Hide balances",
                        tint = onHeroSubtle,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Headline Net Amount (animated count-up with tabular numerals)
            val netRupees = netOverview.netAvailableBalance
            if (isBalanceHidden) {
                Text(
                    text = "₹ ••••••••",
                    fontSize = 32.sp,
                    fontWeight = FontWeight.Bold,
                    color = onHero,
                    letterSpacing = (-0.5).sp
                )
            } else {
                val sign = if (netOverview.netAvailableBalancePaise < 0) "-" else ""
                AnimatedCurrencyText(
                    targetAmount = kotlin.math.abs(netRupees),
                    prefix = "${sign}₹",
                    fontSize = 32.sp,
                    fontWeight = FontWeight.Bold,
                    color = onHero,
                    style = MaterialTheme.typography.headlineMedium.copy(letterSpacing = (-0.6).sp)
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
            HorizontalDivider(color = hairline, thickness = 1.dp)
            Spacer(modifier = Modifier.height(14.dp))

            // Breakdown: Savings vs Credit Card Owed
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Savings Column
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Savings",
                        fontSize = 11.sp,
                        color = onHeroSubtle,
                        fontFamily = FontFamily.Monospace
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    if (isBalanceHidden) {
                        Text(
                            text = "₹ •••••",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = onHero
                        )
                    } else {
                        AnimatedCurrencyText(
                            targetAmount = netOverview.totalSavingsBalance,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = onHero
                        )
                    }
                }

                // Credit Card Owed Column
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.End
                ) {
                    Text(
                        text = "Credit card owed",
                        fontSize = 11.sp,
                        color = onHeroSubtle,
                        fontFamily = FontFamily.Monospace
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    if (isBalanceHidden) {
                        Text(
                            text = "₹ •••••",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = onHero
                        )
                    } else {
                        AnimatedCurrencyText(
                            targetAmount = netOverview.totalCardOwed,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (netOverview.totalCardOwedPaise > 0) onHero else onHeroSubtle
                        )
                    }
                }
            }

            // Owed to Friends Row (Only if > 0, NOT subtracted from net)
            if (netOverview.totalOwedToFriendsPaise > 0L) {
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(CampusFoldColors.warnContainer)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Owed to friends: ",
                            fontSize = 11.sp,
                            color = CampusFoldColors.onWarnContainer
                        )
                        Text(
                            text = if (isBalanceHidden) "₹ •••" else currencyFormatter.format(netOverview.totalOwedToFriends),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = CampusFoldColors.onWarnContainer,
                            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                        )
                    }
                    Text(
                        text = "Not deducted",
                        fontSize = 10.sp,
                        color = CampusFoldColors.onWarnContainer.copy(alpha = 0.8f),
                        fontFamily = FontFamily.Monospace
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Footer Row: Tracked Since & Optional "Set opening balances" Button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val trackedDate = if (netOverview.earliestTrackedTimestamp > 0L) {
                    trackedSinceFormatter.format(Date(netOverview.earliestTrackedTimestamp))
                } else {
                    "recently"
                }

                Text(
                    text = "Tracked since $trackedDate",
                    fontSize = 10.sp,
                    color = onHeroSubtle,
                    fontFamily = FontFamily.Monospace
                )

                if (netOverview.unanchoredAccountsCount > 0) {
                    Surface(
                        color = badgeBg,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.clickable(onClick = onSetOpeningBalances)
                    ) {
                        Text(
                            text = "Set opening balances",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = onHero,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }
    }
}
