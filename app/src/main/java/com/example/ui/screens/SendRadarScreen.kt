package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.LaptopMac
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Pin
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.protocol.ConnectionTier
import com.example.protocol.DeviceAliasGenerator
import com.example.protocol.PeerDevice
import com.example.protocol.PreparedTransferFile
import com.example.protocol.TransferProgressState
import com.example.protocol.TransferStatus
import com.example.ui.theme.TierHotspotColor
import com.example.ui.theme.TierLanColor
import com.example.ui.theme.TierWebRtcColor

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SendRadarScreen(
    deviceAlias: String,
    localIp: String,
    serverPort: Int,
    discoveredPeers: List<PeerDevice>,
    multicastBlockedHint: Boolean,
    stagedFiles: List<PreparedTransferFile>,
    stagedTextSnippet: String,
    isPreparingFiles: Boolean,
    transferProgress: TransferProgressState,
    webRtcChannelReady: Boolean,
    webRtcRemoteAlias: String?,
    onAddMediaUris: (List<android.net.Uri>) -> Unit,
    onAddDocumentUris: (List<android.net.Uri>) -> Unit,
    onAddFolderUri: (android.net.Uri) -> Unit,
    onRemoveStagedFile: (String) -> Unit,
    onSetTextSnippet: (String) -> Unit,
    onClearStaged: () -> Unit,
    onSendToLanPeer: (PeerDevice) -> Unit,
    onSendOverWebRtc: () -> Unit,
    onRefreshRadar: () -> Unit,
    onOpenQrScanner: () -> Unit,
    onConnectPinRoom: (String) -> Unit,
    onProbeManualIp: (String, Int) -> Unit,
    onDismissProgress: () -> Unit
) {
    var showTextDialog by remember { mutableStateOf(false) }
    var showPinDialog by remember { mutableStateOf(false) }
    var showManualIpDialog by remember { mutableStateOf(false) }

    val mediaPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia()
    ) { uris -> if (uris.isNotEmpty()) onAddMediaUris(uris) }

    val docPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris -> if (uris.isNotEmpty()) onAddDocumentUris(uris) }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri -> if (uri != null) onAddFolderUri(uri) }

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = 720.dp)
                .fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Identity & Radar Header
            item {
                ElevatedCard(
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.elevatedCardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        PulsingRadarOrb(
                            isActive = true,
                            modifier = Modifier.size(64.dp)
                        )
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = deviceAlias,
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "LAN $localIp:$serverPort • Ready",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "${discoveredPeers.size} nearby peer(s) discovered",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(
                            onClick = onRefreshRadar,
                            modifier = Modifier.testTag("refresh_radar_button")
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Refresh Radar")
                        }
                    }
                }
            }

            // Corporate AP Isolation / Multicast Blocked Fallback Hint
            if (multicastBlockedHint) {
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.WarningAmber,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Corporate Wi-Fi / Multicast Restricted",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                                Text(
                                    text = "Use 6-Digit Room PIN (WebRTC over Port 443) or QR/Manual IP.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                            }
                            TextButton(onClick = { showPinDialog = true }) {
                                Text("Use PIN")
                            }
                        }
                    }
                }
            }

            // Active Transfer Progress Card
            if (transferProgress.status != TransferStatus.IDLE) {
                item {
                    TransferProgressCard(
                        progress = transferProgress,
                        onDismiss = onDismissProgress
                    )
                }
            }

            // Stage Files / Folders / Text Section
            item {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Select Content to Share",
                                style = MaterialTheme.typography.titleMedium
                            )
                            if (stagedFiles.isNotEmpty() || stagedTextSnippet.isNotBlank()) {
                                TextButton(onClick = onClearStaged) {
                                    Text("Clear")
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AttachChipButton(
                                icon = Icons.Rounded.PhotoLibrary,
                                label = "Photos & Videos",
                                tag = "pick_media_button"
                            ) {
                                mediaPicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                                )
                            }
                            AttachChipButton(
                                icon = Icons.Rounded.InsertDriveFile,
                                label = "Files & APKs",
                                tag = "pick_files_button"
                            ) {
                                docPicker.launch(arrayOf("*/*"))
                            }
                            AttachChipButton(
                                icon = Icons.Rounded.FolderZip,
                                label = "Folder (Auto-Zip)",
                                tag = "pick_folder_button"
                            ) {
                                folderPicker.launch(null)
                            }
                            AttachChipButton(
                                icon = Icons.Rounded.TextFields,
                                label = "Text Snippet",
                                tag = "add_text_button"
                            ) {
                                showTextDialog = true
                            }
                        }

                        AnimatedVisibility(visible = isPreparingFiles) {
                            Column(modifier = Modifier.padding(top = 12.dp)) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "Computing SHA-256 & preparing stream...",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        if (stagedFiles.isNotEmpty() || stagedTextSnippet.isNotBlank()) {
                            Spacer(modifier = Modifier.height(12.dp))
                            stagedFiles.forEach { item ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 3.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = if (item.isFolderArchive) Icons.Rounded.FolderZip else Icons.Rounded.Description,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = item.fileName,
                                                style = MaterialTheme.typography.bodyMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = DeviceAliasGenerator.formatBytes(item.sizeBytes),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        IconButton(onClick = { onRemoveStagedFile(item.id) }) {
                                            Icon(Icons.Rounded.Close, contentDescription = "Remove ${item.fileName}")
                                        }
                                    }
                                }
                            }
                            if (stagedTextSnippet.isNotBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 3.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(Icons.Rounded.TextFields, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Text(
                                            text = stagedTextSnippet,
                                            style = MaterialTheme.typography.bodySmall,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        IconButton(onClick = { onSetTextSnippet("") }) {
                                            Icon(Icons.Rounded.Close, contentDescription = "Remove text snippet")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Hybrid Pairing Actions (Tier 2 & Tier 3)
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    FilledTonalButton(
                        onClick = onOpenQrScanner,
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp)
                            .testTag("scan_qr_button"),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Rounded.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Scan QR", maxLines = 1)
                    }
                    FilledTonalButton(
                        onClick = { showPinDialog = true },
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp)
                            .testTag("room_pin_button"),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Rounded.Pin, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("6-Digit PIN", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = { showManualIpDialog = true },
                        modifier = Modifier
                            .height(50.dp)
                            .testTag("manual_ip_button"),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = "Manual IP")
                    }
                }
            }

            // Connected Tier 3 WebRTC Peer Card
            if (webRtcChannelReady) {
                item {
                    Card(
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onSendOverWebRtc)
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.Public, contentDescription = null, tint = TierWebRtcColor)
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = webRtcRemoteAlias ?: "WebRTC Relay Peer",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = "Tier 3 • DTLS E2EE DataChannel Ready",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                            }
                            Button(
                                onClick = onSendOverWebRtc,
                                modifier = Modifier.testTag("send_webrtc_button")
                            ) {
                                Icon(Icons.Rounded.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Send")
                            }
                        }
                    }
                }
            }

            // Discovered Nearby LAN Peers
            item {
                Text(
                    text = "Nearby Devices (LAN & Direct)",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }

            if (discoveredPeers.isEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Wifi,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(36.dp)
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "Scanning local network...",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Open ShareFiles-YV on the receiving phone or web browser, or pair via QR / 6-Digit PIN.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(discoveredPeers, key = { it.id }) { peer ->
                    PeerDeviceCard(
                        peer = peer,
                        onSendClick = { onSendToLanPeer(peer) }
                    )
                }
            }
        }
    }

    if (showTextDialog) {
        var draft by remember { mutableStateOf(stagedTextSnippet) }
        AlertDialog(
            onDismissRequest = { showTextDialog = false },
            title = { Text("Attach Text or Link") },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    label = { Text("Paste text, notes, or URL") },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    onSetTextSnippet(draft.trim())
                    showTextDialog = false
                }) { Text("Attach") }
            },
            dismissButton = {
                TextButton(onClick = { showTextDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showPinDialog) {
        var pin by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showPinDialog = false },
            title = { Text("Cross-Network & Enterprise Pairing (443)") },
            text = {
                Column {
                    Text(
                        text = "Enter the 6-digit Room PIN shown on the receiving browser or phone to pair across different Wi-Fi networks, mobile data, or corporate firewalls.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = pin,
                        onValueChange = { pin = it.filter { ch -> ch.isDigit() }.take(6) },
                        label = { Text("6-Digit Room PIN") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = pin.length == 6,
                    onClick = {
                        onConnectPinRoom(pin)
                        showPinDialog = false
                    }
                ) { Text("Join Room") }
            },
            dismissButton = {
                TextButton(onClick = { showPinDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showManualIpDialog) {
        var ip by remember { mutableStateOf("") }
        var port by remember { mutableStateOf("53317") }
        AlertDialog(
            onDismissRequest = { showManualIpDialog = false },
            title = { Text("Manual Direct IP Pairing") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = ip,
                        onValueChange = { ip = it },
                        label = { Text("Peer IP Address (e.g. 192.168.1.42)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = port,
                        onValueChange = { port = it.filter { ch -> ch.isDigit() }.take(5) },
                        label = { Text("Port") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = ip.isNotBlank(),
                    onClick = {
                        onProbeManualIp(ip, port.toIntOrNull() ?: 53317)
                        showManualIpDialog = false
                    }
                ) { Text("Connect") }
            },
            dismissButton = {
                TextButton(onClick = { showManualIpDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun AttachChipButton(
    icon: ImageVector,
    label: String,
    tag: String,
    onClick: () -> Unit
) {
    AssistChip(
        onClick = onClick,
        label = { Text(label) },
        leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp)) },
        modifier = Modifier.testTag(tag)
    )
}

@Composable
private fun PeerDeviceCard(peer: PeerDevice, onSendClick: () -> Unit) {
    ElevatedCard(
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSendClick)
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = CircleShape,
                color = TierLanColor.copy(alpha = 0.16f),
                modifier = Modifier.size(46.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = when (peer.platform.lowercase()) {
                            "web" -> Icons.Rounded.LaptopMac
                            "desktop" -> Icons.Rounded.Computer
                            else -> Icons.Rounded.PhoneAndroid
                        },
                        contentDescription = null,
                        tint = TierLanColor
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(peer.alias, style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "${peer.deviceModel} • ${peer.ipAddress}:${peer.port}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Button(
                onClick = onSendClick,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.testTag("send_peer_${peer.id}")
            ) {
                Icon(Icons.Rounded.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Send")
            }
        }
    }
}

@Composable
fun TransferProgressCard(
    progress: TransferProgressState,
    onDismiss: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when (progress.status) {
                            TransferStatus.WAITING_ACCEPT -> "Waiting for ${progress.peerAlias} to accept..."
                            TransferStatus.TRANSFERRING -> "${progress.direction.name}: ${progress.currentFileName}"
                            TransferStatus.COMPLETED -> "Transfer Completed"
                            TransferStatus.FAILED -> "Transfer Failed"
                            else -> progress.status.name
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    val badgeColor = when (progress.tier) {
                        ConnectionTier.LAN_DIRECT -> TierLanColor
                        ConnectionTier.QR_MANUAL_HOTSPOT -> TierHotspotColor
                        ConnectionTier.WEBRTC_RELAY_443 -> TierWebRtcColor
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = badgeColor.copy(alpha = 0.16f)
                    ) {
                        Text(
                            text = progress.tier.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = badgeColor,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
                if (progress.status == TransferStatus.COMPLETED || progress.status == TransferStatus.FAILED) {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "Dismiss progress")
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            if (progress.status == TransferStatus.WAITING_ACCEPT) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            } else if (progress.status == TransferStatus.TRANSFERRING) {
                LinearProgressIndicator(
                    progress = { progress.progressFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(CircleShape)
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${DeviceAliasGenerator.formatBytes(progress.bytesTransferred)} / ${DeviceAliasGenerator.formatBytes(progress.totalBytes)}",
                        style = MaterialTheme.typography.labelSmall
                    )
                    Text(
                        text = "${DeviceAliasGenerator.formatSpeed(progress.speedBytesPerSec)} • ETA ${DeviceAliasGenerator.formatEta(progress.etaSeconds)}",
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            } else if (!progress.errorMessage.isNullOrBlank()) {
                Text(
                    text = progress.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
fun PulsingRadarOrb(
    isActive: Boolean,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "radar_pulse")
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "pulse_ring"
    )
    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.secondary

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val maxR = size.minDimension / 2f
            if (isActive) {
                drawCircle(
                    color = primaryColor.copy(alpha = (1f - pulse) * 0.45f),
                    radius = maxR * (0.35f + 0.65f * pulse),
                    center = center,
                    style = Stroke(width = 2.dp.toPx())
                )
                val pulse2 = (pulse + 0.5f) % 1f
                drawCircle(
                    color = secondaryColor.copy(alpha = (1f - pulse2) * 0.35f),
                    radius = maxR * (0.35f + 0.65f * pulse2),
                    center = center,
                    style = Stroke(width = 1.5.dp.toPx())
                )
            }
            drawCircle(
                color = primaryColor.copy(alpha = 0.2f),
                radius = maxR * 0.42f,
                center = center
            )
            drawCircle(
                color = primaryColor,
                radius = maxR * 0.2f,
                center = center
            )
        }
    }
}
