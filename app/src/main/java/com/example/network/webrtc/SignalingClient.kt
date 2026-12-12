package com.example.network.webrtc

import com.example.protocol.SignalingEnvelope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.webrtc.PeerConnection
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

sealed interface SignalingConnectionState {
    data object Disconnected : SignalingConnectionState
    data object Connecting : SignalingConnectionState
    data class Connected(val roomCode: String) : SignalingConnectionState
    data class Error(val reason: String) : SignalingConnectionState
}

@Serializable
private data class PhpJoinRequest(
    val action: String = "join",
    val roomCode: String,
    val peerId: String,
    val alias: String,
    val platform: String = "android"
)

@Serializable
private data class PhpExistingPeer(
    val peer_id: String,
    val alias: String = "Peer",
    val platform: String = "web"
)

@Serializable
private data class PhpJoinResponse(
    val ok: Boolean = false,
    val lastId: Long = 0L,
    val existingPeers: List<PhpExistingPeer> = emptyList(),
    val error: String? = null
)

@Serializable
private data class PhpPollResponse(
    val ok: Boolean = false,
    val lastId: Long = 0L,
    val messages: List<SignalingEnvelope> = emptyList()
)

@Serializable
private data class TurnIceServerDto(
    val urls: kotlinx.serialization.json.JsonElement,
    val username: String? = null,
    val credential: String? = null
)

@Serializable
private data class TurnApiResponse(
    val ok: Boolean = false,
    val iceServers: List<TurnIceServerDto> = emptyList()
)

/**
 * Dual-mode Signaling Client supporting Hostinger PHP 8.x HTTPS polling (1.75s during pairing,
 * stopped immediately once WebRTC DataChannel opens) AND optional WSS WebSocket mode.
 */
class SignalingClient(private val scope: CoroutineScope) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .build()

    private val _connectionState = MutableStateFlow<SignalingConnectionState>(SignalingConnectionState.Disconnected)
    val connectionState: StateFlow<SignalingConnectionState> = _connectionState.asStateFlow()

    private val _incomingMessages = MutableSharedFlow<SignalingEnvelope>(extraBufferCapacity = 64)
    val incomingMessages: SharedFlow<SignalingEnvelope> = _incomingMessages.asSharedFlow()

    private var webSocket: WebSocket? = null
    private var heartbeatOrPollJob: Job? = null
    private var activeServerBase: String = ""
    private var activeRoomCode: String = ""
    private var activePeerId: String = ""
    private var isPhpHttpMode: Boolean = true
    private var lastCursorId: Long = 0L

    suspend fun fetchTurnIceServers(serverUrl: String): List<PeerConnection.IceServer> = withContext(Dispatchers.IO) {
        val fallback = listOf(
            PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
            PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer()
        )
        if (!serverUrl.startsWith("http://") && !serverUrl.startsWith("https://")) {
            return@withContext fallback
        }
        runCatching {
            val base = serverUrl.trimEnd('/')
            val req = Request.Builder().url("$base/api/turn.php").get().build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use fallback
                val raw = resp.body?.string() ?: return@use fallback
                val parsed = json.decodeFromString<TurnApiResponse>(raw)
                val servers = parsed.iceServers.flatMap { dto ->
                    val urlList = when (val el = dto.urls) {
                        is kotlinx.serialization.json.JsonPrimitive -> listOf(el.content)
                        is kotlinx.serialization.json.JsonArray -> el.mapNotNull {
                            (it as? kotlinx.serialization.json.JsonPrimitive)?.content
                        }
                        else -> emptyList()
                    }
                    urlList.map { urlStr ->
                        val builder = PeerConnection.IceServer.builder(urlStr)
                        if (!dto.username.isNullOrBlank()) builder.setUsername(dto.username)
                        if (!dto.credential.isNullOrBlank()) builder.setPassword(dto.credential)
                        builder.createIceServer()
                    }
                }
                servers.ifEmpty { fallback }
            }
        }.getOrDefault(fallback)
    }

    fun connectAndJoin(serverUrl: String, roomCode: String, peerId: String, alias: String) {
        disconnect()
        activeServerBase = serverUrl.trim().trimEnd('/')
        activeRoomCode = roomCode
        activePeerId = peerId
        lastCursorId = 0L
        _connectionState.value = SignalingConnectionState.Connecting

        if (activeServerBase.startsWith("ws://") || activeServerBase.startsWith("wss://")) {
            isPhpHttpMode = false
            connectWebSocket(activeServerBase, roomCode, peerId, alias)
        } else {
            isPhpHttpMode = true
            connectHostingerPhp(activeServerBase, roomCode, peerId, alias)
        }
    }

    private fun connectHostingerPhp(baseUrl: String, roomCode: String, peerId: String, alias: String) {
        heartbeatOrPollJob = scope.launch(Dispatchers.IO) {
            try {
                val joinBody = json.encodeToString(
                    PhpJoinRequest(
                        roomCode = roomCode,
                        peerId = peerId,
                        alias = alias,
                        platform = "android"
                    )
                ).toRequestBody("application/json".toMediaType())

                val joinReq = Request.Builder()
                    .url("$baseUrl/api/signal.php?action=join")
                    .post(joinBody)
                    .build()

                val joinResp = client.newCall(joinReq).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) error("Signaling HTTP ${resp.code}")
                    json.decodeFromString<PhpJoinResponse>(body)
                }

                if (!joinResp.ok) {
                    error(joinResp.error ?: "Unable to join room $roomCode")
                }

                lastCursorId = joinResp.lastId
                _connectionState.value = SignalingConnectionState.Connected(roomCode)

                // Emit existing peers so initiator starts WebRTC offer
                joinResp.existingPeers.forEach { existing ->
                    _incomingMessages.emit(
                        SignalingEnvelope(
                            type = "peer-joined",
                            roomCode = roomCode,
                            peerId = existing.peer_id,
                            alias = existing.alias,
                            platform = existing.platform
                        )
                    )
                }

                // Hostinger CPU Protection: poll every 1.75s ONLY until stopPairingPolling() is called
                while (isActive) {
                    delay(1750L)
                    val pollUrl = "$baseUrl/api/signal.php?action=poll" +
                        "&roomCode=${URLEncoder.encode(roomCode, "UTF-8")}" +
                        "&peerId=${URLEncoder.encode(peerId, "UTF-8")}" +
                        "&afterId=$lastCursorId"

                    runCatching {
                        val req = Request.Builder().url(pollUrl).get().build()
                        client.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) return@use
                            val raw = resp.body?.string() ?: return@use
                            val poll = json.decodeFromString<PhpPollResponse>(raw)
                            if (poll.lastId > lastCursorId) lastCursorId = poll.lastId
                            poll.messages.forEach { msg ->
                                _incomingMessages.emit(msg)
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                if (isActive) {
                    _connectionState.value = SignalingConnectionState.Error(e.message ?: "Hostinger signaling error")
                }
            }
        }
    }

    /**
     * Stops PHP polling immediately once WebRTC DataChannel opens to protect Hostinger CPU.
     */
    fun stopPairingPolling() {
        if (isPhpHttpMode) {
            heartbeatOrPollJob?.cancel()
            heartbeatOrPollJob = null
        }
    }

    private fun connectWebSocket(serverUrl: String, roomCode: String, peerId: String, alias: String) {
        val request = runCatching {
            Request.Builder().url(serverUrl).build()
        }.getOrElse {
            _connectionState.value = SignalingConnectionState.Error("Invalid signaling URL")
            return
        }

        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                _connectionState.value = SignalingConnectionState.Connected(roomCode)
                sendEnvelope(
                    SignalingEnvelope(
                        type = "join",
                        roomCode = roomCode,
                        peerId = peerId,
                        alias = alias,
                        platform = "android"
                    )
                )
                heartbeatOrPollJob?.cancel()
                heartbeatOrPollJob = scope.launch(Dispatchers.IO) {
                    while (isActive) {
                        delay(25_000L)
                        sendEnvelope(SignalingEnvelope(type = "heartbeat", roomCode = roomCode, peerId = peerId))
                    }
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val envelope = runCatching { json.decodeFromString<SignalingEnvelope>(text) }.getOrNull() ?: return
                scope.launch { _incomingMessages.emit(envelope) }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                _connectionState.value = SignalingConnectionState.Error(t.message ?: "WebSocket connection failed")
                heartbeatOrPollJob?.cancel()
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                _connectionState.value = SignalingConnectionState.Disconnected
                heartbeatOrPollJob?.cancel()
            }
        })
    }

    fun sendEnvelope(envelope: SignalingEnvelope): Boolean {
        if (!isPhpHttpMode) {
            val ws = webSocket ?: return false
            return ws.send(json.encodeToString(envelope))
        }
        val baseUrl = activeServerBase
        if (baseUrl.isBlank()) return false
        scope.launch(Dispatchers.IO) {
            runCatching {
                val body = json.encodeToString(envelope).toRequestBody("application/json".toMediaType())
                val req = Request.Builder()
                    .url("$baseUrl/api/signal.php?action=push")
                    .post(body)
                    .build()
                client.newCall(req).execute().close()
            }
        }
        return true
    }

    fun disconnect() {
        heartbeatOrPollJob?.cancel()
        heartbeatOrPollJob = null
        if (isPhpHttpMode && activeServerBase.isNotBlank() && activeRoomCode.isNotBlank()) {
            val base = activeServerBase
            val room = activeRoomCode
            val peer = activePeerId
            scope.launch(Dispatchers.IO) {
                runCatching {
                    val body = """{"action":"leave","roomCode":"$room","peerId":"$peer"}"""
                        .toRequestBody("application/json".toMediaType())
                    client.newCall(
                        Request.Builder().url("$base/api/signal.php?action=leave").post(body).build()
                    ).execute().close()
                }
            }
        }
        try {
            webSocket?.close(1000, "Client closing")
        } catch (_: Exception) { }
        webSocket = null
        activeRoomCode = ""
        _connectionState.value = SignalingConnectionState.Disconnected
    }
}
