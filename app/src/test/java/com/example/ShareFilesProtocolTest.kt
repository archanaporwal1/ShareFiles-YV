package com.example

import com.example.protocol.ChunkProcessor
import com.example.protocol.ConnectionTier
import com.example.protocol.DeviceAliasGenerator
import com.example.protocol.NetworkTierState
import com.example.protocol.NetworkTierStateMachine
import com.example.protocol.QrPairingPayload
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class ShareFilesProtocolTest {

    @Test
    fun `3-tier network state machine transitions cleanly`() {
        val sm = NetworkTierStateMachine()
        assertEquals(NetworkTierState.Idle, sm.state.value)

        sm.enterLanProbe("192.168.1.15")
        assertEquals(ConnectionTier.LAN_DIRECT, sm.activeTier.value)

        sm.markLanReady("192.168.1.15", 53317)
        assertTrue(sm.state.value is NetworkTierState.LanReady)

        sm.escalateToHotspot("ShareFiles-YV", "pass1234", 53317)
        assertEquals(ConnectionTier.QR_MANUAL_HOTSPOT, sm.activeTier.value)

        sm.escalateToEnterpriseWebRtc("482910", "wss://signal.example.com", "CONNECTED")
        assertEquals(ConnectionTier.WEBRTC_RELAY_443, sm.activeTier.value)
        assertTrue(sm.state.value is NetworkTierState.EnterpriseWebRtcRelay)
    }

    @Test
    fun `streaming chunk copy produces identical SHA-256 digest`() = runTest {
        val payload = "ShareFiles-YV encrypted streaming payload 1234567890".repeat(2500).toByteArray()
        val expectedSha = ChunkProcessor.computeSha256(ByteArrayInputStream(payload))

        val out = ByteArrayOutputStream()
        var reportedBytes = 0L
        val streamedSha = ChunkProcessor.copyStreamWithSha256(
            input = ByteArrayInputStream(payload),
            output = out,
            expectedBytes = payload.size.toLong()
        ) { chunk -> reportedBytes += chunk }

        assertEquals(payload.size.toLong(), reportedBytes)
        assertEquals(expectedSha, streamedSha)
        assertEquals(payload.size, out.toByteArray().size)
    }

    @Test
    fun `qr pairing payload serializes and room pin is 6 digits`() {
        val pin = DeviceAliasGenerator.generateRoomPin()
        assertTrue(pin.matches(Regex("^\\d{6}$")))

        val json = Json { encodeDefaults = true }
        val encoded = json.encodeToString(
            QrPairingPayload(mode = "relay", roomCode = pin, signalingUrl = "wss://signal.example.com", alias = "Swift Falcon")
        )
        val decoded = json.decodeFromString<QrPairingPayload>(encoded)
        assertEquals(pin, decoded.roomCode)
        assertEquals("relay", decoded.mode)
    }
}
