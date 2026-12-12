package com.example.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material.icons.rounded.WifiTetheringOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.network.hotspot.LocalHotspotInfo
import com.example.network.hotspot.QrCodeHelper
import com.example.network.lan.IncomingTransferRequest
import com.example.network.webrtc.SignalingConnectionState
import com.example.protocol.DeviceAliasGenerator
import com.example.protocol.TransferProgressState
import com.example.protocol.TransferStatus

@Composable
fun ReceiveScreen(
    deviceAlias: String,
    fingerprint: String,
    localIp: String,
    serverPort: Int,
    activeRoomPin: String,
    hotspotInfo: LocalHotspotInfo,
    signalingState: SignalingConnectionState,
    webRtcIceState: String,
    webRtcChannelReady: Boolean,
    transferProgress: TransferProgressState,
    lanQrJson: String,
    relayQrJson: String,
    onStartHotspot: () -> Unit,
    onStopHotspot: () -> Unit,
    onStartWebRtcRoom: (String) -> Unit,
    onDisconnectWebRtc: () -> Unit,
    onRegeneratePin: () -> String,
    onDismissProgress: () -> Unit
) {
    var qrModeIndex by remember { mutableIntStateOf(0) } // 0 = LAN Direct, 1 = WebRTC 443 Relay
    val activeQrPayload = if (qrModeIndex == 0) lanQrJson else relayQrJson
    val qrBitmap = remember(activeQrPayload) { QrCodeHelper.generateQrBitmap(activeQrPayload, 512) }

    val hotspotPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.NEARBY_WIFI_DEVICES
    } else {
        Manifest.permission.ACCESS_FINE_LOCATION
    }

    val hotspotPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) onStartHotspot()
    }

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = 720.dp)
                .fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (transferProgress.status != TransferStatus.IDLE) {
                item {
                    TransferProgressCard(progress = transferProgress, onDismiss = onDismissProgress)
                }
            }

            // Receiver Identity Card
            item {
                ElevatedCard(shape = RoundedCornerShape(22.dp)) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Ready to Receive • $deviceAlias",
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "IP: $localIp:$serverPort • Fingerprint: ${fingerprint.take(17)}...",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )

                        Spacer(modifier = Modifier.height(14.dp))

                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            SegmentedButton(
                                selected = qrModeIndex == 0,
                                onClick = { qrModeIndex = 0 },
                                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2)
                            ) {
                                Text("LAN / Hotspot QR")
                            }
                            SegmentedButton(
                                selected = qrModeIndex == 1,
                                onClick = { qrModeIndex = 1 },
                                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2)
                            ) {
                                Text("Corporate 443 QR")
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        if (qrBitmap != null) {
                            Box(
                                modifier = Modifier
                                    .size(210.dp)
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(Color.White)
                                    .padding(12.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Image(
                                    bitmap = qrBitmap.asImageBitmap(),
                                    contentDescription = "QR Pairing Code",
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = if (qrModeIndex == 0) {
                                "Scan from sender phone or enter $localIp:$serverPort"
                            } else {
                                "Scan from Web PWA or remote phone to join Room $activeRoomPin"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }

            // Tier 3: Enterprise 6-Digit PIN WebRTC Host Card
            item {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Public, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Cross-Network & Firewall Bypass (443)", style = MaterialTheme.typography.titleMedium)
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Share this 6-digit PIN across different Wi-Fi networks, mobile data, or corporate Wi-Fi. Streams E2EE via WebRTC DataChannel.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = activeRoomPin.chunked(3).joinToString(" "),
                                    style = MaterialTheme.typography.headlineMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                TextButton(onClick = { onRegeneratePin() }) {
                                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("New PIN")
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        val isConnected = signalingState is SignalingConnectionState.Connected
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (!isConnected) {
                                Button(
                                    onClick = { onStartWebRtcRoom(activeRoomPin) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("start_webrtc_room_button")
                                ) {
                                    Icon(Icons.Rounded.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Open WebRTC Room")
                                }
                            } else {
                                OutlinedButton(
                                    onClick = onDisconnectWebRtc,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(
                                        if (webRtcChannelReady) "Connected ($webRtcIceState) • Close"
                                        else "Listening ($webRtcIceState) • Close"
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Tier 2: 1-Tap Local Hotspot Fallback
            item {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.WifiTethering, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("1-Tap Local Hotspot (No Router Needed)", style = MaterialTheme.typography.titleMedium)
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        if (hotspotInfo.isActive) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text("SSID: ${hotspotInfo.ssid}", style = MaterialTheme.typography.labelLarge)
                                    Text("Password: ${hotspotInfo.passphrase}", style = MaterialTheme.typography.labelMedium)
                                    Text("Server IP: ${hotspotInfo.hostIp}:$serverPort", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                            OutlinedButton(
                                onClick = onStopHotspot,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Rounded.WifiTetheringOff, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Stop Local Hotspot")
                            }
                        } else {
                            Text(
                                text = hotspotInfo.error ?: "Creates a direct Wi-Fi hotspot so nearby devices can connect directly at full speed.",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (hotspotInfo.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            FilledTonalButton(
                                onClick = { hotspotPermissionLauncher.launch(hotspotPermission) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("start_hotspot_button")
                            ) {
                                Icon(Icons.Rounded.WifiTethering, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Create Local Hotspot")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun IncomingTransferDialog(
    request: IncomingTransferRequest,
    onRespond: (accept: Boolean, trustSender: Boolean) -> Unit
) {
    var trustSender by remember { mutableStateOf(false) }
    val offer = request.offer

    AlertDialog(
        onDismissRequest = { onRespond(false, false) },
        icon = {
            Icon(Icons.Rounded.Security, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        },
        title = {
            Text("Incoming Transfer from ${offer.senderAlias}")
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "${request.tier.label} • ${offer.senderModel}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                if (offer.files.isNotEmpty()) {
                    Text(
                        text = "${offer.files.size} file(s) • ${DeviceAliasGenerator.formatBytes(offer.totalBytes)}",
                        style = MaterialTheme.typography.titleMedium
                    )
                    offer.files.take(4).forEach { file ->
                        Text(
                            text = "• ${file.fileName} (${DeviceAliasGenerator.formatBytes(file.sizeBytes)})",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    if (offer.files.size > 4) {
                        Text(
                            text = "+ ${offer.files.size - 4} more file(s)",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
                if (!offer.textSnippet.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Text(
                            text = offer.textSnippet,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = trustSender, onCheckedChange = { trustSender = it })
                    Text("Trust ${offer.senderAlias} for future auto-accept", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onRespond(true, trustSender) },
                modifier = Modifier.testTag("accept_transfer_button")
            ) {
                Text("Accept")
            }
        },
        dismissButton = {
            TextButton(
                onClick = { onRespond(false, false) },
                modifier = Modifier.testTag("decline_transfer_button")
            ) {
                Text("Decline")
            }
        }
    )
}
