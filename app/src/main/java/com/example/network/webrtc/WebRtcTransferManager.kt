package com.example.network.webrtc

import android.content.Context
import android.net.Uri
import com.example.data.local.SavedDestination
import com.example.data.local.ShareFilesRepository
import com.example.network.lan.IncomingTransferRequest
import com.example.protocol.ConnectionTier
import com.example.protocol.DataChannelPacketHeader
import com.example.protocol.FileMetadataDto
import com.example.protocol.PreparedTransferFile
import com.example.protocol.SignalingEnvelope
import com.example.protocol.TransferOfferDto
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.UUID

class WebRtcTransferManager(
    private val context: Context,
    private val repository: ShareFilesRepository,
    private val signalingClient: SignalingClient,
    private val scope: CoroutineScope,
    private val onIncomingRequest: (IncomingTransferRequest) -> Unit,
    private val onProgressUpdate: (sessionId: String, peerAlias: String, fileName: String, bytes: Long, totalBytes: Long, speedBps: Long) -> Unit,
    private val onFileReceived: (sessionId: String, peerAlias: String, fileName: String, mimeType: String, sizeBytes: Long, sha256: String, uri: Uri, textSnippet: String?) -> Unit,
    private val onSessionFinished: (sessionId: String, success: Boolean, error: String?) -> Unit
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val _iceConnectionState = MutableStateFlow("IDLE")
    val iceConnectionState: StateFlow<String> = _iceConnectionState.asStateFlow()

    private val _channelReady = MutableStateFlow(false)
    val channelReady: StateFlow<Boolean> = _channelReady.asStateFlow()

    private val _remotePeerAlias = MutableStateFlow<String?>(null)
    val remotePeerAlias: StateFlow<String?> = _remotePeerAlias.asStateFlow()

    private var factory: PeerConnectionFactory? = null
    private var peerConnection: PeerConnection? = null
    private var dataChannel: DataChannel? = null

    private var activeRoomCode: String = ""
    private var localPeerId: String = ""
    private var localAlias: String = ""
    private var pendingAcceptDeferred: CompletableDeferred<Boolean>? = null

    // Receiver streaming state
    private var currentIncomingSessionId: String = ""
    private var currentIncomingPeerAlias: String = "Remote Peer"
    private var currentIncomingFileHeader: DataChannelPacketHeader? = null
    private var currentDestination: SavedDestination? = null
    private var currentDigest: MessageDigest? = null
    private var currentBytesReceived: Long = 0L
    private var currentFileStartMs: Long = 0L

    companion object {
        private const val WEBRTC_CHUNK_SIZE = 65_536 // 64 KB DataChannel frames
        @Volatile
        private var factoryInitialized = false
    }

    init {
        observeSignaling()
    }

    private fun ensureFactory() {
        if (!factoryInitialized) {
            synchronized(WebRtcTransferManager::class.java) {
                if (!factoryInitialized) {
                    PeerConnectionFactory.initialize(
                        PeerConnectionFactory.InitializationOptions.builder(context.applicationContext)
                            .setEnableInternalTracer(false)
                            .createInitializationOptions()
                    )
                    factoryInitialized = true
                }
            }
        }
        if (factory == null) {
            factory = PeerConnectionFactory.builder().createPeerConnectionFactory()
        }
    }

    fun joinRoom(
        serverUrl: String,
        roomCode: String,
        peerId: String,
        alias: String
    ) {
        closeSession()
        activeRoomCode = roomCode
        localPeerId = peerId
        localAlias = alias
        ensureFactory()

        scope.launch(Dispatchers.IO) {
            val iceServers = signalingClient.fetchTurnIceServers(serverUrl)

            val rtcConfig = PeerConnection.RTCConfiguration(iceServers).apply {
                sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
                tcpCandidatePolicy = PeerConnection.TcpCandidatePolicy.ENABLED
                continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            }

            peerConnection = factory?.createPeerConnection(rtcConfig, object : PeerConnection.Observer {
                override fun onIceCandidate(candidate: IceCandidate) {
                    signalingClient.sendEnvelope(
                        SignalingEnvelope(
                            type = "ice-candidate",
                            roomCode = activeRoomCode,
                            peerId = localPeerId,
                            candidate = candidate.sdp,
                            sdpMid = candidate.sdpMid,
                            sdpMLineIndex = candidate.sdpMLineIndex
                        )
                    )
                }

                override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState) {
                    _iceConnectionState.value = newState.name
                    if (newState == PeerConnection.IceConnectionState.DISCONNECTED ||
                        newState == PeerConnection.IceConnectionState.FAILED ||
                        newState == PeerConnection.IceConnectionState.CLOSED
                    ) {
                        _channelReady.value = false
                    }
                }

                override fun onDataChannel(dc: DataChannel) {
                    attachDataChannel(dc)
                }

                override fun onSignalingChange(p0: PeerConnection.SignalingState?) {}
                override fun onIceConnectionReceivingChange(p0: Boolean) {}
                override fun onIceGatheringChange(p0: PeerConnection.IceGatheringState?) {}
                override fun onIceCandidatesRemoved(p0: Array<out IceCandidate>?) {}
                override fun onAddStream(p0: MediaStream?) {}
                override fun onRemoveStream(p0: MediaStream?) {}
                override fun onRenegotiationNeeded() {}
                override fun onAddTrack(p0: RtpReceiver?, p1: Array<out MediaStream>?) {}
            })

            signalingClient.connectAndJoin(serverUrl, roomCode, peerId, alias)
        }
    }

    private fun observeSignaling() {
        scope.launch(Dispatchers.IO) {
            signalingClient.incomingMessages.collect { msg ->
                when (msg.type) {
                    "peer-joined" -> {
                        if (msg.peerId != null && msg.peerId != localPeerId) {
                            _remotePeerAlias.value = msg.alias ?: "Remote Peer"
                            // Deterministic initiator: higher lexical peerId initiates offer
                            if (localPeerId > msg.peerId) {
                                createDataChannelAndOffer()
                            }
                        }
                    }
                    "offer" -> {
                        val sdp = msg.sdp ?: return@collect
                        if (msg.alias != null) _remotePeerAlias.value = msg.alias
                        handleRemoteOffer(sdp)
                    }
                    "answer" -> {
                        val sdp = msg.sdp ?: return@collect
                        peerConnection?.setRemoteDescription(
                            SimpleSdpObserver(),
                            SessionDescription(SessionDescription.Type.ANSWER, sdp)
                        )
                    }
                    "ice-candidate" -> {
                        val cand = msg.candidate ?: return@collect
                        val mid = msg.sdpMid ?: "0"
                        val idx = msg.sdpMLineIndex ?: 0
                        peerConnection?.addIceCandidate(IceCandidate(mid, idx, cand))
                    }
                    "peer-left" -> {
                        _channelReady.value = false
                        _remotePeerAlias.value = null
                    }
                }
            }
        }
    }

    private fun createDataChannelAndOffer() {
        val pc = peerConnection ?: return
        val init = DataChannel.Init().apply {
            ordered = true
            negotiated = false
        }
        val dc = pc.createDataChannel("sharefiles-yv-data", init)
        attachDataChannel(dc)

        pc.createOffer(object : SimpleSdpObserver() {
            override fun onCreateSuccess(desc: SessionDescription) {
                pc.setLocalDescription(SimpleSdpObserver(), desc)
                signalingClient.sendEnvelope(
                    SignalingEnvelope(
                        type = "offer",
                        roomCode = activeRoomCode,
                        peerId = localPeerId,
                        alias = localAlias,
                        sdp = desc.description
                    )
                )
            }
        }, MediaConstraints())
    }

    private fun handleRemoteOffer(sdp: String) {
        val pc = peerConnection ?: return
        pc.setRemoteDescription(object : SimpleSdpObserver() {
            override fun onSetSuccess() {
                pc.createAnswer(object : SimpleSdpObserver() {
                    override fun onCreateSuccess(desc: SessionDescription) {
                        pc.setLocalDescription(SimpleSdpObserver(), desc)
                        signalingClient.sendEnvelope(
                            SignalingEnvelope(
                                type = "answer",
                                roomCode = activeRoomCode,
                                peerId = localPeerId,
                                alias = localAlias,
                                sdp = desc.description
                            )
                        )
                    }
                }, MediaConstraints())
            }
        }, SessionDescription(SessionDescription.Type.OFFER, sdp))
    }

    private fun attachDataChannel(dc: DataChannel) {
        dataChannel = dc
        dc.registerObserver(object : DataChannel.Observer {
            override fun onStateChange() {
                val isOpen = dc.state() == DataChannel.State.OPEN
                _channelReady.value = isOpen
                if (isOpen) {
                    signalingClient.stopPairingPolling()
                }
            }

            override fun onBufferedAmountChange(previousAmount: Long) {}

            override fun onMessage(buffer: DataChannel.Buffer) {
                if (!buffer.binary) {
                    val bytes = ByteArray(buffer.data.remaining())
                    buffer.data.get(bytes)
                    val text = String(bytes, Charsets.UTF_8)
                    val header = runCatching { json.decodeFromString<DataChannelPacketHeader>(text) }.getOrNull()
                        ?: return
                    scope.launch(Dispatchers.IO) { handleControlPacket(header) }
                } else {
                    val bytes = ByteArray(buffer.data.remaining())
                    buffer.data.get(bytes)
                    handleBinaryChunk(bytes)
                }
            }
        })
    }

    private suspend fun handleControlPacket(header: DataChannelPacketHeader) {
        when (header.type) {
            "offer" -> {
                currentIncomingSessionId = header.sessionId
                currentIncomingPeerAlias = header.senderAlias.ifBlank { _remotePeerAlias.value ?: "Web/Remote Peer" }
                val offer = TransferOfferDto(
                    sessionId = header.sessionId,
                    senderId = header.senderId,
                    senderAlias = currentIncomingPeerAlias,
                    senderModel = "WebRTC Peer",
                    senderFingerprint = "DTLS-E2EE",
                    files = header.files,
                    totalBytes = header.files.sumOf { it.sizeBytes },
                    textSnippet = header.textSnippet
                )
                val decision = CompletableDeferred<Boolean>()
                onIncomingRequest(IncomingTransferRequest(offer, ConnectionTier.WEBRTC_RELAY_443, decision))
                val accepted = decision.await()
                sendControl(DataChannelPacketHeader(type = if (accepted) "accept" else "reject", sessionId = header.sessionId))
                if (accepted && !header.textSnippet.isNullOrBlank() && header.files.isEmpty()) {
                    onFileReceived(
                        header.sessionId,
                        currentIncomingPeerAlias,
                        "Text Snippet",
                        "text/plain",
                        header.textSnippet.toByteArray().size.toLong(),
                        "",
                        Uri.EMPTY,
                        header.textSnippet
                    )
                    onSessionFinished(header.sessionId, true, null)
                }
            }
            "accept" -> pendingAcceptDeferred?.complete(true)
            "reject" -> pendingAcceptDeferred?.complete(false)
            "file-start" -> {
                currentIncomingFileHeader = header
                currentBytesReceived = 0L
                currentFileStartMs = System.currentTimeMillis()
                currentDigest = MessageDigest.getInstance("SHA-256")
                currentDestination = repository.openReceiveDestination(header.fileName, header.mimeType)
            }
            "file-end" -> {
                val dest = currentDestination
                val hdr = currentIncomingFileHeader
                if (dest != null && hdr != null) {
                    runCatching {
                        dest.outputStream.flush()
                        dest.outputStream.close()
                        dest.finalizeSave()
                    }
                    val actualSha = currentDigest?.digest()?.joinToString("") { "%02x".format(it) }.orEmpty()
                    onFileReceived(
                        currentIncomingSessionId,
                        currentIncomingPeerAlias,
                        hdr.fileName,
                        hdr.mimeType,
                        currentBytesReceived,
                        actualSha,
                        dest.uri,
                        null
                    )
                }
                currentDestination = null
                currentIncomingFileHeader = null
            }
            "complete" -> {
                onSessionFinished(header.sessionId, true, null)
            }
        }
    }

    private fun handleBinaryChunk(bytes: ByteArray) {
        val dest = currentDestination ?: return
        val hdr = currentIncomingFileHeader ?: return
        runCatching {
            dest.outputStream.write(bytes)
            currentDigest?.update(bytes)
            currentBytesReceived += bytes.size
            val elapsedSec = ((System.currentTimeMillis() - currentFileStartMs).coerceAtLeast(100L)) / 1000.0
            val speed = (currentBytesReceived / elapsedSec).toLong()
            onProgressUpdate(
                currentIncomingSessionId,
                currentIncomingPeerAlias,
                hdr.fileName,
                currentBytesReceived,
                hdr.sizeBytes,
                speed
            )
        }
    }

    suspend fun sendFilesOverDataChannel(
        senderId: String,
        senderAlias: String,
        files: List<PreparedTransferFile>,
        textSnippet: String? = null,
        onProgress: (fileIndex: Int, fileName: String, bytesSent: Long, totalBytes: Long, speedBps: Long) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val dc = dataChannel ?: error("WebRTC DataChannel not initialized")
            if (dc.state() != DataChannel.State.OPEN) error("WebRTC DataChannel is not open")

            val sessionId = UUID.randomUUID().toString()
            val totalBatchBytes = files.sumOf { it.sizeBytes }
            val deferred = CompletableDeferred<Boolean>()
            pendingAcceptDeferred = deferred

            sendControl(
                DataChannelPacketHeader(
                    type = "offer",
                    sessionId = sessionId,
                    senderId = senderId,
                    senderAlias = senderAlias,
                    textSnippet = textSnippet,
                    files = files.map {
                        FileMetadataDto(
                            id = it.id,
                            fileName = it.fileName,
                            mimeType = it.mimeType,
                            sizeBytes = it.sizeBytes,
                            sha256 = it.sha256,
                            isFolderArchive = it.isFolderArchive
                        )
                    }
                )
            )

            val accepted = deferred.await()
            pendingAcceptDeferred = null
            if (!accepted) error("Transfer declined by remote peer")

            var cumulativeSent = 0L
            val batchStart = System.currentTimeMillis()

            files.forEachIndexed { index, file ->
                sendControl(
                    DataChannelPacketHeader(
                        type = "file-start",
                        sessionId = sessionId,
                        fileId = file.id,
                        fileName = file.fileName,
                        mimeType = file.mimeType,
                        sizeBytes = file.sizeBytes,
                        sha256 = file.sha256
                    )
                )

                val inputStream = context.contentResolver.openInputStream(file.sourceUri)
                    ?: error("Cannot read ${file.fileName}")
                inputStream.use { stream ->
                    val buffer = ByteArray(WEBRTC_CHUNK_SIZE)
                    var read = stream.read(buffer)
                    while (read != -1) {
                        // Backpressure guard: keep bufferedAmount under 4 MB to avoid OOM
                        while (dc.bufferedAmount() > 4 * 1024 * 1024L && dc.state() == DataChannel.State.OPEN) {
                            delay(20L)
                        }
                        val chunkCopy = if (read == buffer.size) buffer else buffer.copyOf(read)
                        dc.send(DataChannel.Buffer(ByteBuffer.wrap(chunkCopy), true))
                        cumulativeSent += read
                        val elapsedSec = ((System.currentTimeMillis() - batchStart).coerceAtLeast(100L)) / 1000.0
                        val speed = (cumulativeSent / elapsedSec).toLong()
                        onProgress(index + 1, file.fileName, cumulativeSent, totalBatchBytes, speed)
                        read = stream.read(buffer)
                    }
                }

                sendControl(
                    DataChannelPacketHeader(
                        type = "file-end",
                        sessionId = sessionId,
                        fileId = file.id,
                        fileName = file.fileName
                    )
                )
            }

            sendControl(DataChannelPacketHeader(type = "complete", sessionId = sessionId))
            sessionId
        }
    }

    private fun sendControl(header: DataChannelPacketHeader) {
        val raw = json.encodeToString(header).toByteArray(Charsets.UTF_8)
        dataChannel?.send(DataChannel.Buffer(ByteBuffer.wrap(raw), false))
    }

    fun closeSession() {
        _channelReady.value = false
        _iceConnectionState.value = "IDLE"
        _remotePeerAlias.value = null
        try {
            dataChannel?.close()
            peerConnection?.close()
        } catch (_: Exception) { }
        dataChannel = null
        peerConnection = null
        signalingClient.disconnect()
    }

    private open class SimpleSdpObserver : SdpObserver {
        override fun onCreateSuccess(desc: SessionDescription) {}
        override fun onSetSuccess() {}
        override fun onCreateFailure(error: String?) {}
        override fun onSetFailure(error: String?) {}
    }
}
