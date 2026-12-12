package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.Brightness4
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.local.TrustedDeviceEntity
import com.example.data.local.UserPreferences

@Composable
fun SettingsScreen(
    preferences: UserPreferences,
    trustedDevices: List<TrustedDeviceEntity>,
    onToggleDarkMode: (Boolean) -> Unit,
    onUpdateAlias: (String) -> Unit,
    onToggleAutoAccept: (Boolean) -> Unit,
    onUpdateSignalingUrl: (String) -> Unit,
    onUntrustDevice: (String) -> Unit,
    onOpenLegal: (LegalTopic) -> Unit
) {
    val context = LocalContext.current
    var showAliasDialog by remember { mutableStateOf(false) }
    var showSignalingDialog by remember { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = 720.dp)
                .fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Appearance & Theme Toggle
            item {
                Card(shape = RoundedCornerShape(20.dp)) {
                    ListItem(
                        headlineContent = { Text("Dark Mode") },
                        supportingContent = {
                            Text(if (preferences.isDarkMode) "Midnight Navy theme active" else "Clean Light theme active")
                        },
                        leadingContent = {
                            Icon(Icons.Rounded.Brightness4, contentDescription = null)
                        },
                        trailingContent = {
                            Switch(
                                checked = preferences.isDarkMode,
                                onCheckedChange = onToggleDarkMode,
                                modifier = Modifier.testTag("dark_mode_switch")
                            )
                        }
                    )
                }
            }

            // Device Identity & Security
            item {
                Card(shape = RoundedCornerShape(20.dp)) {
                    Column {
                        ListItem(
                            headlineContent = { Text("Device Alias") },
                            supportingContent = { Text(preferences.deviceAlias) },
                            leadingContent = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                            modifier = Modifier
                                .clickable { showAliasDialog = true }
                                .testTag("edit_alias_row")
                        )
                        ListItem(
                            headlineContent = { Text("Auto-Accept from Trusted Devices") },
                            supportingContent = { Text("Skip accept prompt for verified fingerprints") },
                            leadingContent = { Icon(Icons.Rounded.VerifiedUser, contentDescription = null) },
                            trailingContent = {
                                Switch(
                                    checked = preferences.autoAcceptTrusted,
                                    onCheckedChange = onToggleAutoAccept,
                                    modifier = Modifier.testTag("auto_accept_switch")
                                )
                            }
                        )
                        ListItem(
                            headlineContent = { Text("Signaling & TURN Server URL (HTTPS / WSS)") },
                            supportingContent = { Text(preferences.signalingServerUrl) },
                            leadingContent = { Icon(Icons.Rounded.Dns, contentDescription = null) },
                            modifier = Modifier.clickable { showSignalingDialog = true }
                        )
                    }
                }
            }

            // Trusted Devices
            if (trustedDevices.isNotEmpty()) {
                item {
                    Card(shape = RoundedCornerShape(20.dp)) {
                        Column(modifier = Modifier.padding(vertical = 6.dp)) {
                            Text(
                                text = "Trusted Devices",
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                            )
                            trustedDevices.forEach { dev ->
                                ListItem(
                                    headlineContent = { Text(dev.alias) },
                                    supportingContent = { Text(dev.fingerprintSha256.take(23)) },
                                    trailingContent = {
                                        IconButton(onClick = { onUntrustDevice(dev.deviceId) }) {
                                            Icon(Icons.Rounded.Delete, contentDescription = "Remove trusted device")
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // Google Play Compliance: Privacy, Terms, Help & Support
            item {
                Card(shape = RoundedCornerShape(20.dp)) {
                    Column {
                        ListItem(
                            headlineContent = { Text("Privacy Policy") },
                            supportingContent = { Text("Zero accounts, zero ads, no cloud storage") },
                            leadingContent = { Icon(Icons.Rounded.PrivacyTip, contentDescription = null) },
                            modifier = Modifier
                                .clickable { onOpenLegal(LegalTopic.PRIVACY) }
                                .testTag("privacy_policy_row")
                        )
                        ListItem(
                            headlineContent = { Text("Terms of Use") },
                            supportingContent = { Text("ShareFiles-YV (in.sharefiles.yourview) terms") },
                            leadingContent = { Icon(Icons.Rounded.Description, contentDescription = null) },
                            modifier = Modifier
                                .clickable { onOpenLegal(LegalTopic.TERMS) }
                                .testTag("terms_row")
                        )
                        ListItem(
                            headlineContent = { Text("Help & Corporate Wi-Fi Guide") },
                            supportingContent = { Text("FAQ, 3-Tier fallback guide & troubleshooting") },
                            leadingContent = { Icon(Icons.AutoMirrored.Rounded.HelpOutline, contentDescription = null) },
                            modifier = Modifier
                                .clickable { onOpenLegal(LegalTopic.HELP) }
                                .testTag("help_row")
                        )
                        ListItem(
                            headlineContent = { Text("Contact Support") },
                            supportingContent = { Text("yourview.in@gmail.com") },
                            leadingContent = { Icon(Icons.Rounded.Email, contentDescription = null) },
                            modifier = Modifier.clickable {
                                val intent = Intent(Intent.ACTION_SENDTO).apply {
                                    data = Uri.parse("mailto:yourview.in@gmail.com")
                                    putExtra(Intent.EXTRA_SUBJECT, "ShareFiles-YV Support")
                                }
                                runCatching { context.startActivity(intent) }
                            }
                        )
                    }
                }
            }

            item {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "ShareFiles-YV • Package: in.sharefiles.yourview • v1.0.0",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp)
                )
            }
        }
    }

    if (showAliasDialog) {
        var draftAlias by remember { mutableStateOf(preferences.deviceAlias) }
        AlertDialog(
            onDismissRequest = { showAliasDialog = false },
            title = { Text("Edit Device Alias") },
            text = {
                OutlinedTextField(
                    value = draftAlias,
                    onValueChange = { draftAlias = it },
                    label = { Text("Visible device name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    onUpdateAlias(draftAlias)
                    showAliasDialog = false
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showAliasDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showSignalingDialog) {
        var draftUrl by remember { mutableStateOf(preferences.signalingServerUrl) }
        AlertDialog(
            onDismissRequest = { showSignalingDialog = false },
            title = { Text("Signaling Server URL") },
            text = {
                OutlinedTextField(
                    value = draftUrl,
                    onValueChange = { draftUrl = it },
                    label = { Text("https://your-hostinger-domain.com") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    onUpdateSignalingUrl(draftUrl)
                    showSignalingDialog = false
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showSignalingDialog = false }) { Text("Cancel") }
            }
        )
    }
}
