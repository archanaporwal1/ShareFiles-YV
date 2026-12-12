package com.example.network.lan

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import com.example.protocol.ConnectionTier
import com.example.protocol.MulticastAnnouncement
import com.example.protocol.PeerDevice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.net.DatagramPacket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap

class MulticastDiscoveryManager(
    private val context: Context,
    private val scope: CoroutineScope
) {
    companion object {
        const val MULTICAST_GROUP = "224.0.0.167"
        const val DEFAULT_PORT = 53317
        private const val PEER_TTL_MS = 12_000L
    }

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val peersMap = ConcurrentHashMap<String, PeerDevice>()

    private val _discoveredPeers = MutableStateFlow<List<PeerDevice>>(emptyList())
    val discoveredPeers: StateFlow<List<PeerDevice>> = _discoveredPeers.asStateFlow()

    private val _multicastBlockedHint = MutableStateFlow(false)
    val multicastBlockedHint: StateFlow<Boolean> = _multicastBlockedHint.asStateFlow()

    private var discoveryJob: Job? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var socket: MulticastSocket? = null

    fun getLocalIpAddress(): String {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            interfaces
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { !it.isLoopbackAddress && it.isSiteLocalAddress }
                ?.hostAddress ?: "0.0.0.0"
        } catch (_: Exception) {
            "0.0.0.0"
        }
    }

    fun start(
        deviceId: String,
        aliasProvider: () -> String,
        fingerprint: String,
        serverPort: Int
    ) {
        stop()
        discoveryJob = scope.launch(Dispatchers.IO) {
            try {
                val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                multicastLock = wifiManager?.createMulticastLock("ShareFilesYV_mDNS")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }

                val group = InetAddress.getByName(MULTICAST_GROUP)
                val mSocket = MulticastSocket(DEFAULT_PORT).apply {
                    reuseAddress = true
                    soTimeout = 2000
                    joinGroup(group)
                }
                socket = mSocket
                _multicastBlockedHint.value = false

                // Announcer coroutine
                launch {
                    while (isActive) {
                        try {
                            val payload = MulticastAnnouncement(
                                deviceId = deviceId,
                                alias = aliasProvider(),
                                deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
                                platform = "android",
                                port = serverPort,
                                fingerprintSha256 = fingerprint,
                                announce = true
                            )
                            val bytes = json.encodeToString(payload).toByteArray(Charsets.UTF_8)
                            val packet = DatagramPacket(bytes, bytes.size, group, DEFAULT_PORT)
                            mSocket.send(packet)
                        } catch (_: Exception) {
                            _multicastBlockedHint.value = true
                        }
                        pruneStalePeers()
                        delay(2500L)
                    }
                }

                // Listener loop
                val buffer = ByteArray(4096)
                while (isActive) {
                    try {
                        val packet = DatagramPacket(buffer, buffer.size)
                        mSocket.receive(packet)
                        val raw = String(packet.data, 0, packet.length, Charsets.UTF_8)
                        val msg = json.decodeFromString<MulticastAnnouncement>(raw)
                        if (msg.deviceId == deviceId) continue
                        val senderIp = packet.address.hostAddress ?: continue
                        if (!msg.announce) {
                            peersMap.remove(msg.deviceId)
                        } else {
                            peersMap[msg.deviceId] = PeerDevice(
                                id = msg.deviceId,
                                alias = msg.alias,
                                deviceModel = msg.deviceModel,
                                platform = msg.platform,
                                ipAddress = senderIp,
                                port = msg.port,
                                fingerprintSha256 = msg.fingerprintSha256,
                                tier = ConnectionTier.LAN_DIRECT,
                                lastSeenMs = System.currentTimeMillis()
                            )
                        }
                        _discoveredPeers.value = peersMap.values.sortedByDescending { it.lastSeenMs }
                    } catch (_: java.net.SocketTimeoutException) {
                        pruneStalePeers()
                    } catch (_: Exception) {
                        if (isActive) delay(500L)
                    }
                }
            } catch (_: Exception) {
                _multicastBlockedHint.value = true
            }
        }
    }

    private fun pruneStalePeers() {
        val now = System.currentTimeMillis()
        var changed = false
        peersMap.entries.removeIf { (_, peer) ->
            val expired = (now - peer.lastSeenMs) > PEER_TTL_MS
            if (expired) changed = true
            expired
        }
        if (changed) {
            _discoveredPeers.value = peersMap.values.sortedByDescending { it.lastSeenMs }
        }
    }

    fun addManualPeer(peer: PeerDevice) {
        peersMap[peer.id] = peer.copy(lastSeenMs = System.currentTimeMillis())
        _discoveredPeers.value = peersMap.values.sortedByDescending { it.lastSeenMs }
    }

    fun stop() {
        discoveryJob?.cancel()
        discoveryJob = null
        try {
            socket?.close()
        } catch (_: Exception) { }
        socket = null
        try {
            if (multicastLock?.isHeld == true) multicastLock?.release()
        } catch (_: Exception) { }
        multicastLock = null
    }
}
