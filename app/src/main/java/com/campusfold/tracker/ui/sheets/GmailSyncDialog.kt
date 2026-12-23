package com.campusfold.tracker.ui.sheets

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.campusfold.tracker.ui.TransactionViewModel
import com.campusfold.tracker.ui.theme.*

@Composable
fun GmailSyncDialog(
    viewModel: TransactionViewModel,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val isEnabled by viewModel.isGmailNotificationEnabled.collectAsStateWithLifecycle()
    val isConnected by viewModel.isGmailListenerConnected.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val statusColor = when {
        isEnabled && isConnected -> NeonEmerald
        else -> NeonAmber
    }
    val statusLabel = when {
        isEnabled && isConnected -> "Connected (Live)"
        isEnabled -> "Enabled — Reconnecting"
        else -> "Permission Needed"
    }
    val statusSubtitle = when {
        isEnabled && isConnected -> "Listening for bank debit & credit alerts from Gmail notifications on-device."
        isEnabled -> "Access is granted, waiting for Android to bind the listener service."
        else -> "Grant Notification Access to capture bank alerts from Gmail automatically on-device."
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshGmailNotificationStatus()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Dialog(onDismissRequest = onDismiss) {
        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = MatteCharcoal),
            border = androidx.compose.foundation.BorderStroke(1.dp, BorderCharcoal),
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 16.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(NeonCyan.copy(alpha = 0.14f))
                            .border(1.dp, NeonCyan.copy(alpha = 0.35f), RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.NotificationsActive,
                            contentDescription = null,
                            tint = NeonCyan,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "Gmail Notification Listener",
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                        Text(
                            text = "Zero-setup local bank email tracking",
                            fontSize = 12.sp,
                            color = TextMuted
                        )
                    }
                }

                Surface(
                    color = InputBg,
                    shape = RoundedCornerShape(14.dp),
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        if (isEnabled && isConnected) NeonEmerald.copy(alpha = 0.4f)
                        else if (isEnabled) NeonAmber.copy(alpha = 0.4f)
                        else BorderCharcoal
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(statusColor)
                        )
                        Column {
                            Text(
                                text = statusLabel,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isEnabled) statusColor else TextPrimary
                            )
                            Text(
                                text = statusSubtitle,
                                fontSize = 11.sp,
                                color = TextMuted
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Close", color = TextSecondary)
                    }

                    Button(
                        onClick = { viewModel.openGmailNotificationSettings(context) },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = NeonEmerald,
                            contentColor = OledBlack
                        ),
                        modifier = Modifier.weight(1.4f)
                    ) {
                        Text(
                            if (isEnabled) "Notification Settings" else "Grant Access",
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}
