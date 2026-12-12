package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

enum class LegalTopic(val title: String) {
    PRIVACY("Privacy Policy"),
    TERMS("Terms of Use"),
    HELP("Help & Support")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LegalInfoScreen(
    topic: LegalTopic,
    onBack: () -> Unit
) {
    BackHandler { onBack() }
    val context = LocalContext.current

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(topic.title) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("legal_back_button")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier.widthIn(max = 700.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                val sections = when (topic) {
                    LegalTopic.PRIVACY -> listOf(
                        "1. Zero-Account & Local-First Design" to
                            "ShareFiles-YV (in.sharefiles.yourview) does not require user registration, accounts, phone numbers, or email login. Your device alias (e.g., Swift Falcon) and SHA-256 fingerprint are generated locally and stored only on your device.",
                        "2. Direct Peer-to-Peer File Transfers" to
                            "Files, folders, photos, videos, APKs, and text snippets are transmitted directly between sender and receiver over your local Wi-Fi (Tier 1), local-only hotspot (Tier 2), or end-to-end DTLS-encrypted WebRTC DataChannels (Tier 3). ShareFiles-YV never uploads your files to cloud storage.",
                        "3. Minimal Google Play Compliant Permissions" to
                            "ShareFiles-YV does not request broad external storage permissions. File and media selection uses the Android Photo Picker and Storage Access Framework (SAF), and received files are saved via MediaStore Downloads. Camera permission is requested only when you open the QR Scanner, and Nearby Wi-Fi permission is requested only when creating a Local-Only Hotspot.",
                        "4. Signaling & Local History" to
                            "When using Tier 3 6-Digit Room PIN pairing, the signaling server temporarily relays anonymous WebRTC SDP/ICE handshake messages and discards them when the room closes. Transfer history is stored strictly locally in your device's Room SQLite database and can be cleared anytime.",
                        "5. Zero Ads & Contact" to
                            "ShareFiles-YV contains zero advertisements and zero third-party ad tracking SDKs. For privacy questions or data inquiries, contact: yourview.in@gmail.com."
                    )
                    LegalTopic.TERMS -> listOf(
                        "1. Acceptance of Terms" to
                            "By using ShareFiles-YV (package in.sharefiles.yourview), you agree to use the application responsibly and in compliance with applicable local and organizational network policies.",
                        "2. User Responsibility & Consent" to
                            "You are solely responsible for the files, folders, APKs, and text you share. Receivers must explicitly accept incoming transfers (unless they opt in to Auto-Accept for a specific trusted device).",
                        "3. Security & Verification" to
                            "ShareFiles-YV verifies every transferred file using SHA-256 checksums and uses DTLS/TLS encryption where applicable. Always verify the sender alias and device fingerprint before accepting unknown transfers.",
                        "4. No Warranty & Liability" to
                            "ShareFiles-YV is provided as-is without warranties of uninterrupted network availability across restricted third-party firewalls. Support inquiries may be directed to yourview.in@gmail.com."
                    )
                    LegalTopic.HELP -> listOf(
                        "Tier 1: Home Wi-Fi / LAN Direct (Fastest)" to
                            "Ensure both devices are on the same Wi-Fi network. Open Send on one device and Receive on the other. Nearby devices appear automatically on the Radar.",
                        "Tier 2: QR Code, Manual IP & 1-Tap Hotspot" to
                            "If multicast discovery is blocked, tap 'Scan QR' or enter the receiver's IP:Port manually. When no Wi-Fi router is available, open Receive -> 'Create Local Hotspot' and connect the second device to the displayed SSID and password.",
                        "Tier 3: Corporate / Enterprise Wi-Fi (Port 443)" to
                            "Corporate networks often enforce AP/Client Isolation. Open Receive -> 'Open WebRTC Room' to generate a 6-digit PIN, then join the same PIN from the sender phone or Web PWA. Traffic routes over standard Port 443 WSS/WebRTC.",
                        "Where are received files saved?" to
                            "Received files are saved to Downloads/ShareFiles-YV on Android 10+ and can also be opened or shared directly from the History tab.",
                        "Need Assistance?" to
                            "Email our support team anytime at yourview.in@gmail.com with your device model and network type."
                    )
                }

                sections.forEach { (heading, body) ->
                    Card(
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(heading, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }

                Button(
                    onClick = {
                        val intent = Intent(Intent.ACTION_SENDTO).apply {
                            data = Uri.parse("mailto:yourview.in@gmail.com")
                            putExtra(Intent.EXTRA_SUBJECT, "ShareFiles-YV (${topic.title})")
                        }
                        runCatching { context.startActivity(intent) }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Rounded.Email, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Email Support: yourview.in@gmail.com")
                }
            }
        }
    }
}
