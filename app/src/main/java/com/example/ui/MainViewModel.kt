package com.example.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.ShareFilesDatabase
import com.example.data.local.ShareFilesRepository
import com.example.data.local.TransferHistoryEntity
import com.example.data.local.TrustedDeviceEntity
import com.example.data.local.UserPreferences
import com.example.data.local.UserPreferencesRepository
import com.example.network.hotspot.HotspotManager
import com.example.network.hotspot.LocalHotspotInfo
import com.example.network.lan.IncomingTransferRequest
import com.example.network.lan.LanTransferClient
import com.example.network.lan.LocalTransferHttpServer
import com.example.network.lan.MulticastDiscoveryManager
import com.example.network.webrtc.SignalingClient
import com.example.network.webrtc.SignalingConnectionState
import com.example.network.webrtc.WebRtcTransferManager
import com.example.protocol.ChunkProcessor
import com.example.protocol.ConnectionTier
import com.example.protocol.DeviceAliasGenerator
import com.example.protocol.NetworkTierState
import com.example.protocol.NetworkTierStateMachine
import com.example.protocol.PeerDevice
import com.example.protocol.PreparedTransferFile
import com.example.protocol.QrPairingPayload
import com.example.protocol.TransferDirection
import com.example.protocol.TransferProgressState
import com.example.protocol.TransferStatus
import com.example.service.TransferForegroundService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext = application.applicationContext
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val database = ShareFilesDatabase.getInstance(appContext)
    private val repository = ShareFilesRepository(appContext, database.transferHistoryDao())
    private val prefsRepo = UserPreferencesRepository(appContext)

    private val tierStateMachine = NetworkTierStateMachine()
    private val discoveryManager = MulticastDiscoveryManager(appContext, viewModelScope)
    private val lanClient = LanTransferClient(appContext)
    private val hotspotManager = HotspotManager(appContext)
    private val signalingClient = SignalingClient(viewModelScope)

    private val _preferences = MutableStateFlow(UserPreferences())
    val preferences: StateFlow<UserPreferences> = _preferences.asStateFlow()

    private val _localIp = MutableStateFlow("0.0.0.0")
    val localIp: StateFlow<String> = _localIp.asStateFlow()

    private val _serverPort = MutableStateFlow(MulticastDiscoveryManager.DEFAULT_PORT)
    val serverPort: StateFlow<Int> = _serverPort.asStateFlow()

    private val _stagedFiles = MutableStateFlow<List<PreparedTransferFile>>(emptyList())
    val stagedFiles: StateFlow<List<PreparedTransferFile>> = _stagedFiles.asStateFlow()

    private val _stagedTextSnippet = MutableStateFlow("")
    val stagedTextSnippet: StateFlow<String> = _stagedTextSnippet.asStateFlow()

    private val _isPreparingFiles = MutableStateFlow(false)
    val isPreparingFiles: StateFlow<Boolean> = _isPreparingFiles.asStateFlow()

    private val _transferProgress = MutableStateFlow(TransferProgressState())
    val transferProgress: StateFlow<TransferProgressState> = _transferProgress.asStateFlow()

    private val _incomingRequest = MutableStateFlow<IncomingTransferRequest?>(null)
    val incomingRequest: StateFlow<IncomingTransferRequest?> = _incomingRequest.asStateFlow()

    private val _activeRoomPin = MutableStateFlow(DeviceAliasGenerator.generateRoomPin())
    val activeRoomPin: StateFlow<String> = _activeRoomPin.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private val _routeToSendSignal = MutableStateFlow(0L)
    val routeToSendSignal: StateFlow<Long> = _routeToSendSignal.asStateFlow()

    val discoveredPeers: StateFlow<List<PeerDevice>> = discoveryManager.discoveredPeers
    val multicastBlockedHint: StateFlow<Boolean> = discoveryManager.multicastBlockedHint
    val hotspotInfo: StateFlow<LocalHotspotInfo> = hotspotManager.hotspotInfo
    val signalingState: StateFlow<SignalingConnectionState> = signalingClient.connectionState
    val networkTierState: StateFlow<NetworkTierState> = tierStateMachine.state
    val activeTier: StateFlow<ConnectionTier> = tierStateMachine.activeTier

    val historyList: StateFlow<List<TransferHistoryEntity>> = repository.transferHistory
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val trustedDevices: StateFlow<List<TrustedDeviceEntity>> = repository.trustedDevices
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val httpServer = LocalTransferHttpServer(
        repository = repository,
        scope = viewModelScope,
        onIncomingRequest = { req ->
            _incomingRequest.value = req
        },
        onProgressUpdate = { sessionId, peerAlias, fileName, bytes, totalBytes, speedBps ->
            val eta = if (speedBps > 0 && totalBytes > bytes) (totalBytes - bytes) / speedBps else 0L
            _transferProgress.value = TransferProgressState(
                sessionId = sessionId,
                peerAlias = peerAlias,
                direction = TransferDirection.RECEIVE,
                tier = ConnectionTier.LAN_DIRECT,
                currentFileName = fileName,
                bytesTransferred = bytes,
                totalBytes = totalBytes,
                speedBytesPerSec = speedBps,
                etaSeconds = eta,
                status = TransferStatus.TRANSFERRING
            )
            val pct = if (totalBytes > 0) ((bytes * 100) / totalBytes).toInt() else 0
            TransferForegroundService.startOrUpdate(
                appContext,
                "Receiving $fileName",
                "${DeviceAliasGenerator.formatSpeed(speedBps)} • ETA ${DeviceAliasGenerator.formatEta(eta)}",
                pct
            )
        },
        onFileReceived = { sessionId, peerAlias, fileName, mimeType, sizeBytes, sha256, uri, textSnippet ->
            viewModelScope.launch {
                repository.recordTransfer(
                    TransferHistoryEntity(
                        sessionId = sessionId,
                        fileName = fileName,
                        mimeType = mimeType,
                        sizeBytes = sizeBytes,
                        sha256 = sha256,
                        direction = TransferDirection.RECEIVE.name,
                        peerAlias = peerAlias,
                        tierLabel = ConnectionTier.LAN_DIRECT.badgeCode,
                        status = "COMPLETED",
                        contentUri = uri.toString(),
                        textSnippet = textSnippet
                    )
                )
            }
        },
        onSessionFinished = { sessionId, success, error ->
            TransferForegroundService.stop(appContext)
            _transferProgress.value = _transferProgress.value.copy(
                sessionId = sessionId,
                status = if (success) TransferStatus.COMPLETED else TransferStatus.FAILED,
                errorMessage = error
            )
        }
    )

    private val webRtcManager = WebRtcTransferManager(
        context = appContext,
        repository = repository,
        signalingClient = signalingClient,
        scope = viewModelScope,
        onIncomingRequest = { req ->
            _incomingRequest.value = req
        },
        onProgressUpdate = { sessionId, peerAlias, fileName, bytes, totalBytes, speedBps ->
            val eta = if (speedBps > 0 && totalBytes > bytes) (totalBytes - bytes) / speedBps else 0L
            _transferProgress.value = TransferProgressState(
                sessionId = sessionId,
                peerAlias = peerAlias,
                direction = TransferDirection.RECEIVE,
                tier = ConnectionTier.WEBRTC_RELAY_443,
                currentFileName = fileName,
                bytesTransferred = bytes,
                totalBytes = totalBytes,
                speedBytesPerSec = speedBps,
                etaSeconds = eta,
                status = TransferStatus.TRANSFERRING
            )
        },
        onFileReceived = { sessionId, peerAlias, fileName, mimeType, sizeBytes, sha256, uri, textSnippet ->
            viewModelScope.launch {
                repository.recordTransfer(
                    TransferHistoryEntity(
                        sessionId = sessionId,
                        fileName = fileName,
                        mimeType = mimeType,
                        sizeBytes = sizeBytes,
                        sha256 = sha256,
                        direction = TransferDirection.RECEIVE.name,
                        peerAlias = peerAlias,
                        tierLabel = ConnectionTier.WEBRTC_RELAY_443.badgeCode,
                        status = "COMPLETED",
                        contentUri = uri.toString(),
                        textSnippet = textSnippet
                    )
                )
            }
        },
        onSessionFinished = { sessionId, success, error ->
            TransferForegroundService.stop(appContext)
            _transferProgress.value = _transferProgress.value.copy(
                sessionId = sessionId,
                status = if (success) TransferStatus.COMPLETED else TransferStatus.FAILED,
                errorMessage = error
            )
        }
    )

    val webRtcChannelReady: StateFlow<Boolean> = webRtcManager.channelReady
    val webRtcIceState: StateFlow<String> = webRtcManager.iceConnectionState
    val webRtcRemoteAlias: StateFlow<String?> = webRtcManager.remotePeerAlias

    init {
        viewModelScope.launch {
            val initialized = prefsRepo.ensureInitialized()
            _preferences.value = initialized
            startLanServices(initialized)
        }
        viewModelScope.launch {
            prefsRepo.preferencesFlow.collect { prefs ->
                _preferences.value = prefs
            }
        }
        viewModelScope.launch {
            webRtcIceState.collect { ice ->
                if (ice != "IDLE") {
                    tierStateMachine.updateWebRtcIceState(
                        _activeRoomPin.value,
                        _preferences.value.signalingServerUrl,
                        ice
                    )
                }
            }
        }
    }

    private fun startLanServices(prefs: UserPreferences) {
        val ip = discoveryManager.getLocalIpAddress()
        _localIp.value = ip
        tierStateMachine.enterLanProbe(ip)

        httpServer.start(
            deviceId = prefs.deviceId,
            aliasProvider = { _preferences.value.deviceAlias },
            fingerprint = prefs.fingerprintSha256,
            autoAcceptTrustedProvider = { _preferences.value.autoAcceptTrusted }
        )
        _serverPort.value = httpServer.listeningPort

        discoveryManager.start(
            deviceId = prefs.deviceId,
            aliasProvider = { _preferences.value.deviceAlias },
            fingerprint = prefs.fingerprintSha256,
            serverPort = httpServer.listeningPort
        )
        tierStateMachine.markLanReady(ip, httpServer.listeningPort)
    }

    fun refreshNetwork() {
        val prefs = _preferences.value
        if (prefs.deviceId.isNotBlank()) {
            startLanServices(prefs)
            _statusBanner.value = "Radar refreshed on ${_localIp.value}:${_serverPort.value}"
        }
    }

    fun toggleDarkMode() {
        viewModelScope.launch {
            prefsRepo.setDarkMode(!_preferences.value.isDarkMode)
        }
    }

    fun setDarkMode(dark: Boolean) {
        viewModelScope.launch {
            prefsRepo.setDarkMode(dark)
        }
    }

    fun updateDeviceAlias(alias: String) {
        viewModelScope.launch {
            prefsRepo.setDeviceAlias(alias)
        }
    }

    fun setAutoAcceptTrusted(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setAutoAcceptTrusted(enabled)
        }
    }

    fun updateSignalingServerUrl(url: String) {
        viewModelScope.launch {
            prefsRepo.setSignalingServerUrl(url)
        }
    }

    fun completeWelcome() {
        viewModelScope.launch {
            prefsRepo.markWelcomeCompleted()
        }
    }

    fun addUrisToStage(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _isPreparingFiles.value = true
            val prepared = uris.mapNotNull { ChunkProcessor.prepareUriForTransfer(appContext, it) }
            _stagedFiles.value = (_stagedFiles.value + prepared).distinctBy { it.sourceUri }
            _isPreparingFiles.value = false
        }
    }

    fun addFolderTreeToStage(treeUri: Uri) {
        viewModelScope.launch {
            _isPreparingFiles.value = true
            val zipped = ChunkProcessor.zipFolderTreeToCache(appContext, treeUri)
            if (zipped != null) {
                _stagedFiles.value = _stagedFiles.value + zipped
            } else {
                _statusBanner.value = "Could not archive selected folder"
            }
            _isPreparingFiles.value = false
        }
    }

    fun removeStagedFile(id: String) {
        _stagedFiles.value = _stagedFiles.value.filterNot { it.id == id }
    }

    fun setStagedTextSnippet(text: String) {
        _stagedTextSnippet.value = text
    }

    fun clearStagedItems() {
        _stagedFiles.value = emptyList()
        _stagedTextSnippet.value = ""
    }

    fun handleIncomingShareIntent(intent: Intent?) {
        if (intent == null) return
        val action = intent.action ?: return
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) return

        val uris = linkedSetOf<Uri>()
        if (action == Intent.ACTION_SEND) {
            IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let {
                uris.add(it)
            }
        } else {
            IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let {
                uris.addAll(it)
            }
        }

        // Also check ClipData fallback used by some gallery/browser apps
        intent.clipData?.let { clip ->
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i)?.uri?.let { uris.add(it) }
            }
        }

        // Persist read permission if offered by the source provider
        if ((intent.flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION) != 0) {
            uris.forEach { uri ->
                runCatching {
                    appContext.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }
            }
        }

        val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
        if (sharedText.isNotEmpty()) {
            _stagedTextSnippet.value = sharedText
        }

        if (uris.isNotEmpty()) {
            viewModelScope.launch {
                _isPreparingFiles.value = true
                val staged = uris.mapNotNull { uri ->
                    ChunkProcessor.stageIncomingSharedUri(appContext, uri)
                        ?: ChunkProcessor.prepareUriForTransfer(appContext, uri)
                }
                if (staged.isNotEmpty()) {
                    _stagedFiles.value = (_stagedFiles.value + staged).distinctBy { it.sourceUri }
                    _statusBanner.value = "${staged.size} shared item(s) ready to send"
                }
                _isPreparingFiles.value = false
            }
        } else if (sharedText.isNotEmpty()) {
            _statusBanner.value = "Shared text loaded into transfer queue"
        }

        _routeToSendSignal.value = System.currentTimeMillis()
    }

    fun sendToLanPeer(peer: PeerDevice) {
        val files = _stagedFiles.value
        val snippet = _stagedTextSnippet.value.takeIf { it.isNotBlank() }
        if (files.isEmpty() && snippet == null) {
            _statusBanner.value = "Select files, a folder, or enter a text snippet first"
            return
        }

        val prefs = _preferences.value
        viewModelScope.launch {
            val totalBytes = files.sumOf { it.sizeBytes }
            _transferProgress.value = TransferProgressState(
                peerAlias = peer.alias,
                direction = TransferDirection.SEND,
                tier = peer.tier,
                currentFileName = files.firstOrNull()?.fileName ?: "Text Snippet",
                totalFiles = files.size,
                totalBytes = totalBytes,
                status = TransferStatus.WAITING_ACCEPT
            )

            val result = lanClient.sendFiles(
                peer = peer,
                senderId = prefs.deviceId,
                senderAlias = prefs.deviceAlias,
                senderFingerprint = prefs.fingerprintSha256,
                files = files,
                textSnippet = snippet
            ) { fileIdx, fileName, sent, total, speed ->
                val eta = if (speed > 0 && total > sent) (total - sent) / speed else 0L
                _transferProgress.value = TransferProgressState(
                    peerAlias = peer.alias,
                    direction = TransferDirection.SEND,
                    tier = peer.tier,
                    currentFileName = fileName,
                    currentFileIndex = fileIdx,
                    totalFiles = files.size,
                    bytesTransferred = sent,
                    totalBytes = total,
                    speedBytesPerSec = speed,
                    etaSeconds = eta,
                    status = TransferStatus.TRANSFERRING
                )
                val pct = if (total > 0) ((sent * 100) / total).toInt() else 0
                TransferForegroundService.startOrUpdate(
                    appContext,
                    "Sending to ${peer.alias}",
                    "$fileName • ${DeviceAliasGenerator.formatSpeed(speed)}",
                    pct
                )
            }

            TransferForegroundService.stop(appContext)
            result.fold(
                onSuccess = { sessionId ->
                    _transferProgress.value = _transferProgress.value.copy(
                        sessionId = sessionId,
                        status = TransferStatus.COMPLETED
                    )
                    files.forEach { file ->
                        repository.recordTransfer(
                            TransferHistoryEntity(
                                sessionId = sessionId,
                                fileName = file.fileName,
                                mimeType = file.mimeType,
                                sizeBytes = file.sizeBytes,
                                sha256 = file.sha256,
                                direction = TransferDirection.SEND.name,
                                peerAlias = peer.alias,
                                tierLabel = peer.tier.badgeCode,
                                status = "COMPLETED",
                                contentUri = file.sourceUri.toString()
                            )
                        )
                    }
                    if (snippet != null && files.isEmpty()) {
                        repository.recordTransfer(
                            TransferHistoryEntity(
                                sessionId = sessionId,
                                fileName = "Text Snippet",
                                mimeType = "text/plain",
                                sizeBytes = snippet.toByteArray().size.toLong(),
                                sha256 = "",
                                direction = TransferDirection.SEND.name,
                                peerAlias = peer.alias,
                                tierLabel = peer.tier.badgeCode,
                                status = "COMPLETED",
                                textSnippet = snippet
                            )
                        )
                    }
                    clearStagedItems()
                },
                onFailure = { err ->
                    _transferProgress.value = _transferProgress.value.copy(
                        status = TransferStatus.FAILED,
                        errorMessage = err.message ?: "Transfer failed"
                    )
                }
            )
        }
    }

    fun probeAndAddManualPeer(ip: String, port: Int) {
        viewModelScope.launch {
            val peer = lanClient.probePeer(ip.trim(), port)
            if (peer != null) {
                discoveryManager.addManualPeer(peer)
                _statusBanner.value = "Connected to ${peer.alias} ($ip:$port)"
            } else {
                _statusBanner.value = "No ShareFiles-YV peer found at $ip:$port"
            }
        }
    }

    fun startLocalHotspot() {
        hotspotManager.startLocalHotspot()
        tierStateMachine.escalateToHotspot("ShareFiles-YV", "****", _serverPort.value)
    }

    fun stopLocalHotspot() {
        hotspotManager.stopLocalHotspot()
        refreshNetwork()
    }

    fun regenerateRoomPin(): String {
        val pin = DeviceAliasGenerator.generateRoomPin()
        _activeRoomPin.value = pin
        return pin
    }

    fun connectEnterpriseWebRtcRoom(roomCode: String) {
        val cleanPin = roomCode.filter { it.isDigit() }.take(6)
        if (cleanPin.length != 6) {
            _statusBanner.value = "Enter a valid 6-digit Room PIN"
            return
        }
        _activeRoomPin.value = cleanPin
        val prefs = _preferences.value
        tierStateMachine.escalateToEnterpriseWebRtc(cleanPin, prefs.signalingServerUrl, "CONNECTING")
        webRtcManager.joinRoom(
            serverUrl = prefs.signalingServerUrl,
            roomCode = cleanPin,
            peerId = prefs.deviceId,
            alias = prefs.deviceAlias
        )
    }

    fun disconnectWebRtcRoom() {
        webRtcManager.closeSession()
        refreshNetwork()
    }

    fun sendOverWebRtc() {
        val files = _stagedFiles.value
        val snippet = _stagedTextSnippet.value.takeIf { it.isNotBlank() }
        if (files.isEmpty() && snippet == null) {
            _statusBanner.value = "Select files or a text snippet first"
            return
        }
        val prefs = _preferences.value
        val remoteAlias = webRtcRemoteAlias.value ?: "WebRTC Peer"
        viewModelScope.launch {
            val totalBytes = files.sumOf { it.sizeBytes }
            _transferProgress.value = TransferProgressState(
                peerAlias = remoteAlias,
                direction = TransferDirection.SEND,
                tier = ConnectionTier.WEBRTC_RELAY_443,
                currentFileName = files.firstOrNull()?.fileName ?: "Text Snippet",
                totalFiles = files.size,
                totalBytes = totalBytes,
                status = TransferStatus.WAITING_ACCEPT
            )
            val result = webRtcManager.sendFilesOverDataChannel(
                senderId = prefs.deviceId,
                senderAlias = prefs.deviceAlias,
                files = files,
                textSnippet = snippet
            ) { idx, name, sent, total, speed ->
                val eta = if (speed > 0 && total > sent) (total - sent) / speed else 0L
                _transferProgress.value = TransferProgressState(
                    peerAlias = remoteAlias,
                    direction = TransferDirection.SEND,
                    tier = ConnectionTier.WEBRTC_RELAY_443,
                    currentFileName = name,
                    currentFileIndex = idx,
                    totalFiles = files.size,
                    bytesTransferred = sent,
                    totalBytes = total,
                    speedBytesPerSec = speed,
                    etaSeconds = eta,
                    status = TransferStatus.TRANSFERRING
                )
            }
            result.fold(
                onSuccess = { sessionId ->
                    _transferProgress.value = _transferProgress.value.copy(
                        sessionId = sessionId,
                        status = TransferStatus.COMPLETED
                    )
                    files.forEach { file ->
                        repository.recordTransfer(
                            TransferHistoryEntity(
                                sessionId = sessionId,
                                fileName = file.fileName,
                                mimeType = file.mimeType,
                                sizeBytes = file.sizeBytes,
                                sha256 = file.sha256,
                                direction = TransferDirection.SEND.name,
                                peerAlias = remoteAlias,
                                tierLabel = ConnectionTier.WEBRTC_RELAY_443.badgeCode,
                                status = "COMPLETED",
                                contentUri = file.sourceUri.toString()
                            )
                        )
                    }
                    clearStagedItems()
                },
                onFailure = { err ->
                    _transferProgress.value = _transferProgress.value.copy(
                        status = TransferStatus.FAILED,
                        errorMessage = err.message ?: "WebRTC transfer failed"
                    )
                }
            )
        }
    }

    fun respondToIncomingRequest(accept: Boolean, trustSender: Boolean) {
        val req = _incomingRequest.value ?: return
        if (accept && trustSender) {
            viewModelScope.launch {
                repository.trustDevice(
                    deviceId = req.offer.senderId,
                    alias = req.offer.senderAlias,
                    fingerprint = req.offer.senderFingerprint
                )
            }
        }
        req.decision.complete(accept)
        _incomingRequest.value = null
    }

    fun handleScannedQr(rawText: String) {
        val payload = runCatching { json.decodeFromString<QrPairingPayload>(rawText) }.getOrNull()
        if (payload != null) {
            if (payload.mode == "lan" && payload.ip.isNotBlank()) {
                probeAndAddManualPeer(payload.ip, payload.port)
            } else if (payload.roomCode.length == 6) {
                if (payload.signalingUrl.isNotBlank()) {
                    updateSignalingServerUrl(payload.signalingUrl)
                }
                connectEnterpriseWebRtcRoom(payload.roomCode)
            }
            return
        }
        // Fallback: check if raw IP:port or 6-digit PIN
        val trimmed = rawText.trim()
        if (trimmed.matches(Regex("^\\d{6}$"))) {
            connectEnterpriseWebRtcRoom(trimmed)
        } else if (trimmed.contains(":")) {
            val parts = trimmed.removePrefix("http://").removePrefix("https://").split(":")
            val ip = parts[0]
            val port = parts.getOrNull(1)?.toIntOrNull() ?: MulticastDiscoveryManager.DEFAULT_PORT
            probeAndAddManualPeer(ip, port)
        } else {
            _statusBanner.value = "Unrecognized QR pairing format"
        }
    }

    fun buildLanQrJson(): String {
        val prefs = _preferences.value
        val hs = hotspotInfo.value
        val ip = if (hs.isActive) hs.hostIp else _localIp.value
        return json.encodeToString(
            QrPairingPayload(
                mode = "lan",
                ip = ip,
                port = _serverPort.value,
                alias = prefs.deviceAlias,
                fp = prefs.fingerprintSha256
            )
        )
    }

    fun buildRelayQrJson(): String {
        val prefs = _preferences.value
        return json.encodeToString(
            QrPairingPayload(
                mode = "relay",
                roomCode = _activeRoomPin.value,
                signalingUrl = prefs.signalingServerUrl,
                alias = prefs.deviceAlias,
                fp = prefs.fingerprintSha256
            )
        )
    }

    fun dismissTransferProgress() {
        _transferProgress.value = TransferProgressState()
    }

    fun clearStatusBanner() {
        _statusBanner.value = null
    }

    fun deleteHistoryItem(id: Long) {
        viewModelScope.launch { repository.deleteHistoryItem(id) }
    }

    fun clearHistory() {
        viewModelScope.launch { repository.clearHistory() }
    }

    fun untrustDevice(deviceId: String) {
        viewModelScope.launch { repository.untrustDevice(deviceId) }
    }

    fun openContentUri(uriString: String, mimeType: String) {
        if (uriString.isBlank()) return
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(Uri.parse(uriString), mimeType.ifBlank { "*/*" })
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(intent)
        }.onFailure {
            _statusBanner.value = "No installed app can open this file type"
        }
    }

    fun shareContentUri(uriString: String, mimeType: String) {
        if (uriString.isBlank()) return
        runCatching {
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = mimeType.ifBlank { "*/*" }
                putExtra(Intent.EXTRA_STREAM, Uri.parse(uriString))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(shareIntent, "Share via").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(chooser)
        }
    }

    override fun onCleared() {
        super.onCleared()
        discoveryManager.stop()
        httpServer.stop()
        hotspotManager.stopLocalHotspot()
        webRtcManager.closeSession()
    }
}
