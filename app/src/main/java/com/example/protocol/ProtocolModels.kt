package com.example.protocol

import kotlinx.serialization.Serializable

enum class ConnectionTier(val label: String, val badgeCode: String) {
    LAN_DIRECT("LAN Direct", "LAN Direct"),
    QR_MANUAL_HOTSPOT("LAN Direct • Hotspot", "LAN Direct"),
    WEBRTC_RELAY_443("P2P Internet / Enterprise Relay", "Enterprise Relay")
}

enum class TransferDirection {
    SEND,
    RECEIVE
}

enum class TransferStatus {
    IDLE,
    WAITING_ACCEPT,
    CONNECTING,
    TRANSFERRING,
    VERIFYING,
    COMPLETED,
    DECLINED,
    FAILED,
    CANCELLED
}

@Serializable
data class PeerDevice(
    val id: String,
    val alias: String,
    val deviceModel: String,
    val platform: String = "android",
    val ipAddress: String = "",
    val port: Int = 53317,
    val fingerprintSha256: String = "",
    val tier: ConnectionTier = ConnectionTier.LAN_DIRECT,
    val roomCode: String = "",
    val lastSeenMs: Long = System.currentTimeMillis(),
    val isTrusted: Boolean = false
)

@Serializable
data class MulticastAnnouncement(
    val protocolVersion: String = "1.0",
    val deviceId: String,
    val alias: String,
    val deviceModel: String,
    val platform: String = "android",
    val port: Int = 53317,
    val fingerprintSha256: String,
    val announce: Boolean = true
)

@Serializable
data class FileMetadataDto(
    val id: String,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val sha256: String = "",
    val isFolderArchive: Boolean = false
)

@Serializable
data class TransferOfferDto(
    val sessionId: String,
    val senderId: String,
    val senderAlias: String,
    val senderModel: String,
    val senderFingerprint: String,
    val files: List<FileMetadataDto>,
    val totalBytes: Long,
    val textSnippet: String? = null
)

@Serializable
data class TransferAcceptDto(
    val sessionId: String,
    val accepted: Boolean,
    val reason: String? = null
)

@Serializable
data class FileUploadAckDto(
    val sessionId: String,
    val fileId: String,
    val verifiedSha256: String,
    val matches: Boolean
)

@Serializable
data class SignalingEnvelope(
    val type: String,
    val roomCode: String? = null,
    val peerId: String? = null,
    val alias: String? = null,
    val platform: String? = "android",
    val targetPeerId: String? = null,
    val sdp: String? = null,
    val candidate: String? = null,
    val sdpMid: String? = null,
    val sdpMLineIndex: Int? = null,
    val message: String? = null,
    val timestamp: Long = System.currentTimeMillis()
)

@Serializable
data class DataChannelPacketHeader(
    val type: String, // "offer", "accept", "reject", "file-start", "file-end", "text-snippet", "complete"
    val sessionId: String = "",
    val fileId: String = "",
    val fileName: String = "",
    val mimeType: String = "application/octet-stream",
    val sizeBytes: Long = 0L,
    val sha256: String = "",
    val textSnippet: String? = null,
    val senderAlias: String = "",
    val senderId: String = "",
    val files: List<FileMetadataDto> = emptyList()
)

@Serializable
data class QrPairingPayload(
    val v: Int = 1,
    val mode: String, // "lan" or "relay"
    val ip: String = "",
    val port: Int = 53317,
    val roomCode: String = "",
    val signalingUrl: String = "",
    val alias: String = "",
    val fp: String = ""
)

data class TransferProgressState(
    val sessionId: String = "",
    val peerAlias: String = "",
    val direction: TransferDirection = TransferDirection.SEND,
    val tier: ConnectionTier = ConnectionTier.LAN_DIRECT,
    val currentFileName: String = "",
    val currentFileIndex: Int = 0,
    val totalFiles: Int = 0,
    val bytesTransferred: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val etaSeconds: Long = 0L,
    val status: TransferStatus = TransferStatus.IDLE,
    val errorMessage: String? = null
) {
    val progressFraction: Float
        get() = if (totalBytes > 0L) (bytesTransferred.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}
