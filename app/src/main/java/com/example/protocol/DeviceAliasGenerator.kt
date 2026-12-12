package com.example.protocol

import java.security.MessageDigest
import java.util.UUID
import kotlin.random.Random

object DeviceAliasGenerator {
    private val adjectives = listOf(
        "Swift", "Cobalt", "Solar", "Crystal", "Nimble", "Arctic",
        "Emerald", "Velvet", "Sonic", "Astral", "Prism", "Quantum"
    )
    private val nouns = listOf(
        "Falcon", "Lynx", "Otter", "Hawk", "Fox", "Raven",
        "Viper", "Phoenix", "Horizon", "Comet", "Beacon", "Pulse"
    )

    fun randomAlias(): String {
        return "${adjectives.random()} ${nouns.random()}"
    }

    fun generateRoomPin(): String {
        return Random.nextInt(100_000, 1_000_000).toString()
    }

    fun generateDeviceId(): String = UUID.randomUUID().toString()

    fun generateFingerprintSha256(seed: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray())
        return digest.joinToString(":") { "%02X".format(it) }.take(47)
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return "%.1f KB".format(kb)
        val mb = kb / 1024.0
        if (mb < 1024) return "%.2f MB".format(mb)
        val gb = mb / 1024.0
        return "%.2f GB".format(gb)
    }

    fun formatSpeed(bytesPerSec: Long): String {
        if (bytesPerSec <= 0L) return "0.0 MB/s"
        val mbps = bytesPerSec / (1024.0 * 1024.0)
        return if (mbps >= 0.1) "%.2f MB/s".format(mbps) else "%.0f KB/s".format(bytesPerSec / 1024.0)
    }

    fun formatEta(seconds: Long): String {
        if (seconds <= 0L) return "--"
        val mins = seconds / 60
        val secs = seconds % 60
        return if (mins > 0) "${mins}m ${secs}s" else "${secs}s"
    }
}
