package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "transfer_history")
data class TransferHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: String,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val sha256: String,
    val direction: String, // "SEND" or "RECEIVE"
    val peerAlias: String,
    val tierLabel: String,
    val status: String, // "COMPLETED", "FAILED", "DECLINED"
    val contentUri: String = "",
    val textSnippet: String? = null,
    val timestampMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "trusted_devices")
data class TrustedDeviceEntity(
    @PrimaryKey val deviceId: String,
    val alias: String,
    val fingerprintSha256: String,
    val addedAtMs: Long = System.currentTimeMillis()
)
