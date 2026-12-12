package com.example.protocol

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface NetworkTierState {
    data object Idle : NetworkTierState
    data class ProbingLan(val localIp: String) : NetworkTierState
    data class LanReady(val localIp: String, val port: Int) : NetworkTierState
    data class HotspotFallback(val ssid: String, val passphrase: String, val port: Int) : NetworkTierState
    data class EnterpriseWebRtcRelay(val roomCode: String, val signalingUrl: String, val iceState: String) : NetworkTierState
    data class FallbackTransition(val fromTier: ConnectionTier, val toTier: ConnectionTier, val reason: String) : NetworkTierState
}

/**
 * Deterministic 3-Tier Hybrid Connection State Machine:
 * Tier 1 (LAN Direct) -> Tier 2 (QR / Direct IP / Local Hotspot) -> Tier 3 (WebRTC + WSS/TURN 443)
 */
class NetworkTierStateMachine {
    private val _state = MutableStateFlow<NetworkTierState>(NetworkTierState.Idle)
    val state: StateFlow<NetworkTierState> = _state.asStateFlow()

    private val _activeTier = MutableStateFlow(ConnectionTier.LAN_DIRECT)
    val activeTier: StateFlow<ConnectionTier> = _activeTier.asStateFlow()

    fun enterLanProbe(localIp: String) {
        _activeTier.value = ConnectionTier.LAN_DIRECT
        _state.value = NetworkTierState.ProbingLan(localIp)
    }

    fun markLanReady(localIp: String, port: Int) {
        _activeTier.value = ConnectionTier.LAN_DIRECT
        _state.value = NetworkTierState.LanReady(localIp, port)
    }

    fun escalateToHotspot(ssid: String, passphrase: String, port: Int, reason: String = "Multicast blocked or offline") {
        val prev = _activeTier.value
        _state.value = NetworkTierState.FallbackTransition(prev, ConnectionTier.QR_MANUAL_HOTSPOT, reason)
        _activeTier.value = ConnectionTier.QR_MANUAL_HOTSPOT
        _state.value = NetworkTierState.HotspotFallback(ssid, passphrase, port)
    }

    fun escalateToEnterpriseWebRtc(roomCode: String, signalingUrl: String, iceState: String, reason: String = "Corporate AP Isolation bypass") {
        val prev = _activeTier.value
        if (prev != ConnectionTier.WEBRTC_RELAY_443) {
            _state.value = NetworkTierState.FallbackTransition(prev, ConnectionTier.WEBRTC_RELAY_443, reason)
        }
        _activeTier.value = ConnectionTier.WEBRTC_RELAY_443
        _state.value = NetworkTierState.EnterpriseWebRtcRelay(roomCode, signalingUrl, iceState)
    }

    fun updateWebRtcIceState(roomCode: String, signalingUrl: String, iceState: String) {
        _activeTier.value = ConnectionTier.WEBRTC_RELAY_443
        _state.value = NetworkTierState.EnterpriseWebRtcRelay(roomCode, signalingUrl, iceState)
    }
}
